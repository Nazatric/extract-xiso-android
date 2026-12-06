// SPDX-License-Identifier: BSD-3-Clause
#include "core/iso_tree.h"

#include <algorithm>
#include <set>
#include <utility>

#include "core/image_source.h"

namespace xiso {
namespace {

constexpr uint64_t kEntryHeaderSize = 14;
constexpr uint64_t kMaxDirectoryTableBytes = 32ull * 1024 * 1024;
constexpr uint64_t kMaxDepth = 64;
constexpr uint64_t kMaxEntries = 2ull * 1024 * 1024;

struct ParseContext {
  uint64_t entries = 0;
  uint64_t files = 0;
  uint64_t bytes = 0;
  std::set<uint64_t> visited_tables;
};

Status AttachChildren(TreeNode* dir, const std::string& prefix,
                      const std::vector<InputDir::Entry>& entries) {
  for (const auto& entry : entries) {
    if (entry.rel_path.size() <= prefix.size()) continue;
    if (entry.rel_path.compare(0, prefix.size(), prefix) != 0) continue;
    const std::string rest = entry.rel_path.substr(prefix.size());
    if (rest.find('/') != std::string::npos) continue;  // nested: handled recursively

    std::string why;
    if (!IsValidEntryName(rest, &why)) {
      return Fail(Code::InvalidArgument, "cannot add '" + entry.rel_path + "': " + why);
    }

    auto node = std::make_unique<TreeNode>();
    node->name = rest;
    if (entry.is_directory) {
      node->kind = NodeKind::Directory;
      node->attributes = kAttributeDirectory;
      const std::string child_prefix = prefix + rest + "/";
      Status st = AttachChildren(node.get(), child_prefix, entries);
      if (!st.ok()) return st;
    } else {
      node->kind = NodeKind::File;
      node->attributes = kAttributeArchive;
      node->size = entry.size;
      node->source_path = entry.rel_path;
      if (entry.size > kMaxFileSize) {
        return Fail(Code::LimitExceeded, "file '" + entry.rel_path +
                                            "' exceeds the 4 GiB XISO per-file limit (" +
                                            FormatBytes(entry.size) + ")");
      }
    }
    dir->children.push_back(std::move(node));
  }
  return Ok();
}

void BuildBalanced(std::vector<std::unique_ptr<TreeNode>>* nodes, size_t lo, size_t hi,
                   std::vector<std::unique_ptr<TreeNode>>* out,
                   std::vector<std::pair<uint32_t, uint32_t>>* links) {
  if (lo > hi || lo >= nodes->size()) return;
  const size_t mid = lo + (hi - lo) / 2;
  const uint32_t index = static_cast<uint32_t>(out->size());
  out->push_back(std::move((*nodes)[mid]));
  links->push_back({TreeNode::kNoChild, TreeNode::kNoChild});

  if (mid > lo) {
    (*links)[index].first = static_cast<uint32_t>(out->size());
    BuildBalanced(nodes, lo, mid - 1, out, links);
  }
  if (mid < hi) {
    (*links)[index].second = static_cast<uint32_t>(out->size());
    BuildBalanced(nodes, mid + 1, hi, out, links);
  }
}

Status ValidateNode(const TreeNode* node, uint64_t depth) {
  if (depth > kMaxDepth) return Fail(Code::LimitExceeded, "directory nesting deeper than 64 levels");
  for (const auto& child : node->children) {
    std::string why;
    if (!IsValidEntryName(child->name, &why)) {
      return Fail(Code::InvalidArgument, "invalid entry name '" + child->name + "': " + why);
    }
    if (child->kind == NodeKind::File) {
      if (child->size > kMaxFileSize) {
        return Fail(Code::LimitExceeded, "file '" + child->name + "' is too large for XDVDFS");
      }
      if (child->start_sector > kMaxSectorNo) {
        return Fail(Code::LimitExceeded, "image is too large: sector number overflows 32 bits");
      }
    } else {
      Status st = ValidateNode(child.get(), depth + 1);
      if (!st.ok()) return st;
    }
  }
  return Ok();
}

// Recursively parses one on-disc directory table into `dir`.
Status ParseDirectoryTable(ImageSource& source, uint64_t table_sector, uint64_t table_bytes,
                           TreeNode* dir, ParseContext* ctx, uint64_t depth) {
  if (depth > kMaxDepth) {
    return Fail(Code::CorruptImage, "directory nesting deeper than 64 levels");
  }
  if (table_bytes == 0) return Ok();  // empty directory
  if (table_bytes > kMaxDirectoryTableBytes) {
    return Fail(Code::CorruptImage, "directory table unrealistically large (" +
                                        FormatBytes(table_bytes) + ")");
  }
  if (!ctx->visited_tables.insert(table_sector).second) {
    return Fail(Code::CorruptImage, "directory table loop detected at sector " +
                                        std::to_string(table_sector));
  }

  std::vector<uint8_t> table(static_cast<size_t>(RoundUp(table_bytes, kSectorSize)), 0xFF);
  if (source.header_offset() + table.size() > source.header_offset() + source.sector_count() * kSectorSizeU64) {
    return Fail(Code::CorruptImage, "directory table extends past end of image");
  }
  const uint64_t base = source.header_offset() + table_sector * kSectorSizeU64;
  Status st = source.ReadSectors(table_sector, static_cast<uint32_t>(table.size() / kSectorSize),
                                 table.data());
  if (!st.ok()) return st;
  (void)base;

  // Walk the binary tree in order (this yields sorted order for a valid tree).
  struct Frame {
    uint64_t offset;
  };
  std::vector<Frame> stack;
  std::set<uint64_t> seen;
  if (!dir->children.empty()) return Fail(Code::Internal, "directory is not empty");

  // The tree root is the first entry of the table.
  stack.push_back({0});
  std::vector<std::unique_ptr<TreeNode>> collected;

  while (!stack.empty()) {
    const uint64_t offset = stack.back().offset;
    stack.pop_back();

    RawEntry raw;
    if (!DecodeEntryHeader(table, offset, &raw)) continue;  // padding or end of table
    if (raw.left_word == 0xFFFF) continue;
    if (!seen.insert(offset).second) {
      return Fail(Code::CorruptImage, "directory entry loop detected");
    }
    if (++ctx->entries > kMaxEntries) {
      return Fail(Code::LimitExceeded, "too many directory entries");
    }

    const std::string name(reinterpret_cast<const char*>(raw.name), raw.name_length);
    std::string why;
    if (!IsValidEntryName(name, &why)) {
      return Fail(Code::CorruptImage, "invalid entry name in directory: " + why);
    }

    auto node = std::make_unique<TreeNode>();
    node->name = name;
    node->attributes = raw.attributes;
    node->size = raw.file_size;
    const bool is_directory = (raw.attributes & kAttributeDirectory) != 0;
    node->kind = is_directory ? NodeKind::Directory : NodeKind::File;
    if (is_directory) {
      node->start_sector = raw.start_sector;  // reuse until layout
      Status sub = ParseDirectoryTable(source, raw.start_sector, raw.file_size, node.get(), ctx,
                                       depth + 1);
      if (!sub.ok()) return sub;
    } else {
      node->source_offset = source.header_offset() + raw.start_sector * kSectorSizeU64;
      node->start_sector = raw.start_sector;
      // Empty files are legal and stay part of the tree; count them too.
      ctx->files++;
      ctx->bytes += raw.file_size;
      if (node->source_offset + raw.file_size >
          source.header_offset() + source.sector_count() * kSectorSizeU64) {
        return Fail(Code::CorruptImage,
                    "file '" + name + "' points past the end of the image");
      }
    }
    collected.push_back(std::move(node));

    // Right subtree first so the left-most entry ends up first when popping.
    if (raw.right_word != 0 && raw.right_word != 0xFFFF) {
      const uint64_t right = static_cast<uint64_t>(raw.right_word) * 4;
      if (right + kEntryHeaderSize <= table.size()) stack.push_back({right});
    }
    if (raw.left_word != 0 && raw.left_word != 0xFFFF) {
      const uint64_t left = static_cast<uint64_t>(raw.left_word) * 4;
      if (left + kEntryHeaderSize <= table.size()) stack.push_back({left});
    }
  }

  // `collected` currently holds in-order traversal; rebuild it as a sorted
  // list and let Layout() re-balance it deterministically.
  std::sort(collected.begin(), collected.end(),
            [](const std::unique_ptr<TreeNode>& a, const std::unique_ptr<TreeNode>& b) {
              return CompareNames(a->name, b->name) < 0;
            });
  dir->children.swap(collected);
  return Ok();
}

}  // namespace

uint64_t EntryLengthBytes(const std::string& name) {
  const uint64_t len = kEntryHeaderSize + name.size();
  return len + ((4 - (len % 4)) % 4);
}

int CompareNames(const std::string& a, const std::string& b) {
  const size_t n = std::min(a.size(), b.size());
  for (size_t i = 0; i < n; ++i) {
    char ca = a[i];
    char cb = b[i];
    if (ca >= 'a' && ca <= 'z') ca = static_cast<char>(ca - 'a' + 'A');
    if (cb >= 'a' && cb <= 'z') cb = static_cast<char>(cb - 'a' + 'A');
    if (ca < cb) return -1;
    if (ca > cb) return 1;
  }
  if (a.size() != b.size()) return a.size() < b.size() ? -1 : 1;
  if (a != b) return a < b ? -1 : 1;
  return 0;
}

bool IsValidEntryName(const std::string& name, std::string* why) {
  if (name.empty()) {
    if (why) *why = "empty file name";
    return false;
  }
  if (name.size() > 255) {
    if (why) *why = "file name longer than 255 bytes";
    return false;
  }
  if (name == "." || name == "..") {
    if (why) *why = "reserved name '" + name + "'";
    return false;
  }
  for (char c : name) {
    if (c == '/' || c == '\\') {
      if (why) *why = "file name contains a path separator";
      return false;
    }
    if (static_cast<unsigned char>(c) < 0x20) {
      if (why) *why = "file name contains a control character";
      return false;
    }
  }
  return true;
}

bool DecodeEntryHeader(const std::vector<uint8_t>& table, uint64_t offset, RawEntry* out) {
  if (offset + kEntryHeaderSize > table.size()) return false;
  const uint8_t* p = table.data() + offset;
  RawEntry raw;
  raw.left_word = LoadLe16(p);
  raw.right_word = LoadLe16(p + 2);
  if (raw.left_word == 0xFFFF && raw.right_word == 0xFFFF) return false;  // padding
  raw.start_sector = LoadLe32(p + 4);
  raw.file_size = LoadLe32(p + 8);
  raw.attributes = p[12];
  raw.name_length = p[13];
  if (raw.name_length == 0) return false;
  if (offset + kEntryHeaderSize + raw.name_length > table.size()) return false;
  raw.name = p + kEntryHeaderSize;
  *out = raw;
  return true;
}

IsoTree::IsoTree() { root_ = std::make_unique<TreeNode>(); }
IsoTree::~IsoTree() = default;

Status IsoTree::BuildFromListing(const std::vector<InputDir::Entry>& entries,
                                 const std::string& root_name) {
  root_ = std::make_unique<TreeNode>();
  root_->name = root_name.empty() ? "root" : root_name;
  root_->kind = NodeKind::Directory;
  root_->attributes = kAttributeDirectory;
  root_->table_sector = kXisoRootDirSector;

  Status st = AttachChildren(root_.get(), "", entries);
  if (!st.ok()) return st;

  uint64_t files = 0;
  uint64_t bytes = 0;
  Walk([&](const TreeNode& node) {
    if (node.kind == NodeKind::File) {
      ++files;  // empty files are legal XDVDFS entries and must be counted
      bytes += node.size;
    }
  });
  file_count_ = files;
  total_file_bytes_ = bytes;
  return Ok();
}

Status IsoTree::BuildFromImage(ImageSource& source) {
  root_ = std::make_unique<TreeNode>();
  root_->name = BaseName(source.name());
  if (root_->name.empty()) root_->name = "image";
  root_->kind = NodeKind::Directory;
  root_->attributes = kAttributeDirectory;
  root_->table_sector = source.root_dir_sector();

  ParseContext ctx;
  Status st = ParseDirectoryTable(source, source.root_dir_sector(), source.root_dir_size(),
                                  root_.get(), &ctx, 0);
  if (!st.ok()) return st;
  file_count_ = ctx.files;
  total_file_bytes_ = ctx.bytes;
  return Ok();
}

Status IsoTree::SortChildren(TreeNode* dir) {
  std::sort(dir->children.begin(), dir->children.end(),
            [](const std::unique_ptr<TreeNode>& a, const std::unique_ptr<TreeNode>& b) {
              return CompareNames(a->name, b->name) < 0;
            });
  for (size_t i = 1; i < dir->children.size(); ++i) {
    if (CompareNames(dir->children[i - 1]->name, dir->children[i]->name) == 0) {
      return Fail(Code::InvalidArgument,
                  "duplicate entry '" + dir->children[i]->name + "' in '" + dir->name + "'");
    }
  }
  for (auto& child : dir->children) {
    if (child->is_dir()) {
      Status st = SortChildren(child.get());
      if (!st.ok()) return st;
    }
  }
  return Ok();
}

void IsoTree::BalanceChildren(TreeNode* dir) {
  for (auto& child : dir->children) {
    if (child->is_dir()) BalanceChildren(child.get());
  }
  if (dir->children.size() <= 2) {
    for (auto& child : dir->children) {
      child->left_index = TreeNode::kNoChild;
      child->right_index = TreeNode::kNoChild;
    }
    if (dir->children.size() == 2) {
      dir->children[0]->left_index = TreeNode::kNoChild;
      dir->children[0]->right_index = 1;
      dir->children[1]->left_index = TreeNode::kNoChild;
      dir->children[1]->right_index = TreeNode::kNoChild;
    }
    return;
  }

  std::vector<std::unique_ptr<TreeNode>> sorted;
  sorted.swap(dir->children);
  std::vector<std::unique_ptr<TreeNode>> out;
  out.reserve(sorted.size());
  std::vector<std::pair<uint32_t, uint32_t>> links;
  links.reserve(sorted.size());
  BuildBalanced(&sorted, 0, sorted.size() - 1, &out, &links);

  for (size_t i = 0; i < out.size(); ++i) {
    out[i]->left_index = links[i].first;
    out[i]->right_index = links[i].second;
  }
  dir->children.swap(out);
}

void IsoTree::ComputeTable(TreeNode* dir) {
  uint64_t offset = 0;
  for (auto& child : dir->children) {
    const uint64_t len = EntryLengthBytes(child->name);
    if ((offset % kSectorSize) + len > kSectorSize) offset = RoundUp(offset, kSectorSize);
    child->entry_offset = offset;
    offset += len;
  }
  dir->table_size = RoundUp(offset, kSectorSize);
  if (dir->table_size == 0) dir->table_size = kSectorSize;  // empty dirs own a sector
  for (auto& child : dir->children) {
    if (child->is_dir()) ComputeTable(child.get());
  }
}

void IsoTree::AssignSectors(TreeNode* dir, uint64_t* current_sector) {
  dir->table_sector = *current_sector;
  *current_sector += NumSectors(dir->table_size);
  for (auto& child : dir->children) {
    if (!child->is_dir()) {
      child->start_sector = *current_sector;
      *current_sector += NumSectors(child->size);
    }
  }
  for (auto& child : dir->children) {
    if (child->is_dir()) AssignSectors(child.get(), current_sector);
  }
}

Status IsoTree::Layout(uint64_t start_sector) {
  if (!root_) return Fail(Code::Internal, "tree is not initialized");
  root_->kind = NodeKind::Directory;
  root_->attributes = kAttributeDirectory;

  Status st = SortChildren(root_.get());
  if (!st.ok()) return st;
  BalanceChildren(root_.get());
  st = Validate();
  if (!st.ok()) return st;

  ComputeTable(root_.get());
  uint64_t current = start_sector;
  AssignSectors(root_.get(), &current);
  image_size_ = RoundUp(current * kSectorSizeU64, kXisoFileModulus);
  if (image_size_ / kSectorSize > kMaxSectorNo) {
    return Fail(Code::LimitExceeded, "image exceeds the 2 TiB XDVDFS addressing limit");
  }
  return Ok();
}

Status IsoTree::Validate() const {
  if (!root_) return Fail(Code::Internal, "tree is not initialized");
  return ValidateNode(root_.get(), 0);
}

std::vector<uint8_t> BuildDirectoryTable(const TreeNode& dir) {
  if (dir.table_size == 0) return {};
  std::vector<uint8_t> table(static_cast<size_t>(dir.table_size), 0xFF);
  for (size_t i = 0; i < dir.children.size(); ++i) {
    const TreeNode& child = *dir.children[i];
    const uint64_t off = child.entry_offset;
    if (off + kEntryHeaderSize + child.name.size() > table.size()) continue;
    uint8_t* p = table.data() + off;
    const uint16_t left = child.left_index == TreeNode::kNoChild
                              ? 0
                              : static_cast<uint16_t>(dir.children[child.left_index]->entry_offset / 4);
    const uint16_t right =
        child.right_index == TreeNode::kNoChild
            ? 0
            : static_cast<uint16_t>(dir.children[child.right_index]->entry_offset / 4);
    StoreLe16(p, left);
    StoreLe16(p + 2, right);
    // Directories reference their own table sector, files reference data.
    const uint64_t sector = child.is_dir() ? child.table_sector : child.start_sector;
    StoreLe32(p + 4, static_cast<uint32_t>(sector));
    const uint32_t size_field =
        child.is_dir() ? static_cast<uint32_t>(child.table_size)
                       : static_cast<uint32_t>(child.size);
    StoreLe32(p + 8, size_field);
    p[12] = static_cast<uint8_t>(child.is_dir() ? kAttributeDirectory : kAttributeArchive);
    p[13] = static_cast<uint8_t>(child.name.size());
    std::memcpy(p + kEntryHeaderSize, child.name.data(), child.name.size());
  }
  return table;
}

}  // namespace xiso

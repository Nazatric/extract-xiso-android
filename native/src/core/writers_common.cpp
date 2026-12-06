// SPDX-License-Identifier: BSD-3-Clause
#include <algorithm>
#include <cstdio>
#include <cstring>

#include "core/image_source.h"
#include "core/image_writer.h"

namespace xiso {

// ------------------------------------------------------------------ PartWriter
PartWriter::PartWriter(OutputDir* dir, const std::string& base_name, const std::string& extension,
                       uint64_t part_limit, uint64_t preallocate_total)
    : dir_(dir),
      base_name_(base_name),
      extension_(extension),
      part_limit_(part_limit == 0 ? UINT64_MAX : part_limit),
      preallocate_total_(preallocate_total) {}

PartWriter::~PartWriter() = default;

Status PartWriter::EnsurePart(uint64_t logical_offset) {
  if (current_ != nullptr && (logical_offset - current_base_) < part_limit_) {
    return Ok();
  }
  Status st = CloseCurrent();
  if (!st.ok()) return st;
  current_base_ = logical_offset;
  current_size_ = 0;
  Part part;
  part.index = parts_.size();
  std::string name = base_name_ + "." + std::to_string(part.index + 1);
  if (!extension_.empty()) name += "." + extension_;
  part.rel_path = name;
  uint64_t hint = 0;
  if (preallocate_total_ > 0) {
    const uint64_t remaining = preallocate_total_ > logical_offset ? preallocate_total_ - logical_offset : 0;
    hint = std::min(part_limit_, remaining);
  }
  st = dir_->CreateFile(part.rel_path, hint, &current_);
  if (!st.ok()) return st;
  parts_.push_back(part);
  return Ok();
}

Status PartWriter::WriteAt(uint64_t offset, const void* data, size_t size) {
  const uint8_t* src = static_cast<const uint8_t*>(data);
  while (size > 0) {
    Status st = EnsurePart(offset);
    if (!st.ok()) return st;
    const uint64_t in_part = offset - current_base_;
    const uint64_t room = part_limit_ - in_part;
    const size_t take = static_cast<size_t>(std::min<uint64_t>(room, size));
    st = current_->WriteAt(in_part, src, take);
    if (!st.ok()) return st;
    parts_.back().size = std::max<uint64_t>(parts_.back().size, in_part + take);
    current_size_ = std::max(current_size_, in_part + take);
    bytes_written_ += take;
    offset += take;
    src += take;
    size -= take;
    if (size > 0) {
      st = CloseCurrent();
      if (!st.ok()) return st;
    }
  }
  return Ok();
}

Status PartWriter::CloseCurrent() {
  if (current_ == nullptr) return Ok();
  Status st = current_->Close();
  current_.reset();
  return st;
}

Status PartWriter::Finish() { return CloseCurrent(); }

// ------------------------------------------------------------------ XISO header
Status WriteXisoHeader(PartWriter* writer, const TreeNode& root, uint32_t volume_sectors,
                       uint64_t file_time, const std::string& tool_tag) {
  std::vector<uint8_t> header(static_cast<size_t>(kXisoHeaderOffset + kSectorSize), 0x00);

  // ECMA-119 primary volume descriptor at 0x8000.
  uint8_t* pvd = header.data() + kEcma119Start;
  pvd[0] = 0x01;
  std::memcpy(pvd + 1, "CD001", 5);
  pvd[6] = 0x01;
  StoreLe32(pvd + 80, volume_sectors);
  StoreBe32(pvd + 84, volume_sectors);
  const uint8_t volume_set[12] = {0x01, 0x00, 0x00, 0x01, 0x01, 0x00,
                                  0x00, 0x01, 0x00, 0x08, 0x08, 0x00};
  std::memcpy(pvd + 120, volume_set, sizeof(volume_set));
  std::memset(pvd + 190, 0x20, 813 - 190);
  static const char kZeroDate[17] = "0000000000000000";
  std::memcpy(pvd + 813, kZeroDate, 17);
  std::memcpy(pvd + 830, kZeroDate, 17);
  std::memcpy(pvd + 847, kZeroDate, 17);
  std::memcpy(pvd + 864, kZeroDate, 17);
  pvd[881] = 0x01;
  // Volume descriptor set terminator in the next sector.
  uint8_t* term = header.data() + kEcma119Start + kSectorSize;
  term[0] = 0xFF;
  std::memcpy(term + 1, "CD001", 5);
  term[6] = 0x01;

  // Optimized tag makes the image recognisable to extract-xiso and XGDTool.
  if (!tool_tag.empty() && kXisoOptimizedTagOffset + tool_tag.size() <= header.size()) {
    std::memcpy(header.data() + kXisoOptimizedTagOffset, tool_tag.data(),
                std::min<size_t>(tool_tag.size(), kXisoOptimizedTagLen));
  }

  // Root directory descriptor.
  uint8_t* magic = header.data() + kXisoHeaderOffset;
  std::memcpy(magic, kXdvdfsMagic, kXisoMagicLen);
  StoreLe32(magic + 20, static_cast<uint32_t>(root.table_sector));
  StoreLe32(magic + 24, static_cast<uint32_t>(root.table_size));
  StoreLe64(magic + 28, file_time);
  std::memcpy(magic + 36 + 0x7C8, kXdvdfsMagic, kXisoMagicLen);

  return writer->WriteAt(0, header.data(), header.size());
}

// ------------------------------------------------------------- streams: image
ImageSectorStream::ImageSectorStream(ImageSource* source, uint64_t limit_sectors)
    : source_(source),
      total_sectors_(limit_sectors == 0 ? source->filesystem_end_sector() : limit_sectors) {
  if (total_sectors_ > source->sector_count()) total_sectors_ = source->sector_count();
}

Status ImageSectorStream::Read(uint64_t start_sector, uint32_t count, void* out) {
  if (start_sector >= total_sectors_) {
    std::memset(out, 0x00, static_cast<size_t>(count) * kSectorSize);
    return Ok();
  }
  const uint64_t available = std::min<uint64_t>(count, total_sectors_ - start_sector);
  Status st = source_->ReadSectors(start_sector, static_cast<uint32_t>(available), out);
  if (!st.ok()) return st;
  if (available < count) {
    std::memset(static_cast<uint8_t*>(out) + available * kSectorSize, 0x00,
                static_cast<size_t>(count - available) * kSectorSize);
  }
  return Ok();
}

// -------------------------------------------------------------- streams: tree
TreeSectorStream::TreeSectorStream(std::unique_ptr<NodeDataProvider> files, IsoTree* tree,
                                   uint32_t volume_sectors, uint64_t file_time,
                                   const std::string& tool_tag)
    : files_(std::move(files)),
      tree_(tree),
      volume_sectors_(volume_sectors),
      file_time_(file_time),
      tool_tag_(tool_tag) {
  header_.resize(static_cast<size_t>(kXisoHeaderOffset + kSectorSize), 0x00);

  uint8_t* pvd = header_.data() + kEcma119Start;
  pvd[0] = 0x01;
  std::memcpy(pvd + 1, "CD001", 5);
  pvd[6] = 0x01;
  StoreLe32(pvd + 80, volume_sectors_);
  StoreBe32(pvd + 84, volume_sectors_);
  const uint8_t volume_set[12] = {0x01, 0x00, 0x00, 0x01, 0x01, 0x00,
                                  0x00, 0x01, 0x00, 0x08, 0x08, 0x00};
  std::memcpy(pvd + 120, volume_set, sizeof(volume_set));
  std::memset(pvd + 190, 0x20, 813 - 190);
  static const char kZeroDate[17] = "0000000000000000";
  std::memcpy(pvd + 813, kZeroDate, 17);
  std::memcpy(pvd + 830, kZeroDate, 17);
  std::memcpy(pvd + 847, kZeroDate, 17);
  std::memcpy(pvd + 864, kZeroDate, 17);
  pvd[881] = 0x01;
  uint8_t* term = header_.data() + kEcma119Start + kSectorSize;
  term[0] = 0xFF;
  std::memcpy(term + 1, "CD001", 6);
  term[6] = 0x01;

  if (!tool_tag_.empty() && kXisoOptimizedTagOffset + tool_tag_.size() <= header_.size()) {
    std::memcpy(header_.data() + kXisoOptimizedTagOffset, tool_tag_.data(),
                std::min<size_t>(tool_tag_.size(), kXisoOptimizedTagLen));
  }

  uint8_t* magic = header_.data() + kXisoHeaderOffset;
  std::memcpy(magic, kXdvdfsMagic, kXisoMagicLen);
  StoreLe32(magic + 20, static_cast<uint32_t>(tree_->root()->table_sector));
  StoreLe32(magic + 24, static_cast<uint32_t>(tree_->root()->table_size));
  StoreLe64(magic + 28, file_time_);
  std::memcpy(magic + 36 + 0x7C8, kXdvdfsMagic, kXisoMagicLen);

  tree_->Walk([&](const TreeNode& node) {
    if (node.kind == NodeKind::Directory) {
      directory_cache_[node.table_sector] = BuildDirectoryTable(node);
    } else if (node.size > 0) {
      FileRange range;
      range.node = &node;
      range.first_sector = node.start_sector;
      range.sector_count = NumSectors(node.size);
      files_by_sector_[node.start_sector] = range;
    }
  });
  total_sectors_ = tree_->total_sectors();
}

uint64_t TreeSectorStream::total_sectors() const { return total_sectors_; }

Status TreeSectorStream::MaterialiseDirectory(const TreeNode& dir, uint64_t sector, uint8_t* out,
                                              uint32_t* sectors_written) {
  const auto it = directory_cache_.find(sector);
  const uint32_t count = static_cast<uint32_t>(NumSectors(dir.table_size));
  *sectors_written = count;
  if (it == directory_cache_.end()) {
    std::memset(out, 0xFF, static_cast<size_t>(count) * kSectorSize);
    return Ok();
  }
  const std::vector<uint8_t>& table = it->second;
  std::memcpy(out, table.data(), std::min<size_t>(table.size(), static_cast<size_t>(count) * kSectorSize));
  if (table.size() < static_cast<size_t>(count) * kSectorSize) {
    std::memset(out + table.size(), 0xFF, static_cast<size_t>(count) * kSectorSize - table.size());
  }
  return Ok();
}

Status TreeSectorStream::Read(uint64_t start_sector, uint32_t count, void* out) {
  uint8_t* dst = static_cast<uint8_t*>(out);
  const uint64_t end = start_sector + count;
  std::memset(dst, 0x00, static_cast<size_t>(count) * kSectorSize);

  // Header block (0 .. 0x11 sectors; header is exactly 0x11000 bytes).
  const uint64_t header_sectors = header_.size() / kSectorSize;
  if (start_sector < header_sectors) {
    const uint64_t from = start_sector;
    const uint64_t to = std::min<uint64_t>(header_sectors, end);
    std::memcpy(dst, header_.data() + from * kSectorSize,
                static_cast<size_t>((to - from) * kSectorSize));
  }

  // Directory tables.
  for (const auto& entry : directory_cache_) {
    const TreeNode* dir = nullptr;
    tree_->Walk([&](const TreeNode& node) {
      if (dir == nullptr && node.kind == NodeKind::Directory && node.table_sector == entry.first) {
        dir = &node;
      }
    });
    if (dir == nullptr) continue;
    const uint64_t first = dir->table_sector;
    const uint64_t sectors = NumSectors(dir->table_size);
    if (end <= first || start_sector >= first + sectors) continue;
    const uint64_t from = std::max(first, start_sector);
    const uint64_t to = std::min(first + sectors, end);
    std::memcpy(dst + (from - start_sector) * kSectorSize,
                entry.second.data() + (from - first) * kSectorSize,
                static_cast<size_t>((to - from) * kSectorSize));
  }

  // File data (streamed straight from the source image, no staging copy).
  auto it = files_by_sector_.upper_bound(start_sector);
  if (it != files_by_sector_.begin()) --it;
  for (; it != files_by_sector_.end() && it->first < end; ++it) {
    const FileRange& range = it->second;
    const uint64_t file_start = range.first_sector;
    const uint64_t file_end = range.first_sector + range.sector_count;
    if (file_end <= start_sector) continue;
    const uint64_t from = std::max(file_start, start_sector);
    const uint64_t to = std::min(file_end, end);
    if (to <= from) continue;

    const TreeNode* node = range.node;
    const uint64_t skip_bytes = (from - file_start) * kSectorSizeU64;
    const uint64_t wanted = (to - from) * kSectorSizeU64;
    const uint64_t remaining_in_file = node->size > skip_bytes ? node->size - skip_bytes : 0;
    const uint64_t copy_bytes = std::min(wanted, remaining_in_file);

    if (copy_bytes > 0) {
      if (files_ == nullptr) return Fail(Code::Internal, "no file data provider");
      Status st = files_->Read(*node, skip_bytes, static_cast<size_t>(copy_bytes),
                               dst + (from - start_sector) * kSectorSize);
      if (!st.ok()) return st;
    }
    // Remainder of the last sector and padding keep the 0xFF fill convention.
    if (wanted > copy_bytes) {
      std::memset(dst + (from - start_sector) * kSectorSize + copy_bytes, 0xFF,
                  static_cast<size_t>(wanted - copy_bytes));
    }
  }
  return Ok();
}

namespace {

class ImageDataProvider : public NodeDataProvider {
 public:
  explicit ImageDataProvider(ImageSource* source) : source_(source) {}
  Status Read(const TreeNode& node, uint64_t offset, size_t size, void* out) override {
    return source_->ReadStream(node.source_offset + offset, size, out);
  }

 private:
  ImageSource* source_;
};

class FolderDataProvider : public NodeDataProvider {
 public:
  explicit FolderDataProvider(InputDir* input) : input_(input) {}
  Status Read(const TreeNode& node, uint64_t offset, size_t size, void* out) override {
    if (cached_path_ != node.source_path || !cached_) {
      cached_.reset();
      Status st = input_->OpenFile(node.source_path, &cached_);
      if (!st.ok()) return st;
      cached_path_ = node.source_path;
    }
    return cached_->ReadAt(offset, size, out);
  }

 private:
  InputDir* input_;
  std::unique_ptr<FileReader> cached_;
  std::string cached_path_;
};

}  // namespace

std::unique_ptr<NodeDataProvider> MakeImageDataProvider(ImageSource* source) {
  return std::unique_ptr<NodeDataProvider>(new ImageDataProvider(source));
}

std::unique_ptr<NodeDataProvider> MakeFolderDataProvider(InputDir* input) {
  return std::unique_ptr<NodeDataProvider>(new FolderDataProvider(input));
}

}  // namespace xiso

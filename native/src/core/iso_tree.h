// SPDX-License-Identifier: BSD-3-Clause
//
// XDVDFS (Xbox DVD file system) in-memory model shared by every writer.
//
// A directory is stored on disc as a binary tree of entries.  Each entry holds
// byte offsets (divided by four) to its left and right siblings relative to the
// start of the containing directory table.  This module builds such a tree from
// either a host/SAF directory listing or an existing image, computes every
// directory table offset, and lays out file sectors exactly like extract-xiso
// and XGDTool do, so images produced here are byte compatible with both.
#pragma once

#include <memory>
#include <string>
#include <vector>

#include "core/common.h"
#include "core/io.h"

namespace xiso {

class ImageSource;

enum class NodeKind { File, Directory };

struct TreeNode {
  std::string name;  // file name without path separators, exactly as stored
  NodeKind kind = NodeKind::File;
  uint64_t size = 0;           // real byte size (files only)
  uint64_t source_offset = 0;  // absolute offset in the source image (files only)
  std::string source_path;     // relative path inside a source folder (files only)

  // Layout (filled by IsoTree::Layout).
  uint64_t table_sector = 0;  // first sector of this directory table
  uint64_t table_size = 0;    // byte size of this directory table (sector aligned)
  uint64_t entry_offset = 0;  // byte offset of this entry inside its parent table
  uint64_t start_sector = 0;  // first sector of file data (files only)
  uint32_t attributes = 0;
  uint32_t left_index = kNoChild;   // index into `children` (prefix order)
  uint32_t right_index = kNoChild;  // index into `children` (prefix order)

  static constexpr uint32_t kNoChild = 0xFFFFFFFFu;

  // Prefix order: children[0] is the subtree root, its left subtree follows,
  // then its right subtree.
  std::vector<std::unique_ptr<TreeNode>> children;

  bool is_dir() const { return kind == NodeKind::Directory; }
};

class IsoTree {
 public:
  IsoTree();
  ~IsoTree();
  IsoTree(const IsoTree&) = delete;
  IsoTree& operator=(const IsoTree&) = delete;

  // Builds a tree from an already listed directory.  Paths use '/' separators
  // and carry no leading slash.  `root_name` is diagnostics only.
  Status BuildFromListing(const std::vector<InputDir::Entry>& entries, const std::string& root_name);

  // Builds a tree by parsing the XDVDFS structures of an opened image.
  Status BuildFromImage(ImageSource& source);

  TreeNode* root() { return root_.get(); }
  const TreeNode* root() const { return root_.get(); }

  // Sorts children, balances the trees, computes directory table offsets and
  // assigns file sectors starting at `start_sector`.
  Status Layout(uint64_t start_sector);

  uint64_t image_size() const { return image_size_; }
  uint64_t total_sectors() const { return image_size_ / kSectorSize; }
  uint64_t total_file_bytes() const { return total_file_bytes_; }
  uint64_t file_count() const { return file_count_; }

  Status Validate() const;

  template <typename Fn>
  void Walk(Fn fn) const {
    WalkNode(root_.get(), fn);
  }

 private:
  template <typename Fn>
  static void WalkNode(const TreeNode* node, Fn& fn) {
    fn(*node);
    for (const auto& child : node->children) WalkNode(child.get(), fn);
  }

  Status SortChildren(TreeNode* dir);
  void BalanceChildren(TreeNode* dir);
  void ComputeTable(TreeNode* dir);
  void AssignSectors(TreeNode* dir, uint64_t* current_sector);

  std::unique_ptr<TreeNode> root_;
  uint64_t image_size_ = 0;
  uint64_t total_file_bytes_ = 0;
  uint64_t file_count_ = 0;
};

// Case-insensitive ASCII comparison with an ordinal tie break.
int CompareNames(const std::string& a, const std::string& b);

// Validates a name that will be written into directory tables.
bool IsValidEntryName(const std::string& name, std::string* why);

// Byte length of a directory entry including name padding.
uint64_t EntryLengthBytes(const std::string& name);

// One encoded directory entry (offsets relative to the table start).
struct EncodedEntry {
  uint64_t offset = 0;
  uint16_t left_offset = 0;   // in 32-bit words
  uint16_t right_offset = 0;  // in 32-bit words
  uint32_t start_sector = 0;
  uint32_t file_size = 0;
  uint8_t attributes = 0;
  std::string name;
};

// Serialises the whole directory table of `dir` (padded with 0xFF to
// `dir.table_size` bytes).  Requires a completed Layout().
std::vector<uint8_t> BuildDirectoryTable(const TreeNode& dir);

// Reads one raw directory entry out of a table buffer.
struct RawEntry {
  uint16_t left_word = 0;
  uint16_t right_word = 0;
  uint32_t start_sector = 0;
  uint32_t file_size = 0;
  uint8_t attributes = 0;
  uint8_t name_length = 0;
  const uint8_t* name = nullptr;
};

bool DecodeEntryHeader(const std::vector<uint8_t>& table, uint64_t offset, RawEntry* out);

}  // namespace xiso

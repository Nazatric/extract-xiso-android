// SPDX-License-Identifier: BSD-3-Clause
//
// Write-side abstraction.  Every writer consumes one flattened sector stream
// (either freshly laid out from a folder or copied through from an existing
// image) and never materialises more than a few MiB of it in memory.
#pragma once

#include <map>
#include <memory>
#include <string>
#include <vector>

#include "core/common.h"
#include "core/io.h"
#include "core/iso_tree.h"
#include "core/job.h"

namespace xiso {

// Provides the flattened sector stream for a write job.
class SectorStream {
 public:
  virtual ~SectorStream() = default;
  // Sector count of the flat stream (includes header sectors).
  virtual uint64_t total_sectors() const = 0;
  // Reads `count` sectors at `start_sector` into `out`.
  virtual Status Read(uint64_t start_sector, uint32_t count, void* out) = 0;
};

// 1..N output files ("part" split support: a new part is started whenever the
// current one would exceed `part_limit`, mirroring the 0xFF000000 split point
// used for FAT32 memory cards).
class PartWriter {
 public:
  struct Part {
    uint64_t index = 0;
    std::string rel_path;
    uint64_t size = 0;
  };

  PartWriter(OutputDir* dir, const std::string& base_name, const std::string& extension,
             uint64_t part_limit, uint64_t preallocate_total);
  ~PartWriter();

  // Writes `size` bytes for the logical stream offset `offset`.  Offsets must
  // be applied in ascending order for the appended parts to stay sequential;
  // random access inside the current part is supported.
  Status WriteAt(uint64_t offset, const void* data, size_t size);
  Status Finish();
  const std::vector<Part>& parts() const { return parts_; }
  uint64_t bytes_written() const { return bytes_written_; }

 private:
  Status EnsurePart(uint64_t logical_offset);
  Status CloseCurrent();

  OutputDir* dir_;
  std::string base_name_;
  std::string extension_;
  uint64_t part_limit_;
  uint64_t preallocate_total_;
  std::vector<Part> parts_;
  std::unique_ptr<FileWriter> current_;
  uint64_t current_base_ = 0;  // logical offset where the current part starts
  uint64_t current_size_ = 0;
  uint64_t bytes_written_ = 0;
};

// Writes the canonical XDVDFS header (2 MiB: reserved area, ECMA-119 volume
// descriptors, magic, root directory reference, timestamp) at offset 0.
Status WriteXisoHeader(class PartWriter* writer, const TreeNode& root, uint32_t volume_sectors,
                       uint64_t file_time, const std::string& tool_tag);

// Writer interface.
class ImageWriter {
 public:
  virtual ~ImageWriter() = default;
  virtual Status Write(SectorStream& stream, const IsoTree& tree, OutputDir* output,
                       ProgressSink* sink) = 0;
  // Verification hook invoked after Write(); must re-open the produced artefact.
  virtual Status Verify(OutputDir* output) = 0;
};

struct WriteOptions {
  int compression_level = 0;  // 0 = format default (1..3 UI tiers mapped per format)
  bool split = false;         // split at the FAT32 friendly boundary
  bool scrub = true;          // replace unused sectors with zeros
  bool keep_system_update = true;
  std::string tool_tag = "in!xiso!android";
};

std::unique_ptr<ImageWriter> MakeXisoWriter(const WriteOptions& options, const std::string& base_name);
std::unique_ptr<ImageWriter> MakeGodWriter(const WriteOptions& options, const std::string& base_name,
                                           bool xbox360_title, uint32_t title_id);
std::unique_ptr<ImageWriter> MakeCciWriter(const WriteOptions& options, const std::string& base_name);
std::unique_ptr<ImageWriter> MakeCsoWriter(const WriteOptions& options, const std::string& base_name);
std::unique_ptr<ImageWriter> MakeZarWriter(const WriteOptions& options, const std::string& base_name);

// Extractor: walks an IsoTree and writes it to an OutputDir.
Status ExtractTree(ImageSource& source, IsoTree& tree, OutputDir* output, ProgressSink* sink,
                   bool skip_system_update);

// Streaming sector source for a pre-existing raw image.
class ImageSectorStream : public SectorStream {
 public:
  // `limit_sectors` == 0 means "to the end of the filesystem".
  ImageSectorStream(ImageSource* source, uint64_t limit_sectors);
  uint64_t total_sectors() const override { return total_sectors_; }
  Status Read(uint64_t start_sector, uint32_t count, void* out) override;

 private:
  ImageSource* source_;
  uint64_t total_sectors_;
};

// Supplies the bytes of one file referenced by a tree node.
class NodeDataProvider {
 public:
  virtual ~NodeDataProvider() = default;
  virtual Status Read(const TreeNode& node, uint64_t offset, size_t size, void* out) = 0;
};

// File bytes come from an opened disc image (strip / re-pack).
std::unique_ptr<NodeDataProvider> MakeImageDataProvider(ImageSource* source);
// File bytes come from a source folder (build from extracted game).
std::unique_ptr<NodeDataProvider> MakeFolderDataProvider(InputDir* input);

// Streaming sector source built from a tree (header + directory tables + data).
class TreeSectorStream : public SectorStream {
 public:
  TreeSectorStream(std::unique_ptr<NodeDataProvider> files, IsoTree* tree, uint32_t volume_sectors,
                   uint64_t file_time, const std::string& tool_tag);
  uint64_t total_sectors() const override;
  Status Read(uint64_t start_sector, uint32_t count, void* out) override;

 private:
  Status MaterialiseDirectory(const TreeNode& dir, uint64_t sector, uint8_t* out,
                              uint32_t* sectors_written);

  std::unique_ptr<NodeDataProvider> files_;
  IsoTree* tree_;
  uint32_t volume_sectors_;
  uint64_t file_time_;
  std::string tool_tag_;
  std::vector<uint8_t> header_;
  std::map<uint64_t, std::vector<uint8_t>> directory_cache_;
  struct FileRange {
    const TreeNode* node = nullptr;
    uint64_t first_sector = 0;
    uint64_t sector_count = 0;
  };
  std::map<uint64_t, FileRange> files_by_sector_;
  uint64_t total_sectors_ = 0;
};

}  // namespace xiso

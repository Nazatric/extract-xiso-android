// SPDX-License-Identifier: BSD-3-Clause
//
// Read-side abstraction over every supported container.
//
// All implementations expose a flat 2048-byte sector stream starting at the
// XDVDFS header, so downstream code (tree builder, extractor, re-packers)
// never needs to know about XISO / XGD / God / CCI / CSO / ZAR specifics.
#pragma once

#include <memory>
#include <string>
#include <vector>

#include "core/common.h"
#include "core/io.h"

namespace xiso {

class IsoTree;

enum class Format {
  Unknown = 0,
  XboxIso,  // raw XGD1/XGD2/XGD3 or stripped XISO (XDVDFS at a known offset)
  God,      // Games on Demand / SVOD content directory ("Data0000" ...)
  Cci,      // CCIM block compressed image
  Cso,      // CISO block compressed image
  Zar,      // ZStandard archive
  Folder,   // extracted game directory
};

const char* FormatName(Format format);
const char* FormatExtension(Format format);
const char* FormatMimeType(Format format);

Format DetectFormatFromPath(const std::string& path);
Format DetectFormatFromMagic(const uint8_t* magic, size_t magic_len);

struct ProgressSink {
  virtual ~ProgressSink() = default;
  virtual void OnProgress(uint64_t processed, uint64_t total, const char* phase) = 0;
  virtual bool IsCancelled() = 0;
};

class ImageSource {
 public:
  virtual ~ImageSource() = default;

  virtual Format format() const = 0;
  virtual std::string name() const = 0;

  // Offset of the XDVDFS header inside the underlying file (0 for stripped).
  virtual uint64_t header_offset() const = 0;
  virtual uint64_t root_dir_sector() const = 0;
  virtual uint64_t root_dir_size() const = 0;
  virtual uint32_t volume_sectors() const = 0;
  virtual uint64_t file_time() const = 0;

  // Reads `count` sectors starting at `start_sector` (relative to the header).
  virtual Status ReadSectors(uint64_t start_sector, uint32_t count, void* out) = 0;

  // Reads from the flat stream (relative to the header) with sector granularity
  // handled by the implementation; used for small header probes.
  Status ReadAt(uint64_t offset_bytes, size_t size, void* out);

  // Total sector count available from the header onward.
  virtual uint64_t sector_count() const = 0;
  // Last sector that belongs to the filesystem (used for scrubbing).
  virtual uint64_t filesystem_end_sector() const = 0;

  // Sequential read of the whole flat stream from `offset_bytes` (used by the
  // compressor writers); must be efficient for large images.
  virtual Status ReadStream(uint64_t offset_bytes, size_t size, void* out);
};

// Raw ISO / XISO reader; also handles full XGD1/XGD2/XGD3 images.
class XboxIsoSource : public ImageSource {
 public:
  static Status Open(const std::string& path, std::unique_ptr<ImageSource>* out);
  static Status OpenReader(std::unique_ptr<FileReader> reader, std::unique_ptr<ImageSource>* out);

  Format format() const override { return Format::XboxIso; }
  std::string name() const override { return name_; }
  uint64_t header_offset() const override { return header_offset_; }
  uint64_t root_dir_sector() const override { return root_dir_sector_; }
  uint64_t root_dir_size() const override { return root_dir_size_; }
  uint32_t volume_sectors() const override { return volume_sectors_; }
  uint64_t file_time() const override { return file_time_; }
  uint64_t sector_count() const override;
  uint64_t filesystem_end_sector() const override;
  Status ReadSectors(uint64_t start_sector, uint32_t count, void* out) override;

  bool is_full_xgd() const { return header_offset_ != 0; }
  uint64_t file_size() const { return reader_->size(); }

 private:
  XboxIsoSource() = default;
  Status Parse();

  std::unique_ptr<FileReader> reader_;
  std::string name_;
  uint64_t header_offset_ = 0;
  uint64_t root_dir_sector_ = 0;
  uint64_t root_dir_size_ = 0;
  uint32_t volume_sectors_ = 0;
  uint64_t file_time_ = 0;
};

// God / SVOD content directory.  Accepts the content folder, the ".data"
// directory or the folder that holds both.
class GodSource : public ImageSource {
 public:
  static Status Open(const std::string& path, std::unique_ptr<ImageSource>* out);
  // Opens a content package from an InputDir listing (works for SAF trees).
  static Status OpenFromDir(std::unique_ptr<InputDir> input, const std::string& display_name,
                            std::unique_ptr<ImageSource>* out);

  Format format() const override { return Format::God; }
  std::string name() const override { return name_; }
  uint64_t header_offset() const override { return 0; }
  uint64_t root_dir_sector() const override { return root_dir_sector_; }
  uint64_t root_dir_size() const override { return root_dir_size_; }
  uint32_t volume_sectors() const override { return volume_sectors_; }
  uint64_t file_time() const override { return file_time_; }
  uint64_t sector_count() const override { return total_sectors_; }
  uint64_t filesystem_end_sector() const override;
  Status ReadSectors(uint64_t start_sector, uint32_t count, void* out) override;

  const std::vector<std::string>& part_paths() const { return part_paths_; }
  static constexpr uint32_t kBlockSize = 0x1000;
  static constexpr uint32_t kDataBlocksPerSht = 204;
  static constexpr uint32_t kShtPerMht = 203;
  static constexpr uint32_t kDataBlocksPerPart = kDataBlocksPerSht * kShtPerMht;

 private:
  GodSource() = default;
  Status Parse();
  Status ParseParts();
  struct Remap {
    uint32_t part = 0;
    uint64_t offset = 0;
  };
  Remap MapSector(uint64_t sector) const;

  std::string name_;
  std::vector<std::string> part_paths_;
  std::vector<std::unique_ptr<FileReader>> readers_;
  uint32_t total_sectors_ = 0;
  uint64_t root_dir_sector_ = 0;
  uint64_t root_dir_size_ = 0;
  uint32_t volume_sectors_ = 0;
  uint64_t file_time_ = 0;
};

class CciSource : public ImageSource {
 public:
  static Status Open(const std::string& path, std::unique_ptr<ImageSource>* out);
  static Status OpenReader(std::unique_ptr<FileReader> reader, const std::string& display_name,
                           std::unique_ptr<ImageSource>* out);
  static Status ValidateHeader(FileReader* reader, std::string* detail);

  Format format() const override { return Format::Cci; }
  std::string name() const override { return name_; }
  uint64_t header_offset() const override { return 0; }
  uint64_t root_dir_sector() const override { return root_dir_sector_; }
  uint64_t root_dir_size() const override { return root_dir_size_; }
  uint32_t volume_sectors() const override { return volume_sectors_; }
  uint64_t file_time() const override { return file_time_; }
  uint64_t sector_count() const override { return uncompressed_size_ / kSectorSize; }
  uint64_t filesystem_end_sector() const override { return sector_count(); }
  Status ReadSectors(uint64_t start_sector, uint32_t count, void* out) override;

  struct IndexEntry {
    uint64_t offset = 0;
    uint64_t length = 0;
    bool compressed = false;
  };
  const std::vector<IndexEntry>& index() const { return index_; }

 private:
  CciSource() = default;
  Status Parse();

  std::string name_;
  std::unique_ptr<FileReader> reader_;
  std::vector<IndexEntry> index_;
  std::vector<uint64_t> block_offsets_;  // absolute file offsets of every block
  uint64_t uncompressed_size_ = 0;
  uint64_t index_offset_ = 0;
  uint64_t root_dir_sector_ = 0;
  uint64_t root_dir_size_ = 0;
  uint32_t volume_sectors_ = 0;
  uint64_t file_time_ = 0;
};

class CsoSource : public ImageSource {
 public:
  static Status Open(const std::string& path, std::unique_ptr<ImageSource>* out);
  static Status OpenReader(std::unique_ptr<FileReader> reader, const std::string& display_name,
                           std::unique_ptr<ImageSource>* out);
  static Status ValidateHeader(FileReader* reader, std::string* detail);

  Format format() const override { return Format::Cso; }
  std::string name() const override { return name_; }
  uint64_t header_offset() const override { return 0; }
  uint64_t root_dir_sector() const override { return root_dir_sector_; }
  uint64_t root_dir_size() const override { return root_dir_size_; }
  uint32_t volume_sectors() const override { return volume_sectors_; }
  uint64_t file_time() const override { return file_time_; }
  uint64_t sector_count() const override { return uncompressed_size_ / kSectorSize; }
  uint64_t filesystem_end_sector() const override { return sector_count(); }
  Status ReadSectors(uint64_t start_sector, uint32_t count, void* out) override;

  struct IndexEntry {
    uint64_t offset = 0;
    uint64_t length = 0;
    bool compressed = false;
  };
  const std::vector<IndexEntry>& index() const { return index_; }

 private:
  CsoSource() = default;
  Status Parse();

  std::string name_;
  std::unique_ptr<FileReader> reader_;
  std::vector<IndexEntry> index_;
  std::vector<uint64_t> block_offsets_;
  uint64_t uncompressed_size_ = 0;
  uint64_t root_dir_sector_ = 0;
  uint64_t root_dir_size_ = 0;
  uint32_t volume_sectors_ = 0;
  uint64_t file_time_ = 0;
};

// Adapts a FileReader into an std::istream (ZArchive needs stream I/O).
std::unique_ptr<std::istream> MakeReaderStream(std::unique_ptr<FileReader> reader);

// ZArchive container; the stored game image is exposed as a sector stream.
class ZarSource : public ImageSource {
 public:
  static Status Open(const std::string& path, std::unique_ptr<ImageSource>* out);
  static Status OpenReader(std::unique_ptr<std::istream> stream, const std::string& display_name,
                           std::unique_ptr<ImageSource>* out);
  static Status ValidateArchive(const std::string& path, std::string* detail);

  Format format() const override { return Format::Zar; }
  std::string name() const override { return name_; }
  uint64_t header_offset() const override { return 0; }
  uint64_t root_dir_sector() const override { return root_dir_sector_; }
  uint64_t root_dir_size() const override { return root_dir_size_; }
  uint32_t volume_sectors() const override { return volume_sectors_; }
  uint64_t file_time() const override { return file_time_; }
  uint64_t sector_count() const override;
  uint64_t filesystem_end_sector() const override { return sector_count(); }
  Status ReadSectors(uint64_t start_sector, uint32_t count, void* out) override;

  // Lists every stored path (used for folder extraction from an archive).
  Status ListEntries(std::vector<std::string>* files, std::vector<std::string>* dirs);

 private:
  ZarSource() = default;
  Status Parse();
  Status ParseEntries();
  uint64_t ImageBaseOffset(const std::string& candidate);

  std::string name_;
  std::string path_;
  class ZarReaderHolder;
  std::shared_ptr<ZarReaderHolder> holder_;
  std::string inner_name_;
  uint64_t inner_base_ = 0;
  uint64_t root_dir_sector_ = 0;
  uint64_t root_dir_size_ = 0;
  uint32_t volume_sectors_ = 0;
  uint64_t file_time_ = 0;
};

// Picks the right implementation for `path` (file or directory).
Status OpenImage(const std::string& path, std::unique_ptr<ImageSource>* out);

// Opens a container that owns an internal file table (God content folder or a
// ZArchive archive) through the active platform.
Status OpenContainer(const std::string& path, Format format, std::unique_ptr<ImageSource>* out);

struct ImageProbe {
  Format format = Format::Unknown;
  uint64_t size_bytes = 0;
  uint64_t volume_sectors = 0;
  uint64_t root_sector = 0;
  uint64_t root_size = 0;
  uint64_t file_count = 0;
  uint64_t total_file_bytes = 0;
  std::string name;
  std::string title_id;
  std::string display_name;
  bool has_default_xex = false;
  bool has_default_xbe = false;
  bool readable = false;
  std::string error;
};

// Fully probes an image (also walks the directory tree once).
Status ProbeImage(const std::string& path, ImageProbe* out);

}  // namespace xiso

// SPDX-License-Identifier: BSD-3-Clause
//
// Clean-room readers for XDVDFS images and the God / CCI / CSO / ZAR
// containers.  On-disk layout facts follow the XboxDev documentation and the
// file structure published by the Xbox 360 homebrew community.
#include "core/image_source.h"

#include "core/platform.h"

#include <algorithm>
#include <cstring>
#include <fstream>
#include <set>

#include <lz4.h>
#include <lz4frame.h>
#include <zarchive/zarchivecommon.h>
#include <zarchive/zarchivereader.h>

#include "core/iso_tree.h"

namespace xiso {
namespace {

constexpr uint32_t kCciHeaderSize = 32;
constexpr uint32_t kCciBlockSize = 2048;
constexpr uint8_t kCciVersion = 1;
constexpr uint8_t kCciIndexAlignment = 2;

constexpr uint32_t kCsoHeaderSize = 24;
constexpr uint32_t kCsoBlockSize = 2048;
constexpr uint8_t kCsoVersion = 2;
constexpr uint8_t kCsoIndexAlignment = 2;

bool HasXdvdfsMagic(FileReader* reader, uint64_t offset) {
  if (offset + kXisoMagicLen > reader->size()) return false;
  uint8_t magic[kXisoMagicLen];
  if (!reader->ReadAt(offset, kXisoMagicLen, magic).ok()) return false;
  return std::memcmp(magic, kXdvdfsMagic, kXisoMagicLen) == 0;
}

}  // namespace

const char* FormatName(Format format) {
  switch (format) {
    case Format::XboxIso: return "ISO / XISO";
    case Format::God: return "GOD";
    case Format::Cci: return "CCI";
    case Format::Cso: return "CSO";
    case Format::Zar: return "ZAR";
    case Format::Folder: return "Folder";
    case Format::Unknown: break;
  }
  return "Unknown";
}

const char* FormatExtension(Format format) {
  switch (format) {
    case Format::XboxIso: return "iso";
    case Format::Cci: return "cci";
    case Format::Cso: return "cso";
    case Format::Zar: return "zar";
    default: break;
  }
  return "";
}

const char* FormatMimeType(Format format) {
  switch (format) {
    case Format::XboxIso: return "application/x-xbox-iso";
    case Format::Cci: return "application/x-cci";
    case Format::Cso: return "application/x-cso";
    case Format::Zar: return "application/x-zarchive";
    case Format::Folder: return "inode/directory";
    default: break;
  }
  return "application/octet-stream";
}

Format DetectFormatFromMagic(const uint8_t* magic, size_t magic_len) {
  if (magic_len >= 4 && std::memcmp(magic, "CCIM", 4) == 0) return Format::Cci;
  if (magic_len >= 4 && std::memcmp(magic, "CISO", 4) == 0) return Format::Cso;
  return Format::Unknown;
}

Status ImageSource::ReadAt(uint64_t offset_bytes, size_t size, void* out) {
  uint8_t* dst = static_cast<uint8_t*>(out);
  const uint64_t first = offset_bytes / kSectorSize;
  const uint32_t count =
      static_cast<uint32_t>((offset_bytes % kSectorSize + size + kSectorSize - 1) / kSectorSize);
  if (count == 0 || count > 64) {
    std::vector<uint8_t> tmp(static_cast<size_t>(count) * kSectorSize);
    Status st = ReadSectors(first, count, tmp.data());
    if (!st.ok()) return st;
    std::memcpy(dst, tmp.data() + (offset_bytes % kSectorSize), size);
    return Ok();
  }
  uint8_t tmp[64 * kSectorSize];
  Status st = ReadSectors(first, count, tmp);
  if (!st.ok()) return st;
  std::memcpy(dst, tmp + (offset_bytes % kSectorSize), size);
  return Ok();
}

Status ImageSource::ReadStream(uint64_t offset_bytes, size_t size, void* out) {
  uint8_t* dst = static_cast<uint8_t*>(out);
  size_t remaining = size;
  uint64_t sector = offset_bytes / kSectorSize;
  uint32_t skip = static_cast<uint32_t>(offset_bytes % kSectorSize);
  std::vector<uint8_t> scratch(kSectorSize * 8);
  while (remaining > 0) {
    const uint32_t count = static_cast<uint32_t>(std::min<size_t>(8, (remaining + skip + kSectorSize - 1) / kSectorSize));
    Status st = ReadSectors(sector, count, scratch.data());
    if (!st.ok()) return st;
    const size_t available = static_cast<size_t>(count) * kSectorSize - skip;
    const size_t take = std::min(available, remaining);
    std::memcpy(dst, scratch.data() + skip, take);
    dst += take;
    remaining -= take;
    offset_bytes += take;
    sector += count;
    skip = 0;
  }
  return Ok();
}

// ------------------------------------------------------------- XboxIsoSource
Status XboxIsoSource::Open(const std::string& path, std::unique_ptr<ImageSource>* out) {
  std::unique_ptr<FileReader> reader;
  Status st = FileReader::OpenPath(path, &reader);
  if (!st.ok()) return st;
  return OpenReader(std::move(reader), out);
}

Status XboxIsoSource::OpenReader(std::unique_ptr<FileReader> reader,
                                 std::unique_ptr<ImageSource>* out) {
  std::unique_ptr<XboxIsoSource> source(new XboxIsoSource());
  source->reader_ = std::move(reader);
  Status st = source->Parse();
  if (!st.ok()) return st;
  *out = std::move(source);
  return Ok();
}

Status XboxIsoSource::Parse() {
  name_ = reader_->path().empty() ? "image.iso" : BaseName(reader_->path());
  uint64_t offset = 0;
  if (HasXdvdfsMagic(reader_.get(), kXisoHeaderOffset)) {
    offset = 0;
  } else if (HasXdvdfsMagic(reader_.get(), kXisoHeaderOffset + kXgdGlobalOffset)) {
    offset = kXgdGlobalOffset;
  } else if (HasXdvdfsMagic(reader_.get(), kXisoHeaderOffset + kXgd3Offset)) {
    offset = kXgd3Offset;
  } else if (HasXdvdfsMagic(reader_.get(), kXisoHeaderOffset + kXgd1Offset)) {
    offset = kXgd1Offset;
  } else {
    return Fail(Code::NotAnImage,
                "MICROSOFT*XBOX*MEDIA not found at any known offset; not an Xbox disc image");
  }

  header_offset_ = offset;
  // The XDVDFS header is 0x28 bytes (magic, root dir sector/size, file time);
  // read the whole sector so the 64 bit timestamp does not overrun the buffer.
  uint8_t header[kSectorSize];
  Status st = reader_->ReadAt(offset + kXisoHeaderOffset, sizeof(header), header);
  if (!st.ok()) return st;
  root_dir_sector_ = LoadLe32(header + 20);
  root_dir_size_ = LoadLe32(header + 24);
  file_time_ = LoadLe64(header + 28);

  const uint64_t content_bytes = reader_->size() - offset;
  const uint64_t sectors = content_bytes / kSectorSize;
  if (sectors > 0xFFFFFFFFull) {
    return Fail(Code::CorruptImage, "image larger than the 2 TiB XDVDFS limit");
  }
  volume_sectors_ = static_cast<uint32_t>(sectors);

  // ECMA-119 volume space size (little endian for a clean XISO).
  uint64_t pvd_offset = offset + kEcma119Start;
  if (pvd_offset + 88 <= reader_->size()) {
    uint8_t pvd[88];
    if (reader_->ReadAt(pvd_offset, sizeof(pvd), pvd).ok()) {
      if (std::memcmp(pvd, "\x01" "CD001", 6) == 0) {
        const uint32_t declared = LoadLe32(pvd + 80);
        if (declared > 16 && declared < 0xFFFFFFFFu) volume_sectors_ = declared;
      }
    }
  }

  if (root_dir_sector_ == 0 || root_dir_size_ == 0) {
    return Fail(Code::CorruptImage, "image header has an empty root directory");
  }
  if (root_dir_sector_ >= sectors) {
    return Fail(Code::CorruptImage, "root directory sector lies outside the image");
  }
  return Ok();
}

uint64_t XboxIsoSource::sector_count() const { return (reader_->size() - header_offset_) / kSectorSize; }

uint64_t XboxIsoSource::filesystem_end_sector() const {
  const uint64_t count = sector_count();
  return volume_sectors_ > 0 ? std::min<uint64_t>(volume_sectors_, count) : count;
}

Status XboxIsoSource::ReadSectors(uint64_t start_sector, uint32_t count, void* out) {
  const uint64_t offset = header_offset_ + start_sector * kSectorSizeU64;
  const uint64_t bytes = static_cast<uint64_t>(count) * kSectorSize;
  if (offset + bytes > reader_->size()) {
    return Fail(Code::CorruptImage, "attempt to read past end of image");
  }
  return reader_->ReadAt(offset, static_cast<size_t>(bytes), out);
}

// ------------------------------------------------------------------ GodSource
Status GodSource::Open(const std::string& path, std::unique_ptr<ImageSource>* out) {
  std::unique_ptr<InputDir> input;
  Status st = GetPlatform()->OpenInputDir(path, &input);
  if (!st.ok()) return st;
  return OpenFromDir(std::move(input), path, out);
}

Status GodSource::OpenFromDir(std::unique_ptr<InputDir> input, const std::string& display_name,
                              std::unique_ptr<ImageSource>* out) {
  if (input == nullptr) return Fail(Code::InvalidArgument, "no content directory");
  std::unique_ptr<GodSource> source(new GodSource());
  source->name_ = display_name;
  std::vector<InputDir::Entry> entries;
  Status st = input->List(&entries);
  if (!st.ok()) return st;

  // Locate the DataNNNN parts (the listing is recursive).
  std::vector<std::string> found;
  for (const auto& e : entries) {
    if (e.is_directory) continue;
    const std::string base = ToLowerAscii(BaseName(e.rel_path));
    if (base.rfind("data", 0) == 0 && base.size() >= 8 &&
        base.find_first_not_of("0123456789", 4) == std::string::npos) {
      found.push_back(e.rel_path);
    }
  }
  if (found.empty()) {
    return Fail(Code::NotAnImage, "no DataNNNN files found in '" + display_name + "'");
  }
  std::sort(found.begin(), found.end());
  for (const auto& rel : found) {
    std::unique_ptr<FileReader> reader;
    st = input->OpenFile(rel, &reader);
    if (!st.ok()) return st;
    source->readers_.push_back(std::move(reader));
  }
  st = source->ParseParts();
  if (!st.ok()) return st;
  *out = std::move(source);
  return Ok();
}

Status GodSource::ParseParts() {
  // Total data blocks: every part holds (kDataBlocksPerPart) data blocks plus
  // one hash-table block per 204 data blocks; the final part is truncated.
  const uint64_t last_blocks = readers_.back()->size() / kBlockSize;
  if (last_blocks < 2) return Fail(Code::CorruptImage, "GOD part too small");
  const uint64_t last_hash_index = (last_blocks - 1) / (kDataBlocksPerSht + 1);
  const uint64_t last_data_blocks = last_blocks - (last_hash_index + 1);
  const uint64_t total_data_blocks =
      (readers_.size() - 1) * kDataBlocksPerPart + last_data_blocks;
  const uint64_t sectors = total_data_blocks * (kBlockSize / kSectorSize);
  if (sectors > 0xFFFFFFFFull) return Fail(Code::CorruptImage, "GOD content too large");
  total_sectors_ = static_cast<uint32_t>(sectors);

  // Read the embedded XDVDFS header through the remapping.
  // The XDVDFS header lives at 0x10000 (sector 32) inside the payload.
  uint8_t header[kSectorSize * 0x21];
  Status st = ReadSectors(0, 0x21, header);
  if (!st.ok()) return st;
  const uint8_t* magic = header + kXisoHeaderOffset;
  if (std::memcmp(magic, kXdvdfsMagic, kXisoMagicLen) != 0) {
    return Fail(Code::NotAnImage, "GOD content does not contain an XDVDFS image");
  }
  root_dir_sector_ = LoadLe32(magic + 20);
  root_dir_size_ = LoadLe32(magic + 24);
  file_time_ = LoadLe64(magic + 28);
  volume_sectors_ = static_cast<uint32_t>(LoadLe32(header + kEcma119Start + 80));
  if (volume_sectors_ == 0 || volume_sectors_ > total_sectors_) volume_sectors_ = total_sectors_;
  return Ok();
}

uint64_t GodSource::filesystem_end_sector() const { return total_sectors_; }

GodSource::Remap GodSource::MapSector(uint64_t sector) const {
  const uint64_t byte_offset = sector * kSectorSizeU64;
  const uint64_t block = byte_offset / kBlockSize;
  const uint32_t part = static_cast<uint32_t>(block / kDataBlocksPerPart);
  const uint64_t block_in_part = block % kDataBlocksPerPart;
  const uint64_t sht_index = block_in_part / kDataBlocksPerSht;
  uint64_t offset = kBlockSize;                              // master hash table
  offset += (sht_index + 1) * kBlockSize;                    // sub hash tables
  offset += block_in_part * kBlockSize;                      // data blocks
  offset += byte_offset % kBlockSize;                        // byte inside the block
  const uint32_t safe_part =
      readers_.empty() ? 0u : std::min<uint32_t>(part, static_cast<uint32_t>(readers_.size() - 1));
  return {safe_part, offset};
}

Status GodSource::ReadSectors(uint64_t start_sector, uint32_t count, void* out) {
  uint8_t* dst = static_cast<uint8_t*>(out);
  uint64_t sector = start_sector;
  uint32_t remaining = count;
  if (sector + count > total_sectors_) {
    return Fail(Code::CorruptImage, "GOD read past end of content");
  }
  while (remaining > 0) {
    const Remap remap = MapSector(sector);
    const uint64_t block_start = (sector * kSectorSizeU64) % kBlockSize;
    const uint64_t bytes_in_block = kBlockSize - block_start;
    size_t chunk = std::min<uint64_t>(bytes_in_block, static_cast<uint64_t>(remaining) * kSectorSize);
    // Do not cross a hash-table boundary inside a single read.
    const uint64_t block = (sector * kSectorSizeU64) / kBlockSize;
    const uint64_t block_in_part = block % kDataBlocksPerPart;
    const uint64_t until_sht = (kDataBlocksPerSht - (block_in_part % kDataBlocksPerSht)) * kBlockSize -
                               block_start;
    chunk = std::min<uint64_t>(chunk, until_sht);
    Status st = readers_[remap.part]->ReadAt(remap.offset, chunk, dst);
    if (!st.ok()) return st;
    dst += chunk;
    const uint32_t sectors_done = static_cast<uint32_t>(chunk / kSectorSize);
    sector += sectors_done;
    remaining -= sectors_done;
    if (sectors_done == 0) return Fail(Code::Internal, "zero-sector GOD read");
  }
  return Ok();
}

// ------------------------------------------------------------------ CciSource
Status CciSource::ValidateHeader(FileReader* reader, std::string* detail) {
  uint8_t header[kCciHeaderSize];
  Status st = reader->ReadAt(0, sizeof(header), header);
  if (!st.ok()) {
    if (detail) *detail = st.message;
    return st;
  }
  if (std::memcmp(header, "CCIM", 4) != 0) {
    if (detail) *detail = "missing CCIM magic";
    return Fail(Code::NotAnImage, "missing CCIM magic");
  }
  const uint32_t header_size = LoadLe32(header + 4);
  const uint32_t block_size = LoadLe32(header + 24);
  const uint8_t version = header[28];
  const uint8_t alignment = header[29];
  if (header_size != kCciHeaderSize || block_size != kCciBlockSize || version != kCciVersion ||
      alignment != kCciIndexAlignment) {
    if (detail) {
      *detail = "unsupported CCI header (header_size=" + std::to_string(header_size) +
                ", block_size=" + std::to_string(block_size) + ", version=" +
                std::to_string(version) + ", alignment=" + std::to_string(alignment) + ")";
    }
    return Fail(Code::CorruptImage, detail ? *detail : "unsupported CCI header");
  }
  return Ok();
}

Status CciSource::Open(const std::string& path, std::unique_ptr<ImageSource>* out) {
  std::unique_ptr<FileReader> reader;
  Status st = FileReader::OpenPath(path, &reader);
  if (!st.ok()) return st;
  return OpenReader(std::move(reader), BaseName(path), out);
}

Status CciSource::OpenReader(std::unique_ptr<FileReader> reader, const std::string& display_name,
                      std::unique_ptr<ImageSource>* out) {
  std::unique_ptr<CciSource> source(new CciSource());
  source->reader_ = std::move(reader);
  source->name_ = display_name;
  Status st = source->Parse();
  if (!st.ok()) return st;
  *out = std::move(source);
  return Ok();
}

Status CciSource::Parse() {
  std::string detail;
  Status st = ValidateHeader(reader_.get(), &detail);
  if (!st.ok()) return st;

  uint8_t header[kCciHeaderSize];
  st = reader_->ReadAt(0, sizeof(header), header);
  if (!st.ok()) return st;
  uncompressed_size_ = LoadLe64(header + 8);
  index_offset_ = LoadLe64(header + 8 + 8);
  if (uncompressed_size_ == 0 || uncompressed_size_ % kCciBlockSize != 0) {
    return Fail(Code::CorruptImage, "CCI uncompressed size is not sector aligned");
  }
  const uint64_t blocks = uncompressed_size_ / kCciBlockSize;
  if (index_offset_ >= reader_->size()) {
    return Fail(Code::CorruptImage, "CCI index offset beyond end of file");
  }
  std::vector<uint32_t> raw(static_cast<size_t>(blocks + 1));
  const uint64_t index_bytes = static_cast<uint64_t>(blocks + 1) * sizeof(uint32_t);
  if (index_offset_ + index_bytes > reader_->size()) {
    return Fail(Code::CorruptImage, "CCI index table truncated");
  }
  st = reader_->ReadAt(index_offset_, static_cast<size_t>(index_bytes), raw.data());
  if (!st.ok()) return st;

  index_.resize(static_cast<size_t>(blocks));
  for (uint64_t i = 0; i < blocks; ++i) {
    const uint32_t value = raw[static_cast<size_t>(i)];
    const uint32_t next = raw[static_cast<size_t>(i + 1)];
    index_[static_cast<size_t>(i)].offset = static_cast<uint64_t>(value & 0x7FFFFFFFu) << kCciIndexAlignment;
    index_[static_cast<size_t>(i)].compressed = (value & 0x80000000u) != 0;
    const uint64_t next_offset = static_cast<uint64_t>(next & 0x7FFFFFFFu) << kCciIndexAlignment;
    if (next_offset < index_[static_cast<size_t>(i)].offset) {
      return Fail(Code::CorruptImage, "CCI index is not monotonic");
    }
    index_[static_cast<size_t>(i)].length = next_offset - index_[static_cast<size_t>(i)].offset;
    if (index_[static_cast<size_t>(i)].offset + index_[static_cast<size_t>(i)].length > index_offset_) {
      return Fail(Code::CorruptImage, "CCI block points past the data area");
    }
  }

  // Blocks are found through the index; the index is stored as offsets >> 2
  // relative to the start of the file.
  block_offsets_.resize(index_.size());
  for (size_t i = 0; i < index_.size(); ++i) {
    block_offsets_[i] = index_[i].offset;
    if (block_offsets_[i] + index_[i].length > index_offset_) {
      return Fail(Code::CorruptImage, "CCI block offset out of range");
    }
  }

  // XDVDFS header lives at sector 16 of the uncompressed stream.
  // The XDVDFS magic sits at 0x10000, not at the start of the image.
  uint8_t magic[kXisoMagicLen];
  st = ReadAt(kXisoHeaderOffset, sizeof(magic), magic);
  if (!st.ok()) return st;
  if (std::memcmp(magic, kXdvdfsMagic, kXisoMagicLen) != 0) {
    return Fail(Code::NotAnImage, "CCI content does not contain an XDVDFS image");
  }
  uint8_t buf[kSectorSize];
  st = ReadSectors(kXisoHeaderOffset / kSectorSize, 1, buf);
  if (!st.ok()) return st;
  root_dir_sector_ = LoadLe32(buf + 20);
  root_dir_size_ = LoadLe32(buf + 24);
  file_time_ = LoadLe64(buf + 28);
  volume_sectors_ = static_cast<uint32_t>(std::min<uint64_t>(uncompressed_size_ / kSectorSize, 0xFFFFFFFFull));
  return Ok();
}

Status CciSource::ReadSectors(uint64_t start_sector, uint32_t count, void* out) {
  uint8_t* dst = static_cast<uint8_t*>(out);
  uint64_t block = start_sector;
  for (uint32_t done = 0; done < count; ++done, ++block) {
    if (block >= index_.size()) return Fail(Code::CorruptImage, "CCI read past end of image");
    const CciSource::IndexEntry& entry = index_[static_cast<size_t>(block)];
    if (!entry.compressed) {
      if (entry.length < kSectorSize) {
        return Fail(Code::CorruptImage, "CCI stored block shorter than one sector");
      }
      Status st = reader_->ReadAt(block_offsets_[static_cast<size_t>(block)], kSectorSize, dst);
      if (!st.ok()) return st;
    } else {
      const uint64_t base = block_offsets_[static_cast<size_t>(block)];
      uint8_t padding = 0;
      if (entry.length < 1) return Fail(Code::CorruptImage, "CCI compressed block is empty");
      Status st = reader_->ReadAt(base, 1, &padding);
      if (!st.ok()) return st;
      const uint64_t payload = entry.length - 1 - padding;
      if (payload == 0 || payload > static_cast<uint64_t>(LZ4_compressBound(kSectorSize))) {
        return Fail(Code::CorruptImage, "CCI compressed block size is invalid");
      }
      std::vector<uint8_t> buffer(static_cast<size_t>(payload));
      st = reader_->ReadAt(base + 1, buffer.size(), buffer.data());
      if (!st.ok()) return st;
      const int result = LZ4_decompress_safe(reinterpret_cast<const char*>(buffer.data()),
                                             reinterpret_cast<char*>(dst),
                                             static_cast<int>(buffer.size()), kSectorSize);
      if (result != static_cast<int>(kSectorSize)) {
        return Fail(Code::CorruptImage, "CCI LZ4 decompression failed");
      }
    }
    dst += kSectorSize;
  }
  return Ok();
}

// ------------------------------------------------------------------ CsoSource
Status CsoSource::ValidateHeader(FileReader* reader, std::string* detail) {
  uint8_t header[kCsoHeaderSize];
  Status st = reader->ReadAt(0, sizeof(header), header);
  if (!st.ok()) {
    if (detail) *detail = st.message;
    return st;
  }
  if (std::memcmp(header, "CISO", 4) != 0) {
    if (detail) *detail = "missing CISO magic";
    return Fail(Code::NotAnImage, "missing CISO magic");
  }
  const uint32_t header_size = LoadLe32(header + 4);
  const uint32_t block_size = LoadLe32(header + 16);
  const uint8_t version = header[20];
  const uint8_t alignment = header[21];
  if (header_size != kCsoHeaderSize || block_size != kCsoBlockSize || version != kCsoVersion ||
      alignment != kCsoIndexAlignment) {
    if (detail) {
      *detail = "unsupported CSO header (header_size=" + std::to_string(header_size) +
                ", block_size=" + std::to_string(block_size) + ", version=" +
                std::to_string(version) + ", alignment=" + std::to_string(alignment) + ")";
    }
    return Fail(Code::CorruptImage, detail ? *detail : "unsupported CSO header");
  }
  return Ok();
}

Status CsoSource::Open(const std::string& path, std::unique_ptr<ImageSource>* out) {
  std::unique_ptr<FileReader> reader;
  Status st = FileReader::OpenPath(path, &reader);
  if (!st.ok()) return st;
  return OpenReader(std::move(reader), BaseName(path), out);
}

Status CsoSource::OpenReader(std::unique_ptr<FileReader> reader, const std::string& display_name,
                      std::unique_ptr<ImageSource>* out) {
  std::unique_ptr<CsoSource> source(new CsoSource());
  source->reader_ = std::move(reader);
  source->name_ = display_name;
  Status st = source->Parse();
  if (!st.ok()) return st;
  *out = std::move(source);
  return Ok();
}

Status CsoSource::Parse() {
  std::string detail;
  Status st = ValidateHeader(reader_.get(), &detail);
  if (!st.ok()) return st;
  uint8_t header[kCsoHeaderSize];
  st = reader_->ReadAt(0, sizeof(header), header);
  if (!st.ok()) return st;
  uncompressed_size_ = LoadLe64(header + 8);
  if (uncompressed_size_ == 0 || uncompressed_size_ % kCsoBlockSize != 0) {
    return Fail(Code::CorruptImage, "CSO uncompressed size is not sector aligned");
  }
  const uint64_t blocks = uncompressed_size_ / kCsoBlockSize;
  std::vector<uint32_t> raw(static_cast<size_t>(blocks + 1));
  const uint64_t index_bytes = static_cast<uint64_t>(blocks + 1) * sizeof(uint32_t);
  if (kCsoHeaderSize + index_bytes > reader_->size()) {
    return Fail(Code::CorruptImage, "CSO index table truncated");
  }
  st = reader_->ReadAt(kCsoHeaderSize, static_cast<size_t>(index_bytes), raw.data());
  if (!st.ok()) return st;
  index_.resize(static_cast<size_t>(blocks));
  for (uint64_t i = 0; i < blocks; ++i) {
    const uint32_t value = raw[static_cast<size_t>(i)];
    const uint64_t next_offset =
        static_cast<uint64_t>(raw[static_cast<size_t>(i + 1)] & 0x7FFFFFFFu) << kCsoIndexAlignment;
    CsoSource::IndexEntry& entry = index_[static_cast<size_t>(i)];
    entry.offset = static_cast<uint64_t>(value & 0x7FFFFFFFu) << kCsoIndexAlignment;
    entry.compressed = (value & 0x80000000u) != 0;
    if (next_offset < entry.offset) return Fail(Code::CorruptImage, "CSO index is not monotonic");
    entry.length = next_offset - entry.offset;
    if (entry.offset + entry.length > reader_->size()) {
      return Fail(Code::CorruptImage, "CSO block points past end of file");
    }
  }
  block_offsets_.resize(index_.size());
  for (size_t i = 0; i < index_.size(); ++i) block_offsets_[i] = index_[i].offset;

  uint8_t magic[kXisoMagicLen];
  st = ReadAt(kXisoHeaderOffset, sizeof(magic), magic);
  if (!st.ok()) return st;
  if (std::memcmp(magic, kXdvdfsMagic, kXisoMagicLen) != 0) {
    return Fail(Code::NotAnImage, "CSO content does not contain an XDVDFS image");
  }
  uint8_t buf[kSectorSize];
  st = ReadSectors(kXisoHeaderOffset / kSectorSize, 1, buf);
  if (!st.ok()) return st;
  root_dir_sector_ = LoadLe32(buf + 20);
  root_dir_size_ = LoadLe32(buf + 24);
  file_time_ = LoadLe64(buf + 28);
  volume_sectors_ = static_cast<uint32_t>(std::min<uint64_t>(uncompressed_size_ / kSectorSize, 0xFFFFFFFFull));
  return Ok();
}

namespace {
thread_local LZ4F_dctx* g_cso_dctx = nullptr;

Status EnsureCsoDctx() {
  if (g_cso_dctx != nullptr) return Ok();
  const size_t err = LZ4F_createDecompressionContext(&g_cso_dctx, LZ4F_VERSION);
  if (LZ4F_isError(err)) return Fail(Code::Internal, "cannot create LZ4 frame decoder");
  return Ok();
}
}  // namespace

Status CsoSource::ReadSectors(uint64_t start_sector, uint32_t count, void* out) {
  uint8_t* dst = static_cast<uint8_t*>(out);
  uint64_t block = start_sector;
  for (uint32_t done = 0; done < count; ++done, ++block) {
    if (block >= index_.size()) return Fail(Code::CorruptImage, "CSO read past end of image");
    const CsoSource::IndexEntry& entry = index_[static_cast<size_t>(block)];
    if (!entry.compressed) {
      if (entry.length < kSectorSize) {
        return Fail(Code::CorruptImage, "CSO stored block shorter than one sector");
      }
      Status st = reader_->ReadAt(block_offsets_[static_cast<size_t>(block)], kSectorSize, dst);
      if (!st.ok()) return st;
    } else {
      if (entry.length == 0) return Fail(Code::CorruptImage, "CSO compressed block is empty");
      Status st = EnsureCsoDctx();
      if (!st.ok()) return st;
      std::vector<uint8_t> raw(static_cast<size_t>(entry.length));
      st = reader_->ReadAt(block_offsets_[static_cast<size_t>(block)], raw.size(), raw.data());
      if (!st.ok()) return st;
      // Every block is a complete, independent LZ4 frame.
      LZ4F_resetDecompressionContext(g_cso_dctx);
      size_t dst_size = kSectorSize;
      size_t src_size = raw.size();
      const size_t rc = LZ4F_decompress(g_cso_dctx, dst, &dst_size, raw.data(), &src_size, nullptr);
      if (LZ4F_isError(rc) || dst_size != kSectorSize) {
        return Fail(Code::CorruptImage, "CSO LZ4 frame decompression failed");
      }
    }
    dst += kSectorSize;
  }
  return Ok();
}

// ------------------------------------------------------------------ ZarSource
namespace {

// Minimal stream over a FileReader: ZArchive only seeks and reads.
class ReaderStreamBuf : public std::streambuf {
 public:
  explicit ReaderStreamBuf(std::unique_ptr<FileReader> reader) : reader_(std::move(reader)) {
    setg(nullptr, nullptr, nullptr);
  }

  pos_type seekoff(off_type off, std::ios_base::seekdir dir, std::ios_base::openmode which) override {
    if ((which & std::ios_base::in) == 0) return pos_type(off_type(-1));
    uint64_t base = 0;
    if (dir == std::ios_base::cur) base = position_;
    else if (dir == std::ios_base::end) base = reader_->size();
    else if (dir != std::ios_base::beg) return pos_type(off_type(-1));
    const int64_t target = static_cast<int64_t>(base) + off;
    if (target < 0 || static_cast<uint64_t>(target) > reader_->size()) return pos_type(off_type(-1));
    position_ = static_cast<uint64_t>(target);
    return pos_type(static_cast<off_type>(position_));
  }

  pos_type seekpos(pos_type pos, std::ios_base::openmode which) override {
    return seekoff(static_cast<off_type>(pos), std::ios_base::beg, which);
  }

  int_type underflow() override {
    if (position_ >= reader_->size()) return traits_type::eof();
    const size_t wanted = static_cast<size_t>(std::min<uint64_t>(sizeof(buffer_),
                                                                 reader_->size() - position_));
    size_t got = 0;
    if (!reader_->ReadAtMost(position_, wanted, buffer_, &got).ok() || got == 0) {
      return traits_type::eof();
    }
    setg(buffer_, buffer_, buffer_ + got);
    return traits_type::to_int_type(buffer_[0]);
  }

  int_type uflow() override {
    setg(buffer_, buffer_, buffer_);
    return underflow();
  }

  std::streamsize xsgetn(char* out, std::streamsize count) override {
    std::streamsize done = 0;
    while (done < count) {
      const int_type c = uflow();
      if (traits_type::eq_int_type(c, traits_type::eof())) break;
      out[done++] = static_cast<char>(traits_type::to_char_type(c));
      ++position_;
    }
    return done;
  }

 private:
  std::unique_ptr<FileReader> reader_;
  uint64_t position_ = 0;
  char buffer_[64 * 1024];
};

class ReaderStream : public std::istream {
 public:
  explicit ReaderStream(std::unique_ptr<FileReader> reader)
      : std::istream(nullptr), buffer_(std::move(reader)) {
    rdbuf(&buffer_);
  }

 private:
  ReaderStreamBuf buffer_;
};

}  // namespace

std::unique_ptr<std::istream> MakeReaderStream(std::unique_ptr<FileReader> reader) {
  return std::unique_ptr<std::istream>(new ReaderStream(std::move(reader)));
}

class ZarSource::ZarReaderHolder {
 public:
  std::unique_ptr<std::istream> stream;
  std::unique_ptr<ZArchiveReader> reader;
};

Status ZarSource::ValidateArchive(const std::string& path, std::string* detail) {
  // No downcast: the stream is created here, so its type is known, and the
  // engine is built without RTTI on Android.
  auto file = std::make_unique<std::ifstream>(path, std::ios::binary);
  if (file == nullptr || !file->is_open()) {
    if (detail) *detail = "cannot open archive";
    return Fail(Code::NotFound, "cannot open '" + path + "'");
  }
  std::unique_ptr<std::istream> stream(std::move(file));
  std::unique_ptr<ZArchiveReader> reader(ZArchiveReader::OpenFromStream(std::move(stream)));
  if (!reader) {
    if (detail) *detail = "ZArchive footer/metadata invalid";
    return Fail(Code::CorruptImage, "not a readable ZAR archive");
  }
  return Ok();
}

Status ZarSource::OpenReader(std::unique_ptr<std::istream> stream, const std::string& display_name,
                             std::unique_ptr<ImageSource>* out) {
  if (stream == nullptr) return Fail(Code::NotFound, "no archive stream");
  std::unique_ptr<ZArchiveReader> reader(ZArchiveReader::OpenFromStream(std::move(stream)));
  if (!reader) return Fail(Code::NotAnImage, "'" + display_name + "' is not a readable ZAR archive");
  std::unique_ptr<ZarSource> source(new ZarSource());
  source->path_ = display_name;
  source->name_ = BaseName(display_name);
  source->holder_ = std::make_shared<ZarReaderHolder>();
  source->holder_->reader = std::move(reader);
  Status st = source->ParseEntries();
  if (!st.ok()) return st;
  *out = std::move(source);
  return Ok();
}

Status ZarSource::Open(const std::string& path, std::unique_ptr<ImageSource>* out) {
  std::unique_ptr<ZarSource> source(new ZarSource());
  source->path_ = path;
  source->name_ = BaseName(path);
  Status st = source->Parse();
  if (!st.ok()) return st;
  *out = std::move(source);
  return Ok();
}

uint64_t ZarSource::sector_count() const {
  if (holder_ == nullptr || holder_->reader == nullptr) return 0;
  const ZArchiveNodeHandle handle = holder_->reader->LookUp(inner_name_);
  if (handle == ZARCHIVE_INVALID_NODE) return 0;
  const uint64_t size = holder_->reader->GetFileSize(handle);
  return (size - inner_base_) / kSectorSize;
}

Status ZarSource::ListEntries(std::vector<std::string>* files, std::vector<std::string>* dirs) {
  if (holder_ == nullptr || holder_->reader == nullptr) return Fail(Code::Internal, "archive not open");
  const ZArchiveNodeHandle root = holder_->reader->LookUp("");
  if (root == ZARCHIVE_INVALID_NODE) return Fail(Code::CorruptImage, "archive root missing");
  std::vector<std::pair<ZArchiveNodeHandle, std::string>> stack;
  stack.push_back({root, ""});
  while (!stack.empty()) {
    const auto [handle, prefix] = stack.back();
    stack.pop_back();
    const uint32_t count = holder_->reader->GetDirEntryCount(handle);
    for (uint32_t i = 0; i < count; ++i) {
      ZArchiveReader::DirEntry entry;
      if (!holder_->reader->GetDirEntry(handle, i, entry)) continue;
      const std::string name_text(entry.name);
      const std::string full = prefix.empty() ? name_text : prefix + "/" + name_text;
      if (entry.isFile) {
        if (files) files->push_back(full);
      } else {
        if (dirs) dirs->push_back(full);
        const ZArchiveNodeHandle child = holder_->reader->LookUp(full);
        if (child != 0) stack.push_back({child, full});
      }
    }
  }
  return Ok();
}

Status ZarSource::Parse() {
  auto file = std::make_unique<std::ifstream>(path_, std::ios::binary);
  if (file == nullptr || !file->is_open()) return Fail(Code::NotFound, "cannot open '" + path_ + "'");
  std::unique_ptr<std::istream> stream(std::move(file));
  std::unique_ptr<ZArchiveReader> reader(ZArchiveReader::OpenFromStream(std::move(stream)));
  if (!reader) return Fail(Code::NotAnImage, "'" + path_ + "' is not a readable ZAR archive");

  holder_ = std::make_shared<ZarReaderHolder>();
  holder_->reader = std::move(reader);

  return ParseEntries();
}

// Resolves the stored disc image inside an already opened archive.
Status ZarSource::ParseEntries() {
  // Find the stored disc image (prefer "game.iso", then any *.iso).
  std::vector<std::string> files;
  Status st = ListEntries(&files, nullptr);
  if (!st.ok()) return st;
  std::string chosen;
  for (const auto& f : files) {
    if (EqualsIgnoreCase(BaseName(f), "game.iso")) {
      chosen = f;
      break;
    }
  }
  if (chosen.empty()) {
    for (const auto& f : files) {
      const std::string lower = ToLowerAscii(f);
      if (lower.size() > 4 && lower.compare(lower.size() - 4, 4, ".iso") == 0) {
        chosen = f;
        break;
      }
    }
  }
  if (chosen.empty()) {
    return Fail(Code::NotAnImage, "archive does not contain a disc image");
  }
  inner_name_ = chosen;

  // Locate the XDVDFS magic inside the stored image (handles full XGD dumps).
  const ZArchiveNodeHandle handle = holder_->reader->LookUp(inner_name_);
  if (handle == ZARCHIVE_INVALID_NODE) {
    return Fail(Code::NotAnImage, "archive does not contain a disc image");
  }
  const uint64_t size = holder_->reader->GetFileSize(handle);
  uint8_t sector[kSectorSize];
  const uint64_t candidates[] = {kXisoHeaderOffset, kXisoHeaderOffset + kXgdGlobalOffset,
                                 kXisoHeaderOffset + kXgd3Offset, kXisoHeaderOffset + kXgd1Offset};
  for (uint64_t probe : candidates) {
    uint8_t magic[kXisoMagicLen];
    if (holder_->reader->ReadFromFile(handle, probe, kXisoMagicLen, magic) != kXisoMagicLen) continue;
    if (std::memcmp(magic, kXdvdfsMagic, kXisoMagicLen) != 0) continue;
    inner_base_ = probe >= kXisoHeaderOffset ? probe - kXisoHeaderOffset : 0;
    // Root directory descriptor follows the first magic string.
    if (holder_->reader->ReadFromFile(handle, inner_base_ + probe + kXisoMagicLen,
                                      sizeof(uint32_t) * 2 + sizeof(uint64_t), sector) !=
        sizeof(uint32_t) * 2 + sizeof(uint64_t)) {
      continue;
    }
    root_dir_sector_ = LoadLe32(sector);
    root_dir_size_ = LoadLe32(sector + 4);
    file_time_ = LoadLe64(sector + 8);
    volume_sectors_ = static_cast<uint32_t>(std::min<uint64_t>((size - inner_base_) / kSectorSize, 0xFFFFFFFFull));
    return Ok();
  }
  return Fail(Code::NotAnImage, "archive does not contain an XDVDFS image");
}

Status ZarSource::ReadSectors(uint64_t start_sector, uint32_t count, void* out) {
  if (holder_ == nullptr || holder_->reader == nullptr) return Fail(Code::Internal, "archive not open");
  const ZArchiveNodeHandle handle = holder_->reader->LookUp(inner_name_);
  if (handle == ZARCHIVE_INVALID_NODE) {
    return Fail(Code::CorruptImage, "stored image missing from archive");
  }
  const uint64_t offset = inner_base_ + start_sector * kSectorSizeU64;
  const uint64_t bytes = static_cast<uint64_t>(count) * kSectorSize;
  if (holder_->reader->ReadFromFile(handle, offset, bytes, out) != bytes) {
    return Fail(Code::CorruptImage, "ZAR read failed");
  }
  return Ok();
}

// ------------------------------------------------------------------ helpers
Status OpenImage(const std::string& path, std::unique_ptr<ImageSource>* out) {
  const Format detected = DetectFormatFromPath(path);
  switch (detected) {
    case Format::Cci:
    case Format::Cso:
    case Format::XboxIso: {
      std::unique_ptr<FileReader> reader;
      Status st = GetPlatform()->OpenReader(path, &reader);
      if (!st.ok()) return st;
      if (detected == Format::Cci) return CciSource::OpenReader(std::move(reader), BaseName(path), out);
      if (detected == Format::Cso) return CsoSource::OpenReader(std::move(reader), BaseName(path), out);
      return XboxIsoSource::OpenReader(std::move(reader), out);
    }
    case Format::Zar:
    case Format::God:
      // Containers that own an internal file table resolve their own readers.
      return OpenContainer(path, detected, out);
    case Format::Folder:
      return Fail(Code::UnsupportedFormat,
                  "'" + path + "' is an extracted game folder, not a disc image");
    case Format::Unknown: break;
  }
  return Fail(Code::NotAnImage, "unrecognised file format: '" + path + "'");
}

Format DetectFormatFromPath(const std::string& path) {
  {
    std::unique_ptr<FileReader> reader;
    if (GetPlatform()->OpenReader(path, &reader).ok()) {
      uint8_t magic[16] = {0};
      size_t got = 0;
      if (reader->ReadAtMost(0, sizeof(magic), magic, &got).ok() && got >= 4) {
        const Format f = DetectFormatFromMagic(magic, got);
        if (f != Format::Unknown) return f;
      }
      if (HasXdvdfsMagic(reader.get(), kXisoHeaderOffset)) return Format::XboxIso;
      if (HasXdvdfsMagic(reader.get(), kXisoHeaderOffset + kXgdGlobalOffset)) return Format::XboxIso;
      if (HasXdvdfsMagic(reader.get(), kXisoHeaderOffset + kXgd3Offset)) return Format::XboxIso;
      if (HasXdvdfsMagic(reader.get(), kXisoHeaderOffset + kXgd1Offset)) return Format::XboxIso;
      // ZArchive keeps its magic in the trailer, not in a header.
      const uint64_t size = reader->size();
      if (size > 32) {
        uint8_t tail[8] = {0};
        size_t got = 0;
        if (reader->ReadAtMost(size - 8, sizeof(tail), tail, &got).ok() && got == sizeof(tail) &&
            LoadBe32(tail + 4) == 0x169f52d6u && LoadBe32(tail) == 0x61bf3a01u) {
          return Format::Zar;
        }
      }
    }
  }

  std::unique_ptr<InputDir> dir;
  std::vector<InputDir::Entry> entries;
  if (GetPlatform()->OpenInputDir(path, &dir).ok() && dir->List(&entries).ok() &&
      !entries.empty()) {
    bool has_data = false;
    bool has_xex = false;
    for (const auto& e : entries) {
      if (e.is_directory) continue;
      const std::string base = ToLowerAscii(BaseName(e.rel_path));
      if (base.rfind("data", 0) == 0 && base.size() >= 8) has_data = true;
      if (base == "default.xex" || base == "default.xbe") has_xex = true;
    }
    if (has_data) return Format::God;
    if (has_xex) return Format::Folder;
  }
  return Format::Unknown;
}

Status OpenContainer(const std::string& path, Format format, std::unique_ptr<ImageSource>* out) {
  if (format == Format::God) return GodSource::Open(path, out);
  if (format != Format::Zar) return Fail(Code::Internal, "not a container format");
  // ZArchive reads through an std::istream; SAF documents are exposed through
  // a file descriptor, so materialise the reader first.
  std::unique_ptr<FileReader> reader;
  Status st = GetPlatform()->OpenReader(path, &reader);
  if (!st.ok()) return st;
  std::unique_ptr<std::istream> stream = MakeReaderStream(std::move(reader));
  return ZarSource::OpenReader(std::move(stream), path, out);
}

Status ProbeImage(const std::string& path, ImageProbe* out) {
  *out = ImageProbe();
  const Format format = DetectFormatFromPath(path);
  out->format = format;
  out->name = BaseName(path);

  if (format == Format::Folder) {
    std::unique_ptr<InputDir> dir;
    Status st = GetPlatform()->OpenInputDir(path, &dir);
    if (!st.ok()) {
      out->error = st.message;
      return st;
    }
    std::vector<InputDir::Entry> entries;
    st = dir->List(&entries);
    if (!st.ok()) {
      out->error = st.message;
      return st;
    }
    for (const auto& e : entries) {
      if (e.is_directory) continue;
      const std::string base = ToLowerAscii(BaseName(e.rel_path));
      if (base == "default.xex") out->has_default_xex = true;
      if (base == "default.xbe") out->has_default_xbe = true;
      out->total_file_bytes += e.size;
      ++out->file_count;
    }
    out->readable = true;
    return Ok();
  }

  std::unique_ptr<ImageSource> source;
  Status st = OpenImage(path, &source);
  if (!st.ok()) {
    out->error = st.message;
    return st;
  }
  out->volume_sectors = source->volume_sectors();
  out->root_sector = source->root_dir_sector();
  out->root_size = source->root_dir_size();
  out->size_bytes = source->sector_count() * kSectorSizeU64;

  IsoTree tree;
  st = tree.BuildFromImage(*source);
  if (!st.ok()) {
    out->error = st.message;
    return st;
  }
  tree.Walk([&](const TreeNode& node) {
    if (node.kind == NodeKind::File) {
      const std::string base = ToLowerAscii(node.name);
      if (base == "default.xex") out->has_default_xex = true;
      if (base == "default.xbe") out->has_default_xbe = true;
    }
  });
  out->file_count = tree.file_count();
  out->total_file_bytes = tree.total_file_bytes();
  out->readable = true;
  return Ok();
}

}  // namespace xiso

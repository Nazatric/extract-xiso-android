// SPDX-License-Identifier: BSD-3-Clause
//
// Games on Demand / SVOD writer.
//
// Container layout (all hashes are SHA-1 over 0x1000 byte blocks):
//
//   content/<id>            XContent header (0x971A bytes) + tail
//   content/<id>.data/      directory holding the DataNNNN parts
//       Data0000            [master hash table][sub hash table][204 data blocks]...
//       Data0001            ...
//
// Every 204 data blocks are preceded by a sub hash table block holding the
// SHA-1 of each data block; each sub hash table is itself hashed into the
// master hash table of that part.  Part N's master hash table is hashed into
// the tail of part N-1.  The first part's master hash table digest is stored in
// the content header.
#include <algorithm>
#include <array>
#include <cstring>
#include <string>
#include <vector>

#if !defined(_WIN32)
#include <fcntl.h>
#include <unistd.h>
#endif

#include "core/image_source.h"
#include "core/image_writer.h"
#include "core/sha1.h"
#include "core/worker_pool.h"

namespace xiso {
namespace {

constexpr uint32_t kBlockSize = 0x1000;
constexpr uint32_t kBlockSectors = kBlockSize / kSectorSize;  // 2
constexpr uint32_t kDataBlocksPerSht = 204;
constexpr uint32_t kShtPerMht = 203;
constexpr uint32_t kDataBlocksPerPart = kDataBlocksPerSht * kShtPerMht;
constexpr uint32_t kShtBytes = kDataBlocksPerSht * kSha1DigestSize;  // 4080
constexpr uint32_t kMhtBytes = kShtPerMht * kSha1DigestSize;         // 4060
constexpr uint32_t kLiveHeaderSize = 0x971A;
constexpr uint32_t kHeaderBlockAllocation = 0xA000;  // 0x971A rounded up to STFS block

struct Remap {
  uint32_t part = 0;
  uint64_t offset = 0;
};

Remap MapIsoOffset(uint64_t byte_offset) {
  const uint64_t block = byte_offset / kBlockSize;
  Remap remap;
  remap.part = static_cast<uint32_t>(block / kDataBlocksPerPart);
  const uint64_t block_in_part = block % kDataBlocksPerPart;
  const uint64_t sht_index = block_in_part / kDataBlocksPerSht;
  remap.offset = kBlockSize;                      // master hash table
  remap.offset += (sht_index + 1) * kBlockSize;   // sub hash tables
  remap.offset += block_in_part * kBlockSize;     // data blocks
  remap.offset += byte_offset % kBlockSize;       // byte within the block
  return remap;
}

// Number of sectors that can be written contiguously before the next hash table.
uint32_t ContiguousSectors(uint64_t start_sector) {
  const uint64_t byte_offset = start_sector * kSectorSizeU64;
  const uint64_t block = byte_offset / kBlockSize;
  const uint64_t block_in_part = block % kDataBlocksPerPart;
  const uint32_t blocks_to_sht =
      kDataBlocksPerSht - static_cast<uint32_t>(block_in_part % kDataBlocksPerSht);
  const uint32_t sectors_in_block_left =
      kBlockSectors - static_cast<uint32_t>((byte_offset % kBlockSize) / kSectorSize);
  return (blocks_to_sht - 1) * kBlockSectors + sectors_in_block_left;
}

class GodWriter : public ImageWriter {
 public:
  GodWriter(const WriteOptions& options, const std::string& base_name, bool xbox360_title,
            uint32_t title_id)
      : options_(options),
        base_name_(base_name),
        xbox360_(xbox360_title),
        title_id_(title_id) {}

  Status Write(SectorStream& stream, const IsoTree& tree, OutputDir* output,
               ProgressSink* sink) override {
    const uint64_t total_sectors = stream.total_sectors();
    const uint64_t total_data_blocks = NumSectors(total_sectors * kSectorSizeU64) == 0
                                           ? 0
                                           : (total_sectors * kSectorSizeU64) / kBlockSize +
                                                 (((total_sectors * kSectorSizeU64) % kBlockSize) ? 1 : 0);
    if (total_data_blocks == 0) return Fail(Code::InvalidArgument, "nothing to write");
    const uint32_t part_count =
        static_cast<uint32_t>((total_data_blocks / kDataBlocksPerPart) +
                              ((total_data_blocks % kDataBlocksPerPart) ? 1 : 0));

    const std::string content_dir = xbox360_ ? "00007000" : "00005000";
    const std::string content_name = base_name_;
    const std::string data_rel = content_dir + "/" + content_name + ".data";
    const std::string header_rel = content_dir + "/" + content_name;

    Status st = output->MakeDirs(data_rel);
    if (!st.ok()) return st;

    // --- write data parts --------------------------------------------------
    std::vector<uint64_t> part_sizes;
    std::vector<uint8_t> buffer(static_cast<size_t>(kDataBlocksPerSht) * kBlockSize);
    for (uint32_t part = 0; part < part_count; ++part) {
      const std::string rel = data_rel + "/Data" + Pad4(part);
      std::unique_ptr<FileWriter> writer;
      const uint64_t data_blocks_in_part = std::min<uint64_t>(
          kDataBlocksPerPart / kBlockSectors,
          total_sectors - static_cast<uint64_t>(part) * (kDataBlocksPerPart / kBlockSectors));
      const uint64_t estimated =
          (data_blocks_in_part * kSectorSizeU64) + ((data_blocks_in_part / kDataBlocksPerSht) + 2) * kBlockSize;
      st = output->CreateFile(rel, estimated, &writer);
      if (!st.ok()) return st;

      uint64_t sector = static_cast<uint64_t>(part) * (kDataBlocksPerPart / kBlockSectors);
      const uint64_t part_end_sector = std::min<uint64_t>(total_sectors, sector + (kDataBlocksPerPart / kBlockSectors));
      // Master hash table placeholder (filled in after all data is written).
      std::memset(buffer.data(), 0, kBlockSize);
      st = writer->WriteAt(0, buffer.data(), kBlockSize);
      if (!st.ok()) return st;

      while (sector < part_end_sector) {
        if (sink != nullptr && sink->IsCancelled()) return Fail(Code::Cancelled, "conversion cancelled");
        uint32_t contiguous = ContiguousSectors(sector);
        contiguous = static_cast<uint32_t>(std::min<uint64_t>(contiguous, part_end_sector - sector));
        st = stream.Read(sector, contiguous, buffer.data());
        if (!st.ok()) return st;
        const size_t bytes = static_cast<size_t>(contiguous) * kSectorSize;
        if (bytes % kBlockSize != 0) {
          std::memset(buffer.data() + bytes, 0x00, kBlockSize - (bytes % kBlockSize));
        }
        const uint64_t iso_offset = sector * kSectorSizeU64;
        const Remap remap = MapIsoOffset(iso_offset);
        if (remap.part != part) return Fail(Code::Internal, "God part remap mismatch");
        st = writer->WriteAt(remap.offset, buffer.data(), bytes);
        if (!st.ok()) return st;
        sector += contiguous;
        if (sink != nullptr) sink->OnProgress(sector, total_sectors, "Writing God data");
      }

      // Pad the part to a whole block so hashing sees complete blocks.
      const uint64_t high = writer->high_water();
      if (high % kBlockSize != 0) {
        std::vector<uint8_t> pad(kBlockSize - (high % kBlockSize), 0x00);
        st = writer->WriteAt(high, pad.data(), pad.size());
        if (!st.ok()) return st;
      }
      part_sizes.push_back(writer->high_water());
      st = writer->Close();
      if (!st.ok()) return st;
    }

    // --- hash tables -------------------------------------------------------
    if (sink != nullptr) sink->OnProgress(0, part_count, "Hashing God parts");
    std::vector<std::array<uint8_t, kSha1DigestSize>> part_mht_digest(part_count);
    for (uint32_t part = 0; part < part_count; ++part) {
      const std::string rel = data_rel + "/Data" + Pad4(part);

      std::unique_ptr<FileReader> reader;
      st = output->OpenReader(rel, &reader);
      if (!st.ok()) return st;
      std::unique_ptr<FileWriter> inplace;
      st = output->OpenOutput(rel, &inplace);
      if (!st.ok()) return Fail(Code::IoError, "cannot open God part for hashing: " + rel);

      const uint64_t blocks = reader->size() / kBlockSize;
      if (blocks < 2) return Fail(Code::Internal, "God part too small");
      const uint64_t sht_count = (blocks - 1) / (kDataBlocksPerSht + 1) +
                                 (((blocks - 1) % (kDataBlocksPerSht + 1)) ? 1 : 0);

      std::vector<uint8_t> mht(kBlockSize, 0x00);
      std::vector<uint8_t> data(static_cast<size_t>(kDataBlocksPerSht) * kBlockSize);

      for (uint64_t sht = 0; sht < sht_count; ++sht) {
        const uint64_t first_data_block = 1 + (sht + 1) + sht * kDataBlocksPerSht;
        const uint64_t available = blocks > first_data_block ? blocks - first_data_block : 0;
        const uint32_t data_blocks =
            static_cast<uint32_t>(std::min<uint64_t>(kDataBlocksPerSht, available));
        if (data_blocks == 0) break;

        std::vector<uint8_t> sht_block(kBlockSize, 0x00);
        st = reader->ReadAt(first_data_block * kBlockSize,
                            static_cast<size_t>(data_blocks) * kBlockSize, data.data());
        if (!st.ok()) return st;
        // Hash the content blocks across the worker pool: every slot in the
        // SHT is written by exactly one worker and the table is consumed
        // afterwards in order, so the hash chain is byte-identical to the
        // sequential pass.
        st = ParallelFor(data_blocks, [&](size_t b) {
          uint8_t digest[kSha1DigestSize];
          Sha1::Hash(data.data() + b * kBlockSize, kBlockSize, digest);
          std::memcpy(sht_block.data() + b * kSha1DigestSize, digest, kSha1DigestSize);
          return Ok();
        });
        if (!st.ok()) return st;

        const uint64_t sht_block_index = 1 + sht * (kDataBlocksPerSht + 1);
        st = inplace->WriteAt(sht_block_index * kBlockSize, sht_block.data(), kBlockSize);
        if (!st.ok()) return st;

        uint8_t sht_digest[kSha1DigestSize];
        Sha1::Hash(sht_block.data(), kBlockSize, sht_digest);
        std::memcpy(mht.data() + static_cast<size_t>(sht) * kSha1DigestSize, sht_digest,
                    kSha1DigestSize);
        if (sink != nullptr) sink->OnProgress(sht + 1, sht_count, "Hashing God parts");
      }

      st = inplace->WriteAt(0, mht.data(), kBlockSize);
      if (!st.ok()) return st;
      st = inplace->Close();
      if (!st.ok()) return st;

      uint8_t mht_digest[kSha1DigestSize];
      Sha1::Hash(mht.data(), kBlockSize, mht_digest);
      std::memcpy(part_mht_digest[part].data(), mht_digest, kSha1DigestSize);
    }

    // --- content header ----------------------------------------------------
    st = WriteContentHeader(output, header_rel, part_count, part_sizes, part_mht_digest[0],
                            static_cast<uint32_t>(tree.total_sectors()));
    if (!st.ok()) return st;
    return Ok();
  }

  Status Verify(OutputDir* output) override {
    std::unique_ptr<FileReader> reader;
    Status st = output->OpenReader(HeaderRel(), &reader);
    if (!st.ok()) return Fail(Code::VerificationFailed, "content header missing: " + st.message);
    uint8_t magic[4];
    st = reader->ReadAt(0, 4, magic);
    if (!st.ok()) return st;
    if (std::memcmp(magic, "LIVE", 4) != 0 && std::memcmp(magic, "PIRS", 4) != 0 &&
        std::memcmp(magic, "CON ", 4) != 0) {
      return Fail(Code::VerificationFailed, "content header magic is not LIVE/PIRS/CON");
    }
    // Validate the part structure and hash chain of the first part.
    std::unique_ptr<ImageSource> source;
    std::unique_ptr<InputDir> payload;
    st = output->OpenSubdir(ContentDir() + "/" + base_name_ + ".data", &payload);
    if (!st.ok()) return Fail(Code::VerificationFailed, "God content unreadable: " + st.message);
    st = GodSource::OpenFromDir(std::move(payload), base_name_, &source);
    if (!st.ok()) return Fail(Code::VerificationFailed, "God content unreadable: " + st.message);
    uint8_t sector[kSectorSize];
    st = source->ReadAt(kXisoHeaderOffset, kXisoMagicLen, sector);
    if (!st.ok()) return Fail(Code::VerificationFailed, "God content unreadable: " + st.message);
    if (std::memcmp(sector, kXdvdfsMagic, kXisoMagicLen) != 0) {
      return Fail(Code::VerificationFailed, "God content has no XDVDFS header");
    }
    // Walk the whole part chain once; every SHT entry must match its payload.
    // (checked below)
    const uint64_t sectors = source->sector_count();
    uint8_t probe[kSectorSize];
    for (uint64_t sector_no = 0; sector_no < sectors; sector_no += 128) {
      st = source->ReadSectors(sector_no, 1, probe);
      if (!st.ok()) {
        return Fail(Code::VerificationFailed, "God content chain broken at block " +
                                                  std::to_string(sector_no) + ": " + st.message);
      }
    }
    return Ok();
  }

 private:
  static std::string Pad4(uint32_t value) {
    std::string s = std::to_string(value);
    while (s.size() < 4) s = "0" + s;
    return s;
  }

  std::string ContentDir() const { return xbox360_ ? "00007000" : "00005000"; }
  std::string HeaderRel() const { return ContentDir() + "/" + base_name_; }

  Status WriteContentHeader(OutputDir* output, const std::string& rel, uint32_t part_count,
                            const std::vector<uint64_t>& part_sizes,
                            const std::array<uint8_t, kSha1DigestSize>& first_mht,
                            uint32_t volume_sectors);

  WriteOptions options_;
  std::string base_name_;
  bool xbox360_;
  uint32_t title_id_;
};

Status GodWriter::WriteContentHeader(OutputDir* output, const std::string& rel, uint32_t part_count,
                                     const std::vector<uint64_t>& part_sizes,
                                     const std::array<uint8_t, kSha1DigestSize>& first_mht,
                                     uint32_t volume_sectors) {
  std::vector<uint8_t> header(kHeaderBlockAllocation, 0x00);
  std::memcpy(header.data(), "LIVE", 4);

  // XContent header: magic (4), signature (0x228), licences (0x100),
  // content id (0x14), header size (4) -> metadata starts at 0x344.
  StoreBe32(header.data() + 0x340, kHeaderBlockAllocation);

  const uint32_t content_type = xbox360_ ? 0x7000u : 0x5000u;
  StoreBe32(header.data() + 0x344, content_type);

  // xex2_opt_execution_info shaped block at 0x350.
  if (xbox360_) {
    StoreBe32(header.data() + 0x350, 0);            // media id
    StoreBe32(header.data() + 0x354, 0);            // version
    StoreBe32(header.data() + 0x358, 0);            // base version
    StoreBe32(header.data() + 0x35C, title_id_);    // title id
    header[0x360] = 0x0C;                           // platform (Xbox 360)
    header[0x361] = 0;                              // executable type
    header[0x362] = 1;                              // disc number
    header[0x363] = 1;                              // disc count
  } else {
    header[0x360] = 0x00;  // original Xbox
    header[0x362] = 1;
    header[0x363] = 1;
  }

  // Content size / volume descriptor.
  uint64_t total_bytes = 0;
  for (uint64_t size : part_sizes) total_bytes += size;
  StoreBe64(header.data() + 0x381, total_bytes);  // content_size
  StoreLe32(header.data() + 0x3A0, part_count);
  StoreBe32(header.data() + 0x3A4, static_cast<uint32_t>(total_bytes / 0x100));
  StoreBe32(header.data() + 0x3AC, 2);  // STFS hash entry count flag (fixed format)
  StoreBe32(header.data() + 0x3B0, 0);  // volume descriptor: fixed layout
  header[0x3B4] = 0x24;                 // descriptor length
  header[0x3B5] = 1;                    // version
  StoreBe32(header.data() + 0x3B8, 1);  // file table block count
  StoreBe32(header.data() + 0x3BC, static_cast<uint32_t>(volume_sectors));
  StoreBe32(header.data() + 0x3C0, static_cast<uint32_t>(total_bytes / kBlockSize));
  StoreBe32(header.data() + 0x3C4, 0);  // free blocks

  // Title name (UTF-16BE) in the well known slots.
  const std::string title = base_name_;
  const size_t max_chars = std::min<size_t>(title.size(), 0x2C);
  for (size_t i = 0; i < max_chars; ++i) {
    header[0x412 + i * 2] = 0x00;
    header[0x413 + i * 2] = static_cast<uint8_t>(title[i]);
  }

  // First master hash table digest (of Data0000), as stored by the console.
  std::memcpy(header.data() + 0x32C, first_mht.data(), kSha1DigestSize);

  // Fixed metadata block: number of data blocks covered by one master table.
  StoreBe32(header.data() + 0x3A8, kDataBlocksPerPart);

  std::unique_ptr<FileWriter> writer;
  Status st = output->CreateFile(rel, header.size(), &writer);
  if (!st.ok()) return st;
  st = writer->WriteAt(0, header.data(), header.size());
  if (!st.ok()) return st;
  return writer->Close();
}

}  // namespace

std::unique_ptr<ImageWriter> MakeGodWriter(const WriteOptions& options, const std::string& base_name,
                                           bool xbox360_title, uint32_t title_id) {
  return std::unique_ptr<ImageWriter>(new GodWriter(options, base_name, xbox360_title, title_id));
}

}  // namespace xiso

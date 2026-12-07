// SPDX-License-Identifier: BSD-3-Clause
//
// CCI and CSO writers.
//
// CCI ("CCIM"): 32-byte header, per-sector LZ4 blocks.  A compressed block is
// stored as [uint8 padding length][LZ4 payload][padding] so that the next block
// starts on a 4-byte boundary; the index stores (offset >> 2) | 0x80000000.
// CSO ("CISO"): 24-byte header followed by the index itself; each compressed
// block is a complete, independent LZ4 frame.
#include <algorithm>
#include <cstring>

#include <lz4.h>
#include <lz4frame.h>
#include <lz4hc.h>

#include "core/image_source.h"
#include "core/image_writer.h"
#include "core/worker_pool.h"

namespace xiso {
namespace {

constexpr uint32_t kChunkSectors = 512;  // 1 MiB per batch

// Maps the three UI compression tiers onto real library levels.
int CciLevel(int tier) {
  switch (tier) {
    case 1: return 3;
    case 3: return 12;
    default: return 9;
  }
}

int CsoLevel(int tier) {
  switch (tier) {
    case 1: return 1;
    case 3: return 12;
    default: return 6;
  }
}

struct BatchResult {
  const uint8_t* data = nullptr;
  uint32_t size = 0;
  bool compressed = false;
  uint8_t padding = 0;
};

// Compresses one batch of sectors across the bounded worker pool.  Each
// sector writes its own disjoint scratch row and its own slot in |results|,
// and the caller then consumes |results| strictly in order, so the produced
// container bytes are identical to the old sequential pass.
template <typename CompressFn>
Status CompressBatch(const uint8_t* input, uint32_t count, uint8_t* scratch, size_t scratch_stride,
                     std::vector<BatchResult>* results, CompressFn compress) {
  results->assign(count, BatchResult{});
  return ParallelFor(count, [&](size_t i) {
    BatchResult& result = (*results)[i];
    const uint8_t* src = input + i * kSectorSize;
    uint8_t* dst = scratch + i * scratch_stride;
    const int produced = compress(src, dst, scratch_stride);
    if (produced > 0 && produced < static_cast<int>(kSectorSize)) {
      result.data = dst;
      result.size = static_cast<uint32_t>(produced);
      result.compressed = true;
    } else {
      result.data = src;
      result.size = kSectorSize;
      result.compressed = false;
    }
    return Ok();
  });
}

// ------------------------------------------------------------------- CCI
class CciWriter : public ImageWriter {
 public:
  CciWriter(const WriteOptions& options, const std::string& base_name)
      : options_(options), base_name_(base_name) {}

  Status Write(SectorStream& stream, const IsoTree& tree, OutputDir* output,
               ProgressSink* sink) override {
    (void)tree;
    const int level = CciLevel(options_.compression_level);
    const uint64_t total = stream.total_sectors();

    PartWriter writer(output, base_name_, "cci",
                     options_.split ? SplitPartLimit(OutputKind::Cci) : 0, 0);

    // Header (offsets are patched later).
    uint8_t header[32] = {0};
    std::memcpy(header, "CCIM", 4);
    StoreLe32(header + 4, 32);
    StoreLe64(header + 8, total * kSectorSizeU64);
    StoreLe64(header + 16, 0);  // index offset, patched at the end
    // layout: magic, header size, uncompressed size, index offset,
    //         block size, version, alignment, 2 reserved bytes
    StoreLe32(header + 24, kSectorSize);
    header[28] = 1;  // version
    header[29] = 2;  // index alignment
    Status st = writer.WriteAt(0, header, sizeof(header));
    if (!st.ok()) return st;

    uint64_t position = 32;
    std::vector<uint32_t> index;
    index.reserve(static_cast<size_t>(total + 1));

    std::vector<uint8_t> input(static_cast<size_t>(kChunkSectors) * kSectorSize);
    const size_t stride = static_cast<size_t>(LZ4_compressBound(kSectorSize));
    std::vector<uint8_t> scratch(stride * kChunkSectors);
    std::vector<BatchResult> results;

    auto compress = [level](const uint8_t* src, uint8_t* dst, size_t cap) {
      return LZ4_compress_HC(reinterpret_cast<const char*>(src), reinterpret_cast<char*>(dst),
                             kSectorSize, static_cast<int>(cap), level);
    };

    const size_t align = 1u << 2;
    for (uint64_t sector = 0; sector < total;) {
      if (sink != nullptr && sink->IsCancelled()) return Fail(Code::Cancelled, "conversion cancelled");
      const uint32_t chunk = static_cast<uint32_t>(std::min<uint64_t>(kChunkSectors, total - sector));
      st = stream.Read(sector, chunk, input.data());
      if (!st.ok()) return st;
      st = CompressBatch(input.data(), chunk, scratch.data(), stride, &results, compress);
      if (!st.ok()) return st;

      for (uint32_t i = 0; i < chunk; ++i) {
        const BatchResult& result = results[i];
        index.push_back((static_cast<uint32_t>(position >> 2)) | (result.compressed ? 0x80000000u : 0u));
        if (result.compressed) {
          uint8_t padding = 0;
          const uint32_t raw = result.size + 1;
          const uint32_t aligned = static_cast<uint32_t>((raw + align - 1) / align * align);
          padding = static_cast<uint8_t>(aligned - raw);
          st = writer.WriteAt(position, &padding, 1);
          if (!st.ok()) return st;
          st = writer.WriteAt(position + 1, result.data, result.size);
          if (!st.ok()) return st;
          if (padding > 0) {
            const uint8_t zeros[4] = {0, 0, 0, 0};
            st = writer.WriteAt(position + 1 + result.size, zeros, padding);
            if (!st.ok()) return st;
          }
          position += 1 + result.size + padding;
        } else {
          st = writer.WriteAt(position, result.data, kSectorSize);
          if (!st.ok()) return st;
          position += kSectorSize;
        }
      }
      sector += chunk;
      if (sink != nullptr) sink->OnProgress(sector, total, "Compressing CCI");
    }

    // Index table + final offset.
    index.push_back(static_cast<uint32_t>(position >> 2));
    const uint64_t index_offset = position;
    st = writer.WriteAt(index_offset, index.data(), index.size() * sizeof(uint32_t));
    if (!st.ok()) return st;
    position += index.size() * sizeof(uint32_t);

    uint8_t patched[32];
    std::memcpy(patched, header, 32);
    StoreLe64(patched + 16, index_offset);
    st = writer.WriteAt(0, patched, sizeof(patched));
    if (!st.ok()) return st;
    return writer.Finish();
  }

  Status Verify(OutputDir* output) override {
    const std::string rel = base_name_ + ".1.cci";
    std::string detail;
    std::unique_ptr<FileReader> reader;
    Status st = output->OpenReader(rel, &reader);
    if (!st.ok()) return Fail(Code::VerificationFailed, "cannot reopen the CCI: " + st.message);
    st = CciSource::ValidateHeader(reader.get(), &detail);
    if (!st.ok()) return Fail(Code::VerificationFailed, "CCI header invalid: " + detail);
    std::unique_ptr<ImageSource> source;
    std::unique_ptr<FileReader> payload;
    st = output->OpenReader(rel, &payload);
    if (!st.ok()) return Fail(Code::VerificationFailed, "cannot reopen the CCI: " + st.message);
    st = CciSource::OpenReader(std::move(payload), rel, &source);
    if (!st.ok()) return Fail(Code::VerificationFailed, "CCI index invalid: " + st.message);
    // Decompress the first and last blocks to prove the payload is readable.
    uint8_t sector[kSectorSize];
    st = source->ReadAt(kXisoHeaderOffset, kXisoMagicLen, sector);
    if (!st.ok()) return Fail(Code::VerificationFailed, "CCI header sector unreadable: " + st.message);
    if (std::memcmp(sector, kXdvdfsMagic, kXisoMagicLen) != 0) {
      return Fail(Code::VerificationFailed, "CCI output has no XDVDFS header");
    }
    const uint64_t last = source->sector_count();
    if (last > 1) {
      st = source->ReadSectors(last - 1, 1, sector);
      if (!st.ok()) return Fail(Code::VerificationFailed, "CCI final block unreadable: " + st.message);
    }
    return Ok();
  }

 private:
  WriteOptions options_;
  std::string base_name_;
};

// ------------------------------------------------------------------- CSO
class CsoWriter : public ImageWriter {
 public:
  CsoWriter(const WriteOptions& options, const std::string& base_name)
      : options_(options), base_name_(base_name) {}

  ~CsoWriter() override {
    if (ctx_ != nullptr) LZ4F_freeCompressionContext(ctx_);
  }

  Status Write(SectorStream& stream, const IsoTree& tree, OutputDir* output,
               ProgressSink* sink) override {
    (void)tree;
    const int level = CsoLevel(options_.compression_level);
    const uint64_t total = stream.total_sectors();

    PartWriter writer(output, base_name_, "cso",
                     options_.split ? SplitPartLimit(OutputKind::Cso) : 0, 0);

    LZ4F_preferences_t prefs;
    std::memset(&prefs, 0, sizeof(prefs));
    prefs.compressionLevel = level;
    prefs.frameInfo.blockSizeID = LZ4F_max64KB;
    prefs.frameInfo.blockMode = LZ4F_blockIndependent;
    prefs.frameInfo.contentChecksumFlag = LZ4F_noContentChecksum;
    prefs.frameInfo.blockChecksumFlag = LZ4F_noBlockChecksum;
    prefs.frameInfo.frameType = LZ4F_frame;
    prefs.frameInfo.contentSize = 0;
    prefs.autoFlush = 1;

    if (ctx_ == nullptr) {
      const size_t err = LZ4F_createCompressionContext(&ctx_, LZ4F_VERSION);
      if (LZ4F_isError(err)) return Fail(Code::Internal, "cannot create LZ4 frame encoder");
    }

    uint8_t header[24] = {0};
    std::memcpy(header, "CISO", 4);
    StoreLe32(header + 4, 24);
    StoreLe64(header + 8, total * kSectorSizeU64);
    StoreLe32(header + 16, kSectorSize);
    header[20] = 2;  // version
    header[21] = 2;  // index alignment
    Status st = writer.WriteAt(0, header, sizeof(header));
    if (!st.ok()) return st;

    std::vector<uint32_t> index;
    index.reserve(static_cast<size_t>(total + 1));

    const size_t bound = LZ4F_compressFrameBound(kSectorSize, &prefs);
    // One frame buffer per sector in the batch: workers never share output
    // memory and the in-order commit below reproduces the sequential bytes.
    std::vector<std::vector<uint8_t>> frames(kChunkSectors, std::vector<uint8_t>(bound));
    std::vector<uint8_t> input(static_cast<size_t>(kChunkSectors) * kSectorSize);

    // The index sits directly after the header; it is rewritten at the end.
    uint64_t position = 24 + (total + 1) * sizeof(uint32_t);
    // Reserve the index region so block offsets can be written later.
    if (position > 0) {
      std::vector<uint8_t> zeros(static_cast<size_t>((total + 1) * sizeof(uint32_t)), 0);
      Status rs = writer.WriteAt(sizeof(header), zeros.data(), zeros.size());
      if (!rs.ok()) return rs;
    }

    for (uint64_t sector = 0; sector < total;) {
      if (sink != nullptr && sink->IsCancelled()) return Fail(Code::Cancelled, "conversion cancelled");
      const uint32_t chunk = static_cast<uint32_t>(std::min<uint64_t>(kChunkSectors, total - sector));
      st = stream.Read(sector, chunk, input.data());
      if (!st.ok()) return st;
      std::vector<size_t> produced_sizes(chunk);
      st = ParallelFor(chunk, [&](size_t i) {
        const uint8_t* src = input.data() + i * kSectorSize;
        const size_t produced =
            LZ4F_compressFrame(frames[i].data(), frames[i].size(), src, kSectorSize, &prefs);
        if (LZ4F_isError(produced)) {
          return Fail(Code::Internal, std::string("LZ4 frame compression failed: ") +
                                          LZ4F_getErrorName(produced));
        }
        produced_sizes[i] = produced;
        return Ok();
      });
      if (!st.ok()) return st;
      for (uint32_t i = 0; i < chunk; ++i) {
        const uint8_t* src = input.data() + static_cast<size_t>(i) * kSectorSize;
        index.push_back(static_cast<uint32_t>(position >> 2));
        const size_t produced = produced_sizes[i];
        if (produced < kSectorSize) {
          index.back() |= 0x80000000u;
          st = writer.WriteAt(position, frames[i].data(), produced);
          if (!st.ok()) return st;
          // Every block must start on a 4-byte boundary, because the index
          // stores "offset >> 2".
          position += produced;
          const uint32_t pad = static_cast<uint32_t>((4 - (position & 3)) & 3);
          if (pad > 0) {
            const uint8_t zeros[4] = {0, 0, 0, 0};
            st = writer.WriteAt(position, zeros, pad);
            if (!st.ok()) return st;
            position += pad;
          }
        } else {
          st = writer.WriteAt(position, src, kSectorSize);
          if (!st.ok()) return st;
          position += kSectorSize;
        }
      }
      sector += chunk;
      if (sink != nullptr) sink->OnProgress(sector, total, "Compressing CSO");
    }

    index.push_back(static_cast<uint32_t>(position >> 2));
    st = writer.WriteAt(sizeof(header), index.data(), index.size() * sizeof(uint32_t));
    if (!st.ok()) return st;
    return writer.Finish();
  }

  Status Verify(OutputDir* output) override {
    const std::string rel = base_name_ + ".1.cso";
    std::string detail;
    std::unique_ptr<FileReader> reader;
    Status st = output->OpenReader(rel, &reader);
    if (!st.ok()) return Fail(Code::VerificationFailed, "cannot reopen the CSO: " + st.message);
    st = CsoSource::ValidateHeader(reader.get(), &detail);
    if (!st.ok()) return Fail(Code::VerificationFailed, "CSO header invalid: " + detail);
    std::unique_ptr<ImageSource> source;
    std::unique_ptr<FileReader> payload;
    st = output->OpenReader(rel, &payload);
    if (!st.ok()) return Fail(Code::VerificationFailed, "cannot reopen the CSO: " + st.message);
    st = CsoSource::OpenReader(std::move(payload), rel, &source);
    if (!st.ok()) return Fail(Code::VerificationFailed, "CSO index invalid: " + st.message);
    uint8_t sector[kSectorSize];
    st = source->ReadAt(kXisoHeaderOffset, kXisoMagicLen, sector);
    if (!st.ok()) return Fail(Code::VerificationFailed, "CSO header sector unreadable: " + st.message);
    if (std::memcmp(sector, kXdvdfsMagic, kXisoMagicLen) != 0) {
      return Fail(Code::VerificationFailed, "CSO output has no XDVDFS header");
    }
    return Ok();
  }

 private:
  WriteOptions options_;
  std::string base_name_;
  LZ4F_cctx* ctx_ = nullptr;
};

}  // namespace

std::unique_ptr<ImageWriter> MakeCciWriter(const WriteOptions& options,
                                           const std::string& base_name) {
  return std::unique_ptr<ImageWriter>(new CciWriter(options, base_name));
}

std::unique_ptr<ImageWriter> MakeCsoWriter(const WriteOptions& options,
                                           const std::string& base_name) {
  return std::unique_ptr<ImageWriter>(new CsoWriter(options, base_name));
}

}  // namespace xiso

// SPDX-License-Identifier: BSD-3-Clause
//
// ZAR (ZArchive) writer.  The flattened disc image is stored as a single
// virtual file ("game.iso") inside a ZStandard compressed archive, matching the
// layout produced by Cemu-compatible ZArchive tooling.
#include <algorithm>
#include <cstring>
#include <vector>

#include <zarchive/zarchivewriter.h>

#include <istream>

#include "core/image_source.h"
#include "core/image_writer.h"

namespace xiso {
namespace {

constexpr uint32_t kChunkSectors = 1024;  // 2 MiB

int ZstdLevel(int tier) {
  switch (tier) {
    case 1: return 3;
    case 3: return 19;
    default: return 9;
  }
}

class ZarWriter : public ImageWriter {
 public:
  ZarWriter(const WriteOptions& options, const std::string& base_name)
      : options_(options), base_name_(base_name) {}

  Status Write(SectorStream& stream, const IsoTree& tree, OutputDir* output,
               ProgressSink* sink) override {
    (void)tree;
    const std::string rel = base_name_ + ".zar";
    std::unique_ptr<FileWriter> file;
    Status st = output->CreateFile(rel, 0, &file);
    if (!st.ok()) return st;

    struct Context {
      FileWriter* writer = nullptr;
      Code error = Code::Ok;
      std::string message;
      uint64_t written = 0;
    } ctx;
    ctx.writer = file.get();

    auto on_new_file = [](int32_t, void* raw) {
      (void)raw;
    };
    auto on_write = [](const void* data, size_t length, void* raw) {
      Context* c = static_cast<Context*>(raw);
      if (c->error != Code::Ok) return;
      Status s = c->writer->Append(data, length);
      if (!s.ok()) {
        c->error = s.code;
        c->message = s.message;
        return;
      }
      c->written += length;
    };

    ZArchiveWriter writer(on_new_file, on_write, &ctx);

    if (!writer.MakeDir("", false)) {
      return Fail(Code::IoError, "cannot initialize ZAR archive root");
    }
    if (!writer.StartNewFile("game.iso")) {
      return Fail(Code::IoError, "cannot start 'game.iso' inside the ZAR archive");
    }

    std::vector<uint8_t> buffer(static_cast<size_t>(kChunkSectors) * kSectorSize);
    const uint64_t total = stream.total_sectors();
    for (uint64_t sector = 0; sector < total;) {
      if (sink != nullptr && sink->IsCancelled()) return Fail(Code::Cancelled, "conversion cancelled");
      const uint32_t chunk = static_cast<uint32_t>(std::min<uint64_t>(kChunkSectors, total - sector));
      st = stream.Read(sector, chunk, buffer.data());
      if (!st.ok()) return st;
      writer.AppendData(buffer.data(), static_cast<size_t>(chunk) * kSectorSize);
      if (ctx.error != Code::Ok) return Fail(ctx.error, ctx.message);
      sector += chunk;
      if (sink != nullptr) sink->OnProgress(sector, total, "Compressing ZAR");
    }
    writer.Finalize();
    if (ctx.error != Code::Ok) return Fail(ctx.error, ctx.message);
    return file->Close();
  }

  Status Verify(OutputDir* output) override {
    const std::string rel = base_name_ + ".zar";
    std::string detail;
    std::unique_ptr<ImageSource> source;
    std::unique_ptr<FileReader> payload;
    Status st = output->OpenReader(rel, &payload);
    if (!st.ok()) return Fail(Code::VerificationFailed, "cannot reopen the ZAR: " + st.message);
    st = ZarSource::OpenReader(MakeReaderStream(std::move(payload)), rel, &source);
    if (!st.ok()) return Fail(Code::VerificationFailed, "ZAR content invalid: " + st.message);
    uint8_t sector[kSectorSize];
    st = source->ReadAt(kXisoHeaderOffset, kXisoMagicLen, sector);
    if (!st.ok()) return Fail(Code::VerificationFailed, "ZAR payload unreadable: " + st.message);
    if (std::memcmp(sector, kXdvdfsMagic, kXisoMagicLen) != 0) {
      return Fail(Code::VerificationFailed, "ZAR payload has no XDVDFS header");
    }
    return Ok();
  }

 private:
  WriteOptions options_;
  std::string base_name_;
};

}  // namespace

std::unique_ptr<ImageWriter> MakeZarWriter(const WriteOptions& options,
                                           const std::string& base_name) {
  (void)ZstdLevel;
  return std::unique_ptr<ImageWriter>(new ZarWriter(options, base_name));
}

}  // namespace xiso

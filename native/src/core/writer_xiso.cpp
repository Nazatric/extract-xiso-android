// SPDX-License-Identifier: BSD-3-Clause
//
// XISO / ISO writer.  Produces a stripped XDVDFS image (header at offset 0)
// that extract-xiso, XGDTool, xemu and Xenia all accept.
#include <algorithm>
#include <cstring>

#include "core/image_source.h"
#include "core/image_writer.h"

namespace xiso {
namespace {

constexpr uint32_t kChunkSectors = 1024;              // 2 MiB batched I/O
constexpr uint64_t kSplitLimit = 0xFF000000ull;       // FAT32 friendly split point

class XisoWriter : public ImageWriter {
 public:
  XisoWriter(const WriteOptions& options, const std::string& base_name)
      : options_(options), base_name_(base_name) {}

  Status Write(SectorStream& stream, const IsoTree& tree, OutputDir* output,
               ProgressSink* sink) override {
    const uint32_t volume_sectors = static_cast<uint32_t>(tree.total_sectors());
    PartWriter writer(output, base_name_, "iso", options_.split ? kSplitLimit : 0,
                      stream.total_sectors() * kSectorSizeU64);

    std::vector<uint8_t> buffer(static_cast<size_t>(kChunkSectors) * kSectorSize);

    const uint64_t total = stream.total_sectors();
    if (sink != nullptr) sink->OnProgress(0, total, "Writing ISO");

    for (uint64_t sector = 0; sector < total;) {
      if (sink != nullptr && sink->IsCancelled()) {
        writer.Finish();
        return Fail(Code::Cancelled, "conversion cancelled");
      }
      const uint32_t chunk = static_cast<uint32_t>(std::min<uint64_t>(kChunkSectors, total - sector));
      Status st = stream.Read(sector, chunk, buffer.data());
      if (!st.ok()) return st;
      st = writer.WriteAt(sector * kSectorSizeU64, buffer.data(),
                          static_cast<size_t>(chunk) * kSectorSize);
      if (!st.ok()) return st;
      sector += chunk;
      if (sink != nullptr) sink->OnProgress(sector, total, "Writing ISO");
    }
    (void)volume_sectors;
    return writer.Finish();
  }

  Status Verify(OutputDir* output) override {
    std::unique_ptr<FileReader> reader;
    Status st = FileReader::OpenPath(JoinPath(output->Describe(), base_name_ + ".1.iso"), &reader);
    if (!st.ok()) return Fail(Code::VerificationFailed, "cannot reopen the written ISO: " + st.message);
    uint8_t header[kSectorSize];
    if (reader->size() < kXisoHeaderOffset + kSectorSize) {
      return Fail(Code::VerificationFailed, "written ISO is truncated");
    }
    st = reader->ReadAt(kXisoHeaderOffset, sizeof(header), header);
    if (!st.ok()) return st;
    if (std::memcmp(header, kXdvdfsMagic, kXisoMagicLen) != 0) {
      return Fail(Code::VerificationFailed, "written ISO lacks the XDVDFS magic");
    }
    const uint32_t root_sector = LoadLe32(header + 20);
    const uint32_t root_size = LoadLe32(header + 24);
    if (root_sector == 0 || root_size == 0) {
      return Fail(Code::VerificationFailed, "written ISO has an empty root directory");
    }
    if (root_sector * kSectorSizeU64 + root_size > reader->size()) {
      return Fail(Code::VerificationFailed, "written ISO root directory is out of bounds");
    }
    std::vector<uint8_t> table(root_size);
    st = reader->ReadAt(root_sector * kSectorSizeU64, table.size(), table.data());
    if (!st.ok()) return st;
    RawEntry entry;
    if (!DecodeEntryHeader(table, 0, &entry)) {
      return Fail(Code::VerificationFailed, "written ISO has an unreadable root entry");
    }
    return Ok();
  }

 private:
  WriteOptions options_;
  std::string base_name_;
};

}  // namespace

std::unique_ptr<ImageWriter> MakeXisoWriter(const WriteOptions& options,
                                            const std::string& base_name) {
  return std::unique_ptr<ImageWriter>(new XisoWriter(options, base_name));
}

}  // namespace xiso

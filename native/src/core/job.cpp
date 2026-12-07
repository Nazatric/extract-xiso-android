// SPDX-License-Identifier: BSD-3-Clause
#include "core/job.h"

#include "core/platform.h"

#include <algorithm>
#include <chrono>
#include <cstring>

namespace xiso {
namespace {

struct KindInfo {
  OutputKind kind;
  const char* name;
  const char* extension;
  const char* description;
};

const KindInfo kKinds[] = {
    {OutputKind::Extract, "Extract", "", "Copy the complete game file system into a folder"},
    {OutputKind::Iso, "ISO / XISO", "iso", "Standard XDVDFS disc image (xemu, Xenia, burners)"},
    {OutputKind::God, "GOD", "", "Games on Demand content package with hash tables"},
    {OutputKind::Cci, "CCI", "cci", "LZ4 block compressed image (fast, random access)"},
    {OutputKind::Cso, "CSO", "cso", "Compressed ISO with LZ4 frames"},
    {OutputKind::Zar, "ZAR", "zar", "ZStandard archive with the image stored inside"},
};

const KindInfo* Find(OutputKind kind) {
  for (const auto& info : kKinds) {
    if (info.kind == kind) return &info;
  }
  return nullptr;
}

std::string SanitizeBaseName(const std::string& name) {
  std::string out;
  out.reserve(name.size());
  for (char c : name) {
    const bool ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') ||
                    (c >= '0' && c <= '9') || c == '-' || c == '_' || c == '.' || c == ' ';
    out.push_back(ok ? c : '_');
  }
  while (!out.empty() && out.back() == ' ') out.pop_back();
  if (out.empty()) out = "game";
  return out;
}

}  // namespace

const char* OutputKindName(OutputKind kind) {
  const KindInfo* info = Find(kind);
  return info != nullptr ? info->name : "Unknown";
}

const char* OutputKindExtension(OutputKind kind) {
  const KindInfo* info = Find(kind);
  return info != nullptr ? info->extension : "";
}

const char* OutputKindDescription(OutputKind kind) {
  const KindInfo* info = Find(kind);
  return info != nullptr ? info->description : "";
}

std::vector<OutputKind> SupportedOutputsForFolder() {
  return {OutputKind::Extract, OutputKind::Iso, OutputKind::God, OutputKind::Cci,
          OutputKind::Cso, OutputKind::Zar};
}

bool IsConversionSupported(Format source_format, OutputKind target) {
  switch (source_format) {
    case Format::XboxIso:
    case Format::God:
    case Format::Cci:
    case Format::Cso:
    case Format::Zar:
      // Every container can be unpacked, re-packed or turned into a folder.
      return true;
    case Format::Folder:
      return target != OutputKind::Extract;
    case Format::Unknown:
      break;
  }
  return false;
}

std::vector<OutputKind> SupportedOutputs(Format source_format) {
  std::vector<OutputKind> out;
  for (const auto& info : kKinds) {
    if (IsConversionSupported(source_format, info.kind)) out.push_back(info.kind);
  }
  return out;
}

uint64_t SplitPartLimit(OutputKind kind) {
  switch (kind) {
    case OutputKind::Iso:
      return 0xFF000000ull;  // 4080 MiB, the classic FAT32 split point
    case OutputKind::Cci:
    case OutputKind::Cso:
      return 0xFFBF6000ull;  // 4092 MiB, kept just under 4 GiB
    case OutputKind::Extract:
    case OutputKind::God:
    case OutputKind::Zar:
      break;
  }
  // A GOD package is a folder of blocks and a ZAR is a single stream: neither
  // is ever cut into numbered parts.
  return 0;
}

uint32_t PartCountFor(OutputKind kind, uint64_t total_bytes) {
  const uint64_t limit = SplitPartLimit(kind);
  if (limit == 0 || total_bytes == 0) return 1;
  const uint64_t parts = (total_bytes + limit - 1) / limit;
  return static_cast<uint32_t>(parts == 0 ? 1 : parts);
}

Status EstimateOutputBytes(const JobRequest& request, uint64_t* bytes_needed,
                           std::string* explanation) {
  *bytes_needed = 0;
  explanation->clear();

  ImageProbe probe;
  Status st = ProbeImage(request.source_path, &probe);
  if (!st.ok()) {
    explanation->assign(st.message);
    return st;
  }

  switch (request.target) {
    case OutputKind::Extract: {
      // Real file bytes plus 2% slack for cluster/alignment overhead.
      *bytes_needed = probe.total_file_bytes + probe.total_file_bytes / 50 + (1u << 20);
      explanation->assign("extracted files");
      break;
    }
    case OutputKind::Iso: {
      const uint64_t sectors = probe.volume_sectors != 0 ? probe.volume_sectors
                                                         : NumSectors(probe.size_bytes);
      *bytes_needed = sectors * kSectorSizeU64 + kXisoFileModulus;
      explanation->assign("ISO image");
      break;
    }
    case OutputKind::God: {
      // 4 KiB data blocks plus one hash block per 204 data blocks.
      const uint64_t data_blocks = (probe.size_bytes + kSectorSizeU64 - 1) / kSectorSizeU64 * kSectorSizeU64 / 4096 + 8;
      *bytes_needed = data_blocks * 4096 + (data_blocks / 204 + 4) * 4096 + 0x10000;
      explanation->assign("GOD content package");
      break;
    }
    case OutputKind::Cci:
    case OutputKind::Cso:
    case OutputKind::Zar: {
      // Worst case incompressible data: input size + ~1% framing.
      *bytes_needed = probe.total_file_bytes + probe.total_file_bytes / 100 + (1u << 20);
      if (request.target == OutputKind::Cso) {
        *bytes_needed += (probe.volume_sectors + 1) * 4;
      }
      explanation->assign("compressed image (worst case, incompressible)");
      break;
    }
  }
  if (*bytes_needed == 0) *bytes_needed = 1u << 20;
  return Ok();
}

namespace {

Status PrepareOutputDir(const std::string& path) {
  if (path.empty()) return Fail(Code::InvalidArgument, "no output directory selected");
  std::unique_ptr<OutputDir> dir;
  Status st = GetPlatform()->OpenOutputDir(path, &dir);
  if (!st.ok()) return st;
  return dir->MakeDirs("");
}

}  // namespace

Status RunJob(const JobRequest& request, ProgressSink* sink, JobResult* result) {
  const auto started = std::chrono::steady_clock::now();
  *result = JobResult();

  if (request.source_path.empty()) {
    return result->status = Fail(Code::InvalidArgument, "no source selected");
  }
  const Format source_format = DetectFormatFromPath(request.source_path);
  if (source_format == Format::Unknown) {
    return result->status = Fail(Code::NotAnImage,
                                 "'" + BaseName(request.source_path) +
                                     "' is not a recognised Xbox disc image or game folder");
  }
  if (!IsConversionSupported(source_format, request.target)) {
    return result->status =
               Fail(Code::UnsupportedConversion, std::string("Cannot convert ") +
                                                     FormatName(source_format) + " to " +
                                                     OutputKindName(request.target));
  }
  Status st = PrepareOutputDir(request.output_dir);
  if (!st.ok()) return result->status = st;

  uint64_t needed = 0;
  std::string explanation;
  st = EstimateOutputBytes(request, &needed, &explanation);
  if (!st.ok()) return result->status = st;
  const uint64_t available = GetPlatform()->FreeSpace(request.output_dir);
  if (available > 0 && available < needed) {
    return result->status = Fail(Code::LimitExceeded,
                                 "Not enough free space in the output folder: need about " +
                                     FormatBytes(needed) + " (" + explanation + "), only " +
                                     FormatBytes(available) + " available");
  }

  const std::string chosen_name = request.base_name.empty()
                                      ? StripExtension(BaseName(request.source_path))
                                      : request.base_name;
  const std::string base_name = SanitizeBaseName(chosen_name);

  std::unique_ptr<OutputDir> output;
  st = GetPlatform()->OpenOutputDir(request.output_dir, &output);
  if (!st.ok()) return result->status = st;
  WriteOptions options;
  options.compression_level = request.compression_level;
  options.split = request.split;
  options.scrub = request.scrub;
  options.keep_system_update = !request.skip_system_update;
  options.tool_tag = request.tool_tag;

  if (request.target == OutputKind::Extract) {
    if (source_format == Format::Folder) {
      return result->status = Fail(Code::UnsupportedConversion,
                                   "the source is already an extracted game folder");
    }
    std::unique_ptr<ImageSource> source;
    st = OpenImage(request.source_path, &source);
    if (!st.ok()) return result->status = st;
    IsoTree tree;
    st = tree.BuildFromImage(*source);
    if (!st.ok()) return result->status = st;
    const std::string root = base_name;
    st = output->MakeDirs(root);
    if (!st.ok()) return result->status = st;
    std::unique_ptr<OutputDir> target;
    st = GetPlatform()->OpenOutputDir(JoinPath(request.output_dir, root), &target);
    if (!st.ok()) return result->status = st;
    st = ExtractTree(*source, tree, target.get(), sink, request.skip_system_update);
    if (!st.ok()) {
      if (st.code == Code::Cancelled) output->Remove(root);
      return result->status = st;
    }
    result->outputs.push_back(output->DisplayPath(root));
    result->total_bytes = tree.total_file_bytes();
    if (request.verify) {
      // Re-probe the extracted tree: it must contain the launcher executable
      // and the same number of files.
      ImageProbe extracted;
      Status probe_status = ProbeImage(JoinPath(request.output_dir, root), &extracted);
      if (!probe_status.ok()) {
        return result->status =
                   Fail(Code::VerificationFailed, "extracted folder unreadable: " + probe_status.message);
      }
      if (extracted.file_count != tree.file_count()) {
        return result->status = Fail(Code::VerificationFailed,
                                     "extracted file count mismatch: expected " +
                                         std::to_string(tree.file_count()) + ", found " +
                                         std::to_string(extracted.file_count));
      }
      result->verification = "file tree verified (" + std::to_string(extracted.file_count) +
                             " files, " + FormatBytes(extracted.total_file_bytes) + ")";
    }
    result->elapsed_ms = static_cast<uint64_t>(
        std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - started)
            .count());
    return result->status = Ok();
  }

  // Image style outputs: build the flat sector stream once.
  std::unique_ptr<ImageSource> source;
  std::unique_ptr<InputDir> folder_input;
  IsoTree tree;
  uint32_t volume_sectors = 0;
  uint64_t file_time = 0;

  std::unique_ptr<NodeDataProvider> files;
  if (source_format == Format::Folder) {
    st = GetPlatform()->OpenInputDir(request.source_path, &folder_input);
    if (!st.ok()) return result->status = st;
    std::vector<InputDir::Entry> entries;
    st = folder_input->List(&entries);
    if (!st.ok()) return result->status = st;
    if (entries.empty()) {
      return result->status = Fail(Code::InvalidArgument, "the selected folder is empty");
    }
    st = tree.BuildFromListing(entries, BaseName(request.source_path));
    if (!st.ok()) return result->status = st;
    st = tree.Layout(kXisoRootDirSector);
    if (!st.ok()) return result->status = st;
    volume_sectors = static_cast<uint32_t>(tree.total_sectors());
    const uint64_t now = static_cast<uint64_t>(std::chrono::duration_cast<std::chrono::seconds>(
                                                   std::chrono::system_clock::now().time_since_epoch())
                                                   .count());
      // Windows FILETIME: 100 ns ticks since 1601-01-01.
    file_time = (now + 11644473600ull) * 10000000ull;
  } else {
    st = OpenImage(request.source_path, &source);
    if (!st.ok()) return result->status = st;
    st = tree.BuildFromImage(*source);
    if (!st.ok()) return result->status = st;
    st = tree.Layout(kXisoRootDirSector);
    if (!st.ok()) return result->status = st;
    volume_sectors = static_cast<uint32_t>(tree.total_sectors());
    file_time = source->file_time() != 0
                    ? source->file_time()
                    : static_cast<uint64_t>((std::chrono::duration_cast<std::chrono::seconds>(
                                                 std::chrono::system_clock::now().time_since_epoch())
                                                 .count() +
                                             11644473600ull) *
                                            10000000ull);
  }

  files = source != nullptr ? MakeImageDataProvider(source.get())
                            : MakeFolderDataProvider(folder_input.get());
  TreeSectorStream stream(std::move(files), &tree, volume_sectors, file_time, options.tool_tag);

  std::unique_ptr<ImageWriter> writer;
  const std::string container_name =
      source_format == Format::Folder ? base_name : SanitizeBaseName(base_name);
  switch (request.target) {
    case OutputKind::Iso:
      writer = MakeXisoWriter(options, container_name);
      break;
    case OutputKind::God:
      writer = MakeGodWriter(options, container_name, request.xbox360, request.title_id);
      break;
    case OutputKind::Cci:
      writer = MakeCciWriter(options, container_name);
      break;
    case OutputKind::Cso:
      writer = MakeCsoWriter(options, container_name);
      break;
    case OutputKind::Zar:
      writer = MakeZarWriter(options, container_name);
      break;
    case OutputKind::Extract:
      return result->status = Fail(Code::Internal, "unreachable conversion target");
  }
  if (writer == nullptr) return result->status = Fail(Code::UnsupportedConversion, "no writer available");

  st = writer->Write(stream, tree, output.get(), sink);
  // A cancel request may arrive while the final chunk is being flushed.
  if (st.ok() && sink != nullptr && sink->IsCancelled()) {
    st = Fail(Code::Cancelled, "conversion cancelled");
  }
  if (!st.ok()) {
    if (st.code == Code::Cancelled) {
      // Remove every partial artefact of this job.
      if (request.target == OutputKind::Zar) {
        output->Remove(container_name + ".zar");
      } else if (request.target == OutputKind::God) {
        const std::string root = request.xbox360 ? "00007000" : "00005000";
        output->Remove(JoinPath(root, container_name));
        output->Remove(JoinPath(root, container_name + ".data"));
      } else {
        const char* ext = OutputKindExtension(request.target);
        for (uint32_t i = 1; i <= 16; ++i) {
          std::string rel = container_name + "." + std::to_string(i);
          if (ext[0] != '\0') rel += std::string(".") + ext;
          output->Remove(rel);
        }
      }
    }
    return result->status = st;
  }

  if (request.verify) {
    st = writer->Verify(output.get());
    if (!st.ok()) {
      return result->status = Fail(Code::VerificationFailed, st.message);
    }
    result->verification = "container headers, index tables and payload verified";
  }

  // Collect the produced file names (split containers may create several).
  const char* extension = OutputKindExtension(request.target);
  if (request.target == OutputKind::Zar) {
    // ZArchive containers are a single file, without the ".1" part suffix.
    const std::string rel = container_name + ".zar";
    if (output->Exists(rel)) result->outputs.push_back(output->DisplayPath(rel));
  } else if (request.target == OutputKind::God) {
    // The ".data" folder is the addressable payload; the content header sits
    // next to it in the same content directory.
    result->outputs.push_back(output->DisplayPath(
        JoinPath(request.xbox360 ? "00007000" : "00005000", container_name + ".data")));
  } else {
    for (uint32_t i = 0;; ++i) {
      std::string rel = container_name + "." + std::to_string(i + 1);
      if (extension[0] != '\0') rel += std::string(".") + extension;
      if (!output->Exists(rel)) break;
      result->outputs.push_back(output->DisplayPath(rel));
    }
  }
  result->total_bytes = tree.total_file_bytes();
  result->elapsed_ms = static_cast<uint64_t>(
      std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - started)
          .count());
  return result->status = Ok();
}

Status VerifyOutput(const JobRequest& request, const std::vector<std::string>& outputs,
                    std::string* detail) {
  (void)request;
  if (outputs.empty()) {
    *detail = "no output was produced";
    return Fail(Code::VerificationFailed, "no output was produced");
  }
  for (const auto& path : outputs) {
    ImageProbe probe;
    Status st = ProbeImage(path, &probe);
    if (!st.ok()) {
      *detail = "cannot read '" + BaseName(path) + "': " + st.message;
      return Fail(Code::VerificationFailed, *detail);
    }
  }
  *detail = "all outputs re-opened successfully";
  return Ok();
}

}  // namespace xiso

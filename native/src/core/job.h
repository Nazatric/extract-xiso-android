// SPDX-License-Identifier: BSD-3-Clause
//
// Conversion pipeline: one entry point that validates the request, checks
// conversions against the compatibility matrix, runs the work, verifies the
// output and cleans up on failure or cancellation.
#pragma once

#include <memory>
#include <string>
#include <vector>

#include "core/common.h"
#include "core/image_source.h"
#include "core/image_writer.h"
#include "core/iso_tree.h"

namespace xiso {

enum class OutputKind { Extract, Iso, God, Cci, Cso, Zar };
enum class SourceKind { Image, Folder };

const char* OutputKindName(OutputKind kind);
const char* OutputKindExtension(OutputKind kind);
const char* OutputKindDescription(OutputKind kind);

// Input-format aware compatibility matrix.
bool IsConversionSupported(Format source_format, OutputKind target);
std::vector<OutputKind> SupportedOutputs(Format source_format);
std::vector<OutputKind> SupportedOutputsForFolder();

struct JobRequest {
  std::string source_path;    // image file, God content folder or game folder
  std::string output_dir;     // destination directory (host path)
  std::string base_name;      // output base name (no extension)
  OutputKind target = OutputKind::Iso;
  int compression_level = 0;  // 0 default, 1 fast, 2 balanced, 3 maximum
  bool split = false;
  bool scrub = true;
  bool skip_system_update = false;
  bool verify = true;
  uint32_t title_id = 0;
  bool xbox360 = true;
  std::string tool_tag = "in!xiso!android";
};

struct JobResult {
  Status status;
  std::vector<std::string> outputs;  // absolute paths or relative names
  uint64_t total_bytes = 0;
  uint64_t elapsed_ms = 0;
  std::string verification;
};

// Runs a single conversion.  `sink` receives progress and cancellation.
Status RunJob(const JobRequest& request, ProgressSink* sink, JobResult* result);

// Pre-flight: estimates the bytes that the conversion will need.
Status EstimateOutputBytes(const JobRequest& request, uint64_t* bytes_needed,
                           std::string* explanation);

// FAT32 friendly part size used by the split writers, per target kind.
uint64_t SplitPartLimit(OutputKind kind);

// How many part files a target writes for `total_bytes`.  The writers cut the
// container at SplitPartLimit, so 1 is a single unsplit file.
uint32_t PartCountFor(OutputKind kind, uint64_t total_bytes);

// Post-conversion validation of an already produced artefact.
Status VerifyOutput(const JobRequest& request, const std::vector<std::string>& outputs,
                    std::string* detail);

}  // namespace xiso

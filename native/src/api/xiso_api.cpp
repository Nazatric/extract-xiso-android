// SPDX-License-Identifier: BSD-3-Clause
#include "api/xiso_api.h"

#include <atomic>
#include <cstring>
#include <mutex>
#include <new>
#include <set>
#include <string>
#include <vector>

#include "core/common.h"
#include "core/image_source.h"
#include "core/image_writer.h"
#include "core/iso_tree.h"
#include "core/job.h"

#define XISO_VERSION_STRING "1.0.0"

using namespace xiso;

namespace {

int ToApiCode(Code code) {
  switch (code) {
    case Code::Ok: return XISO_OK;
    case Code::InvalidArgument: return XISO_ERR_INVALID_ARGUMENT;
    case Code::NotFound: return XISO_ERR_NOT_FOUND;
    case Code::IoError: return XISO_ERR_IO;
    case Code::NoSpace: return XISO_ERR_NO_SPACE;
    case Code::NotAnImage: return XISO_ERR_NOT_AN_IMAGE;
    case Code::CorruptImage: return XISO_ERR_CORRUPT;
    case Code::UnsupportedFormat: return XISO_ERR_UNSUPPORTED_FORMAT;
    case Code::UnsupportedConversion: return XISO_ERR_UNSUPPORTED_CONVERSION;
    case Code::Cancelled: return XISO_ERR_CANCELLED;
    case Code::LimitExceeded: return XISO_ERR_LIMIT;
    case Code::VerificationFailed: return XISO_ERR_VERIFICATION;
    case Code::Internal: return XISO_ERR_INTERNAL;
  }
  return XISO_ERR_INTERNAL;
}

int ToApiSourceKind(Format format) {
  switch (format) {
    case Format::XboxIso: return XISO_SRC_ISO;
    case Format::God: return XISO_SRC_GOD;
    case Format::Cci: return XISO_SRC_CCI;
    case Format::Cso: return XISO_SRC_CSO;
    case Format::Zar: return XISO_SRC_ZAR;
    case Format::Folder: return XISO_SRC_FOLDER;
    case Format::Unknown: break;
  }
  return XISO_SRC_UNKNOWN;
}

Format FromApiSourceKind(int kind) {
  switch (kind) {
    case XISO_SRC_ISO: return Format::XboxIso;
    case XISO_SRC_GOD: return Format::God;
    case XISO_SRC_CCI: return Format::Cci;
    case XISO_SRC_CSO: return Format::Cso;
    case XISO_SRC_ZAR: return Format::Zar;
    case XISO_SRC_FOLDER: return Format::Folder;
    default: break;
  }
  return Format::Unknown;
}

std::mutex g_jobs_mutex;
std::set<XisoJob*> g_jobs;

}  // namespace

struct XisoJob {
  JobRequest request;
  XisoProgressCallback callback = nullptr;
  void* callback_user = nullptr;
  JobResult result;
  std::atomic<bool> cancelled{false};
  std::string message;
  std::string verification;
  std::vector<std::string> outputs;
  XisoResult public_result{};
  bool ran = false;
};

namespace {

struct SinkBridge : public ProgressSink {
  XisoJob* job = nullptr;
  void OnProgress(uint64_t processed, uint64_t total, const char* phase) override {
    if (job != nullptr && job->callback != nullptr) {
      job->callback(job->callback_user, processed, total, phase);
    }
  }
  bool IsCancelled() override { return job != nullptr && job->cancelled.load(); }
};

}  // namespace

extern "C" {

const char* xiso_version(void) { return XISO_VERSION_STRING; }

const char* xiso_build_info(void) { return "extract-xiso engine " XISO_VERSION_STRING " (LZ4 + Zstandard)"; }

int xiso_detect_source_kind(const char* path) {
  if (path == nullptr || path[0] == '\0') return XISO_SRC_UNKNOWN;
  return ToApiSourceKind(DetectFormatFromPath(path));
}

int xiso_is_conversion_supported(int source_kind, int target) {
  if (target < XISO_OUT_EXTRACT || target > XISO_OUT_ZAR) return 0;
  return IsConversionSupported(FromApiSourceKind(source_kind),
                               static_cast<OutputKind>(target))
             ? 1
             : 0;
}

XisoJob* xiso_job_create(const XisoRequest* request) {
  if (request == nullptr || request->source_path == nullptr || request->output_dir == nullptr) {
    return nullptr;
  }
  XisoJob* job = new (std::nothrow) XisoJob();
  if (job == nullptr) return nullptr;
  job->request.source_path = request->source_path;
  job->request.output_dir = request->output_dir;
  job->request.base_name = request->base_name != nullptr ? request->base_name : "";
  job->request.target = static_cast<OutputKind>(request->target);
  job->request.compression_level = request->compression_level;
  job->request.split = request->split != 0;
  job->request.scrub = request->scrub != 0;
  job->request.skip_system_update = request->skip_system_update != 0;
  job->request.verify = request->verify != 0;
  job->request.title_id = request->title_id;
  job->request.xbox360 = request->xbox360 != 0;
  {
    std::lock_guard<std::mutex> lock(g_jobs_mutex);
    g_jobs.insert(job);
  }
  return job;
}

void xiso_job_set_callback(XisoJob* job, XisoProgressCallback callback, void* user) {
  if (job == nullptr) return;
  job->callback = callback;
  job->callback_user = user;
}

void xiso_job_cancel(XisoJob* job) {
  if (job == nullptr) return;
  job->cancelled.store(true);
}

int xiso_job_run(XisoJob* job) {
  if (job == nullptr) return XISO_ERR_INVALID_ARGUMENT;
  SinkBridge bridge;
  bridge.job = job;
  job->result = JobResult();
  Status st = RunJob(job->request, &bridge, &job->result);
  job->ran = true;
  job->message = job->result.status.message.empty() ? st.message : job->result.status.message;
  job->verification = job->result.verification;
  job->outputs = job->result.outputs;

  job->public_result.code = ToApiCode(job->result.status.ok() ? st.code : job->result.status.code);
  job->public_result.message = job->message.c_str();
  job->public_result.verification = job->verification.c_str();
  job->public_result.total_bytes = job->result.total_bytes;
  job->public_result.elapsed_ms = job->result.elapsed_ms;
  job->public_result.output_count = static_cast<int>(job->outputs.size());
  job->public_result.outputs = job->outputs.empty()
                                   ? nullptr
                                   : const_cast<char**>(reinterpret_cast<char* const*>(job->outputs.data()));
  return job->public_result.code;
}

const XisoResult* xiso_job_result(XisoJob* job) {
  if (job == nullptr) return nullptr;
  return &job->public_result;
}

void xiso_job_free(XisoJob* job) {
  if (job == nullptr) return;
  {
    std::lock_guard<std::mutex> lock(g_jobs_mutex);
    g_jobs.erase(job);
  }
  delete job;
}

int xiso_probe(const char* path, int* kind, uint64_t* total_file_bytes, uint64_t* file_count,
               int* has_default_xex, char* name_out, size_t name_capacity) {
  if (path == nullptr) return XISO_ERR_INVALID_ARGUMENT;
  ImageProbe probe;
  Status st = ProbeImage(path, &probe);
  if (kind != nullptr) *kind = ToApiSourceKind(probe.format);
  if (total_file_bytes != nullptr) *total_file_bytes = probe.total_file_bytes;
  if (file_count != nullptr) *file_count = probe.file_count;
  if (has_default_xex != nullptr) *has_default_xex = probe.has_default_xex ? 1 : 0;
  if (name_out != nullptr && name_capacity > 0) {
    const size_t len = std::min(name_capacity - 1, probe.name.size());
    std::memcpy(name_out, probe.name.data(), len);
    name_out[len] = '\0';
  }
  return st.ok() ? XISO_OK : ToApiCode(st.code);
}

int xiso_estimate(const char* source_path, int target, uint64_t* bytes_needed) {
  if (source_path == nullptr || bytes_needed == nullptr) return XISO_ERR_INVALID_ARGUMENT;
  JobRequest request;
  request.source_path = source_path;
  request.target = static_cast<OutputKind>(target);
  std::string explanation;
  Status st = EstimateOutputBytes(request, bytes_needed, &explanation);
  return st.ok() ? XISO_OK : ToApiCode(st.code);
}

int xiso_estimate_parts(const char* source_path, int target, uint32_t* parts) {
  if (source_path == nullptr || parts == nullptr) return XISO_ERR_INVALID_ARGUMENT;
  JobRequest request;
  request.source_path = source_path;
  request.target = static_cast<OutputKind>(target);
  uint64_t bytes = 0;
  std::string explanation;
  const Status st = EstimateOutputBytes(request, &bytes, &explanation);
  if (!st.ok()) return ToApiCode(st.code);
  *parts = PartCountFor(request.target, bytes);
  return XISO_OK;
}

int xiso_list_files(const char* path, char* buffer, size_t capacity, size_t* written) {
  if (written != nullptr) *written = 0;
  if (path == nullptr) return XISO_ERR_INVALID_ARGUMENT;
  std::string listing;
  const Format format = DetectFormatFromPath(path);
  if (format == Format::Folder) {
    auto dir = MakeHostInputDir(path);
    std::vector<InputDir::Entry> entries;
    Status st = dir->List(&entries);
    if (!st.ok()) return ToApiCode(st.code);
    for (const auto& entry : entries) {
      if (entry.is_directory) continue;
      listing += entry.rel_path;
      listing += '\n';
    }
  } else {
    std::unique_ptr<ImageSource> source;
    Status st = OpenImage(path, &source);
    if (!st.ok()) return ToApiCode(st.code);
    IsoTree tree;
    st = tree.BuildFromImage(*source);
    if (!st.ok()) return ToApiCode(st.code);
    std::vector<std::string> paths;
    struct Walker {
      static void Run(const TreeNode& dir, const std::string& prefix,
                      std::vector<std::string>* out) {
        for (const auto& child : dir.children) {
          const std::string full = prefix.empty() ? child->name : prefix + "/" + child->name;
          if (child->kind == NodeKind::Directory) {
            Run(*child, full, out);
          } else {
            out->push_back(full);
          }
        }
      }
    };
    Walker::Run(*tree.root(), "", &paths);
    for (const auto& p : paths) {
      listing += p;
      listing += '\n';
    }
  }
  if (written != nullptr) *written = listing.size();
  if (buffer != nullptr && capacity > 0) {
    const size_t len = std::min(capacity - 1, listing.size());
    std::memcpy(buffer, listing.data(), len);
    buffer[len] = '\0';
  }
  return XISO_OK;
}

int xiso_verify_output(const char* path, char* detail, size_t detail_capacity) {
  if (path == nullptr) return XISO_ERR_INVALID_ARGUMENT;
  ImageProbe probe;
  Status st = ProbeImage(path, &probe);
  if (detail != nullptr && detail_capacity > 0) {
    const std::string message = st.ok() ? "image re-opened and verified" : st.message;
    const size_t len = std::min(detail_capacity - 1, message.size());
    std::memcpy(detail, message.data(), len);
    detail[len] = '\0';
  }
  return st.ok() ? XISO_OK : ToApiCode(st.code);
}

void xiso_cancel_all(void) {
  std::lock_guard<std::mutex> lock(g_jobs_mutex);
  for (XisoJob* job : g_jobs) {
    if (job != nullptr) job->cancelled.store(true);
  }
}

}  // extern "C"

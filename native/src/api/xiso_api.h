// SPDX-License-Identifier: BSD-3-Clause
//
// Stable C ABI used by the Kotlin core layer through JNI (and by the native
// test-suite directly).  Everything is fire-and-forget friendly: a job handle
// can be cancelled from any thread and reports progress through a callback.
#pragma once

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define XISO_OK 0
#define XISO_ERR_INVALID_ARGUMENT 1
#define XISO_ERR_NOT_FOUND 2
#define XISO_ERR_IO 3
#define XISO_ERR_NO_SPACE 4
#define XISO_ERR_NOT_AN_IMAGE 5
#define XISO_ERR_CORRUPT 6
#define XISO_ERR_UNSUPPORTED_FORMAT 7
#define XISO_ERR_UNSUPPORTED_CONVERSION 8
#define XISO_ERR_CANCELLED 9
#define XISO_ERR_LIMIT 10
#define XISO_ERR_VERIFICATION 11
#define XISO_ERR_INTERNAL 12

// Output kinds (must match OutputKind in core/job.h).
#define XISO_OUT_EXTRACT 0
#define XISO_OUT_ISO 1
#define XISO_OUT_GOD 2
#define XISO_OUT_CCI 3
#define XISO_OUT_CSO 4
#define XISO_OUT_ZAR 5

// Source kinds (must match Format in core/image_source.h).
#define XISO_SRC_UNKNOWN 0
#define XISO_SRC_ISO 1
#define XISO_SRC_GOD 2
#define XISO_SRC_CCI 3
#define XISO_SRC_CSO 4
#define XISO_SRC_ZAR 5
#define XISO_SRC_FOLDER 6

typedef struct XisoJob XisoJob;

// progress: bytes processed / total (total may be 0 for indeterminate).
typedef void (*XisoProgressCallback)(void* user, uint64_t processed, uint64_t total,
                                     const char* phase);

typedef struct XisoRequest {
  const char* source_path;
  const char* output_dir;
  const char* base_name;
  int target;              // XISO_OUT_*
  int compression_level;   // 0 default, 1 fast, 2 balanced, 3 maximum
  int split;               // bool
  int scrub;               // bool
  int skip_system_update;  // bool
  int verify;              // bool
  uint32_t title_id;
  int xbox360;             // bool
} XisoRequest;

typedef struct XisoResult {
  int code;                 // XISO_OK or XISO_ERR_*
  const char* message;      // owned by the job, valid until xiso_job_free
  const char* verification; // human readable verification summary
  uint64_t total_bytes;
  uint64_t elapsed_ms;
  char** outputs;  // produced paths
  int output_count;
} XisoResult;

// Library metadata.
const char* xiso_version(void);
const char* xiso_build_info(void);

// Format detection helpers.
int xiso_detect_source_kind(const char* path);
int xiso_is_conversion_supported(int source_kind, int target);

// Creates a job.  Returns NULL when arguments are invalid.
XisoJob* xiso_job_create(const XisoRequest* request);
void xiso_job_set_callback(XisoJob* job, XisoProgressCallback callback, void* user);
void xiso_job_cancel(XisoJob* job);
// Runs to completion on the calling thread.  Returns XISO_OK on success.
int xiso_job_run(XisoJob* job);
const XisoResult* xiso_job_result(XisoJob* job);
void xiso_job_free(XisoJob* job);

// Probes an image and fills caller-provided buffers.  Returns XISO_OK on
// success.  `kind` receives XISO_SRC_*.
int xiso_probe(const char* path, int* kind, uint64_t* total_file_bytes, uint64_t* file_count,
               int* has_default_xex, char* name_out, size_t name_capacity);

// Estimates the space required by a conversion (pre-flight check).
int xiso_estimate(const char* source_path, int target, uint64_t* bytes_needed);

// Number of part files a split target writes for the same conversion; 1 when
// the target is never split or the container fits in one part.
int xiso_estimate_parts(const char* source_path, int target, uint32_t* parts);

// Lists the game files of an image (newline separated UTF-8).
int xiso_list_files(const char* path, char* buffer, size_t capacity, size_t* written);

// Verifies an already produced artefact.
int xiso_verify_output(const char* path, char* detail, size_t detail_capacity);

// Cancels every pending native operation (Android onDestroy hook).
void xiso_cancel_all(void);

#ifdef __cplusplus
}
#endif

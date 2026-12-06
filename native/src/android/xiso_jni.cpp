// SPDX-License-Identifier: BSD-3-Clause
//
// JNI surface for com.nazatric.extractxiso.core.NativeEngine.
//
// Every entry point is thin: it converts arguments, calls the C++ engine and
// reports progress back through the Kotlin callback object.  All heavy work
// happens on the calling (background) thread; nothing here allocates image
// sized buffers.
#include <jni.h>

#include <android/log.h>

#include <algorithm>
#include <atomic>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include "android/android_platform.h"
#include "api/xiso_api.h"
#include "core/job.h"
#include "core/platform.h"

namespace {

constexpr const char* kLogTag = "xiso-native";

void LogError(const char* what) { __android_log_print(ANDROID_LOG_ERROR, kLogTag, "%s", what); }

std::string ToString(JNIEnv* env, jstring value) {
  if (value == nullptr) return std::string();
  const char* text = env->GetStringUTFChars(value, nullptr);
  std::string out = text != nullptr ? text : "";
  if (text != nullptr) env->ReleaseStringUTFChars(value, text);
  return out;
}

jstring ToJString(JNIEnv* env, const std::string& value) {
  return env->NewStringUTF(value.c_str());
}

// Bridges engine progress into Kotlin.
class JniSink : public xiso::ProgressSink {
 public:
  JniSink(JNIEnv* env, jobject callback) : env_(env) {
    if (callback == nullptr) return;
    callback_ = env->NewGlobalRef(callback);
    jclass cls = env->GetObjectClass(callback);
    on_progress_ = env->GetMethodID(cls, "onProgress", "(JJLjava/lang/String;)V");
    env->DeleteLocalRef(cls);
  }

  ~JniSink() override {
    if (callback_ != nullptr) env_->DeleteGlobalRef(callback_);
  }

  void OnProgress(uint64_t processed, uint64_t total, const char* phase) override {
    if (callback_ == nullptr || on_progress_ == nullptr) return;
    jstring text = phase != nullptr ? env_->NewStringUTF(phase) : nullptr;
    env_->CallVoidMethod(callback_, on_progress_, static_cast<jlong>(processed),
                         static_cast<jlong>(total), text);
    if (text != nullptr) env_->DeleteLocalRef(text);
    if (env_->ExceptionCheck()) env_->ExceptionClear();
  }

  bool IsCancelled() override {
    if (cancel_flag_ != nullptr) return cancel_flag_->load(std::memory_order_relaxed);
    if (callback_ == nullptr) return false;
    jclass cls = env_->GetObjectClass(callback_);
    jmethodID is_cancelled = env_->GetMethodID(cls, "isCancelled", "()Z");
    env_->DeleteLocalRef(cls);
    if (is_cancelled == nullptr) return false;
    const bool cancelled = env_->CallBooleanMethod(callback_, is_cancelled) == JNI_TRUE;
    if (env_->ExceptionCheck()) env_->ExceptionClear();
    return cancelled;
  }

  void Watch(std::atomic<bool>* flag) { cancel_flag_ = flag; }

 private:
  JNIEnv* env_;
  jobject callback_ = nullptr;
  jmethodID on_progress_ = nullptr;
  std::atomic<bool>* cancel_flag_ = nullptr;
};

// Cancellation is cooperative: the Kotlin layer flips these flags.  A job may
// be "the current job"; cancelAll() stops everything outstanding.
std::mutex g_jobs_mutex;
std::vector<std::shared_ptr<std::atomic<bool>>> g_jobs;

std::shared_ptr<std::atomic<bool>> RegisterJob() {
  auto flag = std::make_shared<std::atomic<bool>>(false);
  std::lock_guard<std::mutex> lock(g_jobs_mutex);
  g_jobs.push_back(flag);
  return flag;
}

void UnregisterJob(const std::shared_ptr<std::atomic<bool>>& flag) {
  std::lock_guard<std::mutex> lock(g_jobs_mutex);
  g_jobs.erase(std::remove(g_jobs.begin(), g_jobs.end(), flag), g_jobs.end());
}

// Platform installation is process wide; the Kotlin side installs it once at
// startup (and re-installs after a process restart with a fresh bridge).
std::unique_ptr<xiso::Platform> g_platform;

// Converts the Kotlin request object (com.nazatric.extractxiso.core.JobSpec).
xiso::JobRequest ReadJobSpec(JNIEnv* env, jobject spec) {
  xiso::JobRequest request;
  jclass cls = env->GetObjectClass(spec);
  auto string_field = [&](const char* name) {
    jfieldID field = env->GetFieldID(cls, name, "Ljava/lang/String;");
    if (field == nullptr) return std::string();
    auto value = static_cast<jstring>(env->GetObjectField(spec, field));
    std::string text = ToString(env, value);
    if (value != nullptr) env->DeleteLocalRef(value);
    return text;
  };
  auto int_field = [&](const char* name) {
    jfieldID field = env->GetFieldID(cls, name, "I");
    return field != nullptr ? env->GetIntField(spec, field) : 0;
  };
  auto bool_field = [&](const char* name) {
    jfieldID field = env->GetFieldID(cls, name, "Z");
    return field != nullptr && env->GetBooleanField(spec, field) == JNI_TRUE;
  };

  request.source_path = string_field("sourceUri");
  request.output_dir = string_field("outputUri");
  request.base_name = string_field("baseName");
  request.target = static_cast<xiso::OutputKind>(int_field("target"));
  request.compression_level = int_field("compressionLevel");
  request.split = bool_field("split");
  request.scrub = bool_field("scrub");
  request.skip_system_update = bool_field("skipSystemUpdate");
  request.verify = bool_field("verify");
  request.title_id = static_cast<uint32_t>(int_field("titleId"));
  request.xbox360 = bool_field("xbox360");
  env->DeleteLocalRef(cls);
  return request;
}

}  // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_nazatric_extractxiso_core_NativeEngine_nativeVersion(JNIEnv* env, jobject) {
  return ToJString(env, xiso_version());
}

JNIEXPORT jstring JNICALL
Java_com_nazatric_extractxiso_core_NativeEngine_nativeBuildInfo(JNIEnv* env, jobject) {
  return ToJString(env, xiso_build_info());
}

JNIEXPORT jboolean JNICALL
Java_com_nazatric_extractxiso_core_NativeEngine_installStorageBridge(JNIEnv* env, jobject,
                                                                    jobject bridge) {
  std::unique_ptr<xiso::Platform> platform = xiso::android::MakeSafPlatform(env, bridge);
  if (platform == nullptr) {
    LogError("could not install the SAF platform");
    return JNI_FALSE;
  }
  // Keep the platform alive for the life of the process and publish it.
  g_platform = std::move(platform);
  xiso::SetPlatform(g_platform.get());
  return JNI_TRUE;
}

// Registered by the Kotlin storage layer; every uri the engine sees is then a
// SAF document/tree id rather than a filesystem path.
JNIEXPORT jboolean JNICALL
Java_com_nazatric_extractxiso_core_NativeEngine_installHostPlatform(JNIEnv*, jobject) {
  g_platform.reset();
  xiso::SetPlatform(nullptr);
  return JNI_TRUE;
}

JNIEXPORT jint JNICALL
Java_com_nazatric_extractxiso_core_NativeEngine_nativeConvert(JNIEnv* env, jobject, jobject spec,
                                                              jobject callback, jobjectArray outputs,
                                                              jobjectArray verification) {
  if (spec == nullptr) return XISO_ERR_INVALID_ARGUMENT;
  const xiso::JobRequest request = ReadJobSpec(env, spec);

  auto flag = RegisterJob();
  JniSink sink(env, callback);
  sink.Watch(flag.get());

  xiso::JobResult result;
  xiso::Status status = xiso::RunJob(request, &sink, &result);
  if (status.ok() && flag->load(std::memory_order_relaxed)) {
    status = xiso::Fail(xiso::Code::Cancelled, "conversion cancelled");
  }

  // Report produced paths and the verification summary through the arrays.
  if (outputs != nullptr) {
    const jsize capacity = env->GetArrayLength(outputs);
    for (jsize i = 0; i < capacity && i < static_cast<jsize>(result.outputs.size()); ++i) {
      env->SetObjectArrayElement(outputs, i, ToJString(env, result.outputs[static_cast<size_t>(i)]));
    }
  }
  if (verification != nullptr && env->GetArrayLength(verification) > 0) {
    env->SetObjectArrayElement(verification, 0, ToJString(env, result.verification));
  }

  UnregisterJob(flag);
  if (!status.ok()) {
    LogError(status.message.c_str());
    return status.code == xiso::Code::Cancelled ? XISO_ERR_CANCELLED
                                                : static_cast<jint>(status.code);
  }
  return XISO_OK;
}

JNIEXPORT jint JNICALL
Java_com_nazatric_extractxiso_core_NativeEngine_nativeCancelAll(JNIEnv*, jobject) {
  std::lock_guard<std::mutex> lock(g_jobs_mutex);
  for (const auto& job : g_jobs) job->store(true, std::memory_order_relaxed);
  xiso_cancel_all();
  return static_cast<jint>(g_jobs.size());
}

// Probes a source: kind, file count, byte count and default launcher presence.
JNIEXPORT jint JNICALL
Java_com_nazatric_extractxiso_core_NativeEngine_nativeProbe(JNIEnv* env, jobject, jstring uri,
                                                            jintArray out) {
  const std::string path = ToString(env, uri);
  int kind = XISO_SRC_UNKNOWN;
  uint64_t bytes = 0;
  uint64_t files = 0;
  int has_xex = 0;
  char name[512] = {0};
  const int code =
      xiso_probe(path.c_str(), &kind, &bytes, &files, &has_xex, name, sizeof(name));
  if (code == XISO_OK && out != nullptr && env->GetArrayLength(out) >= 5) {
    const jint values[5] = {kind, static_cast<jint>(files), static_cast<jint>(bytes),
                            has_xex, static_cast<jint>(0)};
    env->SetIntArrayRegion(out, 0, 5, values);
  }
  return code;
}

JNIEXPORT jlong JNICALL
Java_com_nazatric_extractxiso_core_NativeEngine_nativeEstimate(JNIEnv* env, jobject, jstring uri,
                                                               jint target, jboolean /*split*/,
                                                               jintArray out_parts) {
  // The estimate is the upper bound of the whole output; splitting a container
  // only changes how it is cut into parts, never the total.  The part count is
  // the engine's own: it is derived from the same limits the writers use.
  const std::string path = ToString(env, uri);
  uint64_t needed = 0;
  int code = xiso_estimate(path.c_str(), static_cast<int>(target), &needed);
  if (code != XISO_OK) return -1;
  uint32_t parts = 1;
  if (xiso_estimate_parts(path.c_str(), static_cast<int>(target), &parts) != XISO_OK) parts = 1;
  if (out_parts != nullptr && env->GetArrayLength(out_parts) >= 1) {
    const jint value = static_cast<jint>(parts > 0 ? parts : 1);
    env->SetIntArrayRegion(out_parts, 0, 1, &value);
  }
  return static_cast<jlong>(needed);
}

JNIEXPORT jstring JNICALL
Java_com_nazatric_extractxiso_core_NativeEngine_nativeListFiles(JNIEnv* env, jobject, jstring uri) {
  const std::string path = ToString(env, uri);
  std::vector<char> buffer(256 * 1024);
  size_t written = 0;
  const int code = xiso_list_files(path.c_str(), buffer.data(), buffer.size(), &written);
  if (code != XISO_OK) return nullptr;
  return ToJString(env, std::string(buffer.data(), written));
}

JNIEXPORT jboolean JNICALL
Java_com_nazatric_extractxiso_core_NativeEngine_nativeIsSupported(JNIEnv*, jobject, jint source,
                                                                  jint target) {
  return xiso_is_conversion_supported(static_cast<int>(source), static_cast<int>(target))
             ? JNI_TRUE
             : JNI_FALSE;
}

}  // extern "C"

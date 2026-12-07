// SPDX-License-Identifier: BSD-3-Clause
//
// Per-thread JNIEnv resolution.
//
// JNIEnv* values are strictly thread local: an env handed to one thread
// (JNI entry point, installStorageBridge at startup on main) must never be
// reused from another.  The engine probes, scans and converts on coroutine
// dispatcher workers and native worker pools, so any object that outlives a
// single JNI call has to resolve the env of the *current* thread.  Caching
// main's env and calling into Java from a worker aborts the runtime:
//
//   JNI DETECTED ERROR IN APPLICATION: thread ... using JNIEnv* from
//   thread "main" ... in call to NewStringUTF
//
// Java threads (kotlinx dispatcher workers) are already attached and simply
// receive their own env; native std::threads are attached on demand and
// detached when the scope ends.
#pragma once

#include <jni.h>

namespace xiso {
namespace android {

class ScopedEnv {
 public:
  explicit ScopedEnv(JavaVM* vm) : vm_(vm) {
    if (vm_ == nullptr) return;
    jint rc = vm_->GetEnv(reinterpret_cast<void**>(&env_), JNI_VERSION_1_6);
    if (rc == JNI_EDETACHED) {
      if (vm_->AttachCurrentThread(&env_, nullptr) == JNI_OK) {
        attached_ = true;
      } else {
        env_ = nullptr;
      }
    } else if (rc != JNI_OK) {
      env_ = nullptr;
    }
  }

  ~ScopedEnv() {
    if (attached_ && vm_ != nullptr) vm_->DetachCurrentThread();
  }

  ScopedEnv(const ScopedEnv&) = delete;
  ScopedEnv& operator=(const ScopedEnv&) = delete;

  JNIEnv* get() const { return env_; }
  explicit operator bool() const { return env_ != nullptr; }

 private:
  JavaVM* vm_;
  JNIEnv* env_ = nullptr;
  bool attached_ = false;
};

}  // namespace android
}  // namespace xiso

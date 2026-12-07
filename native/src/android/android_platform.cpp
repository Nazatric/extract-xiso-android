// SPDX-License-Identifier: BSD-3-Clause
#include "android/android_platform.h"

#include "android/jni_env.h"

#include <android/log.h>

#include <algorithm>
#include <cstring>
#include <string>
#include <vector>

#include <sys/stat.h>
#include <unistd.h>

#include "core/common.h"
#include "core/io.h"

namespace xiso {
namespace android {
namespace {

constexpr const char* kBridgeClass = "com/nazatric/extractxiso/storage/StorageBridge";
constexpr const char* kLogTag = "xiso-native";

void LogError(const std::string& message) {
  __android_log_print(ANDROID_LOG_ERROR, kLogTag, "%s", message.c_str());
}

// ---------------------------------------------------------------- SAF bridge
//
// The bridge is installed once at startup (main thread) but invoked for the
// rest of the process lifetime from engine worker threads.  JNIEnv* is
// thread local, so every call resolves the current thread's env through
// ScopedEnv instead of caching the installer's one -- caching it aborts the
// runtime the first time a dispatcher worker probes a source.
class SafBridge {
 public:
  SafBridge(JNIEnv* env, jobject bridge) {
    if (env == nullptr || env->GetJavaVM(&vm_) != JNI_OK) vm_ = nullptr;
    jclass local = env->GetObjectClass(bridge);
    bridge_ = static_cast<jobject>(env->NewGlobalRef(bridge));
    class_ = static_cast<jclass>(env->NewGlobalRef(local));
    env->DeleteLocalRef(local);
    invoke_ = env->GetMethodID(class_, "invoke", "(ILjava/lang/String;Ljava/lang/String;J)Ljava/lang/Object;");
  }

  ~SafBridge() {
    ScopedEnv scope(vm_);
    JNIEnv* env = scope.get();
    if (env == nullptr) return;
    if (bridge_ != nullptr) env->DeleteGlobalRef(bridge_);
    if (class_ != nullptr) env->DeleteGlobalRef(class_);
  }

  bool ok() const { return vm_ != nullptr && invoke_ != nullptr && bridge_ != nullptr; }

  int CallInt(int op, const std::string* a, const std::string* b = nullptr, int64_t c = 0,
              int fallback = -1) {
    ScopedEnv scope(vm_);
    JNIEnv* env = scope.get();
    if (env == nullptr) return fallback;
    jobject result = Call(env, op, a, b, c);
    if (result == nullptr) return fallback;
    jclass cls = env->GetObjectClass(result);
    jmethodID to_int = env->GetMethodID(cls, "intValue", "()I");
    int value = fallback;
    if (to_int != nullptr) value = env->CallIntMethod(result, to_int);
    env->DeleteLocalRef(cls);
    env->DeleteLocalRef(result);
    return value;
  }

  int64_t CallLong(int op, const std::string& a, int64_t fallback = 0) {
    ScopedEnv scope(vm_);
    JNIEnv* env = scope.get();
    if (env == nullptr) return fallback;
    jobject result = Call(env, op, &a, nullptr, 0);
    if (result == nullptr) return fallback;
    jclass cls = env->GetObjectClass(result);
    jmethodID to_long = env->GetMethodID(cls, "longValue", "()J");
    int64_t value = fallback;
    if (to_long != nullptr) value = env->CallLongMethod(result, to_long);
    env->DeleteLocalRef(cls);
    env->DeleteLocalRef(result);
    return value;
  }

  std::string CallString(int op, const std::string& a, const std::string& b = std::string(),
                         bool has_b = false) {
    ScopedEnv scope(vm_);
    JNIEnv* env = scope.get();
    if (env == nullptr) return std::string();
    jobject result = Call(env, op, &a, has_b ? &b : nullptr, 0);
    if (result == nullptr) return std::string();
    const char* text = env->GetStringUTFChars(static_cast<jstring>(result), nullptr);
    std::string value = text != nullptr ? text : "";
    if (text != nullptr) env->ReleaseStringUTFChars(static_cast<jstring>(result), text);
    env->DeleteLocalRef(result);
    return value;
  }

  bool CallBool(int op, const std::string& a, const std::string& b, bool has_b) {
    ScopedEnv scope(vm_);
    JNIEnv* env = scope.get();
    if (env == nullptr) return false;
    jobject result = Call(env, op, &a, has_b ? &b : nullptr, 0);
    if (result == nullptr) return false;
    jclass cls = env->GetObjectClass(result);
    jmethodID to_bool = env->GetMethodID(cls, "booleanValue", "()Z");
    bool value = false;
    if (to_bool != nullptr) value = env->CallBooleanMethod(result, to_bool) == JNI_TRUE;
    env->DeleteLocalRef(cls);
    env->DeleteLocalRef(result);
    return value;
  }

  std::vector<std::string> CallStringArray(int op, const std::string& a) {
    std::vector<std::string> out;
    ScopedEnv scope(vm_);
    JNIEnv* env = scope.get();
    if (env == nullptr) return out;
    jobject result = Call(env, op, &a, nullptr, 0);
    if (result == nullptr) return out;
    jobjectArray array = static_cast<jobjectArray>(result);
    const jsize count = env->GetArrayLength(array);
    for (jsize i = 0; i < count; ++i) {
      jstring item = static_cast<jstring>(env->GetObjectArrayElement(array, i));
      if (item == nullptr) continue;
      const char* text = env->GetStringUTFChars(item, nullptr);
      if (text != nullptr) out.emplace_back(text);
      if (text != nullptr) env->ReleaseStringUTFChars(item, text);
      env->DeleteLocalRef(item);
    }
    env->DeleteLocalRef(result);
    return out;
  }

 private:
  // One synchronous dispatcher round-trip.  `env` belongs to the calling
  // thread; the local refs it creates are consumed before the public
  // wrapper's ScopedEnv goes out of scope.
  jobject Call(JNIEnv* env, int op, const std::string* a, const std::string* b, int64_t c) {
    jstring ja = a != nullptr ? env->NewStringUTF(a->c_str()) : nullptr;
    jstring jb = b != nullptr ? env->NewStringUTF(b->c_str()) : nullptr;
    jobject result = env->CallObjectMethod(bridge_, invoke_, static_cast<jint>(op), ja, jb,
                                            static_cast<jlong>(c));
    if (ja != nullptr) env->DeleteLocalRef(ja);
    if (jb != nullptr) env->DeleteLocalRef(jb);
    if (env->ExceptionCheck()) {
      env->ExceptionDescribe();
      env->ExceptionClear();
      return nullptr;
    }
    return result;
  }

  JavaVM* vm_ = nullptr;
  jobject bridge_ = nullptr;
  jclass class_ = nullptr;
  jmethodID invoke_ = nullptr;
};

// ------------------------------------------------------------------- I/O dirs

// Splits the "\u0001"-encoded listing entries produced by StorageBridge.
struct ListedEntry {
  std::string rel_path;
  uint64_t size = 0;
  bool is_directory = false;
};

ListedEntry DecodeEntry(const std::string& encoded) {
  ListedEntry entry;
  const size_t first = encoded.find('\x01');
  if (first == std::string::npos) {
    entry.rel_path = encoded;
    return entry;
  }
  entry.rel_path = encoded.substr(0, first);
  const size_t second = encoded.find('\x01', first + 1);
  const std::string size_text = encoded.substr(first + 1, second == std::string::npos
                                                             ? std::string::npos
                                                             : second - first - 1);
  entry.size = size_text.empty() ? 0 : static_cast<uint64_t>(std::strtoull(size_text.c_str(), nullptr, 10));
  entry.is_directory = second != std::string::npos && encoded.compare(second + 1, 1, "d") == 0;
  return entry;
}

class SafInputDir : public InputDir {
 public:
  SafInputDir(SafBridge* bridge, std::string uri, std::string display)
      : bridge_(bridge), uri_(std::move(uri)), display_(std::move(display)) {}

  Status List(std::vector<Entry>* out) override {
    out->clear();
    for (const auto& encoded : bridge_->CallStringArray(kOpListTree, uri_)) {
      const ListedEntry entry = DecodeEntry(encoded);
      if (entry.rel_path.empty()) continue;
      Entry converted;
      converted.rel_path = entry.rel_path;
      converted.size = entry.size;
      converted.is_directory = entry.is_directory;
      out->push_back(std::move(converted));
    }
    if (out->empty()) return Fail(Code::NotFound, "cannot list '" + display_ + "'");
    return Ok();
  }

  Status OpenFile(const std::string& rel_path, std::unique_ptr<FileReader>* out) override {
    const int fd = bridge_->CallInt(kOpOpenTreeFile, &uri_, &rel_path);
    if (fd < 0) return Fail(Code::IoError, "cannot open '" + rel_path + "' in " + display_);
    struct stat info {};
    if (::fstat(fd, &info) != 0) {
      ::close(fd);
      return Fail(Code::IoError, "cannot stat '" + rel_path + "'");
    }
    std::unique_ptr<FileReader> reader;
    Status status = FileReader::AdoptFd(fd, static_cast<uint64_t>(info.st_size), &reader);
    if (!status.ok()) return status;
    *out = std::move(reader);
    return Ok();
  }

  std::string Describe() override { return display_; }

 private:
  SafBridge* bridge_;
  std::string uri_;
  std::string display_;
};

class SafOutputDir : public OutputDir {
 public:
  SafOutputDir(SafBridge* bridge, std::string uri, std::string display)
      : bridge_(bridge), uri_(std::move(uri)), display_(std::move(display)) {}

  Status MakeDirs(const std::string& rel_path) override {
    if (rel_path.empty()) return Ok();
    if (!bridge_->CallBool(kOpMakeDirs, uri_, rel_path, true)) {
      return Fail(Code::IoError, "cannot create '" + rel_path + "' in " + display_);
    }
    return Ok();
  }

  Status CreateFile(const std::string& rel_path, uint64_t size_hint,
                    std::unique_ptr<FileWriter>* out) override {
    const int fd = bridge_->CallInt(kOpCreateDoc, &uri_, &rel_path, static_cast<int64_t>(size_hint));
    if (fd < 0) return Fail(Code::IoError, "cannot create '" + rel_path + "' in " + display_);
    return FileWriter::AdoptFd(fd, rel_path, out);
  }

  Status OpenOutput(const std::string& rel_path, std::unique_ptr<FileWriter>* out) override {
    // Re-opens a document created in this tree with read + write access; used
    // when the GOD writer patches hash tables after the payload is written.
    const int fd = bridge_->CallInt(kOpOpenTreeFileWrite, &uri_, &rel_path);
    if (fd < 0) return Fail(Code::IoError, "cannot reopen '" + rel_path + "' in " + display_);
    return FileWriter::AdoptFd(fd, rel_path, out);
  }

  Status OpenReader(const std::string& rel_path, std::unique_ptr<FileReader>* out) override {
    const int fd = bridge_->CallInt(kOpOpenTreeFile, &uri_, &rel_path);
    if (fd < 0) return Fail(Code::IoError, "cannot open '" + rel_path + "' in " + display_);
    struct stat info {};
    if (::fstat(fd, &info) != 0) {
      ::close(fd);
      return Fail(Code::IoError, "cannot stat '" + rel_path + "'");
    }
    std::unique_ptr<FileReader> reader;
    Status status = FileReader::AdoptFd(fd, static_cast<uint64_t>(info.st_size), &reader);
    if (!status.ok()) return status;
    *out = std::move(reader);
    return Ok();
  }

  Status OpenSubdir(const std::string& rel_path, std::unique_ptr<InputDir>* out) override {
    const std::string sub = bridge_->CallString(kOpSubTree, uri_, rel_path, true);
    if (sub.empty()) return Fail(Code::NotFound, "'" + rel_path + "' is not a folder");
    *out = std::unique_ptr<InputDir>(new SafInputDir(bridge_, sub, rel_path));
    return Ok();
  }

  bool Exists(const std::string& rel_path) override {
    return bridge_->CallBool(kOpExists, uri_, rel_path, true);
  }

  Status Remove(const std::string& rel_path) override {
    bridge_->CallBool(kOpDelete, uri_, rel_path, true);
    return Ok();
  }

  std::string Describe() override { return display_; }
  std::string DisplayPath(const std::string& rel_path) override {
    return JoinPath(display_, rel_path);
  }

 private:
  SafBridge* bridge_;
  std::string uri_;
  std::string display_;
};

// ------------------------------------------------------------------ platform

class SafPlatform : public Platform {
 public:
  explicit SafPlatform(std::unique_ptr<SafBridge> bridge) : bridge_(std::move(bridge)) {}

  Status OpenReader(const std::string& uri, std::unique_ptr<FileReader>* out) override {
    const int fd = bridge_->CallInt(kOpOpenReader, &uri);
    if (fd < 0) return Fail(Code::NotFound, "the selected document cannot be opened");
    struct stat info {};
    if (::fstat(fd, &info) != 0) {
      ::close(fd);
      return Fail(Code::IoError, "cannot read the size of the selected document");
    }
    return FileReader::AdoptFd(fd, static_cast<uint64_t>(info.st_size), out);
  }

  Status OpenWriter(const std::string& uri, std::unique_ptr<FileWriter>* out) override {
    const int fd = bridge_->CallInt(kOpOpenWriter, &uri);
    if (fd < 0) return Fail(Code::NotFound, "the selected document cannot be written");
    return FileWriter::AdoptFd(fd, BaseNameOf(uri), out);
  }

  Status OpenInputDir(const std::string& uri, std::unique_ptr<InputDir>* out) override {
    const std::string display = DisplayPath(uri);
    std::unique_ptr<InputDir> dir(new SafInputDir(bridge_.get(), uri, display));
    std::vector<InputDir::Entry> probe;
    if (!dir->List(&probe).ok()) {
      return Fail(Code::NotFound, "the selected folder cannot be read");
    }
    *out = std::move(dir);
    return Ok();
  }

  Status OpenOutputDir(const std::string& uri, std::unique_ptr<OutputDir>* out) override {
    *out = std::unique_ptr<OutputDir>(new SafOutputDir(bridge_.get(), uri, DisplayPath(uri)));
    return Ok();
  }

  uint64_t FreeSpace(const std::string& uri) override {
    const int64_t value = bridge_->CallLong(kOpFreeSpace, uri, 0);
    return value > 0 ? static_cast<uint64_t>(value) : 0;
  }

  std::string DisplayPath(const std::string& uri) override {
    const std::string name = bridge_->CallString(kOpDisplayName, uri);
    return name.empty() ? uri : name;
  }

  std::string BaseNameOf(const std::string& uri) override {
    const std::string name = bridge_->CallString(kOpBaseName, uri);
    return name.empty() ? BaseName(uri) : name;
  }

 private:
  std::unique_ptr<SafBridge> bridge_;
};

}  // namespace

std::unique_ptr<Platform> MakeSafPlatform(JNIEnv* env, jobject storage_bridge) {
  if (env == nullptr || storage_bridge == nullptr) return nullptr;
  std::unique_ptr<SafBridge> bridge(new SafBridge(env, storage_bridge));
  if (!bridge->ok()) {
    LogError("StorageBridge.invoke is missing");
    return nullptr;
  }
  return std::unique_ptr<Platform>(new SafPlatform(std::move(bridge)));
}

}  // namespace android
}  // namespace xiso

// SPDX-License-Identifier: BSD-3-Clause
#include "core/platform.h"

#include <atomic>

#include "core/common.h"

namespace xiso {
namespace {

// On desktop platforms every uri is simply an absolute path.
class HostPlatform : public Platform {
 public:
  Status OpenReader(const std::string& uri, std::unique_ptr<FileReader>* out) override {
    return FileReader::OpenPath(uri, out);
  }

  Status OpenWriter(const std::string& uri, std::unique_ptr<FileWriter>* out) override {
    return FileWriter::OpenPathForUpdate(uri, out);
  }

  Status OpenInputDir(const std::string& uri, std::unique_ptr<InputDir>* out) override {
    *out = MakeHostInputDir(uri);
    return Ok();
  }

  Status OpenOutputDir(const std::string& uri, std::unique_ptr<OutputDir>* out) override {
    *out = MakeHostOutputDir(uri);
    return Ok();
  }

  uint64_t FreeSpace(const std::string& uri) override { return HostFreeSpace(uri); }

  std::string DisplayPath(const std::string& uri) override { return uri; }

  std::string BaseNameOf(const std::string& uri) override {
    std::string trimmed = uri;
    while (trimmed.size() > 1 && trimmed.back() == '/') trimmed.pop_back();
    return BaseName(trimmed);
  }
};

std::atomic<Platform*> g_platform{nullptr};

}  // namespace

Platform* HostPlatformInstance() {
  static HostPlatform instance;
  return &instance;
}

Platform* GetPlatform() {
  Platform* platform = g_platform.load(std::memory_order_acquire);
  return platform != nullptr ? platform : HostPlatformInstance();
}

void SetPlatform(Platform* platform) { g_platform.store(platform, std::memory_order_release); }

}  // namespace xiso

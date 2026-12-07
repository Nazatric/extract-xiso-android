// SPDX-License-Identifier: BSD-3-Clause
//
// Minimal SHA-1 implementation (FIPS 180-1).  Implemented from the published
// specification; used for God hash tables and STFS-shaped headers.
#pragma once

#include <cstddef>
#include <cstdint>
#include <string>

namespace xiso {

constexpr size_t kSha1DigestSize = 20;

class Sha1 {
 public:
  Sha1();
  void Update(const void* data, size_t size);
  void Final(uint8_t digest[kSha1DigestSize]);

  static void Hash(const void* data, size_t size, uint8_t digest[kSha1DigestSize]);
  static std::string Hex(const uint8_t digest[kSha1DigestSize]);

 private:
  void Transform(const uint8_t block[64]);

  uint32_t state_[5];
  uint64_t length_ = 0;
  uint8_t buffer_[64];
  size_t buffer_used_ = 0;
};

}  // namespace xiso

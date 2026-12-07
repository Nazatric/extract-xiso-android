// SPDX-License-Identifier: BSD-3-Clause
//
// extract-xiso-android engine - shared primitives.
//
// This file is part of a clean-room implementation of the Xbox / Xbox 360
// disc image formats.  The XDVDFS (Xbox ISO) on-disk layout follows the
// public ECMA-119 style structures documented by the XboxDev project and the
// original extract-xiso utility (Copyright (c) 2003 in <in@fishtank.com>).
#pragma once

#include <cstddef>
#include <cstdint>
#include <cstring>
#include <string>
#include <vector>

namespace xiso {

// ---------------------------------------------------------------- constants
constexpr uint32_t kSectorSize = 2048;
constexpr uint64_t kSectorSizeU64 = 2048;

// XDVDFS header location.
constexpr uint64_t kXisoHeaderOffset = 0x10000;      // MICROSOFT*XBOX*MEDIA
constexpr uint64_t kXisoMagicLen = 20;
constexpr uint64_t kXisoRootDirSector = 0x108;       // 264
constexpr uint64_t kXisoFileModulus = 0x10000;       // images padded to 64 KiB
constexpr uint64_t kXisoOptimizedTagOffset = 31337;  // "in!xiso!" marker
constexpr uint64_t kXisoOptimizedTagLen = 24;

// ECMA-119 primary volume descriptor (inside the reserved header area).
constexpr uint64_t kEcma119Start = 0x8000;

// Raw (XGD) disc images place the XDVDFS header at one of these offsets.
constexpr uint64_t kXgdGlobalOffset = 0x0FD90000;
constexpr uint64_t kXgd3Offset = 0x02080000;
constexpr uint64_t kXgd1Offset = 0x18300000;

constexpr uint32_t kAttributeReadOnly = 0x01;
constexpr uint32_t kAttributeHidden = 0x02;
constexpr uint32_t kAttributeSystem = 0x04;
constexpr uint32_t kAttributeDirectory = 0x10;
constexpr uint32_t kAttributeArchive = 0x20;
constexpr uint32_t kAttributeNormal = 0x80;

constexpr uint64_t kMaxFileSize = 0xFFFFFFFFull;  // directory entry limit
constexpr uint64_t kMaxSectorNo = 0xFFFFFFFFull;

extern const char kXdvdfsMagic[20];

// ---------------------------------------------------------------- error type
enum class Code {
  Ok = 0,
  InvalidArgument,
  NotFound,
  IoError,
  NoSpace,
  NotAnImage,
  CorruptImage,
  UnsupportedFormat,
  UnsupportedConversion,
  Cancelled,
  LimitExceeded,
  VerificationFailed,
  Internal,
};

struct Status {
  Code code = Code::Ok;
  std::string message;

  bool ok() const { return code == Code::Ok; }
  explicit operator bool() const { return ok(); }

  static Status success() { return {}; }
  static Status fail(Code c, std::string msg) { return Status{c, std::move(msg)}; }
};

inline Status Ok() { return Status::success(); }
inline Status Fail(Code c, const std::string& msg) { return Status::fail(c, std::move(const_cast<std::string&>(msg))); }

const char* CodeName(Code c);

// ------------------------------------------------------------------- endian
inline uint16_t LoadLe16(const void* p) {
  const uint8_t* b = static_cast<const uint8_t*>(p);
  return static_cast<uint16_t>(b[0] | (b[1] << 8));
}
inline uint32_t LoadLe32(const void* p) {
  const uint8_t* b = static_cast<const uint8_t*>(p);
  return static_cast<uint32_t>(b[0]) | (static_cast<uint32_t>(b[1]) << 8) |
         (static_cast<uint32_t>(b[2]) << 16) | (static_cast<uint32_t>(b[3]) << 24);
}
inline uint64_t LoadLe64(const void* p) {
  return static_cast<uint64_t>(LoadLe32(p)) |
         (static_cast<uint64_t>(LoadLe32(static_cast<const uint8_t*>(p) + 4)) << 32);
}
inline uint32_t LoadBe32(const void* p) {
  const uint8_t* b = static_cast<const uint8_t*>(p);
  return (static_cast<uint32_t>(b[0]) << 24) | (static_cast<uint32_t>(b[1]) << 16) |
         (static_cast<uint32_t>(b[2]) << 8) | static_cast<uint32_t>(b[3]);
}
inline uint64_t LoadBe64(const void* p) {
  return (static_cast<uint64_t>(LoadBe32(p)) << 32) | LoadBe32(static_cast<const uint8_t*>(p) + 4);
}
inline void StoreLe16(void* p, uint16_t v) {
  uint8_t* b = static_cast<uint8_t*>(p);
  b[0] = static_cast<uint8_t>(v & 0xFF);
  b[1] = static_cast<uint8_t>((v >> 8) & 0xFF);
}
inline void StoreLe32(void* p, uint32_t v) {
  uint8_t* b = static_cast<uint8_t*>(p);
  b[0] = static_cast<uint8_t>(v & 0xFF);
  b[1] = static_cast<uint8_t>((v >> 8) & 0xFF);
  b[2] = static_cast<uint8_t>((v >> 16) & 0xFF);
  b[3] = static_cast<uint8_t>((v >> 24) & 0xFF);
}
inline void StoreLe64(void* p, uint64_t v) {
  StoreLe32(p, static_cast<uint32_t>(v & 0xFFFFFFFFull));
  StoreLe32(static_cast<uint8_t*>(p) + 4, static_cast<uint32_t>(v >> 32));
}
inline void StoreBe32(void* p, uint32_t v) {
  uint8_t* b = static_cast<uint8_t*>(p);
  b[0] = static_cast<uint8_t>((v >> 24) & 0xFF);
  b[1] = static_cast<uint8_t>((v >> 16) & 0xFF);
  b[2] = static_cast<uint8_t>((v >> 8) & 0xFF);
  b[3] = static_cast<uint8_t>(v & 0xFF);
}
inline void StoreBe64(void* p, uint64_t v) {
  StoreBe32(p, static_cast<uint32_t>(v >> 32));
  StoreBe32(static_cast<uint8_t*>(p) + 4, static_cast<uint32_t>(v & 0xFFFFFFFFull));
}

// -------------------------------------------------------------- small utils
inline uint64_t NumSectors(uint64_t bytes) { return bytes / kSectorSize + ((bytes % kSectorSize) ? 1 : 0); }
inline uint64_t RoundUp(uint64_t value, uint64_t alignment) {
  if (alignment == 0) return value;
  const uint64_t rem = value % alignment;
  return rem ? value + (alignment - rem) : value;
}
std::string ToLowerAscii(const std::string& s);
std::string TrimTrailingSlashes(const std::string& s);
std::string BaseName(const std::string& path);
std::string StripExtension(const std::string& name);
std::string JoinPath(const std::string& dir, const std::string& child);
std::string FormatBytes(uint64_t bytes);
bool EqualsIgnoreCase(const std::string& a, const std::string& b);

}  // namespace xiso

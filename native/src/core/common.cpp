// SPDX-License-Identifier: BSD-3-Clause
#include "core/common.h"

#include <algorithm>
#include <cstdio>

namespace xiso {

const char kXdvdfsMagic[20] = {'M', 'I', 'C', 'R', 'O', 'S', 'O', 'F', 'T', '*', 'X', 'B', 'O', 'X', '*', 'M', 'E', 'D', 'I', 'A'};

const char* CodeName(Code c) {
  switch (c) {
    case Code::Ok: return "ok";
    case Code::InvalidArgument: return "invalid-argument";
    case Code::NotFound: return "not-found";
    case Code::IoError: return "io-error";
    case Code::NoSpace: return "no-space";
    case Code::NotAnImage: return "not-an-image";
    case Code::CorruptImage: return "corrupt-image";
    case Code::UnsupportedFormat: return "unsupported-format";
    case Code::UnsupportedConversion: return "unsupported-conversion";
    case Code::Cancelled: return "cancelled";
    case Code::LimitExceeded: return "limit-exceeded";
    case Code::VerificationFailed: return "verification-failed";
    case Code::Internal: return "internal-error";
  }
  return "unknown";
}

std::string ToLowerAscii(const std::string& s) {
  std::string out = s;
  for (char& c : out) {
    if (c >= 'A' && c <= 'Z') c = static_cast<char>(c - 'A' + 'a');
  }
  return out;
}

std::string TrimTrailingSlashes(const std::string& s) {
  std::string out = s;
  while (out.size() > 1 && (out.back() == '/' || out.back() == '\\')) out.pop_back();
  return out;
}

std::string BaseName(const std::string& path) {
  std::string trimmed = TrimTrailingSlashes(path);
  const size_t pos = trimmed.find_last_of("/\\");
  if (pos == std::string::npos) return trimmed;
  return trimmed.substr(pos + 1);
}

std::string StripExtension(const std::string& name) {
  const size_t pos = name.find_last_of('.');
  if (pos == std::string::npos || pos == 0) return name;
  return name.substr(0, pos);
}

std::string JoinPath(const std::string& dir, const std::string& child) {
  if (dir.empty()) return child;
  if (child.empty()) return dir;
  const char last = dir.back();
  if (last == '/' || last == '\\') return dir + child;
  return dir + "/" + child;
}

std::string FormatBytes(uint64_t bytes) {
  const char* units[] = {"B", "KiB", "MiB", "GiB", "TiB"};
  double value = static_cast<double>(bytes);
  int unit = 0;
  while (value >= 1024.0 && unit < 4) {
    value /= 1024.0;
    ++unit;
  }
  char buf[64];
  if (unit == 0) {
    std::snprintf(buf, sizeof(buf), "%llu %s", static_cast<unsigned long long>(bytes), units[unit]);
  } else {
    std::snprintf(buf, sizeof(buf), "%.2f %s", value, units[unit]);
  }
  return buf;
}

bool EqualsIgnoreCase(const std::string& a, const std::string& b) {
  if (a.size() != b.size()) return false;
  for (size_t i = 0; i < a.size(); ++i) {
    char ca = a[i], cb = b[i];
    if (ca >= 'A' && ca <= 'Z') ca = static_cast<char>(ca - 'A' + 'a');
    if (cb >= 'A' && cb <= 'Z') cb = static_cast<char>(cb - 'A' + 'a');
    if (ca != cb) return false;
  }
  return true;
}

}  // namespace xiso

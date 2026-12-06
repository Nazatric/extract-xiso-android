// SPDX-License-Identifier: BSD-3-Clause
//
// Platform hooks.
//
// The engine never assumes POSIX paths.  Everything it touches goes through a
// Platform implementation, so the same code serves:
//
//   * the desktop command line and the native test-suite (HostPlatform, which
//     maps an opaque "uri" onto an absolute path), and
//   * Android, where a uri is a SAF document/tree id and the AndroidPlatform
//     implementation forwards to ContentResolver through ParcelFileDescriptor.
//
// The default platform is HostPlatform; Android installs its own before running
// the first job.
#pragma once

#include <memory>
#include <string>

#include "core/io.h"

namespace xiso {

class Platform {
 public:
  virtual ~Platform() = default;

  // Opens a single document for reading.  `uri` names a file.
  virtual Status OpenReader(const std::string& uri, std::unique_ptr<FileReader>* out) = 0;
  // Re-opens a document that was created by CreateFile (read + write).
  virtual Status OpenWriter(const std::string& uri, std::unique_ptr<FileWriter>* out) = 0;

  // Opens a directory tree (extracted game folder, GOD content folder).
  virtual Status OpenInputDir(const std::string& uri, std::unique_ptr<InputDir>* out) = 0;
  // Opens the destination tree.
  virtual Status OpenOutputDir(const std::string& uri, std::unique_ptr<OutputDir>* out) = 0;

  // Free bytes available for `uri`'s volume (0 when the platform cannot tell).
  virtual uint64_t FreeSpace(const std::string& uri) = 0;
  // Human readable location used in messages and result paths.
  virtual std::string DisplayPath(const std::string& uri) = 0;
  // Preferred base name for `uri` (file name or folder name).
  virtual std::string BaseNameOf(const std::string& uri) = 0;
};

// Returns the active platform (never null).
Platform* GetPlatform();
// Installs `platform`; passing null restores the default host platform.  The
// caller keeps ownership and must outlive the jobs that use it.
void SetPlatform(Platform* platform);

// Default path-based platform.
Platform* HostPlatformInstance();

}  // namespace xiso

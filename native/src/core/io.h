// SPDX-License-Identifier: BSD-3-Clause
//
// 64-bit streaming I/O primitives.
//
// All random-access paths use pread/pwrite (or the Windows equivalents) with
// explicit 64-bit offsets so that images larger than 4 GiB are never truncated
// and never need to be buffered in RAM.
#pragma once

#include <memory>
#include <string>
#include <vector>

#include "core/common.h"

namespace xiso {

class FileReader {
 public:
  static Status OpenPath(const std::string& path, std::unique_ptr<FileReader>* out);
  static Status AdoptFd(int fd, uint64_t size, std::unique_ptr<FileReader>* out);

  ~FileReader();
  FileReader(const FileReader&) = delete;
  FileReader& operator=(const FileReader&) = delete;

  uint64_t size() const { return size_; }
  const std::string& path() const { return path_; }

  // Reads exactly `size` bytes at absolute `offset`.
  Status ReadAt(uint64_t offset, size_t size, void* out);
  // Reads up to `size` bytes; short reads are reported through `read`.
  Status ReadAtMost(uint64_t offset, size_t size, void* out, size_t* read);

 private:
  FileReader() = default;
  int fd_ = -1;
  uint64_t size_ = 0;
  std::string path_;
  bool owns_fd_ = true;
};

class FileWriter {
 public:
  static Status CreatePath(const std::string& path, std::unique_ptr<FileWriter>* out, uint64_t preallocate = 0);
  static Status AdoptFd(int fd, const std::string& name, std::unique_ptr<FileWriter>* out);
  // Re-opens an existing file for random access writes (no truncation).
  static Status OpenPathForUpdate(const std::string& path, std::unique_ptr<FileWriter>* out);

  ~FileWriter();
  FileWriter(const FileWriter&) = delete;
  FileWriter& operator=(const FileWriter&) = delete;

  Status WriteAt(uint64_t offset, const void* data, size_t size);
  Status Append(const void* data, size_t size);
  Status TruncateTo(uint64_t size);
  // Flushes and closes underlying descriptor; reports first I/O error seen.
  Status Close();

  uint64_t position() const { return position_; }
  uint64_t high_water() const { return high_water_; }
  const std::string& name() const { return name_; }
  bool closed() const { return fd_ < 0; }

 private:
  FileWriter() = default;
  int fd_ = -1;
  uint64_t position_ = 0;
  uint64_t high_water_ = 0;
  std::string name_;
  Code first_error_ = Code::Ok;
};

// Directory of input files (host path or SAF-backed).
class InputDir {
 public:
  struct Entry {
    std::string rel_path;  // forward-slash separated, no leading slash
    uint64_t size = 0;
    bool is_directory = false;
  };

  virtual ~InputDir() = default;
  virtual Status List(std::vector<Entry>* out) = 0;
  virtual Status OpenFile(const std::string& rel_path, std::unique_ptr<FileReader>* out) = 0;
  // Human readable location for diagnostics.
  virtual std::string Describe() = 0;
};

// Directory of output files (host path or SAF-backed).
//
// Everything the writers need is expressed through this interface so a SAF
// document/tree (which has no POSIX path) can back it: create, re-open an
// already created file for in-place patching, and resolve the display path.
class OutputDir {
 public:
  virtual ~OutputDir() = default;
  virtual Status MakeDirs(const std::string& rel_path) = 0;
  virtual Status CreateFile(const std::string& rel_path, uint64_t size_hint,
                            std::unique_ptr<FileWriter>* out) = 0;
  // Opens a file previously created through CreateFile (read + write).
  virtual Status OpenOutput(const std::string& rel_path, std::unique_ptr<FileWriter>* out) = 0;
  // Opens a read-only view of a file previously created through CreateFile.
  // SAF documents cannot be re-opened for reading and writing at once, so the
  // engine never asks for both.
  virtual Status OpenReader(const std::string& rel_path, std::unique_ptr<FileReader>* out) = 0;

  // Opens a subdirectory of this destination as an input tree (used to
  // re-read a produced container during verification).
  virtual Status OpenSubdir(const std::string& rel_path, std::unique_ptr<InputDir>* out) = 0;
  virtual bool Exists(const std::string& rel_path) = 0;
  // Deletes a file or directory subtree; missing paths are not an error.
  virtual Status Remove(const std::string& rel_path) = 0;
  // Absolute location for diagnostics, and a display path for the UI.  Host
  // implementations return the same value.
  virtual std::string Describe() = 0;
  virtual std::string DisplayPath(const std::string& rel_path) = 0;
};

std::unique_ptr<InputDir> MakeHostInputDir(const std::string& root_path);
std::unique_ptr<OutputDir> MakeHostOutputDir(const std::string& root_path);

// Recursively deletes a host directory tree (used for cancel cleanup).
void RemoveHostTree(const std::string& path);

// Free bytes available on the volume holding `path` (0 when unknown).
uint64_t HostFreeSpace(const std::string& path);

// True when `path` exists (file, directory or SAF-ish equivalent).
bool HostFileExists(const std::string& path);

}  // namespace xiso

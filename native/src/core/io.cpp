// SPDX-License-Identifier: BSD-3-Clause
#include "core/io.h"

#include <algorithm>
#include <cerrno>
#include <cstdio>

#ifdef _WIN32
#include <direct.h>
#include <fcntl.h>
#include <io.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <windows.h>
#else
#include <dirent.h>
#include <fcntl.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <unistd.h>
#if defined(__ANDROID__) || defined(__linux__)
#include <sys/statvfs.h>
#endif
#endif

namespace xiso {
namespace {

#ifdef _WIN32
using OffsetT = __int64;
int SysOpenRead(const std::string& path) { return _wopen(std::wstring(path.begin(), path.end()).c_str(), _O_RDONLY | _O_BINARY); }
#else
using OffsetT = off_t;
int SysOpenRead(const std::string& path) { return ::open(path.c_str(), O_RDONLY | O_CLOEXEC); }
#endif

int SysOpenUpdate(const std::string& path) {
#ifdef _WIN32
  return _wopen(std::wstring(path.begin(), path.end()).c_str(), _O_RDWR | _O_BINARY);
#else
  return ::open(path.c_str(), O_RDWR | O_CLOEXEC);
#endif
}

int SysOpenWrite(const std::string& path) {
#ifdef _WIN32
  return _wopen(std::wstring(path.begin(), path.end()).c_str(),
                _O_RDWR | _O_CREAT | _O_TRUNC | _O_BINARY, _S_IREAD | _S_IWRITE);
#else
  return ::open(path.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_CLOEXEC, 0644);
#endif
}

int64_t SysPread(int fd, void* buf, size_t size, uint64_t offset) {
#ifdef _WIN32
  if (_lseeki64(fd, static_cast<OffsetT>(offset), SEEK_SET) < 0) return -1;
  return static_cast<int64_t>(_read(fd, buf, static_cast<unsigned>(size)));
#elif defined(__LP64__)
  // LP64 off_t is already 64-bit; pread == pread64.
  return static_cast<int64_t>(::pread(fd, buf, size, static_cast<off_t>(offset)));
#else
  // 32-bit ABIs: explicit 64-bit offsets so multi-gigabyte XISOs stay correct.
  return static_cast<int64_t>(::pread64(fd, buf, size, static_cast<off64_t>(offset)));
#endif
}

int64_t SysPwrite(int fd, const void* buf, size_t size, uint64_t offset) {
#ifdef _WIN32
  if (_lseeki64(fd, static_cast<OffsetT>(offset), SEEK_SET) < 0) return -1;
  return static_cast<int64_t>(_write(fd, buf, static_cast<unsigned>(size)));
#elif defined(__LP64__)
  return static_cast<int64_t>(::pwrite(fd, buf, size, static_cast<off_t>(offset)));
#else
  return static_cast<int64_t>(::pwrite64(fd, buf, size, static_cast<off64_t>(offset)));
#endif
}

uint64_t SysFileSize(int fd) {
#ifdef _WIN32
  struct _stat64 st{};
  if (_fstat64(fd, &st) != 0) return 0;
  return static_cast<uint64_t>(st.st_size);
#elif defined(__LP64__)
  struct stat st{};
  if (::fstat(fd, &st) != 0) return 0;
  return static_cast<uint64_t>(st.st_size);
#else
  // 32-bit ABIs: stat64 keeps st_size correct past 2 GiB.
  struct stat64 st{};
  if (::fstat64(fd, &st) != 0) return 0;
  return static_cast<uint64_t>(st.st_size);
#endif
}

void SysClose(int fd) {
  if (fd < 0) return;
#ifdef _WIN32
  _close(fd);
#else
  ::close(fd);
#endif
}

std::string ErrnoText() {
  const int e = errno;
  return std::string(std::strerror(e)) + " (errno " + std::to_string(e) + ")";
}

}  // namespace

// ------------------------------------------------------------------ readers
Status FileReader::OpenPath(const std::string& path, std::unique_ptr<FileReader>* out) {
  const int fd = SysOpenRead(path);
  if (fd < 0) {
    return Fail(Code::NotFound, "cannot open '" + path + "': " + ErrnoText());
  }
  Status st = AdoptFd(fd, SysFileSize(fd), out);
  if (!st.ok()) {
    SysClose(fd);
    return st;
  }
  (*out)->path_ = path;
  return Ok();
}

Status FileReader::AdoptFd(int fd, uint64_t size, std::unique_ptr<FileReader>* out) {
  if (fd < 0) return Fail(Code::InvalidArgument, "invalid file descriptor");
  std::unique_ptr<FileReader> reader(new FileReader());
  reader->fd_ = fd;
  reader->size_ = size;
  *out = std::move(reader);
  return Ok();
}

FileReader::~FileReader() {
  if (owns_fd_) SysClose(fd_);
}

Status FileReader::ReadAt(uint64_t offset, size_t size, void* out_buffer) {
  if (size == 0) return Ok();
  if (offset + size > size_) {
    return Fail(Code::IoError,
                "read beyond end of file at offset " + std::to_string(offset) + " (" + std::to_string(size) +
                    " bytes, size " + std::to_string(size_) + ")");
  }
  uint8_t* dst = static_cast<uint8_t*>(out_buffer);
  size_t remaining = size;
  uint64_t pos = offset;
  while (remaining > 0) {
    const int64_t got = SysPread(fd_, dst, remaining, pos);
    if (got < 0) {
      if (errno == EINTR) continue;
      return Fail(Code::IoError, "read failed: " + ErrnoText());
    }
    if (got == 0) return Fail(Code::IoError, "unexpected end of file");
    dst += got;
    pos += static_cast<uint64_t>(got);
    remaining -= static_cast<size_t>(got);
  }
  return Ok();
}

Status FileReader::ReadAtMost(uint64_t offset, size_t size, void* out_buffer, size_t* read) {
  *read = 0;
  if (size == 0 || offset >= size_) return Ok();
  const size_t want = static_cast<size_t>(std::min<uint64_t>(size, size_ - offset));
  Status st = ReadAt(offset, want, out_buffer);
  if (!st.ok()) return st;
  *read = want;
  return Ok();
}

// ------------------------------------------------------------------ writers
Status FileWriter::CreatePath(const std::string& path, std::unique_ptr<FileWriter>* out, uint64_t preallocate) {
  const int fd = SysOpenWrite(path);
  if (fd < 0) {
    return Fail(Code::IoError, "cannot create '" + path + "': " + ErrnoText());
  }
  std::unique_ptr<FileWriter> writer(new FileWriter());
  writer->fd_ = fd;
  writer->name_ = path;
#if !defined(_WIN32)
#ifdef __ANDROID__
  if (preallocate > 0) ::posix_fallocate(fd, 0, static_cast<off_t>(preallocate));
#elif defined(__linux__)
  if (preallocate > 0) ::posix_fallocate(fd, 0, static_cast<off_t>(preallocate));
#endif
#else
  (void)preallocate;
#endif
  *out = std::move(writer);
  return Ok();
}

Status FileWriter::AdoptFd(int fd, const std::string& name, std::unique_ptr<FileWriter>* out) {
  if (fd < 0) return Fail(Code::InvalidArgument, "invalid output file descriptor");
  std::unique_ptr<FileWriter> writer(new FileWriter());
  writer->fd_ = fd;
  writer->name_ = name;
  *out = std::move(writer);
  return Ok();
}

FileWriter::~FileWriter() {
  if (fd_ >= 0) Close();
}

Status FileWriter::WriteAt(uint64_t offset, const void* data, size_t size) {
  if (fd_ < 0) return Fail(Code::IoError, "write to closed file '" + name_ + "'");
  if (size == 0) return Ok();
  const uint8_t* src = static_cast<const uint8_t*>(data);
  size_t remaining = size;
  uint64_t pos = offset;
  while (remaining > 0) {
    const int64_t wrote = SysPwrite(fd_, src, remaining, pos);
    if (wrote < 0) {
      if (errno == EINTR) continue;
      first_error_ = (errno == ENOSPC) ? Code::NoSpace : Code::IoError;
      return Fail(first_error_, "write failed on '" + name_ + "': " + ErrnoText());
    }
    src += wrote;
    pos += static_cast<uint64_t>(wrote);
    remaining -= static_cast<size_t>(wrote);
  }
  high_water_ = std::max(high_water_, pos);
  position_ = pos;
  return Ok();
}

Status FileWriter::OpenPathForUpdate(const std::string& path, std::unique_ptr<FileWriter>* out) {
  const int fd = SysOpenUpdate(path);
  if (fd < 0) return Fail(Code::IoError, "cannot reopen '" + path + "' for update: " + ErrnoText());
  std::unique_ptr<FileWriter> writer(new FileWriter());
  writer->fd_ = fd;
  writer->name_ = BaseName(path);
  writer->position_ = 0;
  writer->high_water_ = 0;
  *out = std::move(writer);
  return Ok();
}

Status FileWriter::Append(const void* data, size_t size) { return WriteAt(position_, data, size); }

Status FileWriter::TruncateTo(uint64_t size) {
  if (fd_ < 0) return Fail(Code::IoError, "truncate on closed file");
#ifdef _WIN32
  if (_chsize_s(fd_, static_cast<__int64>(size)) != 0) return Fail(Code::IoError, "truncate failed");
#else
  if (::ftruncate(fd_, static_cast<off_t>(size)) != 0) return Fail(Code::IoError, "truncate failed: " + ErrnoText());
#endif
  high_water_ = size;
  position_ = std::min(position_, size);
  return Ok();
}

Status FileWriter::Close() {
  if (fd_ < 0) return first_error_ == Code::Ok ? Ok() : Fail(first_error_, "previous write error on '" + name_ + "'");
#ifdef _WIN32
  const int rc = _close(fd_);
#else
  const int rc = ::close(fd_);
#endif
  fd_ = -1;
  if (rc != 0 && first_error_ == Code::Ok) {
    return Fail(Code::IoError, "close failed on '" + name_ + "': " + ErrnoText());
  }
  if (first_error_ != Code::Ok) return Fail(first_error_, "write error on '" + name_ + "'");
  return Ok();
}

// --------------------------------------------------------------- host dirs
namespace {

class HostInputDir : public InputDir {
 public:
  explicit HostInputDir(std::string root) : root_(TrimTrailingSlashes(std::move(root))) {}

  Status List(std::vector<Entry>* out) override {
    out->clear();
    return Walk(root_, "", out, 0);
  }

  Status OpenFile(const std::string& rel_path, std::unique_ptr<FileReader>* out) override {
    return FileReader::OpenPath(JoinPath(root_, rel_path), out);
  }

  std::string Describe() override { return root_; }

 private:
  Status Walk(const std::string& abs_dir, const std::string& rel_dir, std::vector<Entry>* out, int depth) {
    if (depth > 64) return Fail(Code::LimitExceeded, "directory nesting too deep");
#ifdef _WIN32
    WIN32_FIND_DATAA data;
    HANDLE handle = FindFirstFileA((abs_dir + "\\*").c_str(), &data);
    if (handle == INVALID_HANDLE_VALUE) return Ok();
    do {
      const std::string name = data.cFileName;
      if (name == "." || name == "..") continue;
      const std::string rel = rel_dir.empty() ? name : rel_dir + "/" + name;
      if (data.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY) {
        Entry e;
        e.rel_path = rel;
        e.is_directory = true;
        out->push_back(e);
        Status st = Walk(abs_dir + "\\" + name, rel, out, depth + 1);
        if (!st.ok()) { FindClose(handle); return st; }
      } else {
        Entry e;
        e.rel_path = rel;
        e.size = (static_cast<uint64_t>(data.nFileSizeHigh) << 32) | data.nFileSizeLow;
        out->push_back(e);
      }
    } while (FindNextFileA(handle, &data));
    FindClose(handle);
    return Ok();
#else
    DIR* dir = ::opendir(abs_dir.c_str());
    if (dir == nullptr) return Fail(Code::NotFound, "cannot list '" + abs_dir + "': " + ErrnoText());
    struct dirent* ent;
    std::vector<std::string> names;
    while ((ent = ::readdir(dir)) != nullptr) {
      const std::string name = ent->d_name;
      if (name == "." || name == "..") continue;
      names.push_back(name);
    }
    ::closedir(dir);
    std::sort(names.begin(), names.end());
    for (const std::string& name : names) {
      const std::string abs = JoinPath(abs_dir, name);
      const std::string rel = rel_dir.empty() ? name : rel_dir + "/" + name;
      struct stat st{};
      if (::lstat(abs.c_str(), &st) != 0) continue;
      if (S_ISLNK(st.st_mode)) {
        struct stat target{};
        if (::stat(abs.c_str(), &target) != 0) continue;
        if (S_ISDIR(target.st_mode)) continue;  // do not follow directory symlinks
        Entry e;
        e.rel_path = rel;
        e.size = static_cast<uint64_t>(target.st_size);
        out->push_back(e);
      } else if (S_ISDIR(st.st_mode)) {
        Entry e;
        e.rel_path = rel;
        e.is_directory = true;
        out->push_back(e);
        Status s = Walk(abs, rel, out, depth + 1);
        if (!s.ok()) return s;
      } else if (S_ISREG(st.st_mode)) {
        Entry e;
        e.rel_path = rel;
        e.size = static_cast<uint64_t>(st.st_size);
        out->push_back(e);
      }
    }
    return Ok();
#endif
  }

  std::string root_;
};

class HostOutputDir : public OutputDir {
 public:
  explicit HostOutputDir(std::string root) : root_(TrimTrailingSlashes(std::move(root))) {}

  Status MakeDirs(const std::string& rel_path) override {
    if (rel_path.empty()) return Ok();
    const std::string abs = JoinPath(root_, rel_path);
    std::string current;
    size_t i = 0;
    while (i <= abs.size()) {
      const size_t slash = abs.find('/', i);
      const std::string part = abs.substr(0, slash == std::string::npos ? abs.size() : slash);
      if (!part.empty()) {
#ifdef _WIN32
        _mkdir(part.c_str());
#else
        ::mkdir(part.c_str(), 0755);
#endif
      }
      if (slash == std::string::npos) break;
      i = slash + 1;
    }
    return Ok();
  }

  Status CreateFile(const std::string& rel_path, uint64_t size_hint, std::unique_ptr<FileWriter>* out) override {
    const size_t slash = rel_path.find_last_of('/');
    if (slash != std::string::npos) {
      Status st = MakeDirs(rel_path.substr(0, slash));
      if (!st.ok()) return st;
    }
    return FileWriter::CreatePath(JoinPath(root_, rel_path), out, size_hint);
  }

  bool Exists(const std::string& rel_path) override {
    const std::string abs = JoinPath(root_, rel_path);
#ifdef _WIN32
    struct _stat64 st{};
    return _stat64(abs.c_str(), &st) == 0;
#else
    struct stat st{};
    return ::stat(abs.c_str(), &st) == 0;
#endif
  }

  Status OpenOutput(const std::string& rel_path, std::unique_ptr<FileWriter>* out) override {
    const std::string abs = JoinPath(root_, rel_path);
    return FileWriter::OpenPathForUpdate(abs, out);
  }

  Status OpenReader(const std::string& rel_path, std::unique_ptr<FileReader>* out) override {
    return FileReader::OpenPath(JoinPath(root_, rel_path), out);
  }

  Status OpenSubdir(const std::string& rel_path, std::unique_ptr<InputDir>* out) override {
    *out = MakeHostInputDir(JoinPath(root_, rel_path));
    return Ok();
  }

  Status Remove(const std::string& rel_path) override {
    RemoveHostTree(JoinPath(root_, rel_path));
    return Ok();
  }

  std::string Describe() override { return root_; }
  std::string DisplayPath(const std::string& rel_path) override {
    return JoinPath(root_, rel_path);
  }

 private:
  std::string root_;
};

}  // namespace

bool HostFileExists(const std::string& path) {
#ifdef _WIN32
  struct _stat64 st{};
  return _stat64(path.c_str(), &st) == 0;
#else
  struct stat st{};
  return ::stat(path.c_str(), &st) == 0;
#endif
}

std::unique_ptr<InputDir> MakeHostInputDir(const std::string& root_path) {
  return std::unique_ptr<InputDir>(new HostInputDir(root_path));
}

std::unique_ptr<OutputDir> MakeHostOutputDir(const std::string& root_path) {
  return std::unique_ptr<OutputDir>(new HostOutputDir(root_path));
}

void RemoveHostTree(const std::string& path) {
  if (path.empty()) return;
#ifdef _WIN32
  std::string cmd = "rmdir /s /q \"" + path + "\"";
  std::system(cmd.c_str());
#else
  if (path.find('\'') != std::string::npos) return;  // refuse to build an unsafe shell word
  const std::string cmd = "rm -rf -- '" + path + "'";
  const int rc = std::system(cmd.c_str());
  if (rc == 0) return;
  std::remove(path.c_str());
#endif
}

uint64_t HostFreeSpace(const std::string& path) {
#if defined(__ANDROID__) || defined(__linux__) || defined(__APPLE__)
  struct statvfs stats{};
  if (::statvfs(path.c_str(), &stats) != 0) return 0;
  return static_cast<uint64_t>(stats.f_bavail) * static_cast<uint64_t>(stats.f_frsize);
#else
  (void)path;
  return 0;
#endif
}

}  // namespace xiso

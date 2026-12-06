// SPDX-License-Identifier: BSD-3-Clause
//
// Folder extraction: streams every file straight from the source image to the
// destination directory (SAF or host) with a fixed 2 MiB buffer.
#include <algorithm>
#include <cstring>
#include <vector>

#include "core/image_source.h"
#include "core/image_writer.h"

namespace xiso {
namespace {

constexpr uint32_t kChunkSectors = 1024;

bool IsSystemUpdate(const std::string& name) { return name == "$SystemUpdate"; }

}  // namespace

namespace {

void WalkCount(const TreeNode& node, uint64_t* removed_files, uint64_t* removed_bytes) {
  if (node.kind == NodeKind::File && node.size > 0) {
    ++(*removed_files);
    *removed_bytes += node.size;
  }
  for (const auto& child : node.children) WalkCount(*child, removed_files, removed_bytes);
}

// Removes the $SystemUpdate folder (and everything below it) from the tree.
void RemoveSystemUpdate(TreeNode* dir, uint64_t* removed_files, uint64_t* removed_bytes) {
  auto& children = dir->children;
  for (auto it = children.begin(); it != children.end();) {
    TreeNode* child = it->get();
    if (child->kind == NodeKind::Directory && IsSystemUpdate(child->name)) {
      WalkCount(*child, removed_files, removed_bytes);
      it = children.erase(it);
      continue;
    }
    if (child->kind == NodeKind::Directory) RemoveSystemUpdate(child, removed_files, removed_bytes);
    ++it;
  }
}

}  // namespace

Status ExtractTree(ImageSource& source, IsoTree& tree, OutputDir* output, ProgressSink* sink,
                   bool skip_system_update) {
  uint64_t removed_files = 0;
  uint64_t removed_bytes = 0;
  if (skip_system_update && tree.root() != nullptr) {
    RemoveSystemUpdate(tree.root(), &removed_files, &removed_bytes);
  }
  const uint64_t total_bytes = tree.total_file_bytes() - removed_bytes;

  struct Walker {
    ImageSource& source;
    OutputDir* output;
    ProgressSink* sink;
    uint64_t total_bytes;
    uint64_t processed;
    bool skip_system_update;
    std::vector<std::string> skipped;

    bool IsSkipped(const std::string& path) const {
      for (const auto& prefix : skipped) {
        if (path == prefix || path.compare(0, prefix.size() + 1, prefix + "/") == 0) return true;
      }
      return false;
    }

    Status Run(const TreeNode& dir, const std::string& prefix) {
      for (const auto& child : dir.children) {
        const std::string path = prefix.empty() ? child->name : prefix + "/" + child->name;
        if (IsSkipped(path)) continue;
        if (child->kind == NodeKind::Directory) {
          if (skip_system_update && IsSystemUpdate(child->name)) {
            skipped.push_back(path);
            continue;
          }
          Status st = output->MakeDirs(path);
          if (!st.ok()) return st;
          st = Run(*child, path);
          if (!st.ok()) return st;
        }
      }
      return Ok();
    }

    Status ExtractFiles(const TreeNode& dir, const std::string& prefix) {
      for (const auto& child : dir.children) {
        const std::string path = prefix.empty() ? child->name : prefix + "/" + child->name;
        if (IsSkipped(path)) continue;
        if (child->kind == NodeKind::Directory) {
          Status st = ExtractFiles(*child, path);
          if (!st.ok()) return st;
          continue;
        }
        Status st = output->MakeDirs(prefix);
        if (!st.ok()) return st;
        std::unique_ptr<FileWriter> writer;
        st = output->CreateFile(path, child->size, &writer);
        if (!st.ok()) return st;

        std::vector<uint8_t> buffer(static_cast<size_t>(kChunkSectors) * kSectorSize);
        uint64_t remaining = child->size;
        uint64_t offset = child->source_offset;
        while (remaining > 0) {
          if (sink != nullptr && sink->IsCancelled()) return Fail(Code::Cancelled, "extraction cancelled");
          const size_t take =
              static_cast<size_t>(std::min<uint64_t>(remaining, buffer.size()));
          // Read a whole number of sectors, then keep the valid bytes.
          const uint64_t sectors = (take + kSectorSize - 1) / kSectorSize;
          const uint64_t start_sector = offset / kSectorSize;
          const uint32_t in_sector = static_cast<uint32_t>(offset % kSectorSize);
          std::vector<uint8_t> raw(static_cast<size_t>(sectors) * kSectorSize);
          st = source.ReadSectors(start_sector, static_cast<uint32_t>(sectors), raw.data());
          if (!st.ok()) return st;
          std::memcpy(buffer.data(), raw.data() + in_sector, take);
          st = writer->Append(buffer.data(), take);
          if (!st.ok()) return st;
          remaining -= take;
          offset += take;
          processed += take;
          if (sink != nullptr) sink->OnProgress(processed, total_bytes, "Extracting files");
        }
        st = writer->Close();
        if (!st.ok()) return st;
      }
      return Ok();
    }
  };

  Walker walker{source, output, sink, total_bytes, 0, skip_system_update, {}};
  Status st = walker.Run(*tree.root(), "");
  if (!st.ok()) return st;
  return walker.ExtractFiles(*tree.root(), "");
}

}  // namespace xiso

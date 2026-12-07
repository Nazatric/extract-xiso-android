// SPDX-License-Identifier: BSD-3-Clause
//
// Folder extraction: streams every file straight from the source image to the
// destination directory (SAF or host) with a fixed 2 MiB buffer.
#include <algorithm>
#include <cstring>
#include <utility>
#include <vector>

#include "core/image_source.h"
#include "core/image_writer.h"
#include "core/worker_pool.h"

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

    void CollectFiles(const TreeNode& dir, const std::string& prefix,
                      std::vector<std::pair<std::string, const TreeNode*>>* out) const {
      for (const auto& child : dir.children) {
        const std::string path = prefix.empty() ? child->name : prefix + "/" + child->name;
        if (IsSkipped(path)) continue;
        if (child->kind == NodeKind::Directory) {
          CollectFiles(*child, path, out);
          continue;
        }
        out->emplace_back(path, child.get());
      }
    }

    // Streams every file to the output.  Files are visited in ascending
    // XDVDFS start-sector order so sequential sources read in order and the
    // SAF writer sees monotonically increasing offsets; inside a file a
    // bounded window of sector reads/decodes runs on the worker pool while
    // the commit to the writer stays strictly sequential and in-order, which
    // keeps the produced bytes identical to the old single-threaded loop.
    Status ExtractFiles(const TreeNode& dir, const std::string& prefix) {
      std::vector<std::pair<std::string, const TreeNode*>> files;
      files.reserve(dir.children.size());
      CollectFiles(dir, prefix, &files);
      std::sort(files.begin(), files.end(),
                [](const std::pair<std::string, const TreeNode*>& a,
                   const std::pair<std::string, const TreeNode*>& b) {
                  if (a.second->source_offset != b.second->source_offset) {
                    return a.second->source_offset < b.second->source_offset;
                  }
                  return a.first < b.first;
                });

      // 4 x 2 MiB slots: bounded peak memory, enough in-flight work to keep
      // the pread+decode threads busy while the writer drains the window.
      constexpr size_t kWindow = 4;
      const size_t slot_bytes = static_cast<size_t>(kChunkSectors) * kSectorSize;
      std::vector<std::vector<uint8_t>> slots(kWindow, std::vector<uint8_t>(slot_bytes));

      struct Chunk {
        uint64_t start_sector;
        uint32_t sectors;
        uint32_t in_sector;
        size_t take;
        size_t slot;
      };

      for (const auto& entry : files) {
        const std::string& path = entry.first;
        const TreeNode* node = entry.second;
        const std::string parent = path.find('/') == std::string::npos
                                       ? std::string()
                                       : path.substr(0, path.find_last_of('/'));
        Status st = output->MakeDirs(parent);
        if (!st.ok()) return st;
        std::unique_ptr<FileWriter> writer;
        st = output->CreateFile(path, node->size, &writer);
        if (!st.ok()) return st;

        uint64_t remaining = node->size;
        uint64_t offset = node->source_offset;
        while (remaining > 0) {
          if (sink != nullptr && sink->IsCancelled()) {
            return Fail(Code::Cancelled, "extraction cancelled");
          }
          std::vector<Chunk> plan;
          plan.reserve(kWindow);
          uint64_t planned = 0;
          while (plan.size() < kWindow && planned < remaining) {
            const size_t take = static_cast<size_t>(
                std::min<uint64_t>(remaining - planned, slot_bytes));
            Chunk chunk;
            chunk.start_sector = (offset + planned) / kSectorSize;
            chunk.sectors = static_cast<uint32_t>((take + kSectorSize - 1) / kSectorSize);
            chunk.in_sector = static_cast<uint32_t>((offset + planned) % kSectorSize);
            chunk.take = take;
            chunk.slot = plan.size();
            plan.push_back(chunk);
            planned += take;
          }

          // Parallel pread + container decode into disjoint slots.
          st = ParallelFor(plan.size(), [&](size_t i) {
            const Chunk& chunk = plan[i];
            if (sink != nullptr && sink->IsCancelled()) {
              return Fail(Code::Cancelled, "extraction cancelled");
            }
            return source.ReadSectors(chunk.start_sector, chunk.sectors, slots[chunk.slot].data());
          });
          if (!st.ok()) return st;

          // Sequential, in-order commit (and progress) — the writer never
          // observes the parallelism.
          for (const Chunk& chunk : plan) {
            st = writer->Append(slots[chunk.slot].data() + chunk.in_sector, chunk.take);
            if (!st.ok()) return st;
            remaining -= chunk.take;
            offset += chunk.take;
            processed += chunk.take;
            if (sink != nullptr) sink->OnProgress(processed, total_bytes, "Extracting files");
          }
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

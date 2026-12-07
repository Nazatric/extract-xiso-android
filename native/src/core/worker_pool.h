// SPDX-License-Identifier: BSD-3-Clause
#pragma once

#include <atomic>
#include <cstddef>
#include <mutex>
#include <thread>
#include <vector>

#include "core/common.h"

namespace xiso {

// Bounded worker count shared by every parallel phase: 2..4 threads sized
// from the core count (min(4, max(2, cores/2))), matching the ZSTD setting
// used by the archive writer.
inline unsigned DefaultWorkerCount() {
  unsigned cores = std::thread::hardware_concurrency();
  if (cores == 0) cores = 4;
  unsigned workers = cores / 2;
  if (workers < 2) workers = 2;
  if (workers > 4) workers = 4;
  return workers;
}

// Minimal fork-join pool: runs fn(index) for every index in [0, count) on a
// bounded set of workers (the calling thread participates).  The first
// non-ok Status stops the remaining work and is returned to the caller, so
// failures propagate exactly like the sequential loop they replace.
//
// Used by the extractor (parallel sector reads/decodes with a strictly
// sequential commit) and the CCI/CSO writers (parallel block compression
// with a deterministic in-order write).
template <typename Fn>
Status ParallelFor(size_t count, Fn&& fn) {
  if (count == 0) return Ok();
  const unsigned workers = DefaultWorkerCount();
  if (count == 1 || workers <= 1) {
    for (size_t i = 0; i < count; ++i) {
      Status st = fn(i);
      if (!st.ok()) return st;
    }
    return Ok();
  }
  std::atomic<size_t> next{0};
  std::atomic<bool> failed{false};
  std::mutex error_mutex;
  Status error = Ok();
  auto run = [&]() {
    while (!failed.load(std::memory_order_relaxed)) {
      const size_t i = next.fetch_add(1, std::memory_order_relaxed);
      if (i >= count) break;
      Status st = fn(i);
      if (!st.ok()) {
        std::lock_guard<std::mutex> lock(error_mutex);
        if (error.ok()) {
          error = std::move(st);
          failed.store(true, std::memory_order_relaxed);
        }
        break;
      }
    }
  };
  const unsigned extra =
      (workers < count) ? workers - 1 : static_cast<unsigned>(count - 1);
  std::vector<std::thread> threads;
  threads.reserve(extra);
  for (unsigned t = 0; t < extra; ++t) threads.emplace_back(run);
  run();
  for (auto& thread : threads) thread.join();
  return error;
}

}  // namespace xiso

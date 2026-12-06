// SPDX-License-Identifier: BSD-3-Clause
//
// Android platform backend.
//
// SAF documents and trees have no POSIX paths, so the engine talks to a small
// Kotlin object (com.nazatric.extractxiso.storage.StorageBridge) through one
// dispatcher method:
//
//     fun invoke(op: Int, a: String?, b: String?, c: Long): Any?
//
// Each call is synchronous and returns an fd, a boolean, a long, a string or
// an array of encoded directory entries.  Everything below converts those
// results into the engine's I/O interfaces.
#pragma once

#include <jni.h>

#include <memory>

#include "core/platform.h"

namespace xiso {
namespace android {

// Operation codes shared with StorageBridge.
enum StorageOp {
  kOpOpenReader = 1,   // a = uri                -> Int fd (read only)
  kOpOpenWriter = 2,   // a = uri                -> Int fd (read + write)
  kOpOpenTreeFile = 3, // a = tree uri, b = path -> Int fd (read only)
  kOpCreateDoc = 4,    // a = tree uri, b = path, c = size hint -> Int fd (read + write)
  kOpMakeDirs = 5,     // a = tree uri, b = path -> Boolean
  kOpExists = 6,       // a = tree uri, b = path -> Boolean
  kOpDelete = 7,       // a = tree uri, b = path -> Boolean
  kOpListTree = 8,     // a = uri                -> Array<String> "rel\u0001size\u0001d|f"
  kOpSubTree = 9,      // a = tree uri, b = path -> String (tree uri of the subtree)
  kOpDisplayName = 10, // a = uri                -> String
  kOpFreeSpace = 11,   // a = uri                -> Long
  kOpBaseName = 12,    // a = uri                -> String
  kOpOpenTreeFileWrite = 13, // a = tree uri, b = path -> Int fd (read + write)
};

// Creates the platform object backed by `storage_bridge` (a Kotlin
// StorageBridge instance).  Returns null when the bridge is incomplete.
std::unique_ptr<Platform> MakeSafPlatform(JNIEnv* env, jobject storage_bridge);

}  // namespace android
}  // namespace xiso

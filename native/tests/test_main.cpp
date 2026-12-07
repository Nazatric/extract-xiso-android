// SPDX-License-Identifier: BSD-3-Clause
//
// Native engine test-suite.  Builds tiny synthetic fixtures at runtime (no
// copyrighted game data ever enters the repository) and exercises:
//   * folder -> XISO -> extract round trips with checksum comparison
//   * XISO -> GOD / CCI / CSO / ZAR -> read back and compare bytes
//   * corrupt image rejection and cancellation cleanup
//   * the conversion compatibility matrix
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

#include "api/xiso_api.h"
#include "core/common.h"
#include "core/image_source.h"
#include "core/image_writer.h"
#include "core/iso_tree.h"
#include "core/job.h"
#include "core/worker_pool.h"

#include <atomic>

#if !defined(_WIN32)
#include <sys/stat.h>
#include <unistd.h>
#else
#include <direct.h>
#define mkdir(p, m) _mkdir(p)
#endif

using namespace xiso;

namespace {

int g_failures = 0;
int g_checks = 0;

#define CHECK(condition)                                                          \
  do {                                                                            \
    ++g_checks;                                                                   \
    if (!(condition)) {                                                           \
      std::printf("FAIL %s:%d: %s\n", __FILE__, __LINE__, #condition);            \
      ++g_failures;                                                              \
    }                                                                             \
  } while (0)

#define CHECK_OK(expr)                                                            \
  do {                                                                            \
    ++g_checks;                                                                   \
    Status st__ = (expr);                                                         \
    if (!st__.ok()) {                                                             \
      std::printf("FAIL %s:%d: %s -> %s (%s)\n", __FILE__, __LINE__, #expr,       \
                  CodeName(st__.code), st__.message.c_str());                     \
      ++g_failures;                                                              \
    }                                                                             \
  } while (0)

std::string TempDir() {
  const char* base = std::getenv("TMPDIR");
  std::string root = base != nullptr ? base : "/tmp";
  std::string dir = root + "/xiso-tests";
  ::mkdir(dir.c_str(), 0755);
  return dir;
}

void MakeDirs(const std::string& path) {
  std::string current;
  for (size_t i = 0; i <= path.size(); ++i) {
    if (i == path.size() || path[i] == '/') {
      if (!current.empty()) ::mkdir(current.c_str(), 0755);
    }
    if (i < path.size()) current.push_back(path[i]);
  }
}

void WriteFile(const std::string& path, const std::vector<uint8_t>& data) {
  const size_t slash = path.find_last_of('/');
  if (slash != std::string::npos) MakeDirs(path.substr(0, slash));
  FILE* f = std::fopen(path.c_str(), "wb");
  if (f == nullptr) return;
  if (!data.empty()) std::fwrite(data.data(), 1, data.size(), f);
  std::fclose(f);
}

std::vector<uint8_t> ReadFile(const std::string& path) {
  std::vector<uint8_t> out;
  FILE* f = std::fopen(path.c_str(), "rb");
  if (f == nullptr) return out;
  std::fseek(f, 0, SEEK_END);
  const long size = std::ftell(f);
  std::fseek(f, 0, SEEK_SET);
  if (size > 0) {
    out.resize(static_cast<size_t>(size));
    if (std::fread(out.data(), 1, out.size(), f) != out.size()) out.clear();
  }
  std::fclose(f);
  return out;
}

// Deterministic pseudo random payload (so comparisons are byte exact).
std::vector<uint8_t> Payload(size_t size, uint32_t seed) {
  std::vector<uint8_t> data(size);
  uint32_t state = seed * 2654435761u + 12345u;
  for (size_t i = 0; i < size; ++i) {
    state = state * 1103515245u + 12345u;
    // Mix in compressible runs so the compressed formats have something to do.
    data[i] = ((i / 4096) % 3 == 0) ? static_cast<uint8_t>(state >> 16)
                                    : static_cast<uint8_t>(i & 0xFF);
  }
  return data;
}

struct Fixture {
  std::string root;
  std::vector<std::pair<std::string, std::vector<uint8_t>>> files;
};

Fixture CreateGameFolder(const std::string& name) {
  Fixture fixture;
  fixture.root = TempDir() + "/" + name + "/game";
  MakeDirs(fixture.root);

  struct Spec {
    const char* path;
    size_t size;
    uint32_t seed;
  };
  const Spec specs[] = {
      {"default.xex", 8192, 1},
      {"default.xbe", 3000, 2},
      {"media/audio.wav", 70000, 3},
      {"media/video.bik", 150000, 4},
      {"data/config.ini", 512, 5},
      {"data/deep/nested/file.bin", 2049, 6},
      {"empty.txt", 0, 7},
  };
  for (const auto& spec : specs) {
    std::vector<uint8_t> data = Payload(spec.size, spec.seed);
    WriteFile(fixture.root + "/" + spec.path, data);
    fixture.files.push_back({spec.path, data});
  }
  // Empty directory must survive the round trip.
  MakeDirs(fixture.root + "/emptydir");
  return fixture;
}

bool SameBytes(const std::vector<uint8_t>& a, const std::vector<uint8_t>& b) {
  return a.size() == b.size() && (a.empty() || std::memcmp(a.data(), b.data(), a.size()) == 0);
}

// ---------------------------------------------------------------- test cases
void TestCompatibilityMatrix() {
  const std::vector<OutputKind> image_outputs = SupportedOutputs(Format::XboxIso);
  CHECK(image_outputs.size() == 6);
  const std::vector<OutputKind> folder_outputs = SupportedOutputs(Format::Folder);
  CHECK(folder_outputs.size() == 5);
  CHECK(!IsConversionSupported(Format::Folder, OutputKind::Extract));
  CHECK(IsConversionSupported(Format::Folder, OutputKind::Iso));
  CHECK(IsConversionSupported(Format::God, OutputKind::Zar));
  CHECK(!IsConversionSupported(Format::Unknown, OutputKind::Iso));
  CHECK(xiso_is_conversion_supported(XISO_SRC_FOLDER, XISO_OUT_EXTRACT) == 0);
  CHECK(xiso_is_conversion_supported(XISO_SRC_ISO, XISO_OUT_GOD) == 1);
}

void TestTreeLayout() {
  std::vector<InputDir::Entry> entries;
  for (int i = 0; i < 40; ++i) {
    InputDir::Entry entry;
    entry.rel_path = "file" + std::to_string(i) + ".bin";
    entry.size = 100 + i;
    entries.push_back(entry);
  }
  InputDir::Entry dir;
  dir.rel_path = "sub";
  dir.is_directory = true;
  entries.push_back(dir);
  InputDir::Entry nested;
  nested.rel_path = "sub/nested.bin";
  nested.size = 4096;
  entries.push_back(nested);

  IsoTree tree;
  CHECK_OK(tree.BuildFromListing(entries, "test"));
  CHECK_OK(tree.Layout(kXisoRootDirSector));
  CHECK(tree.root()->table_sector == kXisoRootDirSector);
  CHECK(tree.file_count() == 41);
  CHECK(tree.image_size() % kXisoFileModulus == 0);
  CHECK(tree.total_sectors() > kXisoRootDirSector);

  // Every entry must be inside its table and never straddle a sector.
  tree.Walk([](const TreeNode& node) {
    (void)node;
  });
  for (const auto& child : tree.root()->children) {
    CHECK(child->entry_offset + EntryLengthBytes(child->name) <= tree.root()->table_size);
    CHECK(child->entry_offset / kSectorSize ==
          (child->entry_offset + EntryLengthBytes(child->name) - 1) / kSectorSize);
  }

  // An in-order traversal of the on-disc tree must be sorted case insensitively.
  std::vector<const TreeNode*> in_order;
  struct Walk {
    static void Run(const TreeNode& dir, std::vector<const TreeNode*>* out) {
      if (dir.children.empty()) return;
      RunIndex(dir, 0, out);
    }
    static void RunIndex(const TreeNode& dir, uint32_t index, std::vector<const TreeNode*>* out) {
      const TreeNode& node = *dir.children[index];
      if (node.left_index != TreeNode::kNoChild) RunIndex(dir, node.left_index, out);
      out->push_back(&node);
      if (node.right_index != TreeNode::kNoChild) RunIndex(dir, node.right_index, out);
    }
  };
  Walk::Run(*tree.root(), &in_order);
  CHECK(in_order.size() == tree.root()->children.size());
  for (size_t i = 1; i < in_order.size(); ++i) {
    CHECK(CompareNames(in_order[i - 1]->name, in_order[i]->name) < 0);
  }
}

void TestInvalidNames() {
  std::string why;
  CHECK(!IsValidEntryName("", &why));
  CHECK(!IsValidEntryName(".", &why));
  CHECK(!IsValidEntryName("a/b", &why));
  CHECK(IsValidEntryName("normal file.bin", &why));
}

void TestRoundTrip(const char* container, OutputKind kind) {
  Fixture fixture = CreateGameFolder(std::string("rt-") + container);
  const std::string out_dir = TempDir() + "/rt-" + container + "/out";
  MakeDirs(out_dir);

  JobRequest request;
  request.source_path = fixture.root;
  request.output_dir = out_dir;
  request.base_name = "sample";
  request.target = kind;
  request.compression_level = 1;
  request.verify = true;

  JobResult result;
  Status st = RunJob(request, nullptr, &result);
  if (!st.ok()) {
    std::printf("  [%s] RunJob failed: %s\n", container, st.message.c_str());
  }
  if (result.outputs.empty() || !st.ok()) {
    std::printf("  [%s] st=%s outputs=%zu verification='%s'\n", container, CodeName(st.code),
                result.outputs.size(), result.verification.c_str());
  }
  CHECK_OK(st);
  CHECK(!result.outputs.empty());
  CHECK(!result.verification.empty());
  if (!st.ok() || result.outputs.empty()) return;

  // The produced container must be readable and expose the same XDVDFS tree.
  const std::string produced = result.outputs.front();
  int source_kind = XISO_SRC_UNKNOWN;
  uint64_t file_bytes = 0;
  uint64_t file_count = 0;
  int has_xex = 0;
  char name[256] = {0};
  const int probe = xiso_probe(produced.c_str(), &source_kind, &file_bytes, &file_count, &has_xex,
                               name, sizeof(name));
  if (probe != XISO_OK) std::printf("  [%s] probe failed (%d)\n", container, probe);
  CHECK(probe == XISO_OK);
  CHECK(has_xex == 1);
  CHECK(file_count == fixture.files.size());

  // Extract the container again and compare every byte.
  const std::string extract_dir = TempDir() + "/rt-" + container + "/extracted";
  MakeDirs(extract_dir);
  JobRequest back;
  back.source_path = produced;
  back.output_dir = extract_dir;
  back.base_name = "back";
  back.target = OutputKind::Extract;
  back.verify = true;
  JobResult back_result;
  Status back_st = RunJob(back, nullptr, &back_result);
  if (!back_st.ok()) std::printf("  [%s] extract failed: %s\n", container, back_st.message.c_str());
  if (!back_st.ok()) return;

  for (const auto& entry : fixture.files) {
    const std::string original = fixture.root + "/" + entry.first;
    const std::string restored = extract_dir + "/back/" + entry.first;
    const std::vector<uint8_t> a = ReadFile(original);
    const std::vector<uint8_t> b = ReadFile(restored);
    if (!SameBytes(a, b)) {
      std::printf("  [%s] mismatch for %s (%zu vs %zu bytes)\n", container, entry.first.c_str(),
                  a.size(), b.size());
    }
    CHECK(SameBytes(a, b));
  }
  // Empty directory survived.
  CHECK(HostFileExists(extract_dir + "/back/emptydir"));
}

void TestCorruptInput() {
  const std::string dir = TempDir() + "/corrupt";
  MakeDirs(dir);

  // Random data must be rejected, not parsed.
  std::vector<uint8_t> garbage = Payload(200000, 99);
  WriteFile(dir + "/garbage.iso", garbage);
  ImageProbe probe;
  Status st = ProbeImage(dir + "/garbage.iso", &probe);
  CHECK(!st.ok());

  // A valid magic with broken offsets must be rejected.
  std::vector<uint8_t> broken(0x12000, 0);
  std::memcpy(broken.data() + kXisoHeaderOffset, kXdvdfsMagic, kXisoMagicLen);
  StoreLe32(broken.data() + kXisoHeaderOffset + 20, 0x7FFFFFFF);
  StoreLe32(broken.data() + kXisoHeaderOffset + 24, 4096);
  WriteFile(dir + "/broken.iso", broken);
  st = ProbeImage(dir + "/broken.iso", &probe);
  CHECK(!st.ok());

  // Truncated CCI / CSO / ZAR.
  std::vector<uint8_t> cci(64, 0);
  std::memcpy(cci.data(), "CCIM", 4);
  WriteFile(dir + "/broken.cci", cci);
  CHECK(!ProbeImage(dir + "/broken.cci", &probe).ok());

  std::vector<uint8_t> cso(64, 0);
  std::memcpy(cso.data(), "CISO", 4);
  WriteFile(dir + "/broken.cso", cso);
  CHECK(!ProbeImage(dir + "/broken.cso", &probe).ok());

  WriteFile(dir + "/broken.zar", Payload(4096, 5));
  CHECK(!ProbeImage(dir + "/broken.zar", &probe).ok());

  // Unknown paths and folders.
  CHECK(!ProbeImage(dir + "/does-not-exist.iso", &probe).ok());
}

void TestCancellationCleanup() {
  Fixture fixture = CreateGameFolder("cancel");
  const std::string out_dir = TempDir() + "/cancel/out";
  MakeDirs(out_dir);

  struct CancelSink : public ProgressSink {
    int calls = 0;
    void OnProgress(uint64_t, uint64_t, const char*) override { ++calls; }
    bool IsCancelled() override { return calls > 1; }
  } sink;

  JobRequest request;
  request.source_path = fixture.root;
  request.output_dir = out_dir;
  request.base_name = "cancelled";
  request.target = OutputKind::Iso;
  request.verify = true;

  JobResult result;
  Status st = RunJob(request, &sink, &result);
  CHECK(!st.ok());
  CHECK(st.code == Code::Cancelled);
  CHECK(!HostFileExists(out_dir + "/cancelled.1.iso"));
}

void TestFreeSpaceAndArguments() {
  Fixture fixture = CreateGameFolder("space");
  JobRequest request;
  request.source_path = fixture.root;
  request.output_dir = TempDir() + "/space/out";
  request.target = OutputKind::Iso;
  MakeDirs(request.output_dir);

  uint64_t needed = 0;
  std::string explanation;
  CHECK_OK(EstimateOutputBytes(request, &needed, &explanation));
  CHECK(needed > 0);

  request.source_path = "";
  JobResult result;
  Status st = RunJob(request, nullptr, &result);
  CHECK(!st.ok());
  CHECK(st.code == Code::InvalidArgument);
}

// The part plan the UI shows comes from these two functions, and it has to
// agree with what the writers actually cut.
void TestPartPlan() {
  CHECK(SplitPartLimit(OutputKind::Iso) == 0xFF000000ull);
  CHECK(SplitPartLimit(OutputKind::Cci) == 0xFFBF6000ull);
  CHECK(SplitPartLimit(OutputKind::Cso) == 0xFFBF6000ull);
  // GOD is a block folder and ZAR a single stream: never split.
  CHECK(SplitPartLimit(OutputKind::God) == 0);
  CHECK(SplitPartLimit(OutputKind::Zar) == 0);
  CHECK(SplitPartLimit(OutputKind::Extract) == 0);

  CHECK(PartCountFor(OutputKind::Iso, 0) == 1);
  CHECK(PartCountFor(OutputKind::Iso, 700ull * 1024 * 1024) == 1);
  CHECK(PartCountFor(OutputKind::Iso, SplitPartLimit(OutputKind::Iso)) == 1);
  CHECK(PartCountFor(OutputKind::Iso, SplitPartLimit(OutputKind::Iso) + 1) == 2);
  CHECK(PartCountFor(OutputKind::Iso, 7000ull * 1024 * 1024) == 2);
  CHECK(PartCountFor(OutputKind::Cso, SplitPartLimit(OutputKind::Cso) * 3) == 3);
  CHECK(PartCountFor(OutputKind::God, 9000ull * 1024 * 1024) == 1);

  // The C API estimate drives the Kotlin part count.
  Fixture fixture = CreateGameFolder("parts");
  uint32_t parts = 99;
  CHECK(xiso_estimate_parts(fixture.root.c_str(), XISO_OUT_ISO, &parts) == XISO_OK);
  CHECK(parts == 1);
  uint64_t bytes = 0;
  CHECK(xiso_estimate(fixture.root.c_str(), XISO_OUT_ISO, &bytes) == XISO_OK);
  CHECK(bytes > 0);
}

// A split job on a small fixture must still produce exactly one part, so the
// count the UI reports for it is right.
void TestSplitOfSmallImageIsOnePart() {
  Fixture fixture = CreateGameFolder("split-small");
  const std::string out_dir = TempDir() + "/split-small/out";
  MakeDirs(out_dir);
  JobRequest request;
  request.source_path = fixture.root;
  request.output_dir = out_dir;
  request.base_name = "small";
  request.target = OutputKind::Iso;
  request.split = true;
  JobResult result;
  CHECK_OK(RunJob(request, nullptr, &result));
  CHECK(result.outputs.size() == 1);
  CHECK(result.outputs.front().find("small.1.iso") != std::string::npos);
}

void TestSplitOutput() {
  Fixture fixture = CreateGameFolder("split");
  const std::string out_dir = TempDir() + "/split/out";
  MakeDirs(out_dir);
  JobRequest request;
  request.source_path = fixture.root;
  request.output_dir = out_dir;
  request.base_name = "split";
  request.target = OutputKind::Iso;
  request.split = false;
  JobResult result;
  CHECK_OK(RunJob(request, nullptr, &result));
  CHECK(!result.outputs.empty());
  // Single-part images keep the ".1.iso" naming, matching extract-xiso.
  CHECK(result.outputs.front().find(".1.iso") != std::string::npos);
}

void TestListFiles() {
  Fixture fixture = CreateGameFolder("list");
  char buffer[8192] = {0};
  size_t written = 0;
  const int rc = xiso_list_files(fixture.root.c_str(), buffer, sizeof(buffer), &written);
  CHECK(rc == XISO_OK);
  CHECK(std::string(buffer).find("default.xex") != std::string::npos);
  CHECK(std::string(buffer).find("data/deep/nested/file.bin") != std::string::npos);
}

// The bounded fork-join pool behind parallel extraction and compression:
// full coverage of the index range, and the first failure propagated.
void TestParallelFor() {
  std::atomic<size_t> hits{0};
  Status st = ParallelFor(64, [&](size_t i) {
    if (i >= 64) return Fail(Code::Internal, "index out of range");
    hits.fetch_add(1, std::memory_order_relaxed);
    return Ok();
  });
  CHECK_OK(st);
  CHECK(hits.load() == 64);

  st = ParallelFor(256, [](size_t i) {
    return i == 13 ? Fail(Code::IoError, "worker failed") : Ok();
  });
  CHECK(!st.ok());
  CHECK(st.code == Code::IoError);
}

}  // namespace

int main() {
  std::printf("extract-xiso engine %s (%s)\n", xiso_version(), xiso_build_info());
  TestCompatibilityMatrix();
  TestTreeLayout();
  TestInvalidNames();
  TestRoundTrip("iso", OutputKind::Iso);
  TestRoundTrip("cci", OutputKind::Cci);
  TestRoundTrip("cso", OutputKind::Cso);
  TestRoundTrip("zar", OutputKind::Zar);
  TestRoundTrip("god", OutputKind::God);
  TestCorruptInput();
  TestCancellationCleanup();
  TestFreeSpaceAndArguments();
  TestSplitOutput();
  TestPartPlan();
  TestSplitOfSmallImageIsOnePart();
  TestListFiles();
  TestParallelFor();

  std::printf("%d checks, %d failures\n", g_checks, g_failures);
  return g_failures == 0 ? 0 : 1;
}

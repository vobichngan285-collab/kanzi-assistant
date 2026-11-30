#!/usr/bin/env python3
# Instrument only the actual upstream call sites; abort on source drift.
import pathlib, sys
root=pathlib.Path(sys.argv[1])
def patch(path, edits):
    p=root/path
    s=p.read_text()
    for a,b in edits:
        if s.count(a)!=1:
            raise SystemExit(f"anchor count {s.count(a)}: {path}: {a[:100]}")
        s=s.replace(a,b)
    p.write_text(s)
patch("tools/server/main.cpp", [
    ("int llama_server(int argc, char ** argv);",
     "#include <cstdio>\n#include <unistd.h>\nint llama_server(int argc, char ** argv);"),
    ("    return llama_server(argc, argv);",
     '    std::fprintf(stderr, "QDIAG process_start pid=%d\\n", (int) getpid());\n    std::fflush(stderr);\n    return llama_server(argc, argv);')
])
patch("tools/server/server-common.cpp", [
    ("#include <chrono>", "#include <chrono>\n#include <cstdio>"),
    ("    for (auto & file : files) {\n        auto out = mtmd_helper_bitmap_init_from_buf(mctx, file.data(), file.size(), is_placeholder, init_opt);",
     '    for (auto & file : files) {\n        const auto qdiag_decode_t = std::chrono::steady_clock::now();\n        std::fprintf(stderr, "QDIAG media_decode_begin bytes=%zu placeholder=%d\\n", file.size(), (int) is_placeholder); std::fflush(stderr);\n        auto out = mtmd_helper_bitmap_init_from_buf(mctx, file.data(), file.size(), is_placeholder, init_opt);\n        std::fprintf(stderr, "QDIAG media_decode_end ms=%lld ok=%d\\n", (long long) std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now()-qdiag_decode_t).count(), (int)(out.bitmap != nullptr)); std::fflush(stderr);'),
    ("    int32_t tokenized = mtmd_tokenize(mctx,",
     '    const auto qdiag_token_t = std::chrono::steady_clock::now();\n    std::fprintf(stderr, "QDIAG media_tokenize_begin inputs=%zu\\n", files.size()); std::fflush(stderr);\n    int32_t tokenized = mtmd_tokenize(mctx,'),
    ("    if (tokenized != 0) {\n        throw std::runtime_error(\"Failed to tokenize prompt\");",
     '    std::fprintf(stderr, "QDIAG media_tokenize_end ms=%lld rc=%d\\n", (long long) std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now()-qdiag_token_t).count(), tokenized); std::fflush(stderr);\n    if (tokenized != 0) {\n        throw std::runtime_error("Failed to tokenize prompt");'),
    ("    auto result = server_tokens(chunks, true);",
     '    size_t qdiag_image_tokens = 0, qdiag_text_tokens = 0;\n    for (size_t i = 0; i < mtmd_input_chunks_size(chunks.ptr.get()); ++i) {\n        const auto * ch = mtmd_input_chunks_get(chunks.ptr.get(), i);\n        const size_t n = mtmd_input_chunk_get_n_tokens(ch);\n        if (mtmd_input_chunk_get_type(ch) == MTMD_INPUT_CHUNK_TYPE_IMAGE) qdiag_image_tokens += n;\n        if (mtmd_input_chunk_get_type(ch) == MTMD_INPUT_CHUNK_TYPE_TEXT) qdiag_text_tokens += n;\n    }\n    std::fprintf(stderr, "QDIAG token_counts image=%zu text=%zu\\n", qdiag_image_tokens, qdiag_text_tokens); std::fflush(stderr);\n    auto result = server_tokens(chunks, true);')
])
patch("tools/server/server-context.cpp", [
    ('#include "server-context.h"', '#include "server-context.h"\n#include <cstdio>'),
    ("    res = mtmd_batch_encode(mbatch.get());",
     '    const int64_t qdiag_enc_t = ggml_time_ms();\n    std::fprintf(stderr, "QDIAG vision_encode_begin idx=%zu chunks=%d first_chunk_tokens=%zu\\n", idx, n_added, (size_t) mtmd_input_chunk_get_n_tokens(chunk.get())); std::fflush(stderr);\n    res = mtmd_batch_encode(mbatch.get());\n    std::fprintf(stderr, "QDIAG vision_encode_end ms=%lld rc=%d\\n", (long long)(ggml_time_ms()-qdiag_enc_t), res); std::fflush(stderr);'),
    ("                res = mtmd_helper_decode_image_chunk(",
     '                const int64_t qdiag_llm_t = ggml_time_ms();\n                std::fprintf(stderr, "QDIAG image_llm_prefill_begin idx=%zu tokens=%zu\\n", idx, (size_t) mtmd_input_chunk_get_n_tokens(chunk.get())); std::fflush(stderr);\n                res = mtmd_helper_decode_image_chunk('),
    ('                if (res != 0) {\n                    SLT_ERR(slot, "failed to decode mtmd chunk, idx = %zu, res = %d\\n", idx, res);',
     '                std::fprintf(stderr, "QDIAG image_llm_prefill_end ms=%lld rc=%d\\n", (long long)(ggml_time_ms()-qdiag_llm_t), res); std::fflush(stderr);\n                if (res != 0) {\n                    SLT_ERR(slot, "failed to decode mtmd chunk, idx = %zu, res = %d\\n", idx, res);')
])
print("QDIAG instrumentation applied at exact upstream anchors")

# Runtime guard is executed by the unoptimized binary before the optimized
# binary is ever launched. Linux AArch64 auxv reports features safe for userspace.
patch("tools/server/main.cpp", [
    ("#include <unistd.h>", "#include <unistd.h>\n#include <cstring>\n#include <sys/auxv.h>"),
    ("    std::fprintf(stderr, \"QDIAG process_start pid=%d\\n\", (int) getpid());",
     '    if (argc == 2 && std::strcmp(argv[1], "--qdiag-cpu-probe") == 0) {\n        const unsigned long h = getauxval(AT_HWCAP), h2 = getauxval(AT_HWCAP2);\n        const bool fp = h & (1UL << 0), asimd = h & (1UL << 1), crc = h & (1UL << 7), atomics = h & (1UL << 8), fphp = h & (1UL << 9), asimdhp = h & (1UL << 10), dot = h & (1UL << 20), i8mm = h2 & (1UL << 13);\n        const bool ok = fp && asimd && crc && atomics && fphp && asimdhp && dot && i8mm;\n        std::printf("QDIAG hwcap=%lx hwcap2=%lx fp16=%d dotprod=%d i8mm=%d clk_tck=%ld optimized_ok=%d\\n", h, h2, (int)(fphp && asimdhp), (int)dot, (int)i8mm, sysconf(_SC_CLK_TCK), (int)ok);\n        return 0;\n    }\n    std::fprintf(stderr, "QDIAG process_start pid=%d\\n", (int) getpid());')
])
# Scope graph progress to the vision/media backend compute call. No eval
# callback, graph splitting, node reordering, or compute result changes.
patch("ggml/src/ggml-cpu/ggml-cpu.c", [
    ("static thread_ret_t ggml_graph_compute_thread(void * data) {",
     'static atomic_int qdiag_vision_active = 0;\nvoid qdiag_set_vision_active(int active) { atomic_store_explicit(&qdiag_vision_active, active, memory_order_relaxed); }\n\nstatic thread_ret_t ggml_graph_compute_thread(void * data) {'),
    ("    for (int node_n = 0; node_n < cgraph->n_nodes && atomic_load_explicit(&tp->abort, memory_order_relaxed) != node_n; node_n++) {",
     '    const bool qdiag_trace = state->ith == 0 && atomic_load_explicit(&qdiag_vision_active, memory_order_relaxed);\n    int qdiag_count = 0;\n    if (qdiag_trace) { fprintf(stderr, "QDIAG cpu_graph_begin nodes=%d threads=%d\\n", cgraph->n_nodes, params.nth); fflush(stderr); }\n    for (int node_n = 0; node_n < cgraph->n_nodes && atomic_load_explicit(&tp->abort, memory_order_relaxed) != node_n; node_n++) {'),
    ("        const int n_fused = ggml_cpu_try_fuse_ops(cgraph, node_n, &params, cplan);",
     '        if (qdiag_trace && (qdiag_count++ % 32 == 0)) { fprintf(stderr, "QDIAG cpu_graph_progress node=%d/%d op=%d\\n", node_n, cgraph->n_nodes, (int)node->op); fflush(stderr); }\n        const int n_fused = ggml_cpu_try_fuse_ops(cgraph, node_n, &params, cplan);'),
    ("    ggml_barrier(state->threadpool);\n\n#ifdef GGML_USE_CPU_RISCV64_SPACEMIT\n    ggml_backend_cpu_riscv64_spacemit_clear_numa_thread_affinity_threaded(state->ith);",
     '    ggml_barrier(state->threadpool);\n    if (qdiag_trace) { fprintf(stderr, "QDIAG cpu_graph_end sampled_ops=%d\\n", qdiag_count); fflush(stderr); }\n\n#ifdef GGML_USE_CPU_RISCV64_SPACEMIT\n    ggml_backend_cpu_riscv64_spacemit_clear_numa_thread_affinity_threaded(state->ith);')
])
patch("tools/mtmd/mtmd-subcontext.cpp", [
    ("#include <cstdlib>", '#include <cstdlib>\n#include <cstdio>\nextern "C" void qdiag_set_vision_active(int active);'),
    ("    auto status = ggml_backend_sched_graph_compute(backends.sched.get(), gf);",
     '    std::fprintf(stderr, "QDIAG media_graph_begin threads=%d\\n", params->n_threads); std::fflush(stderr);\n    qdiag_set_vision_active(1);\n    auto status = ggml_backend_sched_graph_compute(backends.sched.get(), gf);\n    qdiag_set_vision_active(0);\n    std::fprintf(stderr, "QDIAG media_graph_end rc=%d\\n", (int)status); std::fflush(stderr);')
])
print("QDIAG graph progress and CPU capability guard applied")

patch("tools/mtmd/mtmd-subcontext.cpp", [
    ("    // set inputs\n    const auto & hparams = model.hparams;",
     '    // QDIAG: inspect assignments after graph allocation, before execution.\n    int cpu_nodes = 0, gpu_nodes = 0, other_nodes = 0, gpu_matmul = 0, cpu_matmul = 0;\n    const int node_count = ggml_graph_n_nodes(gf);\n    for (int i = 0; i < node_count; ++i) {\n        ggml_tensor * node = ggml_graph_node(gf, i);\n        if (node->op == GGML_OP_NONE || !(node->flags & GGML_TENSOR_FLAG_COMPUTE)) continue;\n        ggml_backend_t assigned = ggml_backend_sched_get_tensor_backend(backends.sched.get(), node);\n        if (assigned == backends.backend_cpu) { ++cpu_nodes; if (node->op == GGML_OP_MUL_MAT) ++cpu_matmul; }\n        else if (assigned && assigned == backends.backend) { ++gpu_nodes; if (node->op == GGML_OP_MUL_MAT) ++gpu_matmul; }\n        else ++other_nodes;\n    }\n    std::fprintf(stderr, "QDIAG vision_assignment primary=%s cpu_nodes=%d gpu_nodes=%d other_nodes=%d cpu_matmul=%d gpu_matmul=%d\\n", ggml_backend_name(backends.backend), cpu_nodes, gpu_nodes, other_nodes, cpu_matmul, gpu_matmul); std::fflush(stderr);\n    if (std::getenv("QDIAG_EXPECT_VISION_GPU") && gpu_matmul == 0) { LOG_ERR("QDIAG requested GPU but no GPU vision matmul assigned\\n"); return false; }\n    // set inputs\n    const auto & hparams = model.hparams;')
])
print("QDIAG vision device assignment inspection applied")

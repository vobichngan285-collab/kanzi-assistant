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

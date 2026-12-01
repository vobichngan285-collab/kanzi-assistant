from pathlib import Path
import sys
root=Path(sys.argv[1])
p=root/'cpp/src/libocr.cpp'
s=p.read_text()
def replace(a,b):
 global s
 assert s.count(a)==1, a
 s=s.replace(a,b,1)
replace('#include "libocr.h"', '#include "libocr.h"\n#include <chrono>\n#include <cstdio>')
replace('    eval_tokens(ctx_llama, embd_inp, n_batch, n_past);\n    return true;', '    return eval_tokens(ctx_llama, embd_inp, n_batch, n_past);')
replace('    eval_id(ctx_llama, id, n_past);', '    if (!eval_id(ctx_llama, id, n_past)) return nullptr;')
replace('    eval_string(ctx_llama, system_prompt, params->n_batch, &n_past, true);\n    // got_eval_image_embed(ctx_llama, got_embed, params->n_batch, &n_past);\n    llava_eval_image_embed(ctx_llama, got_embed, params->n_batch, &n_past);\n    eval_string(ctx_llama, user_prompt.c_str(), params->n_batch, &n_past, false);', '''    auto bd_t = std::chrono::steady_clock::now();
    if (!eval_string(ctx_llama, system_prompt, params->n_batch, &n_past, true) ||
        !llava_eval_image_embed(ctx_llama, got_embed, params->n_batch, &n_past) ||
        !eval_string(ctx_llama, user_prompt.c_str(), params->n_batch, &n_past, false)) {
        result->error = strdup("prefill failed");
        llava_image_embed_free(got_embed);
        return result;
    }
    fprintf(stdout,"BD_PREFILL ms=%lld tokens=%d\\n",(long long)std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now()-bd_t).count(),n_past);
    fflush(stdout);
    auto bd_decode = std::chrono::steady_clock::now();
    int bd_tokens=0;''')
replace('        // fprintf(stderr, "token: %s\\n", tmp);', '''        if(!tmp) { result->error=strdup("decode failed"); break; }
        // fprintf(stderr, "token: %s\\n", tmp);''')
replace('        response += tmp;', '''        if (strstr(tmp,"<|im_end|>") || strstr(tmp,"<|im_start|>")) break;
        response += tmp;
        ++bd_tokens;
        fputs("BD_TOKEN ",stdout);
        for (const unsigned char* p=(const unsigned char*)tmp;*p;++p) fprintf(stdout,"%02x",*p);
        fputc('\\n',stdout); fflush(stdout);''')
replace('    result->result = static_cast<char *>(malloc(response.length() + 1));', '''    fprintf(stdout,"BD_DECODE ms=%lld tokens=%d\\n",(long long)std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now()-bd_decode).count(),bd_tokens); fflush(stdout);
    result->result = static_cast<char *>(malloc(response.length() + 1));''')
p.write_text(s)
p=root/'cpp/CMakeLists.txt'
with p.open('a') as f: f.write('\nadd_executable(got_worker runner.cpp)\ntarget_link_libraries(got_worker PRIVATE libocr_static common llava)\ntarget_compile_features(got_worker PRIVATE cxx_std_17)\ntarget_link_options(got_worker PRIVATE "-Wl,-z,max-page-size=16384")\n')

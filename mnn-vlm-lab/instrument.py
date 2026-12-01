from pathlib import Path
import re,sys
root=Path(sys.argv[1])
def patch(name,fn):
    p=root/name; s=p.read_text(); t=fn(s)
    assert t!=s,name
    p.write_text(t)
def once(s,a,b):
    assert s.count(a)==1,(a,s.count(a))
    return s.replace(a,b,1)
decl='extern "C" void bd_phase(int); extern "C" void bd_report(int); extern "C" void bd_kai(int); extern "C" void bd_require(int);\n'
def pipeline(s):
    head=r'''
#include <atomic>
#include <cstdio>
#include <cstring>
#include <unistd.h>
static std::atomic<int> bd_stage{0};
static std::atomic<int> bd_strict{0};
extern "C" void bd_set_strict(int m){bd_strict.store(m,std::memory_order_relaxed);}
static std::atomic<unsigned long long> bd_counts[4][3][2]{};
static std::atomic<unsigned long long> bd_kcounts[4][4]{};
extern "C" void bd_require(int p){
    int m=bd_strict.load(std::memory_order_relaxed);
    if((m>=2&&p==1)||(m==3&&(p==2||p==3))){
        auto n=bd_counts[p][1][1].load();
        if(n==0){fprintf(stderr,"BD_ERROR STRICT_GPU_NO_HEAVY phase=%d mode=%d\n",p,m);fflush(stderr);_exit(5);}
        fprintf(stderr,"BD_STRICT_GPU_PASS phase=%d heavy=%llu\n",p,n);fflush(stderr);
    }
}
extern "C" void bd_phase(int p){bd_stage.store(p,std::memory_order_relaxed);}
extern "C" void bd_reset(){
    for(int p=0;p<4;p++){
        for(int b=0;b<3;b++)for(int k=0;k<2;k++)bd_counts[p][b][k]=0;
        for(int k=0;k<4;k++)bd_kcounts[p][k]=0;
    }
    bd_phase(2);
}
extern "C" void bd_kai(int k){bd_kcounts[bd_stage.load(std::memory_order_relaxed)][k].fetch_add(1,std::memory_order_relaxed);}
static void bd_op(int b,const char* name){
    int p=bd_stage.load(std::memory_order_relaxed);
    int d=b==3?1:(b==0||b==13?0:2);
    bool heavy=name&&(strstr(name,"MatMul")||strstr(name,"Convolution")||strstr(name,"Attention")||strstr(name,"Linear"));
    auto n=bd_counts[p][d][heavy?1:0].fetch_add(1,std::memory_order_relaxed)+1;
    if(p==1&&heavy&&(n==1||n%64==0)){fprintf(stderr,"BD_PROGRESS stage=vision backend_id=%d heavy_completed=%llu\n",b,n);fflush(stderr);}
}
extern "C" void bd_report(int p){
    fprintf(stderr,"BD_ACTUAL phase=%d cpu_other=%llu cpu_heavy=%llu cl_other=%llu cl_heavy=%llu other_ops=%llu other_heavy=%llu kai_dot=%llu kai_i8mm=%llu kai_sme=%llu kai_other=%llu\n",p,
        bd_counts[p][0][0].load(),bd_counts[p][0][1].load(),bd_counts[p][1][0].load(),bd_counts[p][1][1].load(),
        bd_counts[p][2][0].load(),bd_counts[p][2][1].load(),bd_kcounts[p][0].load(),bd_kcounts[p][1].load(),bd_kcounts[p][2].load(),bd_kcounts[p][3].load());
    fflush(stderr);
}
'''
    a='auto code = cmd.execution->onExecute(cmd.workInputs, cmd.workOutputs);'
    assert s.count(a)==3,s.count(a)
    s=s.replace(a,a+'\n            if(code==NO_ERROR) bd_op(int(cmd.execution->backend()->type()),cmd.op ? EnumNameOpType(cmd.op->type()) : "unknown");')
    return head+s
patch('source/core/Pipeline.cpp',pipeline)
def omni(s):
    s=once(s,'Timer _t;\n    std::vector<int> imgIds;','Timer _t;\n    bd_phase(1); fprintf(stderr,"BD_VISION_BEGIN\\n"); fflush(stderr);\n    std::vector<int> imgIds;')
    s=once(s,'mContext->vision_us += _t.durationInUs();','mContext->vision_us += _t.durationInUs();\n    fprintf(stderr,"BD_VISION_END internal_w=%d internal_h=%d image_tokens=%zu vision_us=%lld\\n",mVisionWidth,mVisionHeight,(size_t)std::count(imgIds.begin(),imgIds.end(),mVisionPad),(long long)_t.durationInUs()); fflush(stderr); bd_report(1); bd_require(1); bd_phase(2);')
    return '#include <algorithm>\n#include <cstdio>\n'+decl+s
patch('transformers/llm/engine/src/omni.cpp',omni)
def llm(s):
    a='mContext->prefill_us += _t.durationInUs();'
    start=s.index('std::vector<int> Llm::generate(MNN::Express::VARP')
    i=s.index(a,start)+len(a)
    s=s[:i]+'\n    fprintf(stderr,"BD_PREFILL_END us=%lld\\n",(long long)mContext->prefill_us); fflush(stderr); bd_report(2); bd_require(2); bd_phase(3);'+s[i:]
    return '#include <cstdio>\n'+decl+s
patch('transformers/llm/engine/src/llm.cpp',llm)
def kai(s):
    def hook(m):
        indent,name=m.groups()
        k=0 if 'dotprod' in name else 1 if 'i8mm' in name else 2 if 'sme' in name else 3
        return indent+'bd_kai('+str(k)+');\n'+indent+name+'('
    t,n=re.subn(r'^([ \t]+)(kai_run_(?:i?matmul)_[A-Za-z0-9_]+)\(',hook,s,flags=re.M)
    assert n>0,n
    return decl+t
patch('source/backend/cpu/arm/mnn_kleidiai.cpp',kai)
patch('source/backend/cpu/compute/KleidiAIDenseConvolution.cpp',kai)
def cl(s):
    return '#include <cstdio>\n'+once(s,'mDriverInfo = deviceName + " " + deviceVersion + " " + driverVersion;','mDriverInfo = deviceName + " " + deviceVersion + " " + driverVersion;\n            fprintf(stderr,"BD_CL_DEVICE name=%s version=%s driver=%s\\n",deviceName.c_str(),deviceVersion.c_str(),driverVersion.c_str()); fflush(stderr);')
patch('source/backend/opencl/core/runtime/OpenCLRuntime.cpp',cl)
# In MNN OpenCL the schedule's numThread is a bitmask, not a CPU count.
# Do not combine CPU thread count (6 => HEAVY|WIDE) with BUFFER.
def gpu_policy(s,vision):
    old='config.numThread |= 64;'
    new='config.numThread = mConfig->config_.value("bd_gpu_mode", 65);\n        if(config.numThread != 65 && config.numThread != 80) { fprintf(stderr,"BD_ERROR INVALID_GPU_MODE=%d\\n",config.numThread); fflush(stderr); _exit(5); }\n        fprintf(stderr,"BD_GPU_MODE role='+('vision' if vision else 'llm')+' mask=%d cpu_threads=%d\\n",config.numThread,mConfig->thread_num()); fflush(stderr);'
    return '#include <unistd.h>\n'+once(s,old,new)
def gpu_llm(s):
    s=gpu_policy(s,False)
    # The common hint method previously reused one cache path for both runtimes.
    s=once(s,'    if (backend_type_convert(mConfig->backend_type()) != 0) { // not cpu\n        std::string cacheFilePath = tmpPath.length() != 0 ? tmpPath : ".";\n        rtg->setCache(cacheFilePath + "/mnn_cachefile.bin");\n    }\n','')
    s=once(s,'    setRuntimeHint(mRuntimeManager);','    setRuntimeHint(mRuntimeManager);\n    if(config.type==3) { std::string p=mConfig->tmp_path()+"/llm-opencl.bin"; fprintf(stderr,"BD_CACHE_OPEN role=llm path=%s\\n",p.c_str()); mRuntimeManager->setCache(p); }')
    # RuntimeManager::updateCache is the upstream API for first and resized inference.
    s=once(s,'void Llm::reset() {','void Llm::bdSaveGpuCache(){\n    if(mRuntimeManager && backend_type_convert(mConfig->backend_type())==3) mRuntimeManager->updateCache();\n    if(mProcessorRuntimeManager && mProcessorRuntimeManager!=mRuntimeManager && backend_type_convert(mConfig->backend_type(true))==3) mProcessorRuntimeManager->updateCache();\n}\nvoid Llm::reset() {')
    return s
def gpu_vision(s):
    s=gpu_policy(s,True)
    s=once(s,'        setRuntimeHint(mProcessorRuntimeManager);','        setRuntimeHint(mProcessorRuntimeManager);\n        if(config.type==3) { std::string p=mConfig->tmp_path()+"/vision-opencl.bin"; fprintf(stderr,"BD_CACHE_OPEN role=vision path=%s\\n",p.c_str()); mProcessorRuntimeManager->setCache(p); }')
    s=once(s,'    auto outputs = mVisionModule->onForward(moduleInputs);','    fprintf(stderr,"BD_VISION_FORWARD_BEGIN\\n"); fflush(stderr);\n    auto outputs = mVisionModule->onForward(moduleInputs);\n    fprintf(stderr,"BD_VISION_FORWARD_RETURN\\n"); fflush(stderr);')
    return s
patch('transformers/llm/engine/src/llm.cpp',gpu_llm)
patch('transformers/llm/engine/src/omni.cpp',gpu_vision)
patch('transformers/llm/engine/include/llm/llm.hpp',lambda s:once(s,'    void reset();','    void reset();\n    void bdSaveGpuCache();'))
def cl_compile(s):
    old='    cl_int ret = program->build({*mFirstGPUDevicePtr}, buildOptionsStr.c_str());'
    return '#include <chrono>\n'+once(s,old,'    auto bd_start=std::chrono::steady_clock::now();\n    fprintf(stderr,"BD_CL_BUILD_BEGIN\\n"); fflush(stderr);\n'+old+'\n    fprintf(stderr,"BD_CL_BUILD_END ms=%lld rc=%d\\n",(long long)std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now()-bd_start).count(),ret); fflush(stderr);')
patch('source/backend/opencl/core/runtime/OpenCLRuntime.cpp',cl_compile)
def resize_trace(s):
    a='auto code = iter.execution->onResize(iter.workInputs, iter.workOutputs);'
    b='auto bd_t=std::chrono::steady_clock::now();\n                '+a+'\n                auto bd_ms=std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now()-bd_t).count();\n                if(bd_ms>=100 && bd_strict.load()>=2) { fprintf(stderr,"BD_RESIZE_SLOW backend=%d ms=%lld\\n",int(iter.execution->backend()->type()),(long long)bd_ms); fflush(stderr); }'
    return '#include <chrono>\n'+once(s,a,b)
patch('source/core/Pipeline.cpp',resize_trace)
def correctness_sampler(s):
    a='    buildPipeline();\n}'
    b='    buildPipeline();\n    fprintf(stderr,"BD_SAMPLER_ACTUAL type=%s select=%s steps=%zu repetition_penalty=%.5g temperature=%.5g topK=%d topP=%.5g\\n",mConfig.type.c_str(),mConfig.select_type.c_str(),mPipeline.size(),mConfig.repetition_penalty,mConfig.temperature,mConfig.topK,mConfig.topP); fflush(stderr);\n}'
    s=once(s,a,b)
    a='    SamplerState state = createState(logits);'
    b=a+'\n    const size_t bd_index=mContext->output_tokens.size();\n    const bool bd_trace=bd_index<32;\n    int bd_best=-1,bd_second=-1;float bd_max=-INFINITY,bd_next=-INFINITY,bd_min=INFINITY;size_t bd_bad=0;\n    if(bd_trace){for(size_t j=0;j<state.logits.size();++j){float v=state.logits[j];if(!std::isfinite(v)){++bd_bad;continue;}if(v<bd_min)bd_min=v;if(v>bd_max){bd_next=bd_max;bd_second=bd_best;bd_max=v;bd_best=int(j);}else if(v>bd_next){bd_next=v;bd_second=int(j);}}}'
    s=once(s,a,b)
    a='    return state.selected_token;'
    b='    if(bd_trace){size_t same=0;for(auto it=mContext->output_tokens.rbegin();it!=mContext->output_tokens.rend()&&*it==state.selected_token;++it)++same;fprintf(stderr,"BD_SAMPLE index=%zu vocab=%d nonfinite=%zu raw_min=%.8g raw_top1=%d:%.8g raw_top2=%d:%.8g selected=%d previous_same=%zu\\n",bd_index,state.vocab_size,bd_bad,bd_min,bd_best,bd_max,bd_second,bd_next,state.selected_token,same);fflush(stderr);}\n'+a
    return '#include <cmath>\n#include <cstdio>\n'+once(s,a,b)
patch('transformers/llm/engine/src/sampler.cpp',correctness_sampler)
def correctness_input(s):
    a='    mContext->history_tokens.insert(mContext->history_tokens.end(), input_ids.begin(), input_ids.end()); // push to history_ids_'
    b='    { unsigned long long hash=1469598103934665603ULL; for(int id:input_ids){hash^=(unsigned)id;hash*=1099511628211ULL;} fprintf(stderr,"BD_INPUT_IDS count=%zu hash=%016llx ids=",input_ids.size(),hash); for(size_t k=0;k<input_ids.size()&&k<4096;++k)fprintf(stderr,"%s%d",k?",":"",input_ids[k]);fprintf(stderr,"\\n");fflush(stderr); }\n'+a
    return once(s,a,b)
patch('transformers/llm/engine/src/llm.cpp',correctness_input)
def structured(s):
    a='std::vector<int> Omni::tokenizer_encode(const std::string& prompt) {'
    b='bool Llm::bdStructuredPrefill(const std::string& file,int w,int h,const std::string& instruction,std::ostream* out){\n#if defined(LLM_SUPPORT_VISION) && defined(MNN_IMGCODECS)\n    MNN::Express::ExecutorScope scope(mExecutor);\n    auto image=MNN::CV::imread(file);\n    if(image==nullptr)return false;\n    MultimodalPrompt p;\n    p.prompt_template="<img>bd_image_0</img>"+instruction;\n    p.images.emplace("bd_image_0",PromptImagePart{image,w,h});\n    fprintf(stderr,"BD_STRUCTURED_IMAGE w=%d h=%d images=%zu\\n",w,h,p.images.size());fflush(stderr);\n    response(p,out,"<eop>",0);\n    return true;\n#else\n    return false;\n#endif\n}\n'+a
    return once(s,a,b)
patch('transformers/llm/engine/src/omni.cpp',structured)
patch('transformers/llm/engine/include/llm/llm.hpp',lambda s:once(s,'    void bdSaveGpuCache();','    void bdSaveGpuCache();\n    bool bdStructuredPrefill(const std::string& file,int w,int h,const std::string& instruction,std::ostream* out);'))
print("BD exact upstream instrumentation anchors passed")

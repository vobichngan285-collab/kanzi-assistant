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
print("BD exact upstream instrumentation anchors passed")

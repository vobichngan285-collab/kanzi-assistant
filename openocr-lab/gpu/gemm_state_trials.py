"""Targeted replay-only ConvBufExecution path-state repair on pinned MNN.
7 trace-only control; 8 guard; 9 clear kernels; 10 reset stale GEMM state;
11 per-execution shape-dependent selection plus cleanup; 12 same as 11, lighter tracing.
No normal execution policy change. Original precision, queues and resource reuse retained.
"""
from pathlib import Path
root=Path("mnn-src/source/backend/opencl/execution/buffer")
def once(s,a,b):
    assert s.count(a)==1,(a,s.count(a))
    return s.replace(a,b,1)
p=root/"ConvBufExecution.hpp"
s=p.read_text()
s=once(s,"    int mAlignM = 1;","    int mAlignM = 1;\n    int mReplayGemmLevel = 0;\n    bool mReplayConv1x1Local = false;")
p.write_text(s)
p=root/"ConvBufExecution.cpp"
s=p.read_text()
s='#include <cstdio>\nextern "C" int ocr_resource_mode();\nextern "C" void ocr_queue_trace(const char*,const char*,const void*,const void*,long long,int);\n'+s
a=s.index("ErrorCode ConvBufExecution::onResize(")
b=s.index("ErrorCode ConvBufExecution::onExecute(",a)
r=s[a:b]
# For modes 11/12 keep shape-dependent decisions on Execution, not shared weight resource.
r=r.replace("mResource->mConvGemmOptLevel","gemmLevel").replace("mResource->mConv1x1Local","local1x1")
r=once(r,"    mKernel.resize(1);",'''    const int trial=ocr_resource_mode();
    const bool perExecution=trial==11||trial==12;
    int& gemmLevel=perExecution?mReplayGemmLevel:mResource->mConvGemmOptLevel;
    bool& local1x1=perExecution?mReplayConv1x1Local:mResource->mConv1x1Local;
    const int oldLevel=gemmLevel;
    if(perExecution){
        // Same eligibility as the constructor; keep its already packed weights/alignment.
        gemmLevel=mResource->mConv1x1Opt&&mResource->mInputChannel>32&&mResource->mOutputChannel>64?1:0;
        local1x1=false;
    }
    mKernel.resize(1);''')
r=once(r,"    if (gemmLevel == 1) {",'''    if(trial>=7){
        const int M=batch*height*width;
        char phase[192];
        std::snprintf(phase,sizeof(phase),"mode=%d_old=%d_new=%d_M=%d_N=%d_K=%d_pre=%d_post=%d",trial,oldLevel,gemmLevel,M,outChannel,inputChannels,mPreKernel?1:0,mPostKernel?1:0);
        if(gemmLevel==1||oldLevel==1||mPreKernel||mPostKernel)
            ocr_queue_trace("conv_gemm_resize",phase,this,nullptr,gemmLevel,0);
    }
    if(trial>=9&&gemmLevel!=1&&(mPreKernel||mPostKernel)){
        ocr_queue_trace("conv_gemm_cleanup",trial==9?"kernels_only":"full_stale_state",this,nullptr,trial,0);
        mPreKernel.reset();
        mPostKernel.reset();
        if(trial>=10){
            mStrassenComputor.reset();
            // These scratch tensors already had onReleaseBuffer called by the GEMM resize path.
            mConvGemmInpTensor.reset();
            mConvGemmOutTensor.reset();
            mPreGlobalWorkSize={1,1,1};mPreLocalWorkSize={1,1,1,1};
            mPostGlobalWorkSize={1,1,1};mPostLocalWorkSize={1,1,1,1};
        }
    }
    if (gemmLevel == 1) {''')
e=s[b:]
# Restrict rewrites to ConvBufExecution::onExecute only (other classes must stay unchanged).
end=e.index("\n}",e.index("    return NO_ERROR;",e.index("#endif",e.index("if (mPostKernel) {",e.index("#else",e.index("#ifdef ENABLE_OPENCL_TIME_PROFILER"))))))+2 if False else e.index("\n}",e.index('MNN_PRINT("end ConvExecution onExecute !'))
exe,tail=e[:end+2],e[end+2:]
exe=exe.replace("mResource->mConvGemmOptLevel","gemmLevel").replace("mResource->mConv1x1Local","local1x1")
anchor="ErrorCode ConvBufExecution::onExecute(const std::vector<Tensor *> &inputs, const std::vector<Tensor *> &outputs) {"
exe=once(exe,anchor,anchor+'''
    const int trial=ocr_resource_mode();
    const bool perExecution=trial==11||trial==12;
    const int gemmLevel=perExecution?mReplayGemmLevel:mResource->mConvGemmOptLevel;
    const bool local1x1=perExecution?mReplayConv1x1Local:mResource->mConv1x1Local;
    const bool guard=trial==8||trial>=10;
    if(trial>=7&&gemmLevel!=1&&(mPreKernel||mPostKernel))
        ocr_queue_trace("conv_gemm_stale_execute",guard?"blocked":"unguarded",this,nullptr,trial,0);
''')
assert exe.count("if (mPreKernel) {")==2
assert exe.count("if (mPostKernel) {")==2
exe=exe.replace("if (mPreKernel) {","if (mPreKernel && (!guard || gemmLevel==1)) {")
exe=exe.replace("if (mPostKernel) {","if (mPostKernel && (!guard || gemmLevel==1)) {")
s=s[:a]+r+exe+tail
p.write_text(s)
print("CONV_GEMM_STATE_REPLAY_PATCH_APPLIED")

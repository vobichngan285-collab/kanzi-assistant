"""Production-path transplant of v0.2.18 native-mode-12 GEMM state repair.
No diagnostic wrappers, policy switches, readbacks, profiling or extra synchronization.
Pinned MNN c35f14f3ab5cb65094863b9a0e888370b027a670.
"""
from pathlib import Path
root=Path("mnn-src/source/backend/opencl/execution/buffer")
def once(s,a,b):
    assert s.count(a)==1,(a,s.count(a))
    return s.replace(a,b,1)
p=root/"ConvBufExecution.hpp"
s=p.read_text()
s=once(s,"    int mAlignM = 1;","    int mAlignM = 1;\n    int mShapeGemmLevel = 0;\n    bool mShapeConv1x1Local = false;")
p.write_text(s)
p=root/"ConvBufExecution.cpp"
s=p.read_text()
a=s.index("ErrorCode ConvBufExecution::onResize(")
b=s.index("ErrorCode ConvBufExecution::onExecute(",a)
r=s[a:b]
r=r.replace("mResource->mConvGemmOptLevel","mShapeGemmLevel").replace("mResource->mConv1x1Local","mShapeConv1x1Local")
r=once(r,"    mKernel.resize(1);",'''    // Re-evaluate the original constructor eligibility on every resize.
    // Do not mutate shared weight-resource state when a small shape disables GEMM.
    mShapeGemmLevel=mResource->mConv1x1Opt&&mResource->mInputChannel>32&&mResource->mOutputChannel>64?1:0;
    mShapeConv1x1Local=false;
    mKernel.resize(1);''')
r=once(r,"    if (mShapeGemmLevel == 1) {",'''    if(mShapeGemmLevel!=1&&(mPreKernel||mPostKernel)){
        // Old kernels retain old tensor arguments/work sizes after path changes.
        mPreKernel.reset();
        mPostKernel.reset();
        mStrassenComputor.reset();
        // Scratch tensors already had onReleaseBuffer called in the GEMM resize path.
        mConvGemmInpTensor.reset();
        mConvGemmOutTensor.reset();
        mPreGlobalWorkSize={1,1,1};mPreLocalWorkSize={1,1,1,1};
        mPostGlobalWorkSize={1,1,1};mPostLocalWorkSize={1,1,1,1};
    }
    if (mShapeGemmLevel == 1) {''')
end=s.index("\n}",s.index('MNN_PRINT("end ConvExecution onExecute !',b))+2
exe=s[b:end]
exe=exe.replace("mResource->mConvGemmOptLevel","mShapeGemmLevel").replace("mResource->mConv1x1Local","mShapeConv1x1Local")
assert exe.count("if (mPreKernel) {")==2
assert exe.count("if (mPostKernel) {")==2
exe=exe.replace("if (mPreKernel) {","if (mPreKernel && mShapeGemmLevel==1) {")
exe=exe.replace("if (mPostKernel) {","if (mPostKernel && mShapeGemmLevel==1) {")
assert "mResource->mConvGemmOptLevel" not in r+exe
assert "mResource->mConv1x1Local" not in r+exe
s=s[:a]+r+exe+s[end:]
p.write_text(s)
print("CONV_GEMM_SHAPE_STATE_REPAIR_APPLIED_NO_DIAGNOSTIC_SYNC")

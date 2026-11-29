"""G925 fresh Kernel object experiment, with original two queues.
Preserve compiled Program cache, max work group metadata and tuning cache.
Keep all currently live kernels, do not rebuild sessions, no inference fallback.
"""
from pathlib import Path
import json
patches=json.loads("{\"source/backend/opencl/core/runtime/OpenCLRuntime.hpp\":[[\"KernelWrap(std::shared_ptr<cl::Kernel> k, KernelPool* recycle) : mKernel(k), mRecycle(recycle) {\",\"KernelWrap(std::shared_ptr<cl::Kernel> k, KernelPool* recycle, bool allowRecycle = true) : mRecycle(recycle), mKernel(k), mAllowRecycle(allowRecycle) {\"],[\"if (nullptr != mRecycle) {\\n            mRecycle->recycle.push(mKernel);\",\"if (mAllowRecycle && nullptr != mRecycle) {\\n            mRecycle->recycle.push(mKernel);\"],[\"    std::shared_ptr<cl::Kernel> mKernel;\\n};\",\"    std::shared_ptr<cl::Kernel> mKernel;\\n    bool mAllowRecycle;\\n};\"]],\"source/backend/opencl/core/runtime/OpenCLRuntime.cpp\":[[\"namespace MNN {\",\"#include <sstream>\\nnamespace {\\nthread_local unsigned ocr_kernel_created=0,ocr_kernel_reused=0,ocr_program_hits=0,ocr_program_misses=0;\\nthread_local int ocr_no_recycle=0,ocr_dual_queue=0;\\nthread_local std::string ocr_kernel_serial;\\n}\\nextern \\\"C\\\" __attribute__((visibility(\\\"default\\\"))) void ocr_kernel_reset(){\\n    ocr_kernel_created=ocr_kernel_reused=ocr_program_hits=ocr_program_misses=0;\\n}\\nextern \\\"C\\\" __attribute__((visibility(\\\"default\\\"))) const char* ocr_kernel_get(){\\n    std::ostringstream o;o<<\\\"g925_no_kernel_recycle=\\\"<<ocr_no_recycle\\n      <<\\\" dual_opencl_queue=\\\"<<ocr_dual_queue\\n      <<\\\" kernel_created=\\\"<<ocr_kernel_created<<\\\" kernel_reused=\\\"<<ocr_kernel_reused\\n      <<\\\" program_cache_hits=\\\"<<ocr_program_hits<<\\\" program_cache_misses=\\\"<<ocr_program_misses;\\n    ocr_kernel_serial=o.str();return ocr_kernel_serial.c_str();\\n}\\nnamespace MNN {\"],[\"    if (buildProgramInter != mBuildProgramMap.end()) {\\n        program = buildProgramInter->second.program;\\n    } else {\",\"    if (buildProgramInter != mBuildProgramMap.end()) {\\n        ++ocr_program_hits;\\n        program = buildProgramInter->second.program;\\n    } else {\\n        ++ocr_program_misses;\"],[\"    if (kiter->second.recycle.empty()) {\",\"    // Only disable recycled cl::Kernel handles on the tested G925.\\n    // Retain Program, tuning and max-work-group-size caches, and live KernelWraps.\\n    const bool noRecycle = mDeviceName.find(\\\"Mali-G925\\\") != std::string::npos;\\n    ocr_no_recycle = noRecycle ? 1 : 0;\\n    ocr_dual_queue = mCommandQueuePtr && mCommandQueueTuning &&\\n                     mCommandQueuePtr.get() != mCommandQueueTuning.get() ? 1 : 0;\\n    if (noRecycle || kiter->second.recycle.empty()) {\"],[\"        if (firstCreate) {\\n            kernel->getWorkGroupInfo\",\"        ++ocr_kernel_created;\\n        if (firstCreate) {\\n            kernel->getWorkGroupInfo\"],[\"        kernel = kiter->second.recycle.front();\",\"        ++ocr_kernel_reused;\\n        kernel = kiter->second.recycle.front();\"],[\"    std::shared_ptr<KernelWrap> kw(new KernelWrap(kernel, &kiter->second));\",\"    std::shared_ptr<KernelWrap> kw(new KernelWrap(kernel, &kiter->second, !noRecycle));\"]]}")
for name, pairs in patches.items():
    p=Path("mnn-src")/name
    s=p.read_text()
    for old,new in pairs:
        assert s.count(old)==1,(name,old,s.count(old))
        s=s.replace(old,new)
    p.write_text(s)
# Ensure queue construction and resize transitions are original, no single-queue patch.
s=(Path("mnn-src")/"source/backend/opencl/core/runtime/OpenCLRuntime.cpp").read_text()
assert 'mCommandQueueTuning = std::make_shared<cl::CommandQueue>(*mContext, *mFirstGPUDevicePtr, CL_QUEUE_PROFILING_ENABLE, &res);' in s
assert 'mCurrentCommandQueue = mCommandQueueTuning.get();' in s
assert 'mCurrentCommandQueue = mCommandQueuePtr.get();' in s
assert 'ocrSingleQueue' not in s
print("G925_FRESH_KERNEL_PATCH_APPLIED_ORIGINAL_DUAL_QUEUES")

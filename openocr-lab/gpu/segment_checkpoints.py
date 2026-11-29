"""Replay-only command-level checkpoint experiment on pinned MNN.
No changes to queue construction, ownership, shape planning, kernels or normal execution.
"""
from pathlib import Path
root=Path("mnn-src/source")
p=root/"backend/opencl/core/runtime/OpenCLWrapper.cpp"
s=p.read_text()
def once(s,a,b):
    assert s.count(a)==1,(a,s.count(a))
    return s.replace(a,b,1)
anchor="thread_local bool ocr_read_sync=false;"
s=once(s,anchor,anchor+'''
thread_local int ocr_segment_every=0, ocr_segment_count=0, ocr_segment_rc=0;
thread_local cl_command_queue ocr_segment_queue=nullptr;
''')
anchor='extern "C" __attribute__((visibility("default"))) void ocr_queue_read_sync(int enabled){ocr_read_sync=enabled!=0;}'
s=once(s,anchor,anchor+'''
extern "C" __attribute__((visibility("default"))) void ocr_segment_begin(int every){
    ocr_segment_every=every;ocr_segment_count=0;ocr_segment_rc=0;ocr_segment_queue=nullptr;
}
extern "C" __attribute__((visibility("default"))) int ocr_segment_enabled(){return ocr_segment_every>0;}
extern "C" __attribute__((visibility("default"))) int ocr_segment_status(){return ocr_segment_rc;}
extern "C" __attribute__((visibility("default"))) void ocr_segment_end(){ocr_segment_every=0;ocr_segment_queue=nullptr;}
''')
anchor='extern "C" __attribute__((visibility("default"))) void ocr_queue_set_path(const char* path){'
# Define checkpoint function after the existing durable trace function, before namespace MNN.
anchor2='namespace MNN {\nbool OpenCLSymbols::LoadOpenCLLibrary() {'
s=once(s,anchor2,'''
extern "C" __attribute__((visibility("default"))) int ocr_segment_checkpoint(const char* label,int force){
    if(!ocr_segment_every)return 0;
    if(ocr_segment_rc)return ocr_segment_rc;
    if(!force && (++ocr_segment_count%ocr_segment_every)!=0)return 0;
    if(!ocr_segment_queue){
        ocr_queue_trace("segment_no_queue",label,nullptr,nullptr,ocr_segment_count,0);
        return 0;
    }
    ocr_queue_trace("segment_finish_begin",label,ocr_segment_queue,nullptr,ocr_segment_count,0);
    ocr_segment_rc=clFinish(ocr_segment_queue);
    ocr_queue_trace("segment_finish_end",label,ocr_segment_queue,nullptr,ocr_segment_count,ocr_segment_rc);
    return ocr_segment_rc;
}
'''+anchor2)
# The actual queue is taken from the vendor API calls, not the C++ wrapper address.
for name in ("clEnqueueNDRangeKernel","clEnqueueWriteBuffer"):
    anchor='    ocr_queue_trace("'+name+'","after",command_queue,'
    a=s.index(anchor)
    b=s.index("\n    return rc;",a)
    old=s[a:b]
    s=once(s,old,old+'''
    if(ocr_segment_every){
        ocr_segment_queue=command_queue;
        if(rc!=CL_SUCCESS && !ocr_segment_rc)ocr_segment_rc=rc;
    }''')
p.write_text(s)
p=root/"core/Pipeline.cpp"
s=p.read_text()
s='extern "C" int ocr_segment_enabled();\nextern "C" int ocr_segment_checkpoint(const char*,int);\n'+s
anchor="            auto code = cmd.execution->onExecute(cmd.workInputs, cmd.workOutputs);\n            if (NO_ERROR != code) {"
s=once(s,anchor,'''            auto code = cmd.execution->onExecute(cmd.workInputs, cmd.workOutputs);
            if (ocr_segment_enabled() && int(cmd.execution->backend()->type())==3) {
                std::string tag = std::string(cmd.op?EnumNameOpType(cmd.op->type()):"unknown")+"|"+(info.op&&info.op->name()?info.op->name()->c_str():"unnamed")+"|cmd="+std::to_string(cmdIndex);
                // One checkpoint per selected ordinary command; no tensor readbacks.
                // On error skip _exitExecute to avoid touching the poisoned runtime.
                if (ocr_segment_checkpoint(tag.c_str(),0)!=0) return NOT_SUPPORT;
            }
            if (NO_ERROR != code) {''')
p.write_text(s)
print("SEGMENT_CHECKPOINT_PATCH_APPLIED_ORDINARY_PIPELINE_REPLAY_SCOPE_ONLY")

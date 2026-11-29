"""Experimental readback barrier, only during explicitly scoped replay output copies.
Original two queues and their switching remain untouched.
"""
from pathlib import Path
p=Path("mnn-src/source/backend/opencl/core/runtime/OpenCLWrapper.cpp")
s=p.read_text()
def once(a,b):
    global s
    assert s.count(a)==1,(a,s.count(a))
    s=s.replace(a,b,1)
once("thread_local unsigned long long queue_trace_seq=0;",
     "thread_local unsigned long long queue_trace_seq=0;\nthread_local bool ocr_read_sync=false;")
once('extern "C" __attribute__((visibility("default"))) void ocr_queue_set_path(const char* path){',
     'extern "C" __attribute__((visibility("default"))) void ocr_queue_read_sync(int enabled){ocr_read_sync=enabled!=0;}\nextern "C" __attribute__((visibility("default"))) void ocr_queue_set_path(const char* path){')
needle='    ocr_queue_trace("clEnqueueReadBuffer","before",command_queue,buffer,(long long)size,0);'
once(needle,'''    if(ocr_read_sync){
        ocr_queue_trace("pre_read_finish","before",command_queue,buffer,(long long)size,0);
        auto sync_rc=clFinish(command_queue);
        ocr_queue_trace("pre_read_finish","after",command_queue,buffer,(long long)size,sync_rc);
        if(sync_rc!=CL_SUCCESS)return sync_rc;
    }
'''+needle)
p.write_text(s)
print("READBACK_SYNC_PATCH_APPLIED_REPLAY_ONLY_DUAL_QUEUES")

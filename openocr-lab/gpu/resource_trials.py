"""Independent replay-only resource experiments. Pinned MNN source; no normal path policy changes."""
from pathlib import Path
root=Path("mnn-src/source/backend/opencl/core")
def once(s,a,b):
    assert s.count(a)==1,(a,s.count(a))
    return s.replace(a,b,1)
decl='extern "C" int ocr_resource_mode();\nextern "C" void ocr_queue_trace(const char*,const char*,const void*,const void*,long long,int);\n'
p=root/"runtime/OpenCLWrapper.cpp"
s=p.read_text()
s='#include <map>\n#include <cstring>\n#include <cstdio>\n'+s
anchor='namespace MNN {\nbool OpenCLSymbols::LoadOpenCLLibrary() {'
s=once(s,anchor,'''
// Track observed app-owned references, not driver's internal references.
struct OcrMemRecord { size_t bytes; unsigned long long generation; int refs; };
struct OcrArgRecord { cl_mem mem; unsigned long long generation; };
static thread_local int ocr_resource_trial=0;
static thread_local unsigned long long ocr_generation=0;
static thread_local std::map<cl_mem,OcrMemRecord> ocr_buffers;
static thread_local std::map<cl_kernel,std::map<cl_uint,OcrArgRecord>> ocr_bindings;
extern "C" __attribute__((visibility("default"))) int ocr_resource_mode(){return ocr_resource_trial;}
extern "C" __attribute__((visibility("default"))) void ocr_resource_set(int n){
    ocr_resource_trial=n;
    ocr_buffers.clear();ocr_bindings.clear();ocr_generation=0;
}
static bool ocr_mem_trace(){return ocr_resource_trial>=6&&ocr_resource_trial<=11;}
static void ocr_check_args(cl_command_queue q,cl_kernel k,cl_uint dim,const size_t* g,const size_t* l){
    if(ocr_resource_trial<7||ocr_resource_trial>11)return;
    char label[192];
    std::snprintf(label,sizeof(label),"dim=%u_g=%zu,%zu,%zu_l=%zu,%zu,%zu",dim,g&&dim>0?g[0]:0,g&&dim>1?g[1]:0,g&&dim>2?g[2]:0,l&&dim>0?l[0]:0,l&&dim>1?l[1]:0,l&&dim>2?l[2]:0);
    ocr_queue_trace("kernel_grid",label,q,k,dim,0);
    auto it=ocr_bindings.find(k);
    if(it==ocr_bindings.end())return;
    for(auto& pair:it->second){
        auto& arg=pair.second;
        auto b=ocr_buffers.find(arg.mem);
        char field[128];
        std::snprintf(field,sizeof(field),"arg=%u_gen=%llu",pair.first,arg.generation);
        if(b==ocr_buffers.end()||b->second.generation!=arg.generation||b->second.refs<=0){
            // A released app reference is evidence, not proof that the object is invalid.
            ocr_queue_trace("arg_reference_unconfirmed",field,k,arg.mem,b==ocr_buffers.end()?0:b->second.refs,0);
        }else{
            size_t actual=0;
            auto rc=clGetMemObjectInfo(arg.mem,CL_MEM_SIZE,sizeof(actual),&actual,nullptr);
            ocr_queue_trace("arg_capacity",field,k,arg.mem,(long long)actual,rc);
            if(rc==CL_SUCCESS&&actual!=b->second.bytes)
                ocr_queue_trace("arg_capacity_mismatch",field,k,arg.mem,(long long)b->second.bytes,0);
        }
    }
}
'''+anchor)
s=once(s,'    return func(context, flags, size, host_ptr, errcode_ret);','''    auto mem=func(context, flags, size, host_ptr, errcode_ret);
    if(ocr_mem_trace()){
        int rc=errcode_ret?*errcode_ret:(mem?CL_SUCCESS:CL_MEM_OBJECT_ALLOCATION_FAILURE);
        if(mem&&rc==CL_SUCCESS)ocr_buffers[mem]={size,++ocr_generation,1};
        ocr_queue_trace("mem_create","after",context,mem,(long long)size,rc);
    }
    return mem;''')
s=once(s,'    return func(kernel, arg_index, arg_size, arg_value);','''    auto rc=func(kernel, arg_index, arg_size, arg_value);
    if(ocr_resource_trial>=7&&ocr_resource_trial<=11){
        unsigned long long bits=0;
        if(arg_value&&arg_size<=sizeof(bits))std::memcpy(&bits,arg_value,arg_size);
        char label[128];
        std::snprintf(label,sizeof(label),"idx=%u_bytes=%zu_bits=%llx",arg_index,arg_size,bits);
        ocr_queue_trace("kernel_arg",label,kernel,nullptr,(long long)arg_size,rc);
        if(rc==CL_SUCCESS){
            auto& args=ocr_bindings[kernel];args.erase(arg_index);
            if(arg_value&&arg_size==sizeof(cl_mem)){
                cl_mem mem=nullptr;std::memcpy(&mem,arg_value,sizeof(mem));
                auto b=ocr_buffers.find(mem);
                if(b!=ocr_buffers.end()){
                    args[arg_index]={mem,b->second.generation};
                    ocr_queue_trace("kernel_arg_buffer",label,kernel,mem,(long long)b->second.bytes,rc);
                }
            }
        }
    }
    return rc;''')
s=once(s,'    return func(program, kernelName, errcode_ret);','''    auto kernel=func(program, kernelName, errcode_ret);
    if(ocr_resource_trial>=7&&ocr_resource_trial<=11&&kernel){
        ocr_bindings.erase(kernel);
        ocr_queue_trace("kernel_create",kernelName,program,kernel,0,errcode_ret?*errcode_ret:0);
    }
    return kernel;''')
for name,delta in (("clRetainMemObject",1),("clReleaseMemObject",-1)):
    a=s.index("cl_int CL_API_CALL "+name+"(")
    b=s.index("\n}",a)
    part=s[a:b]
    part=once(part,"    return func(memobj);",'''    auto rc=func(memobj);
    if(ocr_mem_trace()){
        auto it=ocr_buffers.find(memobj);
        if(rc==CL_SUCCESS&&it!=ocr_buffers.end())it->second.refs+=DELTA;
        ocr_queue_trace("NAME","after",nullptr,memobj,it==ocr_buffers.end()?-999:it->second.refs,rc);
    }
    return rc;'''.replace("DELTA",str(delta)).replace("NAME",name))
    s=s[:a]+part+s[b:]
anchor='    ocr_queue_trace("clEnqueueNDRangeKernel","before",command_queue,kernel,'
assert s.count(anchor)==1
s=s.replace(anchor,'    ocr_check_args(command_queue,kernel,work_dim,global_work_size,local_work_size);\n'+anchor,1)
p.write_text(s)
p=root/"BufferPool.cpp"
s=p.read_text()
s=decl+s
s=once(s,'std::shared_ptr<OpenCLBufferNode> BufferExecutionPool::alloc(size_t size, bool separate) {\n    if (!separate) {','''std::shared_ptr<OpenCLBufferNode> BufferExecutionPool::alloc(size_t size, bool separate) {
    int mode=ocr_resource_mode();
    if(mode==2){separate=true;ocr_queue_trace("exec_pool_policy","fresh",this,nullptr,size,0);}
    if (!separate) {''')
s=once(s,'        } else if(mFreeList.size() != 0){','''        } else if(mFreeList.size() != 0&&mode!=4){''')
s=once(s,'            node.get()->buffer.reset(new cl::Buffer(mContext, mFlag, size, NULL, &ret));','''            if(mode)ocr_queue_trace("exec_pool_replace","before",node.get(),node->buffer->get(),size,0);
            node.get()->buffer.reset(new cl::Buffer(mContext, mFlag, size, NULL, &ret));
            if(mode)ocr_queue_trace("exec_pool_replace","after",node.get(),node->buffer->get(),size,ret);''')
s=once(s,'            auto buffer = iter->second->buffer.get();\n            mFreeList.erase(iter);','''            auto buffer = iter->second->buffer.get();
            if((ocr_resource_mode()>=6&&ocr_resource_mode()<=11))ocr_queue_trace("pool_reuse","ordinary",this,buffer->get(),size,0);
            mFreeList.erase(iter);''')
s=once(s,'            auto node = iter->second;\n            mFreeList.erase(iter);','''            auto node = iter->second;
            if(mode>=6&&mode<=11)ocr_queue_trace("pool_reuse","execution",node.get(),node->buffer->get(),size,0);
            mFreeList.erase(iter);''')
s=once(s,'    mAllBuffer.insert(std::make_pair(node->buffer.get(), node));','''    if((ocr_resource_mode()>=6&&ocr_resource_mode()<=11))ocr_queue_trace("pool_new","ordinary",this,node->buffer->get(),size,0);
    mAllBuffer.insert(std::make_pair(node->buffer.get(), node));''')
s=once(s,'    mAllBuffer.insert(node);','''    if((mode>=6&&mode<=11)||mode==2||mode==4)ocr_queue_trace("pool_new","execution",node.get(),node->buffer->get(),size,0);
    mAllBuffer.insert(node);''')
s=once(s,'void BufferPool::recycle(cl::Buffer* buffer, bool release) {','''void BufferPool::recycle(cl::Buffer* buffer, bool release) {
    if((ocr_resource_mode()>=6&&ocr_resource_mode()<=11))ocr_queue_trace("pool_recycle","ordinary",this,buffer,release,0);''')
s=once(s,'void BufferExecutionPool::recycle(std::shared_ptr<OpenCLBufferNode> node, bool release) {','''void BufferExecutionPool::recycle(std::shared_ptr<OpenCLBufferNode> node, bool release) {
    if((ocr_resource_mode()>=6&&ocr_resource_mode()<=11))ocr_queue_trace("pool_recycle","execution",this,node.get(),release,0);''')
for name in ("BufferPool","BufferExecutionPool"):
    a="void "+name+"::clear() {"
    s=once(s,a,a+'\n    if((ocr_resource_mode()>=6&&ocr_resource_mode()<=11))ocr_queue_trace("pool_clear","'+name+'",this,nullptr,mTotalSize,0);')
p.write_text(s)
p=root/"OpenCLBackend.cpp"
s=decl+s if False else p.read_text()
s=decl+s
s=once(s,'        if (storageType == DYNAMIC) {\n            auto buffer = mBufferPool->alloc(size*typeSize);','''        if (storageType == DYNAMIC) {
            bool fresh=ocr_resource_mode()==1;
            if(fresh)ocr_queue_trace("dynamic_pool_policy","fresh",this,nativeTensor,(long long)(size*typeSize),0);
            auto buffer = mBufferPool->alloc(size*typeSize,fresh);''')
s=once(s,'    if (nullptr != mHostBuffer.second && length <= mHostBuffer.first && memType != MNN_MEMORY_AHARDWAREBUFFER) {','''    bool fresh=ocr_resource_mode()==3&&length>0&&memType!=MNN_MEMORY_AHARDWAREBUFFER;
    if(fresh)ocr_queue_trace("host_staging_policy","fresh",this,nullptr,length,0);
    if (!fresh && nullptr != mHostBuffer.second && length <= mHostBuffer.first && memType != MNN_MEMORY_AHARDWAREBUFFER) {''')
s=once(s,'void OpenCLBackend::onResizeBegin() {','''void OpenCLBackend::onResizeBegin() {
    if(ocr_resource_mode()==5){
        auto& exact=mOpenCLRuntime->tunedLwsMap();
        auto& nearby=mOpenCLRuntime->getTuneLwsMap();
        ocr_queue_trace("lws_cache_clear","resize",this,nullptr,exact.size()+nearby.size(),0);
        exact.clear();nearby.clear();
    }''')
p.write_text(s)
print("RESOURCE_TRIALS_PATCH_APPLIED_REPLAY_ONLY")

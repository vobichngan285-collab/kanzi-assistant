#include "llm/llm.hpp"
#include <cstdio>
#include <iostream>
#include <sstream>
#include <streambuf>
#include <string>
#include <memory>
#include <chrono>
#include <unistd.h>
#include <sys/auxv.h>
#ifdef BD_JNI_WORKER
#include <jni.h>
#include <dlfcn.h>
#include <cstdint>
#include <vector>
#endif
using namespace MNN::Transformer;
extern "C" void bd_phase(int);
extern "C" void bd_reset();
extern "C" void bd_report(int);
extern "C" void bd_set_strict(int);
extern "C" void bd_require(int);
#ifdef BD_JNI_WORKER
static bool cl_probe(){
    dlerror();
    void* lib=dlopen("libOpenCL.so",RTLD_NOW|RTLD_LOCAL);
    if(!lib){const char* err=dlerror();fprintf(stderr,"BD_ERROR CL_DLOPEN %s\n",err?err:"unknown");return false;}
    using Platforms=int(*)(unsigned,void**,unsigned*);
    using Devices=int(*)(void*,uint64_t,unsigned,void**,unsigned*);
    auto platforms=reinterpret_cast<Platforms>(dlsym(lib,"clGetPlatformIDs"));
    auto devices=reinterpret_cast<Devices>(dlsym(lib,"clGetDeviceIDs"));
    if(!platforms||!devices){fprintf(stderr,"BD_ERROR CL_SYMBOLS missing\n");return false;}
    unsigned n=0;int rc=platforms(0,nullptr,&n);
    fprintf(stderr,"BD_CL_PROBE platform_rc=%d platforms=%u\n",rc,n);
    if(rc||n==0||n>64){fprintf(stderr,"BD_ERROR CL_PLATFORM unavailable\n");return false;}
    std::vector<void*> ids(n);
    if(platforms(n,ids.data(),nullptr)!=0){fprintf(stderr,"BD_ERROR CL_PLATFORM_LIST unavailable\n");return false;}
    for(unsigned i=0;i<n;i++){
        unsigned count=0;int ret=devices(ids[i],4,0,nullptr,&count);
        fprintf(stderr,"BD_CL_PROBE platform=%u gpu_rc=%d gpu_devices=%u\n",i,ret,count);
        if(ret==0&&count>0){fflush(stderr);return true;}
    }
    fprintf(stderr,"BD_ERROR CL_GPU unavailable\n");return false;
}
#endif
static long long ms(){return std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now().time_since_epoch()).count();}
class Stream: public std::streambuf {
    std::streamsize xsputn(const char* s,std::streamsize n) override {
        if(n<=0)return n;
        static const char hex[]="0123456789abcdef";
        std::string line; line.reserve(n*2+6);line="BOUT ";
        for(std::streamsize i=0;i<n;i++){unsigned char c=s[i];line+=hex[c>>4];line+=hex[c&15];}
        line+='\n';fwrite(line.data(),1,line.size(),stdout);fflush(stdout);return n;
    }
    int overflow(int c) override {if(c==traits_type::eof())return traits_type::not_eof(c);char b=char(c);xsputn(&b,1);return c;}
};
static int run_main(int argc,char** argv,int strict){
    setvbuf(stdout,nullptr,_IOLBF,0);setvbuf(stderr,nullptr,_IOLBF,0);
    if(argc!=2)return 2;
    printf("BD_START pid=%d hwcap=%lx hwcap2=%lx\n",getpid(),getauxval(AT_HWCAP),getauxval(AT_HWCAP2));
    bd_set_strict(strict);
#ifdef BD_JNI_WORKER
    if(strict>=2&&!cl_probe()){fflush(stderr);return 5;}
#endif
    bd_phase(0);auto t=ms();
    std::unique_ptr<Llm,void(*)(Llm*)> llm(Llm::createLLM(argv[1]),Llm::destroy);
    if(!llm||!llm->load()){puts("BD_LOAD_FAIL");return 3;}
    printf("BD_READY load_ms=%lld\n",ms()-t);bd_report(0);
    std::string line;
    while(std::getline(std::cin,line)){
        if(line=="QUIT")break;
        std::istringstream in(line);std::string cmd,file;int w=0,h=0,limit=0;in>>cmd>>w>>h>>limit>>file;
        if(cmd!="RUN"||w<32||h<32||limit<1||file.empty()){puts("BD_ERROR invalid_request");continue;}
        llm->reset();bd_reset();auto start=ms();
        printf("BD_RUN requested_w=%d requested_h=%d limit=%d\n",w,h,limit);
        std::string prompt="<img><hw>"+std::to_string(h)+","+std::to_string(w)+"</hw>"+file+"</img>按从上到下的正常阅读顺序逐字转录图片中的文字和数字，不要分析，不要补充，不要编造。若没有文字，只输出无文字。";
        Stream stream;std::ostream out(&stream);
        llm->response(prompt,&out,"",limit);out.flush();
        auto c=llm->getContext();
        bd_report(1);bd_report(2);bd_report(3);bd_require(3);
        printf("BD_METRICS vision_us=%lld prefill_us=%lld decode_us=%lld sample_us=%lld prompt_tokens=%d output_tokens=%d pixels_mp=%.6f status=%d native_total_ms=%lld\n",(long long)c->vision_us,(long long)c->prefill_us,(long long)c->decode_us,(long long)c->sample_us,c->prompt_len,c->gen_seq_len,c->pixels_mp,int(c->status),ms()-start);
        if(strict>=2){auto cacheStart=ms();puts("BD_CACHE_SAVE_BEGIN");llm->bdSaveGpuCache();printf("BD_CACHE_SAVE_END ms=%lld\n",ms()-cacheStart);}
        puts("BD_END");
        if(c->status==LlmStatus::INTERNAL_ERROR||c->status==LlmStatus::TIMEOUT)return 4;
    }
    return 0;
}

#ifndef BD_JNI_WORKER
int main(int argc,char** argv){return run_main(argc,argv,0);}
#else
extern "C" JNIEXPORT jint JNICALL Java_com_vobich_bluestar_mnnvlmlab_GpuService_nativeRun(
    JNIEnv* env,jclass,jstring config,jint mode,jint inputFd,jint outputFd){
    if(dup2(inputFd,STDIN_FILENO)<0||dup2(outputFd,STDOUT_FILENO)<0||dup2(outputFd,STDERR_FILENO)<0)return 7;
    const char* path=env->GetStringUTFChars(config,nullptr);
    if(!path){fprintf(stderr,"BD_ERROR JNI_CONFIG\n");return 7;}
    std::string value(path);env->ReleaseStringUTFChars(config,path);
    auto slash=value.rfind('/');
    if(slash==std::string::npos||chdir(value.substr(0,slash).c_str())!=0){fprintf(stderr,"BD_ERROR JNI_CWD\n");return 7;}
    std::cin.clear();
    char name[]="mnnvlm_worker";
    char* args[]={name,&value[0],nullptr};
    int rc=run_main(2,args,mode);
    fprintf(stderr,"BD_WORKER_EXIT code=%d\n",rc);fflush(stderr);fflush(stdout);
    return rc;
}
#endif

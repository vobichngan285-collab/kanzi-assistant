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
using namespace MNN::Transformer;
extern "C" void bd_phase(int);
extern "C" void bd_reset();
extern "C" void bd_report(int);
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
int main(int argc,char** argv){
    setvbuf(stdout,nullptr,_IOLBF,0);setvbuf(stderr,nullptr,_IOLBF,0);
    if(argc!=2)return 2;
    printf("BD_START pid=%d hwcap=%lx hwcap2=%lx\n",getpid(),getauxval(AT_HWCAP),getauxval(AT_HWCAP2));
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
        bd_report(1);bd_report(2);bd_report(3);
        printf("BD_METRICS vision_us=%lld prefill_us=%lld decode_us=%lld sample_us=%lld prompt_tokens=%d output_tokens=%d pixels_mp=%.6f status=%d native_total_ms=%lld\n",(long long)c->vision_us,(long long)c->prefill_us,(long long)c->decode_us,(long long)c->sample_us,c->prompt_len,c->gen_seq_len,c->pixels_mp,int(c->status),ms()-start);
        puts("BD_END");
        if(c->status==LlmStatus::INTERNAL_ERROR||c->status==LlmStatus::TIMEOUT)return 4;
    }
    return 0;
}

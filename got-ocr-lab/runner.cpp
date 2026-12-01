#include "libocr.h"
#include <iostream>
#include <fstream>
#include <vector>
#include <string>
#include <cstdio>
#include <chrono>
int main(int argc,char**argv) {
 if(argc!=3) return 2;
 std::string threads=argv[2];
 std::vector<std::string> args={"got","-m",argv[1],"-t",threads,"-tb",threads,"-ngl","0","-c","2048","-n","1024"};
 std::vector<char*> av; for(auto &s:args) av.push_back(s.data());
 auto t=std::chrono::steady_clock::now();
 void *ctx=ocr_init(av.size(),av.data());
 if(!ctx){ std::cout<<"BD_ERROR load"<<std::endl;return 3; }
 std::cout<<"BD_READY load_ms="<<std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now()-t).count()<<" decoder=cpu gpu_layers_requested=0"<<std::endl;
 std::string path;
 while(std::getline(std::cin,path)) {
  if(path=="QUIT")break;
  std::ifstream f(path,std::ios::binary);std::vector<float> x(256*1024);
  if(!f.read(reinterpret_cast<char*>(x.data()),x.size()*sizeof(float))||f.peek()!=EOF){std::cout<<"BD_ERROR invalid_embedding"<<std::endl;continue;}
  auto* r=ocr_run(ctx,x.data(),256,GOT_OCR_TYPE);
  if(!r||r->error){std::cout<<"BD_ERROR decode"<<std::endl;if(r)ocr_free_result(r);break;}
  ocr_free_result(r); std::cout<<"BD_DONE"<<std::endl;
 }
 ocr_free(ctx);return 0;
}

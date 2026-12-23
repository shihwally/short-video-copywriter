#include "translate.h"
#include <cstdint>
#include <cstdio>
#include <fcntl.h>
#include <io.h>
static void quiet(ggml_log_level level,const char* msg,void*) {
    if(level>=GGML_LOG_LEVEL_ERROR)fputs(msg,stderr);
}
int main() {
    _setmode(_fileno(stdin),_O_BINARY);
    _setmode(_fileno(stdout),_O_BINARY);
    llama_log_set(quiet,nullptr);
    llama_backend_init();
    auto cfg=llama_model_default_params();
    cfg.n_gpu_layers=0;cfg.use_mmap=true;
    auto model=llama_model_load_from_file("madlad.gguf",cfg);
    if(!model)return 2;
    uint32_t n;
    while(fread(&n,sizeof(n),1,stdin)==1 && n>0 && n<=65536){
        std::string prompt(n,'\0');
        if(fread(prompt.data(),1,n,stdin)!=n)break;
        std::string result;
        try{result=wenan::translate(model,prompt,6,[](){});}
        catch(const std::exception& e){fprintf(stderr,"mt %s\n",e.what());}
        n=static_cast<uint32_t>(result.size());
        if(fwrite(&n,sizeof(n),1,stdout)!=1 || (n&&fwrite(result.data(),1,n,stdout)!=n))break;
        fflush(stdout);
    }
    llama_model_free(model);llama_backend_free();return 0;
}

// UTF-8 byte arrays preserve emoji and CJK supplementary-plane text across JNI.
#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <atomic>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <vector>
#include <cstdint>
#include "llama.h"
#include "translate.h"
#include "mtmd.h"
#include "mtmd-helper.h"

namespace {
using std::string;
using std::vector;
using std::runtime_error;

template<class T, void(*Free)(T*)> using Handle = std::unique_ptr<T,decltype(Free)>;
std::mutex lock;
std::atomic_bool stopped{false};
std::atomic_int generated{0};
Handle<llama_model,llama_model_free> model(nullptr,llama_model_free);
Handle<mtmd_context,mtmd_free> eye(nullptr,mtmd_free);
string cached;
void log_message(ggml_log_level level, const char* msg, void*) {
    if (level == GGML_LOG_LEVEL_ERROR) __android_log_write(ANDROID_LOG_ERROR, "WenanInference", msg);
}
bool aborting(void*) { return stopped.load(); }
void init() {
    static std::once_flag first;
    std::call_once(first, [] {
        llama_log_set(log_message,nullptr);
        mtmd_log_set(log_message,nullptr);
        llama_backend_init();
    });
}
string read(JNIEnv* env,jbyteArray arr) {
    if(!arr) return {};
    string result(env->GetArrayLength(arr), '\0');
    if(!result.empty())env->GetByteArrayRegion(arr,0,result.size(),reinterpret_cast<jbyte*>(result.data()));
    return result;
}
jbyteArray bytes(JNIEnv* env,const string& str) {
    auto out=env->NewByteArray(str.size());
    if(out)env->SetByteArrayRegion(out,0,str.size(),reinterpret_cast<const jbyte*>(str.data()));
    return out;
}
void check() { if(stopped.load())throw runtime_error("cancelled"); }
void load(const string &path,const string &vision,bool use_image,int n) {
    if (!model || path!=cached) {
        eye.reset();model.reset();
        llama_model_params params=llama_model_default_params();
        params.n_gpu_layers=0;params.use_mmap=true;params.use_mlock=false;
        params.progress_callback=[](float,void*){return !stopped.load();};
        model.reset(llama_model_load_from_file(path.c_str(),params));
        check();
        if (!model)throw runtime_error("weights");
        cached=path;
    }
    if (use_image && !eye) {
        auto params=mtmd_context_params_default();
        params.use_gpu=false;params.print_timings=false;params.n_threads=n;
        params.warmup=false;
        params.image_max_tokens=768;
        eye.reset(mtmd_init_from_file(vision.c_str(),model.get(),params));
        if(!eye)throw runtime_error("projector");
    }
}
string plain(string value) {
    for(const string& marker : {string("<|"),string(mtmd_default_marker())}) {
        size_t pos=0;
        while((pos=value.find(marker,pos))!=string::npos) { value.replace(pos,1,"＜");pos+=3; }
    }
    return value;
}
void decode(llama_context* ctx,llama_token* ids,int count,llama_pos pos) {
    auto b=llama_batch_get_one(ids,count);
    vector<llama_pos> idx(count);
    for(int k=0;k<count;++k)idx[k]=pos+k;
    b.pos=idx.data();
    int r=llama_decode(ctx,b);check();
    if(r!=0)throw runtime_error("decode");
}
string generate(const string& file,const string& proj,const string& sys,const string& user,
                const string& jpg,int max_tokens,float temp,int threads,int limit) {
    init();check();
    threads=std::clamp(threads,1,6);
    max_tokens=std::clamp(max_tokens,8,4096);
    const bool visual=!jpg.empty();
    load(file,proj,visual,threads);
    check();
    if (llama_model_has_encoder(model.get()) && !visual) {
        return wenan::translate(model.get(), user,threads,check);
    }
    const llama_vocab *vocab=llama_model_get_vocab(model.get());
    string prompt="<|im_start|>system\n"+plain(sys)+"<|im_end|>\n<|im_start|>user\n";
    if(visual)prompt+=string(mtmd_default_marker())+"\n";
    prompt+=plain(user)+"<|im_end|>\n<|im_start|>assistant\n";
    const int step=256;
    int prompt_tokens;
    vector<llama_token> ids;
    Handle<mtmd_input_chunks,mtmd_input_chunks_free> chunks(nullptr,mtmd_input_chunks_free);
    if(visual) {
        Handle<mtmd_bitmap,mtmd_bitmap_free> image(mtmd_helper_bitmap_init_from_buf(eye.get(),
            reinterpret_cast<const unsigned char*>(jpg.data()), jpg.size()),mtmd_bitmap_free);
        if(!image)throw runtime_error("image");
        chunks.reset(mtmd_input_chunks_init());
        auto *bitmap=static_cast<const mtmd_bitmap*>(image.get());
        mtmd_input_text text{prompt.c_str(),true,true};
        if(mtmd_tokenize(eye.get(),chunks.get(),&text,&bitmap,1)!=0)throw runtime_error("image_tokens");
        prompt_tokens=static_cast<int>(mtmd_helper_get_n_tokens(chunks.get()));
    } else {
        ids.resize(prompt.size()+32);
        int n=llama_tokenize(vocab,prompt.c_str(),prompt.size(),ids.data(),ids.size(),true,true);
        if(n<=0)throw runtime_error("tokenize");
        ids.resize(n);prompt_tokens=n;
    }
    int context_limit=std::clamp(limit,1024,16384);
    if(prompt_tokens<=0||prompt_tokens+32>context_limit)throw runtime_error("context");
    max_tokens=std::min(max_tokens,context_limit-prompt_tokens-8);
    llama_context_params cfg=llama_context_default_params();
    cfg.n_ctx=std::min(context_limit,std::max(1024,((prompt_tokens+max_tokens+263)/256)*256));
    cfg.n_batch=step;cfg.n_ubatch=step;
    cfg.n_threads=threads;cfg.n_threads_batch=threads;cfg.n_seq_max=1;
    cfg.no_perf=true;cfg.offload_kqv=false;
    Handle<llama_context,llama_free> ctx(llama_init_from_model(model.get(),cfg),llama_free);
    if(!ctx)throw runtime_error("memory");
    llama_set_abort_callback(ctx.get(),aborting,nullptr);
    llama_pos pos=0;
    if(visual){
        int rc=mtmd_helper_eval_chunks(eye.get(),ctx.get(),chunks.get(),0,0,step,true,&pos);
        check();
        if(rc!=0)throw runtime_error("encode");
        chunks.reset();
    }else{
        while(pos<prompt_tokens){
            check();int n=std::min(step,prompt_tokens-pos);
            decode(ctx.get(),ids.data()+pos,n,pos);
            pos+=n;
        }
    }
    Handle<llama_sampler,llama_sampler_free> sampler(
        llama_sampler_chain_init(llama_sampler_chain_default_params()),llama_sampler_free);
    auto add=[&](llama_sampler *s){ llama_sampler_chain_add(sampler.get(),s); };
    add(llama_sampler_init_penalties(512,1.12f,0.0f,0.0f));
    if(temp<=.021f) add(llama_sampler_init_greedy());
    else{
        add(llama_sampler_init_top_k(40));add(llama_sampler_init_top_p(.92f,1));
        add(llama_sampler_init_temp(temp));add(llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }
    string answer;
    vector<char> piece(512);
    for(int i=0;i<max_tokens;++i){
        check();
        auto tok=llama_sampler_sample(sampler.get(),ctx.get(),-1);
        if(llama_vocab_is_eog(vocab,tok))return answer;
        int n=llama_token_to_piece(vocab,tok,piece.data(),piece.size(),0,false);
        if(n<0){
            piece.resize(-n);
            n=llama_token_to_piece(vocab,tok,piece.data(),piece.size(),0,false);
        }
        if(n<0)throw runtime_error("token");
        answer.append(piece.data(),n);
        generated.store(i+1);
        decode(ctx.get(),&tok,1,pos++);
    }
    throw runtime_error("truncated");
}
}
extern "C" JNIEXPORT jbyteArray JNICALL
Java_studio_youguang_wenan_OnDeviceModel_predict(JNIEnv *env,jclass,jbyteArray path,jbyteArray vision,
    jbyteArray system,jbyteArray prompt,jbyteArray jpg,jint budget,jfloat temperature,jint threads,jint context) {
    std::lock_guard<std::mutex> guard(lock);
    stopped=false;generated=0;
    try{
        string result=generate(read(env,path),read(env,vision),read(env,system),read(env,prompt),
                               read(env,jpg),budget,temperature,threads,context);
        return bytes(env,result);
    }catch(const std::bad_alloc&){
        env->ThrowNew(env->FindClass("java/lang/IllegalStateException"),"memory");
    }catch(const std::exception& ex){
        env->ThrowNew(env->FindClass("java/lang/IllegalStateException"),ex.what());
    }catch(...){
        env->ThrowNew(env->FindClass("java/lang/IllegalStateException"),"model");
    }
    return nullptr;
}
extern "C" JNIEXPORT jint JNICALL
Java_studio_youguang_wenan_OnDeviceModel_count(JNIEnv *,jclass){return generated.load();}
extern "C" JNIEXPORT void JNICALL
Java_studio_youguang_wenan_OnDeviceModel_abort(JNIEnv *,jclass){stopped=true;}
extern "C" JNIEXPORT void JNICALL
Java_studio_youguang_wenan_OnDeviceModel_release(JNIEnv *,jclass){
    std::lock_guard<std::mutex> guard(lock);
    eye.reset();model.reset();cached.clear();
}

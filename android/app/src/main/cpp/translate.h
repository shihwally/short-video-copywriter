#pragma once
#include "llama.h"
#include <algorithm>
#include <memory>
#include <string>
#include <vector>
#include <stdexcept>

// T5 needs a separate encoder pass, then the decoder start token, with no chat template.
namespace wenan {
template<class Check>
std::string translate(llama_model* model, const std::string &input, int threads, Check check) {
    using std::runtime_error;
    if(!model || !llama_model_has_encoder(model)||!llama_model_has_decoder(model))throw runtime_error("weights");
    auto vocab=llama_model_get_vocab(model);
    int count=-llama_tokenize(vocab,input.data(),static_cast<int32_t>(input.size()),nullptr,0,true,true);
    if(count<=0||count>496)throw runtime_error("context");
    std::vector<llama_token> ids(count);
    if(llama_tokenize(vocab,input.data(),static_cast<int32_t>(input.size()),ids.data(),count,true,true)!=count)throw runtime_error("tokens");
    auto params=llama_context_default_params();
    params.n_ctx=512;params.n_batch=512;params.n_ubatch=512;
    params.n_threads=threads;params.n_threads_batch=threads;
    params.flash_attn_type=LLAMA_FLASH_ATTN_TYPE_DISABLED;params.no_perf=true;
    params.n_seq_max=1;
    using Context=std::unique_ptr<llama_context,decltype(&llama_free)>;
    Context ctx(llama_init_from_model(model,params),llama_free);
    if(!ctx)throw runtime_error("memory");
    check();
    if(llama_encode(ctx.get(),llama_batch_get_one(ids.data(),count))!=0)throw runtime_error("encode");
    auto tok=llama_model_decoder_start_token(model);
    if(tok==LLAMA_TOKEN_NULL)tok=llama_vocab_bos(vocab);
    if(tok==LLAMA_TOKEN_NULL)throw runtime_error("token");
    using Sampler=std::unique_ptr<llama_sampler,decltype(&llama_sampler_free)>;
    Sampler sampler(llama_sampler_init_greedy(),llama_sampler_free);
    std::string answer;
    std::vector<char> piece(512);
    const int budget=std::min(504,std::max(48,count*5+24));
    for(int step=0;step<budget;step++){
        check();
        if(llama_decode(ctx.get(),llama_batch_get_one(&tok,1))!=0)throw runtime_error("decode");
        tok=llama_sampler_sample(sampler.get(),ctx.get(),-1);
        if(llama_vocab_is_eog(vocab,tok)){
            if(answer.empty())throw runtime_error("empty");
            return answer;
        }
        int n=llama_token_to_piece(vocab,tok,piece.data(),static_cast<int32_t>(piece.size()),0,false);
        if(n<0){
            if(n<-32768)throw runtime_error("token");
            piece.resize(-n);
            n=llama_token_to_piece(vocab,tok,piece.data(),static_cast<int32_t>(piece.size()),0,false);
        }
        if(n<0)throw runtime_error("token");
        answer.append(piece.data(),n);
        if(answer.size()>65536)throw runtime_error("truncated");
    }
    throw runtime_error("truncated");
}
}

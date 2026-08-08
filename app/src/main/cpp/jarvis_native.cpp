#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <string>
#include <vector>
#include <cstring>
#include "llama.h"

#define TAG "JARVIS_NATIVE"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)

struct State {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    llama_sampler * sampler = nullptr;
    std::atomic<bool> stop{false};
};

static void cleanup(State * s) {
    if (!s) return;
    if (s->sampler) llama_sampler_free(s->sampler);
    if (s->ctx) llama_free(s->ctx);
    if (s->model) llama_model_free(s->model);
    delete s;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_jarvis_app_ai_LocalAIProvider_nativeInitModel(JNIEnv * env, jobject, jstring path, jint contextSize, jint threads) {
    const char * p = env->GetStringUTFChars(path, nullptr);
    if (!p) return 0;
    llama_backend_init();

    auto * s = new State();
    llama_model_params mp = llama_model_default_params();
    mp.load_mode = LLAMA_LOAD_MODE_MMAP; // mmap the weights, don't mlock (matches old use_mmap=true/use_mlock=false)
    mp.check_tensors = true;
    s->model = llama_model_load_from_file(p, mp);
    env->ReleaseStringUTFChars(path, p);
    if (!s->model) { LOGE("GGUF model load failed"); cleanup(s); return 0; }

    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = (uint32_t)contextSize;
    cp.n_batch = 256;
    cp.n_ubatch = 128;
    cp.n_threads = threads;
    cp.n_threads_batch = threads;
    s->ctx = llama_init_from_model(s->model, cp);
    if (!s->ctx) { LOGE("Context init failed"); cleanup(s); return 0; }

    auto sp = llama_sampler_chain_default_params();
    s->sampler = llama_sampler_chain_init(sp);
    llama_sampler_chain_add(s->sampler, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(s->sampler, llama_sampler_init_top_p(0.95f, 1));
    llama_sampler_chain_add(s->sampler, llama_sampler_init_temp(0.7f));
    llama_sampler_chain_add(s->sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    LOGI("JARVIS model initialized");
    return reinterpret_cast<jlong>(s);
}

extern "C" JNIEXPORT void JNICALL
Java_com_jarvis_app_ai_LocalAIProvider_nativeFree(JNIEnv *, jobject, jlong ptr) {
    cleanup(reinterpret_cast<State *>(ptr));
}

extern "C" JNIEXPORT void JNICALL
Java_com_jarvis_app_ai_LocalAIProvider_nativeStop(JNIEnv *, jobject, jlong ptr) {
    auto * s = reinterpret_cast<State *>(ptr);
    if (s) s->stop.store(true);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_jarvis_app_ai_LocalAIProvider_nativeGenerateToken(JNIEnv * env, jobject, jlong ptr, jstring prompt, jobject callback) {
    auto * s = reinterpret_cast<State *>(ptr);
    if (!s || !s->ctx || !s->model || !callback) return JNI_FALSE;
    s->stop.store(false);

    const char * text = env->GetStringUTFChars(prompt, nullptr);
    if (!text) return JNI_FALSE;
    const auto * vocab = llama_model_get_vocab(s->model);
    int32_t needed = llama_tokenize(vocab, text, (int32_t)strlen(text), nullptr, 0, true, false);
    if (needed <= 0) { env->ReleaseStringUTFChars(prompt, text); return JNI_FALSE; }
    std::vector<llama_token> tokens((size_t)needed);
    int32_t n = llama_tokenize(vocab, text, (int32_t)strlen(text), tokens.data(), needed, true, false);
    env->ReleaseStringUTFChars(prompt, text);
    if (n < 0) return JNI_FALSE;

    llama_batch batch = llama_batch_get_one(tokens.data(), n);
    if (llama_decode(s->ctx, batch) != 0) { LOGE("Prompt decode failed"); return JNI_FALSE; }
    llama_sampler_reset(s->sampler);

    jclass cls = env->GetObjectClass(callback);
    jmethodID mid = env->GetMethodID(cls, "onTokenGenerated", "(Ljava/lang/String;)V");
    if (!mid) { env->DeleteLocalRef(cls); return JNI_FALSE; }

    for (int i = 0; i < 256 && !s->stop.load(); ++i) {
        llama_token id = llama_sampler_sample(s->sampler, s->ctx, -1);
        if (llama_vocab_is_eog(vocab, id)) break;
        llama_sampler_accept(s->sampler, id);

        char buf[512];
        int32_t len = llama_token_to_piece(vocab, id, buf, sizeof(buf), 0, false);
        if (len > 0) {
            jstring piece = env->NewStringUTF(std::string(buf, buf + len).c_str());
            env->CallVoidMethod(callback, mid, piece);
            env->DeleteLocalRef(piece);
        }

        llama_token next = id;
        llama_batch nextBatch = llama_batch_get_one(&next, 1);
        if (llama_decode(s->ctx, nextBatch) != 0) break;
    }
    env->DeleteLocalRef(cls);
    return JNI_TRUE;
}

#include <jni.h>
#include <string>
#include <sstream>
#include "whisper.h"

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_localvoice_whisper_WhisperContext_nativeInit(JNIEnv *env, jobject, jstring path) {
    const char *p = env->GetStringUTFChars(path, nullptr);
    whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false;
    cp.flash_attn = true;
    whisper_context *ctx = whisper_init_from_file_with_params(p, cp);
    env->ReleaseStringUTFChars(path, p);
    return reinterpret_cast<jlong>(ctx);
}

JNIEXPORT void JNICALL
Java_com_localvoice_whisper_WhisperContext_nativeFree(JNIEnv *, jobject, jlong h) {
    if (h) whisper_free(reinterpret_cast<whisper_context *>(h));
}

// Returns lines "t0_ms|t1_ms|text\n"
JNIEXPORT jstring JNICALL
Java_com_localvoice_whisper_WhisperContext_nativeTranscribe(JNIEnv *env, jobject, jlong h,
                                                            jfloatArray audio, jint threads,
                                                            jstring lang, jstring prompt) {
    auto *ctx = reinterpret_cast<whisper_context *>(h);
    jfloat *data = env->GetFloatArrayElements(audio, nullptr);
    jsize n = env->GetArrayLength(audio);
    const char *l = env->GetStringUTFChars(lang, nullptr);
    const char *pr = env->GetStringUTFChars(prompt, nullptr);

    whisper_full_params wp = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    wp.print_realtime = wp.print_progress = wp.print_timestamps = wp.print_special = false;
    wp.translate = false;
    wp.language = l;
    wp.n_threads = threads;
    wp.no_context = true;          // no hidden state between calls; context is passed explicitly below
    // Text of the previous chunk(s) as a prompt: keeps names/spelling consistent across 30 s chunks.
    wp.initial_prompt = (pr && pr[0]) ? pr : nullptr;
    wp.carry_initial_prompt = false;
    wp.suppress_blank = true;
    wp.no_speech_thold = 0.6f;
    wp.temperature_inc = 0.0f;   // no slow re-decode fallbacks
    wp.greedy.best_of = 1;
    wp.single_segment = false;
    wp.token_timestamps = false;

    std::ostringstream out;
    if (whisper_full(ctx, wp, data, n) == 0) {
        int segs = whisper_full_n_segments(ctx);
        for (int i = 0; i < segs; i++) {
            out << whisper_full_get_segment_t0(ctx, i) * 10 << '|'
                << whisper_full_get_segment_t1(ctx, i) * 10 << '|'
                << whisper_full_get_segment_text(ctx, i) << '\n';
        }
    }
    env->ReleaseStringUTFChars(lang, l);
    env->ReleaseStringUTFChars(prompt, pr);
    env->ReleaseFloatArrayElements(audio, data, JNI_ABORT);
    return env->NewStringUTF(out.str().c_str());
}
}

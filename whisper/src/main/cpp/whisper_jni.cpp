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
                                                            jstring lang) {
    auto *ctx = reinterpret_cast<whisper_context *>(h);
    jfloat *data = env->GetFloatArrayElements(audio, nullptr);
    jsize n = env->GetArrayLength(audio);
    const char *l = env->GetStringUTFChars(lang, nullptr);

    whisper_full_params wp = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    wp.print_realtime = wp.print_progress = wp.print_timestamps = wp.print_special = false;
    wp.translate = false;
    wp.language = l;
    wp.n_threads = threads;
    wp.no_context = true;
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
    env->ReleaseFloatArrayElements(audio, data, JNI_ABORT);
    return env->NewStringUTF(out.str().c_str());
}
}

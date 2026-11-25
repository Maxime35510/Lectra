// JNI bridge between Lectra (Kotlin) and whisper.cpp.
//
// Security: this layer receives only a local model path and PCM samples. It
// performs no network access and logs nothing (no paths, no transcript text).

#include <jni.h>

#include <atomic>
#include <string>

#include "whisper.h"

namespace {

struct LectraWhisper {
    whisper_context * ctx = nullptr;
    std::atomic<bool> abort{false};
};

struct CallState {
    JNIEnv * env;
    jobject callback;
    jmethodID on_progress;
    jmethodID on_segment;
    LectraWhisper * handle;
};

LectraWhisper * from_handle(jlong handle) {
    return reinterpret_cast<LectraWhisper *>(handle);
}

std::string to_string(JNIEnv * env, jstring value) {
    if (value == nullptr) return {};
    const char * chars = env->GetStringUTFChars(value, nullptr);
    std::string result = chars != nullptr ? chars : "";
    if (chars != nullptr) env->ReleaseStringUTFChars(value, chars);
    return result;
}

// Invalid UTF-8 (a token split inside a multi-byte character) would make
// NewStringUTF abort the VM, so such bytes are replaced before crossing JNI.
std::string sanitize_utf8(const char * text) {
    std::string out;
    const auto * s = reinterpret_cast<const unsigned char *>(text);
    while (*s != 0) {
        unsigned char c = *s;
        int extra = c < 0x80 ? 0 : (c >> 5) == 0x6 ? 1 : (c >> 4) == 0xE ? 2 : (c >> 3) == 0x1E ? 3 : -1;
        bool valid = extra >= 0;
        for (int i = 1; valid && i <= extra; ++i) valid = (s[i] & 0xC0) == 0x80;
        if (valid && extra < 3) {
            out.append(reinterpret_cast<const char *>(s), static_cast<size_t>(extra + 1));
            s += extra + 1;
        } else if (valid) {
            // 4-byte sequences are not "modified UTF-8"; use U+FFFD instead.
            out.append("\xEF\xBF\xBD");
            s += 4;
        } else {
            out.append("\xEF\xBF\xBD");
            s += 1;
        }
    }
    return out;
}

void on_progress(whisper_context *, whisper_state *, int progress, void * user_data) {
    auto * state = static_cast<CallState *>(user_data);
    state->env->CallVoidMethod(state->callback, state->on_progress, static_cast<jint>(progress));
    if (state->env->ExceptionCheck()) state->env->ExceptionClear();
}

void on_new_segment(whisper_context * ctx, whisper_state *, int n_new, void * user_data) {
    auto * state = static_cast<CallState *>(user_data);
    JNIEnv * env = state->env;
    const int total = whisper_full_n_segments(ctx);
    for (int i = total - n_new; i < total; ++i) {
        const std::string text = sanitize_utf8(whisper_full_get_segment_text(ctx, i));
        jstring jtext = env->NewStringUTF(text.c_str());
        env->CallVoidMethod(
            state->callback, state->on_segment,
            static_cast<jlong>(whisper_full_get_segment_t0(ctx, i)),
            static_cast<jlong>(whisper_full_get_segment_t1(ctx, i)),
            jtext,
            static_cast<jfloat>(whisper_full_get_segment_no_speech_prob(ctx, i)));
        env->DeleteLocalRef(jtext);
        if (env->ExceptionCheck()) env->ExceptionClear();
    }
}

bool should_abort(void * user_data) {
    return static_cast<LectraWhisper *>(user_data)->abort.load();
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_lectra_app_transcription_WhisperNative_nativeInit(JNIEnv * env, jobject, jstring model_path) {
    const std::string path = to_string(env, model_path);
    whisper_context_params params = whisper_context_default_params();
    params.use_gpu = false;
    params.flash_attn = true;
    whisper_context * ctx = whisper_init_from_file_with_params(path.c_str(), params);
    if (ctx == nullptr) return 0;
    auto * handle = new LectraWhisper();
    handle->ctx = ctx;
    return reinterpret_cast<jlong>(handle);
}

JNIEXPORT void JNICALL
Java_com_lectra_app_transcription_WhisperNative_nativeFree(JNIEnv *, jobject, jlong handle) {
    LectraWhisper * h = from_handle(handle);
    if (h == nullptr) return;
    whisper_free(h->ctx);
    delete h;
}

JNIEXPORT void JNICALL
Java_com_lectra_app_transcription_WhisperNative_nativeAbort(JNIEnv *, jobject, jlong handle) {
    LectraWhisper * h = from_handle(handle);
    if (h != nullptr) h->abort.store(true);
}

JNIEXPORT jboolean JNICALL
Java_com_lectra_app_transcription_WhisperNative_nativeIsMultilingual(JNIEnv *, jobject, jlong handle) {
    LectraWhisper * h = from_handle(handle);
    return h != nullptr && whisper_is_multilingual(h->ctx) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_com_lectra_app_transcription_WhisperNative_nativeSystemInfo(JNIEnv * env, jobject) {
    return env->NewStringUTF(whisper_print_system_info());
}

// Returns 0 on success, 1 when aborted, another value on failure. Segment
// times passed to the callback are in centiseconds relative to `samples`.
JNIEXPORT jint JNICALL
Java_com_lectra_app_transcription_WhisperNative_nativeTranscribe(
    JNIEnv * env, jobject, jlong handle, jfloatArray samples, jint sample_count, jint n_threads,
    jstring language, jstring prompt, jobject callback) {
    LectraWhisper * h = from_handle(handle);
    if (h == nullptr || samples == nullptr || callback == nullptr) return -1;
    if (h->abort.load()) return 1;

    jclass callback_class = env->GetObjectClass(callback);
    CallState state{
        env, callback,
        env->GetMethodID(callback_class, "onProgress", "(I)V"),
        env->GetMethodID(callback_class, "onSegment", "(JJLjava/lang/String;F)V"),
        h,
    };
    if (state.on_progress == nullptr || state.on_segment == nullptr) return -2;

    const std::string lang = to_string(env, language);
    const std::string initial_prompt = to_string(env, prompt);

    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.n_threads = n_threads;
    params.print_progress = false;
    params.print_realtime = false;
    params.print_special = false;
    params.print_timestamps = false;
    params.translate = false;
    params.language = lang.empty() ? "auto" : lang.c_str();
    params.detect_language = false;
    // Hallucination limits: no cross-window conditioning on previous output,
    // non-speech tokens suppressed, OpenAI's fallback thresholds.
    params.no_context = true;
    params.suppress_blank = true;
    params.suppress_nst = true;
    params.temperature = 0.0f;
    params.temperature_inc = 0.2f;
    params.entropy_thold = 2.4f;
    params.logprob_thold = -1.0f;
    params.no_speech_thold = 0.6f;
    params.greedy.best_of = 5;
    // Technical vocabulary (for example "Python", "Cyber Security") is given
    // as an initial prompt and kept for every 30 s decoding window.
    params.initial_prompt = initial_prompt.empty() ? nullptr : initial_prompt.c_str();
    params.carry_initial_prompt = !initial_prompt.empty();

    params.progress_callback = on_progress;
    params.progress_callback_user_data = &state;
    params.new_segment_callback = on_new_segment;
    params.new_segment_callback_user_data = &state;
    params.abort_callback = should_abort;
    params.abort_callback_user_data = h;

    const jsize length = env->GetArrayLength(samples);
    if (sample_count < 0 || sample_count > length) return -4;
    const jsize n = sample_count;
    jfloat * pcm = env->GetFloatArrayElements(samples, nullptr);
    if (pcm == nullptr) return -3;
    const int result = whisper_full(h->ctx, params, pcm, n);
    env->ReleaseFloatArrayElements(samples, pcm, JNI_ABORT);
    env->DeleteLocalRef(callback_class);

    if (h->abort.load()) return 1;
    return result == 0 ? 0 : 2;
}

}  // extern "C"

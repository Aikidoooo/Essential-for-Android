#include <jni.h>
#include <cstring>
#include <memory>
#include "sherpa-onnx/c-api/c-api.h"

namespace {
class UtfChars {
public:
    UtfChars(JNIEnv* env, jstring value) : env_(env), value_(value),
        chars_(value ? env->GetStringUTFChars(value, nullptr) : nullptr) {}
    ~UtfChars() { if (chars_) env_->ReleaseStringUTFChars(value_, chars_); }
    const char* get() const { return chars_; }
private:
    JNIEnv* env_;
    jstring value_;
    const char* chars_;
};
}

extern "C" JNIEXPORT jlong JNICALL
Java_jp_essential_app_feature_fastedit_FilmSherpaSegments_open(
    JNIEnv* env, jobject, jstring encoder, jstring decoder, jstring tokens, jstring language) {
    const UtfChars enc(env, encoder), dec(env, decoder), vocab(env, tokens), lang(env, language);
    if (!enc.get() || !dec.get() || !vocab.get() || !lang.get()) return 0;
    SherpaOnnxOfflineRecognizerConfig config{};
    config.feat_config.sample_rate = 16000;
    config.feat_config.feature_dim = 80;
    config.model_config.whisper.encoder = enc.get();
    config.model_config.whisper.decoder = dec.get();
    config.model_config.whisper.language = lang.get();
    config.model_config.whisper.task = "transcribe";
    config.model_config.whisper.tail_paddings = -1;
    config.model_config.whisper.enable_segment_timestamps = 1;
    config.model_config.tokens = vocab.get();
    config.model_config.num_threads = 2;
    config.model_config.provider = "cpu";
    config.decoding_method = "greedy_search";
    return reinterpret_cast<jlong>(SherpaOnnxCreateOfflineRecognizer(&config));
}

extern "C" JNIEXPORT void JNICALL
Java_jp_essential_app_feature_fastedit_FilmSherpaSegments_close(JNIEnv*, jobject, jlong handle) {
    if (handle) SherpaOnnxDestroyOfflineRecognizer(reinterpret_cast<const SherpaOnnxOfflineRecognizer*>(handle));
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_jp_essential_app_feature_fastedit_FilmSherpaSegments_decode(
    JNIEnv* env, jobject, jlong handle, jfloatArray waveform) {
    if (!handle || !waveform) return nullptr;
    const auto* recognizer = reinterpret_cast<const SherpaOnnxOfflineRecognizer*>(handle);
    std::unique_ptr<const SherpaOnnxOfflineStream, decltype(&SherpaOnnxDestroyOfflineStream)>
        stream(SherpaOnnxCreateOfflineStream(recognizer), SherpaOnnxDestroyOfflineStream);
    if (!stream) return nullptr;
    const jsize sampleCount = env->GetArrayLength(waveform);
    jfloat* samples = env->GetFloatArrayElements(waveform, nullptr);
    if (!samples) return nullptr;
    SherpaOnnxAcceptWaveformOffline(stream.get(), 16000, samples, sampleCount);
    env->ReleaseFloatArrayElements(waveform, samples, JNI_ABORT);
    SherpaOnnxDecodeOfflineStream(recognizer, stream.get());
    std::unique_ptr<const SherpaOnnxOfflineRecognizerResult, decltype(&SherpaOnnxDestroyOfflineRecognizerResult)>
        result(SherpaOnnxGetOfflineStreamResult(stream.get()), SherpaOnnxDestroyOfflineRecognizerResult);
    if (!result) return nullptr;
    const jclass type = env->FindClass("jp/essential/app/feature/fastedit/FilmSherpaNativeSegment");
    if (!type) return nullptr;
    const jmethodID ctor = env->GetMethodID(type, "<init>", "([BFF)V");
    if (!ctor) return nullptr;
    const bool hasSegments = result->segment_count > 0 && result->segment_texts_arr &&
        result->segment_timestamps && result->segment_durations;
    // 区間時刻のない認識結果は、本文を読み取った窓全体の字幕として返す。
    const bool hasText = result->text && *result->text && sampleCount > 0;
    const jsize count = hasSegments ? result->segment_count : (hasText ? 1 : 0);
    const jobjectArray output = env->NewObjectArray(count, type, nullptr);
    if (!output) return nullptr;
    for (jsize i = 0; i < count; ++i) {
        const char* text = hasSegments ? result->segment_texts_arr[i] : result->text;
        if (!text) continue;
        // JNIの修正UTF-8ではなく、認識器が返したUTF-8のバイト列を渡す。
        const auto length = static_cast<jsize>(std::strlen(text));
        const jbyteArray bytes = env->NewByteArray(length);
        if (!bytes) return nullptr;
        env->SetByteArrayRegion(bytes, 0, length, reinterpret_cast<const jbyte*>(text));
        if (env->ExceptionCheck()) return nullptr;
        const jobject item = env->NewObject(type, ctor, bytes,
            hasSegments ? result->segment_timestamps[i] : 0.0f,
            hasSegments ? result->segment_durations[i] : sampleCount / 16000.0f);
        if (env->ExceptionCheck()) return nullptr;
        env->SetObjectArrayElement(output, i, item);
        env->DeleteLocalRef(item);
        env->DeleteLocalRef(bytes);
    }
    return output;
}

#include <android/log.h>
#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include <mutex>

extern "C" {
#include "jdsp_header.h"
}

#define LOG_TAG "MelodiaJamesDSP"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

namespace {
std::mutex gGlobalMutex;
int gGlobalRefCount = 0;

constexpr int kInitialBlockSize = 1024;
constexpr float kDefaultSampleRate = 48000.0f;

inline JamesDSPLib* toDsp(jlong handle) {
    return handle == 0L ? nullptr : reinterpret_cast<JamesDSPLib*>(handle);
}
} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_lin0721_linmusic_core_player_JamesDspNative_nativeCreate(JNIEnv* /*env*/, jobject /*thiz*/) {
    auto* dsp = static_cast<JamesDSPLib*>(calloc(1, sizeof(JamesDSPLib)));
    if (dsp == nullptr) {
        LOGE("Failed to allocate JamesDSPLib");
        return 0L;
    }

    {
        std::lock_guard<std::mutex> lock(gGlobalMutex);
        if (gGlobalRefCount == 0) {
            JamesDSPGlobalMemoryAllocation();
        }
        gGlobalRefCount++;
    }

    JamesDSPInit(dsp, kInitialBlockSize, kDefaultSampleRate);
    if (!JamesDSPGetMutexStatus(dsp)) {
        LOGE("JamesDSPGetMutexStatus failed");
        JamesDSPFree(dsp);
        free(dsp);
        std::lock_guard<std::mutex> lock(gGlobalMutex);
        gGlobalRefCount--;
        if (gGlobalRefCount == 0) {
            JamesDSPGlobalMemoryDeallocation();
        }
        return 0L;
    }

    LOGI("Created JamesDSP instance %p", dsp);
    return reinterpret_cast<jlong>(dsp);
}

extern "C" JNIEXPORT void JNICALL
Java_com_lin0721_linmusic_core_player_JamesDspNative_nativeDestroy(JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    JamesDSPLib* dsp = toDsp(handle);
    if (dsp == nullptr) return;

    JamesDSPFree(dsp);
    free(dsp);

    std::lock_guard<std::mutex> lock(gGlobalMutex);
    if (gGlobalRefCount > 0) {
        gGlobalRefCount--;
        if (gGlobalRefCount == 0) {
            JamesDSPGlobalMemoryDeallocation();
        }
    }
    LOGI("Destroyed JamesDSP instance %p", dsp);
}

extern "C" JNIEXPORT void JNICALL
Java_com_lin0721_linmusic_core_player_JamesDspNative_nativeSetSampleRate(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jfloat sampleRate, jboolean forceRefresh
) {
    JamesDSPLib* dsp = toDsp(handle);
    if (dsp == nullptr || sampleRate < 8000.0f) return;
    JamesDSPSetSampleRate(dsp, sampleRate, forceRefresh ? 1 : 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_lin0721_linmusic_core_player_JamesDspNative_nativeResetState(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle
) {
    JamesDSPLib* dsp = toDsp(handle);
    if (dsp == nullptr) return;
    jdsp_lock(dsp);
    dsp->limiter.envOverThreshold = dsp->limiter.threshold;
    if (dsp->enableASRC) {
        dsp->asrc[0].intermediateRing.in = 0;
        dsp->asrc[0].intermediateRing.out = 0;
        dsp->asrc[1].intermediateRing.in = 0;
        dsp->asrc[1].intermediateRing.out = 0;
    }
    jdsp_unlock(dsp);
}

extern "C" JNIEXPORT void JNICALL
Java_com_lin0721_linmusic_core_player_JamesDspNative_nativeProcessFloat(
    JNIEnv* env, jobject /*thiz*/, jlong handle, jfloatArray inputArr, jfloatArray outputArr, jint frames
) {
    JamesDSPLib* dsp = toDsp(handle);
    if (dsp == nullptr || frames <= 0 || inputArr == nullptr || outputArr == nullptr) return;
    const jsize needed = frames * 2;
    if (env->GetArrayLength(inputArr) < needed || env->GetArrayLength(outputArr) < needed) return;

    jfloat* input = env->GetFloatArrayElements(inputArr, nullptr);
    jfloat* output = env->GetFloatArrayElements(outputArr, nullptr);
    if (input != nullptr && output != nullptr) {
        dsp->processFloatMultiplexd(dsp, input, output, static_cast<size_t>(frames));
    }
    if (input != nullptr) env->ReleaseFloatArrayElements(inputArr, input, JNI_ABORT);
    if (output != nullptr) env->ReleaseFloatArrayElements(outputArr, output, 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_lin0721_linmusic_core_player_JamesDspNative_nativeProcessInt16(
    JNIEnv* env, jobject /*thiz*/, jlong handle, jshortArray inputArr, jshortArray outputArr, jint frames
) {
    JamesDSPLib* dsp = toDsp(handle);
    if (dsp == nullptr || frames <= 0 || inputArr == nullptr || outputArr == nullptr) return;
    const jsize needed = frames * 2;
    if (env->GetArrayLength(inputArr) < needed || env->GetArrayLength(outputArr) < needed) return;

    jshort* input = env->GetShortArrayElements(inputArr, nullptr);
    jshort* output = env->GetShortArrayElements(outputArr, nullptr);
    if (input != nullptr && output != nullptr) {
        dsp->processInt16Multiplexd(dsp, input, output, static_cast<size_t>(frames));
    }
    if (input != nullptr) env->ReleaseShortArrayElements(inputArr, input, JNI_ABORT);
    if (output != nullptr) env->ReleaseShortArrayElements(outputArr, output, 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_lin0721_linmusic_core_player_JamesDspNative_nativeSetLimiter(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jfloat thresholdDb, jfloat releaseMs
) {
    JamesDSPLib* dsp = toDsp(handle);
    if (dsp == nullptr) return;
    JLimiterSetCoefficients(dsp, thresholdDb, releaseMs);
}

extern "C" JNIEXPORT void JNICALL
Java_com_lin0721_linmusic_core_player_JamesDspNative_nativeSetPostGain(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jfloat gainDb
) {
    JamesDSPLib* dsp = toDsp(handle);
    if (dsp == nullptr) return;
    JamesDSPSetPostGain(dsp, gainDb);
}

extern "C" JNIEXPORT void JNICALL
Java_com_lin0721_linmusic_core_player_JamesDspNative_nativeSetBassBoost(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jboolean enable, jfloat maxGainDb
) {
    JamesDSPLib* dsp = toDsp(handle);
    if (dsp == nullptr) return;
    if (enable) {
        BassBoostSetParam(dsp, maxGainDb);
        BassBoostEnable(dsp);
    } else {
        BassBoostDisable(dsp);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_lin0721_linmusic_core_player_JamesDspNative_nativeSetVacuumTube(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jboolean enable, jfloat levelPercent
) {
    JamesDSPLib* dsp = toDsp(handle);
    if (dsp == nullptr) return;
    if (enable) {
        VacuumTubeSetGain(dsp, levelPercent / 100.0);
        VacuumTubeEnable(dsp);
    } else {
        VacuumTubeDisable(dsp);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_lin0721_linmusic_core_player_JamesDspNative_nativeSetStereoEnhancement(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jboolean enable, jfloat levelPercent
) {
    JamesDSPLib* dsp = toDsp(handle);
    if (dsp == nullptr) return;
    StereoEnhancementDisable(dsp);
    StereoEnhancementSetParam(dsp, levelPercent / 100.0f);
    if (enable) {
        StereoEnhancementEnable(dsp);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_lin0721_linmusic_core_player_JamesDspNative_nativeSetCrossfeed(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jboolean enable, jint mode
) {
    JamesDSPLib* dsp = toDsp(handle);
    if (dsp == nullptr) return;
    CrossfeedChangeMode(dsp, mode);
    if (enable) {
        CrossfeedEnable(dsp, 1);
    } else {
        CrossfeedDisable(dsp);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_lin0721_linmusic_core_player_JamesDspNative_nativeSetReverb(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jboolean enable, jint preset
) {
    JamesDSPLib* dsp = toDsp(handle);
    if (dsp == nullptr) return;
    if (enable) {
        Reverb_SetParam(dsp, preset);
        ReverbEnable(dsp);
    } else {
        ReverbDisable(dsp);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_lin0721_linmusic_core_player_JamesDspNative_nativeSetCompander(
    JNIEnv* env, jobject /*thiz*/, jlong handle, jboolean enable,
    jfloat timeConstant, jint granularity, jint tfResolution, jdoubleArray bandsArr
) {
    JamesDSPLib* dsp = toDsp(handle);
    if (dsp == nullptr) return;
    if (!enable || bandsArr == nullptr || env->GetArrayLength(bandsArr) != 14) {
        CompressorDisable(dsp);
        return;
    }
    CompressorSetParam(dsp, timeConstant, granularity, tfResolution, 0);
    jdouble* bands = env->GetDoubleArrayElements(bandsArr, nullptr);
    if (bands != nullptr) {
        CompressorSetGain(dsp, bands, bands + 7, 1);
        env->ReleaseDoubleArrayElements(bandsArr, bands, JNI_ABORT);
        CompressorEnable(dsp, 1);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_lin0721_linmusic_core_player_JamesDspNative_nativeSetMultiEqualizer(
    JNIEnv* env, jobject /*thiz*/, jlong handle, jboolean enable,
    jint filterType, jint interpolationMode, jdoubleArray bandsArr
) {
    JamesDSPLib* dsp = toDsp(handle);
    if (dsp == nullptr) return;
    if (!enable || bandsArr == nullptr || env->GetArrayLength(bandsArr) != 30) {
        MultimodalEqualizerDisable(dsp);
        return;
    }
    jdouble* bands = env->GetDoubleArrayElements(bandsArr, nullptr);
    if (bands != nullptr) {
        MultimodalEqualizerAxisInterpolation(dsp, interpolationMode, filterType, bands, bands + 15);
        env->ReleaseDoubleArrayElements(bandsArr, bands, JNI_ABORT);
        MultimodalEqualizerEnable(dsp, 1);
    }
}

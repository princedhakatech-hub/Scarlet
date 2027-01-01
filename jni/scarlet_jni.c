#include <jni.h>
#include <pthread.h>
#include <stdint.h>
#include <string.h>
#include "scarlet_android.h"

/*
 * Hardened JNI bridge between dev.scarlet.shell.ScarletNative and Blood 0.0.28's libscarlet_core.so.
 *
 * Plan 2 hardening:
 * - Automatic per-thread Blood runtime registration with pthread destructor calling blood_thread_leave()
 * - Explicit JNI_OnLoad returning JNI_VERSION_1_6
 * - Zero malloc/free in hot paths
 * - Strict NULL checks on GetByteArrayElements (never masks OOM with empty slice)
 * - Bounds checks on rawLen/outLen
 * - Trap inspection helpers (nativeLastTrapCode, nativeLastTrapMsg) and nativeCoreVersion
 */

#define SCARLET_MAX_OUT_LEN 4096
#define SCARLET_TRAP_SENTINEL ((jlong)-1LL)

static pthread_once_t g_key_once = PTHREAD_ONCE_INIT;
static pthread_key_t g_thread_key;
static _Thread_local int t_blood_entered = 0;

static void scarlet_thread_dtor(void *ptr) {
    (void)ptr;
    if (t_blood_entered) {
        blood_thread_leave();
        t_blood_entered = 0;
    }
}

static void scarlet_make_key(void) {
    (void)pthread_key_create(&g_thread_key, scarlet_thread_dtor);
}

static void ensure_blood_thread(void) {
    if (!t_blood_entered) {
        (void)pthread_once(&g_key_once, scarlet_make_key);
        if (blood_thread_enter() == 0) {
            t_blood_entered = 1;
            (void)pthread_setspecific(g_thread_key, (void *)(uintptr_t)1);
        }
    }
}

JNIEXPORT jint JNICALL
JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void)vm;
    (void)reserved;
    (void)pthread_once(&g_key_once, scarlet_make_key);
    return JNI_VERSION_1_6;
}

JNIEXPORT jlong JNICALL
Java_dev_scarlet_shell_ScarletNative_nativeRoute(
    JNIEnv *env,
    jclass clazz,
    jbyteArray rawCmd,
    jbyteArray outBuf
) {
    (void)clazz;
    if (rawCmd == NULL || outBuf == NULL) {
        return SCARLET_TRAP_SENTINEL;
    }

    jsize rawLen = (*env)->GetArrayLength(env, rawCmd);
    jsize outLen = (*env)->GetArrayLength(env, outBuf);
    if (rawLen < 0 || outLen <= 0 || outLen > SCARLET_MAX_OUT_LEN) {
        return SCARLET_TRAP_SENTINEL;
    }

    jbyte *rawPtr = NULL;
    if (rawLen > 0) {
        rawPtr = (*env)->GetByteArrayElements(env, rawCmd, NULL);
        if (rawPtr == NULL) {
            return SCARLET_TRAP_SENTINEL;
        }
    }

    jbyte *outPtr = (*env)->GetByteArrayElements(env, outBuf, NULL);
    if (outPtr == NULL) {
        if (rawPtr != NULL) (*env)->ReleaseByteArrayElements(env, rawCmd, rawPtr, JNI_ABORT);
        return SCARLET_TRAP_SENTINEL;
    }

    ensure_blood_thread();
    static const uint8_t kEmpty[1] = {0};
    const uint8_t *inData = (rawPtr != NULL) ? (const uint8_t *)rawPtr : kEmpty;

    uint64_t packed = scarlet_route(inData, (size_t)rawLen, (uint8_t *)outPtr, (size_t)outLen);
    int32_t trap = (packed == 0) ? blood_last_trap_code() : 0;

    if (rawPtr != NULL) (*env)->ReleaseByteArrayElements(env, rawCmd, rawPtr, JNI_ABORT);
    (*env)->ReleaseByteArrayElements(env, outBuf, outPtr, (trap != 0) ? JNI_ABORT : 0);
    return (trap != 0) ? SCARLET_TRAP_SENTINEL : (jlong)packed;
}

JNIEXPORT jint JNICALL
Java_dev_scarlet_shell_ScarletNative_nativeCheckLock(
    JNIEnv *env,
    jclass clazz,
    jbyteArray target,
    jbyteArray typed
) {
    (void)clazz;
    if (target == NULL || typed == NULL) {
        return 0;
    }
    jsize tLen = (*env)->GetArrayLength(env, target);
    jsize yLen = (*env)->GetArrayLength(env, typed);
    if (tLen <= 0 || yLen < 0) {
        return 0;
    }

    jbyte *tPtr = (*env)->GetByteArrayElements(env, target, NULL);
    if (tPtr == NULL) {
        return 0;
    }
    jbyte *yPtr = NULL;
    if (yLen > 0) {
        yPtr = (*env)->GetByteArrayElements(env, typed, NULL);
        if (yPtr == NULL) {
            (*env)->ReleaseByteArrayElements(env, target, tPtr, JNI_ABORT);
            return 0;
        }
    }

    ensure_blood_thread();
    static const uint8_t kEmpty[1] = {0};
    uint32_t res = scarlet_check_lock(
        (const uint8_t *)tPtr, (size_t)tLen,
        (yPtr != NULL) ? (const uint8_t *)yPtr : kEmpty, (size_t)yLen
    );

    (*env)->ReleaseByteArrayElements(env, target, tPtr, JNI_ABORT);
    if (yPtr != NULL) (*env)->ReleaseByteArrayElements(env, typed, yPtr, JNI_ABORT);
    return (jint)res;
}

JNIEXPORT jint JNICALL
Java_dev_scarlet_shell_ScarletNative_nativeLockProgress(
    JNIEnv *env,
    jclass clazz,
    jbyteArray target,
    jbyteArray typed
) {
    (void)clazz;
    if (target == NULL || typed == NULL) {
        return (jint)0x80000000u;
    }
    jsize tLen = (*env)->GetArrayLength(env, target);
    jsize yLen = (*env)->GetArrayLength(env, typed);
    if (tLen <= 0 || yLen < 0) {
        return (jint)0x80000000u;
    }

    jbyte *tPtr = (*env)->GetByteArrayElements(env, target, NULL);
    if (tPtr == NULL) {
        return (jint)0x80000000u;
    }
    jbyte *yPtr = NULL;
    if (yLen > 0) {
        yPtr = (*env)->GetByteArrayElements(env, typed, NULL);
        if (yPtr == NULL) {
            (*env)->ReleaseByteArrayElements(env, target, tPtr, JNI_ABORT);
            return (jint)0x80000000u;
        }
    }

    ensure_blood_thread();
    static const uint8_t kEmpty[1] = {0};
    uint32_t res = scarlet_lock_progress(
        (const uint8_t *)tPtr, (size_t)tLen,
        (yPtr != NULL) ? (const uint8_t *)yPtr : kEmpty, (size_t)yLen
    );

    (*env)->ReleaseByteArrayElements(env, target, tPtr, JNI_ABORT);
    if (yPtr != NULL) (*env)->ReleaseByteArrayElements(env, typed, yPtr, JNI_ABORT);
    return (jint)res;
}

JNIEXPORT jint JNICALL
Java_dev_scarlet_shell_ScarletNative_nativeCoreVersion(
    JNIEnv *env,
    jclass clazz,
    jbyteArray outBuf
) {
    (void)clazz;
    if (outBuf == NULL) return 0;
    jsize outLen = (*env)->GetArrayLength(env, outBuf);
    if (outLen <= 0 || outLen > SCARLET_MAX_OUT_LEN) return 0;

    jbyte *outPtr = (*env)->GetByteArrayElements(env, outBuf, NULL);
    if (outPtr == NULL) return 0;

    ensure_blood_thread();
    uint32_t n = scarlet_core_version((uint8_t *)outPtr, (size_t)outLen);
    int32_t trap = (n == 0) ? blood_last_trap_code() : 0;

    (*env)->ReleaseByteArrayElements(env, outBuf, outPtr, (trap != 0) ? JNI_ABORT : 0);
    return (trap != 0) ? 0 : (jint)n;
}

JNIEXPORT jint JNICALL
Java_dev_scarlet_shell_ScarletNative_nativeLastTrapCode(JNIEnv *env, jclass clazz) {
    (void)env;
    (void)clazz;
    ensure_blood_thread();
    return (jint)blood_last_trap_code();
}

JNIEXPORT jstring JNICALL
Java_dev_scarlet_shell_ScarletNative_nativeLastTrapMsg(JNIEnv *env, jclass clazz) {
    (void)clazz;
    ensure_blood_thread();
    const char *msg = blood_last_trap_msg();
    if (msg == NULL) {
        return (*env)->NewStringUTF(env, "");
    }
    return (*env)->NewStringUTF(env, msg);
}

JNIEXPORT jint JNICALL
Java_dev_scarlet_shell_ScarletNative_nativeSynthClick(
    JNIEnv *env,
    jclass clazz,
    jint preset,
    jint sampleRate,
    jint keyKind,
    jbyteArray outBuf
) {
    (void)clazz;
    if (outBuf == NULL || preset <= 0 || preset > 5) {
        return 0;
    }
    jsize outLen = (*env)->GetArrayLength(env, outBuf);
    if (outLen < 4 || outLen > SCARLET_MAX_OUT_LEN) {
        return 0;
    }
    jbyte *outPtr = (*env)->GetByteArrayElements(env, outBuf, NULL);
    if (outPtr == NULL) {
        return 0;
    }
    ensure_blood_thread();
    uint64_t written = scarlet_synth_click(
        (uint64_t)preset,
        (uint64_t)(sampleRate > 0 ? sampleRate : 22050),
        (uint64_t)(keyKind >= 0 ? keyKind : 0),
        (uint8_t *)outPtr,
        (size_t)outLen
    );
    int32_t trap = (written == 0) ? blood_last_trap_code() : 0;
    (*env)->ReleaseByteArrayElements(env, outBuf, outPtr, (trap != 0) ? JNI_ABORT : 0);
    return (trap != 0) ? 0 : (jint)written;
}

JNIEXPORT jlong JNICALL
Java_dev_scarlet_shell_ScarletNative_nativeValidateRecipeId(
    JNIEnv *env,
    jclass clazz,
    jbyteArray idBytes
) {
    (void)clazz;
    if (idBytes == NULL) return 0;
    jsize len = (*env)->GetArrayLength(env, idBytes);
    if (len < 3 || len > 64) return 0;
    jbyte *ptr = (*env)->GetByteArrayElements(env, idBytes, NULL);
    if (ptr == NULL) return 0;
    ensure_blood_thread();
    uint64_t ok = scarlet_validate_recipe_id((const uint8_t *)ptr, (size_t)len);
    int32_t trap = blood_last_trap_code();
    (*env)->ReleaseByteArrayElements(env, idBytes, ptr, JNI_ABORT);
    return (trap != 0) ? 0 : (jlong)ok;
}

JNIEXPORT jlong JNICALL
Java_dev_scarlet_shell_ScarletNative_nativeFuzzyScore(
    JNIEnv *env,
    jclass clazz,
    jbyteArray queryBytes,
    jbyteArray candBytes
) {
    (void)clazz;
    if (queryBytes == NULL || candBytes == NULL) return 0;
    jsize qLen = (*env)->GetArrayLength(env, queryBytes);
    jsize cLen = (*env)->GetArrayLength(env, candBytes);
    if (qLen <= 0 || cLen <= 0 || qLen > 128 || cLen > 256) return 0;
    jbyte *qPtr = (*env)->GetByteArrayElements(env, queryBytes, NULL);
    if (qPtr == NULL) return 0;
    jbyte *cPtr = (*env)->GetByteArrayElements(env, candBytes, NULL);
    if (cPtr == NULL) {
        (*env)->ReleaseByteArrayElements(env, queryBytes, qPtr, JNI_ABORT);
        return 0;
    }
    ensure_blood_thread();
    uint64_t score = scarlet_fuzzy_score(
        (const uint8_t *)qPtr, (size_t)qLen,
        (const uint8_t *)cPtr, (size_t)cLen
    );
    int32_t trap = blood_last_trap_code();
    (*env)->ReleaseByteArrayElements(env, queryBytes, qPtr, JNI_ABORT);
    (*env)->ReleaseByteArrayElements(env, candBytes, cPtr, JNI_ABORT);
    return (trap != 0) ? 0 : (jlong)score;
}

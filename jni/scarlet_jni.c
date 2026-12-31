#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include "scarlet_android.h"

/*
 * Thin JNI bridge between dev.scarlet.shell.ScarletNative and Blood 0.0.28's libscarlet_core.so.
 * Every entry ensures the calling thread is registered with the Blood runtime safely.
 */

static int32_t g_unused = 0;

JNIEXPORT jint JNICALL
Java_dev_scarlet_shell_ScarletNative_nativeThreadEnter(JNIEnv *env, jclass clazz) {
    (void)env;
    (void)clazz;
    return (jint)blood_thread_enter();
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
        return 0;
    }

    jsize rawLen = (*env)->GetArrayLength(env, rawCmd);
    jsize outLen = (*env)->GetArrayLength(env, outBuf);
    if (outLen <= 0) {
        return 0;
    }

    jbyte *rawPtr = (rawLen > 0) ? (*env)->GetByteArrayElements(env, rawCmd, NULL) : NULL;
    jbyte *outPtr = (*env)->GetByteArrayElements(env, outBuf, NULL);
    if (outPtr == NULL) {
        if (rawPtr != NULL) (*env)->ReleaseByteArrayElements(env, rawCmd, rawPtr, JNI_ABORT);
        return 0;
    }

    static const uint8_t kEmpty[1] = {0};
    const uint8_t *inData = (rawPtr != NULL) ? (const uint8_t *)rawPtr : kEmpty;

    uint64_t packed = scarlet_route(inData, (size_t)rawLen, (uint8_t *)outPtr, (size_t)outLen);

    if (rawPtr != NULL) (*env)->ReleaseByteArrayElements(env, rawCmd, rawPtr, JNI_ABORT);
    (*env)->ReleaseByteArrayElements(env, outBuf, outPtr, 0);
    return (jlong)packed;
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
    jbyte *tPtr = (tLen > 0) ? (*env)->GetByteArrayElements(env, target, NULL) : NULL;
    jbyte *yPtr = (yLen > 0) ? (*env)->GetByteArrayElements(env, typed, NULL) : NULL;

    static const uint8_t kEmpty[1] = {0};
    uint32_t res = scarlet_check_lock(
        tPtr ? (const uint8_t *)tPtr : kEmpty, (size_t)tLen,
        yPtr ? (const uint8_t *)yPtr : kEmpty, (size_t)yLen
    );

    if (tPtr != NULL) (*env)->ReleaseByteArrayElements(env, target, tPtr, JNI_ABORT);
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
        return 0;
    }
    jsize tLen = (*env)->GetArrayLength(env, target);
    jsize yLen = (*env)->GetArrayLength(env, typed);
    jbyte *tPtr = (tLen > 0) ? (*env)->GetByteArrayElements(env, target, NULL) : NULL;
    jbyte *yPtr = (yLen > 0) ? (*env)->GetByteArrayElements(env, typed, NULL) : NULL;

    static const uint8_t kEmpty[1] = {0};
    uint32_t res = scarlet_lock_progress(
        tPtr ? (const uint8_t *)tPtr : kEmpty, (size_t)tLen,
        yPtr ? (const uint8_t *)yPtr : kEmpty, (size_t)yLen
    );

    if (tPtr != NULL) (*env)->ReleaseByteArrayElements(env, target, tPtr, JNI_ABORT);
    if (yPtr != NULL) (*env)->ReleaseByteArrayElements(env, typed, yPtr, JNI_ABORT);
    return (jint)res;
}

JNIEXPORT jint JNICALL
Java_dev_scarlet_shell_ScarletNative_nativeLastTrapCode(JNIEnv *env, jclass clazz) {
    (void)env; (void)clazz; (void)g_unused;
    return (jint)blood_last_trap_code();
}

#include <jni.h>
#include "checked.h"

static void check_trap(JNIEnv *env, int32_t trap) {
    if (!trap) return;
    jclass error = (*env)->FindClass(env, "java/lang/ArithmeticException");
    if (error) (*env)->ThrowNew(env, error, "Blood runtime trap");
}

JNIEXPORT jint JNICALL Java_dev_staticvar_marrow_Bindings_divide(
    JNIEnv *env, jobject self, jint a, jint b
) {
    int32_t value;
    int32_t trap = checked_divide(a, b, &value);
    check_trap(env, trap);
    return value;
}

JNIEXPORT void JNICALL Java_dev_staticvar_marrow_Bindings_grayscale(
    JNIEnv *env, jobject self, jbyteArray rgb, jint offset, jbyteArray gray
) {
    jsize pixels = (*env)->GetArrayLength(env, gray);
    jsize bytes = (*env)->GetArrayLength(env, rgb);
    if (offset < 0 || offset > bytes || pixels > (bytes - offset) / 3 ||
        (*env)->IsSameObject(env, rgb, gray)) {
        jclass error = (*env)->FindClass(env, "java/lang/IllegalArgumentException");
        if (error) (*env)->ThrowNew(env, error, "Invalid RGB buffers");
        return;
    }
    if (!pixels) return;
    jbyte *src = (*env)->GetByteArrayElements(env, rgb, NULL);
    if (!src) return;
    jbyte *dst = (*env)->GetByteArrayElements(env, gray, NULL);
    if (!dst) {
        (*env)->ReleaseByteArrayElements(env, rgb, src, JNI_ABORT);
        return;
    }
    int32_t trap = checked_grayscale(src + offset, dst, (size_t)pixels);
    (*env)->ReleaseByteArrayElements(env, gray, dst, 0);
    (*env)->ReleaseByteArrayElements(env, rgb, src, JNI_ABORT);
    check_trap(env, trap);
}

/* Calls the generated words_tidy adapter with a JNIEnv whose array access fails. */
#include <assert.h>
#include <jni.h>
#include <stdio.h>
#include <string.h>

JNIEXPORT jlong JNICALL Java_words_1probe_RawWords_tidy(JNIEnv *, jobject, jbyteArray, jbyteArray);

static int opened, released, fail_at, vm_throws;
static jboolean pending;
static const char *thrown;
static jbyte text[] = "a b", out[4];

static jsize array_length(JNIEnv *env, jarray array) { return 3; }
static jboolean same(JNIEnv *env, jobject a, jobject b) { return a == b; }
static jboolean exception_check(JNIEnv *env) { return pending; }
static jclass find_class(JNIEnv *env, const char *name) { assert(!pending); return (jclass)name; }
static jint throw_new(JNIEnv *env, jclass type, const char *message) {
    thrown = (const char *)type;
    pending = JNI_TRUE;
    return 0;
}
static jbyte *open_bytes(JNIEnv *env, jbyteArray array, jboolean *copy) {
    assert(!pending);
    if (opened == fail_at) {
        pending = vm_throws;
        return NULL;
    }
    opened++;
    return (jbyte *)array;
}
static void release_bytes(JNIEnv *env, jbyteArray array, jbyte *bytes, jint mode) { released++; }

int main(void) {
    struct JNINativeInterface_ functions = {
        .GetArrayLength = array_length, .IsSameObject = same, .ExceptionCheck = exception_check,
        .FindClass = find_class, .ThrowNew = throw_new,
        .GetByteArrayElements = open_bytes, .ReleaseByteArrayElements = release_bytes,
    };
    JNIEnv env = &functions;
    for (fail_at = 0; fail_at <= 2; fail_at++) {
        for (vm_throws = 0; vm_throws <= 1; vm_throws++) {
            opened = released = 0;
            pending = JNI_FALSE;
            thrown = NULL;
            memset(out, 0, sizeof out);
            jlong size = Java_words_1probe_RawWords_tidy(&env, NULL, (jbyteArray)text, (jbyteArray)out);
            assert(opened == fail_at && released == fail_at);
            if (fail_at == 2) {
                assert(!pending && size == 3 && !memcmp(out, "a b", 3));
            } else {
                assert(pending && size == 0 && !out[0]);
                assert(vm_throws ? !thrown : !strcmp(thrown, "java/lang/OutOfMemoryError"));
            }
        }
    }
    puts("ok");
}

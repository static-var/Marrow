/* Calls the generated probe_accumulate adapter with a JNIEnv whose array access fails. */
#include <assert.h>
#include <jni.h>
#include <stdio.h>
#include <string.h>

JNIEXPORT jlong JNICALL Java_probe_Probe_accumulate(
    JNIEnv *, jobject, jshortArray, jint, jdoubleArray, jfloat, jlongArray, jfloatArray
);

static int opened, released, fail_at, vm_throws;
static jboolean pending;
static const char *thrown;
static jshort samples[] = {99, 6, -8};
static jdouble weights[] = {0.5, 0.25, 0};
static jlong totals[3];
static jfloat levels[3];

static jsize array_length(JNIEnv *env, jarray array) { return 3; }
static jboolean same(JNIEnv *env, jobject a, jobject b) { return a == b; }
static jboolean exception_check(JNIEnv *env) { return pending; }
static jclass find_class(JNIEnv *env, const char *name) { assert(!pending); return (jclass)name; }
static jint throw_new(JNIEnv *env, jclass type, const char *message) {
    thrown = (const char *)type;
    pending = JNI_TRUE;
    return 0;
}
static void *open_array(void *array) {
    assert(!pending);
    if (opened == fail_at) {
        pending = vm_throws;
        return NULL;
    }
    opened++;
    return array;
}

/* Only the functions for the declared type and access of each array work. */
#define ARRAY(name, type, array, access) \
    static type *open_##name(JNIEnv *env, type##Array a, jboolean *copy) { \
        assert((void *)a == array); \
        return open_array(a); \
    } \
    static void release_##name(JNIEnv *env, type##Array a, type *elements, jint mode) { \
        assert((void *)a == array && elements == array && mode == access); \
        released++; \
    }
ARRAY(shorts, jshort, samples, JNI_ABORT)
ARRAY(doubles, jdouble, weights, JNI_ABORT)
ARRAY(longs, jlong, totals, 0)
ARRAY(floats, jfloat, levels, 0)

int main(void) {
    struct JNINativeInterface_ functions = {
        .GetArrayLength = array_length, .IsSameObject = same, .ExceptionCheck = exception_check,
        .FindClass = find_class, .ThrowNew = throw_new,
        .GetShortArrayElements = open_shorts, .ReleaseShortArrayElements = release_shorts,
        .GetDoubleArrayElements = open_doubles, .ReleaseDoubleArrayElements = release_doubles,
        .GetLongArrayElements = open_longs, .ReleaseLongArrayElements = release_longs,
        .GetFloatArrayElements = open_floats, .ReleaseFloatArrayElements = release_floats,
    };
    JNIEnv env = &functions;
    for (fail_at = 0; fail_at <= 4; fail_at++) {
        for (vm_throws = 0; vm_throws <= 1; vm_throws++) {
            opened = released = 0;
            pending = JNI_FALSE;
            thrown = NULL;
            memset(totals, 0, sizeof totals);
            memset(levels, 0, sizeof levels);
            jlong count = Java_probe_Probe_accumulate(
                &env, NULL, (jshortArray)samples, 1, (jdoubleArray)weights, 2, (jlongArray)totals, (jfloatArray)levels
            );
            assert(opened == fail_at && released == fail_at);
            if (fail_at == 4) {
                assert(!pending && count == 2);
                assert(totals[0] == 6 && totals[1] == -8 && !totals[2]);
                assert(levels[0] == 6 && levels[1] == -4 && !levels[2]);
            } else {
                assert(pending && count == 0 && !totals[0] && !levels[0]);
                assert(vm_throws ? !thrown : !strcmp(thrown, "java/lang/OutOfMemoryError"));
            }
        }
    }
    puts("ok");
}

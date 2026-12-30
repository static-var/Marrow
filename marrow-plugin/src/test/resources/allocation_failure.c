/* Calls the generated probe_accumulate adapter with a JNIEnv whose array access fails, for short and long inputs. */
#include <assert.h>
#include <jni.h>
#include <stdio.h>
#include <string.h>

JNIEXPORT jlong JNICALL Java_probe_Probe_accumulate(
    JNIEnv *, jobject, jshortArray, jint, jdoubleArray, jfloat, jlongArray, jfloatArray
);

static int copied, fail_copy, opened, released, fail_at, vm_throws;
static jboolean pending;
static const char *thrown;
static jsize length;
static jshort samples[300];
static jdouble weights[300] = {0.5, 0.25};
static jlong totals[300];
static jfloat levels[300];

static jsize array_length(JNIEnv *env, jarray array) { assert(!pending); return length; }
static jboolean same(JNIEnv *env, jobject a, jobject b) { assert(!pending); return a == b; }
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
#define REGION(name, type, array) \
    static void copy_##name(JNIEnv *env, type##Array a, jsize start, jsize count, type *out) { \
        assert(!pending && (void *)a == array); \
        assert(start >= 0 && count > 0 && count <= length - start); \
        if (++copied == fail_copy) { \
            pending = JNI_TRUE; \
            return; \
        } \
        memcpy(out, array + start, count * sizeof *out); \
    }
REGION(shorts, jshort, samples)
REGION(doubles, jdouble, weights)
ARRAY(shorts, jshort, samples, JNI_ABORT)
ARRAY(doubles, jdouble, weights, JNI_ABORT)
ARRAY(longs, jlong, totals, 0)
ARRAY(floats, jfloat, levels, 0)

static jlong accumulate(JNIEnv *env, jsize offset) {
    copied = opened = released = 0;
    pending = JNI_FALSE;
    thrown = NULL;
    memset(totals, 0, sizeof totals);
    memset(levels, 0, sizeof levels);
    return Java_probe_Probe_accumulate(
        env, NULL, (jshortArray)samples, offset, (jdoubleArray)weights, 2, (jlongArray)totals, (jfloatArray)levels
    );
}

int main(void) {
    struct JNINativeInterface_ functions = {
        .GetArrayLength = array_length, .IsSameObject = same, .ExceptionCheck = exception_check,
        .FindClass = find_class, .ThrowNew = throw_new,
        .GetShortArrayRegion = copy_shorts, .GetDoubleArrayRegion = copy_doubles,
        .GetShortArrayElements = open_shorts, .ReleaseShortArrayElements = release_shorts,
        .GetDoubleArrayElements = open_doubles, .ReleaseDoubleArrayElements = release_doubles,
        .GetLongArrayElements = open_longs, .ReleaseLongArrayElements = release_longs,
        .GetFloatArrayElements = open_floats, .ReleaseFloatArrayElements = release_floats,
    };
    JNIEnv env = &functions;
    /* The adapter copies short inputs that are not empty. It opens the outputs and the long inputs. */
    struct { jsize length, offset; int copies, arrays; } cases[] = {{3, 1, 2, 2}, {3, 3, 1, 2}, {300, 298, 1, 3}, {300, 1, 0, 4}};
    for (int i = 0; i < 4; i++) {
        length = cases[i].length;
        jsize offset = cases[i].offset;
        memset(samples, 0, sizeof samples);
        samples[offset - 1] = 99;
        samples[offset] = 6;
        samples[offset + 1] = -8;
        fail_at = -1;
        for (fail_copy = 1; fail_copy <= cases[i].copies; fail_copy++) {
            jlong count = accumulate(&env, offset);
            assert(copied == fail_copy && !opened && !released);
            assert(pending && !thrown && count == 0 && !totals[0] && !levels[0]);
        }
        fail_copy = 0;
        for (fail_at = 0; fail_at <= cases[i].arrays; fail_at++) {
            for (vm_throws = 0; vm_throws <= 1; vm_throws++) {
                jlong count = accumulate(&env, offset);
                assert(copied == cases[i].copies && opened == fail_at && released == fail_at);
                if (fail_at < cases[i].arrays) {
                    assert(pending && count == 0 && !totals[0] && !levels[0]);
                    assert(vm_throws ? !thrown : !strcmp(thrown, "java/lang/OutOfMemoryError"));
                } else if (offset == length) {
                    assert(!pending && count == 0 && !totals[0] && !levels[0]);
                } else {
                    assert(!pending && count == length - offset);
                    assert(totals[0] == 6 && totals[1] == -8 && !totals[2]);
                    assert(levels[0] == 6 && levels[1] == -4 && !levels[2]);
                }
            }
        }
    }
    puts("ok");
}

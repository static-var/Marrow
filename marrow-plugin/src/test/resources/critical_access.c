/*
 * Calls the generated critical_mix adapter with a JNIEnv that rejects every other call while a critical array is open.
 * Prints which access the adapter uses for small arrays. An Android build must never use critical arrays.
 */
#include <assert.h>
#include <jni.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>

JNIEXPORT jlong JNICALL Java_critical_Critical_mix(JNIEnv *, jobject, jshortArray, jint, jshortArray, jint, jintArray);

#ifdef __ANDROID__
enum { SMALL_IS_CRITICAL = 0 };
#else
enum { SMALL_IS_CRITICAL = 1 };
#endif

static jshort left[16], right[16];
static jint out[16];
static jsize sizes[3];
static void *const arrays[3] = {left, right, out};
static void *open[3];
static int depth, critical_opens, ordinary_opens, calls, fail_at, vm_throws;
static int32_t code;
static const char *text;
static jboolean pending;
static const char *thrown;
static char message[256];

/* These replace the functions of the Blood library for the adapter. */
int32_t critical_rt_last_trap_code(void) { return code; }
const char *critical_rt_last_trap_msg(void) { return text; }
void critical_fill(uint8_t *out_ptr, size_t out_len, uint8_t value) { assert(0); }
int64_t critical_mix(
    const int16_t *left_ptr, size_t left_len, const int16_t *right_ptr, size_t right_len, int32_t divisor, int32_t *out_ptr, size_t out_len
) {
    calls++;
    assert(depth == 0 || depth == 3);
    assert(right_len == (size_t)sizes[1] && out_len == (size_t)sizes[2] && divisor == 5 && out_ptr == out);
    if (depth) assert(left_ptr == left + (sizes[0] - left_len) && right_ptr == right);
    if (out_len) out_ptr[0] = 42;
    if (code) text = "trap: bounds_check in f at f.blood:1";
    return INT64_MIN + (int64_t)left_len;
}

static int index_of(void *array) {
    for (int i = 0; i < 3; i++) if (arrays[i] == array) return i;
    assert(0);
}
static void other_call(void) {
    assert(!depth);
    text = "trap: other_call in critical";
}
static jsize array_length(JNIEnv *env, jarray array) { other_call(); assert(!pending); return sizes[index_of(array)]; }
static jboolean same(JNIEnv *env, jobject a, jobject b) { other_call(); assert(!pending); return a == b; }
static jboolean exception_check(JNIEnv *env) { other_call(); return pending; }
static jclass find_class(JNIEnv *env, const char *name) { other_call(); assert(!pending); return (jclass)name; }
static jint throw_new(JNIEnv *env, jclass type, const char *reason) {
    other_call();
    assert(!pending);
    thrown = (const char *)type;
    snprintf(message, sizeof message, "%s", reason);
    pending = JNI_TRUE;
    return 0;
}
static void *open_critical(JNIEnv *env, jarray array, jboolean *copy) {
    assert(!pending);
    if (depth == fail_at) {
        pending = vm_throws;
        return NULL;
    }
    critical_opens++;
    return open[depth++] = array;
}
static void release_critical(JNIEnv *env, jarray array, void *elements, jint mode) {
    assert(depth && open[--depth] == array && elements == array);
    assert(mode == (elements == out ? 0 : JNI_ABORT));
    text = "trap: release in critical";
}
static void copy_shorts(JNIEnv *env, jshortArray array, jsize start, jsize count, jshort *to) {
    other_call();
    memcpy(to, (jshort *)array + start, count * sizeof *to);
}
static jshort *open_shorts(JNIEnv *env, jshortArray array, jboolean *copy) { other_call(); ordinary_opens++; return (jshort *)array; }
static jint *open_ints(JNIEnv *env, jintArray array, jboolean *copy) { other_call(); ordinary_opens++; return (jint *)array; }
static void release_shorts(JNIEnv *env, jshortArray array, jshort *elements, jint mode) { other_call(); ordinary_opens--; }
static void release_ints(JNIEnv *env, jintArray array, jint *elements, jint mode) { other_call(); ordinary_opens--; }

static const struct JNINativeInterface_ functions = {
    .GetArrayLength = array_length, .IsSameObject = same, .ExceptionCheck = exception_check,
    .FindClass = find_class, .ThrowNew = throw_new,
    .GetPrimitiveArrayCritical = open_critical, .ReleasePrimitiveArrayCritical = release_critical,
    .GetShortArrayRegion = copy_shorts,
    .GetShortArrayElements = open_shorts, .ReleaseShortArrayElements = release_shorts,
    .GetIntArrayElements = open_ints, .ReleaseIntArrayElements = release_ints,
};

static jlong mix(void *a, jint offset, void *b, void *c) {
    JNIEnv env = &functions;
    critical_opens = calls = 0;
    pending = JNI_FALSE;
    thrown = NULL;
    message[0] = 0;
    out[0] = 0;
    jlong result = Java_critical_Critical_mix(&env, NULL, a, offset, b, 5, c);
    assert(!depth && !ordinary_opens);
    return result;
}

static void resize(jsize a, jsize b, jsize c) { sizes[0] = a; sizes[1] = b; sizes[2] = c; }

static void expect_call(jint offset, int critical) {
    assert(mix(left, offset, right, out) == INT64_MIN + (sizes[0] - offset));
    assert(calls == 1 && !pending && critical_opens == (critical ? 3 : 0) && out[0] == (sizes[2] ? 42 : 0));
}

static void expect_rejected(const char *type, void *a, jint offset, void *b, void *c) {
    assert(mix(a, offset, b, c) == 0);
    assert(!calls && !critical_opens && pending && !strcmp(thrown, type));
}

int main(void) {
    fail_at = -1;
    /* The limit is 64 bytes for all three arrays. */
    resize(8, 8, 8);
    expect_call(0, SMALL_IS_CRITICAL);
    resize(0, 0, 0);
    expect_call(0, SMALL_IS_CRITICAL);
    resize(8, 8, 9);
    expect_call(0, 0);
    /* The part of an input before the offset counts too. */
    resize(9, 8, 8);
    expect_call(9, 0);
    /* In 32 bits, this total is -8. */
    resize(INT32_MAX, INT32_MAX, INT32_MAX);
    expect_call(0, 0);

    resize(8, 8, 8);
    expect_rejected("java/lang/NullPointerException", NULL, 0, right, out);
    expect_rejected("java/lang/NullPointerException", left, 0, right, NULL);
    expect_rejected("java/lang/IllegalArgumentException", left, -1, right, out);
    expect_rejected("java/lang/IllegalArgumentException", left, 9, right, out);

    for (int large = 0; large <= 1; large++) {
        resize(8, 8, large ? 9 : 8);
        code = 4;
        mix(left, 0, right, out);
        assert(calls == 1 && pending && out[0] == 42 && critical_opens == (SMALL_IS_CRITICAL && !large ? 3 : 0));
        assert(!strcmp(thrown, "java/lang/ArithmeticException"));
        assert(!strcmp(message, "Blood runtime trap: code 4 (bounds_check) in critical_mix"));
        code = 0;
        expect_call(0, SMALL_IS_CRITICAL && !large);
    }

    resize(8, 8, 8);
    for (fail_at = 0; SMALL_IS_CRITICAL && fail_at < 3; fail_at++) {
        for (vm_throws = 0; vm_throws <= 1; vm_throws++) {
            assert(mix(left, 0, right, out) == 0);
            assert(!calls && critical_opens == fail_at && pending && !out[0]);
            assert(vm_throws ? !thrown : !strcmp(thrown, "java/lang/OutOfMemoryError"));
        }
    }
    puts(SMALL_IS_CRITICAL ? "critical" : "ordinary");
}

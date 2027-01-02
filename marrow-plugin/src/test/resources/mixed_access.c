#include <assert.h>
#include <jni.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define NATIVE(type, name) JNIEXPORT type JNICALL Java_probe_Probe_00024_##name
NATIVE(jobject, 1Body__1run)(JNIEnv *, jobject);
NATIVE(jint, 1Scope__1allocate)(JNIEnv *, jobject, jlong, jint);
NATIVE(jlong, 1Scope__1mix_1mixed)(
    JNIEnv *, jobject, jlong, jlong, jlong, jlong, jlong, jlong, jlong, jlong, jbyteArray, jint, jint, jbyteArray, jbyteArray, jint, jint
);

typedef struct { jsize size; jbyte bytes[3000]; } Array;
typedef struct { jlong number, index_or_size; Array *array; } Argument;

static Array left, out, right;
static struct { void *array; jbyte *copy; } open[3];
static int depth, transfers, fail_at, vm_throws, calls;
static jlong moved;
static int32_t code;
static jboolean pending;
static const char *thrown;
static const uint8_t *seen_left, *seen_right;
static uint8_t *seen_out;

int32_t probe_rt_last_trap_code(void) { return code; }
const char *probe_rt_last_trap_msg(void) { return "trap: bounds_check in f at f.blood:1"; }
uint64_t probe_mixed(
    uint64_t base, const uint8_t *left_ptr, size_t left_len, int32_t divisor, uint8_t *out_ptr, size_t out_len,
    const uint8_t *right_ptr, size_t right_len, int32_t last
) {
    calls++;
    assert(!pending && base == 7 && divisor == 5 && last == 9);
    seen_left = left_ptr;
    seen_out = out_ptr;
    seen_right = right_ptr;
    uint64_t total = 0;
    for (size_t i = 0; i < left_len; i++) total += left_ptr[i];
    for (size_t i = 0; i < right_len; i++) total += right_ptr[i];
    for (size_t i = 0; i < out_len; i += 2) out_ptr[i]++;
    return total;
}

static jboolean fails(jboolean throws) {
    assert(!pending);
    if (transfers++ != fail_at) return JNI_FALSE;
    pending = throws;
    return JNI_TRUE;
}
static void copy_region(JNIEnv *env, jbyteArray array, jsize start, jsize length, jbyte *to) {
    assert(start >= 0 && length > 0 && length <= ((Array *)array)->size - start);
    if (fails(JNI_TRUE)) return;
    memcpy(to, ((Array *)array)->bytes + start, length);
    moved += length;
}
static jbyte *open_bytes(JNIEnv *env, jbyteArray array, jboolean *is_copy) {
    if (fails(vm_throws)) return NULL;
    jsize size = ((Array *)array)->size;
    moved += size;
    open[depth].array = array;
    return open[depth++].copy = memcpy(malloc(size), ((Array *)array)->bytes, size);
}
static void release_bytes(JNIEnv *env, jbyteArray array, jbyte *elements, jint mode) {
    assert(depth && open[--depth].array == array && open[depth].copy == elements);
    assert(mode == (calls && array == (void *)&out ? 0 : JNI_ABORT));
    if (mode != JNI_ABORT) {
        memcpy(((Array *)array)->bytes, elements, ((Array *)array)->size);
        moved += ((Array *)array)->size;
    }
    free(elements);
}
static jboolean same(JNIEnv *env, jobject a, jobject b) { assert(!pending); return a == b; }
static jboolean exception_check(JNIEnv *env) { return pending; }
static jclass find_class(JNIEnv *env, const char *name) { assert(!pending); return (jclass)name; }
static jint throw_new(JNIEnv *env, jclass type, const char *message) {
    assert(!pending && (calls || !depth));
    thrown = (const char *)type;
    pending = JNI_TRUE;
    return 0;
}

static void fill(Array *array, jsize size) {
    array->size = size;
    for (int i = 0; i < 3000; i++) array->bytes[i] = (jbyte)(i % 50);
}
static Argument whole(Array *array) { return (Argument){0, array->size, array}; }

static jlong mix(JNIEnv *env, jlong scope, Argument a, jint a_offset, Argument b, Argument c, jint c_offset) {
    depth = transfers = calls = 0;
    moved = 0;
    pending = JNI_FALSE;
    thrown = NULL;
    jlong result = Java_probe_Probe_00024_1Scope__1mix_1mixed(
        env, NULL, scope, a.number, a.index_or_size, b.number, b.index_or_size, c.number, c.index_or_size,
        7, (jbyteArray)a.array, a_offset, 5, (jbyteArray)b.array, (jbyteArray)c.array, c_offset, 9
    );
    assert(!depth);
    return result;
}

static void expect_rejected(JNIEnv *env, const char *type, jlong scope, Argument a, jint a_offset, Argument b, Argument c) {
    assert(mix(env, scope, a, a_offset, b, c, 0) == 0);
    assert(pending && !strcmp(thrown, type) && !transfers && !calls);
}

static jobject block(JNIEnv *env, jobject self, jmethodID apply, ...) {
    va_list arguments;
    va_start(arguments, apply);
    jlong scope = va_arg(arguments, jlong);
    va_end(arguments);
    Argument resident = {scope, Java_probe_Probe_00024_1Scope__1allocate(env, NULL, scope, 2000), NULL};
    Argument other = {scope, Java_probe_Probe_00024_1Scope__1allocate(env, NULL, scope, 2000), NULL};

    struct { jsize left, offset, out, right; int transfers; jlong moved; } cases[] = {
        {5, 2, 3, 4, 3, 3 + 2 * 3 + 4}, {2000, 1, 2500, 3000, 3, 2000 + 2 * 2500 + 3000}, {1000, 0, 1, 1000, 3, 1000 + 2 * 1 + 1000},
        {5, 5, 3, 0, 1, 2 * 3}, {5, 0, 0, 2000, 2, 5 + 2000}, {0, 0, 0, 0, 0, 0},
    };
    for (int i = 0; i < 6; i++) {
        fill(&left, cases[i].left);
        fill(&right, cases[i].right);
        jlong total = 0;
        for (int k = cases[i].offset; k < left.size; k++) total += left.bytes[k];
        for (int k = 0; k < right.size; k++) total += right.bytes[k];
        for (fail_at = cases[i].transfers; fail_at >= 0; fail_at--) for (vm_throws = 0; vm_throws <= 1; vm_throws++) {
            fill(&out, cases[i].out);
            jboolean succeeds = fail_at == cases[i].transfers;
            assert(mix(env, scope, whole(&left), cases[i].offset, whole(&out), whole(&right), 0) == (succeeds ? total : 0));
            assert(calls == succeeds && pending == !succeeds && (!thrown || !strcmp(thrown, "java/lang/OutOfMemoryError")));
            for (int k = 0; k < 3000; k++) assert(out.bytes[k] == k % 50 + (succeeds && k < out.size && k % 2 == 0));
            if (succeeds) assert(transfers == cases[i].transfers && moved == cases[i].moved);
        }
    }

    fail_at = -1;
    fill(&left, 2000);
    fill(&out, 2000);
    mix(env, scope, whole(&left), 1999, resident, whole(&left), 0);
    assert(calls == 1 && transfers == 2);
    const uint8_t *storage = seen_out;
    mix(env, scope, resident, 3, whole(&out), resident, 2000);
    assert(calls == 1 && transfers == 1 && seen_left == storage + 3 && seen_right == storage + 2000);

    for (int i = 0; i < 3; i++) {
        jint offset = (jint[]){-1, 2001, INT32_MIN}[i];
        expect_rejected(env, "java/lang/IllegalArgumentException", scope, whole(&left), offset, resident, whole(&left));
        expect_rejected(env, "java/lang/IllegalArgumentException", scope, resident, offset, whole(&out), resident);
    }
    expect_rejected(env, "java/lang/IllegalArgumentException", scope, whole(&out), 0, whole(&out), resident);
    expect_rejected(env, "java/lang/IllegalArgumentException", scope, resident, 0, resident, whole(&left));
    expect_rejected(env, "java/lang/IllegalStateException", scope + 1, whole(&left), 0, resident, other);
    expect_rejected(env, "java/lang/IllegalStateException", scope, whole(&left), 0, (Argument){scope + 1, 0, NULL}, other);

    code = 4;
    fill(&out, 2000);
    mix(env, scope, whole(&left), 0, whole(&out), other, 0);
    assert(calls == 1 && pending && !strcmp(thrown, "java/lang/ArithmeticException") && out.bytes[1998] == 1998 % 50 + 1);
    code = 0;
    expect_rejected(env, "java/lang/IllegalStateException", scope, whole(&left), 0, whole(&out), other);
    pending = JNI_FALSE;
    return NULL;
}

static jclass object_class(JNIEnv *env, jobject object) { return (jclass)object; }
static jmethodID method(JNIEnv *env, jclass type, const char *name, const char *signature) { return (jmethodID)name; }

int main(void) {
    struct JNINativeInterface_ functions = {
        .ExceptionCheck = exception_check, .FindClass = find_class, .ThrowNew = throw_new, .IsSameObject = same,
        .GetObjectClass = object_class, .GetMethodID = method, .CallObjectMethod = block, .GetByteArrayRegion = copy_region,
        .GetByteArrayElements = open_bytes, .ReleaseByteArrayElements = release_bytes,
    };
    JNIEnv env = &functions;
    Java_probe_Probe_00024_1Body__1run(&env, (jobject)"block");
    puts("ok");
}

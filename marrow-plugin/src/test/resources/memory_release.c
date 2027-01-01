#include <assert.h>
#include <jni.h>
#include <malloc/malloc.h>
#include <stdarg.h>
#include <stdio.h>
#include <string.h>

#define NATIVE(type, name) JNIEXPORT type JNICALL Java_probe_Probe_00024_##name
NATIVE(jobject, 1Body__1run)(JNIEnv *, jobject);
NATIVE(jint, 1Scope__1allocate)(JNIEnv *, jobject, jlong, jint);
NATIVE(jbyte, 1Buffer__1get)(JNIEnv *, jobject, jlong, jint, jint);
NATIVE(void, 1Buffer__1set)(JNIEnv *, jobject, jlong, jint, jint, jbyte);

enum { SCOPES = 2, BUFFERS = 20, TABLE_RESIZES = 2, EXPECTED_ALLOCATIONS = SCOPES * (BUFFERS + TABLE_RESIZES) };

static int live, allocations, fail_at, depth, throws, class_lookups, method_lookups;
static jboolean pending;
static const char *thrown;
static jlong last;

static int fails(void) { return allocations++ == fail_at; }
void *calloc(size_t count, size_t size) {
    void *memory = fails() ? NULL : malloc_zone_calloc(malloc_default_zone(), count, size);
    live += memory != NULL;
    return memory;
}
void *realloc(void *old, size_t size) {
    void *memory = fails() ? NULL : malloc_zone_realloc(malloc_default_zone(), old, size);
    live += memory && !old;
    return memory;
}
void free(void *memory) {
    if (!memory) return;
    live--;
    malloc_zone_free(malloc_default_zone(), memory);
}

static jboolean exception_check(JNIEnv *env) { return pending; }
static jclass find_class(JNIEnv *env, const char *name) { assert(!pending); return (jclass)name; }
static jint throw_new(JNIEnv *env, jclass type, const char *message) {
    assert(!pending);
    thrown = (const char *)type;
    pending = JNI_TRUE;
    return 0;
}
static jclass object_class(JNIEnv *env, jobject object) {
    assert(!pending);
    pending = !class_lookups++;
    return pending ? NULL : (jclass)object;
}
static void simulate_lookup_on_another_thread(JNIEnv *env, jobject body) { Java_probe_Probe_00024_1Body__1run(env, body); }
static jmethodID method(JNIEnv *env, jclass type, const char *name, const char *signature) {
    assert(!pending && !strcmp(name, "apply") && !strcmp(signature, "(J)Ljava/lang/Object;") && method_lookups < 2);
    if (method_lookups++) return (jmethodID)name;
    simulate_lookup_on_another_thread(env, (jobject)type);
    pending = JNI_TRUE;
    return NULL;
}

static jobject block(JNIEnv *env, jobject self, jmethodID apply, ...) {
    va_list arguments;
    va_start(arguments, apply);
    jlong scope = last = va_arg(arguments, jlong);
    va_end(arguments);
    assert(apply && !pending);
    for (int i = 0; i < BUFFERS; i++) {
        jint index = Java_probe_Probe_00024_1Scope__1allocate(env, NULL, scope, i);
        if (pending) {
            assert(!strcmp(thrown, "java/lang/OutOfMemoryError"));
            pending = JNI_FALSE;
            index = Java_probe_Probe_00024_1Scope__1allocate(env, NULL, scope, i);
        }
        assert(!pending && index == i);
        if (i) Java_probe_Probe_00024_1Buffer__1set(env, NULL, scope, index, i - 1, i);
    }
    if (!depth++) {
        int before = live;
        Java_probe_Probe_00024_1Body__1run(env, self);
        assert(live == before && pending == throws);
        pending = JNI_FALSE;
    }
    for (int i = 1; i < BUFFERS; i++) assert(Java_probe_Probe_00024_1Buffer__1get(env, NULL, scope, i, i - 1) == i);
    pending = throws;
    return NULL;
}

int main(void) {
    struct JNINativeInterface_ functions = {
        .ExceptionCheck = exception_check, .FindClass = find_class, .ThrowNew = throw_new,
        .GetObjectClass = object_class, .GetMethodID = method, .CallObjectMethod = block,
    };
    JNIEnv env = &functions;
    fail_at = -1;
    Java_probe_Probe_00024_1Body__1run(&env, (jobject)"block");
    assert(pending && !depth && !allocations);
    pending = JNI_FALSE;
    Java_probe_Probe_00024_1Body__1run(&env, (jobject)"block");
    assert(pending && depth == SCOPES && !live);
    for (throws = 0; throws <= 1; throws++) {
        for (fail_at = -1; fail_at < EXPECTED_ALLOCATIONS; fail_at++) {
            allocations = depth = live = 0;
            pending = JNI_FALSE;
            Java_probe_Probe_00024_1Body__1run(&env, (jobject)"block");
            assert(depth == SCOPES && allocations == EXPECTED_ALLOCATIONS + (fail_at >= 0) && pending == throws && !live);
            pending = JNI_FALSE;
            Java_probe_Probe_00024_1Buffer__1get(&env, NULL, last, 1, 0);
            assert(pending && !strcmp(thrown, "java/lang/IllegalStateException"));
        }
    }
    puts("ok");
}

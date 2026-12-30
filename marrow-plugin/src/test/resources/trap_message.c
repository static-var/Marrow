/* Calls the generated probe_halve_i8 adapter with trap texts that Blood does not write. Every later JNI call replaces the text. */
#include <assert.h>
#include <jni.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>

JNIEXPORT void JNICALL Java_probe_Probe_halveByte(JNIEnv *, jobject, jbyteArray, jint, jbyteArray);

static int32_t code;
static const char *text;
static int opened, released;
static jboolean pending;
static char thrown[512];
static jbyte values[2000], out[2000];

/* These replace the functions of the Blood library for the adapter. */
int32_t probe_rt_last_trap_code(void) { return code; }
const char *probe_rt_last_trap_msg(void) { return text; }

static void other_call(void) { text = "trap: other_call in probe"; }
static jsize array_length(JNIEnv *env, jarray array) { return sizeof values; }
static jboolean same(JNIEnv *env, jobject a, jobject b) { return a == b; }
static jboolean exception_check(JNIEnv *env) { other_call(); return pending; }
static jclass find_class(JNIEnv *env, const char *name) {
    assert(!pending && !strcmp(name, "java/lang/ArithmeticException"));
    other_call();
    return (jclass)name;
}
static jint throw_new(JNIEnv *env, jclass type, const char *message) {
    assert(!pending);
    pending = JNI_TRUE;
    snprintf(thrown, sizeof thrown, "%s", message);
    return 0;
}
static jbyte *open_bytes(JNIEnv *env, jbyteArray array, jboolean *copy) { opened++; return (jbyte *)array; }
static void release_bytes(JNIEnv *env, jbyteArray array, jbyte *elements, jint mode) {
    assert((jbyte *)array == elements && mode == (elements == out ? 0 : JNI_ABORT));
    other_call();
    released++;
}

static void expect(int32_t trap, const char *trap_text, const char *message) {
    struct JNINativeInterface_ functions = {
        .GetArrayLength = array_length, .IsSameObject = same, .ExceptionCheck = exception_check,
        .FindClass = find_class, .ThrowNew = throw_new,
        .GetByteArrayElements = open_bytes, .ReleaseByteArrayElements = release_bytes,
    };
    JNIEnv env = &functions;
    code = trap;
    text = trap_text;
    opened = released = 0;
    pending = JNI_FALSE;
    thrown[0] = 0;
    Java_probe_Probe_halveByte(&env, NULL, (jbyteArray)values, 0, (jbyteArray)out);
    assert(opened == 2 && released == 2 && pending == (trap != 0));
    if (strcmp(thrown, message)) {
        printf("text:     %s\nexpected: %s\nfound:    %s\n", trap_text ? trap_text : "NULL", message, thrown);
        assert(0);
    }
}

int main(void) {
    const char *plain = "Blood runtime trap: code 7 in probe_halve_i8";
    expect(0, "trap: bounds_check in f at f.blood:1", "");
    expect(4, "trap: bounds_check in f at /Users/me/f.blood:1", "Blood runtime trap: code 4 (bounds_check) in probe_halve_i8");
    expect(INT32_MIN, "trap: utf8_boundary in f (expr -1)", "Blood runtime trap: code -2147483648 (utf8_boundary) in probe_halve_i8");
    expect(7, NULL, plain);
    expect(7, "", plain);
    expect(7, "trap: ", plain);
    expect(7, "trap:  in f", plain);
    expect(7, "trap: truncated", plain);
    expect(7, "/Users/me/f.blood in f", plain);
    expect(7, "trap: /Users/me/f.blood in f", plain);
    expect(7, "trap: %s%n in f", plain);
    expect(7, "trap: \xC3\xA9\xFF in f", plain);
    char longest[] = "trap: 0123456789012345678901234567890123456789012345678901234567890123x in f";
    expect(7, longest, plain);
    puts("ok");
}

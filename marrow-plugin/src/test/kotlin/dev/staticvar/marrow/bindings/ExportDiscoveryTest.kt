package dev.staticvar.marrow.bindings

import dev.staticvar.marrow.bindings.Parameter.ReadSlice
import dev.staticvar.marrow.bindings.Parameter.Value
import dev.staticvar.marrow.bindings.Parameter.WriteSlice
import dev.staticvar.marrow.bindings.Scalar.INT32
import dev.staticvar.marrow.bindings.Scalar.UINT64
import dev.staticvar.marrow.bindings.Scalar.UINT8
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** [GeneratedBindingsTest] discovers the exports of the other packages from the headers that Blood emits. */
class ExportDiscoveryTest {
    private val demo = BindingRequest("demo", "demo")

    @Test fun bindsEveryExportWithDefaultNames() {
        val expected = listOf(divide, grayscale.copy(parameters = listOf(ReadSlice("rgb", UINT8), WriteSlice("gray", UINT8))))
        assertEquals(
            BindingSpec("marrow", "app", "Marrow", expected),
            BindingRequest("marrow", "app").resolve(resource("headers/marrow.h").readText()),
        )
    }

    @Test fun derivesKotlinNamesAndKeepsParameterNames() {
        val names = mapOf(
            "demo_and_not" to "andNot",
            "demo_a__b_2_" to "aB2",
            "demo_demo_x" to "demoX",
            "democracy_vote" to "democracyVote",
            "other" to "other",
            "demo_hash_code" to "hashCode",
        )
        val spec = demo.resolve(header(*names.keys.map { "extern void $it(int32_t snake_case, int32_t register_);" }.toTypedArray()))
        assertEquals(names, spec.functions.associate { it.symbol to it.kotlinName })
        for (function in spec.functions) assertEquals(listOf(Value("snake_case", INT32), Value("register_", INT32)), function.parameters)
    }

    @Test fun namesDeriveFromThePackageWithOrWithoutThePrefixInTheSymbol() {
        val request = BindingRequest("image_processor", "app")
        fun resolve(request: BindingRequest, vararg symbols: String) = request.resolve(
            header(*symbols.map { "extern void $it(void);" }.toTypedArray()).replace("demo_rt_", "image_processor_rt_"),
        )
        for ((symbol, name) in listOf(
            "image_processor_apply_blur" to "applyBlur",
            "apply_blur" to "applyBlur",
            "image_apply_blur" to "imageApplyBlur",
        )) {
            val expected = BindingSpec("image_processor", "app", "ImageProcessor", listOf(BoundFunction(symbol, name, emptyList())))
            assertEquals(expected, resolve(request, symbol))
        }

        val both = arrayOf("image_processor_apply_blur", "apply_blur")
        assertContains(
            failure { resolve(request, *both) },
            "'applyBlur' repeated in 'image_processor' for apply_blur, image_processor_apply_blur",
        )
        val renamed = resolve(request.copy(objectName = "Filters", settings = mapOf("apply_blur" to ExportSettings("blur"))), *both)
        assertEquals("Filters", renamed.objectName)
        assertEquals(mapOf("apply_blur" to "blur", both[0] to "applyBlur"), renamed.functions.associate { it.symbol to it.kotlinName })
    }

    @Test fun appliesSettings() {
        val settings = mapOf(
            "demo_tidy" to ExportSettings("clean", TextOverload.TRANSFORM, jvmCriticalMaxBytes = 100),
            "demo_sum" to ExportSettings(offsets = setOf("b")),
        )
        val spec = demo.copy(settings = settings, excluded = setOf("demo_each")).resolve(
            header(
                "extern void demo_each(blood_cfn_t visit);",
                "extern uint64_t demo_tidy(const uint8_t *text_ptr, size_t text_len, uint8_t *out_ptr, size_t out_len);",
                "extern void demo_sum(const uint8_t *a_ptr, size_t a_len, const uint8_t *b_ptr, size_t b_len);",
            ),
        )
        assertEquals(
            listOf(
                BoundFunction("demo_sum", "sum", listOf(ReadSlice("a", UINT8), ReadSlice("b", UINT8, offset = true))),
                BoundFunction("demo_tidy", "clean", listOf(ReadSlice("text", UINT8), WriteSlice("out", UINT8)), UINT64, TextOverload.TRANSFORM, 100),
            ),
            spec.functions,
        )
    }

    @Test fun reportsEveryUnsupportedExport() {
        val unsupported = mapOf(
            "demo_cfn" to "extern void demo_cfn(const uint8_t *text_ptr, size_t text_len, blood_cfn_t visit, void *context);",
            "demo_color" to "extern int32_t demo_color(Color c);",
            "demo_flags" to "extern uint64_t demo_flags(const bool *f_ptr, size_t f_len);",
            "demo_half" to "extern blood_f16 demo_half(blood_f16 x);",
            "demo_make" to "extern Point demo_make(int32_t x);",
            "demo_out" to "extern void demo_out(int32_t *x);",
            "demo_point" to "extern int32_t demo_point(const Point *p);",
            "demo_points" to "extern uint64_t demo_points(const Point *f_ptr, size_t f_len);",
            "demo_size" to "extern int32_t demo_size(size_t n_len);",
            "demo_text" to "extern const char *demo_text(void);",
            // A slice needs the length with its own name, directly after the pointer.
            "demo_other_length" to "extern void demo_other_length(uint8_t *a_ptr, size_t b_len);",
            "demo_late_length" to "extern void demo_late_length(uint8_t *a_ptr, int32_t b, size_t a_len);",
            "demo_no_length" to "extern void demo_no_length(uint8_t *a_ptr);",
            "demo_const" to "extern void demo_const(const int32_t a);",
            "demo_layout" to "extern void  demo_layout(int32_t a);",
            "demo_unused" to "extern void demo_unused(int32_t _unused);",
            "demo_fun" to "extern void demo_fun(void);",
            "demo_" to "extern void demo_(void);",
            "demo_to_string" to "extern uint64_t demo_to_string(void);",
            "demo_wait" to "extern void demo_wait(uint64_t a);",
            "demo_rt_new_helper" to "extern void demo_rt_new_helper(void);",
        )
        val supported = "extern void demo_ok(void);"
        val header = header(supported, *unsupported.values.toTypedArray())
        val message = failure { demo.resolve(header) }
        for ((symbol, declaration) in unsupported) {
            assertContains(message, "  $symbol: ")
            assertContains(message, "add exclude(\"$symbol\")", ignoreCase = true)
            assertContains(message, declaration)
        }
        assertContains(message, "demo_out: Marrow does not support the argument 'int32_t *x'")
        assertEquals(listOf("demo_ok"), demo.copy(excluded = unsupported.keys).resolve(header).functions.map { it.symbol })
    }

    @Test fun rejectsKotlinNamesThatCollide() {
        val header = header("extern void demo_a_b(void);", "extern void demo_a__b(void);")
        assertContains(failure { demo.resolve(header) }, "'aB' repeated in 'demo' for demo_a__b, demo_a_b")
        demo.copy(settings = mapOf("demo_a_b" to ExportSettings("other"))).resolve(header)
    }

    @Test fun rejectsSettingsThatDoNotApply() {
        val header = header("extern int32_t demo_a(const int8_t *in_ptr, size_t in_len, uint8_t *out_ptr, size_t out_len, int32_t n);")
        demo.copy(settings = mapOf("demo_a" to ExportSettings(offsets = setOf("in")))).resolve(header)
        for (settings in listOf(
            ExportSettings(offsets = setOf("out")),
            ExportSettings(offsets = setOf("n")),
            ExportSettings(offsets = setOf("missing")),
            ExportSettings(text = TextOverload.INPUT),
            ExportSettings(text = TextOverload.TRANSFORM),
            ExportSettings(kotlinName = "a b"),
        )) {
            assertContains(failure { demo.copy(settings = mapOf("demo_a" to settings)).resolve(header) }, "demo_a: ")
        }
        val scalar = header("extern int32_t demo_b(int32_t n);")
        assertContains(
            failure { demo.copy(settings = mapOf("demo_b" to ExportSettings(jvmCriticalMaxBytes = 1))).resolve(scalar) },
            "demo_b: jvmCritical in 'demo_b' needs at least one slice",
        )
        for (symbol in listOf("demo_gone", "a", "demo_rt_last_trap_code")) {
            assertContains(failure { demo.copy(settings = mapOf(symbol to ExportSettings())).resolve(header) }, "$symbol: ")
        }
        failure { demo.copy(settings = mapOf("demo_a" to ExportSettings()), excluded = setOf("demo_a")) }
    }

    @Test fun acceptsAnotherTargetOnlyWithTheSameExports() {
        val add = "extern int32_t demo_add(int32_t a, int32_t b);"
        val stop = "extern void demo_stop(void);"
        val callback = "extern void demo_visit(blood_cfn_t visit);"
        val shared = header(add, stop)
        fun BindingRequest.check(other: String) = resolve(shared).checkSameExports(resolve(other))
        demo.check(header(stop, add))
        for ((symbol, other) in listOf(
            "demo_stop" to header(add),
            "demo_extra" to header(add, stop, "extern void demo_extra(void);"),
            "demo_add" to header("extern int32_t demo_add(int32_t a, uint32_t b);", stop),
            "demo_add" to header("extern int32_t demo_add(int32_t b, int32_t a);", stop),
            "demo_visit" to header(add, stop, callback),
        )) {
            assertContains(failure(other) { demo.check(other) }, "  $symbol")
            demo.copy(excluded = setOf(symbol)).check(other)
        }
    }

    @Test fun rejectsAPackageWithoutFunctions() {
        failure { demo.resolve(header()) }
        failure { demo.copy(excluded = setOf("demo_a")).resolve(header("extern void demo_a(void);")) }
    }

    @Test fun rejectsRepeatedDeclarations() {
        val valid = "extern void demo_a(void);"
        for (line in listOf(valid, "extern int32_t demo_a(int32_t a);")) {
            assertContains(failure(line) { demo.resolve(header(valid, line)) }, "repeats declarations: demo_a")
        }
    }

    @Test fun rejectsHeadersThatItCannotRead() {
        for (text in listOf(
            "void demo_b(void);",
            "  extern void demo_b(void);",
            "extern void demo_b(void)",
            "extern void demo_b(void); extern void demo_c(void);",
            "extern demo_b(void);",
            "extern void demo_b(\n    int32_t a);",
            "extern void demo_b(void (*visit)(void));",
            "BLOOD_API void demo_b(void);",
            "static inline void demo_b(void) {\n}",
            "typedef struct Open {\n    int32_t x;\nextern void demo_b(void);\n} Open;",
            "typedef struct Open {\n    extern void demo_b(void);\n} Open;",
            "typedef struct Foo {\n    int32_t x;\n} Foo; extern void demo_b(void);",
            "typedef union Foo {\n    int32_t x;\n} Foo; extern void demo_b(void);",
            "typedef struct Foo {\n    int32_t x;\n    } Foo;\n    extern void demo_b(void);\n    typedef struct Bar {\n    int32_t x;\n} Bar;",
            "typedef struct Foo {\n    union {\n        int32_t x;\n    } payload; } Foo; extern void demo_b(void); struct Bar {\n    int32_t x;\n} Bar;",
            "typedef uint8_t Color; extern void demo_b(void);",
            "typedef uint8_t Color; extern void demo_b(void); enum {\n    Color_Blue = 0\n};",
            "enum {\n    Color_Blue = 0\n}; extern void demo_b(void);",
            "enum {\n    Color_Blue = 0\n} demo_b(void);",
            "enum Color demo_b(void) {\n    return 0;\n};",
            "_Static_assert(1, \"ok\"); extern void demo_b(void);",
            "static_assert(1, \"ok\"); extern void demo_b(void);",
        )) {
            assertContains(failure(text) { demo.resolve(header("extern void demo_a(void);", text)) }, "Marrow cannot read this line")
        }
    }

    @Test fun rejectsAFunctionThatOverridesTheJavaFinalizer() {
        val header = header("extern void demo_finalize(void);")
        assertContains(failure { demo.resolve(header) }, "demo_finalize: Every Kotlin or Java object has a function 'finalize'")
        val renamed = demo.copy(settings = mapOf("demo_finalize" to ExportSettings("finish"))).resolve(header)
        assertEquals(listOf(BoundFunction("demo_finalize", "finish", emptyList())), renamed.functions)

        // The JVM calls only finalize()V.
        val others = header("extern int32_t demo_finalize(void);")
        assertEquals(listOf(BoundFunction("demo_finalize", "finalize", emptyList(), INT32)), demo.resolve(others).functions)
    }

    @Test fun rejectsAnotherRuntime() {
        val header = header("extern void demo_a(void);")
        demo.resolve(header)
        for (helper in listOf("thread_enter", "thread_leave", "last_trap_code", "last_trap_msg", "cdylib_last_trap")) {
            assertContains(failure { demo.resolve(header.lines().filterNot { helper in it }.joinToString("\n")) }, "demo_rt_$helper(void);")
        }
        failure { demo.resolve(header.replace("int32_t demo_rt_last_trap_code", "int64_t demo_rt_last_trap_code")) }
        failure { demo.copy(library = "other").resolve(header) }
    }

    @Test fun headerForTheWebHasNoRuntime() {
        val native = header("extern void demo_a(void);")
        val web = native.lines().filterNot { it.startsWith("extern") && "demo_rt_" in it }.joinToString("\n")
        assertEquals(demo.resolve(native), demo.resolve(web, web = true))
        // For the web, Blood lets a package export these names.
        assertContains(failure { demo.resolve(native, web = true) }, "demo_rt_last_trap_code: Blood reserves this name for its runtime")
    }

    private fun failure(input: String? = null, resolve: () -> Unit) = assertFailsWith<IllegalArgumentException>(input) { resolve() }.message!!

    /** A header with the types that Blood 0.0.26 and 0.0.27 declare for enums, structs, unions, vectors and callbacks. */
    private fun header(vararg exports: String) = """
/* Generated by blood build --cdylib|--staticlib --emit-header. Do not edit. */
/* Pointer aliasing contract:
   - `extern` callbacks. */
#ifndef DEMO_RT_DEMO_H
#define DEMO_RT_DEMO_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef void (*blood_cfn_t)(void);
#if defined(__clang__)
typedef float blood_simd_f32x4 __attribute__((ext_vector_type(4)));
#elif defined(_MSC_VER) && defined(_M_ARM64)
typedef __n128 blood_simd_f32x4;
#endif

typedef uint8_t Color;
enum {
    Color_Red = 0,
    Color_Green = 1
};
#if defined(__cplusplus)
static_assert(sizeof(Color) == 1, "Color size mismatch");
#else
_Static_assert(sizeof(Color) == 1, "Color size mismatch");
#endif

typedef struct Shape {
    Color tag;
    union {
        int32_t Circle;
        float Box;
    } payload;
} Shape;

typedef union Bits {
    uint32_t i;
    float f;
} Bits;

typedef struct BLOOD_ALIGN(16) Wide {
    const uint8_t *p;
    _Alignas(32) int32_t cells[4];
    blood_simd_f32x4 rect;
} Wide;

${exports.joinToString("\n")}

/* Embedding runtime: a foreign thread registers its exit hook. */
extern int32_t demo_rt_thread_enter(void);
extern void demo_rt_thread_leave(void);
extern int32_t demo_rt_last_trap_code(void);
extern const char *demo_rt_last_trap_msg(void);
extern int32_t demo_rt_cdylib_last_trap(void);

#ifdef __cplusplus
}
#endif

#endif /* DEMO_RT_DEMO_H */
"""
}

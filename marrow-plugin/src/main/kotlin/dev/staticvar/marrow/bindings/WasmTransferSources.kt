package dev.staticvar.marrow.bindings

private const val PAGE_BYTES = 8_192
private const val BLOCK_BYTES = 128
private const val WORD_BYTES = 8
private const val BLOCK_WORDS = BLOCK_BYTES / WORD_BYTES

/** From this size, a page takes less time than a call for each byte in Node.js, Chrome and JavaScriptCore. */
private const val PAGED_COPY_BYTES = 64

private const val PAGE_ONLY = 0

/**
 * JavaScript cannot read an array of Kotlin/Wasm, and the linear memory of Kotlin would need a cleanup, which a full stack can
 * prevent. So a scoped copy goes through a page that only the binding can reach.
 *
 * `_eachPage` calls its action in two places. Binaryen moves a function with one call into its caller, and V8 optimizes that
 * caller only once. After many short copies, it would do so before the loop over the blocks ever ran.
 */
internal val wasmJsTransferSource get() = """
    private fun _copyFrom(_state: _JsAny, _pointer: _Int, _source: _ByteArray) {
        val _size = _source.size
        if (_size < $PAGED_COPY_BYTES) {
            for (_i in 0..<_size) _setByte(_state, _pointer, _size, _i, _source[_i].toInt())
            return
        }
        val _memory = _scopeMemory(_state)
        _eachPage(_size) { _start, _length -> _pushPage(_memory, _pointer + _start, _source, _start, _length) }
    }

    private fun _copyInto(_state: _JsAny, _pointer: _Int, _destination: _ByteArray, _size: _Int) {
        if (_size < $PAGED_COPY_BYTES) {
            for (_i in 0..<_size) _destination[_i] = _getByte(_state, _pointer, _size, _i).toByte()
            return
        }
        val _memory = _scopeMemory(_state)
        _eachPage(_size) { _start, _length -> _pullPage(_memory, _pointer + _start, _destination, _start, _length) }
    }

    private fun _scopeMemory(_state: _JsAny): _JsAny =
        _js("_state.owner.blood.exports.memory")

    private inline fun _eachPage(_size: _Int, _action: (_Int, _Int) -> _Unit) {
        var _start = 0
        while (_size - _start > $PAGE_BYTES) {
            _action(_start, $PAGE_BYTES)
            _start += $PAGE_BYTES
        }
        _action(_start, _size - _start)
    }

    private fun _pushPage(_memory: _JsAny, _pointer: _Int, _source: _ByteArray, _start: _Int, _length: _Int) {
        val _block = _ByteArray($BLOCK_BYTES)
        var _at = 0
        while (_at < _length) {
            val _end = if (_length - _at < $BLOCK_BYTES) _length else _at + $BLOCK_BYTES
            _source._copyInto(_block, 0, _start + _at, _start + _end)
            _push(
                null, _at, $PAGE_ONLY,
                ${(0..<BLOCK_BYTES step 8).joinToString(",\n                ") { start -> "_block._eight(${List(8) { start + it }.joinToString()})" }},
            )
            _at += $BLOCK_BYTES
        }
        _push(_memory, _pointer, _length, ${List(BLOCK_WORDS) { 0 }.joinToString()})
    }

    private fun _pullPage(_memory: _JsAny, _pointer: _Int, _destination: _ByteArray, _start: _Int, _length: _Int) {
        _pull(_memory, _pointer, _length)
        val _block = _ByteArray($BLOCK_BYTES)
        var _at = 0
        while (_at < _length) {
            _eachEight { _a, _b, _c, _d, _e, _f, _g, _h ->
                val _value = _pull(null, _at + _a, $PAGE_ONLY)
                val _low = _value.toInt()
                val _high = (_value shr 32).toInt()
                _block._put(_a, _low)
                _block._put(_b, _low shr 8)
                _block._put(_c, _low shr 16)
                _block._put(_d, _low shr 24)
                _block._put(_e, _high)
                _block._put(_f, _high shr 8)
                _block._put(_g, _high shr 16)
                _block._put(_h, _high shr 24)
            }
            val _validBytes = if (_length - _at < $BLOCK_BYTES) _length - _at else $BLOCK_BYTES
            _block._copyInto(_destination, _start + _at, 0, _validBytes)
            _at += $BLOCK_BYTES
        }
    }

    @kotlin.Suppress("NOTHING_TO_INLINE")
    private inline fun _ByteArray._four(_a: _Int, _b: _Int, _c: _Int, _d: _Int): _Int =
        (_at(_a) and 255) or ((_at(_b) and 255) shl 8) or ((_at(_c) and 255) shl 16) or (_at(_d) shl 24)

    @kotlin.Suppress("NOTHING_TO_INLINE")
    private inline fun _ByteArray._eight(_a: _Int, _b: _Int, _c: _Int, _d: _Int, _e: _Int, _f: _Int, _g: _Int, _h: _Int): _Long =
        (_four(_a, _b, _c, _d).toLong() and 0xFFFFFFFF) or (_four(_e, _f, _g, _h).toLong() shl 32)

    private inline fun _eachEight(_action: (_Int, _Int, _Int, _Int, _Int, _Int, _Int, _Int) -> _Unit) {
        ${(0..<BLOCK_BYTES step 8).joinToString("\n        ") { start -> "_action(${List(8) { start + it }.joinToString()})" }}
    }

    ${pageFunction(pushModule(), pushMover())}
    private external fun _push(_memory: _JsAny?, _at: _Int, _length: _Int, ${List(BLOCK_WORDS) { "_word$it: _Long" }.joinToString()})

    ${pageFunction(pullModule(), pullMover())}
    private external fun _pull(_memory: _JsAny?, _at: _Int, _length: _Int): _Long
"""

/**
 * JavaScript evaluates the expression once, when the program starts. Its value is the function of the module itself, so Kotlin
 * calls it without JavaScript in between.
 *
 * Chrome has room for about 125 memories in one tab, with all its frames and workers, and an empty memory counts too. So the page
 * is an array of the garbage collector, and only Blood has a memory.
 */
private fun pageFunction(page: List<Int>, mover: List<Int>) = """@kotlin.JsFun($TRIPLE_QUOTES(() => {
        const instantiate = (bytes, m) => new WebAssembly.Instance(new WebAssembly.Module(new Uint8Array(bytes)), { m }).exports.run;
        const movers = new WeakMap();
        const move = (memory, at, length, page) => {
            if (!movers.has(memory)) movers.set(memory, instantiate([${mover.joinToString(",")}], { memory }));
            movers.get(memory)(page, at, length);
        };
        return instantiate([${page.joinToString(",")}], { move });
    })()$TRIPLE_QUOTES)"""

private fun pushModule() = pageModule(
    words = BLOCK_WORDS,
    result = null,
    code = "local.get $LENGTH if $MOVE_PAGE return end " + List(BLOCK_WORDS) {
        "global.get 0 local.get $AT $TO_WORDS i32.const $it i32.add local.get ${FIRST_WORD + it} array.set 0"
    }.joinToString(" "),
)

private fun pullModule() = pageModule(
    words = 0,
    result = I64,
    code = "local.get $LENGTH if $MOVE_PAGE i64.const 0 return end global.get 0 local.get $AT $TO_WORDS array.get 0",
)

private fun pushMover() = moverModule(
    eachWord { "$ADDRESS $WORD i32.const $it i32.add array.get 0 i64.store ${it * WORD_BYTES}" },
    eachStep(1, "$ADDRESS $WORD array.get 0 local.get $DONE $TO_BITS i64.shr_u i64.store8 0"),
)

/** The memory can end with the last byte. So the last word ends there too, and the shift removes the bytes before it. */
private fun pullMover() = moverModule(
    eachWord { "$WORD i32.const $it i32.add $ADDRESS i64.load ${it * WORD_BYTES} array.set 0" },
    "local.get $PAGE local.get $LENGTH i32.const 1 i32.sub $TO_WORDS",
    "local.get $AT local.get $LENGTH i32.add i32.const $WORD_BYTES i32.sub i64.load 0",
    "i32.const 0 local.get $LENGTH i32.sub $TO_BITS i64.shr_u array.set 0",
)

private const val MEMORY = 0
private const val PAGE = 0
private const val AT = 1
private const val LENGTH = 2
private const val FIRST_WORD = 3
private const val DONE = 3

private const val MOVE_PAGE = "local.get $MEMORY local.get $AT local.get $LENGTH global.get 0 call 0"
private const val TO_WORDS = "i32.const 3 i32.shr_u"
private const val TO_BITS = "i32.const 3 i32.shl i64.extend_i32_u"
private const val WORD = "local.get $PAGE local.get $DONE $TO_WORDS"
private const val ADDRESS = "local.get $AT local.get $DONE i32.add"

/** Four words at a time take less time in V8. */
private fun eachWord(code: (Int) -> String) =
    listOf(4, 1).joinToString(" ") { words -> eachStep(words * WORD_BYTES, List(words, code).joinToString(" ")) }

private fun eachStep(bytes: Int, code: String) =
    "loop local.get $DONE i32.const $bytes i32.add local.get $LENGTH i32.le_u if $code " +
        "local.get $DONE i32.const $bytes i32.add local.set $DONE br 1 end end"

private val I32 = listOf(0x7F)
private val I64 = listOf(0x7E)
private val EXTERNREF = listOf(0x6F)
private val PAGE_TYPE = listOf(0x5E) + I64 + 1
private val PAGE_REFERENCE = listOf(0x64, 0)

private val instructions = mapOf(
    "loop" to listOf(0x03, 0x40), "if" to listOf(0x04, 0x40), "end" to listOf(0x0B), "br" to listOf(0x0C), "return" to listOf(0x0F),
    "call" to listOf(0x10), "local.get" to listOf(0x20), "local.set" to listOf(0x21), "global.get" to listOf(0x23),
    "i64.load" to listOf(0x29, 3), "i64.store" to listOf(0x37, 3), "i64.store8" to listOf(0x3C, 0),
    "i32.const" to listOf(0x41), "i64.const" to listOf(0x42), "i32.le_u" to listOf(0x4D),
    "i32.add" to listOf(0x6A), "i32.sub" to listOf(0x6B), "i32.shl" to listOf(0x74), "i32.shr_u" to listOf(0x76),
    "i64.shr_u" to listOf(0x88), "i64.extend_i32_u" to listOf(0xAD),
    "array.new_default" to listOf(0xFB, 0x07), "array.get" to listOf(0xFB, 0x0B), "array.set" to listOf(0xFB, 0x0E),
)

/** The sections are types, imports, functions, globals, exports and code. */
private fun pageModule(words: Int, result: List<Int>?, code: String): List<Int> = module(
    section(
        1, PAGE_TYPE, functionType(listOf(EXTERNREF, I32, I32, PAGE_REFERENCE), null),
        functionType(listOf(EXTERNREF, I32, I32) + List(words) { I64 }, result),
    ),
    section(2, name("m") + name("move") + listOf(0, 1)),
    section(3, listOf(2)),
    section(6, PAGE_REFERENCE + 0 + encode("i32.const ${PAGE_BYTES / WORD_BYTES} array.new_default 0")),
    section(7, name("run") + listOf(0, 1)),
    section(10, sized(listOf(0) + encode(code))),
)

private fun moverModule(vararg code: String) = module(
    section(1, PAGE_TYPE, functionType(listOf(PAGE_REFERENCE, I32, I32), null)),
    section(2, name("m") + name("memory") + listOf(2, 0, 0)),
    section(3, listOf(1)),
    section(7, name("run") + listOf(0, 0)),
    section(10, sized(listOf(1, 1) + I32 + encode(code.joinToString(" ")))),
)

private fun module(vararg sections: List<Int>) = listOf(0, 'a'.code, 's'.code, 'm'.code, 1, 0, 0, 0) + sections.flatMap { it }

private fun encode(code: String) = "$code end".split(' ').flatMap { instructions[it] ?: leb128(it.toInt()) }

private fun section(number: Int, vararg entries: List<Int>) = listOf(number) + sized(vector(entries.toList()))

private fun functionType(parameters: List<List<Int>>, result: List<Int>?) =
    listOf(0x60) + vector(parameters) + vector(listOfNotNull(result))

private fun name(text: String) = sized(text.map { it.code })

private fun vector(entries: List<List<Int>>) = leb128(entries.size) + entries.flatten()

private fun sized(content: List<Int>) = leb128(content.size) + content

/** Two bytes from 64, because a constant is a signed number. */
private fun leb128(value: Int): List<Int> = if (value < 64) listOf(value) else listOf(value and 127 or 128) + leb128(value shr 7)

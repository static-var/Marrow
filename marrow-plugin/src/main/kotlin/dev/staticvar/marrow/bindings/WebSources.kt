package dev.staticvar.marrow.bindings

import dev.staticvar.marrow.bindings.Parameter.Slice
import dev.staticvar.marrow.bindings.Parameter.Value
import dev.staticvar.marrow.bindings.Parameter.WriteSlice

/**
 * The source contains [wasm], the Blood library for `wasm32-unknown-unknown`. A consumer has no file to serve, and the first
 * call can start the library without waiting.
 */
internal fun webKotlin(spec: BindingSpec, wasm: ByteArray, wasmJs: Boolean): String {
    require(!wasm.hasImports()) {
        "The Blood library '${spec.library}' imports functions from its WebAssembly host. Marrow supports only libraries without imports"
    }
    val interop = if (wasmJs) WasmJsInterop else JsInterop
    return buildString {
        appendLine("@file:kotlin.OptIn(${interop.optIns.joinToString { "$it::class" }})")
        appendLine("@file:kotlin.Suppress(\"EXPECT_ACTUAL_CLASSIFIERS_ARE_IN_BETA_WARNING\")")
        appendLine()
        appendLine("package ${spec.kotlinPackage}")
        appendLine()
        (spec.signatureTypes + imports + interop.imports).distinct().sorted()
            .forEach { appendLine("import $it as _${it.substringAfterLast('.')}") }
        appendLine()
        appendLine("internal actual object ${spec.objectName} {")
        spec.functions.forEachIndexed { index, function ->
            if (index > 0) appendLine()
            appendFunction(function, interop, spec.hasMemory)
        }
        if (spec.hasMemory) appendWebMemory(spec, interop)
        appendLine("}")
        spec.functions.forEach { appendJavaScriptCall(it, interop) }
        val storages = spec.functions.flatMap { it.slices }.map { it.value.element.storage }.distinct()
        val sources = (if (spec.hasMemory) webMemorySources(spec, interop) else listOf(ownerSource)) + instanceSource +
            listOfNotNull(allocationSource.takeIf { storages.isNotEmpty() }) +
            interop.sources(storages, spec.functions.any { it.passesLong }) + webMixedSources(spec, interop)
        sources.forEach { append("\n${it.trimIndent()}\n") }
        appendLine()
        appendLine("private fun _compile(): _JsAny = _compile(\"${wasm.toHexString()}\")")
    }
}

/**
 * Blood does not support calls after a trap, so the next call starts a new instance. The old one takes its memory with it,
 * also the values that Blood keeps in `std.hot` for a handle.
 */
private fun StringBuilder.appendFunction(function: BoundFunction, interop: WebInterop, hasMemory: Boolean) {
    appendLine("    actual ${function.kotlinSignature} {")
    val argumentChecks = buildString { appendArgumentChecks(function, "arrays", "        ") }
    // `_take` also finds a trap, but an argument error must leave the instance in its owner.
    if (hasMemory && argumentChecks.isNotEmpty()) appendLine("        _checkNotTrapped()")
    append(argumentChecks)
    appendLine("        val _blood = _take()")
    for ((i, slice) in function.slices) {
        appendLine("        val _arg$i = _copyIn(_blood, ${slice.escapedName}, ${if (slice.hasOffset) slice.offsetName else "0"})")
    }
    appendLine("        ${function.webCall(interop) { (i) -> "_arg$i" }}")
    // Blood may have written to an output before a trap.
    for ((i, slice) in function.slices) if (slice is WriteSlice) appendLine("        _copyOut(_blood, _arg$i, ${slice.escapedName})")
    appendLine("        _checkTrap(_blood, \"${function.symbol}\")")
    for ((i, slice) in function.slices) appendLine("        _free(_blood, _arg$i, ${slice.byteLength})")
    appendLine("        _give(_blood)")
    function.returns?.let { appendLine("        return ${interop.fromJavaScript(it, "_result")}") }
    appendLine("    }")
}

internal fun BoundFunction.webCall(interop: WebInterop, pointer: (IndexedValue<Slice>) -> String): String {
    val arguments = listOf("_blood") + parameters.withIndex().flatMap { (i, parameter) ->
        when (parameter) {
            is Value -> listOf(interop.toJavaScript(parameter.type, parameter.escapedName))
            is Slice -> listOf(pointer(IndexedValue(i, parameter)), parameter.length)
        }
    }
    return "${if (returns == null) "" else "val _result = "}_call_$symbol(${arguments.joinToString()})"
}

/**
 * Catches a trap in JavaScript, because it passes every `catch` and `finally` of Kotlin/Wasm.
 * WebAssembly converts `false` to the zero of each result type, also of a 64-bit integer.
 */
private fun StringBuilder.appendJavaScriptCall(function: BoundFunction, interop: WebInterop) {
    val parameters = function.parameters.withIndex().flatMap { (i, parameter) ->
        when (parameter) {
            is Value -> listOf("_arg$i" to interop.javaScriptType(parameter.type))
            is Slice -> listOf("_arg$i" to "_Int", "_length$i" to "_Int")
        }
    }
    val signature = (listOf("_blood" to "_JsAny") + parameters).joinToString { (name, type) -> "$name: $type" }
    val call = "_blood.exports.${function.symbol}(${parameters.joinToString { (name) -> name }})"
    appendLine()
    appendLine("private fun _call_${function.symbol}($signature): ${function.returns?.let(interop::javaScriptType) ?: "_Unit"} =")
    appendLine("    _js(\"{ try { return $call } catch (error) { _blood.error = error; return false } }\")")
}

private val imports = memoryImports + listOf(
    "kotlin.ArithmeticException", "kotlin.Boolean", "kotlin.Error", "kotlin.Int", "kotlin.Long", "kotlin.String",
    "kotlin.Unit", "kotlin.check", "kotlin.collections.getOrNull", "kotlin.collections.listOf", "kotlin.js.JsAny", "kotlin.js.js",
    "kotlin.require", "kotlin.toUByte", "kotlin.toUInt", "kotlin.toULong", "kotlin.toUShort",
)

/** The names of the trap codes from 1. On the web, Blood reports only the code. */
private val trapReasons = listOf(
    "integer_overflow", "division_by_zero", "shift_out_of_bounds", "bounds_check", "requires_violation", "ensures_violation",
    "arena_out_of_memory", "step_budget_exceeded", "assertion_failed", "utf8_boundary", "heap_budget_exceeded",
    "callback_off_thread", "host_memory_limit", "host_depth_limit", "buffer_copy_budget_exceeded", "host_step_limit",
    "empty_read", "use_after_free", "double_free", "change_under_view", "deadlock",
)

private const val ownerSource = """
    private var _ready: _JsAny? = null

    private fun _take(): _JsAny {
        val _blood = _ready ?: _start()
        _ready = null
        return _blood
    }

    private fun _give(_blood: _JsAny) {
        _ready = _blood
    }
"""

/**
 * A failure without a trap code, such as a stack overflow, becomes an `Error`.
 *
 * The library is hexadecimal text. After compression it is smaller than Base64, and audio worklets have no `atob`.
 *
 * All properties of the file start as null. Kotlin runs an initializer only once, also if the stack was full at the first call.
 */
private val instanceSource = """
    private var _module: _JsAny? = null

    private fun _start(): _JsAny {
        val _compiled = _module ?: _compile()
        _module = _compiled
        return _start(_compiled)
    }

    private fun _compile(_hex: _String): _JsAny =
        _js("{ let bytes; if (Uint8Array.fromHex) bytes = Uint8Array.fromHex(_hex); else { bytes = new Uint8Array(_hex.length / 2); const digit = (i) => { const code = _hex.charCodeAt(i); return code < 58 ? code - 48 : code - 87 }; for (let i = 0; i < bytes.length; i++) bytes[i] = 16 * digit(2 * i) + digit(2 * i + 1) } return new WebAssembly.Module(bytes) }")

    private fun _start(_compiled: _JsAny): _JsAny =
        _js("{ const { exports } = new WebAssembly.Instance(_compiled); if (exports.__wasm_call_ctors) exports.__wasm_call_ctors(); return { exports, error: null } }")

    private fun _checkTrap(_blood: _JsAny, _symbol: _String) {
        if (!_failed(_blood)) return
        val _code = _trapCode(_blood)
        if (_code == 0) throw _Error("Blood stopped in " + _symbol + ": " + _errorText(_blood))
        val _reason = _listOf(${trapReasons.joinToString { "\"$it\"" }})._getOrNull(_code - 1)
        throw _ArithmeticException("Blood runtime trap: code " + _code + (if (_reason == null) "" else " (" + _reason + ")") + " in " + _symbol)
    }

    private fun _failed(_blood: _JsAny): _Boolean =
        _js("_blood.error !== null")

    private fun _trapCode(_blood: _JsAny): _Int =
        _js("new DataView(_blood.exports.memory.buffer).getInt32(_blood.exports.__blood_last_trap_ptr() >>> 0, true)")

    private fun _errorText(_blood: _JsAny): _String =
        _js("String(_blood.error)")
"""

/** Pointers are signed in Kotlin. The JavaScript code uses `>>> 0` to read those above 2 GiB. */
private val allocationSource = """
    private fun _allocate(_blood: _JsAny, _size: _Int): _Int {
        val _pointer = _alloc(_blood, _size)
        if (_pointer == 0) throw _Error("Blood cannot allocate " + _size + " bytes for an array")
        return _pointer
    }

    private fun _alloc(_blood: _JsAny, _size: _Int): _Int =
        _js("_blood.exports.blood_alloc(_size, 16)")

    private fun _free(_blood: _JsAny, _pointer: _Int, _size: _Int) {
        _js("_blood.exports.blood_free(_pointer, _size)")
    }
"""

internal interface WebInterop {
    val optIns: List<String>
    val imports: List<String>

    /** The type of a 64-bit integer in a call of JavaScript, where it is a BigInt. */
    val longType: String
    fun encodeLong(value: String): String
    fun decodeLong(value: String): String

    fun sources(storages: List<Scalar>, longs: Boolean): List<String>

    val transferSource: String

    val arrayCopySource: String

    val arraysCanOverlap: Boolean

    fun shadowArray(name: String): String
}

/**
 * Kotlin/JS has typed arrays for all elements except `Long`. A `Long` is an object, or a BigInt with a compiler option, so this
 * code works with its two halves.
 */
private object JsInterop : WebInterop {
    override val optIns = listOf("kotlin.js.ExperimentalWasmJsInterop")
    override val imports = listOf("kotlin.ByteArray", "kotlin.IntArray", "kotlin.LongArray", "kotlin.collections.copyInto")

    override val longType = "_JsAny"
    override fun encodeLong(value: String) = "_toBigInt($value)"
    override fun decodeLong(value: String) = "_toLong($value)"

    override fun sources(storages: List<Scalar>, longs: Boolean) = listOfNotNull(
        longSource.takeIf { longs },
        arraySource.takeIf { storages.isNotEmpty() },
        longArraySource.takeIf { Scalar.INT64 in storages },
    )

    override val transferSource = jsTransferSource
    override val arrayCopySource = jsArrayCopySource
    override val arraysCanOverlap = true
    override fun shadowArray(name: String) = "            val $name = _fixedView($name)\n"

    private val longSource = """
        private fun _toBigInt(_value: _Long): _JsAny = _join((_value shr 32).toInt(), _value.toInt())

        private fun _join(_high: _Int, _low: _Int): _JsAny =
            _js("(BigInt(_high) << BigInt(32)) | BigInt(_low >>> 0)")

        private fun _toLong(_value: _JsAny): _Long = (_half(_value, 32).toLong() shl 32) or (_half(_value, 0).toLong() and 0xFFFFFFFF)

        private fun _half(_value: _JsAny, _shift: _Int): _Int =
            _js("Number(BigInt.asIntN(32, _value >> BigInt(_shift)))")
    """

    private val arraySource = """
        private fun _bytes(_array: _JsAny, _offset: _Int): _ByteArray =
            _js("{ const part = _array.subarray(_offset); return new Int8Array(part.buffer, part.byteOffset, part.byteLength) }")

        private fun _memory(_blood: _JsAny, _pointer: _Int, _size: _Int): _ByteArray =
            _js("new Int8Array(_blood.exports.memory.buffer, _pointer >>> 0, _size)")

        private fun _copyIn(_blood: _JsAny, _array: _JsAny, _offset: _Int): _Int {
            val _source = _bytes(_array, _offset)
            if (_source.size == 0) return 0
            val _pointer = _allocate(_blood, _source.size)
            _source._copyInto(_memory(_blood, _pointer, _source.size))
            return _pointer
        }

        private fun _copyOut(_blood: _JsAny, _pointer: _Int, _array: _JsAny) {
            val _target = _bytes(_array, 0)
            _memory(_blood, _pointer, _target.size)._copyInto(_target)
        }
    """

    private val longArraySource = """
        private fun _copyIn(_blood: _JsAny, _array: _LongArray, _offset: _Int): _Int {
            val _halves = _IntArray(2 * (_array.size - _offset))
            for (_i in _offset..<_array.size) {
                val _low = 2 * (_i - _offset)
                _halves[_low] = _array[_i].toInt()
                _halves[_low + 1] = (_array[_i] shr 32).toInt()
            }
            return _copyIn(_blood, _halves, 0)
        }

        private fun _copyOut(_blood: _JsAny, _pointer: _Int, _array: _LongArray) {
            val _halves = _IntArray(2 * _array.size)
            _copyOut(_blood, _pointer, _halves)
            for (_i in 0..<_array.size) _array[_i] = (_halves[2 * _i + 1].toLong() shl 32) or (_halves[2 * _i].toLong() and 0xFFFFFFFF)
        }
    """
}

/** JavaScript cannot read an array of Kotlin/Wasm, so the elements go through the linear memory of Kotlin. */
private object WasmJsInterop : WebInterop {
    override val optIns = listOf(
        "kotlin.js.ExperimentalWasmJsInterop", "kotlin.wasm.ExperimentalWasmInterop", "kotlin.wasm.unsafe.UnsafeWasmMemoryApi",
    )
    override val imports = listOf(
        "kotlin.Double", "kotlin.Float", "kotlin.collections.copyInto", "kotlin.fromBits", "kotlin.toRawBits",
        "kotlin.wasm.unsafe.Pointer", "kotlin.wasm.unsafe.wasmMemory", "kotlin.wasm.unsafe.withScopedMemoryAllocator",
    )

    override val longType = "_Long"
    override fun encodeLong(value: String) = value
    override fun decodeLong(value: String) = value

    override fun sources(storages: List<Scalar>, longs: Boolean) =
        listOfNotNull(copySource.takeIf { storages.isNotEmpty() }) +
            storages.map { if (it == Scalar.INT8) byteArraySource else arraySource(it) }

    override val transferSource = wasmJsTransferSource
    override val arrayCopySource = wasmJsArrayCopySource
    override val arraysCanOverlap = false
    override fun shadowArray(name: String) = ""

    private val copySource = """
        private fun _memory(_blood: _JsAny): _JsAny =
            _js("_blood.exports.memory")

        private fun _copy(_from: _JsAny, _source: _Int, _to: _JsAny, _target: _Int, _size: _Int) {
            _js("new Uint8Array(_to.buffer, _target >>> 0, _size).set(new Uint8Array(_from.buffer, _source >>> 0, _size))")
        }

        private inline fun _copyIn(_blood: _JsAny, _size: _Int, _store: (_Pointer) -> _Unit): _Int {
            if (_size == 0) return 0
            val _pointer = _allocate(_blood, _size)
            _withScopedMemoryAllocator { _allocator ->
                val _buffer = _allocator.allocate(_size)
                _store(_buffer)
                _copy(_wasmMemory, _buffer.address.toInt(), _memory(_blood), _pointer, _size)
            }
            return _pointer
        }

        private inline fun _copyOut(_blood: _JsAny, _pointer: _Int, _size: _Int, _load: (_Pointer) -> _Unit) {
            if (_size == 0) return
            _withScopedMemoryAllocator { _allocator ->
                val _buffer = _allocator.allocate(_size)
                _copy(_memory(_blood), _pointer, _wasmMemory, _buffer.address.toInt(), _size)
                _load(_buffer)
            }
        }
    """

    private const val BLOCK = 128

    /** The size from which blocks are worthwhile. In Safari, creating a block takes longer than copying a few hundred bytes. */
    private const val LONG_ARRAY = 1024

    /**
     * A loop over bytes checks every index twice. The browser drops its check for constant indices in a new array of constant
     * size. Kotlin drops its check in a `for` loop from a constant to the size.
     */
    private val byteArraySource = """
        @kotlin.Suppress("NOTHING_TO_INLINE")
        private inline fun _ByteArray._at(_index: _Int): _Int {
            for (_i in _index..<size) return this[_i].toInt()
            return 0
        }

        @kotlin.Suppress("NOTHING_TO_INLINE")
        private inline fun _ByteArray._put(_index: _Int, _value: _Int) {
            for (_i in _index..<size) {
                this[_i] = _value.toByte()
                return
            }
        }

        private inline fun _eachWord(_action: (_Int, _Int, _Int, _Int) -> _Unit) {
            ${(0..<BLOCK step 4).joinToString("\n            ") { "_action($it, ${it + 1}, ${it + 2}, ${it + 3})" }}
        }

        private fun _storeBlocks(_array: _ByteArray, _start: _Int, _buffer: _Pointer, _count: _Int) {
            val _block = _ByteArray($BLOCK)
            for (_i in 0..<_count) {
                val _from = _start + _i * $BLOCK
                val _to = _buffer + _i * $BLOCK
                _array._copyInto(_block, 0, _from, _from + $BLOCK)
                _eachWord { _a, _b, _c, _d ->
                    val _low = (_block._at(_a) and 255) or ((_block._at(_b) and 255) shl 8)
                    (_to + _a).storeInt(_low or ((_block._at(_c) and 255) shl 16) or (_block._at(_d) shl 24))
                }
            }
        }

        private fun _loadBlocks(_buffer: _Pointer, _array: _ByteArray, _start: _Int, _count: _Int) {
            val _block = _ByteArray($BLOCK)
            for (_i in 0..<_count) {
                val _from = _buffer + _i * $BLOCK
                _eachWord { _a, _b, _c, _d ->
                    val _word = (_from + _a).loadInt()
                    _block._put(_a, _word)
                    _block._put(_b, _word shr 8)
                    _block._put(_c, _word shr 16)
                    _block._put(_d, _word shr 24)
                }
                _block._copyInto(_array, _start + _i * $BLOCK)
            }
        }

        private fun _store(_array: _ByteArray, _start: _Int, _buffer: _Pointer, _size: _Int) {
            if (_size < $LONG_ARRAY) {
                for (_i in 0..<_size) (_buffer + _i).storeByte(_array[_start + _i])
            } else {
                _storeBlocks(_array, _start, _buffer, (_size - 1) / $BLOCK)
                _storeBlocks(_array, _start + _size - $BLOCK, _buffer + (_size - $BLOCK), 1)
            }
        }

        private fun _load(_buffer: _Pointer, _array: _ByteArray, _start: _Int, _size: _Int) {
            if (_size < $LONG_ARRAY) {
                for (_i in 0..<_size) _array[_start + _i] = (_buffer + _i).loadByte()
            } else {
                _loadBlocks(_buffer, _array, _start, (_size - 1) / $BLOCK)
                _loadBlocks(_buffer + (_size - $BLOCK), _array, _start + _size - $BLOCK, 1)
            }
        }

        private fun _copyIn(_blood: _JsAny, _array: _ByteArray, _offset: _Int): _Int {
            val _size = _array.size - _offset
            return _copyIn(_blood, _size) { _buffer -> _store(_array, _offset, _buffer, _size) }
        }

        private fun _copyOut(_blood: _JsAny, _pointer: _Int, _array: _ByteArray) =
            _copyOut(_blood, _pointer, _array.size) { _buffer -> _load(_buffer, _array, 0, _array.size) }
    """

    private fun arraySource(storage: Scalar): String {
        val array = "_${storage.kotlin}Array"
        val bytes = storage.bytes
        val store = when (storage) {
            Scalar.FLOAT -> "storeInt(_array[_i]._toRawBits())"
            Scalar.DOUBLE -> "storeLong(_array[_i]._toRawBits())"
            else -> "store${storage.kotlin}(_array[_i])"
        }
        val address = "(_buffer + _i * $bytes)"
        val load = when (storage) {
            Scalar.FLOAT -> "_Float._fromBits($address.loadInt())"
            Scalar.DOUBLE -> "_Double._fromBits($address.loadLong())"
            else -> "$address.load${storage.kotlin}()"
        }
        return """
            private fun _copyIn(_blood: _JsAny, _array: $array, _offset: _Int): _Int =
                _copyIn(_blood, (_array.size - _offset) * $bytes) { _buffer ->
                    for (_i in _offset..<_array.size) (_buffer + (_i - _offset) * $bytes).$store
                }

            private fun _copyOut(_blood: _JsAny, _pointer: _Int, _array: $array) =
                _copyOut(_blood, _pointer, _array.size * $bytes) { _buffer ->
                    for (_i in 0..<_array.size) _array[_i] = $load
                }
        """
    }
}

private fun WebInterop.javaScriptType(type: Scalar) = when (type) {
    Scalar.INT64, Scalar.UINT64 -> longType
    Scalar.FLOAT, Scalar.DOUBLE -> "_${type.kotlin}"
    else -> "_Int"
}

private fun WebInterop.toJavaScript(type: Scalar, value: String) = when (type) {
    Scalar.INT32, Scalar.FLOAT, Scalar.DOUBLE -> value
    Scalar.INT64 -> encodeLong(value)
    Scalar.UINT64 -> encodeLong("$value.toLong()")
    Scalar.BOOL -> "if ($value) 1 else 0"
    else -> "$value.toInt()"
}

internal fun WebInterop.fromJavaScript(type: Scalar, value: String) = when (type) {
    Scalar.INT32, Scalar.FLOAT, Scalar.DOUBLE -> value
    Scalar.INT64 -> decodeLong(value)
    Scalar.UINT64 -> "${decodeLong(value)}._toULong()"
    Scalar.BOOL -> "$value != 0"
    Scalar.INT8, Scalar.INT16 -> "$value.to${type.kotlin}()"
    else -> "$value._to${type.kotlin}()"
}

private val BoundFunction.passesLong
    get() = (parameters.mapNotNull { (it as? Value)?.type } + returns).any { it?.storage == Scalar.INT64 }

private val Scalar.bytes
    get() = when (this) {
        Scalar.INT8, Scalar.UINT8, Scalar.BOOL -> 1
        Scalar.INT16, Scalar.UINT16 -> 2
        Scalar.INT32, Scalar.UINT32, Scalar.FLOAT -> 4
        Scalar.INT64, Scalar.UINT64, Scalar.DOUBLE -> 8
    }

internal val Slice.length get() = if (hasOffset) "$escapedName.size - $offsetName" else "$escapedName.size"

private val Slice.byteLength
    get() = when {
        element.bytes == 1 -> length
        hasOffset -> "($length) * ${element.bytes}"
        else -> "$length * ${element.bytes}"
    }

private val BindingSpec.signatureTypes
    get() = functions.flatMap { function ->
        function.parameters.flatMap { it.kotlinArguments }.map { (_, type) -> type } + listOfNotNull(function.returns?.kotlin)
    }.map { "kotlin.$it" }

private val BoundFunction.kotlinSignature
    get() = "fun $kotlinName(${parameters.flatMap { it.kotlinArguments }.joinToString { (name, type) -> "$name: _$type" }})" +
        returns?.let { ": _${it.kotlin}" }.orEmpty()

private val Parameter.kotlinArguments
    get() = when (this) {
        is Value -> listOf(escapedName to type.kotlin)
        is Slice -> listOfNotNull(escapedName to "${element.storage.kotlin}Array", (offsetName to "Int").takeIf { hasOffset })
    }

/** Finds the import section, which has the number 2. Each section has a number, a length in LEB128 and that many bytes. */
private fun ByteArray.hasImports(): Boolean {
    var position = 8
    while (position < size) {
        if (this[position++].toInt() == 2) return true
        var length = 0
        var shift = 0
        do {
            val byte = this[position++].toInt()
            length = length or ((byte and 0x7F) shl shift)
            shift += 7
        } while (byte < 0)
        position += length
    }
    return false
}

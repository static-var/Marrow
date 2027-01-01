package dev.staticvar.marrow.bindings

internal const val TRIPLE_QUOTES = "\"\"\""

internal fun StringBuilder.appendWebMemory(spec: BindingSpec, interop: WebInterop) {
    appendLine()
    appendLine("    actual fun <R> withMemory(block: Memory.() -> R): R {")
    appendLine("        val _state = _openScope()")
    appendLine("        lateinit var _result: _Result<R>")
    appendLine("        _run(_state) { _result = _Result(_Scope(_state).block()) }")
    appendLine("        return _result.value")
    appendLine("    }")
    appendLine()
    appendLine("    private class _Result<R>(val value: R)")
    appendMemoryTypes(spec, "actual ", jsAndWasmOnlyBytesMembers)
    appendLine()
    appendLine(scopeSource(spec).trimIndent().prependIndent("    "))
    for (function in spec.memoryFunctions) {
        val call = function.webCall(interop) { (i, slice) -> if (slice.hasOffset) "_arg$i + ${slice.offsetName}" else "_arg$i" }
        appendLine()
        appendMemoryCall(function) {
            appendLine("            val _blood = _take()")
            appendLine("            $call")
            appendLine("            _checkTrap(_blood, \"${function.symbol}\")")
            appendLine("            _give(_blood)")
            function.returns?.let { appendLine("            return ${interop.fromJavaScript(it, "_result")}") }
        }
    }
    appendLine("    }")
    appendLine()
    appendLine(bufferSource.trimIndent().prependIndent("    "))
}

internal fun webMemorySources(spec: BindingSpec, interop: WebInterop) =
    listOf(sharedOwnerSource(spec), blockSource, memoryChecks, interop.transferSource, jsBytesSource)

private fun scopeSource(spec: BindingSpec) = """
    private class _Scope(val _state: _JsAny) : Memory {
        fun _checkOpen() = _check(_isUsable(_state)) { if (_hasEnded(_state)) "This withMemory block has ended" else "${spec.trappedMessage}" }

        private fun _storage(_buffer: Bytes): _Int {
            _require(_buffer is _Buffer) { "A buffer must come from withMemory" }
            if (_buffer._scope !== this) _buffer._scope._checkOpen()
            return _buffer._pointer
        }

        override fun bytes(size: _Int): Bytes {
            _checkOpen()
            _require(size >= 0) { "The size of a buffer cannot be negative" }
            _require(_fits(_state, size)) { "The buffers of ${spec.objectName} can hold $MEMORY_LIMIT_MIB MiB on each thread" }
            if (size == 0) _charge(_state, 0)
            return _Buffer(this, if (size == 0) 0 else _allocateBuffer(_state, size), size)
        }
"""

private const val INVALID_BYTE = Byte.MAX_VALUE + 1

private const val bufferSource = """
    private class _Buffer(val _scope: _Scope, val _pointer: _Int, override val size: _Int) : Bytes {
        override fun get(index: _Int): _Byte {
            val _value = _getByte(_scope._state, _pointer, size, index)
            if (_value == $INVALID_BYTE) _refuse(index)
            return _value.toByte()
        }

        override fun set(index: _Int, value: _Byte) {
            if (!_setByte(_scope._state, _pointer, size, index, value.toInt())) _refuse(index)
        }

        private fun _refuse(_index: _Int) {
            _scope._checkOpen()
            _checkIndex(_index, size)
        }

        override fun copyFrom(source: _ByteArray) {
            _scope._checkOpen()
            _checkCopy(source.size, size)
            _copyFrom(_scope._state, _pointer, source)
        }

        override fun copyInto(destination: _ByteArray) {
            _scope._checkOpen()
            _checkCopy(size, destination.size)
            _copyInto(_scope._state, _pointer, destination, size)
        }
$jsBytesOverrides
    }
"""

private fun sharedOwnerSource(spec: BindingSpec) = """
    private var _ready: _JsAny? = null

    private var _shared: _JsAny? = null

    private fun _take(): _JsAny {
        val _blood = _ready ?: _takeShared() ?: _start()
        _ready = null
        return _blood
    }

    private fun _takeShared(): _JsAny? {
        val _owner = _shared ?: return null
        val _inBlock = _isOpen(_owner)
        if (!_inBlock) _shared = null
        val _blood = _take(_owner)
        _check(_blood != null || !_inBlock) { "${spec.trappedMessage}" }
        return _blood
    }

    private fun _give(_blood: _JsAny) {
        val _owner = _shared
        if (_owner == null) _ready = _blood else _give(_owner, _blood)
    }

    private fun _checkNotTrapped() {
        val _owner = _shared
        _check(_owner == null || !_isTrapped(_owner)) { "${spec.trappedMessage}" }
    }

    private fun _isOpen(_owner: _JsAny): _Boolean =
        _js("_owner.open > 0")

    private fun _isTrapped(_owner: _JsAny): _Boolean =
        _js("_owner.open > 0 && _owner.blood === null")

    private fun _take(_owner: _JsAny): _JsAny? =
        _js("{ const { blood } = _owner; _owner.blood = null; return blood }")

    private fun _give(_owner: _JsAny, _blood: _JsAny) {
        _js($TRIPLE_QUOTES{
            if (!_blood.view || _blood.view.length === 0) _blood.view = new Int8Array(_blood.exports.memory.buffer);
            _owner.blood = _blood;
        }$TRIPLE_QUOTES)
    }
"""

/**
 * `_run` ends a block in JavaScript, because a trap or a full stack passes every `finally` of Kotlin/Wasm. `_openScope` leaves
 * an instance in its owner, because a full stack between `_take` and `_give` would close the outer block.
 *
 * Growth of the memory detaches the view of an instance, which then has the length 0. So `_give` checks it.
 */
private const val blockSource = """
    private fun _openScope(): _JsAny {
        val _current = _shared
        if (_current != null) {
            val _state = _newState(_current)
            if (_isUsable(_state)) return _state
        }
        val _blood = _take()
        val _owner = _newOwner()
        _shared = _owner
        _give(_blood)
        return _newState(_owner)
    }

    private fun _newOwner(): _JsAny =
        _js("({ blood: null, open: 0, used: 0 })")

    private fun _newState(_owner: _JsAny): _JsAny =
        _js("({ owner: _owner, last: null, used: 0 })")

    private fun _run(_state: _JsAny, _block: () -> _Unit) {
        _js($TRIPLE_QUOTES{
            const owner = _state.owner;
            let returned = false;
            owner.open++;
            try {
                _block();
                returned = true;
            } finally {
                const blood = owner.blood;
                let allocation = _state.last;
                owner.blood = null;
                owner.open--;
                owner.used -= _state.used;
                _state.owner = null;
                _state.last = null;
                if (blood !== null) try {
                    for (; allocation !== null; allocation = allocation.previous)
                        blood.exports.blood_free(allocation.pointer, allocation.size);
                    owner.blood = blood;
                } catch (error) {
                    if (returned) throw error;
                }
            }
        }$TRIPLE_QUOTES)
    }

    private fun _isUsable(_state: _JsAny): _Boolean =
        _js("_state.owner !== null && _state.owner.blood !== null")

    private fun _hasEnded(_state: _JsAny): _Boolean =
        _js("_state.owner === null")

    private fun _fits(_state: _JsAny, _size: _Int): _Boolean =
        _js("_size <= ${(MEMORY_LIMIT_MIB shl 20) - BUFFER_COST_BYTES} - _state.owner.used")

    private fun _charge(_state: _JsAny, _size: _Int) {
        _js("{ const cost = _size + $BUFFER_COST_BYTES; _state.owner.used += cost; _state.used += cost }")
    }

    private fun _allocateBuffer(_state: _JsAny, _size: _Int): _Int {
        val _blood = _take()
        val _pointer = _allocateZeros(_state, _blood, _size)
        _checkTrap(_blood, "blood_alloc")
        if (_pointer != 0) _charge(_state, _size)
        _give(_blood)
        if (_pointer == 0) throw _Error("Blood cannot allocate " + _size + " bytes for a buffer")
        return _pointer
    }

    private fun _allocateZeros(_state: _JsAny, _blood: _JsAny, _size: _Int): _Int =
        _js($TRIPLE_QUOTES{
            try {
                const pointer = _blood.exports.blood_alloc(_size, 16);
                if (pointer !== 0) {
                    new Int8Array(_blood.exports.memory.buffer, pointer >>> 0, _size).fill(0);
                    _state.last = { pointer, size: _size, previous: _state.last };
                }
                return pointer;
            } catch (error) {
                _blood.error = error;
                return 0;
            }
        }$TRIPLE_QUOTES)

    private fun _getByte(_state: _JsAny, _pointer: _Int, _size: _Int, _index: _Int): _Int =
        _js($TRIPLE_QUOTES
            _index >= 0 && _index < _size && _state.owner !== null && _state.owner.blood !== null
                ? _state.owner.blood.view[(_pointer >>> 0) + _index]
                : $INVALID_BYTE
        $TRIPLE_QUOTES)

    private fun _setByte(_state: _JsAny, _pointer: _Int, _size: _Int, _index: _Int, _value: _Int): _Boolean =
        _js($TRIPLE_QUOTES{
            if (_index < 0 || _index >= _size || _state.owner === null || _state.owner.blood === null) return false;
            _state.owner.blood.view[(_pointer >>> 0) + _index] = _value;
            return true;
        }$TRIPLE_QUOTES)
"""

internal const val jsTransferSource = """
    private fun _copyFrom(_state: _JsAny, _pointer: _Int, _source: _ByteArray) {
        _js("_state.owner.blood.view.set(_source, _pointer >>> 0)")
    }

    private fun _copyInto(_state: _JsAny, _pointer: _Int, _destination: _ByteArray, _size: _Int) {
        _js("_destination.set(_state.owner.blood.view.subarray(_pointer >>> 0, (_pointer >>> 0) + _size))")
    }
"""

/** A multiple of 12, so a block has whole arguments, results and words. */
private const val TRANSFER_BLOCK_BYTES = 96

/**
 * The bytes of a scoped copy cross as numbers. Linear memory would need a cleanup, which a full stack can prevent.
 *
 * An argument has three bytes, because Chrome allocates memory for an integer of more than 31 bits. A result has six, which a
 * `Double` holds exactly.
 */
internal val wasmJsTransferSource = """
    private fun _copyFrom(_state: _JsAny, _pointer: _Int, _source: _ByteArray) {
        val _size = _source.size
        if (_size < $TRANSFER_BLOCK_BYTES) {
            for (_i in 0..<_size) _setByte(_state, _pointer, _size, _i, _source[_i].toInt())
            return
        }
        val _view = _view(_state, _pointer, _size)
        _writeBlocks(_view, _source, 0, (_size - 1) / $TRANSFER_BLOCK_BYTES)
        _writeBlocks(_view, _source, _size - $TRANSFER_BLOCK_BYTES, 1)
    }

    private fun _copyInto(_state: _JsAny, _pointer: _Int, _destination: _ByteArray, _size: _Int) {
        if (_size < $TRANSFER_BLOCK_BYTES) {
            for (_i in 0..<_size) _destination[_i] = _getByte(_state, _pointer, _size, _i).toByte()
            return
        }
        val _view = _view(_state, _pointer, _size)
        _readBlocks(_view, _destination, 0, (_size - 1) / $TRANSFER_BLOCK_BYTES)
        _readBlocks(_view, _destination, _size - $TRANSFER_BLOCK_BYTES, 1)
    }

    private fun _view(_state: _JsAny, _pointer: _Int, _size: _Int): _JsAny =
        _js("new DataView(_state.owner.blood.view.buffer, _pointer >>> 0, _size)")

    private fun _writeBlocks(_view: _JsAny, _source: _ByteArray, _start: _Int, _count: _Int) {
        val _block = _ByteArray($TRANSFER_BLOCK_BYTES)
        for (_i in 0..<_count) {
            val _from = _start + _i * $TRANSFER_BLOCK_BYTES
            _source._copyInto(_block, 0, _from, _from + $TRANSFER_BLOCK_BYTES)
            _write(
                _view, _from,
                ${(0..<TRANSFER_BLOCK_BYTES step 3).joinToString(",\n                ") { "_block._three($it, ${it + 1}, ${it + 2})" }},
            )
        }
    }

    private fun _readBlocks(_view: _JsAny, _destination: _ByteArray, _start: _Int, _count: _Int) {
        val _block = _ByteArray($TRANSFER_BLOCK_BYTES)
        for (_i in 0..<_count) {
            val _from = _start + _i * $TRANSFER_BLOCK_BYTES
            _eachSix { _a, _b, _c, _d, _e, _f ->
                val _value = _read(_view, _from + _a).toLong()
                val _low = _value.toInt()
                val _high = (_value shr 32).toInt()
                _block._put(_a, _low)
                _block._put(_b, _low shr 8)
                _block._put(_c, _low shr 16)
                _block._put(_d, _low shr 24)
                _block._put(_e, _high)
                _block._put(_f, _high shr 8)
            }
            _block._copyInto(_destination, _from)
        }
    }

    @kotlin.Suppress("NOTHING_TO_INLINE")
    private inline fun _ByteArray._three(_a: _Int, _b: _Int, _c: _Int): _Int =
        (_at(_a) and 255) or ((_at(_b) and 255) shl 8) or (_at(_c) shl 16)

    private inline fun _eachSix(_action: (_Int, _Int, _Int, _Int, _Int, _Int) -> _Unit) {
        ${(0..<TRANSFER_BLOCK_BYTES step 6).joinToString("\n        ") { "_action($it, ${it + 1}, ${it + 2}, ${it + 3}, ${it + 4}, ${it + 5})" }}
    }

    private fun _write(_view: _JsAny, _start: _Int, ${(0..<TRANSFER_BLOCK_BYTES / 3).joinToString { "_value$it: _Int" }}) {
        _js("{ ${writeBlock()} }")
    }

    private fun _read(_view: _JsAny, _start: _Int): _Double =
        _js("_view.getUint16(_start, true) + _view.getUint32(_start + 2, true) * 65536")
"""

/** Four arguments fill three words. */
private fun writeBlock() = (0..<TRANSFER_BLOCK_BYTES step 12).joinToString("; ") { start ->
    val (a, b, c, d) = List(4) { "_value${start / 3 + it}" }
    val words = listOf("$a & 0xFFFFFF | $b << 24", "$b >> 8 & 0xFFFF | $c << 16", "$c >> 16 & 0xFF | $d << 8")
    words.withIndex().joinToString("; ") { (i, word) -> "_view.setInt32(_start + ${start + 4 * i}, $word, true)" }
}

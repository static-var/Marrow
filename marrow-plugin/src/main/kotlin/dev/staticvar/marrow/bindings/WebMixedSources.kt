package dev.staticvar.marrow.bindings

import dev.staticvar.marrow.bindings.Parameter.WriteSlice

internal fun StringBuilder.appendWebMemoryCall(spec: BindingSpec, function: BoundFunction, arrays: Set<Int>, interop: WebInterop) {
    fun line(code: String) = appendLine("            $code")

    val copies = function.slices.filter { it.index in arrays }
    val size = copies.joinToString(" + ") { (_, slice) -> slice.length }
    if (interop.arraysCanOverlap) for ((a, b) in function.exclusivePairs) if (a in arrays && b in arrays) {
        val (first, second) = function.parameters[a] to function.parameters[b]
        val message = "${first.name} and ${second.name} must not overlap. Two SharedArrayBuffer objects can have the same bytes"
        line("_require(!_canOverlap(${first.escapedName}, ${second.escapedName})) { \"$message\" }")
    }
    // The sum of the sizes can exceed an Int.
    if (copies.isNotEmpty()) line("_require(0.0 + $size <= _space(_state)) { \"${spec.spaceMessage}\" }")
    line("val _blood = _take()")
    var position = "_allocateCopies(_blood, $size)"
    for ((i, slice) in copies) {
        line("val _arg$i = $position")
        position = "_arg$i + ${slice.length}"
    }
    for ((i, slice) in copies) line("_copyToBlood(_blood, _arg$i, ${slice.escapedName}, ${if (slice.hasOffset) slice.offsetName else "0"})")
    line(function.webCall(interop) { (i, slice) -> if (slice.hasOffset && i !in arrays) "_arg$i + ${slice.offsetName}" else "_arg$i" })
    for ((i, slice) in copies) if (slice is WriteSlice) line("_copyFromBlood(_blood, _arg$i, ${slice.escapedName})")
    line("_checkTrap(_blood, \"${function.symbol}\")")
    copies.firstOrNull()?.let { (i) -> line("_free(_blood, _arg$i, $size)") }
    line("_give(_blood)")
    function.returns?.let { line("return ${interop.fromJavaScript(it, "_result")}") }
}

internal fun webMixedSources(spec: BindingSpec, interop: WebInterop) =
    if (spec.memoryFunctions.all { it.mixedArraySets.isEmpty() }) emptyList() else listOf(copyBlockSource, interop.arrayCopySource)

private val BindingSpec.spaceMessage
    get() = "The buffers of $objectName and the arrays of a call can hold $MEMORY_LIMIT_MIB MiB on each thread"

private const val copyBlockSource = """
    private fun _space(_state: _JsAny): _Int =
        _js("Math.max(0, ${(MEMORY_LIMIT_MIB shl 20) - BUFFER_COST_BYTES} - _state.owner.used)")

    private fun _allocateCopies(_blood: _JsAny, _size: _Int): _Int {
        if (_size == 0) return 0
        val _pointer = _alloc(_blood, _size)
        if (_pointer == 0) {
            _give(_blood)
            throw _Error("Blood cannot allocate " + _size + " bytes for the arrays of a call")
        }
        return _pointer
    }
"""

/**
 * Two `SharedArrayBuffer` objects can have the same bytes, for example after `structuredClone`. Both start at the same byte, so
 * arrays without a common offset cannot overlap. `byteLength` throws a `TypeError` for a `SharedArrayBuffer`.
 */
internal const val jsArrayCopySource = """
    private fun _copyToBlood(_blood: _JsAny, _pointer: _Int, _array: _ByteArray, _offset: _Int) {
        _js($TRIPLE_QUOTES{
            const part = new Int8Array(_array.buffer, _array.byteOffset + _offset, _array.length - _offset);
            new Int8Array(_blood.exports.memory.buffer, _pointer >>> 0, part.length).set(part);
        }$TRIPLE_QUOTES)
    }

    private fun _copyFromBlood(_blood: _JsAny, _pointer: _Int, _array: _ByteArray) {
        _js("_array.set(new Int8Array(_blood.exports.memory.buffer, _pointer >>> 0, _array.length))")
    }

    private fun _canOverlap(_first: _ByteArray, _second: _ByteArray): _Boolean =
        _js($TRIPLE_QUOTES{
            const isShared = (buffer) => {
                try {
                    Reflect.get(ArrayBuffer.prototype, 'byteLength', buffer);
                    return false;
                } catch (error) {
                    if (error instanceof TypeError) return true;
                    throw error;
                }
            };
            const start = Math.max(_first.byteOffset, _second.byteOffset);
            const end = Math.min(_first.byteOffset + _first.length, _second.byteOffset + _second.length);
            return start < end && (_first.buffer === _second.buffer || isShared(_first.buffer) && isShared(_second.buffer));
        }$TRIPLE_QUOTES)
"""

/** The pages of [wasmJsTransferSource] cannot copy an empty array. */
internal const val wasmJsArrayCopySource = """
    private fun _copyToBlood(_blood: _JsAny, _pointer: _Int, _array: _ByteArray, _offset: _Int) {
        if (_offset == _array.size) return
        val _target = _memory(_blood)
        _eachPage(_array.size - _offset) { _start, _length -> _pushPage(_target, _pointer + _start, _array, _offset + _start, _length) }
    }

    private fun _copyFromBlood(_blood: _JsAny, _pointer: _Int, _array: _ByteArray) {
        if (_array.size == 0) return
        val _source = _memory(_blood)
        _eachPage(_array.size) { _start, _length -> _pullPage(_source, _pointer + _start, _array, _start, _length) }
    }
"""

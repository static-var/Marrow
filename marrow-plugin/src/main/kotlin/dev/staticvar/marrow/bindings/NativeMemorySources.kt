package dev.staticvar.marrow.bindings

import dev.staticvar.marrow.bindings.Parameter.Value

internal val nativeMemoryImports = memoryImports + listOf(
    "kotlin.check", "kotlin.collections.ArrayList", "kotlin.collections.copyInto", "kotlin.concurrent.AtomicInt",
    "kotlin.native.concurrent.ThreadLocal",
)

internal const val NATIVE_CHECK_NOT_TRAPPED = "if (_trappedThreads.value != 0) _checkNotTrapped()"

internal const val NATIVE_MARK_TRAPPED = "_Thread._markTrapped()"

/** A scope makes its calls through `_Bindings`, an alias for the object. Otherwise `equals` could be that of `Any`. */
internal fun StringBuilder.appendNativeMemory(spec: BindingSpec) {
    appendMemoryTypes(spec, "actual ")
    append(scopeSource(spec))
    for (function in spec.memoryFunctions) for (arrays in listOf(emptySet<Int>()) + function.mixedArraySets) {
        appendLine()
        appendMemoryCall(function, arrays) {
            val arguments = function.parameters.withIndex().flatMap { (i, parameter) ->
                val argument = if (parameter is Value || i in arrays) parameter.escapedName else "_arg$i"
                listOfNotNull(argument, parameter.offsetName.takeIf { parameter.hasOffset })
            }
            val result = if (function.returns == null) "" else "return "
            appendLine("            ${result}_Bindings.${function.kotlinName}(${arguments.joinToString()})")
        }
    }
    appendLine("    }")
    append(bufferSource)
}

internal fun StringBuilder.appendNativeMemoryState() {
    for (source in listOf(stateSource, memoryChecks)) append("\n${source.trimIndent()}\n")
}

private fun scopeSource(spec: BindingSpec) = """
    actual fun <R> withMemory(block: Memory.() -> R): R {
        $NATIVE_CHECK_NOT_TRAPPED
        val _scope = _Scope(_Thread)
        _Thread._depth++
        try {
            return _scope.block()
        } finally {
            _scope._close()
        }
    }

    private fun _checkNotTrapped(_thread: _Thread = _Thread) {
        _check(!_thread._trapped) { "${spec.trappedMessage}" }
    }

    @_ThreadLocal
    private object _Thread {
        var _depth = 0
        var _used = 0
        var _trapped = false

        fun _markTrapped() {
            if (_depth == 0 || _trapped) return
            _trapped = true
            _addTrappedThreads(1)
        }

        fun _leave() {
            if (--_depth > 0 || !_trapped) return
            _trapped = false
            _addTrappedThreads(-1)
        }
    }

    private class _Scope(private val _thread: _Thread) : Memory {
        private var _arrays: _ArrayList<_ByteArray>? = _ArrayList()
        private var _used = 0

        fun _close() {
            _arrays = null
            _thread._used -= _used
            _thread._leave()
        }

        private fun _checkOpen() {
            _check(_thread === _Thread) { "This withMemory block belongs to another thread" }
            _checkNotTrapped(_thread)
            _check(_arrays != null) { "This withMemory block has ended" }
        }

        fun _array(_index: _Int): _ByteArray {
            _checkOpen()
            return _arrays!![_index]
        }

        private fun _storage(_buffer: Bytes): _ByteArray {
            _require(_buffer is _Buffer) { "A buffer must come from withMemory" }
            return _buffer._array()
        }

        override fun bytes(size: _Int): Bytes {
            _checkOpen()
            _require(size >= 0) { "The size of a buffer cannot be negative" }
            _require(size <= ${(MEMORY_LIMIT_MIB shl 20) - BUFFER_COST_BYTES} - _thread._used) { "The buffers of ${spec.objectName} can hold $MEMORY_LIMIT_MIB MiB on each thread" }
            val _index = _arrays!!.size
            _arrays!!.add(_ByteArray(size))
            _thread._used += size + $BUFFER_COST_BYTES
            _used += size + $BUFFER_COST_BYTES
            return _Buffer(this, _index, size)
        }
"""

private const val bufferSource = """
    private class _Buffer(private val _scope: _Scope, private val _index: _Int, override val size: _Int) : Bytes {
        fun _array(): _ByteArray = _scope._array(_index)

        override fun get(index: _Int): _Byte {
            val _bytes = _array()
            _checkIndex(index, size)
            return _bytes[index]
        }

        override fun set(index: _Int, value: _Byte) {
            val _bytes = _array()
            _checkIndex(index, size)
            _bytes[index] = value
        }

        override fun copyFrom(source: _ByteArray) {
            val _bytes = _array()
            _checkCopy(source.size, size)
            source._copyInto(_bytes)
        }

        override fun copyInto(destination: _ByteArray) {
            val _bytes = _array()
            _checkCopy(size, destination.size)
            _bytes._copyInto(destination)
        }
    }
"""

private const val stateSource = """
    private val _trappedThreads = _AtomicInt(0)

    private fun _addTrappedThreads(_change: _Int) {
        do { val _count = _trappedThreads.value } while (!_trappedThreads.compareAndSet(_count, _count + _change))
    }
"""

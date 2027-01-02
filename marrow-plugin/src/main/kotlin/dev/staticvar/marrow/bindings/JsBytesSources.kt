package dev.staticvar.marrow.bindings

internal val jsAndWasmOnlyBytesMembers = listOf("fun copyFromJsBytes(source: _JsAny)", "fun copyIntoJsBytes(destination: _JsAny)")

internal const val jsBytesOverrides = """
        override fun copyFromJsBytes(source: _JsAny) {
            _scope._checkOpen()
            val _view = _viewBytes(_scope._state, source)
            _checkCopy(_lengthCappedAtIntMax(_view), size)
            _copyFromView(_scope._state, _pointer, _view)
        }

        override fun copyIntoJsBytes(destination: _JsAny) {
            _scope._checkOpen()
            val _view = _viewBytes(_scope._state, destination)
            _checkCopy(size, _lengthCappedAtIntMax(_view))
            _copyIntoView(_scope._state, _pointer, _view, size)
        }"""

/**
 * A caller can give an array its own `set` or `buffer`. Both sides of a copy are an `Int8Array`, because a `Uint8ClampedArray`
 * stores a negative number as 0.
 *
 * `byteLength` throws a `TypeError` for a `SharedArrayBuffer`. The constructor throws one for a detached buffer, also if the array
 * is empty. A full stack throws another error.
 */
internal const val jsBytesSource = """
    private fun _viewBytes(_state: _JsAny, _array: _JsAny): _JsAny {
        val _view = _viewOrNull(_state, _array)
        _require(_view != null) { "An array must be a Uint8Array or a Uint8ClampedArray, and its buffer cannot be detached, shared, resizable or the memory of Blood" }
        return _view
    }

    private fun _viewOrNull(_state: _JsAny, _array: _JsAny): _JsAny? =
        _js($TRIPLE_QUOTES{
            const arrays = Object.getPrototypeOf(Int8Array.prototype);
            const type = Reflect.get(arrays, Symbol.toStringTag, _array);
            if (type !== 'Uint8Array' && type !== 'Uint8ClampedArray') return null;
            const buffer = Reflect.get(arrays, 'buffer', _array);
            if (buffer === _state.owner.blood.view.buffer) return null;
            try {
                Reflect.get(ArrayBuffer.prototype, 'byteLength', buffer);
                if (Reflect.get(ArrayBuffer.prototype, 'resizable', buffer)) return null;
                return new Int8Array(buffer, Reflect.get(arrays, 'byteOffset', _array), Reflect.get(arrays, 'length', _array));
            } catch (error) {
                if (error instanceof TypeError) return null;
                throw error;
            }
        }$TRIPLE_QUOTES)

    private fun _lengthCappedAtIntMax(_view: _JsAny): _Int =
        _js("Math.min(_view.length, ${Int.MAX_VALUE})")

    private fun _copyFromView(_state: _JsAny, _pointer: _Int, _view: _JsAny) {
        _js("_state.owner.blood.view.set(_view, _pointer >>> 0)")
    }

    private fun _copyIntoView(_state: _JsAny, _pointer: _Int, _view: _JsAny, _size: _Int) {
        _js("_view.set(new Int8Array(_state.owner.blood.view.buffer, _pointer >>> 0, _size))")
    }
"""

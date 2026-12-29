@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.staticvar.marrow

import dev.staticvar.marrow.c.checked_divide
import dev.staticvar.marrow.c.checked_grayscale
import kotlinx.cinterop.*

internal actual object Bindings {
    actual fun divide(a: Int, b: Int): Int = memScoped {
        val result = alloc<IntVar>()
        checkTrap(checked_divide(a, b, result.ptr))
        result.value
    }

    actual fun grayscale(rgb: ByteArray, offset: Int, gray: ByteArray) {
        rgb.usePinned { input ->
            gray.usePinned { output ->
                checkTrap(checked_grayscale(input.addressOf(offset), output.addressOf(0), gray.size.toULong()))
            }
        }
    }

    private fun checkTrap(code: Int) {
        if (code != 0) throw ArithmeticException("Blood runtime trap")
    }
}

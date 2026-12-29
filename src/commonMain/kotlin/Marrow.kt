package dev.staticvar.marrow

object Marrow {
    fun divide(a: Int, b: Int): Int = Bindings.divide(a, b)

    /** Reads three RGB bytes per output pixel. Do not access either buffer during this call. */
    fun grayscale(rgb: ByteArray, gray: ByteArray, offset: Int = 0) {
        require(rgb !== gray) { "Use separate input and output arrays" }
        require(offset in 0..rgb.size && gray.size <= (rgb.size - offset) / 3) {
            "Not enough RGB data for the requested pixels"
        }
        if (gray.isNotEmpty()) Bindings.grayscale(rgb, offset, gray)
    }
}

internal expect object Bindings {
    fun divide(a: Int, b: Int): Int
    fun grayscale(rgb: ByteArray, offset: Int, gray: ByteArray)
}

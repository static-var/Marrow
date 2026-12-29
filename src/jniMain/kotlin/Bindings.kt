package dev.staticvar.marrow

internal actual object Bindings {
    init {
        System.loadLibrary("marrow_blood")
        System.loadLibrary("marrow_jni")
    }

    actual external fun divide(a: Int, b: Int): Int
    actual external fun grayscale(rgb: ByteArray, offset: Int, gray: ByteArray)
}

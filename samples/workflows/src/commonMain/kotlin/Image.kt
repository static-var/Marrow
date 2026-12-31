package com.example.workflows

/** Copies packed RGB pixels to [rgba] and makes them opaque. */
fun rgbToRgba(rgb: ByteArray, rgba: ByteArray) {
    require(rgb.size % 3 == 0) { "RGB data needs 3 bytes per pixel" }
    require(rgba.size.toLong() == rgb.size / 3 * 4L) { "RGBA output needs 4 bytes per pixel" }
    Workflows.rgbToRgba(rgb, rgba)
}

/** Multiplies the colors of packed RGBA pixels by their alpha. Rounds to the nearest value. */
fun premultiplyAlpha(rgba: ByteArray, premultiplied: ByteArray) {
    require(rgba.size % 4 == 0) { "RGBA data needs 4 bytes per pixel" }
    require(premultiplied.size == rgba.size) { "The output needs the size of the input" }
    Workflows.premultiplyAlpha(rgba, premultiplied)
}

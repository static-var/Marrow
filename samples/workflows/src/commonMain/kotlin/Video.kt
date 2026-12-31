package com.example.workflows

/** The sum of absolute differences between two 8-bit planes. Zero means that they are equal. */
fun planeDifference(before: ByteArray, after: ByteArray): Long {
    require(before.size == after.size) { "The planes need the same size" }
    return Workflows.planeDifference(before, after)
}

/** Mixes two 8-bit planes. A [weight] of 0 gives [from] and 256 gives [to]. Rounds to the nearest value, and halves up. */
fun blendPlanes(from: ByteArray, to: ByteArray, weight: Int, blended: ByteArray) {
    require(from.size == to.size && from.size == blended.size) { "The planes need the same size" }
    require(weight in 0..256) { "The weight must be from 0 to 256" }
    Workflows.blendPlanes(from, to, weight.toUInt(), blended)
}

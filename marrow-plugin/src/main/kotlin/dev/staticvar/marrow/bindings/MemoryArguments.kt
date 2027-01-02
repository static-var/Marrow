package dev.staticvar.marrow.bindings

import dev.staticvar.marrow.bindings.Parameter.ReadSlice

/**
 * The slices of a scoped call that can be arrays of the caller while the others are buffers: any one slice, all that Blood reads,
 * or all that it writes. Each set has indexes of [BoundFunction.parameters].
 *
 * A function with n slices has at most n + 2 of these sets. It has 2^n - 2 mixtures, which are too many for overloads. The object
 * already has the call with only arrays.
 */
internal val BoundFunction.mixedArraySets: List<Set<Int>>
    get() {
        val all = slices.map { it.index }.toSet()
        val reads = slices.filter { it.value is ReadSlice }.map { it.index }.toSet()
        return (all.map { setOf(it) } + listOf(reads, all - reads)).distinct().filter { it.isNotEmpty() && it != all }
    }

internal fun StringBuilder.appendMemoryCall(
    function: BoundFunction, arrays: Set<Int> = emptySet(), shadowArray: (String) -> String = { "" }, appendCall: () -> Unit,
) {
    appendLine("        override ${function.memorySignature(arrays)} {")
    appendLine("            _checkOpen()")
    for ((i, slice) in function.slices) if (i !in arrays) appendLine("            val _arg$i = _storage(${slice.escapedName})")
    val compared = function.comparedKind(arrays)
    when {
        arrays.isEmpty() -> appendAliasChecks(function, "buffers", "            ")
        compared != null -> appendLine("            ${function.mixedCheck}(\"$compared\", ${function.slices.joinToString { it.value.escapedName }})")
    }
    for ((i, slice) in function.slices) if (i in arrays) append(shadowArray(slice.escapedName))
    appendOffsetChecks(function, "            ")
    appendCall()
    appendLine("        }")
    if (arrays.isEmpty() && function.mixedArraySets.any { function.comparedKind(it) != null }) appendMixedCheck(function)
}

/**
 * The kind of the slices that must be different in a mixed call, or null if there are none. An array is never the storage of a
 * buffer. A single array needs no comparison, and neither do slices that Blood only reads, so no call compares both kinds.
 */
private fun BoundFunction.comparedKind(arrays: Set<Int>): String? =
    exclusivePairs.find { (a, b) -> (a in arrays) == (b in arrays) }?.let { (a) -> if (a in arrays) "arrays" else "buffers" }

private val BoundFunction.mixedCheck get() = "_check_$kotlinName"

/**
 * The mixed calls of [function] share this check. When each of them compared every pair, Kotlin/Native ran out of memory at 64
 * slices. Kotlin does not compile a comparison of `Bytes` and `ByteArray`, so both are a `T` here.
 */
private fun StringBuilder.appendMixedCheck(function: BoundFunction) {
    appendLine()
    appendLine("        private fun <T> ${function.mixedCheck}(_kind: _String, ${function.slices.joinToString { "${it.value.escapedName}: T" }}) {")
    appendAliasChecks(function, "\$_kind", "            ")
    appendLine("        }")
}

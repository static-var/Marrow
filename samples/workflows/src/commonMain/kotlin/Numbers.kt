package com.example.workflows

/** The exact total. `IntArray.sum()` returns an `Int`, which can overflow. */
fun exactSum(values: IntArray): Long = Workflows.sum(values)

/** The exact sum of squares, such as the energy of PCM16 samples. It cannot overflow. */
fun sumOfSquares(values: ShortArray): Long = Workflows.sumOfSquares(values)

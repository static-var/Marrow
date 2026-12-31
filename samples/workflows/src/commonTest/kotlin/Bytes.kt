package com.example.workflows

fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

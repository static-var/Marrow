package dev.staticvar.marrow.bindings

import kotlin.test.Test
import kotlin.test.assertEquals

class WebMemorySourcesTest {
    @Test fun propertiesStartAsNull() {
        for (spec in listOf(marrow, probe, taken)) for (wasmJs in listOf(false, true)) {
            val properties = webKotlin(spec, byteArrayOf(0, 97, 115, 109, 1, 0, 0, 0), wasmJs).lines()
                .filter { it.startsWith("private va") }
            assertEquals(properties.map { it.substringBefore(" = ") + " = null" }, properties)
        }
    }
}

package probe

import kotlin.test.*

/** A JavaScript engine may change the bits of a NaN, so `samples/web` leaves this file out. */
class NaNBitsTest {
    @Test fun floatKeepsTheSignAndPayloadOfANaN() {
        val negativeNaN = Float.fromBits(0xFFC12345.toInt())
        assertEquals(negativeNaN.toRawBits(), Probe.divideFloat(negativeNaN, 1f).toRawBits())
    }
}

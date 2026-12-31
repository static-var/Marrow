package hidden

// The bindings in this package use Kotlin types and functions with these names. The binding object itself is `ULong`.

class Byte
class Short
class Int
class Long
class UByte
class UShort
class UInt
class Float
class Double
class Boolean
class String

class ByteArray
class ShortArray
class IntArray
class LongArray
class FloatArray
class DoubleArray

class ByteVar
class DoubleVar
class ULongVar

class ArithmeticException
class System
annotation class JvmName(val name: kotlin.String)
class Suppress
class OptIn

private fun wrongCall(): Nothing = throw kotlin.AssertionError("The bindings called a function of the consumer")

fun require(value: kotlin.Boolean, message: () -> kotlin.Any): kotlin.Unit = wrongCall()
fun check(value: kotlin.Boolean, message: () -> kotlin.Any): kotlin.Unit = wrongCall()
fun kotlin.String.encodeToByteArray(throwOnInvalidSequence: kotlin.Boolean): kotlin.ByteArray = wrongCall()
fun kotlin.ByteArray.decodeToString(endIndex: kotlin.Int, throwOnInvalidSequence: kotlin.Boolean): kotlin.String = wrongCall()
fun kotlin.ByteArray.isEmpty(): kotlin.Boolean = wrongCall()
fun kotlin.Int.toULong(): kotlin.ULong = wrongCall()
fun kotlin.Float.Companion.fromBits(bits: kotlin.Int): kotlin.Float = wrongCall()

fun <R> memScoped(block: kotlin.Any.() -> R): R = wrongCall()
fun <T> kotlin.Any.alloc(): T = wrongCall()
fun <T> kotlin.Any.allocArray(length: kotlin.Int): T = wrongCall()
fun <T, R> T.usePinned(block: (T) -> R): R = wrongCall()
fun <T> kotlin.Any.addressOf(index: kotlin.Int): T = wrongCall()
fun <R> kotlin.Int.convert(): R = wrongCall()
fun kotlin.Any.toKString(): kotlin.String = wrongCall()
val <T> T.ptr: T get() = wrongCall()
val <T> T.value: T get() = wrongCall()

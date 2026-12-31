package consumer.raw

import java.io.File
import java.io.InputStream
import java.io.OutputStream

// The code that loads the libraries uses Kotlin functions with these names.

private fun wrongCall(): Nothing = throw AssertionError("The bindings called a function of the consumer")

fun <T> listOf(vararg items: T): List<T> = wrongCall()
fun <T, R> List<T>.map(transform: (T) -> R): List<R> = wrongCall()
fun <T> List<T>.forEach(action: (T) -> Unit): Unit = wrongCall()
fun <T> T.also(block: (T) -> Unit): T = wrongCall()
fun <T : AutoCloseable, R> T.use(block: (T) -> R): R = wrongCall()
fun InputStream.copyTo(out: OutputStream): Long = wrongCall()
fun File.outputStream(): OutputStream = wrongCall()
fun File.resolve(relative: String): File = wrongCall()
fun File.deleteRecursively(): Boolean = wrongCall()
val <T : Any> T.javaClass: Class<T> get() = wrongCall()

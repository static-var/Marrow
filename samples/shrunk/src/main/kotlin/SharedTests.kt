package dev.staticvar.marrow.samples.shrunk

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import dev.staticvar.marrow.MarrowTest

/** Runs the shared tests inside the app and reports each result to `am instrument`. */
class SharedTests : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val tests = MarrowTest()
        for (test in listOf(
            tests::trapDoesNotPoisonNextCall,
            tests::primaryColors,
            tests::compareRandomPixels,
            tests::rejectsInvalidBuffers,
        )) {
            val failure = runCatching { test() }.exceptionOrNull()
            sendStatus(0, Bundle().apply { putString(test.name, failure?.stackTraceToString() ?: "passed") })
        }
        finish(Activity.RESULT_OK, Bundle())
    }
}

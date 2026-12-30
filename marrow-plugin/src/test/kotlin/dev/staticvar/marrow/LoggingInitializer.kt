package dev.staticvar.marrow

import org.gradle.api.logging.Logging
import org.junit.platform.launcher.LauncherSession
import org.junit.platform.launcher.LauncherSessionListener

/** Initializes logging before the parallel tests. SLF4J gives other threads a logger that Gradle cannot use until it is ready. */
class LoggingInitializer : LauncherSessionListener {
    override fun launcherSessionOpened(session: LauncherSession) {
        Logging.getLogger(LoggingInitializer::class.java)
    }
}

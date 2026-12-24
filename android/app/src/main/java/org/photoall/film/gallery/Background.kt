package org.photoall.film.gallery

import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException

/**
 * Work for a screen's own thread, dropped once the screen is gone: a media change or a
 * finished decode can still ask for more after onDestroy has shut the executor down
 * (on some phones the system's media scanner makes that common).
 */
fun ExecutorService.later(task: () -> Unit) {
    if (isShutdown) return
    try {
        execute {
            if (isShutdown || Thread.currentThread().isInterrupted) return@execute
            // an error in the task is reported, and the thread lives on for the next one;
            // normal cancellation from onDestroy() -> shutdownNow() is never a crash.
            try {
                task()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (_: java.nio.channels.ClosedByInterruptException) {
                Thread.currentThread().interrupt()
            } catch (e: Throwable) {
                if (isShutdown || Thread.currentThread().isInterrupted) return@execute
                android.util.Log.e("later", "task failed", e)
                Thread.currentThread().let { t -> Thread.getDefaultUncaughtExceptionHandler()?.uncaughtException(t, e) }
            }
        }
    } catch (_: RejectedExecutionException) {
        // shut down between the check and the call: nothing to do
    }
}

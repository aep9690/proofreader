package io.github.aep9690.proofreader

import androidx.tracing.trace
import io.github.aep9690.proofreader.core.coreVersion
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** State of the Rust measurement core, as shown on screen. */
sealed interface CoreStatus {
    /** Still loading. */
    data object Loading : CoreStatus

    /** Loaded; [version] is the Rust crate version. */
    data class Ready(
        val version: String,
    ) : CoreStatus

    /** Could not load; the app keeps running and shows [message]. */
    data class Failed(
        val message: String,
    ) : CoreStatus
}

/**
 * Loads the Rust library on [dispatcher] (never the main thread) and reports its version.
 * A load failure becomes [CoreStatus.Failed] instead of a crash.
 */
suspend fun loadCore(dispatcher: CoroutineDispatcher = Dispatchers.Default): CoreStatus =
    withContext(dispatcher) {
        trace("Proofreader.loadCore") {
            @Suppress("TooGenericExceptionCaught") // UnsatisfiedLinkError, uniffi errors, …
            try {
                CoreStatus.Ready(coreVersion())
            } catch (e: Throwable) {
                if (e is VirtualMachineError) throw e
                CoreStatus.Failed(e.message ?: e::class.java.simpleName)
            }
        }
    }

package io.github.aep9690.proofreader.ar

import android.app.Activity
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Session
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.UnavailableException

/**
 * Owns the ARCore [Session]: checks that ARCore is installed, configures raw depth, and
 * follows the activity lifecycle. Call from the main thread, with the GL thread paused
 * (GLSurfaceView.onPause) around [pause] and [close].
 */
class ArController(
    private val activity: Activity,
) {
    var session: Session? = null
        private set

    private var installRequested = false

    /** Result of [resume]: the session, or a message for the user. */
    sealed interface Outcome {
        data class Ready(
            val session: Session,
        ) : Outcome

        data class Problem(
            val message: String,
        ) : Outcome
    }

    fun resume(): Outcome {
        val existing = session
        val s =
            existing ?: when (val created = create()) {
                is Outcome.Ready -> created.session.also { session = it }
                is Outcome.Problem -> return created
            }
        return try {
            s.resume()
            Outcome.Ready(s)
        } catch (e: CameraNotAvailableException) {
            Outcome.Problem("Camera unavailable (another app may be using it): ${e.message}")
        }
    }

    fun pause() {
        session?.pause()
    }

    fun close() {
        session?.close()
        session = null
    }

    private fun create(): Outcome =
        try {
            val install = ArCoreApk.getInstance().requestInstall(activity, !installRequested)
            if (install == ArCoreApk.InstallStatus.INSTALL_REQUESTED) {
                // Play Store opens; this activity resumes again once the install finishes.
                installRequested = true
                Outcome.Problem("Installing Google Play Services for AR…")
            } else {
                configured(Session(activity))
            }
        } catch (e: UnavailableException) {
            Outcome.Problem("ARCore unavailable: ${e::class.java.simpleName}")
        }

    private fun configured(s: Session): Outcome {
        if (!s.isDepthModeSupported(Config.DepthMode.AUTOMATIC)) {
            s.close()
            return Outcome.Problem("This phone does not support ARCore depth.")
        }
        s.configure(
            Config(s).apply {
                depthMode = Config.DepthMode.AUTOMATIC
                // Dough is close; autofocus keeps the near field sharp (fixed focus is far).
                focusMode = Config.FocusMode.AUTO
                // Nothing here uses planes, light estimation or anchors: less work per frame.
                planeFindingMode = Config.PlaneFindingMode.DISABLED
                lightEstimationMode = Config.LightEstimationMode.DISABLED
            },
        )
        return Outcome.Ready(s)
    }
}

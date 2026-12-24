package io.github.aep9690.proofreader.ar

import android.app.Activity
import android.util.Size
import com.google.ar.core.ArCoreApk
import com.google.ar.core.CameraConfig
import com.google.ar.core.CameraConfigFilter
import com.google.ar.core.Config
import com.google.ar.core.Session
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.UnavailableException
import com.google.ar.core.exceptions.UnsupportedConfigurationException
import io.github.aep9690.proofreader.recording.CameraInfo
import io.github.aep9690.proofreader.recording.SettingsMeta

/**
 * Owns the ARCore [Session]: checks that ARCore is installed, configures the one capture
 * setup the spike uses, and follows the activity lifecycle. Call from the main thread, with the
 * GL thread paused (GLSurfaceView.onPause) around [pause] and [close].
 *
 * The setup is raw depth only, autofocus, and 1280×720 for both the CPU image and the GPU
 * texture; docs/SPIKE.md ("Capture setup") has the comparison behind it.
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

    /** Settings as stored in a recording's meta.json. */
    fun settingsMeta(): SettingsMeta =
        SettingsMeta(
            depthMode = "raw_depth_only",
            focusMode = "auto",
            camera = session?.let { info(it.cameraConfig) },
        )

    fun resume(): Outcome {
        val s =
            session ?: when (val created = create()) {
                is Outcome.Ready -> created.session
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
        if (!s.isDepthModeSupported(Config.DepthMode.RAW_DEPTH_ONLY)) {
            s.close()
            return Outcome.Problem("This phone does not support ARCore raw depth.")
        }
        return try {
            // Without a match, keep the configuration ARCore picked: meta.json records which one ran.
            s.getSupportedCameraConfigs(backCamera(s)).firstOrNull(::isPreferred)?.let { s.cameraConfig = it }
            s.configure(
                Config(s).apply {
                    depthMode = Config.DepthMode.RAW_DEPTH_ONLY
                    focusMode = Config.FocusMode.AUTO
                    // Nothing here uses planes, light estimation or anchors: less work per frame.
                    planeFindingMode = Config.PlaneFindingMode.DISABLED
                    lightEstimationMode = Config.LightEstimationMode.DISABLED
                },
            )
            session = s
            Outcome.Ready(s)
        } catch (e: UnsupportedConfigurationException) {
            s.close()
            Outcome.Problem("Not supported on this phone: ${e.message}")
        }
    }

    private companion object {
        val PREFERRED_SIZE = Size(1280, 720)
        const val PREFERRED_FPS = 30

        fun backCamera(s: Session): CameraConfigFilter =
            CameraConfigFilter(s).setFacingDirection(CameraConfig.FacingDirection.BACK)

        fun isPreferred(c: CameraConfig): Boolean =
            c.imageSize == PREFERRED_SIZE && c.textureSize == PREFERRED_SIZE && c.fpsRange.upper == PREFERRED_FPS

        fun info(c: CameraConfig): CameraInfo =
            CameraInfo(
                imageWidth = c.imageSize.width,
                imageHeight = c.imageSize.height,
                textureWidth = c.textureSize.width,
                textureHeight = c.textureSize.height,
                fpsMin = c.fpsRange.lower,
                fpsMax = c.fpsRange.upper,
                depthSensor = c.depthSensorUsage == CameraConfig.DepthSensorUsage.REQUIRE_AND_USE,
                stereo = c.stereoCameraUsage == CameraConfig.StereoCameraUsage.REQUIRE_AND_USE,
                cameraId = c.cameraId,
            )
    }
}

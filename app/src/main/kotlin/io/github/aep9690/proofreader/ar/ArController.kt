package io.github.aep9690.proofreader.ar

import android.app.Activity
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

/** Capture settings the spike can switch between, to compare them in recordings. */
data class CaptureSettings(
    /** RAW_DEPTH_ONLY instead of AUTOMATIC (which also produces smoothed depth). */
    val rawDepthOnly: Boolean = false,
    /** Fixed focus instead of autofocus. */
    val fixedFocus: Boolean = false,
    /** Index into [ArController.cameraConfigs]; -1 until the session has started. */
    val cameraConfig: Int = -1,
)

/**
 * Owns the ARCore [Session]: checks that ARCore is installed, applies [CaptureSettings], and
 * follows the activity lifecycle. Call from the main thread, with the GL thread paused
 * (GLSurfaceView.onPause) around [pause], [apply] and [close].
 */
class ArController(
    private val activity: Activity,
) {
    var session: Session? = null
        private set

    var settings = CaptureSettings()
        private set

    /** Back-camera configurations this phone offers ARCore. Empty until the first [resume]. */
    var cameraConfigs: List<CameraInfo> = emptyList()
        private set

    private var configs: List<CameraConfig> = emptyList()
    private var installRequested = false

    /** Result of [resume] and [apply]: the session, or a message for the user. */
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
            depthMode = if (settings.rawDepthOnly) "raw_depth_only" else "automatic",
            focusMode = if (settings.fixedFocus) "fixed" else "auto",
            camera = cameraConfigs.getOrNull(settings.cameraConfig),
            smoothDepth = !settings.rawDepthOnly,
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

    /**
     * Switches to [new] settings. The session must be paused; [resume] it afterwards. On a
     * problem the previous settings stay in effect.
     */
    fun apply(new: CaptureSettings): Outcome {
        val s = session ?: return Outcome.Problem("Camera not started")
        val mode = if (new.rawDepthOnly) Config.DepthMode.RAW_DEPTH_ONLY else Config.DepthMode.AUTOMATIC
        val config = configs.getOrNull(new.cameraConfig)
        return try {
            if (!s.isDepthModeSupported(mode)) {
                throw UnsupportedConfigurationException("depth mode ${mode.name.lowercase()}")
            }
            if (config != null && new.cameraConfig != settings.cameraConfig) s.cameraConfig = config
            s.configure(
                Config(s).apply {
                    depthMode = mode
                    focusMode = if (new.fixedFocus) Config.FocusMode.FIXED else Config.FocusMode.AUTO
                    // Nothing here uses planes, light estimation or anchors: less work per frame.
                    planeFindingMode = Config.PlaneFindingMode.DISABLED
                    lightEstimationMode = Config.LightEstimationMode.DISABLED
                },
            )
            settings = new
            Outcome.Ready(s)
        } catch (e: UnsupportedConfigurationException) {
            Outcome.Problem("Not supported on this phone: ${e.message}")
        }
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
        val filter = CameraConfigFilter(s).setFacingDirection(CameraConfig.FacingDirection.BACK)
        configs = s.getSupportedCameraConfigs(filter)
        cameraConfigs = configs.map(::info)
        session = s
        // Keep settings chosen earlier (the session is re-created after an ARCore install);
        // otherwise start from the camera configuration ARCore picked.
        val camera = settings.cameraConfig.takeIf { it >= 0 } ?: cameraConfigs.indexOf(info(s.cameraConfig))
        val outcome = apply(settings.copy(cameraConfig = camera))
        if (outcome is Outcome.Problem) close()
        return outcome
    }

    private companion object {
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

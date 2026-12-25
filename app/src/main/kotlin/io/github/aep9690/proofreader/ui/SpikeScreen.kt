package io.github.aep9690.proofreader.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.opengl.GLSurfaceView
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.aep9690.proofreader.BuildConfig
import io.github.aep9690.proofreader.CoreStatus
import io.github.aep9690.proofreader.ProofreaderApp
import io.github.aep9690.proofreader.ar.ArController
import io.github.aep9690.proofreader.ar.ArStatus
import io.github.aep9690.proofreader.ar.DepthRenderer
import io.github.aep9690.proofreader.recording.MediaStoreFiles
import io.github.aep9690.proofreader.recording.RecordingFormat
import io.github.aep9690.proofreader.recording.RecordingMeta
import io.github.aep9690.proofreader.recording.RecordingSummary
import io.github.aep9690.proofreader.recording.RecordingWriter
import io.github.aep9690.proofreader.recording.Recordings
import io.github.aep9690.proofreader.recording.ScanDetails
import io.github.aep9690.proofreader.recording.writeWhole
import io.github.aep9690.proofreader.sensors.Barometer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

internal val Black = Color(0xFF000000)
internal val White = Color(0xFFFFFFFF)
internal val Accent = Color(0xFFFF5A1F)
internal val Secondary = Color(0xFFA3A3A3)
internal val Divider = Color(0xFF3A3A3A)
private val OverlayScrim = Color(0x99000000)

/**
 * Feasibility-spike screen: live camera with raw depth overlaid, scanning hints, notes,
 * Record/Stop, and the list of saved recordings (pull them with
 * `adb pull /sdcard/Download/Proofreader`).
 */
@Composable
fun SpikeScreen(
    core: CoreStatus,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var hasCamera by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasCamera = it }
    LaunchedEffect(Unit) { if (!hasCamera) askCamera.launch(Manifest.permission.CAMERA) }
    val form = remember { ScanForm() }
    val todo = remember { TodoState(form) }
    LaunchedEffect(Unit) { todo.load(context.applicationContext) }
    var page by rememberSaveable { mutableStateOf(Page.SCAN) }
    BackHandler(enabled = page == Page.TODO) { page = Page.SCAN }

    Column(
        modifier
            .fillMaxSize()
            .background(Black)
            .safeDrawingPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            BasicText("Proofreader", style = Style.title.copy(fontSize = 24.sp))
            Spacer(Modifier.padding(start = 12.dp))
            BasicText(coreLabel(core), style = Style.small)
        }
        Spacer(Modifier.height(8.dp))
        PageTabs(page, onSelect = { page = it })
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxSize()) {
            if (hasCamera) {
                Column {
                    RunningExperiment(todo, onShow = { page = Page.TODO })
                    DepthCapture(form, todo::report, Modifier.fillMaxSize())
                }
            } else {
                BasicText(
                    "Proofreader needs the camera to measure dough. Tap to allow.",
                    Modifier
                        .padding(vertical = 24.dp)
                        .clickable(role = Role.Button) { askCamera.launch(Manifest.permission.CAMERA) },
                    style = TextStyle(color = Accent, fontSize = 16.sp),
                )
            }
            if (page == Page.TODO) {
                // On top of the scan page, which keeps running: closing it would end a recording and
                // make the camera find its bearings again. Touches must not reach it.
                TodoScreen(
                    todo,
                    onStart = { page = Page.SCAN },
                    Modifier.background(Black).pointerInput(Unit) { detectTapGestures {} },
                )
            }
        }
    }
}

private fun coreLabel(core: CoreStatus): String =
    when (core) {
        CoreStatus.Loading -> "core loading…"
        is CoreStatus.Ready -> "core ${core.version} · app ${BuildConfig.VERSION_NAME}"
        is CoreStatus.Failed -> "core failed: ${core.message}"
    }

/**
 * Recording state and actions for [DepthCapture]. Plain class (not a composable) so the
 * start/stop logic is in one place; Compose observes its `mutableStateOf` fields.
 */
private class Capture(
    private val activity: Activity,
    private val uiScope: CoroutineScope,
    val form: ScanForm,
    private val report: (TestEvent) -> Unit,
) {
    private val appScope = (activity.application as ProofreaderApp).appScope
    val controller = ArController(activity)
    private val barometer = Barometer(activity)
    val renderer = DepthRenderer({ activity.display.rotation }, { barometer.latestHpa })
    val glView = newGlView(activity, renderer)
    private val recordings = Recordings(activity.contentResolver)

    /** Why the camera can't run; recording is impossible meanwhile. */
    private var cameraProblem by mutableStateOf<String?>(null)

    /** What went wrong with saving. Stays until the next recording or ready mark. */
    private var storageProblem by mutableStateOf<String?>(null)
    val problem: String? get() = cameraProblem ?: storageProblem
    val cameraWorks: Boolean get() = cameraProblem == null
    var recording: Boolean
        get() = form.recording
        private set(value) {
            form.recording = value
        }
    private var savingReady by mutableStateOf(false)
    val canMarkReady: Boolean get() = !recording && !savingReady
    var showDepth by mutableStateOf(true)
        private set

    /** Waits for depth after the app was left while depth worked. */
    private var backJob: Job? = null
    private var hadDepth = false

    /** Counts starts, so files created late are matched to the recording they belong to. */
    private var generation = 0
    var saved by mutableStateOf(emptyList<RecordingSummary>())
        private set

    /** Starts or resumes the camera. Lifecycle ON_RESUME. */
    fun resume() {
        barometer.start()
        cameraProblem =
            when (val outcome = controller.resume()) {
                is ArController.Outcome.Ready -> {
                    renderer.session = outcome.session
                    if (hadDepth) {
                        backJob =
                            uiScope.launch {
                                // The first value is from before the app was left. hasDepth stays true
                                // without new depth; the distance doesn't.
                                renderer.status.drop(1).first { it.distanceMm != null }
                                report(TestEvent.CameraBack)
                            }
                    }
                    glView.onResume()
                    null
                }

                is ArController.Outcome.Problem -> {
                    outcome.message
                }
            }
        refresh()
    }

    /** Lifecycle ON_PAUSE: stops recording and the camera. */
    fun pause() {
        backJob?.cancel()
        hadDepth = renderer.status.value.hasDepth
        stop()
        glView.onPause() // waits for the GL thread, so the session is no longer in use
        barometer.stop()
        controller.pause()
    }

    fun refresh() {
        uiScope.launch {
            storage("Could not recover an unfinished recording") {
                recoverOnce.withLock {
                    val found = !recovered && recordings.recoverUnfinished()
                    recovered = true
                    found
                }
            }?.let { if (it) report(TestEvent.Recovered) }
            storage("Could not list the recordings") { recordings.list() }?.let { saved = it }
        }
    }

    /** Runs [work] off the main thread; if storage fails, shows [what] and returns null. */
    private suspend fun <T : Any> storage(
        what: String,
        work: suspend () -> T,
    ): T? =
        try {
            withContext(Dispatchers.IO) { work() }
        } catch (e: IOException) {
            storageProblem = "$what: ${e.message}"
            null
        }

    fun toggleDepth() {
        showDepth = !showDepth
        renderer.showDepth = showDepth
    }

    /** Saves the time as the moment the dough was ready. */
    fun markReady() {
        if (recording || savingReady) return
        savingReady = true
        storageProblem = null
        val json = RecordingFormat.readyJson(form.readyMark(Instant.now()))
        // Cleared now, not after saving: what is typed meanwhile belongs to the next scan.
        val putBack = form.takeMomentary()
        val files = MediaStoreFiles(activity.contentResolver, newName("ready", ++generation))
        // App scope: it is saved even if this screen is gone by then.
        appScope.launch {
            val failure =
                try {
                    withContext(Dispatchers.IO) {
                        files.writeWhole(RecordingFormat.READY, "application/json", json)
                    }
                    null
                } catch (e: IOException) {
                    e
                }
            withContext(Dispatchers.Main) {
                savingReady = false
                if (failure == null) {
                    report(TestEvent.ReadySaved)
                } else {
                    putBack()
                    storageProblem = "Could not save: ${failure.message}"
                }
                refresh()
            }
        }
    }

    fun start(status: ArStatus) {
        val type = form.scanType
        if (recording || type == null) return
        recording = true
        storageProblem = null
        val mine = ++generation
        val meta =
            RecordingMeta(
                appVersion = BuildConfig.VERSION_NAME,
                device = "${Build.MANUFACTURER} ${Build.MODEL}",
                startedAt = Instant.now().toString(),
                details = form.details(type),
                settings = controller.settingsMeta(),
                barometer = barometer.name,
                depthWidth = status.depthWidth,
                depthHeight = status.depthHeight,
            )
        val files = MediaStoreFiles(activity.contentResolver, newName("rec", mine))
        appScope.launch {
            val writer =
                try {
                    // Creating MediaStore entries is disk I/O: keep it off the main thread.
                    withContext(Dispatchers.IO) {
                        // Recovery must not see this recording's files, which are pending too.
                        recoverOnce.withLock { recovered = true }
                        RecordingWriter.start(files, meta, appScope)
                    }
                } catch (e: IOException) {
                    startFailed(mine, e)
                    return@launch
                }
            withContext(Dispatchers.Main) {
                if (recording && mine == generation) {
                    renderer.writer = writer
                } else {
                    // Stopped while the files were being created: close them straight away.
                    val final = form.details(form.scanType ?: type)
                    appScope.launch { finish(writer, final, ArStatus()) }
                }
            }
        }
    }

    private suspend fun startFailed(
        mine: Int,
        e: Exception,
    ) = withContext(Dispatchers.Main) {
        if (mine == generation) recording = false
        storageProblem = "Could not start recording: ${e.message}"
    }

    fun stop() {
        recording = false
        val writer = renderer.writer ?: return
        val last = renderer.status.value
        renderer.writer = null
        renderer.dough.clear()
        val final = form.scanType?.let(form::details) ?: writer.startDetails
        // After a storage error they were not saved, so they stay on screen.
        if (writer.error == null) form.clearMomentary()
        // App scope: the files are closed even if this screen is gone by then.
        appScope.launch { finish(writer, final, last) }
    }

    fun delete(r: RecordingSummary) {
        uiScope.launch {
            storage("Could not delete ${r.name}") { recordings.delete(r) }
            refresh()
        }
    }

    private suspend fun finish(
        writer: RecordingWriter,
        details: ScanDetails,
        last: ArStatus,
    ) {
        writer.finish(details)
        withContext(Dispatchers.Main) {
            report(
                TestEvent.Recorded(
                    details = details,
                    seconds = last.recordingSeconds,
                    frames = writer.framesWritten,
                    dropped = writer.framesDropped,
                    jumped = last.jumped,
                    marked = last.doughMarked,
                    saved = writer.error == null,
                ),
            )
            writer.error?.let { storageProblem = "Recording may be incomplete: ${it.message}" }
            refresh()
        }
    }

    companion object {
        /** Guards [recovered]: unfinished recordings are recovered once per process. */
        val recoverOnce = Mutex()
        var recovered = false
        private var lastName = ""

        /** A folder name from the time, never the same as the one before: two folders would mix. */
        fun newName(
            prefix: String,
            number: Int,
        ): String {
            val time = "$prefix-" + LocalDateTime.now().format(NAME_FORMAT)
            val name = if (lastName.startsWith(time)) "$time-$number" else time
            lastName = name
            return name
        }

        val NAME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)
    }
}

@Composable
private fun DepthCapture(
    form: ScanForm,
    report: (TestEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val activity = LocalActivity.current ?: return
    val uiScope = rememberCoroutineScope()
    val capture = remember { Capture(activity, uiScope, form, report) }
    val status by capture.renderer.status.collectAsStateWithLifecycle()

    LifecycleEffects(
        onResume = capture::resume,
        onPause = capture::pause,
        onDispose = {
            capture.renderer.session = null
            capture.controller.close()
        },
    )

    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Takes the space the controls leave, so they stay visible above the keyboard.
        CameraView(
            capture,
            status,
            Modifier
                .weight(1f, fill = false)
                .align(Alignment.CenterHorizontally),
        )
        Controls(capture, status)
        ScanTypeRow(capture.form.scanType, onSelect = { capture.form.scanType = it })
        Measurements(capture.form)
        NotesField(capture.form.notes)
        RecordingList(capture.saved, onDelete = capture::delete, Modifier.heightIn(max = 96.dp))
    }
}

/** The live camera image. Tap the dough to mark it; a ring then stays on that spot. */
@Composable
private fun CameraView(
    capture: Capture,
    status: ArStatus,
    modifier: Modifier = Modifier,
) {
    val spot = capture.renderer.doughOnView.collectAsStateWithLifecycle()
    Box(
        modifier
            .aspectRatio(CAMERA_ASPECT)
            .clipToBounds()
            .border(1.dp, if (capture.recording) Accent else Divider)
            .pointerInput(capture) { detectTapGestures { capture.renderer.dough.tap(it.x, it.y) } },
    ) {
        AndroidView(factory = { capture.glView }, modifier = Modifier.fillMaxSize())
        Canvas(Modifier.fillMaxSize()) {
            // Read here, not above: only the drawing repeats as the spot moves.
            val p = spot.value ?: return@Canvas
            drawCircle(Accent, 18.dp.toPx(), Offset(p.x * size.width, p.y * size.height), style = Stroke(3.dp.toPx()))
        }
        StatusOverlay(status, capture.problem, Modifier.padding(8.dp))
        BasicText(
            if (capture.showDepth) "Hide depth" else "Show depth",
            Modifier
                .align(Alignment.BottomEnd)
                .clickable(role = Role.Button, onClick = capture::toggleDepth)
                .padding(8.dp)
                .background(OverlayScrim)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            style = TextStyle(color = White, fontSize = 14.sp),
        )
    }
}

@Composable
private fun Controls(
    capture: Capture,
    status: ArStatus,
    modifier: Modifier = Modifier,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PillButton(
            text =
                when {
                    capture.recording -> "Stop"
                    capture.form.scanType == null -> "Pick a scan type"
                    !capture.form.numbersValid -> "Check numbers"
                    else -> "Record"
                },
            enabled = capture.recording || (status.hasDepth && capture.cameraWorks && capture.form.canRecord),
            filled = true,
            onClick = { if (capture.recording) capture.stop() else capture.start(status) },
            modifier = Modifier.weight(1f),
        )
        ReadyButton(capture.canMarkReady, capture.form.numbersValid, onReady = capture::markReady, Modifier.weight(1f))
    }
}

/** Portrait camera image (4:3 sensor, rotated). */
private const val CAMERA_ASPECT = 3f / 4f
private const val GLES_VERSION = 3
private const val COLOR_BITS = 8
private const val DEPTH_BITS = 16

internal fun newGlView(
    activity: Activity,
    renderer: DepthRenderer,
): GLSurfaceView =
    GLSurfaceView(activity).apply {
        preserveEGLContextOnPause = true
        setEGLContextClientVersion(GLES_VERSION)
        setEGLConfigChooser(COLOR_BITS, COLOR_BITS, COLOR_BITS, COLOR_BITS, DEPTH_BITS, 0)
        setRenderer(renderer)
        renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        setWillNotDraw(false)
        keepScreenOn = true // a screen timeout would end the recording
    }

@Composable
private fun LifecycleEffects(
    onResume: () -> Unit,
    onPause: () -> Unit,
    onDispose: () -> Unit,
) {
    val owner = LocalLifecycleOwner.current
    // Always call the latest lambdas without re-registering the observer.
    val resume by rememberUpdatedState(onResume)
    val pause by rememberUpdatedState(onPause)
    val dispose by rememberUpdatedState(onDispose)
    DisposableEffect(owner) {
        val observer =
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> resume()
                    Lifecycle.Event.ON_PAUSE -> pause()
                    else -> Unit
                }
            }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            dispose()
        }
    }
}

/** Tells the user how to hold the phone, from the distance to what it points at. */
private fun distanceHint(distanceMm: Int?): String =
    when {
        distanceMm == null -> "No distance: point at the dough"
        distanceMm < MIN_DISTANCE_MM -> "${distanceMm / MM_PER_CM} cm: move back"
        distanceMm > MAX_DISTANCE_MM -> "${distanceMm / MM_PER_CM} cm: move closer"
        else -> "${distanceMm / MM_PER_CM} cm: good"
    }

// Depth-from-motion fails below about 20 cm, and noise grows with distance (docs/SPIKE.md).
private const val MIN_DISTANCE_MM = 250
private const val MAX_DISTANCE_MM = 400
private const val MM_PER_CM = 10

/** One slow circle around the bowl. Shorter sweeps gave unreliable volumes. */
private const val SWEEP_SECONDS = 30

@Composable
private fun StatusOverlay(
    status: ArStatus,
    problem: String?,
    modifier: Modifier = Modifier,
) {
    val lines =
        buildList {
            problem?.let { add(it) }
            status.error?.let { add(it) }
            add(status.tracking)
            add(
                if (status.hasDepth) {
                    distanceHint(status.distanceMm)
                } else {
                    "Waiting for depth… move slowly"
                },
            )
            if (status.jumped) add("Tracking jumped: stop and redo this sweep, more slowly")
            when {
                status.tapMissed -> add("No depth there: tap the dough again")
                status.hasDepth && !status.doughMarked -> add("Tap the dough to mark it")
            }
            if (status.framesWritten > 0 || status.framesDropped > 0) {
                add("${status.recordingSeconds} s of about $SWEEP_SECONDS · dropped ${status.framesDropped}")
            }
        }
    Column(
        modifier
            .background(OverlayScrim)
            .padding(6.dp),
    ) {
        lines.forEach { BasicText(it, style = TextStyle(color = White, fontSize = 16.sp)) }
    }
}

@Composable
internal fun PillButton(
    text: String,
    enabled: Boolean,
    filled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val color = if (enabled) Accent else Divider
    Box(
        modifier
            .height(52.dp)
            .background(if (filled) color else Black)
            .border(1.dp, color)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(text, style = TextStyle(color = if (filled) Black else color, fontSize = 18.sp))
    }
}

@Composable
private fun RecordingList(
    items: List<RecordingSummary>,
    onDelete: (RecordingSummary) -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirming by remember { mutableStateOf<String?>(null) }
    LazyColumn(modifier) {
        if (items.isEmpty()) {
            item {
                BasicText("No recordings yet.", style = TextStyle(color = Secondary, fontSize = 14.sp))
            }
        }
        items(items, key = { it.name }) { r ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicText(
                    "${r.name}  ${"%.1f".format(Locale.ROOT, r.bytes / BYTES_PER_MB)} MB",
                    Modifier.weight(1f),
                    style = TextStyle(color = White, fontSize = 14.sp),
                )
                val asking = confirming == r.name
                BasicText(
                    if (asking) "Tap again to delete" else "Delete",
                    Modifier.clickable(role = Role.Button) {
                        if (asking) {
                            confirming = null
                            onDelete(r)
                        } else {
                            confirming = r.name
                        }
                    },
                    style = TextStyle(color = if (asking) Accent else Secondary, fontSize = 14.sp),
                )
            }
        }
    }
}

private const val BYTES_PER_MB = 1_000_000.0

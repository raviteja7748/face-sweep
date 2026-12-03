package com.facesweep

import android.Manifest
import android.app.DatePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import android.os.VibrationEffect
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.util.Rational
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ViewPort
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.camera.video.Quality
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.app.ActivityCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        val store = ScanStore(applicationContext)
        scheduleVideoCleanup(applicationContext)
        setContent { FaceSweepTheme { FaceSweep(store) } }
    }
}

private enum class Screen(val depth: Int) { HOME(0), CAMERA(1), DEMO(1), HISTORY(1), TOOLS(1), RECORD(2) }

/** The hero entrance plays once per app launch, not every time Home comes back. */
private var homeEntered = false

@Composable
private fun FaceSweep(store: ScanStore) {
    val context = LocalContext.current
    val reduce = LocalReduceMotion.current
    val routine = remember(store) { RoutineStore(context.noBackupFilesDir) }
    var calibrating by rememberSaveable { mutableStateOf(false) }
    var products by remember { mutableStateOf(emptyList<ProductEvent>()) }
    var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
    var records by remember { mutableStateOf(emptyList<ScanRecord>()) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = records.firstOrNull { it.folder.name == selectedId }
    var notice by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var recordBack by rememberSaveable { mutableStateOf(Screen.HISTORY) }
    LaunchedEffect(refresh) {
        records = withContext(Dispatchers.IO) { store.list().also { store.removeExpiredVideos(records = it) } }
        products = withContext(Dispatchers.IO) { runCatching { routine.list() }.getOrDefault(emptyList()) }
    }

    var deniedPermanently by rememberSaveable { mutableStateOf(false) }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { given ->
        val activity = context as? android.app.Activity
        deniedPermanently = !given && activity != null &&
            !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CAMERA)
        if (given) screen = Screen.CAMERA
        else notice = if (deniedPermanently) "Tap scan again to open Android camera permissions."
            else "Allow camera access to take a scan."
    }

    fun startScan(calibrate: Boolean = false) {
        calibrating = calibrate
        notice = null
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED) {
            screen = Screen.CAMERA
        } else if (deniedPermanently) {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null)))
        } else cameraPermission.launch(Manifest.permission.CAMERA)
    }

    fun openRecord(record: ScanRecord, from: Screen) {
        calibrating = false
        selectedId = record.folder.name
        recordBack = from
        screen = Screen.RECORD
    }

    BackHandler(screen != Screen.HOME) {
        screen = when {
            (screen == Screen.CAMERA || screen == Screen.RECORD) && calibrating -> Screen.TOOLS
            screen == Screen.RECORD -> recordBack
            else -> Screen.HOME
        }
    }
    Surface(modifier = Modifier.fillMaxSize(), color = Fs.Ground) {
        AnimatedContent(
            targetState = screen,
            modifier = Modifier.fillMaxSize().safeDrawingPadding(),
            transitionSpec = { screenTransition(initialState.depth, targetState.depth, reduce) },
            label = "screen"
        ) { shown ->
            Column(Modifier.fillMaxSize()) {
                when (shown) {
                    Screen.HOME -> Home(records, notice, { startScan() }, { screen = Screen.DEMO },
                        { screen = Screen.HISTORY }, { screen = Screen.TOOLS }) { openRecord(it, Screen.HOME) }
                    Screen.DEMO -> Demo { screen = Screen.HOME }
                    Screen.CAMERA -> CameraScreen(store, calibrating, {
                        screen = if (calibrating) Screen.TOOLS else Screen.HOME
                    }) { saved ->
                        selectedId = saved.folder.name
                        recordBack = Screen.HISTORY
                        records = listOf(saved) + records.filter { it.folder != saved.folder }
                        refresh++
                        screen = if (calibrating) Screen.TOOLS else Screen.RECORD
                    }
                    Screen.HISTORY -> History(records, { screen = Screen.HOME }, { startScan() }) {
                        openRecord(it, Screen.HISTORY)
                    }
                    Screen.RECORD -> selected?.let { record ->
                        RecordDetail(record, records, products) { screen = recordBack }
                    }
                    Screen.TOOLS -> ToolsScreen(store, routine, calibrationRecords(records, frontCamera = true).size, products,
                        notice, { notice = null; screen = Screen.HOME }, { startScan(true) }, { refresh++ })
                }
            }
        }
    }
}

private fun screenTransition(from: Int, to: Int, reduce: Boolean): ContentTransform {
    if (reduce) return fadeIn(tween(90)) togetherWith fadeOut(tween(90))
    val forward = to >= from
    val enter = slideInHorizontally(spring(dampingRatio = .9f, stiffness = 380f)) { w -> if (forward) w / 5 else -w / 5 } +
        fadeIn(tween(260, delayMillis = 40)) + scaleIn(tween(320, easing = FastOutSlowInEasing), initialScale = .97f)
    val exit = slideOutHorizontally(tween(260, easing = FastOutLinearInEasing)) { w -> if (forward) -w / 8 else w / 8 } +
        fadeOut(tween(160)) + scaleOut(tween(260), targetScale = .98f)
    return enter togetherWith exit
}

// ---------------------------------------------------------------------------------------------
// Home
// ---------------------------------------------------------------------------------------------

@Composable
private fun Home(records: List<ScanRecord>, notice: String?, start: () -> Unit, demo: () -> Unit,
    history: () -> Unit, tools: () -> Unit, open: (ScanRecord) -> Unit) {
    val reduce = LocalReduceMotion.current
    val entrance = remember { Animatable(if (reduce || homeEntered) 1f else 0f) }
    LaunchedEffect(Unit) {
        entrance.animateTo(1f, tween(1500, easing = FastOutSlowInEasing))
        homeEntered = true
    }
    fun after(delay: Float) = ((entrance.value - delay) / (1f - delay)).coerceIn(0f, 1f)
    val scans = records.filter { !it.calibration }
    TopBar("Face Sweep") {
        Box(Modifier.clip(Fs.Pill).border(1.dp, Fs.Line, Fs.Pill).pressable(onClick = tools)
            .heightIn(min = 44.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
            Text("Settings", style = FsType.Label)
        }
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        DotHead(Modifier.fillMaxWidth().height(320.dp), entrance = entrance.value)
        Column(Modifier.graphicsLayer {
            alpha = after(.35f); translationY = (1 - after(.35f)) * 24.dp.toPx()
        }, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Track your skin with one slow sweep.", style = FsType.Hero)
            Text("Left cheek, front and right cheek in one pass. The phone checks the light before it keeps a frame, and every scan stays on this phone.",
                style = FsType.Body)
        }
        Column(Modifier.graphicsLayer { alpha = after(.55f) }, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            FsButton("Start scan", modifier = Modifier.fillMaxWidth(), onClick = start)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FsButton("Practice the sweep", ButtonKind.SECOND, Modifier.weight(1f), onClick = demo)
                FsButton("History", ButtonKind.SECOND, Modifier.weight(1f), onClick = history)
            }
            notice?.let { StatePill(it, Fs.Coral) }
        }
        scans.firstOrNull()?.let { last ->
            Row(
                Modifier.fillMaxWidth().clip(Fs.Card).background(Fs.Surface).border(1.dp, Fs.Line, Fs.Card)
                    .pressable { open(last) }.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ScanImage(last, SweepAngle.CENTER, Modifier.size(64.dp, 80.dp).clip(Fs.Small), ContentScale.Crop, sample = 8)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Last scan", style = FsType.Small)
                    Text(relativeDay(last.timestamp), style = FsType.Section)
                    Text(time(last.timestamp), style = FsType.Small)
                }
                Chevron()
            }
        }
        ConsistencyPanel(scans)
        Text("No account, no upload. The app has no internet permission.", style = FsType.Small,
            modifier = Modifier.padding(bottom = 24.dp))
    }
}

/** Four weeks of days as dots. A filled dot is a day with a scan; the ring is today. */
@Composable
private fun ConsistencyPanel(scans: List<ScanRecord>) {
    val today = LocalDate.now()
    val days = remember(scans) { scans.map { day(it.timestamp) }.toSet() }
    val recent = (0 until 28).count { today.minusDays(it.toLong()) in days }
    val thisWeek = (0 until 7).count { today.minusDays(it.toLong()) in days }
    Panel {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text(recent.toString(), style = FsType.Number)
                Text(if (recent == 1) "scan day in 4 weeks" else "scan days in 4 weeks", style = FsType.Small)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(thisWeek.toString(), style = FsType.Title)
                Text("this week", style = FsType.Small)
            }
        }
        Canvas(Modifier.fillMaxWidth().height(64.dp).semantics {
            contentDescription = "$recent days with a scan in the last four weeks"
        }) {
            val gap = size.width / 14f
            val r = minOf(gap * .3f, 7.dp.toPx())
            for (i in 0 until 28) {
                val date = today.minusDays((27 - i).toLong())
                val c = Offset(gap * (i % 14) + gap / 2, if (i < 14) size.height * .27f else size.height * .73f)
                if (date in days) drawCircle(Fs.Glow, r, c) else drawCircle(Fs.Raised, r, c)
                if (date == today) drawCircle(Fs.Ink, r + 3.dp.toPx(), c, style = Stroke(1.5.dp.toPx()))
            }
        }
    }
}

@Composable
private fun Chevron(color: Color = Fs.Muted) {
    Canvas(Modifier.size(14.dp)) {
        val w = size.width
        drawLine(color, Offset(w * .32f, w * .12f), Offset(w * .72f, w * .5f), 2.dp.toPx(), StrokeCap.Round)
        drawLine(color, Offset(w * .72f, w * .5f), Offset(w * .32f, w * .88f), 2.dp.toPx(), StrokeCap.Round)
    }
}

// ---------------------------------------------------------------------------------------------
// Practice guide and live scan
// ---------------------------------------------------------------------------------------------

@Composable
private fun Demo(back: () -> Unit) {
    var step by remember { mutableIntStateOf(0) }
    val status = when (step) {
        0 -> ScanStatus(issue = ScanIssue.BRIGHT)
        1 -> ScanStatus()
        2 -> ScanStatus(angle = SweepAngle.LEFT)
        3 -> ScanStatus(angle = SweepAngle.CENTER)
        4 -> ScanStatus(angle = SweepAngle.RIGHT)
        else -> ScanStatus(complete = true)
    }
    val yaw = when (step) { 3 -> -30f; 5 -> 30f; else -> 0f }
    TopBar("Practice the sweep", back)
    ScannerLayout(status, live = null, demoYaw = yaw, camera = null, error = null) {
        FsButton(when (step) {
            0 -> "Move into shade"
            1 -> "Center my face"
            2 -> "Move toward my left cheek"
            3 -> "Sweep back across the center"
            4 -> "Keep sweeping to my right cheek"
            else -> "Finish practice"
        }, modifier = Modifier.fillMaxWidth()) {
            if (status.complete) back() else step++
        }
    }
}

@Composable
private fun CameraScreen(store: ScanStore, calibration: Boolean, back: () -> Unit,
    onSaved: (ScanRecord) -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val executor = remember(context) { ContextCompat.getMainExecutor(context) }
    val view = remember(context) {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    var session by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf(ScanStatus()) }
    var live by remember { mutableStateOf<LiveFace?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var started by remember { mutableStateOf(false) }
    var clipNotice by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val savedCallback by rememberUpdatedState(onSaved)

    DisposableEffect(lifecycle, session) {
        status = ScanStatus()
        live = null
        error = null
        started = false
        saving = false
        clipNotice = null
        val active = AtomicBoolean(true)
        val vibrator = context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        var video = sweepVideo()
        var clip: ScanVideo? = null
        var videoSupported = true
        var videoAttempted = false
        var lastTick = 0L
        lateinit var analyzer: SweepCamera
        fun change(next: ScanStatus) {
            if (status.angle != next.angle && next.angle != null) {
                if (!calibration && videoSupported && !videoAttempted) {
                    videoAttempted = true
                    analyzer.paused = true
                    clipNotice = "Starting sweep video"
                    clip = runCatching {
                        ScanVideo(context, video.output, store.temporaryVideo(), onReady = {
                            clipNotice = null
                            analyzer.paused = false
                        }, onUnavailable = {
                            clipNotice = "Video unavailable. Accepted frames can still be saved."
                            analyzer.paused = false
                        })
                    }.getOrElse {
                        clipNotice = "Video unavailable. Accepted frames can still be saved."
                        analyzer.paused = false
                        null
                    }
                }
                val cue = if (status.angle == null) VibrationEffect.createOneShot(90, VibrationEffect.DEFAULT_AMPLITUDE)
                    else VibrationEffect.createWaveform(longArrayOf(0, 35, 60, 35), -1)
                vibrator?.vibrate(cue)
                lastTick = SystemClock.elapsedRealtime()
            }
            status = next
        }
        analyzer = SweepCamera(context.applicationContext, store, calibration, { next ->
            executor.execute { if (active.get()) change(next) }
        }, { record ->
            executor.execute {
                if (active.get()) {
                    saving = true
                    val finish: (java.io.File?) -> Unit = { file ->
                        if (active.get()) {
                            if (file != null) record.attachVideo(file)
                            vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 65, 75, 65), -1))
                            savedCallback(record)
                        } else file?.delete()
                    }
                    val recording = clip
                    if (recording == null) finish(null) else recording.finish(finish)
                }
            }
        }, { message ->
            executor.execute {
                if (active.get()) {
                    error = message
                    clip?.cancel()
                }
            }
        }, { face ->
            executor.execute {
                if (active.get()) {
                    live = face
                    val target = status.angle
                    if (face != null && target != null && status.issue == null && !saving &&
                        clipNotice != "Starting sweep video") {
                        val delta = kotlin.math.abs(face.yaw - target.targetYaw)
                        val now = SystemClock.elapsedRealtime()
                        if (delta in 3f..16f && now - lastTick >= 280 + delta * 28) {
                            vibrator?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
                            lastTick = now
                        }
                    }
                }
            }
        }, {
            executor.execute {
                if (active.get()) {
                    saving = true
                    clip?.stop()
                }
            }
        })
        val future = ProcessCameraProvider.getInstance(context)
        val preview = sweepPreview()
        val analysis = sweepAnalysis(analyzer)
        var provider: ProcessCameraProvider? = null
        future.addListener({
            if (active.get()) {
                try {
                    provider = future.get()
                    preview.surfaceProvider = view.surfaceProvider
                    val boundProvider = checkNotNull(provider)
                    val viewport = ViewPort.Builder(Rational(3, 4),
                        view.display?.rotation ?: android.view.Surface.ROTATION_0)
                        .setScaleType(ViewPort.FILL_CENTER).build()
                    fun bind(withVideo: Boolean) = boundProvider.bindToLifecycle(
                        lifecycle, CameraSelector.DEFAULT_FRONT_CAMERA,
                        UseCaseGroup.Builder().setViewPort(viewport).addUseCase(preview).addUseCase(analysis)
                            .apply { if (withVideo) addUseCase(video) }.build()
                    )
                    val camera = try {
                        bind(true)
                    } catch (_: IllegalArgumentException) {
                        boundProvider.unbind(preview, analysis, video)
                        video = sweepVideo(Quality.SD)
                        try {
                            bind(true)
                        } catch (_: IllegalArgumentException) {
                            boundProvider.unbind(preview, analysis, video)
                            videoSupported = false
                            if (!calibration) clipNotice = "This camera mode can save frames only."
                            bind(false)
                        }
                    }
                    analyzer.lockControls = runCatching { exposureLock(camera) }.getOrNull()
                    val exposure = camera.cameraInfo.exposureState
                    if (exposure.isExposureCompensationSupported) {
                        val range = exposure.exposureCompensationRange
                        analyzer.trimExposure = exposureAdjustment(camera.cameraControl, range.lower..range.upper)
                    }
                    started = true
                } catch (_: Exception) {
                    error = "The front camera could not start. Check camera access and try again."
                }
            }
        }, executor)
        onDispose {
            active.set(false)
            vibrator?.cancel()
            clip?.cancel()
            analysis.clearAnalyzer()
            provider?.unbind(preview, analysis, video)
            analyzer.close()
        }
    }
    var voiceEnabled by remember { mutableStateOf(true) }
    val voice = offlineDirections(
        if (started && !saving && voiceEnabled && clipNotice != "Starting sweep video") {
            error ?: if (status.issue == ScanIssue.OFF_CENTER) {
                status.face?.aimInstruction() ?: ScanIssue.OFF_CENTER.instruction
            } else status.issue?.instruction ?: status.angle?.instruction ?: "Center your face and hold the phone steady"
        } else null
    )
    TopBar(if (calibration) "Calibration scan" else "Live scan", back) {
        if (voice) {
            Box(Modifier.clip(Fs.Pill).border(1.dp, if (voiceEnabled) Fs.Glow.copy(alpha = .6f) else Fs.Line, Fs.Pill)
                .pressable { voiceEnabled = !voiceEnabled }.heightIn(min = 44.dp).padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center) {
                Text(if (voiceEnabled) "Voice on" else "Voice off", style = FsType.Label,
                    color = if (voiceEnabled) Fs.Glow else Fs.Muted)
            }
        }
    }
    ScannerLayout(status, live = if (saving) null else live, demoYaw = null, camera = {
        AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
    }, error = error, starting = !started, saving = saving, notice = clipNotice) {
        if (error != null) FsButton("Restart scan", modifier = Modifier.fillMaxWidth()) { session++ }
    }
}

@Composable
private fun offlineDirections(prompt: String?): Boolean {
    val context = LocalContext.current
    var speech by remember { mutableStateOf<TextToSpeech?>(null) }
    DisposableEffect(context) {
        val active = AtomicBoolean(true)
        var engine: TextToSpeech? = null
        engine = TextToSpeech(context.applicationContext) { result ->
            ContextCompat.getMainExecutor(context).execute {
                val instance = engine
                if (!active.get() || result != TextToSpeech.SUCCESS || instance == null) return@execute
                val voice = instance.voices.orEmpty()
                    .filter { !it.isNetworkConnectionRequired && it.locale.language == "en" }
                    .minByOrNull { if (it.locale == Locale.getDefault()) 0 else 1 }
                if (voice != null && instance.setVoice(voice) == TextToSpeech.SUCCESS) speech = instance
            }
        }
        onDispose {
            active.set(false)
            engine.shutdown()
        }
    }
    LaunchedEffect(speech, prompt) {
        val engine = speech ?: return@LaunchedEffect
        if (prompt == null || context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true) {
            engine.stop()
        } else {
            delay(750)
            engine.speak(prompt, TextToSpeech.QUEUE_FLUSH, null, prompt)
        }
    }
    return speech != null
}

@Composable
private fun ScannerLayout(
    status: ScanStatus, live: LiveFace?, demoYaw: Float?, camera: (@Composable () -> Unit)?, error: String?,
    starting: Boolean = false, saving: Boolean = false, notice: String? = null,
    action: @Composable () -> Unit
) {
    val reduce = LocalReduceMotion.current
    val demo = camera == null
    val outline by animateColorAsState(when {
        status.issue != null || error != null -> Fs.Coral
        status.complete || saving -> Fs.Mint
        else -> Fs.Ink
    }, label = "outline")
    val instruction = error ?: when {
        saving -> "Saving sweep"
        notice == "Starting sweep video" -> notice
        starting -> "Starting front camera"
        status.complete -> "Sweep complete"
        status.issue != null -> status.issue.instruction
        status.angle != null -> status.angle.instruction
        else -> "Center your face and hold steady"
    }
    val reached = if (status.complete) 3 else status.angle?.ordinal ?: 0
    val done = SweepAngle.entries.filter { it.ordinal < reached }.toSet()
    val flash = remember { Animatable(0f) }
    LaunchedEffect(reached) {
        if (reached > 0 && !reduce) {
            flash.snapTo(1f)
            flash.animateTo(0f, tween(700, easing = FastOutSlowInEasing))
        }
    }
    val push = when (status.issue) {
        ScanIssue.TOO_FAR -> -1f
        ScanIssue.TOO_CLOSE -> 1f
        else -> 0f
    }
    val rings = if (!reduce && push != 0f && live == null) {
        rememberInfiniteTransition(label = "depth").animateFloat(0f, 1f,
            infiniteRepeatable(tween(1300, easing = LinearEasing)), label = "rings").value
    } else 0f
    val demoTurn by androidx.compose.animation.core.animateFloatAsState(demoYaw ?: 0f,
        spring(dampingRatio = .62f, stiffness = if (reduce) 10_000f else 40f), label = "demo yaw")

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.fillMaxWidth().clip(Fs.Card).background(Fs.Viewport)
            .border(1.dp, outline.copy(alpha = .35f), Fs.Card), contentAlignment = Alignment.Center) {
            Box(Modifier.widthIn(max = 420.dp).fillMaxWidth().aspectRatio(.75f)) {
                camera?.invoke()
                if (demo) {
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Fs.Raised, Fs.Viewport))))
                    DotHead(Modifier.matchParentSize().padding(top = 40.dp), yaw = demoTurn,
                        axis = outline, base = if (status.issue == ScanIssue.BRIGHT) Fs.Ink else Fs.Muted)
                    if (status.issue == ScanIssue.BRIGHT) {
                        Box(Modifier.matchParentSize().background(Brush.radialGradient(
                            listOf(Color.White.copy(alpha = .55f), Color.Transparent))))
                    }
                }
                Canvas(Modifier.matchParentSize()) {
                    val face = live
                    when {
                        face != null -> drawLiveFace(face, outline)
                        !demo -> drawDepthGuide(status.face ?: FaceBox.GUIDE, outline, push, rings)
                    }
                    if (flash.value > 0f) {
                        drawRect(Color.White.copy(alpha = flash.value * .28f))
                        drawCircle(Fs.Mint.copy(alpha = flash.value), size.minDimension * (.62f - .2f * flash.value),
                            Offset(size.width / 2, size.height / 2), style = Stroke(3.dp.toPx() * flash.value + 1f))
                    }
                }
                Box(Modifier.fillMaxWidth().height(116.dp).background(Brush.verticalGradient(
                    listOf(Color.Black.copy(alpha = .55f), Color.Transparent))))
                YawDial(live?.yaw ?: demoYaw?.let { demoTurn }, status.angle.takeIf { !status.complete },
                    done, status.issue != null, Modifier.fillMaxWidth().height(100.dp).padding(top = 10.dp))
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .6f))))
                    .padding(start = 18.dp, end = 18.dp, top = 28.dp, bottom = 14.dp)) {
                    DistanceBar(live?.width ?: if (demo && status.issue == null) .62f else null, Modifier.fillMaxWidth())
                }
            }
        }
        StepTrack(status.angle, status.complete, Modifier.fillMaxWidth())
        Column(Modifier.fillMaxWidth().heightIn(min = 84.dp).semantics { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AnimatedContent(instruction, transitionSpec = {
                if (reduce) fadeIn(tween(80)) togetherWith fadeOut(tween(80))
                else (slideInVertically(spring(dampingRatio = .8f, stiffness = 300f)) { it / 2 } + fadeIn()) togetherWith
                    (slideOutVertically(tween(160)) { -it / 2 } + fadeOut(tween(120)))
            }, label = "instruction") { text ->
                Text(text, style = FsType.Title,
                    color = if (status.issue != null || error != null) Fs.Coral else Fs.Ink)
            }
            if (error == null) {
                val hint = when {
                    demo && status.complete -> "Practice finished. Nothing was recorded."
                    demo -> "Practice mode. The camera is off."
                    status.issue == ScanIssue.OFF_CENTER -> status.face?.aimInstruction()
                        ?: ScanIssue.OFF_CENTER.instruction
                    live != null && status.issue == null -> "Distance fits. Keep the camera on your face as you move."
                    status.angle == null -> "Keep your forehead and chin inside the frame."
                    else -> "Keep pointing the camera at your face as you move."
                }
                Text(hint, style = FsType.Body)
                if (notice != null && notice != instruction) StatePill(notice, Fs.Glow)
            }
        }
        action()
        Spacer(Modifier.height(12.dp))
    }
}

// ---------------------------------------------------------------------------------------------
// History and report
// ---------------------------------------------------------------------------------------------

@Composable
private fun History(records: List<ScanRecord>, back: () -> Unit, scan: () -> Unit,
    open: (ScanRecord) -> Unit) {
    TopBar("History", back) {
        if (records.isNotEmpty()) Text(if (records.size == 1) "1 scan" else "${records.size} scans",
            style = FsType.Small, modifier = Modifier.padding(end = 8.dp))
    }
    if (records.isEmpty()) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            DotHead(Modifier.fillMaxWidth().height(260.dp))
            Text("No scans yet", style = FsType.Title)
            Text("Each sweep saves a left, front and right frame here, so you can line them up week by week.",
                style = FsType.Body)
            FsButton("Start scan", modifier = Modifier.fillMaxWidth(), onClick = scan)
        }
    } else {
        val now = System.currentTimeMillis()
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item(key = "consistency") { ConsistencyPanel(records.filter { !it.calibration }) }
            items(records, key = { it.folder.name }) { record ->
                Row(Modifier.animateItem().fillMaxWidth().clip(Fs.Card).background(Fs.Surface)
                    .border(1.dp, Fs.Line, Fs.Card).pressable { open(record) }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        SweepAngle.entries.forEach { angle ->
                            ScanImage(record, angle, Modifier.size(40.dp, 54.dp).clip(RoundedCornerShape(8.dp)),
                                ContentScale.Crop, sample = 8)
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(relativeDay(record.timestamp), style = FsType.Label)
                        Text(time(record.timestamp), style = FsType.Small)
                        val left = 7 - TimeUnit.MILLISECONDS.toDays(now - record.timestamp)
                        when {
                            record.calibration -> Text("Calibration", style = FsType.Small, color = Fs.Glow)
                            record.video.isFile && left > 0 ->
                                Text(if (left == 1L) "Video kept 1 more day" else "Video kept $left more days",
                                    style = FsType.Small, color = Fs.Mint)
                        }
                    }
                    Chevron()
                }
            }
        }
    }
}

@Composable
private fun RecordDetail(record: ScanRecord, records: List<ScanRecord>, products: List<ProductEvent>,
    back: () -> Unit) {
    var angle by remember(record) { mutableStateOf(SweepAngle.CENTER) }
    var weekly by remember(record) { mutableStateOf(false) }
    var playing by remember(record) { mutableStateOf(false) }
    val windows = remember(record, records, weekly) { reportWindow(record, records, weekly) }
    val previous = windows.earlier.firstOrNull()
    val hasVideo = !videoExpired(record.timestamp, System.currentTimeMillis()) && record.video.isFile
    TopBar("Scan report", back)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(relativeDay(record.timestamp), style = FsType.Hero)
            Text(date(record.timestamp) + if (record.calibration) ". Calibration sweep." else "", style = FsType.Body)
        }
        Segmented(listOf(false, true), weekly, { if (it) "Week earlier" else "Previous scan" }) { weekly = it }
        Segmented(SweepAngle.entries, angle, { it.label }) { angle = it }
        TurningCard(angle) { shown ->
            if (previous == null) {
                ScanImage(record, shown, Modifier.fillMaxWidth().aspectRatio(.75f).clip(Fs.Card), ContentScale.Crop)
            } else {
                CompareSlider(previous, record, shown)
            }
        }
        if (previous == null) {
            val camera = if (record.frontCamera) "front-camera" else "rear-camera"
            Text(if (weekly) "A weekly comparison needs an earlier $camera scan from the previous week."
                 else "Take another $camera scan to compare this angle.", style = FsType.Body)
        } else {
            Row(Modifier.fillMaxWidth()) {
                Text("Earlier: ${shortDate(previous.timestamp)}", style = FsType.Small, modifier = Modifier.weight(1f))
                Text("This scan: ${shortDate(record.timestamp)}", style = FsType.Small)
            }
        }
        val quality by produceState<ViewQuality?>(null, record, angle) {
            value = null
            value = withContext(Dispatchers.IO) { record.readQuality(angle) }
        }
        Panel {
            Text("Capture checks", style = FsType.Section)
            quality?.let { view ->
                val percent = NumberFormat.getPercentInstance().apply { maximumFractionDigits = 1 }
                Text("${angle.label} view accepted at ${view.yaw.roundToInt()}° turn.", style = FsType.Body)
                ReadingRow("Bright spots lost", percent.format(view.clippedHighlights),
                    (view.clippedHighlights / .06).toFloat(), Fs.Glow)
                ReadingRow("Shadows lost", percent.format(view.clippedShadows),
                    (view.clippedShadows / .15).toFloat(), Fs.Muted)
            } ?: Text("Reading capture checks", style = FsType.Body)
        }
        if (previous != null) {
            if (angle == SweepAngle.CENTER) AppearanceReport(record, previous, windows,
                records.filter { it.calibration && !it.excluded && it.frontCamera == record.frontCamera }, weekly)
            val changes = products.filter { it.date >= day(previous.timestamp) && it.date <= day(record.timestamp) }
            if (changes.isNotEmpty()) {
                Panel {
                    Text("Routine changes in this window", style = FsType.Section)
                    changes.forEach { RoutineRow(it) }
                }
            }
        }
        if (hasVideo) {
            FsButton(if (playing) "Close video" else "Play sweep video", ButtonKind.SECOND, Modifier.fillMaxWidth()) {
                playing = !playing
            }
            AnimatedVisibility(playing, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                AndroidView(factory = { context ->
                    VideoView(context).apply player@{
                        setVideoURI(Uri.fromFile(record.video))
                        setMediaController(MediaController(context).apply { setAnchorView(this@player) })
                        start()
                    }
                }, modifier = Modifier.fillMaxWidth().aspectRatio(.75f).clip(Fs.Card),
                    onRelease = { it.stopPlayback() }, update = {})
            }
            Text("The video is removed seven days after the scan. The three frames stay in History.", style = FsType.Small)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun ReadingRow(name: String, value: String, fraction: Float, color: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row {
            Text(name, style = FsType.Label, modifier = Modifier.weight(1f))
            Text(value, style = FsType.Label, color = Fs.Muted)
        }
        Meter(fraction, color)
    }
}

/** Changing the angle turns the card in 3D, the way the head turned during the sweep. */
@Composable
private fun TurningCard(angle: SweepAngle, content: @Composable (SweepAngle) -> Unit) {
    val reduce = LocalReduceMotion.current
    val turn = remember { Animatable(0f) }
    var shown by remember { mutableStateOf(angle) }
    LaunchedEffect(angle) {
        if (angle == shown) return@LaunchedEffect
        if (reduce) { shown = angle; return@LaunchedEffect }
        val direction = if (angle.ordinal > shown.ordinal) -1f else 1f
        turn.animateTo(70f * direction, tween(170, easing = FastOutLinearInEasing))
        shown = angle
        turn.snapTo(-70f * direction)
        turn.animateTo(0f, spring(dampingRatio = .72f, stiffness = 220f))
    }
    Box(Modifier.fillMaxWidth().graphicsLayer {
        rotationY = turn.value
        cameraDistance = 14f * density
        alpha = 1f - kotlin.math.abs(turn.value) / 140f
    }) { content(shown) }
}

/** Earlier scan on the left of the handle, this scan on the right. Drag or tap to move the split. */
@Composable
private fun CompareSlider(previous: ScanRecord, record: ScanRecord, angle: SweepAngle) {
    var split by remember { mutableFloatStateOf(.5f) }
    BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(.75f).clip(Fs.Card)
        .pointerInput(Unit) {
            detectHorizontalDragGestures { change, _ -> split = (change.position.x / size.width).coerceIn(.02f, .98f) }
        }
        .pointerInput(Unit) { detectTapGestures { split = (it.x / size.width).coerceIn(.02f, .98f) } }
        .semantics { contentDescription = "Earlier and current ${angle.label} views, drag to compare" }) {
        ScanImage(record, angle, Modifier.matchParentSize(), ContentScale.Crop)
        ScanImage(previous, angle, Modifier.matchParentSize().drawWithContent {
            clipRect(right = size.width * split) { this@drawWithContent.drawContent() }
        }, ContentScale.Crop)
        val x = maxWidth * split
        Box(Modifier.offset(x = x - 1.dp).width(2.dp).fillMaxHeight().background(Fs.Ink))
        Box(Modifier.offset(x = x - 22.dp).align(Alignment.CenterStart).size(44.dp).clip(CircleShape)
            .background(Fs.Ink), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(20.dp)) {
                val w = size.width
                val s = 2.dp.toPx()
                drawLine(Fs.Ground, Offset(w * .35f, w * .25f), Offset(w * .1f, w * .5f), s, StrokeCap.Round)
                drawLine(Fs.Ground, Offset(w * .1f, w * .5f), Offset(w * .35f, w * .75f), s, StrokeCap.Round)
                drawLine(Fs.Ground, Offset(w * .65f, w * .25f), Offset(w * .9f, w * .5f), s, StrokeCap.Round)
                drawLine(Fs.Ground, Offset(w * .9f, w * .5f), Offset(w * .65f, w * .75f), s, StrokeCap.Round)
            }
        }
        Text("Earlier", style = FsType.Small, color = Fs.Ink, modifier = Modifier.align(Alignment.TopStart)
            .padding(12.dp).clip(Fs.Pill).background(Color.Black.copy(alpha = .55f)).padding(horizontal = 10.dp, vertical = 4.dp))
        Text("This scan", style = FsType.Small, color = Fs.Ink, modifier = Modifier.align(Alignment.TopEnd)
            .padding(12.dp).clip(Fs.Pill).background(Color.Black.copy(alpha = .55f)).padding(horizontal = 10.dp, vertical = 4.dp))
    }
}

@Composable
private fun AppearanceReport(record: ScanRecord, previous: ScanRecord, windows: ReportWindow,
    repeats: List<ScanRecord>, weekly: Boolean) {
    val trends by produceState<List<RegionTrend>?>(null, record, previous, windows, repeats, weekly) {
        value = withContext(Dispatchers.IO) {
            val currentSample = record.skinSample() ?: return@withContext emptyList()
            val earlierSample = previous.skinSample() ?: return@withContext emptyList()
            formatTrend(currentSample, earlierSample, repeats.mapNotNull { it.skinSample() },
                windows.current.mapNotNull { it.skinSample() }, windows.earlier.mapNotNull { it.skinSample() }, weekly)
        }
    }
    var detail by remember(record, previous) { mutableStateOf<String?>(null) }
    Panel {
        val rows = trends
        val verdict = rows?.let(::overallAppearance)
        Text(if (verdict == null) "Skin appearance" else "Skin appearance · ${verdict.label}", style = FsType.Section)
        when {
            rows == null -> Text("Checking matching areas", style = FsType.Body)
            rows.isEmpty() -> Text("Appearance readings need two scans made with this version.", style = FsType.Body)
            else -> {
                if (rows.any { it.contrast == null }) {
                    Text("Each trend needs at least five matching calibration sweeps. Repeat calibration in similar light.",
                        style = FsType.Body)
                }
                rows.forEach { row ->
                    val open = detail == row.region
                    val canOpen = row.earlierPatch != null && row.currentPatch != null
                    Column(Modifier.fillMaxWidth().clip(Fs.Small).background(Fs.Raised)
                        .then(if (canOpen) Modifier.pressable { detail = if (open) null else row.region } else Modifier)
                        .padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(row.region, style = FsType.Label, modifier = Modifier.weight(1f))
                            if (canOpen) Text(if (open) "Hide" else "Compare", style = FsType.Small, color = Fs.Glow)
                        }
                        when (row.contrast) {
                            null -> Text("Needs matching calibration sweeps", style = FsType.Small)
                            AppearanceTrend.UNMATCHED -> Text(AppearanceTrend.UNMATCHED.label, style = FsType.Small, color = Fs.Coral)
                            else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TrendChip("Dark contrast", row.contrast)
                                TrendChip("Texture", row.texture)
                            }
                        }
                        AnimatedVisibility(open && canOpen, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                for ((entry, patch, title) in listOf(
                                    Triple(previous, row.earlierPatch, "Earlier"),
                                    Triple(record, row.currentPatch, "This scan")
                                )) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(title, style = FsType.Small)
                                        ScanImage(entry, row.angle, Modifier.fillMaxWidth().aspectRatio(1f)
                                            .clip(Fs.Small), ContentScale.Crop, patch)
                                    }
                                }
                            }
                        }
                    }
                }
                Text(if (weekly) "Weekly trends use at least two matched scan days in each week. These readings track visible appearance."
                    else "Experimental readings of visible dark marks and surface texture.", style = FsType.Small)
            }
        }
    }
}

@Composable
private fun TrendChip(name: String, trend: AppearanceTrend?) {
    val label = trend?.label ?: "Unavailable"
    val mark = when (trend) {
        AppearanceTrend.HIGHER -> "↑ "
        AppearanceTrend.LOWER -> "↓ "
        else -> ""
    }
    Text("$name: $mark$label", style = FsType.Small, color = Fs.Ink, modifier = Modifier.clip(Fs.Pill)
        .background(Fs.Surface).border(1.dp, Fs.Line, Fs.Pill).padding(horizontal = 10.dp, vertical = 5.dp))
}

@Composable
private fun RoutineRow(event: ProductEvent) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(if (event.started) Fs.Mint else Fs.Coral))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(event.name, style = FsType.Label)
            Text("${if (event.started) "Started" else "Stopped"} ${shortDay(event.date)}", style = FsType.Small)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Settings: calibration, products, backup
// ---------------------------------------------------------------------------------------------

@Composable
private fun ToolsScreen(store: ScanStore, routine: RoutineStore, calibrationCount: Int,
    products: List<ProductEvent>, notice: String?, back: () -> Unit, calibrate: () -> Unit,
    refresh: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val backup = remember(store, routine) { LocalBackup(context.applicationContext, store, routine) }
    var name by rememberSaveable { mutableStateOf("") }
    var eventDay by rememberSaveable { mutableStateOf(LocalDate.now().toEpochDay()) }
    val eventDate = LocalDate.ofEpochDay(eventDay)
    var password by remember { mutableStateOf("") }
    var pendingPassword by remember { mutableStateOf<CharArray?>(null) }
    var exportConfirmation by remember { mutableStateOf<CharArray?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            pendingPassword?.fill('\u0000')
            exportConfirmation?.fill('\u0000')
        }
    }
    var exporting by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val pass = pendingPassword
        val uri = result.data?.data
        pendingPassword = null
        if (pass != null && uri != null) {
            val write = exporting
            working = true
            scope.launch {
                try {
                    message = withContext(Dispatchers.IO) {
                        if (write) {
                            backup.export(uri, pass)
                            "Encrypted backup saved."
                        } else {
                            val count = backup.restore(uri, pass)
                            "Restore complete. Added $count new scans."
                        }
                    }
                    if (!write) refresh()
                } catch (_: Exception) {
                    message = if (write) "Could not save backup. Try a location on this device."
                        else "Could not restore backup. Check the password and file."
                } finally {
                    pass.fill('\u0000')
                    working = false
                }
            }
        } else pass?.fill('\u0000')
    }

    fun pickFile(write: Boolean) {
        val entered = password.toCharArray()
        password = ""
        val confirmed = exportConfirmation
        exportConfirmation = null
        if (write && confirmed == null) {
            exportConfirmation = entered
            message = "Enter the same password again and tap Save backup to confirm."
            return
        }
        val matches = confirmed?.contentEquals(entered) == true
        confirmed?.fill('\u0000')
        if (write && !matches) {
            entered.fill('\u0000')
            message = "Passwords differed. Enter a new password to start again."
            return
        }
        message = null
        exporting = write
        pendingPassword?.fill('\u0000')
        pendingPassword = entered
        val intent = Intent(if (write) Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(if (write) "application/zip" else "*/*")
            .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
        if (write) intent.putExtra(Intent.EXTRA_TITLE, "Face-Sweep-${LocalDate.now()}.zip")
        filePicker.launch(intent)
    }

    fun addEvent(started: Boolean) {
        working = true
        scope.launch {
            try {
                val event = ProductEvent(name, eventDate, started)
                withContext(Dispatchers.IO) { routine.merge(listOf(event)) }
                name = ""
                refresh()
                message = if (started) "Logged the start of ${event.name}." else "Logged the stop of ${event.name}."
            } catch (_: Exception) {
                message = "Could not save the routine entry."
            } finally {
                working = false
            }
        }
    }

    TopBar("Settings", back)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel {
            Text("Calibration", style = FsType.Section)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${calibrationCount.coerceAtMost(3)} of 3", style = FsType.Number, modifier = Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(3) { i ->
                        Box(Modifier.size(14.dp).clip(CircleShape)
                            .background(if (i < calibrationCount) Fs.Mint else Fs.Line))
                    }
                }
            }
            Text("Take three sweeps within 20 minutes in the same light. The repeats show how much readings move when your skin has not changed.",
                style = FsType.Body)
            FsButton("Take calibration scan", ButtonKind.SECOND, Modifier.fillMaxWidth(), enabled = !working,
                onClick = calibrate)
            notice?.let { StatePill(it, Fs.Coral) }
        }
        Panel {
            Text("Products", style = FsType.Section)
            Text("Log when you start or stop a product. Reports list the changes between two scans.", style = FsType.Body)
            OutlinedTextField(name, { name = it.take(80) }, label = { Text("Product name") },
                singleLine = true, modifier = Modifier.fillMaxWidth(), shape = Fs.Small)
            FsButton("Date: ${shortDay(eventDate)}", ButtonKind.SECOND, Modifier.fillMaxWidth()) {
                DatePickerDialog(context, { _, year, month, dayOfMonth ->
                    eventDay = LocalDate.of(year, month + 1, dayOfMonth).toEpochDay()
                }, eventDate.year, eventDate.monthValue - 1, eventDate.dayOfMonth).show()
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FsButton("Log start", ButtonKind.MAIN, Modifier.weight(1f), enabled = name.isNotBlank() && !working) {
                    addEvent(true)
                }
                FsButton("Log stop", ButtonKind.SECOND, Modifier.weight(1f), enabled = name.isNotBlank() && !working) {
                    addEvent(false)
                }
            }
            products.forEach { RoutineRow(it) }
        }
        Panel {
            Text("Backup", style = FsType.Section)
            Text("Save scan frames, readings and products to one encrypted file. Sweep videos stay on the phone and expire as usual.",
                style = FsType.Body)
            OutlinedTextField(password, { password = it.take(128) }, label = { Text("Backup password") },
                supportingText = { Text("At least 12 characters.") }, singleLine = true, shape = Fs.Small,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FsButton("Save backup", ButtonKind.SECOND, Modifier.weight(1f), enabled = password.length >= 12 && !working) {
                    pickFile(true)
                }
                FsButton("Restore", ButtonKind.SECOND, Modifier.weight(1f), enabled = password.length >= 12 && !working) {
                    pickFile(false)
                }
            }
        }
        if (working) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Fs.Glow, trackColor = Fs.Raised)
        message?.let {
            Text(it, style = FsType.Label, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ---------------------------------------------------------------------------------------------
// Images and dates
// ---------------------------------------------------------------------------------------------

@Composable
private fun ScanImage(record: ScanRecord, angle: SweepAngle, modifier: Modifier,
    contentScale: ContentScale = ContentScale.Fit, patch: FaceBox? = null, sample: Int = 2) {
    val file = record.image(angle)
    val bitmap by produceState<Bitmap?>(null, file, patch, sample) {
        value = null
        value = withContext(Dispatchers.IO) {
            if (patch == null) {
                BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            } else runCatching {
                val source = checkNotNull(BitmapRegionDecoder.newInstance(file.path))
                try {
                    val left = (patch.left * source.width).toInt().coerceIn(0, source.width - 1)
                    val top = (patch.top * source.height).toInt().coerceIn(0, source.height - 1)
                    val right = (patch.right * source.width).toInt().coerceIn(left + 1, source.width)
                    val bottom = (patch.bottom * source.height).toInt().coerceIn(top + 1, source.height)
                    source.decodeRegion(Rect(left, top, right, bottom), null)
                } finally {
                    source.recycle()
                }
            }.getOrNull()
        }
    }
    Box(modifier.background(Fs.Raised), contentAlignment = Alignment.Center) {
        val image = bitmap
        AnimatedVisibility(image != null, enter = fadeIn(tween(220)), exit = fadeOut(tween(1))) {
            if (image != null) {
                Image(image.asImageBitmap(), "${angle.label} view", Modifier.fillMaxSize(), contentScale = contentScale)
            }
        }
    }
}

private fun day(timestamp: Long) = Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()).toLocalDate()

private fun date(timestamp: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(timestamp))

private fun shortDate(timestamp: Long): String = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(timestamp))

private fun time(timestamp: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(timestamp))

private fun shortDay(date: LocalDate): String = when (date) {
    LocalDate.now() -> "today"
    LocalDate.now().minusDays(1) -> "yesterday"
    else -> DateFormat.getDateInstance(DateFormat.MEDIUM)
        .format(Date.from(date.atStartOfDay(ZoneId.systemDefault()).toInstant()))
}

private fun relativeDay(timestamp: Long): String {
    val days = ChronoUnit.DAYS.between(day(timestamp), LocalDate.now())
    return when {
        days <= 0L -> "Today"
        days == 1L -> "Yesterday"
        days < 7L -> "$days days ago"
        else -> shortDate(timestamp)
    }
}

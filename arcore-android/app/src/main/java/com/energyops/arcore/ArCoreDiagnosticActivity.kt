package com.energyops.arcore

import android.app.Activity
import android.Manifest
import android.media.Image
import android.content.pm.PackageManager
import android.content.ClipData
import android.content.ClipboardManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.view.Gravity
import android.view.Surface
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Camera
import com.google.ar.core.AugmentedImage
import com.google.ar.core.AugmentedImageDatabase
import com.google.ar.core.CameraConfig
import com.google.ar.core.CameraConfigFilter
import com.google.ar.core.Config
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.UnavailableException
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Color
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.EnumSet
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.acos
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.max

/**
 * ENERGY OPS ARCore 0.10.17
 * Native camera background + local ARCore pose diagnostics.
 * Camera frames are processed locally by ARCore and are never transmitted.
 */
class ArCoreDiagnosticActivity : Activity(), GLSurfaceView.Renderer, SensorEventListener {
    private lateinit var glView: GLSurfaceView
    private lateinit var statusView: TextView
    private val testSnapshots = linkedMapOf<String, String>()

    @Volatile private var arSession: Session? = null
    private var markerImageIndex = -1
    private var trackedMarker: AugmentedImage? = null
    // Keep the last reliable marker world pose through very brief ARCore image-tracking flickers.
    private var lastStableMarkerPose: Pose? = null
    private var lastStableMarkerAtNanos = 0L
    private val markerSignalGraceNanos = 700_000_000L
    @Volatile private var markerDiagnostic = "AGUARDANDO MARCADOR ORIGINAL (15 x 15 cm)"
    @Volatile private var installRequested = false

    private val status = AtomicReference("ENERGY OPS · ARCORE 0.10.17\nPreparando rastreamento nativo…")
    private var cameraTextureId = 0
    private var cameraProgram = 0
    private var markerSignalProgram = 0
    private val markerSignalVertices = floatBuffer(createMarkerSignalVertices())
    @Volatile private var surfaceWidth = 0
    @Volatile private var surfaceHeight = 0
    private var positionHandle = -1
    private var texCoordHandle = -1
    private var textureHandle = -1
    private var frameCount = 0L
    private var lastUiUpdate = 0L
    private var lastFrameNanos = 0L
    private var lastTrackingAt = 0L
    private var trackingFrames = 0L
    private var lostTrackingFrames = 0L
    private var filteredPathMeters = 0.0
    private var previousPose: Pose? = null
    private var lastTrustedPose: Pose? = null
    private var trackingSegmentCount = 0L
    private var trackingInterruptionCount = 0L
    private var maxLostDurationMs = 0L
    private var totalActiveLostDurationMs = 0L
    private var appPausedStartedAtNanos = 0L
    private var lastAppPausedDurationMs = 0L
    private var maxAppPausedDurationMs = 0L
    private var totalAppPausedDurationMs = 0L
    private var recoveryCandidatePose: Pose? = null
    private var recoveryCandidateFrames = 0
    // After a real TRACKING interruption, require a stable multi-frame recovery before publishing pose again.
    private var awaitingTrackingRecovery = false
    private var relocalizationCount = 0L
    private var invalidPoseCount = 0L
    private var lostStartedAtNanos = 0L
    // Keeps one logical loss episode open across Android app pauses/resumes.
    private var lossEpisodeOpen = false
    private var lastLostDurationMs = 0L
    private var lastTrackingFrameNanos = 0L
    // Debounce very short PAUSED flickers before starting pose recovery.
    private var nonTrackingStartedAtNanos = 0L
    private var pauseInterruptionCommitted = false
    private var trustedNetX = 0.0
    private var trustedNetY = 0.0
    private var trustedNetZ = 0.0
    private var rejectedJumpCount = 0L
    private var maxObservedDeltaMeters = 0.0
    private var lastPoseEvent = "INICIALIZANDO"
    private var currentLostStreak = 0L
    private var maxLostStreak = 0L
    private var lastFailureReason = "NONE"
    private var previousTrackingState = "INICIAL"
    private var activeFailureReason = "NONE"
    private var trackingTransitionCount = 0L
    private var lastTrackingTransition = "INICIAL"
    private var cameraConfigSummary = "CÂMERA: aguardando configuração"
    private val failureFrameCounts = linkedMapOf(
        "INSUFFICIENT_FEATURES" to 0L, "INSUFFICIENT_LIGHT" to 0L,
        "EXCESSIVE_MOTION" to 0L, "BAD_STATE" to 0L, "CAMERA_UNAVAILABLE" to 0L,
        "NONE" to 0L, "OUTRA" to 0L
    )
    private val failureEpisodeCounts = linkedMapOf(
        "INSUFFICIENT_FEATURES" to 0L, "INSUFFICIENT_LIGHT" to 0L,
        "EXCESSIVE_MOTION" to 0L, "BAD_STATE" to 0L, "CAMERA_UNAVAILABLE" to 0L, "NONE" to 0L, "OUTRA" to 0L
    )
    private val movementThresholdMeters = 0.01
    private val maximumPlausibleSpeedMetersPerSecond = 5.0
    private val minimumJumpAllowanceMeters = 0.04
    private val recoveryStableFramesRequired = 3
    private val transientPauseGraceNanos = 150_000_000L
    private val recoveryPositionToleranceMeters = 0.45
    private val recoveryRotationToleranceDegrees = 35.0
    // During fast physical rotation, permit a wider stable-baseline window.
    // This only creates a new segment; it never counts the jump as movement.
    private val rotationRecoveryPositionToleranceMeters = 0.75
    private val rotationRecoveryAngleToleranceDegrees = 55.0
    private val rotationRecoveryGyroThreshold = 0.20
    private var lastDeltaMeters = 0.0
    private var lastDeltaDegrees = 0.0
    // Rolling one-second rates: camera frames, TRACKING frames and accepted poses.
    private var fpsWindowStartNanos = 0L
    private var cameraFramesInWindow = 0L
    private var trackingFramesInWindow = 0L
    private var acceptedPoseFramesInWindow = 0L
    private var measuredCameraFps = 0.0
    private var measuredTrackingFps = 0.0
    private var measuredAcceptedPoseFps = 0.0
    // Lifetime averages from the first unique camera frame in this app session.
    private var firstFrameAtNanos = 0L
    // Accumulate only intervals between unique camera frames; reset the anchor on app pause.
    private var activeFrameElapsedNanos = 0L
    private var lastActiveFrameAtNanos = 0L
    private var acceptedPoseFramesTotal = 0L
    private var snapshotBaselineAtNanos = 0L
    private var snapshotBaselineActiveElapsedNanos = 0L
    private var snapshotBaselineFrames = 0L
    private var snapshotBaselineTrackingFrames = 0L
    private var snapshotBaselineAcceptedFrames = 0L
    private var snapshotBaselineAppPausedMs = 0L
    // Continuous TRACKING runs and non-TRACKING interruptions, excluding app background time.
    private var trackingRunStartedAtNanos = 0L
    private var currentTrackingRunMs = 0L
    private var totalTrackingRunMs = 0L
    private var maxTrackingRunMs = 0L
    private var trackingRunCount = 0L
    private var pausedRunStartedAtNanos = 0L
    private var currentPausedRunMs = 0L
    private var totalPausedRunMs = 0L
    private var maxPausedRunMs = 0L
    private var pausedRunCount = 0L
    private var pausedUnder100Ms = 0L
    private var paused100To300Ms = 0L
    private var paused300To1000Ms = 0L
    private var pausedOver1000Ms = 0L
    // Sparse Y-plane sampling diagnoses camera brightness without changing ARCore tracking.
    private var lastLuminanceSampleNanos = 0L
    private var cameraLumaMean = Double.NaN
    private var cameraLumaMin = -1
    private var cameraLumaMax = -1
    private var cameraDarkPixelPercent = Double.NaN
    private var cameraLumaSampleCount = 0L
    private var cameraLumaUnavailableCount = 0L

    private lateinit var sensorManager: SensorManager
    private var accelerometer: Sensor? = null
    private var gyroscope: Sensor? = null
    private val sensorLock = Any()
    private var accelDeviation = Double.NaN
    private var gyroMagnitude = Double.NaN
    private var lastAccelNanos = 0L
    private var lastGyroNanos = 0L
    private var stationarySinceNanos = 0L
    private var sensorState = "INCONCLUSIVO"
    private var stationarySuppressedFrames = 0L
    private var stationarySuppressedMeters = 0.0
    private var extremeDeltaCount = 0L
    private var nearLimitRejectedCount = 0L
    private var maxNearLimitRejectedMeters = 0.0
    private var maxAllowedDeltaMeters = 0.0
    private val pausedImuFrameCounts = linkedMapOf(
        "MOVIMENTO" to 0L, "IMÓVEL" to 0L, "ESTABILIZANDO" to 0L, "INCONCLUSIVO" to 0L
    )
    private val lossEpisodeSensorCounts = linkedMapOf(
        "MOVIMENTO" to 0L, "IMÓVEL" to 0L, "ESTABILIZANDO" to 0L, "INCONCLUSIVO" to 0L
    )
    private val stationaryAccelThreshold = 0.18
    private val stationaryGyroThreshold = 0.045
    private val movingAccelThreshold = 0.45
    private val movingGyroThreshold = 0.09
    private val stationaryHoldNanos = 1_500_000_000L

    private val quadVertices = floatBuffer(floatArrayOf(
        -1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f
    ))
    private val quadTexCoords = floatBuffer(FloatArray(8))
    private val transformedTexCoords = FloatArray(8)
    private val ndcCoords = floatArrayOf(
        -1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        gyroscope = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        glView = GLSurfaceView(this).apply {
            preserveEGLContextOnPause = true
            setEGLContextClientVersion(2)
            setRenderer(this@ArCoreDiagnosticActivity)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        statusView = TextView(this).apply {
            text = status.get()
            textSize = 7.5f
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0xD908111D.toInt())
            setPadding(7, 7, 7, 7)
            gravity = Gravity.TOP or Gravity.START
            typeface = android.graphics.Typeface.MONOSPACE
            includeFontPadding = false
            setLineSpacing(0f, 0.88f)
            setHorizontallyScrolling(false)
        }
        val root = FrameLayout(this)
        root.addView(glView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        root.addView(statusView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP
        ))

        // Quatro controles compactos: cada teste salva e copia seu retrato
        // diagnóstico; o quarto reúne os três retratos salvos.
        val copyPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(5, 3, 5, 5)
            setBackgroundColor(0xCC08111D.toInt())
        }
        val firstRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val secondRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun addCopyButton(row: LinearLayout, label: String, weight: Float = 1f, action: () -> Unit) {
            val button = Button(this).apply {
                text = label
                textSize = 13f
                isAllCaps = false
                setPadding(dp(5), dp(3), dp(5), dp(3))
                minHeight = dp(52)
                setOnClickListener { action() }
            }
            row.addView(button, LinearLayout.LayoutParams(0, dp(56), weight).apply {
                setMargins(2, 1, 2, 1)
            })
        }
        addCopyButton(firstRow, "Copiar parado") { saveAndCopyTest("PARADO") }
        addCopyButton(firstRow, "Copiar caminhando") { saveAndCopyTest("CAMINHANDO") }
        addCopyButton(secondRow, "Copiar 360°") { saveAndCopyTest("GIRO 360°") }
        addCopyButton(secondRow, "Copiar os 3 juntos") { copyAllTests() }
        copyPanel.addView(firstRow)
        copyPanel.addView(secondRow)
        root.addView(copyPanel, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM
        ))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        val resumeNow = android.os.SystemClock.elapsedRealtimeNanos()
        if (appPausedStartedAtNanos > 0L) {
            lastAppPausedDurationMs = ((resumeNow - appPausedStartedAtNanos) / 1_000_000L).coerceAtLeast(0L)
            totalAppPausedDurationMs += lastAppPausedDurationMs
            if (lastAppPausedDurationMs > maxAppPausedDurationMs) maxAppPausedDurationMs = lastAppPausedDurationMs
            appPausedStartedAtNanos = 0L
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQUEST_CAMERA)
            setStatus("PERMISSÃO DA CÂMERA NECESSÁRIA\nAutorize para iniciar o ARCore.")
            return
        }
        try {
            val install = ArCoreApk.getInstance().requestInstall(this, !installRequested)
            if (install == ArCoreApk.InstallStatus.INSTALL_REQUESTED) {
                installRequested = true
                setStatus("Google Play Services for AR solicitado. Conclua a instalação e abra o app novamente.")
                return
            }
            if (arSession == null) {
                val session = Session(this)
                val cameraFilter = CameraConfigFilter(session).apply {
                    targetFps = EnumSet.of(CameraConfig.TargetFps.TARGET_FPS_30)
                }
                val supportedConfigs = session.getSupportedCameraConfigs(cameraFilter)
                val preferredConfig = supportedConfigs.firstOrNull {
                    it.imageSize.width == 1280 && it.imageSize.height == 720
                } ?: supportedConfigs.firstOrNull()
                if (preferredConfig != null) {
                    session.cameraConfig = preferredConfig
                }
                val markerDatabase = AugmentedImageDatabase(session)
                markerImageIndex = markerDatabase.addImage("energy_ops_original", createEnergyOpsMarkerBitmap(), 0.15f)
                val config = Config(session)
                config.augmentedImageDatabase = markerDatabase
                config.updateMode = Config.UpdateMode.BLOCKING
                config.focusMode = Config.FocusMode.AUTO
                config.planeFindingMode = Config.PlaneFindingMode.DISABLED
                config.lightEstimationMode = Config.LightEstimationMode.DISABLED
                session.configure(config)
                val selected = session.cameraConfig
                val image = selected.imageSize
                val texture = selected.textureSize
                val fpsRange = selected.fpsRange
                val optionsSummary = supportedConfigs.take(6).joinToString(",") { option ->
                    "${option.imageSize.width}x${option.imageSize.height}/${option.textureSize.width}x${option.textureSize.height}"
                }.ifBlank { "N/D" }
                cameraConfigSummary = String.format(
                    Locale.US,
                    "CÂMERA image %dx%d · texture %dx%d · FPS %d-%d · foco CONFIGURADO (%s)\\nSELEÇÃO: 1280x720 preferida · OPÇÕES 30FPS (%d): %s",
                    image.width, image.height, texture.width, texture.height,
                    fpsRange.lower, fpsRange.upper, config.focusMode.name, supportedConfigs.size, optionsSummary
                )
                arSession = session
            }
            arSession?.resume()
            glView.onResume()
            accelerometer?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
            gyroscope?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
            setStatus("ARCORE ATIVO · mova o aparelho lentamente para iniciar o mapeamento.")
        } catch (e: UnavailableException) {
            setStatus("ARCORE INDISPONÍVEL: ${e.message ?: e.javaClass.simpleName}\nVerifique compatibilidade e Google Play Services for AR.")
        } catch (e: Exception) {
            setStatus("FALHA AO INICIAR ARCORE: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CAMERA) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                onResume()
            } else {
                setStatus("PERMISSÃO NEGADA\nAutorize a câmera nas configurações do Android.")
            }
        }
    }

    override fun onPause() {
        val pauseNow = android.os.SystemClock.elapsedRealtimeNanos()
        if (lostStartedAtNanos > 0L) {
            finalizeActiveLostDuration(pauseNow)
            lostStartedAtNanos = 0L
        }
        if (trackingRunStartedAtNanos > 0L) finalizeTrackingRun(pauseNow)
        if (pausedRunStartedAtNanos > 0L) finalizePausedRun(pauseNow)
        if (appPausedStartedAtNanos == 0L) appPausedStartedAtNanos = pauseNow
        previousPose = null
        recoveryCandidatePose = null
        recoveryCandidateFrames = 0
        awaitingTrackingRecovery = lastTrustedPose != null
        lastTrackingFrameNanos = 0L
        currentLostStreak = 0L
        trustedNetX = 0.0
        trustedNetY = 0.0
        trustedNetZ = 0.0
        filteredPathMeters = 0.0
        previousTrackingState = "APP_PAUSADO"
        // Do not count time while Android has the app in the background.
        lastActiveFrameAtNanos = 0L
        sensorManager.unregisterListener(this)
        glView.onPause()
        try { arSession?.pause() } catch (_: Exception) {}
        super.onPause()
    }

    private fun finalizeActiveLostDuration(nowNanos: Long) {
        if (lostStartedAtNanos <= 0L) return
        lastLostDurationMs = ((nowNanos - lostStartedAtNanos) / 1_000_000L).coerceAtLeast(0L)
        totalActiveLostDurationMs += lastLostDurationMs
        if (lastLostDurationMs > maxLostDurationMs) maxLostDurationMs = lastLostDurationMs
    }

    override fun onSensorChanged(event: SensorEvent) {
        val values = event.values
        synchronized(sensorLock) {
            when (event.sensor.type) {
                Sensor.TYPE_ACCELEROMETER -> {
                    val magnitude = kotlin.math.sqrt(
                        values[0] * values[0] + values[1] * values[1] + values[2] * values[2]
                    ).toDouble()
                    accelDeviation = abs(magnitude - 9.80665)
                    lastAccelNanos = event.timestamp
                }
                Sensor.TYPE_GYROSCOPE -> {
                    gyroMagnitude = kotlin.math.sqrt(
                        values[0] * values[0] + values[1] * values[1] + values[2] * values[2]
                    ).toDouble()
                    lastGyroNanos = event.timestamp
                }
            }
            updateSensorStateLocked(event.timestamp)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun updateSensorStateLocked(nowNanos: Long) {
        val accelFresh = lastAccelNanos > 0L && nowNanos - lastAccelNanos <= 500_000_000L
        val gyroFresh = lastGyroNanos > 0L && nowNanos - lastGyroNanos <= 500_000_000L
        if (!accelFresh || !gyroFresh || !accelDeviation.isFinite() || !gyroMagnitude.isFinite()) {
            sensorState = "INCONCLUSIVO"
            stationarySinceNanos = 0L
            return
        }

        val moving = accelDeviation >= movingAccelThreshold || gyroMagnitude >= movingGyroThreshold
        val quiet = accelDeviation <= stationaryAccelThreshold && gyroMagnitude <= stationaryGyroThreshold
        when {
            moving -> {
                sensorState = "MOVIMENTO"
                stationarySinceNanos = 0L
            }
            quiet -> {
                if (stationarySinceNanos == 0L) stationarySinceNanos = nowNanos
                sensorState = if (nowNanos - stationarySinceNanos >= stationaryHoldNanos) "IMÓVEL" else "ESTABILIZANDO"
            }
            else -> {
                sensorState = "INCONCLUSIVO"
                stationarySinceNanos = 0L
            }
        }
    }

    private fun sensorSnapshot(nowNanos: Long): Triple<String, Double, Double> {
        synchronized(sensorLock) {
            updateSensorStateLocked(nowNanos)
            return Triple(sensorState, accelDeviation, gyroMagnitude)
        }
    }

    override fun onDestroy() {
        try { arSession?.close() } catch (_: Exception) {}
        arSession = null
        super.onDestroy()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        cameraTextureId = createExternalTexture()
        cameraProgram = createCameraProgram()
        markerSignalProgram = createMarkerSignalProgram()
        positionHandle = GLES20.glGetAttribLocation(cameraProgram, "a_Position")
        texCoordHandle = GLES20.glGetAttribLocation(cameraProgram, "a_TexCoord")
        textureHandle = GLES20.glGetUniformLocation(cameraProgram, "u_Texture")
        arSession?.setCameraTextureName(cameraTextureId)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        surfaceWidth = width
        surfaceHeight = height
        GLES20.glViewport(0, 0, width, height)
        try {
            arSession?.setDisplayGeometry(currentDisplayRotation(), width, height)
        } catch (_: Exception) {}
    }

    private fun currentDisplayRotation(): Int {
        return if (android.os.Build.VERSION.SDK_INT >= 30) {
            display?.rotation ?: Surface.ROTATION_0
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.rotation
        }
    }

    override fun onDrawFrame(gl: GL10?) {
        val session = arSession ?: return
        try {
            session.setCameraTextureName(cameraTextureId)
            if (surfaceWidth > 0 && surfaceHeight > 0) {
                session.setDisplayGeometry(currentDisplayRotation(), surfaceWidth, surfaceHeight)
            }
            val frame = session.update()
            drawCameraBackground(frame)
            val camera = frame.camera
            updateMarkerTracking(frame, camera)
            drawMarkerSignal(camera)
            val cameraFrameTimestamp = frame.timestamp

            // LATEST_CAMERA_IMAGE/BLOCKING can return the most recent Frame again
            // when no new camera image is available. Count and diagnose each
            // camera timestamp only once, not every GLSurfaceView render callback.
            if (cameraFrameTimestamp <= 0L || cameraFrameTimestamp == lastFrameNanos) return

            lastFrameNanos = cameraFrameTimestamp
            frameCount++
            val frameNowNanos = android.os.SystemClock.elapsedRealtimeNanos()
            if (firstFrameAtNanos == 0L) firstFrameAtNanos = frameNowNanos
            if (lastActiveFrameAtNanos > 0L && frameNowNanos > lastActiveFrameAtNanos) {
                activeFrameElapsedNanos += frameNowNanos - lastActiveFrameAtNanos
            }
            lastActiveFrameAtNanos = frameNowNanos
            cameraFramesInWindow++

            val now = System.currentTimeMillis()
            val refreshDiagnosticsText = now - lastUiUpdate >= 250L
            val message = buildDiagnostics(camera, cameraFrameTimestamp, frame, refreshDiagnosticsText) + "\n" + markerDiagnostic
            updateMeasuredFrameRates(android.os.SystemClock.elapsedRealtimeNanos())
            if (refreshDiagnosticsText) {
                lastUiUpdate = now
                status.set(message)
                runOnUiThread { if (!isFinishing) statusView.text = status.get() }
            }
        } catch (e: Exception) {
            setStatus("ERRO NO FRAME ARCORE: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun createEnergyOpsMarkerBitmap(): Bitmap {
        val size = 512
        val quiet = 2
        val cell = size.toDouble() / 25.0
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint().apply { isAntiAlias = false; color = Color.BLACK }
        fun module(x: Int, y: Int, black: Boolean) {
            if (!black) return
            val left = kotlin.math.round((x + quiet) * cell).toInt()
            val top = kotlin.math.round((y + quiet) * cell).toInt()
            val right = left + kotlin.math.ceil(cell).toInt()
            val bottom = top + kotlin.math.ceil(cell).toInt()
            canvas.drawRect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat(), paint)
        }
        fun finder(ox: Int, oy: Int) {
            for (y in 0 until 7) for (x in 0 until 7) {
                val edge = x == 0 || x == 6 || y == 0 || y == 6
                val center = x in 2..4 && y in 2..4
                module(ox + x, oy + y, edge || center)
            }
        }
        finder(0, 0); finder(14, 0); finder(0, 14)
        for (i in 8 until 14) {
            module(i, 7, i % 2 != 0)
            module(7, i, i % 2 != 0)
        }
        for (y in 0 until 21) for (x in 0 until 21) {
            val inFinder = (x < 7 && y < 7) || (x >= 14 && y < 7) || (x < 7 && y >= 14)
            val timing = (x == 7 && y >= 8 && y < 14) || (y == 7 && x >= 8 && x < 14)
            val alignment = x in 13..17 && y in 13..17
            if (inFinder || timing || alignment) continue
            val h = ((x + 1) * 374761393) xor ((y + 3) * 668265263) xor (((x + 1) * (y + 3)) * 2246822519L).toInt()
            if (((h xor (h ushr 13) xor (x * y * 97)) and 1) != 0) module(x, y, true)
        }
        for (y in 13..17) for (x in 13..17) {
            val edge = x == 13 || x == 17 || y == 13 || y == 17
            val center = x == 15 && y == 15
            module(x, y, edge || center)
        }
        return bitmap
    }


    // A lightweight 3D beacon rendered in the marker's own ARCore pose.
    // It is real geometry in the camera's depth space, not a screen-space icon.
    private fun drawMarkerSignal(camera: Camera) {
        if (camera.trackingState != TrackingState.TRACKING || markerSignalProgram == 0) return

        val image = trackedMarker
        val nowNanos = android.os.SystemClock.elapsedRealtimeNanos()
        val freshPose = image?.takeIf {
            it.trackingState == TrackingState.TRACKING &&
            it.trackingMethod == AugmentedImage.TrackingMethod.FULL_TRACKING
        }?.centerPose

        // Refresh only from a fully tracked observation. Brief PAUSED/LAST_KNOWN_POSE
        // frames do not make the beacon disappear or jump to an uncertain location.
        if (freshPose != null) {
            lastStableMarkerPose = freshPose
            lastStableMarkerAtNanos = nowNanos
        }
        val markerPose = lastStableMarkerPose ?: return
        if (nowNanos - lastStableMarkerAtNanos > markerSignalGraceNanos) return

        val model = FloatArray(16)
        val view = FloatArray(16)
        val projection = FloatArray(16)
        val viewModel = FloatArray(16)
        val mvp = FloatArray(16)
        markerPose.toMatrix(model, 0)
        camera.getViewMatrix(view, 0)
        camera.getProjectionMatrix(projection, 0, 0.1f, 20.0f)
        Matrix.multiplyMM(viewModel, 0, view, 0, model, 0)
        Matrix.multiplyMM(mvp, 0, projection, 0, viewModel, 0)

        GLES20.glClear(GLES20.GL_DEPTH_BUFFER_BIT)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(true)
        GLES20.glUseProgram(markerSignalProgram)
        val matrixHandle = GLES20.glGetUniformLocation(markerSignalProgram, "u_MVP")
        val colorHandle = GLES20.glGetUniformLocation(markerSignalProgram, "u_Color")
        val positionHandle3d = GLES20.glGetAttribLocation(markerSignalProgram, "a_Position")
        GLES20.glUniformMatrix4fv(matrixHandle, 1, false, mvp, 0)
        GLES20.glUniform4f(colorHandle, 0.10f, 0.92f, 1.0f, 1.0f)
        markerSignalVertices.position(0)
        GLES20.glEnableVertexAttribArray(positionHandle3d)
        GLES20.glVertexAttribPointer(positionHandle3d, 3, GLES20.GL_FLOAT, false, 0, markerSignalVertices)
        GLES20.glLineWidth(3.0f)
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, markerSignalVertices.limit() / 3)
        GLES20.glDisableVertexAttribArray(positionHandle3d)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
    }

    private fun createMarkerSignalVertices(): FloatArray {
        val points = ArrayList<Float>()
        fun line(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float) {
            points.add(ax); points.add(ay); points.add(az)
            points.add(bx); points.add(by); points.add(bz)
        }
        // Circular ground ring, 7 cm radius, lying on the marker plane.
        val segments = 40
        val radius = 0.07f
        for (i in 0 until segments) {
            val a = (2.0 * Math.PI * i / segments).toFloat()
            val b = (2.0 * Math.PI * (i + 1) / segments).toFloat()
            line(radius * kotlin.math.cos(a), 0.006f, radius * kotlin.math.sin(a),
                 radius * kotlin.math.cos(b), 0.006f, radius * kotlin.math.sin(b))
        }
        // Vertical beacon mast and a compact 3D diamond at its tip.
        line(0f, 0.008f, 0f, 0f, 0.19f, 0f)
        val tipY = 0.24f
        val shoulderY = 0.19f
        val r = 0.035f
        line(0f, tipY, 0f, r, shoulderY, 0f)
        line(0f, tipY, 0f, -r, shoulderY, 0f)
        line(0f, tipY, 0f, 0f, shoulderY, r)
        line(0f, tipY, 0f, 0f, shoulderY, -r)
        line(r, shoulderY, 0f, 0f, shoulderY, r)
        line(0f, shoulderY, r, -r, shoulderY, 0f)
        line(-r, shoulderY, 0f, 0f, shoulderY, -r)
        line(0f, shoulderY, -r, r, shoulderY, 0f)
        // Cross braces make the beacon visibly three-dimensional from oblique views.
        line(-0.025f, 0.055f, 0f, 0.025f, 0.055f, 0f)
        line(0f, 0.055f, -0.025f, 0f, 0.055f, 0.025f)
        return points.toFloatArray()
    }

    private fun createMarkerSignalProgram(): Int {
        val vertex = """
            uniform mat4 u_MVP;
            attribute vec4 a_Position;
            void main() {
                gl_Position = u_MVP * a_Position;
            }
        """.trimIndent()
        val fragment = """
            precision mediump float;
            uniform vec4 u_Color;
            void main() {
                gl_FragColor = u_Color;
            }
        """.trimIndent()
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertex)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragment)
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vs)
        GLES20.glAttachShader(program, fs)
        GLES20.glLinkProgram(program)
        val linked = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linked, 0)
        if (linked[0] == 0) {
            val error = GLES20.glGetProgramInfoLog(program)
            GLES20.glDeleteProgram(program)
            throw IllegalStateException("Falha no sinal 3D do marcador: $error")
        }
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        return program
    }

    private fun updateMarkerTracking(frame: com.google.ar.core.Frame, camera: Camera) {
        for (image in frame.getUpdatedTrackables(AugmentedImage::class.java)) {
            if (image.index == markerImageIndex) trackedMarker = image
        }
        val image = trackedMarker
        if (image == null) {
            markerDiagnostic = "MARCADOR: PROCURANDO · use a impressão original de 15 x 15 cm"
        } else if (image.trackingState != TrackingState.TRACKING) {
            markerDiagnostic = "MARCADOR: ${image.trackingState.name} · ${image.trackingMethod.name}"
        } else {
            val relative = camera.pose.inverse().compose(image.centerPose)
            val t = relative.translation
            markerDiagnostic = String.format(
                Locale.US,
                "MARCADOR: DETECTADO · %s · REL CÂMERA X %.3f Y %.3f Z %.3f m · TAM %.2f x %.2f m",
                image.trackingMethod.name, t[0], t[1], t[2], image.extentX, image.extentZ
            )
        }
    }

    private fun updateMeasuredFrameRates(nowNanos: Long) {
        if (fpsWindowStartNanos == 0L) {
            fpsWindowStartNanos = nowNanos
            return
        }
        val elapsedNanos = nowNanos - fpsWindowStartNanos
        if (elapsedNanos < 1_000_000_000L) return

        val seconds = elapsedNanos / 1_000_000_000.0
        measuredCameraFps = cameraFramesInWindow / seconds
        measuredTrackingFps = trackingFramesInWindow / seconds
        measuredAcceptedPoseFps = acceptedPoseFramesInWindow / seconds

        cameraFramesInWindow = 0L
        trackingFramesInWindow = 0L
        acceptedPoseFramesInWindow = 0L
        fpsWindowStartNanos = nowNanos
    }

    private fun buildDiagnostics(
        camera: Camera,
        frameTimestampNanos: Long,
        frame: com.google.ar.core.Frame,
        refreshText: Boolean
    ): String {
        updateCameraLuminance(frame)
        val now = System.currentTimeMillis()
        val tracking = camera.trackingState
        val trackingName = tracking.toString()
        updateTrackingRunMetrics(tracking, android.os.SystemClock.elapsedRealtimeNanos())
        val trackingStateChanged = trackingName != previousTrackingState
        if (trackingStateChanged) {
            trackingTransitionCount++
            lastTrackingTransition = "$previousTrackingState->$trackingName"
            previousTrackingState = trackingName
        }
        val pose = camera.pose
        val t = pose.translation
        val q = pose.rotationQuaternion

        if (tracking == TrackingState.TRACKING) {
            // A short PAUSED flicker does not invalidate the last trusted pose.
            nonTrackingStartedAtNanos = 0L
            pauseInterruptionCommitted = false
            trackingFrames++
            trackingFramesInWindow++
            if (lostStartedAtNanos > 0L) {
                finalizeActiveLostDuration(android.os.SystemClock.elapsedRealtimeNanos())
                lostStartedAtNanos = 0L
            }
            currentLostStreak = 0L
            lastTrackingAt = now
            activeFailureReason = "NONE"
            lossEpisodeOpen = false

            if (!isValidPose(pose)) {
                invalidPoseCount++
                lastDeltaMeters = 0.0
                lastDeltaDegrees = 0.0
                lastPoseEvent = "POSE INVALIDA · REFERÊNCIA PRESERVADA"
                recoveryCandidatePose = null
                recoveryCandidateFrames = 0
            } else {
                val old = previousPose
                if (old == null && awaitingTrackingRecovery) {
                    // Do not accept the first frame after PAUSED as a fresh baseline:
                    // ARCore may resume with a discontinuous world pose.
                    val candidate = recoveryCandidatePose
                    val recoveryImu = sensorSnapshot(android.os.SystemClock.elapsedRealtimeNanos())
                    val rotatingRecovery = recoveryImu.first == "MOVIMENTO" &&
                        recoveryImu.third.isFinite() &&
                        recoveryImu.third >= rotationRecoveryGyroThreshold
                    val positionTolerance = if (rotatingRecovery)
                        rotationRecoveryPositionToleranceMeters else recoveryPositionToleranceMeters
                    val angleTolerance = if (rotatingRecovery)
                        rotationRecoveryAngleToleranceDegrees else recoveryRotationToleranceDegrees
                    if (candidate != null &&
                        distanceBetween(candidate, pose) <= positionTolerance &&
                        rotationDeltaDegrees(candidate, pose) <= angleTolerance
                    ) {
                        recoveryCandidateFrames++
                    } else {
                        recoveryCandidatePose = pose
                        recoveryCandidateFrames = 1
                    }

                    lastDeltaMeters = if (candidate != null) distanceBetween(candidate, pose) else 0.0
                    lastDeltaDegrees = if (candidate != null) rotationDeltaDegrees(candidate, pose) else 0.0
                    if (recoveryCandidateFrames >= recoveryStableFramesRequired) {
                        val priorTrusted = lastTrustedPose
                        previousPose = pose
                        lastTrustedPose = pose
                        trackingSegmentCount++
                        lastTrackingFrameNanos = frameTimestampNanos
                        trustedNetX = 0.0
                        trustedNetY = 0.0
                        trustedNetZ = 0.0
                        filteredPathMeters = 0.0
                        if (priorTrusted != null && distanceBetween(priorTrusted, pose) > positionTolerance) {
                            relocalizationCount++
                            lastPoseEvent = "RECUPERAÇÃO ESTÁVEL · NOVO SEGMENTO"
                        } else {
                            lastPoseEvent = "RECUPERAÇÃO ESTÁVEL · CONTINUIDADE"
                        }
                        acceptedPoseFramesInWindow++
                        acceptedPoseFramesTotal++
                        recoveryCandidatePose = null
                        recoveryCandidateFrames = 0
                        awaitingTrackingRecovery = false
                    } else {
                        lastPoseEvent = "RECUPERAÇÃO PENDENTE · ${recoveryCandidateFrames}/${recoveryStableFramesRequired}"
                    }
                } else if (old == null) {
                    previousPose = pose
                    lastTrustedPose = pose
                    trackingSegmentCount++
                    lastTrackingFrameNanos = frameTimestampNanos
                    lastDeltaMeters = 0.0
                    lastDeltaDegrees = 0.0
                    acceptedPoseFramesInWindow++
                    acceptedPoseFramesTotal++
                    lastPoseEvent = "NOVA BASELINE TRACKING"
                } else {
                    val delta = distanceBetween(old, pose)
                    lastDeltaMeters = delta
                    if (delta.isFinite() && delta > maxObservedDeltaMeters) maxObservedDeltaMeters = delta
                    lastDeltaDegrees = rotationDeltaDegrees(old, pose)

                    val elapsedSeconds = if (lastTrackingFrameNanos > 0L && frameTimestampNanos > lastTrackingFrameNanos) {
                        (frameTimestampNanos - lastTrackingFrameNanos) / 1_000_000_000.0
                    } else {
                        1.0 / 60.0
                    }
                    val allowedDelta = max(
                        minimumJumpAllowanceMeters,
                        min(elapsedSeconds, 0.10) * maximumPlausibleSpeedMetersPerSecond + 0.02
                    )

                    if (allowedDelta.isFinite() && allowedDelta > maxAllowedDeltaMeters) maxAllowedDeltaMeters = allowedDelta
                    if (delta.isFinite() && delta > 5.0) extremeDeltaCount++
                    if (!delta.isFinite() || delta > allowedDelta) {
                        if (delta.isFinite() && delta > allowedDelta && delta <= allowedDelta * 1.5) {
                            nearLimitRejectedCount++
                            if (delta > maxNearLimitRejectedMeters) maxNearLimitRejectedMeters = delta
                        }
                        rejectedJumpCount++
                        val candidate = recoveryCandidatePose
                        val recoveryImu = sensorSnapshot(android.os.SystemClock.elapsedRealtimeNanos())
                        val rotatingRecovery = recoveryImu.first == "MOVIMENTO" &&
                            recoveryImu.third.isFinite() &&
                            recoveryImu.third >= rotationRecoveryGyroThreshold
                        val positionTolerance = if (rotatingRecovery)
                            rotationRecoveryPositionToleranceMeters else recoveryPositionToleranceMeters
                        val angleTolerance = if (rotatingRecovery)
                            rotationRecoveryAngleToleranceDegrees else recoveryRotationToleranceDegrees
                        if (candidate != null &&
                            distanceBetween(candidate, pose) <= positionTolerance &&
                            rotationDeltaDegrees(candidate, pose) <= angleTolerance
                        ) {
                            recoveryCandidateFrames++
                        } else {
                            recoveryCandidatePose = pose
                            recoveryCandidateFrames = 1
                        }

                        if (recoveryCandidateFrames >= recoveryStableFramesRequired) {
                            // A stable new pose is treated as a relocalization, never as player movement.
                            previousPose = pose
                            lastTrustedPose = pose
                            trackingSegmentCount++
                            lastTrackingFrameNanos = frameTimestampNanos
                            trustedNetX = 0.0
                            trustedNetY = 0.0
                            trustedNetZ = 0.0
                            filteredPathMeters = 0.0
                            relocalizationCount++
                            acceptedPoseFramesInWindow++
                            acceptedPoseFramesTotal++
                            recoveryCandidatePose = null
                            recoveryCandidateFrames = 0
                            lastPoseEvent = if (rotatingRecovery)
                                "RELOCALIZAÇÃO GIRO · NOVO SEGMENTO"
                            else "RELOCALIZAÇÃO CONTROLADA · NOVO SEGMENTO"
                        } else {
                            // Crucial: do not replace the last trusted pose with a rejected jump.
                            lastPoseEvent = String.format(
                                Locale.US,
                                "SALTO REJEITADO %.3fm · RECUPERAÇÃO %d/%d",
                                delta, recoveryCandidateFrames, recoveryStableFramesRequired
                            )
                        }
                    } else if (sensorSnapshot(android.os.SystemClock.elapsedRealtimeNanos()).first == "IMÓVEL" &&
                        delta < 0.008 && lastDeltaDegrees < 0.35) {
                        // Suppress only sub-centimeter, near-zero-rotation drift. IMU quietness alone
                        // must never erase real translation: constant-speed walking can have low acceleration.
                        stationarySuppressedFrames++
                        stationarySuppressedMeters += delta
                        acceptedPoseFramesInWindow++
                        acceptedPoseFramesTotal++
                        previousPose = pose
                        lastTrustedPose = pose
                        lastTrackingFrameNanos = frameTimestampNanos
                        recoveryCandidatePose = null
                        recoveryCandidateFrames = 0
                        lastPoseEvent = "DERIVA SUPRIMIDA · SENSORES IMÓVEL"
                    } else {
                        val oldT = old.translation
                        val newT = pose.translation
                        val dx = newT[0] - oldT[0]
                        val dy = newT[1] - oldT[1]
                        val dz = newT[2] - oldT[2]
                        trustedNetX += dx
                        trustedNetY += dy
                        trustedNetZ += dz
                        if (delta >= movementThresholdMeters) filteredPathMeters += delta
                        acceptedPoseFramesInWindow++
                        acceptedPoseFramesTotal++
                        previousPose = pose
                        lastTrustedPose = pose
                        lastTrackingFrameNanos = frameTimestampNanos
                        recoveryCandidatePose = null
                        recoveryCandidateFrames = 0
                        lastPoseEvent = "POSE ACEITA"
                    }
                }
            }
        } else {
            val lossNowNanos = android.os.SystemClock.elapsedRealtimeNanos()
            if (nonTrackingStartedAtNanos == 0L) nonTrackingStartedAtNanos = lossNowNanos
            val sustainedLoss = lossNowNanos - nonTrackingStartedAtNanos > transientPauseGraceNanos
            lostTrackingFrames++
            if (tracking == TrackingState.PAUSED) {
                val imuStateAtPause = sensorSnapshot(android.os.SystemClock.elapsedRealtimeNanos()).first
                val imuKey = if (pausedImuFrameCounts.containsKey(imuStateAtPause)) imuStateAtPause else "INCONCLUSIVO"
                pausedImuFrameCounts[imuKey] = (pausedImuFrameCounts[imuKey] ?: 0L) + 1L
            }
            currentLostStreak++
            if (currentLostStreak > maxLostStreak) maxLostStreak = currentLostStreak
            lastFailureReason = camera.trackingFailureReason.toString()
            val reasonKey = if (failureFrameCounts.containsKey(lastFailureReason)) lastFailureReason else "OUTRA"
            failureFrameCounts[reasonKey] = (failureFrameCounts[reasonKey] ?: 0L) + 1L
            if (lostStartedAtNanos == 0L) {
                // Count the ARCore reason once, at the start of the logical loss episode.
                // A reason change during the same PAUSED interval is not a new episode.
                if (!lossEpisodeOpen) {
                    if (tracking == TrackingState.PAUSED) {
                        failureEpisodeCounts[reasonKey] = (failureEpisodeCounts[reasonKey] ?: 0L) + 1L
                    }
                    val episodeSensorState = sensorSnapshot(android.os.SystemClock.elapsedRealtimeNanos()).first
                    val episodeKey = if (lossEpisodeSensorCounts.containsKey(episodeSensorState)) episodeSensorState else "INCONCLUSIVO"
                    lossEpisodeSensorCounts[episodeKey] = (lossEpisodeSensorCounts[episodeKey] ?: 0L) + 1L
                    lossEpisodeOpen = true
                }
                lostStartedAtNanos = android.os.SystemClock.elapsedRealtimeNanos()
            }
            activeFailureReason = reasonKey
            if (sustainedLoss && !pauseInterruptionCommitted) {
                if (previousPose != null) {
                    trackingInterruptionCount++
                    // Never combine movement measured before and after a sustained ARCore interruption.
                    trustedNetX = 0.0
                    trustedNetY = 0.0
                    trustedNetZ = 0.0
                    filteredPathMeters = 0.0
                    lastPoseEvent = "TRACKING INTERROMPIDO · MÉTRICAS DO SEGMENTO ZERADAS"
                }
                if (lastTrustedPose != null) awaitingTrackingRecovery = true
                previousPose = null
                recoveryCandidatePose = null
                recoveryCandidateFrames = 0
                lastTrackingFrameNanos = 0L
                pauseInterruptionCommitted = true
            }
            if (pauseInterruptionCommitted) {
                lastDeltaMeters = 0.0
                lastDeltaDegrees = 0.0
                lastPoseEvent = "SEM TRACKING · AGUARDANDO NOVA BASELINE"
            }
        }

        // Pose validation, counters and recovery remain per camera frame.
        // Expensive text formatting is limited to the 4 Hz display refresh.
        if (!refreshText) return status.get()

        val trackingText = when (tracking) {
            TrackingState.TRACKING -> "TRACKING · pose atualizada"
            TrackingState.PAUSED -> "PAUSED · ${camera.trackingFailureReason}"
            TrackingState.STOPPED -> "STOPPED · rastreamento encerrado"
            else -> tracking.toString()
        }
        val trackingAge = if (lastTrackingAt > 0L) now - lastTrackingAt else -1L
        val failureSummary = failureEpisodeCounts.entries.joinToString(" · ") { "${it.key}:${it.value}" }
        val dominantExplicitFailure = failureEpisodeCounts.entries
            .filter { it.key != "NONE" && it.key != "OUTRA" }
            .maxByOrNull { it.value }?.takeIf { it.value > 0L }?.key
        val dominantFailure = dominantExplicitFailure ?: if ((failureEpisodeCounts["NONE"] ?: 0L) > 0L)
            "NONE · ARCORE SEM CAUSA EXPLÍCITA" else "SEM DADOS"
        val failureFrameSummary = failureFrameCounts.entries.joinToString(" · ") { "${it.key}:${it.value}" }
        val pausedImuSummary = pausedImuFrameCounts.entries.joinToString(" · ") { "${it.key}:${it.value}" }
        val lossEpisodeSensorSummary = lossEpisodeSensorCounts.entries.joinToString(" · ") { "${it.key}:${it.value}" }
        val totalLossEpisodes = lossEpisodeSensorCounts.values.sum()
        val sensor = sensorSnapshot(android.os.SystemClock.elapsedRealtimeNanos())
        val accelText = if (sensor.second.isFinite()) String.format(Locale.US, "%.3f", sensor.second) else "N/D"
        val gyroText = if (sensor.third.isFinite()) String.format(Locale.US, "%.3f", sensor.third) else "N/D"
        val sensorAgeMs = synchronized(sensorLock) {
            val newest = min(lastAccelNanos, lastGyroNanos).takeIf { lastAccelNanos > 0L && lastGyroNanos > 0L } ?: 0L
            if (newest > 0L) ((android.os.SystemClock.elapsedRealtimeNanos() - newest) / 1_000_000L).coerceAtLeast(0L) else -1L
        }
        val netDisplacement = kotlin.math.sqrt(trustedNetX * trustedNetX + trustedNetY * trustedNetY + trustedNetZ * trustedNetZ)
        val rawPoseAvailable = tracking == TrackingState.TRACKING && isValidPose(pose)
        val rawX = if (rawPoseAvailable) String.format(Locale.US, "%.3f", t[0]) else "N/D"
        val rawY = if (rawPoseAvailable) String.format(Locale.US, "%.3f", t[1]) else "N/D"
        val rawZ = if (rawPoseAvailable) String.format(Locale.US, "%.3f", t[2]) else "N/D · TRACKING INDISPONÍVEL"
        val rawQx = if (rawPoseAvailable) String.format(Locale.US, "%.4f", q[0]) else "N/D"
        val rawQy = if (rawPoseAvailable) String.format(Locale.US, "%.4f", q[1]) else "N/D"
        val rawQz = if (rawPoseAvailable) String.format(Locale.US, "%.4f", q[2]) else "N/D"
        val rawQw = if (rawPoseAvailable) String.format(Locale.US, "%.4f", q[3]) else "N/D"
        val trustedT = lastTrustedPose?.translation
        val trustedX = trustedT?.get(0)?.let { String.format(Locale.US, "%.3f", it) } ?: "N/D"
        val trustedY = trustedT?.get(1)?.let { String.format(Locale.US, "%.3f", it) } ?: "N/D"
        val trustedZ = trustedT?.get(2)?.let { String.format(Locale.US, "%.3f", it) } ?: "N/D"

        return String.format(
            Locale.US,
            "ENERGY OPS · ARCORE 0.10.17\\n" +
                "ESTADO: %s\\n" +
                "FRAMES: %d · FPS CAM: %.1f\\n" +
                "FPS TRACK: %.1f · FPS ACEITA: %.1f\\n" +
                "MÉDIA TOTAL CAM/TRACK/ACEITA: %.1f/%.1f/%.1f FPS\\n" +
                "TRACK CONT.: atual %d ms · máx. %d ms · sessões %d\\n" +
                "PAUSA ARCORE: atual %d ms · máx. %d ms · episódios %d\\n" +
                "PAUSAS ms: <=100:%d · 101-300:%d · 301-1000:%d · >1000:%d\\n" +
                "TEMPO ACUM. TRACK/PAUSA: %d/%d s\\n" +
                "BRUTA(m)\\nX: %s   Y: %s   Z: %s\\n" +
                "ACEITA(m)\\nX: %s   Y: %s   Z: %s\\n" +
                "QUATERNION\\nX: %s   Y: %s   Z: %s   W: %s\\n" +
                "DELTA: %.3f m · %.2f°\\n" +
                "LÍQUIDO SEG.: %.3f m\\n" +
                "CAMINHO SEG.: %.3f m\\n" +
                "REJEITADOS: %d · RELOCALIZAÇÕES: %d\\n" +
                "INVÁLIDAS: %d · MAIOR DELTA BRUTO: %.3f m\\n" +
                "RECUP: %d/%d frames · EVENTO: %s\\n" +
                "SEG: %d · INTERRUPÇÕES: %d\\n" +
                "TRACK/SEM: %d/%d\\n" +
                "PERDA FRAMES: %d/%d frames\\n" +
                "PERDA ATIVA ms: %d/%d/%d ms\\n" +
                "APP PAUSADO ms: %d/%d/%d ms\\n" +
                "CAUSA: %s\\n" +
                "IDADE TRACK: %d ms\\n" +
                "TRANS: %d · ÚLTIMA: %s\\n" +
                "FALHA/EP (1 POR PERDA): %s\\n" +
                "FALHA/FR: %s\\n" +
                "PAUSED/IMU: %s\\n" +
                "EP PERDA: %d\\n" +
                "EP/IMU: %s\\n" +
                "CAUSA EXPLÍCITA TOP: %s\\n" +
                "%s\\n" +
                "IMU: %s · |a|-g: %s m/s² · gyro: %s rad/s · idade: %d ms\\n" +
                "LUZ CÂMERA Y: média %s · min/max %d/%d · pixels escuros %s%% · amostras %d · indisponíveis %d\\n" +
                "DERIVA: %d frames · %.3f m · DELTAS EXTREMOS: %d\\n" +
                "PERTO LIMITE: %d · MAIOR: %.3f m · LIMITE MÁX.: %.3f m\\n\\n" +
                "MÉDIA TOTAL desde início · pausas excluem app em segundo plano.\\n" +
                "TESTE: parado 30s; depois caminhe lentamente e gire 360° sem marcador.\\n" +
                "Câmera processada localmente.",
            trackingText, frameCount, measuredCameraFps,
            measuredTrackingFps, measuredAcceptedPoseFps,
            cumulativeCameraFps(), cumulativeTrackingFps(), cumulativeAcceptedPoseFps(),
            currentTrackingRunMs, maxTrackingRunMs, trackingRunCount,
            currentPausedRunMs, maxPausedRunMs, pausedRunCount,
            pausedUnder100Ms, paused100To300Ms, paused300To1000Ms, pausedOver1000Ms,
            (totalTrackingRunMs + currentTrackingRunMs) / 1000L,
            (totalPausedRunMs + currentPausedRunMs) / 1000L,
            rawX, rawY, rawZ,
            trustedX, trustedY, trustedZ,
            rawQx, rawQy, rawQz, rawQw,
            lastDeltaMeters, lastDeltaDegrees,
            netDisplacement, filteredPathMeters,
            rejectedJumpCount, relocalizationCount,
            invalidPoseCount, maxObservedDeltaMeters,
            recoveryCandidateFrames, recoveryStableFramesRequired, lastPoseEvent,
            trackingSegmentCount, trackingInterruptionCount,
            trackingFrames, lostTrackingFrames,
            currentLostStreak, maxLostStreak,
            lastLostDurationMs, maxLostDurationMs, totalActiveLostDurationMs,
            lastAppPausedDurationMs, maxAppPausedDurationMs, totalAppPausedDurationMs,
            lastFailureReason, trackingAge,
            trackingTransitionCount, lastTrackingTransition,
            failureSummary, failureFrameSummary, pausedImuSummary, totalLossEpisodes, lossEpisodeSensorSummary, dominantFailure, cameraConfigSummary,
            sensor.first, accelText, gyroText, sensorAgeMs,
            if (cameraLumaMean.isFinite()) String.format(Locale.US, "%.1f", cameraLumaMean) else "N/D",
            cameraLumaMin, cameraLumaMax,
            if (cameraDarkPixelPercent.isFinite()) String.format(Locale.US, "%.1f", cameraDarkPixelPercent) else "N/D",
            cameraLumaSampleCount, cameraLumaUnavailableCount,
            stationarySuppressedFrames, stationarySuppressedMeters, extremeDeltaCount,
            nearLimitRejectedCount, maxNearLimitRejectedMeters, maxAllowedDeltaMeters
        )
    }

    private fun updateTrackingRunMetrics(tracking: TrackingState, nowNanos: Long) {
        if (tracking == TrackingState.TRACKING) {
            if (pausedRunStartedAtNanos > 0L) finalizePausedRun(nowNanos)
            if (trackingRunStartedAtNanos == 0L) {
                trackingRunStartedAtNanos = nowNanos
                trackingRunCount++
            }
            currentTrackingRunMs = ((nowNanos - trackingRunStartedAtNanos) / 1_000_000L).coerceAtLeast(0L)
        } else {
            if (trackingRunStartedAtNanos > 0L) finalizeTrackingRun(nowNanos)
            if (pausedRunStartedAtNanos == 0L) {
                pausedRunStartedAtNanos = nowNanos
                pausedRunCount++
            }
            currentPausedRunMs = ((nowNanos - pausedRunStartedAtNanos) / 1_000_000L).coerceAtLeast(0L)
        }
    }

    private fun finalizeTrackingRun(nowNanos: Long) {
        if (trackingRunStartedAtNanos <= 0L) return
        val duration = ((nowNanos - trackingRunStartedAtNanos) / 1_000_000L).coerceAtLeast(0L)
        totalTrackingRunMs += duration
        if (duration > maxTrackingRunMs) maxTrackingRunMs = duration
        currentTrackingRunMs = 0L
        trackingRunStartedAtNanos = 0L
    }

    private fun finalizePausedRun(nowNanos: Long) {
        if (pausedRunStartedAtNanos <= 0L) return
        val duration = ((nowNanos - pausedRunStartedAtNanos) / 1_000_000L).coerceAtLeast(0L)
        totalPausedRunMs += duration
        if (duration > maxPausedRunMs) maxPausedRunMs = duration
        currentPausedRunMs = 0L
        when {
            duration <= 100L -> pausedUnder100Ms++
            duration <= 300L -> paused100To300Ms++
            duration <= 1000L -> paused300To1000Ms++
            else -> pausedOver1000Ms++
        }
        pausedRunStartedAtNanos = 0L
    }

    private fun cumulativeCameraFps(): Double {
        val elapsed = activeElapsedSeconds()
        return if (elapsed > 0.0) frameCount / elapsed else 0.0
    }

    private fun cumulativeTrackingFps(): Double {
        val elapsed = activeElapsedSeconds()
        return if (elapsed > 0.0) trackingFrames / elapsed else 0.0
    }

    private fun cumulativeAcceptedPoseFps(): Double {
        val elapsed = activeElapsedSeconds()
        return if (elapsed > 0.0) acceptedPoseFramesTotal / elapsed else 0.0
    }

    private fun activeElapsedNanos(): Long {
        if (firstFrameAtNanos <= 0L) return 0L
        val now = android.os.SystemClock.elapsedRealtimeNanos()
        val currentFrameInterval = if (lastActiveFrameAtNanos > 0L && now > lastActiveFrameAtNanos)
            now - lastActiveFrameAtNanos else 0L
        return activeFrameElapsedNanos + currentFrameInterval
    }

    private fun activeElapsedSeconds(): Double =
        activeElapsedNanos().coerceAtLeast(1L) / 1_000_000_000.0

    private fun updateCameraLuminance(frame: com.google.ar.core.Frame) {
        val now = android.os.SystemClock.elapsedRealtimeNanos()
        if (lastLuminanceSampleNanos > 0L && now - lastLuminanceSampleNanos < 2_000_000_000L) return
        lastLuminanceSampleNanos = now
        var image: Image? = null
        try {
            image = frame.acquireCameraImage()
            val plane = image.planes.firstOrNull() ?: return
            val buffer = plane.buffer
            val width = image.width
            val height = image.height
            val rowStride = plane.rowStride
            val pixelStride = plane.pixelStride
            if (width <= 0 || height <= 0 || rowStride <= 0 || pixelStride <= 0) {
                cameraLumaUnavailableCount++
                return
            }
            var sum = 0L
            var minValue = 255
            var maxValue = 0
            var darkCount = 0
            var samples = 0
            // 6x4 points, sampled every 2 s; no image copy or color conversion.
            for (gy in 0 until 4) {
                val y = ((gy * (height - 1)) / 3).coerceAtLeast(0)
                for (gx in 0 until 6) {
                    val x = ((gx * (width - 1)) / 5).coerceAtLeast(0)
                    val index = y * rowStride + x * pixelStride
                    if (index < buffer.limit()) {
                        val value = buffer.get(index).toInt() and 0xFF
                        sum += value
                        if (value < minValue) minValue = value
                        if (value > maxValue) maxValue = value
                        if (value < 45) darkCount++
                        samples++
                    }
                }
            }
            if (samples > 0) {
                cameraLumaMean = sum.toDouble() / samples
                cameraLumaMin = minValue
                cameraLumaMax = maxValue
                cameraDarkPixelPercent = darkCount * 100.0 / samples
                cameraLumaSampleCount++
            } else {
                cameraLumaUnavailableCount++
            }
        } catch (_: Exception) {
            cameraLumaUnavailableCount++
        } finally {
            try { image?.close() } catch (_: Exception) {}
        }
    }

    private fun isValidPose(pose: Pose): Boolean {
        val t = pose.translation
        val q = pose.rotationQuaternion
        if (t.any { !it.isFinite() || abs(it) > 100f }) return false
        if (q.any { !it.isFinite() }) return false
        val norm = kotlin.math.sqrt(q.sumOf { (it * it).toDouble() })
        return norm.isFinite() && norm in 0.8..1.2
    }

    private fun rotationDeltaDegrees(a: Pose, b: Pose): Double {
        val aq = a.rotationQuaternion
        val bq = b.rotationQuaternion
        val dot = abs(aq[0] * bq[0] + aq[1] * bq[1] + aq[2] * bq[2] + aq[3] * bq[3])
        return Math.toDegrees(2.0 * acos(min(1.0, dot.toDouble())))
    }

    private fun distanceBetween(a: Pose, b: Pose): Double {
        val at = a.translation
        val bt = b.translation
        val dx = bt[0] - at[0]
        val dy = bt[1] - at[1]
        val dz = bt[2] - at[2]
        return kotlin.math.sqrt(dx * dx + dy * dy + dz * dz).toDouble()
    }

    private fun drawCameraBackground(frame: com.google.ar.core.Frame) {
        if (cameraProgram == 0 || cameraTextureId == 0) return
        frame.transformCoordinates2d(
            Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES,
            ndcCoords,
            Coordinates2d.TEXTURE_NORMALIZED,
            transformedTexCoords
        )
        quadTexCoords.position(0)
        quadTexCoords.put(transformedTexCoords)
        quadTexCoords.position(0)

        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(false)
        GLES20.glUseProgram(cameraProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTextureId)
        GLES20.glUniform1i(textureHandle, 0)

        quadVertices.position(0)
        GLES20.glEnableVertexAttribArray(positionHandle)
        GLES20.glVertexAttribPointer(positionHandle, 2, GLES20.GL_FLOAT, false, 0, quadVertices)
        GLES20.glEnableVertexAttribArray(texCoordHandle)
        GLES20.glVertexAttribPointer(texCoordHandle, 2, GLES20.GL_FLOAT, false, 0, quadTexCoords)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(positionHandle)
        GLES20.glDisableVertexAttribArray(texCoordHandle)
        GLES20.glDepthMask(true)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }

    private fun createExternalTexture(): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, ids[0])
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return ids[0]
    }

    private fun createCameraProgram(): Int {
        val vertex = """
            attribute vec4 a_Position;
            attribute vec2 a_TexCoord;
            varying vec2 v_TexCoord;
            void main() {
                gl_Position = a_Position;
                v_TexCoord = a_TexCoord;
            }
        """.trimIndent()
        val fragment = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            uniform samplerExternalOES u_Texture;
            varying vec2 v_TexCoord;
            void main() {
                gl_FragColor = texture2D(u_Texture, v_TexCoord);
            }
        """.trimIndent()
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertex)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragment)
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vs)
        GLES20.glAttachShader(program, fs)
        GLES20.glLinkProgram(program)
        val linked = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linked, 0)
        if (linked[0] == 0) {
            val error = GLES20.glGetProgramInfoLog(program)
            GLES20.glDeleteProgram(program)
            throw IllegalStateException("Falha no shader da câmera: $error")
        }
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        return program
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            val error = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            throw IllegalStateException("Falha ao compilar shader: $error")
        }
        return shader
    }

    private fun floatBuffer(values: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(values.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply { put(values); position(0) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun saveAndCopyTest(testName: String) {
        val nowNanos = android.os.SystemClock.elapsedRealtimeNanos()
        val activeElapsedNow = activeElapsedNanos()
        if (snapshotBaselineAtNanos == 0L) {
            snapshotBaselineAtNanos = nowNanos
            snapshotBaselineActiveElapsedNanos = 0L
            snapshotBaselineFrames = 0L
            snapshotBaselineTrackingFrames = 0L
            snapshotBaselineAcceptedFrames = 0L
        }
        val elapsedNanos = (activeElapsedNow - snapshotBaselineActiveElapsedNanos).coerceAtLeast(1L)
        val phaseFrames = frameCount - snapshotBaselineFrames
        val phaseTracking = trackingFrames - snapshotBaselineTrackingFrames
        val phaseAccepted = acceptedPoseFramesTotal - snapshotBaselineAcceptedFrames
        val phaseSeconds = elapsedNanos / 1_000_000_000.0
        val phaseSummary = String.format(Locale.US,
            "MÉDIA DA ETAPA (%s): CAM %.1f · TRACK %.1f · ACEITA %.1f FPS · duração %.1fs\\n",
            testName, phaseFrames / phaseSeconds, phaseTracking / phaseSeconds,
            phaseAccepted / phaseSeconds, phaseSeconds)
        val snapshot = (phaseSummary + status.get()).trim()
        snapshotBaselineAtNanos = nowNanos
        snapshotBaselineActiveElapsedNanos = activeElapsedNow
        snapshotBaselineFrames = frameCount
        snapshotBaselineTrackingFrames = trackingFrames
        snapshotBaselineAcceptedFrames = acceptedPoseFramesTotal
        snapshotBaselineAppPausedMs = totalAppPausedDurationMs
        if (snapshot.isBlank()) {
            Toast.makeText(this, "Ainda não há diagnóstico para copiar.", Toast.LENGTH_SHORT).show()
            return
        }
        testSnapshots[testName] = snapshot
        copyToClipboard("ENERGY OPS — TESTE $testName", "ENERGY OPS — TESTE $testName\\n\\n$snapshot")
        Toast.makeText(this, "Teste $testName salvo e copiado.", Toast.LENGTH_SHORT).show()
    }

    private fun copyAllTests() {
        val order = listOf("PARADO", "CAMINHANDO", "GIRO 360°")
        val missing = order.filterNot { testSnapshots.containsKey(it) }
        if (missing.isNotEmpty()) {
            Toast.makeText(this, "Antes, copie: ${missing.joinToString(", ")}", Toast.LENGTH_LONG).show()
            return
        }
        val combined = order.joinToString("\\n\\n==============================\\n\\n") { name ->
            "ENERGY OPS — TESTE $name\\n\\n${testSnapshots[name]}"
        }
        copyToClipboard("ENERGY OPS — 3 TESTES", combined)
        Toast.makeText(this, "Os 3 testes foram copiados juntos.", Toast.LENGTH_SHORT).show()
    }

    private fun copyToClipboard(label: String, content: String) {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, content))
    }

    private fun setStatus(message: String) {
        status.set(message)
        if (::statusView.isInitialized) {
            runOnUiThread { if (!isFinishing) statusView.text = status.get() }
        }
    }

    companion object {
        private const val REQUEST_CAMERA = 1001
    }
}

package com.energyops.arcore

import android.app.Activity
import android.Manifest
import android.media.Image
import android.graphics.BitmapFactory
import android.util.Base64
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
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.net.ServerSocket
import java.net.Socket
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.concurrent.Executors
import com.google.ar.core.ArCoreApk
import com.google.ar.core.AugmentedImage
import com.google.ar.core.AugmentedImageDatabase
import com.google.ar.core.Camera
import com.google.ar.core.ImageMetadata
import com.google.ar.core.CameraConfig
import com.google.ar.core.CameraConfigFilter
import com.google.ar.core.Config
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.UnavailableException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.EnumSet
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicBoolean
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.acos
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.max

/**
 * ENERGY OPS ARCore 0.10.51
 * Native camera background + local ARCore pose diagnostics.
 * Camera frames are processed locally by ARCore and are never transmitted.
 */
private data class RemoteMarkerShot(val origin: FloatArray, val direction: FloatArray)

private data class CameraMetadataStats(
    var samples: Long = 0L,
    var unavailable: Long = 0L,
    var exposureSumMs: Double = 0.0,
    var exposureSamples: Long = 0L,
    var exposureMaxMs: Double = 0.0,
    var exposureOver20Ms: Long = 0L,
    var exposureOver30Ms: Long = 0L,
    var isoSum: Double = 0.0,
    var isoSamples: Long = 0L,
    var isoMax: Int = 0,
    var frameDurationSumMs: Double = 0.0,
    var frameDurationSamples: Long = 0L,
    var rollingShutterMaxMs: Double = 0.0
) {
    fun add(exposureNs: Long?, iso: Int?, frameDurationNs: Long?, rollingSkewNs: Long?) {
        if (exposureNs == null && iso == null && frameDurationNs == null && rollingSkewNs == null) {
            unavailable++
            return
        }
        samples++
        if (exposureNs != null && exposureNs > 0L) {
            val ms = exposureNs / 1_000_000.0
            exposureSumMs += ms
            exposureSamples++
            if (ms > exposureMaxMs) exposureMaxMs = ms
            if (exposureNs > 20_000_000L) exposureOver20Ms++
            if (exposureNs > 30_000_000L) exposureOver30Ms++
        }
        if (iso != null && iso > 0) {
            isoSum += iso
            isoSamples++
            if (iso > isoMax) isoMax = iso
        }
        if (frameDurationNs != null && frameDurationNs > 0L) {
            frameDurationSumMs += frameDurationNs / 1_000_000.0
            frameDurationSamples++
        }
        if (rollingSkewNs != null && rollingSkewNs > 0L) {
            val ms = rollingSkewNs / 1_000_000.0
            if (ms > rollingShutterMaxMs) rollingShutterMaxMs = ms
        }
    }

    fun summary(): String = String.format(
        Locale.US,
        "n=%d exp %.1f/%.1fms >20/>30=%d/%d ISO %.0f/%d frame %.1fms roll máx %.1fms indisponível=%d",
        samples,
        if (exposureSamples > 0) exposureSumMs / exposureSamples else 0.0,
        exposureMaxMs, exposureOver20Ms, exposureOver30Ms,
        if (isoSamples > 0) isoSum / isoSamples else 0.0,
        isoMax,
        if (frameDurationSamples > 0) frameDurationSumMs / frameDurationSamples else 0.0,
        rollingShutterMaxMs, unavailable
    )
}

class ArCoreDiagnosticActivity : Activity(), GLSurfaceView.Renderer, SensorEventListener {
    private lateinit var glView: GLSurfaceView
    private lateinit var statusView: TextView
    private val testSnapshots = linkedMapOf<String, String>()

    @Volatile private var arSession: Session? = null
    @Volatile private var installRequested = false

    private val status = AtomicReference("ENERGY OPS · ARCORE 0.10.51\nPreparando rastreamento nativo…")
    private var cameraTextureId = 0
    private var cameraProgram = 0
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
    // First pose after PAUSED is checked against the last raw TRACKING pose before becoming a baseline.
    private var recoveryBaselineDecisionPending = false
    private var recoveryBaselineCoherent = true
    private var recoveryBaselineTranslationMeters = 0.0
    private var recoveryBaselineRotationDegrees = 0.0
    private var relocalizationCount = 0L
    private var invalidPoseCount = 0L
    private var lostStartedAtNanos = 0L
    // Keeps one logical loss episode open across Android app pauses/resumes.
    private var lossEpisodeOpen = false
    private var lastLostDurationMs = 0L
    private var lastTrackingFrameNanos = 0L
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
    // Fixed-size diagnostic history; entries are relative to the first camera frame.
    private val recentStateTransitions = ArrayList<String>(20)
    private var cameraConfigSummary = "CÂMERA: aguardando configuração"
    private val failureFrameCounts = linkedMapOf(
        "INSUFFICIENT_FEATURES" to 0L, "INSUFFICIENT_LIGHT" to 0L,
        "EXCESSIVE_MOTION" to 0L, "BAD_STATE" to 0L, "CAMERA_UNAVAILABLE" to 0L,
        "NONE" to 0L, "OUTRA" to 0L
    )
    // Motivos acumulados durante todo o episódio PAUSED atual; só classificamos ao recuperar TRACKING.
    private val activeEpisodeReasonFrames = linkedMapOf<String, Long>()
    private val failureEpisodeCounts = linkedMapOf(
        "INSUFFICIENT_FEATURES" to 0L, "INSUFFICIENT_LIGHT" to 0L,
        "EXCESSIVE_MOTION" to 0L, "BAD_STATE" to 0L, "CAMERA_UNAVAILABLE" to 0L, "NONE" to 0L, "OUTRA" to 0L
    )
    // Counts episodes in which each reason appeared at least once; one episode may count in several causes.
    private val failureEpisodePresenceCounts = linkedMapOf(
        "INSUFFICIENT_FEATURES" to 0L, "INSUFFICIENT_LIGHT" to 0L,
        "EXCESSIVE_MOTION" to 0L, "BAD_STATE" to 0L, "CAMERA_UNAVAILABLE" to 0L, "NONE" to 0L, "OUTRA" to 0L
    )
    // Filtro local simplificado: deslocamento horizontal XZ e rotação yaw.
    // ARCore continua estimando 6DoF internamente; Y/pitch/roll não bloqueiam aceitação.
    private val movementThresholdMeters = 0.01
    private val maximumPlausibleSpeedMetersPerSecond = 5.0
    private val minimumJumpAllowanceMeters = 0.04
    private val recoveryStableFramesRequired = 3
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
    private var trackingRunFrames = 0L
    private var trackingRunFrameBuckets = linkedMapOf("1" to 0L, "2-3" to 0L, "4-10" to 0L, ">10" to 0L)
    private var trackingRunFramesTotal = 0L
    private var trackingRunFramesMax = 0L
    private var pausedRunStartedAtNanos = 0L
    private var currentPausedRunMs = 0L
    private var totalPausedRunMs = 0L
    private var maxPausedRunMs = 0L
    private var pausedRunCount = 0L
    private var pausedRunFrames = 0L
    private var pausedRunFrameBuckets = linkedMapOf("1" to 0L, "2-3" to 0L, "4-10" to 0L, ">10" to 0L)
    private var pausedRunFramesTotal = 0L
    private var pausedRunFramesMax = 0L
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
    private var cameraLumaStdDev = Double.NaN
    private var cameraLumaGradientMean = Double.NaN
    private var cameraLaplacianVariance = Double.NaN
    private var lastCameraMetadataSampleNanos = 0L
    private val cameraMetadataAll = CameraMetadataStats()
    private val cameraMetadataTracking = CameraMetadataStats()
    private val cameraMetadataPaused = CameraMetadataStats()
    private var cameraLumaSampleCount = 0L
    private var cameraLumaUnavailableCount = 0L
    private var lastCameraIntervalTimestampNanos = 0L
    private var cameraIntervalSumMs = 0.0
    private var cameraIntervalCount = 0L
    private var cameraIntervalMaxMs = 0.0
    private var cameraIntervalsOver50Ms = 0L
    private var cameraIntervalsOver100Ms = 0L
    private var frameGyroSampleCount = 0L
    private var frameGyroSum = 0.0
    private var frameGyroMax = 0.0
    private var trackingGyroSampleCount = 0L
    private var trackingGyroSum = 0.0
    private var trackingGyroMax = 0.0
    private var pausedGyroSampleCount = 0L
    private var pausedGyroSum = 0.0
    private var pausedGyroMax = 0.0
    // ARCore feature-point cloud sampled sparsely to diagnose visual feature availability.
    private var lastFeaturePointSampleNanos = 0L
    private var featurePointSampleAtNanos = 0L
    private var featurePointCount = -1
    private var featurePointMeanConfidence = Double.NaN
    private var featurePointTrackingSampleCount = 0L
    private var featurePointPausedSampleCount = 0L
    private var featurePointTrackingTotal = 0L
    private var featurePointPausedTotal = 0L
    private var featurePointTrackingConfidenceSum = 0.0
    private var featurePointTrackingConfidenceCount = 0L
    private var featurePointPausedConfidenceSum = 0.0
    private var featurePointPausedConfidenceCount = 0L
    private var lastFeaturePointTrackingState = "N/D"
    private var featurePointUnavailableCount = 0L

    private lateinit var sensorManager: SensorManager
    private var accelerometer: Sensor? = null
    private var gyroscope: Sensor? = null
    private val sensorLock = Any()
    private var accelDeviation = Double.NaN
    private var gyroMagnitude = Double.NaN
    // Sensor request rate is a hint to Android; callback cadence is measured independently.
    @Volatile private var sensorRateRequestedHz = 50
    private var accelCallbackCount = 0L
    private var gyroCallbackCount = 0L
    private var firstSensorEventNanos = 0L
    private var lastSensorEventNanos = 0L
    private var lastAccelNanos = 0L
    private var lastGyroNanos = 0L
    // Diagnostic-only gyro integration; never drives or corrects the ARCore pose.
    private var gyroIntegrationLastTimestampNanos = 0L
    private var gyroIntegratedAngleRad = 0.0
    // Quaternion integrating the three remapped gyro axes between ARCore frames.
    private var gyroIntegratedQuaternion = floatArrayOf(0f, 0f, 0f, 1f)
    private var gyroIntegratedSamples = 0L
    // Short-lived yaw-only inertial estimate while ARCore is temporarily PAUSED.
    @Volatile private var inertialYawActive = false
    private var inertialYawBaselineDegrees = 0.0
    private var inertialYawDeltaDegrees = 0.0
    private var inertialYawIntegratedNanos = 0L
    private var inertialYawGapCount = 0L
    private val inertialYawMaximumNanos = 600_000_000L
    private var gyroAxisComparisonSamples = 0L
    private var gyroAxisErrorAngleSumDeg = 0.0
    private var gyroAxisErrorAngleMaxDeg = 0.0
    private var gyroAxisErrorXSumDeg = 0.0
    private var gyroAxisErrorYSumDeg = 0.0
    private var gyroAxisErrorZSumDeg = 0.0
    private var gyroAxisGapCount = 0L
    private var gyroAxisSkippedCount = 0L
    private var gyroIntegrationGapCount = 0L
    private var gyroComparisonPose: Pose? = null
    private var gyroComparisonSamples = 0L
    private var gyroComparisonArcoreAngleSumDeg = 0.0
    private var gyroComparisonImuAngleSumDeg = 0.0
    private var gyroComparisonAbsoluteErrorSumDeg = 0.0
    private var gyroComparisonMaxAbsoluteErrorDeg = 0.0
    private var gyroComparisonSkippedCount = 0L
    private var stationarySinceNanos = 0L
    private var sensorState = "INCONCLUSIVO"
    private var stationarySuppressedFrames = 0L
    private var stationarySuppressedMeters = 0.0
    private var extremeDeltaCount = 0L
    private var nearLimitRejectedCount = 0L
    private var maxNearLimitRejectedMeters = 0.0
    private var maxAllowedDeltaMeters = 0.0
    // Diagnóstico de continuidade entre a última pose confiável e a primeira pose após cada perda.
    // A referência permanece no mesmo referencial local da sessão ARCore; não altera os filtros.
    private var lastObservedTrackingPose: Pose? = null
    private var lastObservedTrackingFrameTimestampNanos = 0L
    private var pendingRecoveryStartedAtNanos = 0L
    private var pendingRecoveryReferencePose: Pose? = null
    private var pendingRecoveryReferenceTimestampNanos = 0L
    private var pendingRecoverySawTracking = false
    private val recentSpatialRecoveries = ArrayList<String>(20)
    private var spatialRecoveryCoherentCount = 0L
    private var spatialRecoveryJumpCount = 0L
    private var spatialRecoveryNoPoseCount = 0L
    private var spatialRecoveryNoReferenceCount = 0L
    private var spatialRecoveryDurationSumMs = 0.0
    private var spatialRecoveryTranslationSumMeters = 0.0
    private var spatialRecoveryRotationSumDegrees = 0.0
    private var spatialRecoveryMaxTranslationMeters = 0.0
    private var spatialRecoveryMaxRotationDegrees = 0.0
    private var spatialRecoveryMaxDurationMs = 0L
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

    private data class ArProjectile(val position: FloatArray, val velocity: FloatArray, var ageSeconds: Float = 0f, val remote: Boolean = false)
    private val fireRequested = AtomicBoolean(false)
    private val lastCameraPose = AtomicReference<Pose?>(null)
    private val projectiles = ArrayList<ArProjectile>()
    private var projectileProgram = 0
    private var projectilePositionHandle = -1
    private var projectileMvpHandle = -1
    private var projectileColorHandle = -1
    private var projectileVertices: FloatBuffer? = null
    private var projectileVertexCount = 0
    private val projectileViewMatrix = FloatArray(16)
    private val projectileProjectionMatrix = FloatArray(16)
    private val projectileModelMatrix = FloatArray(16)
    private val projectileMvpMatrix = FloatArray(16)
    private var lastProjectileFrameNanos = 0L
    private val projectileShotCount = java.util.concurrent.atomic.AtomicInteger(0)
    private val remoteFireRequested = AtomicBoolean(false)
    private val sharedMarkerPose = AtomicReference<Pose?>(null)
    private val remoteMarkerShots = java.util.concurrent.ConcurrentLinkedQueue<RemoteMarkerShot>()
    @Volatile private var wifiConnected = false
    @Volatile private var wifiStarted = false
    @Volatile private var peerSocket: Socket? = null
    @Volatile private var peerOutput: DataOutputStream? = null
    private var serverSocket: ServerSocket? = null
    private var nsdManager: NsdManager? = null
    private var multicastLock: android.net.wifi.WifiManager.MulticastLock? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private val networkExecutor = Executors.newCachedThreadPool()
    // UUID por sessão evita colisões de ANDROID_ID e elege um único iniciador TCP.
    @Volatile private var localServiceName = ""
    private val connectionAttemptInProgress = AtomicBoolean(false)
    private lateinit var connectionPanel: LinearLayout
    private lateinit var connectionStatus: TextView
    private lateinit var connectionButton: Button
    private lateinit var markerIndicator: TextView
    @Volatile private var markerCurrentlyTracked = false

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
            visibility = android.view.View.GONE
        }
        markerIndicator = TextView(this).apply {
            text = "MARCADOR NÃO DETECTADO"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0xCC8B1E1E.toInt())
            setPadding(dp(14), dp(7), dp(14), dp(7))
            elevation = dp(6).toFloat()
        }
        val root = FrameLayout(this)
        root.addView(glView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        root.addView(markerIndicator, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply {
            topMargin = dp(22)
        })

        // Tela inicial para parear os aparelhos na rede Wi-Fi local.
        val fireButton = Button(this).apply {
            text = "●"
            textSize = 22f
            contentDescription = "Disparar esfera 3D"
            isAllCaps = false
            alpha = 0.65f
            setPadding(dp(8), 0, dp(8), 0)
            minWidth = dp(52)
            minHeight = dp(48)
            setOnClickListener {
                val cameraPose = lastCameraPose.get()
                val markerPose = sharedMarkerPose.get()
                if (cameraPose == null) {
                    Toast.makeText(this@ArCoreDiagnosticActivity, "Aguardando rastreamento ARCore.", Toast.LENGTH_SHORT).show()
                } else if (markerPose == null) {
                    Toast.makeText(this@ArCoreDiagnosticActivity, "Aponte para o marcador para calibrar.", Toast.LENGTH_LONG).show()
                } else {
                    fireRequested.set(true)
                    sendMultiplayerShot(cameraPose, markerPose)
                }
            }
        }
        root.addView(fireButton, FrameLayout.LayoutParams(
            dp(56), dp(52), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply {
            bottomMargin = dp(18)
        })
        connectionPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(28), dp(28), dp(28))
            setBackgroundColor(0xEE101820.toInt())
        }
        val title = TextView(this).apply {
            text = "ENERGY OPS\\nCOMBATE MULTIPLAYER"
            textSize = 25f
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
        }
        connectionStatus = TextView(this).apply {
            text = "Conecte os dois aparelhos à mesma rede Wi-Fi."
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(0xFFE0E8F0.toInt())
            setPadding(0, dp(28), 0, dp(24))
        }
        connectionButton = Button(this).apply {
            text = "PROCURAR JOGADOR"
            setOnClickListener { startWifiMultiplayer() }
        }
        connectionPanel.addView(title, LinearLayout.LayoutParams(-1, -2))
        connectionPanel.addView(connectionStatus, LinearLayout.LayoutParams(-1, -2))
        connectionPanel.addView(connectionButton, LinearLayout.LayoutParams(-1, dp(56)))
        root.addView(connectionPanel, FrameLayout.LayoutParams(-1, -1))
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
        val requiredPermissions = listOf(Manifest.permission.CAMERA).filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (requiredPermissions.isNotEmpty()) {
            requestPermissions(requiredPermissions.toTypedArray(), REQUEST_CAMERA)
            setStatus("PERMISSÃO DE CÂMERA NECESSÁRIA")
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
                // 0.10.26 preserves the 1280x720 camera-load comparison at 30 FPS.
                // Fall back to 1920x1080 only when 1280x720 is unavailable.
                val preferredConfig = supportedConfigs.firstOrNull {
                    it.imageSize.width == 1280 && it.imageSize.height == 720
                } ?: supportedConfigs.firstOrNull {
                    it.imageSize.width == 1920 && it.imageSize.height == 1080
                } ?: supportedConfigs.firstOrNull()
                if (preferredConfig != null) {
                    session.cameraConfig = preferredConfig
                }
                val config = Config(session)
                config.updateMode = Config.UpdateMode.BLOCKING
                // Imagem compartilhada cadastrada com largura física de 6 cm.
                val markerText = assets.open("energy_ops_marker.png.b64").bufferedReader().use { it.readText() }
                val markerBytes = Base64.decode(markerText, Base64.DEFAULT)
                val markerBitmap = BitmapFactory.decodeByteArray(markerBytes, 0, markerBytes.size)
                    ?: throw IllegalStateException("Não foi possível carregar o marcador.")
                val imageDatabase = AugmentedImageDatabase(session)
                imageDatabase.addImage("energy_ops_marker", markerBitmap, 0.06f)
                markerBitmap.recycle()
                config.augmentedImageDatabase = imageDatabase
                // Preserve o foco padrão recomendado pelo ARCore para tracking (geralmente FIXED).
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
                    "CÂMERA image %dx%d · texture %dx%d · FPS %d-%d · foco CONFIGURADO (%s)\\nSELEÇÃO: 1280x720 preferida · fallback 1920x1080 · OPÇÕES 30FPS (%d): %s",
                    image.width, image.height, texture.width, texture.height,
                    fpsRange.lower, fpsRange.upper, config.focusMode.name, supportedConfigs.size, optionsSummary
                )
                arSession = session
            }
            arSession?.resume()
            glView.onResume()
            registerSensors()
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
            val allGranted = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            if (allGranted) onResume()
            else Toast.makeText(this, "Permissões necessárias para câmera e multiplayer.", Toast.LENGTH_LONG).show()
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
        synchronized(sensorLock) {
            gyroComparisonPose = null
            gyroIntegratedAngleRad = 0.0
            gyroIntegratedQuaternion = floatArrayOf(0f, 0f, 0f, 1f)
            gyroIntegratedSamples = 0L
            gyroIntegrationLastTimestampNanos = 0L
        }
        recoveryCandidatePose = null
        recoveryCandidateFrames = 0
        recoveryBaselineDecisionPending = false
        pendingRecoveryStartedAtNanos = 0L
        pendingRecoveryReferencePose = null
        pendingRecoveryReferenceTimestampNanos = 0L
        pendingRecoverySawTracking = false
        lastObservedTrackingPose = null
        lastObservedTrackingFrameTimestampNanos = 0L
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
        // A conexão TCP é independente da câmera: não derrube o multiplayer
        // quando o Android pausa temporariamente a Activity/GLSurfaceView.
        glView.onPause()
        try { arSession?.pause() } catch (_: Exception) {}
        super.onPause()
    }

    // Classifica cada perda pela causa explícita mais frequente ao longo de todos os frames PAUSED.
    // NONE/OUTRA só vencem quando nenhuma causa explícita foi observada.
    private fun finalizeLossEpisode() {
        if (!lossEpisodeOpen) return
        val dominant = activeEpisodeReasonFrames.entries
            .filter { it.key != "NONE" && it.key != "OUTRA" }
            .maxByOrNull { it.value }?.key
            ?: if ((activeEpisodeReasonFrames["NONE"] ?: 0L) > 0L) "NONE"
            else if ((activeEpisodeReasonFrames["OUTRA"] ?: 0L) > 0L) "OUTRA" else "NONE"
        failureEpisodeCounts[dominant] = (failureEpisodeCounts[dominant] ?: 0L) + 1L
        activeEpisodeReasonFrames.keys.forEach { reason ->
            failureEpisodePresenceCounts[reason] = (failureEpisodePresenceCounts[reason] ?: 0L) + 1L
        }
        activeEpisodeReasonFrames.clear()
    }

    private fun finalizeActiveLostDuration(nowNanos: Long) {
        if (lostStartedAtNanos <= 0L) return
        lastLostDurationMs = ((nowNanos - lostStartedAtNanos) / 1_000_000L).coerceAtLeast(0L)
        totalActiveLostDurationMs += lastLostDurationMs
        if (lastLostDurationMs > maxLostDurationMs) maxLostDurationMs = lastLostDurationMs
    }

    private fun registerSensors() {
        val periodUs = 1_000_000 / sensorRateRequestedHz
        accelerometer?.let { sensorManager.registerListener(this, it, periodUs, 0) }
        gyroscope?.let { sensorManager.registerListener(this, it, periodUs, 0) }
    }

    private fun cycleSensorRate() {
        val rates = listOf(50, 30, 20, 15)
        sensorRateRequestedHz = rates[(rates.indexOf(sensorRateRequestedHz) + 1) % rates.size]
        sensorManager.unregisterListener(this)
        synchronized(sensorLock) {
            firstSensorEventNanos = 0L
            lastSensorEventNanos = 0L
            accelCallbackCount = 0L
            gyroCallbackCount = 0L
            lastAccelNanos = 0L
            lastGyroNanos = 0L
            gyroIntegrationLastTimestampNanos = 0L
            gyroIntegratedAngleRad = 0.0
            gyroIntegratedQuaternion = floatArrayOf(0f, 0f, 0f, 1f)
            gyroIntegratedSamples = 0L
        }
        registerSensors()
        Toast.makeText(this, "IMU: solicitados $sensorRateRequestedHz Hz (cadência real será medida)", Toast.LENGTH_SHORT).show()
    }

    private fun sensorRateSummary(): String = synchronized(sensorLock) {
        val elapsedSeconds = if (firstSensorEventNanos > 0L && lastSensorEventNanos > firstSensorEventNanos)
            (lastSensorEventNanos - firstSensorEventNanos) / 1_000_000_000.0 else 0.0
        val accelHz = if (elapsedSeconds > 0.0) (accelCallbackCount - 1L).coerceAtLeast(0L) / elapsedSeconds else 0.0
        val gyroHz = if (elapsedSeconds > 0.0) (gyroCallbackCount - 1L).coerceAtLeast(0L) / elapsedSeconds else 0.0
        String.format(Locale.US, "solicitado %d Hz · callbacks A/G %d/%d · real %.1f/%.1f Hz",
            sensorRateRequestedHz, accelCallbackCount, gyroCallbackCount, accelHz, gyroHz)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val values = event.values
        synchronized(sensorLock) {
            if (firstSensorEventNanos == 0L) firstSensorEventNanos = event.timestamp
            if (event.timestamp > lastSensorEventNanos) lastSensorEventNanos = event.timestamp
            when (event.sensor.type) {
                Sensor.TYPE_ACCELEROMETER -> {
                    accelCallbackCount++
                    val magnitude = kotlin.math.sqrt(
                        values[0] * values[0] + values[1] * values[1] + values[2] * values[2]
                    ).toDouble()
                    accelDeviation = abs(magnitude - 9.80665)
                    lastAccelNanos = event.timestamp
                }
                Sensor.TYPE_GYROSCOPE -> {
                    gyroCallbackCount++
                    gyroMagnitude = kotlin.math.sqrt(
                        values[0] * values[0] + values[1] * values[1] + values[2] * values[2]
                    ).toDouble()
                    val previousGyroTimestamp = gyroIntegrationLastTimestampNanos
                    if (previousGyroTimestamp > 0L && event.timestamp > previousGyroTimestamp) {
                        val dtNanos = event.timestamp - previousGyroTimestamp
                        if (dtNanos <= 50_000_000L) {
                            gyroIntegratedAngleRad += gyroMagnitude * (dtNanos / 1_000_000_000.0)
                            gyroIntegratedSamples++
                        } else {
                            gyroIntegrationGapCount++
                            gyroIntegratedAngleRad = 0.0
                            gyroIntegratedQuaternion = floatArrayOf(0f, 0f, 0f, 1f)
                            gyroIntegratedSamples = 0L
                            gyroAxisGapCount++
                        }
                        val mapped = remapGyroToDisplayAxes(values[0].toDouble(), values[1].toDouble(), values[2].toDouble())
                        if (inertialYawActive) {
                            if (previousGyroTimestamp > 0L && event.timestamp > previousGyroTimestamp && dtNanos <= 50_000_000L) {
                                if (inertialYawIntegratedNanos + dtNanos <= inertialYawMaximumNanos) {
                                    // Display-remapped Y is the yaw axis used by the existing IMU/ARCore comparison.
                                    inertialYawDeltaDegrees += Math.toDegrees(mapped[1] * (dtNanos / 1_000_000_000.0))
                                    inertialYawIntegratedNanos += dtNanos
                                } else inertialYawActive = false
                            } else if (previousGyroTimestamp > 0L && dtNanos > 50_000_000L) {
                                inertialYawGapCount++
                                inertialYawActive = false
                            }
                        }
                        gyroIntegratedQuaternion = integrateQuaternion(
                            gyroIntegratedQuaternion, mapped[0], mapped[1], mapped[2], dtNanos / 1_000_000_000.0
                        )
                    }
                    gyroIntegrationLastTimestampNanos = event.timestamp
                    lastGyroNanos = event.timestamp
                }
            }
            updateSensorStateLocked(event.timestamp)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    // Rotate device-sensor gyro axes into the current display-oriented frame.
    // This mapping is diagnostic and is validated against ARCore on-device.
    private fun remapGyroToDisplayAxes(x: Double, y: Double, z: Double): DoubleArray {
        return when (currentDisplayRotation()) {
            Surface.ROTATION_90 -> doubleArrayOf(y, -x, z)
            Surface.ROTATION_180 -> doubleArrayOf(-x, -y, z)
            Surface.ROTATION_270 -> doubleArrayOf(-y, x, z)
            else -> doubleArrayOf(x, y, z)
        }
    }

    private fun integrateQuaternion(q: FloatArray, wx: Double, wy: Double, wz: Double, dt: Double): FloatArray {
        val speed = kotlin.math.sqrt(wx * wx + wy * wy + wz * wz)
        if (!speed.isFinite() || speed < 1e-9 || dt <= 0.0) return q
        val halfAngle = speed * dt * 0.5
        val scale = kotlin.math.sin(halfAngle) / speed
        val delta = floatArrayOf(
            (wx * scale).toFloat(), (wy * scale).toFloat(), (wz * scale).toFloat(),
            kotlin.math.cos(halfAngle).toFloat()
        )
        return normalizeQuaternion(multiplyQuaternion(q, delta))
    }

    private fun multiplyQuaternion(a: FloatArray, b: FloatArray): FloatArray {
        val ax = a[0]; val ay = a[1]; val az = a[2]; val aw = a[3]
        val bx = b[0]; val by = b[1]; val bz = b[2]; val bw = b[3]
        return floatArrayOf(
            aw * bx + ax * bw + ay * bz - az * by,
            aw * by - ax * bz + ay * bw + az * bx,
            aw * bz + ax * by - ay * bx + az * bw,
            aw * bw - ax * bx - ay * by - az * bz
        )
    }

    private fun normalizeQuaternion(q: FloatArray): FloatArray {
        val norm = kotlin.math.sqrt(q.sumOf { (it * it).toDouble() })
        if (!norm.isFinite() || norm < 1e-9) return floatArrayOf(0f, 0f, 0f, 1f)
        return FloatArray(4) { (q[it] / norm).toFloat() }
    }

    private fun inverseQuaternion(q: FloatArray): FloatArray =
        floatArrayOf(-q[0], -q[1], -q[2], q[3])

    private fun quaternionRotationVectorDegrees(input: FloatArray): DoubleArray {
        var q = normalizeQuaternion(input)
        if (q[3] < 0f) q = FloatArray(4) { -q[it] }
        val w = q[3].toDouble().coerceIn(-1.0, 1.0)
        val angle = 2.0 * acos(w)
        val sinHalf = kotlin.math.sqrt(max(0.0, 1.0 - w * w))
        if (sinHalf < 1e-7 || !angle.isFinite()) return doubleArrayOf(0.0, 0.0, 0.0)
        val factor = Math.toDegrees(angle) / sinHalf
        return doubleArrayOf(q[0] * factor, q[1] * factor, q[2] * factor)
    }

    // Compare full 3-axis gyro-integrated delta quaternion with ARCore's
    // display-oriented camera delta. Diagnostic only: never changes the pose.
    private fun updateGyroArcoreComparison(tracking: TrackingState, pose: Pose) {
        synchronized(sensorLock) {
            if (tracking != TrackingState.TRACKING || !isValidPose(pose)) {
                gyroComparisonPose = null
                gyroIntegratedAngleRad = 0.0
                gyroIntegratedQuaternion = floatArrayOf(0f, 0f, 0f, 1f)
                gyroIntegratedSamples = 0L
                return
            }
            val previous = gyroComparisonPose
            gyroComparisonPose = pose
            if (previous == null) {
                gyroIntegratedAngleRad = 0.0
                gyroIntegratedQuaternion = floatArrayOf(0f, 0f, 0f, 1f)
                gyroIntegratedSamples = 0L
                return
            }
            val imuSamples = gyroIntegratedSamples
            val imuAngleDeg = Math.toDegrees(gyroIntegratedAngleRad)
            val arcoreAngleDeg = rotationDeltaDegrees(previous, pose)
            if (imuSamples > 0L && imuAngleDeg.isFinite() && arcoreAngleDeg.isFinite()) {
                val error = abs(imuAngleDeg - arcoreAngleDeg)
                gyroComparisonSamples++
                gyroComparisonImuAngleSumDeg += imuAngleDeg
                gyroComparisonArcoreAngleSumDeg += arcoreAngleDeg
                gyroComparisonAbsoluteErrorSumDeg += error
                if (error > gyroComparisonMaxAbsoluteErrorDeg) gyroComparisonMaxAbsoluteErrorDeg = error

                val previousQ = previous.rotationQuaternion
                val currentQ = pose.rotationQuaternion
                val arcoreDelta = normalizeQuaternion(multiplyQuaternion(
                    inverseQuaternion(previousQ), currentQ
                ))
                val imuDelta = normalizeQuaternion(gyroIntegratedQuaternion)
                val errorDelta = normalizeQuaternion(multiplyQuaternion(inverseQuaternion(imuDelta), arcoreDelta))
                val errorVector = quaternionRotationVectorDegrees(errorDelta)
                val imuVector = quaternionRotationVectorDegrees(imuDelta)
                val arcoreVector = quaternionRotationVectorDegrees(arcoreDelta)
                val vectorErrorX = abs(arcoreVector[0] - imuVector[0])
                val vectorErrorY = abs(arcoreVector[1] - imuVector[1])
                val vectorErrorZ = abs(arcoreVector[2] - imuVector[2])
                val angularError = kotlin.math.sqrt(errorVector.sumOf { it * it })
                if (angularError.isFinite()) {
                    gyroAxisComparisonSamples++
                    gyroAxisErrorAngleSumDeg += angularError
                    gyroAxisErrorAngleMaxDeg = max(gyroAxisErrorAngleMaxDeg, angularError)
                    gyroAxisErrorXSumDeg += vectorErrorX
                    gyroAxisErrorYSumDeg += vectorErrorY
                    gyroAxisErrorZSumDeg += vectorErrorZ
                } else {
                    gyroAxisSkippedCount++
                }
            } else {
                gyroComparisonSkippedCount++
                gyroAxisSkippedCount++
            }
            gyroIntegratedAngleRad = 0.0
            gyroIntegratedQuaternion = floatArrayOf(0f, 0f, 0f, 1f)
            gyroIntegratedSamples = 0L
        }
    }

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


    private fun updateConnectionUi(message: String, searching: Boolean = false) {
        runOnUiThread {
            if (!isFinishing && ::connectionStatus.isInitialized) {
                connectionStatus.text = message
                connectionButton.text = if (searching) "PROCURANDO NA REDE WI-FI…" else "PROCURAR JOGADOR"
                connectionButton.isEnabled = !searching
            }
        }
    }

    private fun startWifiMultiplayer() {
        if (wifiStarted || wifiConnected) return
        wifiStarted = true
        updateConnectionUi("Ativando descoberta na rede local…", true)
        networkExecutor.execute {
            try {
                val wifi = applicationContext.getSystemService(WIFI_SERVICE) as android.net.wifi.WifiManager
                @Suppress("DEPRECATION")
                val wifiIp = wifi.connectionInfo.ipAddress
                if (wifiIp == 0) throw IllegalStateException("Aparelho sem endereço IPv4 Wi-Fi.")
                val bindAddress = java.net.InetAddress.getByAddress(byteArrayOf(
                    (wifiIp and 0xff).toByte(),
                    (wifiIp shr 8 and 0xff).toByte(),
                    (wifiIp shr 16 and 0xff).toByte(),
                    (wifiIp shr 24 and 0xff).toByte()
                ))
                serverSocket = ServerSocket(0, 50, bindAddress)
                val port = serverSocket!!.localPort
                networkExecutor.execute { acceptWifiPeer() }
                multicastLock = wifi.createMulticastLock("EnergyOpsNsd").apply { setReferenceCounted(false); acquire() }
                nsdManager = getSystemService(NSD_SERVICE) as NsdManager
                val service = NsdServiceInfo().apply {
                    serviceName = "ENERGY-OPS-" + UUID.randomUUID().toString()
                    serviceType = "_energyops._tcp."
                    setPort(port)
                }
                localServiceName = service.serviceName
                registrationListener = object : NsdManager.RegistrationListener {
                    override fun onServiceRegistered(info: NsdServiceInfo) { updateConnectionUi("Este aparelho está visível. Procurando outro jogador na mesma rede…", true) }
                    override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                        updateConnectionUi("Falha ao anunciar na rede Wi-Fi (código $errorCode).")
                        wifiStarted = false
                    }
                    override fun onServiceUnregistered(info: NsdServiceInfo) {}
                    override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
                }
                discoveryListener = object : NsdManager.DiscoveryListener {
                    override fun onDiscoveryStarted(type: String) { updateConnectionUi("Procurando jogador na rede Wi-Fi…", true) }
                    override fun onServiceFound(info: NsdServiceInfo) {
                        if (info.serviceName.startsWith("ENERGY-OPS-") && info.serviceName != service.serviceName) {
                            nsdManager?.resolveService(info, object : NsdManager.ResolveListener {
                                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                                override fun onServiceResolved(remote: NsdServiceInfo) {
                                    // UUIDs de sessão distintos garantem desempate determinístico.
                                    if (remote.serviceName.startsWith("ENERGY-OPS-") &&
                                        localServiceName.isNotBlank() &&
                                        localServiceName < remote.serviceName &&
                                        remote.host != null && !wifiConnected
                                    ) {
                                        updateConnectionUi("Jogador encontrado. Conectando…", true)
                                        connectWifiPeer(remote)
                                    } else if (!wifiConnected) {
                                        updateConnectionUi("Aparelho encontrado. Aguardando conexão…", true)
                                    }
                                }
                            })
                        }
                    }
                    override fun onServiceLost(info: NsdServiceInfo) {}
                    override fun onDiscoveryStopped(type: String) {}
                    override fun onStartDiscoveryFailed(type: String, errorCode: Int) {
                        updateConnectionUi("Falha ao procurar na rede Wi-Fi (código $errorCode).")
                        wifiStarted = false
                    }
                    override fun onStopDiscoveryFailed(type: String, errorCode: Int) {}
                }
                nsdManager?.registerService(service, NsdManager.PROTOCOL_DNS_SD, registrationListener)
                nsdManager?.discoverServices("_energyops._tcp.", NsdManager.PROTOCOL_DNS_SD, discoveryListener)
            } catch (e: Exception) {
                wifiStarted = false
                updateConnectionUi("Erro na rede local: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    private fun acceptWifiPeer() {
        // Keep the listener alive while waiting for the peer.
        while (wifiStarted && !wifiConnected) {
            try {
                val listener = serverSocket ?: return
                val socket = listener.accept()
                if (wifiConnected) {
                    try { socket.close() } catch (_: Exception) {}
                } else {
                    establishWifiPeer(socket)
                }
            } catch (e: Exception) {
                if (wifiStarted && serverSocket?.isClosed != true) {
                    updateConnectionUi("Falha ao aguardar jogador: ${e.message ?: e.javaClass.simpleName}")
                }
                return
            }
        }
    }

    private fun connectWifiPeer(info: NsdServiceInfo) {
        if (!connectionAttemptInProgress.compareAndSet(false, true)) return
        networkExecutor.execute {
            var lastError = "Conexão não estabelecida"
            try {
                // Repete a conexão caso o serviço NSD apareça antes do listener TCP.
                for (attempt in 1..4) {
                    if (!wifiStarted || wifiConnected) break
                    try {
                        val socket = Socket()
                        socket.tcpNoDelay = true
                        socket.keepAlive = true
                        socket.connect(java.net.InetSocketAddress(info.host, info.port), 5000)
                        establishWifiPeer(socket)
                        if (wifiConnected) return@execute
                    } catch (e: Exception) {
                        lastError = e.message ?: e.javaClass.simpleName
                        if (attempt < 4) Thread.sleep(700)
                    }
                }
                if (!wifiConnected) {
                    updateConnectionUi("Não foi possível conectar por TCP: $lastError. A busca continua; tente novamente.")
                }
            } finally {
                connectionAttemptInProgress.set(false)
            }
        }
    }

    @Synchronized
    private fun establishWifiPeer(socket: Socket) {
        if (wifiConnected) { try { socket.close() } catch (_: Exception) {}; return }
        try {
            socket.tcpNoDelay = true
            socket.keepAlive = true
            peerSocket = socket
            peerOutput = DataOutputStream(socket.getOutputStream())
            wifiConnected = true
        } catch (_: Exception) {
            try { socket.close() } catch (_: Exception) {}
            wifiConnected = false
            updateConnectionUi("Falha ao abrir canal de jogo. Tente novamente.")
            return
        }
        updateConnectionUi("JOGADOR CONECTADO! Entrando no combate…")
        runOnUiThread {
            connectionPanel.visibility = android.view.View.GONE
            Toast.makeText(this, "MULTIPLAYER WI-FI CONECTADO", Toast.LENGTH_LONG).show()
        }
        networkExecutor.execute {
            var disconnectReason = "O outro aparelho encerrou a conexão."
            try {
                val input = DataInputStream(socket.getInputStream())
                while (!socket.isClosed) {
                    val packet = input.readUTF()
                    when {
                        packet == "FIRE" -> remoteFireRequested.set(true)
                        packet == "PING" -> synchronized(socket) {
                            if (peerSocket === socket && !socket.isClosed) {
                                peerOutput?.writeUTF("PONG")
                                peerOutput?.flush()
                            }
                        }
                        packet == "PONG" -> Unit
                        packet.startsWith("SHOT|") -> {
                            val values = packet.split('|')
                            if (values.size == 7) {
                                val numbers = values.drop(1).mapNotNull { it.toFloatOrNull() }
                                if (numbers.size == 6 && numbers.all { it.isFinite() }) {
                                    // Snapshot da transformação local no instante em que o pacote chega.
                                    // A animação não deve reaplicar uma pose de marcador que muda a cada frame.
                                    val receiverMarkerPose = sharedMarkerPose.get()
                                    if (receiverMarkerPose != null) {
                                        val markerOrigin = floatArrayOf(numbers[0], numbers[1], numbers[2])
                                        val markerDirection = floatArrayOf(numbers[3], numbers[4], numbers[5])
                                        val localOrigin = receiverMarkerPose.transformPoint(markerOrigin)
                                        val localDirection = receiverMarkerPose.rotateVector(markerDirection)
                                        remoteMarkerShots.offer(RemoteMarkerShot(localOrigin, localDirection))
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (_: java.io.EOFException) {
                disconnectReason = "O outro aparelho fechou o canal de jogo."
            } catch (e: Exception) {
                disconnectReason = "Falha no canal Wi-Fi: " + (e.message ?: e.javaClass.simpleName)
            } finally {
                val ownsCurrentConnection = synchronized(this) {
                    if (peerSocket === socket) {
                        wifiConnected = false
                        peerSocket = null
                        peerOutput = null
                        true
                    } else false
                }
                try { socket.close() } catch (_: Exception) {}
                if (ownsCurrentConnection) {
                    runOnUiThread {
                        if (!isFinishing) {
                            connectionPanel.visibility = android.view.View.VISIBLE
                            updateConnectionUi(disconnectReason + " Toque para procurar novamente.")
                            wifiStarted = false
                        }
                    }
                }
            }
        }
    }

    private fun sendMultiplayerShot(cameraPose: Pose, markerPose: Pose) {
        // Converte origem e direção do tiro do mundo local para o referencial comum do marcador.
        val worldOrigin = cameraPose.transformPoint(floatArrayOf(0f, 0f, -0.08f))
        val worldDirection = cameraPose.rotateVector(floatArrayOf(0f, 0f, -1f))
        val markerFromWorld = markerPose.inverse()
        val markerOrigin = markerFromWorld.transformPoint(worldOrigin)
        val markerDirection = markerFromWorld.rotateVector(worldDirection)
        val socket = peerSocket ?: return
        if (!wifiConnected || socket.isClosed) return
        val packet = String.format(
            Locale.US, "SHOT|%.5f|%.5f|%.5f|%.6f|%.6f|%.6f",
            markerOrigin[0], markerOrigin[1], markerOrigin[2],
            markerDirection[0], markerDirection[1], markerDirection[2]
        )
        try {
            networkExecutor.execute {
                synchronized(socket) {
                    try {
                        if (peerSocket === socket && wifiConnected && !socket.isClosed) {
                            val output = peerOutput ?: return@execute
                            output.writeUTF(packet)
                            output.flush()
                        }
                    } catch (e: Exception) {
                        val reason = e.message ?: e.javaClass.simpleName
                        runOnUiThread {
                            if (!isFinishing) Toast.makeText(this, "Falha ao enviar tiro: $reason", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {}
    }
    private fun stopWifiMultiplayer() {
        wifiStarted = false
        wifiConnected = false
        try { discoveryListener?.let { nsdManager?.stopServiceDiscovery(it) } } catch (_: Exception) {}
        try { registrationListener?.let { nsdManager?.unregisterService(it) } } catch (_: Exception) {}
        try { peerSocket?.close() } catch (_: Exception) {}
        try { serverSocket?.close() } catch (_: Exception) {}
        try { multicastLock?.release() } catch (_: Exception) {}
    }

    override fun onDestroy() {
        stopWifiMultiplayer()
        networkExecutor.shutdownNow()
        try { arSession?.close() } catch (_: Exception) {}
        arSession = null
        super.onDestroy()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        cameraTextureId = createExternalTexture()
        cameraProgram = createCameraProgram()
        createProjectileRenderer()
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
            if (camera.trackingState == TrackingState.TRACKING) lastCameraPose.set(camera.pose)
            else lastCameraPose.set(null)
            // Atualiza a pose e informa se o marcador está sendo rastreado neste momento.
            for (image in frame.getUpdatedTrackables(AugmentedImage::class.java)) {
                if (image.name == "energy_ops_marker" && image.trackingState == TrackingState.TRACKING) {
                    sharedMarkerPose.set(image.centerPose)
                }
            }
            val markerTrackedNow = session.getAllTrackables(AugmentedImage::class.java).any {
                it.name == "energy_ops_marker" && it.trackingState == TrackingState.TRACKING
            }
            if (markerTrackedNow != markerCurrentlyTracked) {
                markerCurrentlyTracked = markerTrackedNow
                runOnUiThread {
                    if (!isFinishing) {
                        markerIndicator.text = if (markerTrackedNow) "✓ MARCADOR RECONHECIDO" else "MARCADOR NÃO DETECTADO"
                        markerIndicator.setBackgroundColor(
                            if (markerTrackedNow) 0xCC176B38.toInt() else 0xCC8B1E1E.toInt()
                        )
                    }
                }
            }
            drawProjectiles(camera)
            val cameraFrameTimestamp = frame.timestamp

            // LATEST_CAMERA_IMAGE/BLOCKING can return the most recent Frame again
            // when no new camera image is available. Count and diagnose each
            // camera timestamp only once, not every GLSurfaceView render callback.
            if (cameraFrameTimestamp <= 0L || cameraFrameTimestamp == lastFrameNanos) return

            lastFrameNanos = cameraFrameTimestamp
            sampleCameraMetadata(frame, camera.trackingState)
            if (lastCameraIntervalTimestampNanos > 0L && cameraFrameTimestamp > lastCameraIntervalTimestampNanos) {
                val intervalMs = (cameraFrameTimestamp - lastCameraIntervalTimestampNanos) / 1_000_000.0
                cameraIntervalSumMs += intervalMs
                cameraIntervalCount++
                if (intervalMs > cameraIntervalMaxMs) cameraIntervalMaxMs = intervalMs
                if (intervalMs > 50.0) cameraIntervalsOver50Ms++
                if (intervalMs > 100.0) cameraIntervalsOver100Ms++
            }
            lastCameraIntervalTimestampNanos = cameraFrameTimestamp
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
            val message = buildDiagnostics(camera, cameraFrameTimestamp, frame, refreshDiagnosticsText)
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

    private fun recordFrameGyroSample(tracking: TrackingState) {
        val gyro = sensorSnapshot(android.os.SystemClock.elapsedRealtimeNanos()).third
        if (!gyro.isFinite()) return
        frameGyroSampleCount++
        frameGyroSum += gyro
        if (gyro > frameGyroMax) frameGyroMax = gyro
        if (tracking == TrackingState.TRACKING) {
            trackingGyroSampleCount++
            trackingGyroSum += gyro
            if (gyro > trackingGyroMax) trackingGyroMax = gyro
        } else {
            pausedGyroSampleCount++
            pausedGyroSum += gyro
            if (gyro > pausedGyroMax) pausedGyroMax = gyro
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
        updateFeaturePointCloud(frame, tracking, trackingNameChanged = tracking.name != previousTrackingState)
        recordFrameGyroSample(tracking)
        updateGyroArcoreComparison(tracking, camera.displayOrientedPose)
        val trackingName = tracking.toString()
        val priorTrackingName = previousTrackingState
        val frameNowNanos = android.os.SystemClock.elapsedRealtimeNanos()
        updateTrackingRunMetrics(tracking, frameNowNanos)
        val trackingStateChanged = trackingName != previousTrackingState
        if (trackingStateChanged) {
            trackingTransitionCount++
            lastTrackingTransition = "$previousTrackingState->$trackingName"
            previousTrackingState = trackingName
            val elapsedFromStart = if (firstFrameAtNanos > 0L)
                (android.os.SystemClock.elapsedRealtimeNanos() - firstFrameAtNanos).coerceAtLeast(0L) / 1_000_000_000.0
                else 0.0
            recentStateTransitions.add(String.format(
                Locale.US, "+%.1fs %s", elapsedFromStart, lastTrackingTransition
            ))
            if (recentStateTransitions.size > 20) recentStateTransitions.removeAt(0)
        }
        if (priorTrackingName == TrackingState.TRACKING.toString() &&
            tracking != TrackingState.TRACKING
        ) {
            if (pendingRecoveryStartedAtNanos > 0L && pendingRecoverySawTracking) {
                recordSpatialRecoveryWithoutPose(frameNowNanos, "SEM_POSE_VÁLIDA")
            }
            pendingRecoveryStartedAtNanos = frameNowNanos
            pendingRecoveryReferencePose = lastObservedTrackingPose
            pendingRecoveryReferenceTimestampNanos = lastObservedTrackingFrameTimestampNanos
            pendingRecoverySawTracking = false
        } else if (priorTrackingName != TrackingState.TRACKING.toString() &&
            tracking == TrackingState.TRACKING && pendingRecoveryStartedAtNanos > 0L
        ) {
            pendingRecoverySawTracking = true
        }
        val pose = camera.pose
        val t = pose.translation
        val q = pose.rotationQuaternion

        if (tracking == TrackingState.TRACKING) {
            trackingFrames++
            trackingFramesInWindow++
            if (lostStartedAtNanos > 0L) {
                finalizeActiveLostDuration(android.os.SystemClock.elapsedRealtimeNanos())
                lostStartedAtNanos = 0L
            }
            currentLostStreak = 0L
            synchronized(sensorLock) { inertialYawActive = false }
            lastTrackingAt = now
            activeFailureReason = "NONE"
            if (lossEpisodeOpen) finalizeLossEpisode()
            lossEpisodeOpen = false

            if (!isValidPose(pose)) {
                invalidPoseCount++
                lastDeltaMeters = 0.0
                lastDeltaDegrees = 0.0
                lastPoseEvent = "POSE INVALIDA · REFERÊNCIA PRESERVADA"
                recoveryCandidatePose = null
                recoveryCandidateFrames = 0
            } else {
                if (pendingRecoveryStartedAtNanos > 0L) {
                    recordSpatialRecoveryPose(pose, frameNowNanos, frameTimestampNanos)
                }
                // Snapshot every valid raw TRACKING pose, even if the movement filter rejects it.
                // This prevents a stale accepted pose from being mistaken for the immediate pre-loss reference.
                lastObservedTrackingPose = pose
                lastObservedTrackingFrameTimestampNanos = frameTimestampNanos
                val old = previousPose
                if (old == null) {
                    val recoveryCandidate = recoveryCandidatePose
                    if (recoveryCandidate != null) {
                        val recoveryImu = sensorSnapshot(android.os.SystemClock.elapsedRealtimeNanos())
                        val rotatingRecovery = recoveryImu.first == "MOVIMENTO" &&
                            recoveryImu.third.isFinite() && recoveryImu.third >= rotationRecoveryGyroThreshold
                        val positionTolerance = if (rotatingRecovery) rotationRecoveryPositionToleranceMeters else recoveryPositionToleranceMeters
                        val angleTolerance = if (rotatingRecovery) rotationRecoveryAngleToleranceDegrees else recoveryRotationToleranceDegrees
                        if (horizontalDistanceBetween(recoveryCandidate, pose) <= positionTolerance &&
                            yawDeltaDegrees(recoveryCandidate, pose) <= angleTolerance
                        ) recoveryCandidateFrames++ else {
                            recoveryCandidatePose = pose
                            recoveryCandidateFrames = 1
                        }
                        if (recoveryCandidateFrames >= recoveryStableFramesRequired) {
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
                            recoveryBaselineDecisionPending = false
                            lastPoseEvent = "RELOCALIZAÇÃO ESTÁVEL APÓS SALTO"
                        } else {
                            lastPoseEvent = "RECUPERAÇÃO APÓS SALTO · ESTABILIZANDO ${recoveryCandidateFrames}/$recoveryStableFramesRequired"
                        }
                    } else if (recoveryBaselineDecisionPending && !recoveryBaselineCoherent) {
                        recoveryCandidatePose = pose
                        recoveryCandidateFrames = 1
                        lastPoseEvent = String.format(Locale.US,
                            "SALTO NA RECUPERAÇÃO %.3fm/%.1f° · ESTABILIZANDO 1/%d",
                            recoveryBaselineTranslationMeters, recoveryBaselineRotationDegrees, recoveryStableFramesRequired)
                    } else {
                        previousPose = pose
                        lastTrustedPose = pose
                        trackingSegmentCount++
                        lastTrackingFrameNanos = frameTimestampNanos
                        lastDeltaMeters = 0.0
                        lastDeltaDegrees = 0.0
                        acceptedPoseFramesInWindow++
                        acceptedPoseFramesTotal++
                        lastPoseEvent = if (recoveryBaselineDecisionPending) "BASELINE RECUPERADA · CONTINUIDADE COERENTE" else "NOVA BASELINE TRACKING"
                        recoveryBaselineDecisionPending = false
                    }
                } else {
                    val delta = horizontalDistanceBetween(old, pose)
                    lastDeltaMeters = delta
                    if (delta.isFinite() && delta > maxObservedDeltaMeters) maxObservedDeltaMeters = delta
                    lastDeltaDegrees = yawDeltaDegrees(old, pose)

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
                            horizontalDistanceBetween(candidate, pose) <= positionTolerance &&
                            yawDeltaDegrees(candidate, pose) <= angleTolerance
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
            if (!lossEpisodeOpen) {
                activeEpisodeReasonFrames.clear()
                val episodeSensorState = sensorSnapshot(android.os.SystemClock.elapsedRealtimeNanos()).first
                val episodeKey = if (lossEpisodeSensorCounts.containsKey(episodeSensorState)) episodeSensorState else "INCONCLUSIVO"
                lossEpisodeSensorCounts[episodeKey] = (lossEpisodeSensorCounts[episodeKey] ?: 0L) + 1L
                lossEpisodeOpen = true
            }
            if (tracking == TrackingState.PAUSED) {
                activeEpisodeReasonFrames[reasonKey] = (activeEpisodeReasonFrames[reasonKey] ?: 0L) + 1L
            }
            if (lostStartedAtNanos == 0L) {
                lostStartedAtNanos = android.os.SystemClock.elapsedRealtimeNanos()
                synchronized(sensorLock) {
                    val reference = lastObservedTrackingPose
                    inertialYawBaselineDegrees = if (reference != null && isValidPose(reference)) yawDegrees(reference) else 0.0
                    inertialYawDeltaDegrees = 0.0
                    inertialYawIntegratedNanos = 0L
                    inertialYawGapCount = 0L
                    inertialYawActive = reference != null && isValidPose(reference)
                }
            }
            activeFailureReason = reasonKey
            if (previousPose != null) {
                trackingInterruptionCount++
                // Never combine movement measured before and after an ARCore tracking interruption.
                trustedNetX = 0.0
                trustedNetY = 0.0
                trustedNetZ = 0.0
                filteredPathMeters = 0.0
                lastPoseEvent = "TRACKING INTERROMPIDO · MÉTRICAS DO SEGMENTO ZERADAS"
            }
            previousPose = null
            recoveryCandidatePose = null
            recoveryCandidateFrames = 0
            lastTrackingFrameNanos = 0L
            lastDeltaMeters = 0.0
            lastDeltaDegrees = 0.0
            lastPoseEvent = "SEM TRACKING · AGUARDANDO NOVA BASELINE"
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
        // Inclui a perda ainda aberta no retrato diagnóstico, sem fechar/mutar o episódio.
        val episodeCountsForReport = failureEpisodeCounts.toMutableMap()
        if (lossEpisodeOpen && activeEpisodeReasonFrames.isNotEmpty()) {
            val activeDominant = activeEpisodeReasonFrames.entries
                .filter { it.key != "NONE" && it.key != "OUTRA" }
                .maxByOrNull { it.value }?.key
                ?: if ((activeEpisodeReasonFrames["NONE"] ?: 0L) > 0L) "NONE" else "OUTRA"
            episodeCountsForReport[activeDominant] = (episodeCountsForReport[activeDominant] ?: 0L) + 1L
        }
        val presenceCountsForReport = failureEpisodePresenceCounts.toMutableMap()
        if (lossEpisodeOpen) {
            activeEpisodeReasonFrames.keys.forEach { reason ->
                presenceCountsForReport[reason] = (presenceCountsForReport[reason] ?: 0L) + 1L
            }
        }
        val failurePresenceSummary = presenceCountsForReport.entries.joinToString(" · ") { "${it.key}:${it.value}" }
        val failureSummary = episodeCountsForReport.entries.joinToString(" · ") { "${it.key}:${it.value}" }
        val dominantExplicitFailure = episodeCountsForReport.entries
            .filter { it.key != "NONE" && it.key != "OUTRA" }
            .maxByOrNull { it.value }?.takeIf { it.value > 0L }?.key
        val dominantFailure = dominantExplicitFailure ?: if ((episodeCountsForReport["NONE"] ?: 0L) > 0L)
            "NONE · ARCORE SEM CAUSA EXPLÍCITA" else if ((episodeCountsForReport["OUTRA"] ?: 0L) > 0L)
            "OUTRA · CAUSA NÃO MAPEADA" else "SEM DADOS"
        val failureFrameSummary = failureFrameCounts.entries.joinToString(" · ") { "${it.key}:${it.value}" }
        val pausedImuSummary = pausedImuFrameCounts.entries.joinToString(" · ") { "${it.key}:${it.value}" }
        val lossEpisodeSensorSummary = lossEpisodeSensorCounts.entries.joinToString(" · ") { "${it.key}:${it.value}" }
        val totalLossEpisodes = lossEpisodeSensorCounts.values.sum()
        val sensor = sensorSnapshot(android.os.SystemClock.elapsedRealtimeNanos())
        val inertialYawSummary = synchronized(sensorLock) {
            if (tracking == TrackingState.TRACKING) "DESATIVADA · POSE ARCORE DISPONÍVEL"
            else if (inertialYawActive) String.format(Locale.US, "YAW ESTIMADO %.1f° · janela %.0f/600ms · posição congelada",
                inertialYawBaselineDegrees + inertialYawDeltaDegrees, inertialYawIntegratedNanos / 1_000_000.0)
            else if (lostStartedAtNanos > 0L) String.format(Locale.US, "EXPIRADA · yaw final %.1f° · gaps %d · posição congelada",
                inertialYawBaselineDegrees + inertialYawDeltaDegrees, inertialYawGapCount)
            else "AGUARDANDO PERDA DE TRACKING"
        }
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
            "ENERGY OPS · ARCORE 0.10.38\\n" +
                "ESTADO: %s\\n" +
                "FRAMES: %d · FPS CAM: %.1f\\n" +
                "FPS TRACK: %.1f · FPS ACEITA: %.1f\\n" +
                "IMU CADÊNCIA: %s\\n" +
                "ARCORE: session.update em cada frame; filtro local usa XZ + yaw, ignora Y/pitch/roll\\n" +
                "CONTINUIDADE IMU: %s\\n" +
                "MÉDIA TOTAL CAM/TRACK/ACEITA: %.1f/%.1f/%.1f FPS\\n" +
                "TRACK CONT.: atual %d ms · máx. %d ms · sessões %d\\n" +
                "PAUSA ARCORE: atual %d ms · máx. %d ms · episódios %d\\n" +
                "PAUSAS ms: <=100:%d · 101-300:%d · 301-1000:%d · >1000:%d\\n" +
                "PAUSA/FRAMES (1 · 2-3 · 4-10 · >10): %s · média %.2f · máx. %d\\n" +
                "TRACK/FRAMES (1 · 2-3 · 4-10 · >10): %s · média %.2f · máx. %d\\n" +
                "TRANSIÇÕES RECENTES (máx. 20): %s\\n" +
                "TEMPO ACUM. TRACK/PAUSA: %d/%d s\\n" +
                "BRUTA(m)\\nX: %s   Y: %s   Z: %s\\n" +
                "ACEITA(m)\\nX: %s   Y: %s   Z: %s\\n" +
                "QUATERNION\\nX: %s   Y: %s   Z: %s   W: %s\\n" +
                "DELTA HORIZONTAL/YAW: %.3f m · %.2f°\\n" +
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
                "FALHA/EP (CAUSA PREDOMINANTE): %s\\n" +
                "EP/CAUSA (PRESENÇA, PODE SOMAR MAIS QUE EP): %s\\n" +
                "FALHA/FR (QUADROS): %s\\n" +
                "PAUSED/IMU: %s\\n" +
                "EP PERDA: %d\\n" +
                "EP/IMU: %s\\n" +
                "CAUSA EXPLÍCITA PREDOMINANTE/EP: %s\\n" +
                "%s\\n" +
                "PONTOS VISUAIS (POINT CLOUD): último %d · estado %s · idade %d ms\\n" +
                "TRACKING: %d amostras · média %.1f pts · confiança %s | PAUSED: %d amostras · média %.1f pts · confiança %s · indisponíveis %d\\n" +
                "IMU: %s · |a|-g: %s m/s² · gyro: %s rad/s · idade: %d ms\\n" +
                "GIRO IMU x ARCORE: amostras %d · IMU média %.1f° · ARCore média %.1f° · erro médio %.1f° · máx. %.1f° · gaps %d · ignoradas %d\\n" +
                "ORIENTAÇÃO 3 EIXOS (DIAGNÓSTICO, NÃO FILTRA): amostras %d · erro angular médio/máx %.1f°/%.1f° · erro XYZ médio %.1f°/%.1f°/%.1f° · gaps %d · ignoradas %d\\n" +
                "META CÂMERA (GERAL/TRACK/PAUSED): %s | %s | %s\\n" +
                "IMAGEM: Laplaciano σ² %s (indicador de nitidez, não blur definitivo)\\n" +
                "CADÊNCIA CÂMERA: intervalo médio %s ms · máx. %s ms · >50ms:%d · >100ms:%d\\n" +
                "GIRO POR FRAME: média/máx %s/%s rad/s · TRACKING %s/%s · PAUSED %s/%s\\n" +
                "LUZ CÂMERA Y: média %s · min/max %d/%d · escuros %s%% · contraste σ %s · gradiente %s · amostras %d · indisponíveis %d\\n" +
                "DERIVA: %d frames · %.3f m · DELTAS EXTREMOS: %d\\n" +
                "PERTO LIMITE: %d · MAIOR: %.3f m · LIMITE MÁX.: %.3f m\\n" +
                "RECUP ESPACIAL: coerentes %d · saltos %d · sem pose %d · sem referência %d\\n" +
                "RECUP MÉDIAS HORIZONTAL/YAW: pausa %.0f ms · delta %.3f m · rotação %.1f° · máximos %.3f m/%.1f°/%d ms\\n" +
                "RECUP PENDENTE: %d ms · referência %s\\n" +
                "RECUP RECENTES (máx. 20): %s\\n\\n" +
                "MÉDIA TOTAL desde início · pausas excluem app em segundo plano.\\n" +
                "TESTE: parado 30s; depois caminhe lentamente e gire 360° sem marcador.\\n" +
                "Câmera processada localmente.",
            trackingText, frameCount, measuredCameraFps,
            measuredTrackingFps, measuredAcceptedPoseFps,
            sensorRateSummary(), inertialYawSummary,
            cumulativeCameraFps(), cumulativeTrackingFps(), cumulativeAcceptedPoseFps(),
            currentTrackingRunMs, maxTrackingRunMs, trackingRunCount,
            currentPausedRunMs, maxPausedRunMs, pausedRunCount,
            pausedUnder100Ms, paused100To300Ms, paused300To1000Ms, pausedOver1000Ms,
            pausedRunFrameBuckets.entries.joinToString(" · ") { "${it.key}:${it.value}" },
            if (pausedRunCount > 0) pausedRunFramesTotal.toDouble() / pausedRunCount else 0.0,
            pausedRunFramesMax,
            trackingRunFrameBuckets.entries.joinToString(" · ") { "${it.key}:${it.value}" },
            if (trackingRunCount > 0) trackingRunFramesTotal.toDouble() / trackingRunCount else 0.0,
            trackingRunFramesMax,
            recentStateTransitions.joinToString(" | ").ifBlank { "N/D" },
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
            failureSummary, failurePresenceSummary, failureFrameSummary, pausedImuSummary, totalLossEpisodes, lossEpisodeSensorSummary, dominantFailure, cameraConfigSummary,
            featurePointCount, lastFeaturePointTrackingState,
            if (featurePointSampleAtNanos > 0L) ((android.os.SystemClock.elapsedRealtimeNanos() - featurePointSampleAtNanos) / 1_000_000L).coerceAtLeast(0L) else -1L,
            featurePointTrackingSampleCount,
            if (featurePointTrackingSampleCount > 0) featurePointTrackingTotal.toDouble() / featurePointTrackingSampleCount else 0.0,
            if (featurePointTrackingConfidenceCount > 0) String.format(Locale.US, "%.2f", featurePointTrackingConfidenceSum / featurePointTrackingConfidenceCount) else "N/D",
            featurePointPausedSampleCount,
            if (featurePointPausedSampleCount > 0) featurePointPausedTotal.toDouble() / featurePointPausedSampleCount else 0.0,
            if (featurePointPausedConfidenceCount > 0) String.format(Locale.US, "%.2f", featurePointPausedConfidenceSum / featurePointPausedConfidenceCount) else "N/D",
            featurePointUnavailableCount,
            sensor.first, accelText, gyroText, sensorAgeMs,
            gyroComparisonSamples,
            if (gyroComparisonSamples > 0) gyroComparisonImuAngleSumDeg / gyroComparisonSamples else 0.0,
            if (gyroComparisonSamples > 0) gyroComparisonArcoreAngleSumDeg / gyroComparisonSamples else 0.0,
            if (gyroComparisonSamples > 0) gyroComparisonAbsoluteErrorSumDeg / gyroComparisonSamples else 0.0,
            gyroComparisonMaxAbsoluteErrorDeg,
            gyroIntegrationGapCount,
            gyroComparisonSkippedCount,
            gyroAxisComparisonSamples,
            if (gyroAxisComparisonSamples > 0) gyroAxisErrorAngleSumDeg / gyroAxisComparisonSamples else 0.0,
            gyroAxisErrorAngleMaxDeg,
            if (gyroAxisComparisonSamples > 0) gyroAxisErrorXSumDeg / gyroAxisComparisonSamples else 0.0,
            if (gyroAxisComparisonSamples > 0) gyroAxisErrorYSumDeg / gyroAxisComparisonSamples else 0.0,
            if (gyroAxisComparisonSamples > 0) gyroAxisErrorZSumDeg / gyroAxisComparisonSamples else 0.0,
            gyroAxisGapCount,
            gyroAxisSkippedCount,
            cameraMetadataAll.summary(), cameraMetadataTracking.summary(), cameraMetadataPaused.summary(),
            if (cameraLaplacianVariance.isFinite()) String.format(Locale.US, "%.1f", cameraLaplacianVariance) else "N/D",
            if (cameraIntervalCount > 0) String.format(Locale.US, "%.1f", cameraIntervalSumMs / cameraIntervalCount) else "N/D",
            if (cameraIntervalCount > 0) String.format(Locale.US, "%.1f", cameraIntervalMaxMs) else "N/D",
            cameraIntervalsOver50Ms, cameraIntervalsOver100Ms,
            if (frameGyroSampleCount > 0) String.format(Locale.US, "%.3f", frameGyroSum / frameGyroSampleCount) else "N/D",
            if (frameGyroSampleCount > 0) String.format(Locale.US, "%.3f", frameGyroMax) else "N/D",
            if (trackingGyroSampleCount > 0) String.format(Locale.US, "%.3f", trackingGyroSum / trackingGyroSampleCount) else "N/D",
            if (trackingGyroSampleCount > 0) String.format(Locale.US, "%.3f", trackingGyroMax) else "N/D",
            if (pausedGyroSampleCount > 0) String.format(Locale.US, "%.3f", pausedGyroSum / pausedGyroSampleCount) else "N/D",
            if (pausedGyroSampleCount > 0) String.format(Locale.US, "%.3f", pausedGyroMax) else "N/D",
            if (cameraLumaMean.isFinite()) String.format(Locale.US, "%.1f", cameraLumaMean) else "N/D",
            cameraLumaMin, cameraLumaMax,
            if (cameraDarkPixelPercent.isFinite()) String.format(Locale.US, "%.1f", cameraDarkPixelPercent) else "N/D",
            if (cameraLumaStdDev.isFinite()) String.format(Locale.US, "%.1f", cameraLumaStdDev) else "N/D",
            if (cameraLumaGradientMean.isFinite()) String.format(Locale.US, "%.1f", cameraLumaGradientMean) else "N/D",
            cameraLumaSampleCount, cameraLumaUnavailableCount,
            stationarySuppressedFrames, stationarySuppressedMeters, extremeDeltaCount,
            nearLimitRejectedCount, maxNearLimitRejectedMeters, maxAllowedDeltaMeters,
            spatialRecoveryCoherentCount, spatialRecoveryJumpCount,
            spatialRecoveryNoPoseCount, spatialRecoveryNoReferenceCount,
            if (spatialRecoveryCoherentCount + spatialRecoveryJumpCount > 0)
                spatialRecoveryDurationSumMs / (spatialRecoveryCoherentCount + spatialRecoveryJumpCount) else 0.0,
            if (spatialRecoveryCoherentCount + spatialRecoveryJumpCount > 0)
                spatialRecoveryTranslationSumMeters / (spatialRecoveryCoherentCount + spatialRecoveryJumpCount) else 0.0,
            if (spatialRecoveryCoherentCount + spatialRecoveryJumpCount > 0)
                spatialRecoveryRotationSumDegrees / (spatialRecoveryCoherentCount + spatialRecoveryJumpCount) else 0.0,
            spatialRecoveryMaxTranslationMeters, spatialRecoveryMaxRotationDegrees, spatialRecoveryMaxDurationMs,
            if (pendingRecoveryStartedAtNanos > 0L)
                ((android.os.SystemClock.elapsedRealtimeNanos() - pendingRecoveryStartedAtNanos) / 1_000_000L).coerceAtLeast(0L) else 0L,
            if (pendingRecoveryStartedAtNanos > 0L)
                if (pendingRecoveryReferencePose != null) "SIM" else "NÃO" else "NÃO",
            recentSpatialRecoveries.joinToString(" | ").ifBlank { "N/D" }
        )
    }

    private fun recordSpatialRecoveryPose(pose: Pose, nowNanos: Long, frameTimestampNanos: Long) {
        val startedAt = pendingRecoveryStartedAtNanos
        if (startedAt <= 0L) return
        val durationMs = ((nowNanos - startedAt) / 1_000_000L).coerceAtLeast(0L)
        val reference = pendingRecoveryReferencePose
        val referenceAgeMs = if (pendingRecoveryReferenceTimestampNanos > 0L && frameTimestampNanos > pendingRecoveryReferenceTimestampNanos)
            ((frameTimestampNanos - pendingRecoveryReferenceTimestampNanos) / 1_000_000L).coerceAtLeast(0L)
        else durationMs
        val gyroAtRecovery = sensorSnapshot(nowNanos).third
        val pointCountAtRecovery = featurePointCount
        val pointSampleAgeMs = if (featurePointSampleAtNanos > 0L)
            ((nowNanos - featurePointSampleAtNanos) / 1_000_000L).coerceAtLeast(0L) else -1L
        if (reference == null) {
            recoveryBaselineDecisionPending = false
            spatialRecoveryNoReferenceCount++
            appendSpatialRecovery(String.format(
                Locale.US, "%dms · Δ N/D · giro %s · pts %d/%dms · SEM_REFERÊNCIA",
                durationMs,
                if (gyroAtRecovery.isFinite()) String.format(Locale.US, "%.3f", gyroAtRecovery) else "N/D",
                pointCountAtRecovery, pointSampleAgeMs
            ))
        } else {
            val translationDelta = horizontalDistanceBetween(reference, pose)
            val rotationDelta = yawDeltaDegrees(reference, pose)
            // Permit physically plausible motion since the immediately preceding valid TRACKING frame.
            val allowedTranslation = max(
                minimumJumpAllowanceMeters,
                min(referenceAgeMs / 1000.0, 0.50) * maximumPlausibleSpeedMetersPerSecond + 0.02
            )
            val rotating = gyroAtRecovery.isFinite() && gyroAtRecovery >= rotationRecoveryGyroThreshold
            val allowedRotation = if (rotating)
                rotationRecoveryAngleToleranceDegrees else recoveryRotationToleranceDegrees
            val coherent = translationDelta.isFinite() && rotationDelta.isFinite() &&
                translationDelta <= allowedTranslation && rotationDelta <= allowedRotation
            recoveryBaselineDecisionPending = true
            recoveryBaselineCoherent = coherent
            recoveryBaselineTranslationMeters = translationDelta
            recoveryBaselineRotationDegrees = rotationDelta
            if (coherent) spatialRecoveryCoherentCount++ else spatialRecoveryJumpCount++
            spatialRecoveryDurationSumMs += durationMs
            spatialRecoveryTranslationSumMeters += translationDelta
            spatialRecoveryRotationSumDegrees += rotationDelta
            if (translationDelta > spatialRecoveryMaxTranslationMeters)
                spatialRecoveryMaxTranslationMeters = translationDelta
            if (rotationDelta > spatialRecoveryMaxRotationDegrees)
                spatialRecoveryMaxRotationDegrees = rotationDelta
            if (durationMs > spatialRecoveryMaxDurationMs) spatialRecoveryMaxDurationMs = durationMs
            appendSpatialRecovery(String.format(
                Locale.US,
                "pausa %dms · ref %dms · Δ %.3fm/%.1f° · lim %.3fm/%.0f° · gyro %s · pts %d/%dms · %s · BASELINE_BRUTA",
                durationMs, referenceAgeMs, translationDelta, rotationDelta, allowedTranslation, allowedRotation,
                if (gyroAtRecovery.isFinite()) String.format(Locale.US, "%.3f", gyroAtRecovery) else "N/D",
                pointCountAtRecovery, pointSampleAgeMs, if (coherent) "COERENTE" else "SALTO"
            ))
        }
        pendingRecoveryStartedAtNanos = 0L
        pendingRecoveryReferencePose = null
        pendingRecoveryReferenceTimestampNanos = 0L
        pendingRecoverySawTracking = false
    }

    private fun recordSpatialRecoveryWithoutPose(nowNanos: Long, reason: String) {
        if (pendingRecoveryStartedAtNanos <= 0L) return
        val durationMs = ((nowNanos - pendingRecoveryStartedAtNanos) / 1_000_000L).coerceAtLeast(0L)
        spatialRecoveryNoPoseCount++
        appendSpatialRecovery(durationMs.toString() + "ms · Δ N/D · " + reason)
        pendingRecoveryStartedAtNanos = 0L
        pendingRecoveryReferencePose = null
        pendingRecoveryReferenceTimestampNanos = 0L
        pendingRecoverySawTracking = false
    }

    private fun appendSpatialRecovery(entry: String) {
        recentSpatialRecoveries.add(entry)
        if (recentSpatialRecoveries.size > 20) recentSpatialRecoveries.removeAt(0)
    }

    private fun updateTrackingRunMetrics(tracking: TrackingState, nowNanos: Long) {
        if (tracking == TrackingState.TRACKING) {
            if (pausedRunStartedAtNanos > 0L) finalizePausedRun(nowNanos)
            if (trackingRunStartedAtNanos == 0L) {
                trackingRunStartedAtNanos = nowNanos
                trackingRunCount++
            }
            trackingRunFrames++
            currentTrackingRunMs = ((nowNanos - trackingRunStartedAtNanos) / 1_000_000L).coerceAtLeast(0L)
        } else {
            if (trackingRunStartedAtNanos > 0L) finalizeTrackingRun(nowNanos)
            if (pausedRunStartedAtNanos == 0L) {
                pausedRunStartedAtNanos = nowNanos
                pausedRunCount++
            }
            pausedRunFrames++
            currentPausedRunMs = ((nowNanos - pausedRunStartedAtNanos) / 1_000_000L).coerceAtLeast(0L)
        }
    }

    private fun finalizeTrackingRun(nowNanos: Long) {
        if (trackingRunStartedAtNanos <= 0L) return
        val duration = ((nowNanos - trackingRunStartedAtNanos) / 1_000_000L).coerceAtLeast(0L)
        totalTrackingRunMs += duration
        if (duration > maxTrackingRunMs) maxTrackingRunMs = duration
        trackingRunFramesTotal += trackingRunFrames
        if (trackingRunFrames > trackingRunFramesMax) trackingRunFramesMax = trackingRunFrames
        val frameBucket = when {
            trackingRunFrames <= 1L -> "1"
            trackingRunFrames <= 3L -> "2-3"
            trackingRunFrames <= 10L -> "4-10"
            else -> ">10"
        }
        trackingRunFrameBuckets[frameBucket] = (trackingRunFrameBuckets[frameBucket] ?: 0L) + 1L
        trackingRunFrames = 0L
        currentTrackingRunMs = 0L
        trackingRunStartedAtNanos = 0L
    }

    private fun finalizePausedRun(nowNanos: Long) {
        if (pausedRunStartedAtNanos <= 0L) return
        val duration = ((nowNanos - pausedRunStartedAtNanos) / 1_000_000L).coerceAtLeast(0L)
        totalPausedRunMs += duration
        if (duration > maxPausedRunMs) maxPausedRunMs = duration
        pausedRunFramesTotal += pausedRunFrames
        if (pausedRunFrames > pausedRunFramesMax) pausedRunFramesMax = pausedRunFrames
        val frameBucket = when {
            pausedRunFrames <= 1L -> "1"
            pausedRunFrames <= 3L -> "2-3"
            pausedRunFrames <= 10L -> "4-10"
            else -> ">10"
        }
        pausedRunFrameBuckets[frameBucket] = (pausedRunFrameBuckets[frameBucket] ?: 0L) + 1L
        pausedRunFrames = 0L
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

            // 32x18 sparse Y-plane grid, sampled every 2 s. No image copy or color conversion.
            // Luma standard deviation estimates scene contrast; adjacent-pixel gradients
            // provide a coarse detail/sharpness indicator, not a definitive blur detector.
            val gridWidth = 32
            val gridHeight = 18
            val values = IntArray(gridWidth * gridHeight)
            var sum = 0.0
            var sumSquares = 0.0
            var minValue = 255
            var maxValue = 0
            var darkCount = 0
            var samples = 0

            for (gy in 0 until gridHeight) {
                val y = ((gy * (height - 1)) / (gridHeight - 1)).coerceAtLeast(0)
                for (gx in 0 until gridWidth) {
                    val x = ((gx * (width - 1)) / (gridWidth - 1)).coerceAtLeast(0)
                    val index = y * rowStride + x * pixelStride
                    if (index >= 0 && index < buffer.limit()) {
                        val value = buffer.get(index).toInt() and 0xFF
                        values[gy * gridWidth + gx] = value
                        sum += value
                        sumSquares += value.toDouble() * value
                        if (value < minValue) minValue = value
                        if (value > maxValue) maxValue = value
                        if (value < 45) darkCount++
                        samples++
                    }
                }
            }

            if (samples > 0) {
                var gradientSum = 0.0
                var gradientPairs = 0
                var laplacianSum = 0.0
                var laplacianSquares = 0.0
                var laplacianCount = 0
                for (gy in 0 until gridHeight) {
                    for (gx in 0 until gridWidth) {
                        val index = gy * gridWidth + gx
                        val value = values[index]
                        if (gx > 0) {
                            gradientSum += abs(value - values[index - 1])
                            gradientPairs++
                        }
                        if (gy > 0) {
                            gradientSum += abs(value - values[index - gridWidth])
                            gradientPairs++
                        }
                    }
                }
                for (gy in 1 until gridHeight - 1) {
                    for (gx in 1 until gridWidth - 1) {
                        val index = gy * gridWidth + gx
                        val laplacian = (values[index - 1] + values[index + 1] + values[index - gridWidth] + values[index + gridWidth] - 4 * values[index]).toDouble()
                        laplacianSum += laplacian
                        laplacianSquares += laplacian * laplacian
                        laplacianCount++
                    }
                }
                cameraLaplacianVariance = if (laplacianCount > 0) {
                    val meanLaplacian = laplacianSum / laplacianCount
                    (laplacianSquares / laplacianCount - meanLaplacian * meanLaplacian).coerceAtLeast(0.0)
                } else Double.NaN
                cameraLumaMean = sum / samples
                cameraLumaStdDev = kotlin.math.sqrt(
                    (sumSquares / samples - cameraLumaMean * cameraLumaMean).coerceAtLeast(0.0)
                )
                cameraLumaGradientMean = if (gradientPairs > 0) gradientSum / gradientPairs else Double.NaN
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

    // Sparse capture metadata sampling; diagnostic only, no camera controls are changed.
    private fun sampleCameraMetadata(frame: com.google.ar.core.Frame, tracking: TrackingState) {
        val now = android.os.SystemClock.elapsedRealtimeNanos()
        if (lastCameraMetadataSampleNanos > 0L &&
            now - lastCameraMetadataSampleNanos < 250_000_000L) return
        lastCameraMetadataSampleNanos = now
        try {
            val metadata = frame.imageMetadata
            val exposure = runCatching { metadata.getLong(ImageMetadata.SENSOR_EXPOSURE_TIME) }.getOrNull()
            val iso = runCatching { metadata.getInt(ImageMetadata.SENSOR_SENSITIVITY) }.getOrNull()
            val frameDuration = runCatching { metadata.getLong(ImageMetadata.SENSOR_FRAME_DURATION) }.getOrNull()
            val rollingSkew = runCatching { metadata.getLong(ImageMetadata.SENSOR_ROLLING_SHUTTER_SKEW) }.getOrNull()
            cameraMetadataAll.add(exposure, iso, frameDuration, rollingSkew)
            if (tracking == TrackingState.TRACKING) {
                cameraMetadataTracking.add(exposure, iso, frameDuration, rollingSkew)
            } else {
                cameraMetadataPaused.add(exposure, iso, frameDuration, rollingSkew)
            }
        } catch (_: Exception) {
            cameraMetadataAll.unavailable++
            if (tracking == TrackingState.TRACKING) cameraMetadataTracking.unavailable++
            else cameraMetadataPaused.unavailable++
        }
    }

    private fun updateFeaturePointCloud(
        frame: com.google.ar.core.Frame,
        tracking: TrackingState,
        trackingNameChanged: Boolean
    ) {
        val now = android.os.SystemClock.elapsedRealtimeNanos()
        // Sample on every TRACKING/PAUSED transition as well as once per second.
        // Recovery diagnostics can then report a fresh point-cloud count instead of a stale sample.
        if (!trackingNameChanged && lastFeaturePointSampleNanos > 0L &&
            now - lastFeaturePointSampleNanos < 1_000_000_000L
        ) return
        lastFeaturePointSampleNanos = now

        var cloud: com.google.ar.core.PointCloud? = null
        try {
            val acquiredCloud = frame.acquirePointCloud()
            cloud = acquiredCloud
            val points = acquiredCloud.points.duplicate()
            val count = points.remaining() / 4
            var confidenceSum = 0.0
            var confidenceCount = 0
            while (points.remaining() >= 4) {
                points.get()
                points.get()
                points.get()
                val confidence = points.get().toDouble()
                if (confidence.isFinite()) {
                    confidenceSum += confidence
                    confidenceCount++
                }
            }
            featurePointCount = count
            featurePointSampleAtNanos = now
            lastFeaturePointTrackingState = tracking.name
            val meanConfidence = if (confidenceCount > 0) confidenceSum / confidenceCount else Double.NaN
            if (tracking == TrackingState.TRACKING) {
                featurePointTrackingSampleCount++
                featurePointTrackingTotal += count
                if (meanConfidence.isFinite()) {
                    featurePointTrackingConfidenceSum += meanConfidence
                    featurePointTrackingConfidenceCount++
                }
            } else {
                featurePointPausedSampleCount++
                featurePointPausedTotal += count
                if (meanConfidence.isFinite()) {
                    featurePointPausedConfidenceSum += meanConfidence
                    featurePointPausedConfidenceCount++
                }
            }
        } catch (_: Exception) {
            featurePointCount = -1
            lastFeaturePointTrackingState = "INDISPONÍVEL"
            featurePointUnavailableCount++
        } finally {
            try { cloud?.release() } catch (_: Exception) {}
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

    private fun horizontalDistanceBetween(a: Pose, b: Pose): Double {
        val at = a.translation
        val bt = b.translation
        val dx = bt[0] - at[0]
        val dz = bt[2] - at[2]
        return kotlin.math.sqrt(dx * dx + dz * dz).toDouble()
    }

    // Yaw is rotation around the world-up axis; pitch and roll are intentionally ignored.
    private fun yawDegrees(pose: Pose): Double {
        val q = pose.rotationQuaternion
        val x = q[0].toDouble()
        val y = q[1].toDouble()
        val z = q[2].toDouble()
        val w = q[3].toDouble()
        return Math.toDegrees(kotlin.math.atan2(2.0 * (w * y + x * z), 1.0 - 2.0 * (y * y + z * z)))
    }

    private fun yawDeltaDegrees(a: Pose, b: Pose): Double {
        val raw = (yawDegrees(b) - yawDegrees(a) + 540.0) % 360.0 - 180.0
        return abs(raw)
    }

    private fun createProjectileRenderer() {
        val vertex = """
            attribute vec4 a_Position;
            uniform mat4 u_Mvp;
            void main() { gl_Position = u_Mvp * a_Position; }
        """.trimIndent()
        val fragment = """
            precision mediump float;
            uniform vec4 u_Color;
            void main() { gl_FragColor = u_Color; }
        """.trimIndent()
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertex)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragment)
        projectileProgram = GLES20.glCreateProgram()
        GLES20.glAttachShader(projectileProgram, vs)
        GLES20.glAttachShader(projectileProgram, fs)
        GLES20.glLinkProgram(projectileProgram)
        val linked = IntArray(1)
        GLES20.glGetProgramiv(projectileProgram, GLES20.GL_LINK_STATUS, linked, 0)
        if (linked[0] == 0) throw IllegalStateException("Falha no shader dos projéteis: ${GLES20.glGetProgramInfoLog(projectileProgram)}")
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        projectilePositionHandle = GLES20.glGetAttribLocation(projectileProgram, "a_Position")
        projectileMvpHandle = GLES20.glGetUniformLocation(projectileProgram, "u_Mvp")
        projectileColorHandle = GLES20.glGetUniformLocation(projectileProgram, "u_Color")
        val vertices = ArrayList<Float>()
        val rings = 12
        val sectors = 16
        for (r in 0 until rings) {
            val lat0 = Math.PI * (-0.5 + r.toDouble() / rings)
            val lat1 = Math.PI * (-0.5 + (r + 1).toDouble() / rings)
            for (s in 0 until sectors) {
                val lon0 = 2.0 * Math.PI * s / sectors
                val lon1 = 2.0 * Math.PI * (s + 1).toDouble() / sectors
                fun point(lat: Double, lon: Double) {
                    vertices.add((kotlin.math.cos(lat) * kotlin.math.cos(lon)).toFloat())
                    vertices.add(kotlin.math.sin(lat).toFloat())
                    vertices.add((kotlin.math.cos(lat) * kotlin.math.sin(lon)).toFloat())
                }
                point(lat0, lon0); point(lat1, lon0); point(lat1, lon1)
                point(lat0, lon0); point(lat1, lon1); point(lat0, lon1)
            }
        }
        projectileVertexCount = vertices.size / 3
        projectileVertices = floatBuffer(vertices.toFloatArray())
    }

    private fun drawProjectiles(camera: Camera) {
        val now = android.os.SystemClock.elapsedRealtimeNanos()
        val dt = if (lastProjectileFrameNanos > 0L)
            ((now - lastProjectileFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.05f) else 0f
        lastProjectileFrameNanos = now

        val pose = lastCameraPose.get()
        if (fireRequested.compareAndSet(true, false) && pose != null && camera.trackingState == TrackingState.TRACKING) {
            val origin = pose.transformPoint(floatArrayOf(0f, 0f, -0.08f))
            val direction = pose.rotateVector(floatArrayOf(0f, 0f, -1f))
            projectiles.add(ArProjectile(origin, floatArrayOf(direction[0] * 6f, direction[1] * 6f, direction[2] * 6f)))
            projectileShotCount.incrementAndGet()
        }
        // Os disparos remotos já chegam convertidos para o mundo ARCore local.
        // Não reaplicar a pose atual do marcador: isso deslocaria a origem/rumo em voo.
        if (camera.trackingState == TrackingState.TRACKING) {
            while (true) {
                val shot = remoteMarkerShots.poll() ?: break
                // Só exibe o disparo remoto quando sua direção aponta para a região
                // ocupada pelo jogador local. Evita mostrar tiros disparados para longe.
                val receiverPosition = camera.pose.translation
                val toReceiver = floatArrayOf(
                    receiverPosition[0] - shot.origin[0],
                    receiverPosition[1] - shot.origin[1],
                    receiverPosition[2] - shot.origin[2]
                )
                val toReceiverLength = kotlin.math.sqrt(
                    toReceiver[0] * toReceiver[0] +
                    toReceiver[1] * toReceiver[1] +
                    toReceiver[2] * toReceiver[2]
                )
                val directionLength = kotlin.math.sqrt(
                    shot.direction[0] * shot.direction[0] +
                    shot.direction[1] * shot.direction[1] +
                    shot.direction[2] * shot.direction[2]
                )
                if (toReceiverLength > 0.05f && directionLength > 0.001f) {
                    val alignment = (
                        shot.direction[0] * toReceiver[0] +
                        shot.direction[1] * toReceiver[1] +
                        shot.direction[2] * toReceiver[2]
                    ) / (directionLength * toReceiverLength)
                    // Aproximadamente 60 graus de tolerância em torno do alvo.
                    if (alignment >= 0.5f) {
                        projectiles.add(ArProjectile(
                            shot.origin,
                            floatArrayOf(
                                shot.direction[0] * 6f,
                                shot.direction[1] * 6f,
                                shot.direction[2] * 6f
                            ),
                            remote = true
                        ))
                    }
                }
            }
        }
        remoteFireRequested.set(false)

        if (projectileProgram == 0 || projectileVertices == null) return
        val iterator = projectiles.iterator()
        while (iterator.hasNext()) {
            val p = iterator.next()
            p.ageSeconds += dt
            for (axis in 0..2) p.position[axis] += p.velocity[axis] * dt
            if (p.ageSeconds > 2.5f) iterator.remove()
        }

        GLES20.glClear(GLES20.GL_DEPTH_BUFFER_BIT)
        camera.getViewMatrix(projectileViewMatrix, 0)
        camera.getProjectionMatrix(projectileProjectionMatrix, 0, 0.1f, 30f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(true)
        GLES20.glUseProgram(projectileProgram)
        val vertices = projectileVertices!!
        for (p in projectiles) {
            Matrix.setIdentityM(projectileModelMatrix, 0)
            Matrix.translateM(projectileModelMatrix, 0, p.position[0], p.position[1], p.position[2])
            Matrix.scaleM(projectileModelMatrix, 0, 0.075f, 0.075f, 0.075f)
            Matrix.multiplyMM(projectileMvpMatrix, 0, projectileViewMatrix, 0, projectileModelMatrix, 0)
            Matrix.multiplyMM(projectileMvpMatrix, 0, projectileProjectionMatrix, 0, projectileMvpMatrix, 0)
            GLES20.glUniformMatrix4fv(projectileMvpHandle, 1, false, projectileMvpMatrix, 0)
            if (p.remote) GLES20.glUniform4f(projectileColorHandle, 1f, 0.18f, 0.12f, 1f)
            else GLES20.glUniform4f(projectileColorHandle, 0f, 0.88f, 1f, 1f)
            vertices.position(0)
            GLES20.glEnableVertexAttribArray(projectilePositionHandle)
            GLES20.glVertexAttribPointer(projectilePositionHandle, 3, GLES20.GL_FLOAT, false, 0, vertices)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, projectileVertexCount)
            GLES20.glDisableVertexAttribArray(projectilePositionHandle)
        }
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

    // A pose só é capturada no toque. A trajetória fica congelada em coordenadas
    // do mundo ARCore; os frames seguintes apenas animam a esfera ao longo da reta.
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

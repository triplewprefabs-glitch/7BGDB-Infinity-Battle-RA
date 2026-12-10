package com.energyops.arcore

import android.app.Activity
import android.Manifest
import android.content.pm.PackageManager
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.view.Gravity
import android.view.Surface
import android.widget.FrameLayout
import android.widget.TextView
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Camera
import com.google.ar.core.Config
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.UnavailableException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.acos
import kotlin.math.abs
import kotlin.math.min

/**
 * ENERGY OPS ARCore 0.3
 * Native camera background + local ARCore pose diagnostics.
 * Camera frames are processed locally by ARCore and are never transmitted.
 */
class ArCoreDiagnosticActivity : Activity(), GLSurfaceView.Renderer {
    private lateinit var glView: GLSurfaceView
    private lateinit var statusView: TextView

    @Volatile private var arSession: Session? = null
    @Volatile private var installRequested = false

    private val status = AtomicReference("ENERGY OPS · ARCORE 0.2\nPreparando rastreamento nativo…")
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
    private var originPose: Pose? = null
    private var previousPose: Pose? = null
    private var lastAcceptedPose: Pose? = null
    private var currentLostStreak = 0L
    private var maxLostStreak = 0L
    private var lastFailureReason = "NONE"
    private val movementThresholdMeters = 0.02
    private var lastDeltaMeters = 0.0
    private var lastDeltaDegrees = 0.0
    private var fps = 0.0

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
        glView = GLSurfaceView(this).apply {
            preserveEGLContextOnPause = true
            setEGLContextClientVersion(2)
            setRenderer(this@ArCoreDiagnosticActivity)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        statusView = TextView(this).apply {
            text = status.get()
            textSize = 13f
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0xD908111D.toInt())
            setPadding(18, 18, 18, 18)
            gravity = Gravity.TOP or Gravity.START
            typeface = android.graphics.Typeface.MONOSPACE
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
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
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
                val config = Config(session)
                config.updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                config.planeFindingMode = Config.PlaneFindingMode.DISABLED
                config.lightEstimationMode = Config.LightEstimationMode.DISABLED
                session.configure(config)
                arSession = session
            }
            arSession?.resume()
            glView.onResume()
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
        glView.onPause()
        try { arSession?.pause() } catch (_: Exception) {}
        super.onPause()
    }

    override fun onDestroy() {
        try { arSession?.close() } catch (_: Exception) {}
        arSession = null
        super.onDestroy()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        cameraTextureId = createExternalTexture()
        cameraProgram = createCameraProgram()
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
            frameCount++

            val nowNanos = System.nanoTime()
            if (lastFrameNanos > 0L) {
                val interval = (nowNanos - lastFrameNanos) / 1_000_000.0
                if (interval > 0.0) fps = 1000.0 / interval
            }
            lastFrameNanos = nowNanos

            val message = buildDiagnostics(camera)
            val now = System.currentTimeMillis()
            if (now - lastUiUpdate >= 250L) {
                lastUiUpdate = now
                status.set(message)
                runOnUiThread { if (!isFinishing) statusView.text = status.get() }
            }
        } catch (e: Exception) {
            setStatus("ERRO NO FRAME ARCORE: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun buildDiagnostics(camera: Camera): String {
        val now = System.currentTimeMillis()
        val tracking = camera.trackingState
        val pose = camera.pose
        val t = pose.translation
        val q = pose.rotationQuaternion

        if (tracking == TrackingState.TRACKING) {
            trackingFrames++
            currentLostStreak = 0L
            lastTrackingAt = now
            if (originPose == null) originPose = pose
            val old = previousPose
            if (old != null) {
                lastDeltaMeters = distanceBetween(old, pose)
                val oq = old.rotationQuaternion
                val dot = abs(oq[0] * q[0] + oq[1] * q[1] + oq[2] * q[2] + oq[3] * q[3])
                lastDeltaDegrees = Math.toDegrees(2.0 * acos(min(1.0, dot.toDouble())))
            } else {
                lastDeltaMeters = 0.0
                lastDeltaDegrees = 0.0
            }

            val accepted = lastAcceptedPose
            if (accepted == null) {
                lastAcceptedPose = pose
            } else {
                val acceptedDelta = distanceBetween(accepted, pose)
                if (acceptedDelta >= movementThresholdMeters) {
                    filteredPathMeters += acceptedDelta
                    lastAcceptedPose = pose
                }
            }
            previousPose = pose
        } else {
            lostTrackingFrames++
            currentLostStreak++
            if (currentLostStreak > maxLostStreak) maxLostStreak = currentLostStreak
            lastFailureReason = camera.trackingFailureReason.toString()
            previousPose = null
            lastAcceptedPose = null
            lastDeltaMeters = 0.0
            lastDeltaDegrees = 0.0
        }

        val trackingText = when (tracking) {
            TrackingState.TRACKING -> "TRACKING · pose atualizada"
            TrackingState.PAUSED -> "PAUSED · ${camera.trackingFailureReason}"
            TrackingState.STOPPED -> "STOPPED · rastreamento encerrado"
            else -> tracking.toString()
        }
        val trackingAge = if (lastTrackingAt > 0L) now - lastTrackingAt else -1L
        val origin = originPose
        val netDisplacement = if (origin != null) distanceBetween(origin, pose) else 0.0

        return String.format(
            Locale.US,
            "ENERGY OPS · ARCORE 0.3\n" +
                "ESTADO: %s\n" +
                "FRAMES: %d · FPS: %.1f\n" +
                "POSE LOCAL ARCORE (m)\nX: %.3f   Y: %.3f   Z: %.3f\n" +
                "QUATERNION\nX: %.4f   Y: %.4f   Z: %.4f   W: %.4f\n" +
                "DELTA ÚLTIMO FRAME: %.3f m · %.2f°\n" +
                "DESLOCAMENTO LÍQUIDO DESDE INÍCIO: %.3f m\n" +
                "CAMINHO FILTRADO (passos >= 2 cm): %.3f m\n" +
                "FRAMES TRACKING/SEM TRACKING: %d/%d\n" +
                "PERDA ATUAL/MÁXIMA: %d/%d frames\n" +
                "ÚLTIMA CAUSA PAUSED: %s\n" +
                "IDADE DO ÚLTIMO TRACKING: %d ms\n\n" +
                "TESTE 360°: gire lentamente e mantenha o marcador fora da câmera.\n" +
                "As imagens são processadas localmente; nada é transmitido.",
            trackingText, frameCount, fps,
            t[0], t[1], t[2],
            q[0], q[1], q[2], q[3],
            lastDeltaMeters, lastDeltaDegrees,
            netDisplacement, filteredPathMeters,
            trackingFrames, lostTrackingFrames,
            currentLostStreak, maxLostStreak, lastFailureReason, trackingAge
        )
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

package com.androidmocks.studio.render

import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import android.os.Handler
import android.os.Looper
import com.androidmocks.studio.model.CameraState
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Owns GL objects and mutations exclusively on the GLSurfaceView renderer thread. The screenshot
 * bitmap is retained for texture uploads after surface recreation and must remain immutable.
 */
class PhoneSceneRenderer(initialScreenshot: Bitmap) : GLSurfaceView.Renderer {
    private var screenshot = initialScreenshot
    private var camera = CameraState.DEFAULT
    private var program = 0
    private var screenshotTexture = 0
    private var surfaceWidth = 1
    private var surfaceHeight = 1
    private val mainHandler = Handler(Looper.getMainLooper())
    private val bodyData = buildBodyMesh()
    private val screenData = buildScreenMesh()
    private val bodyBuffer = floatBuffer(bodyData)
    private val screenBuffer = floatBuffer(screenData)

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        program = createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glClearColor(0.035f, 0.045f, 0.065f, 1f)
        createScreenshotTexture()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        surfaceWidth = width.coerceAtLeast(1)
        surfaceHeight = height.coerceAtLeast(1)
        GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
    }

    override fun onDrawFrame(gl: GL10?) {
        drawScene(surfaceWidth, surfaceHeight)
    }

    fun setCamera(value: CameraState) {
        camera = value
    }

    fun setScreenshot(bitmap: Bitmap) {
        screenshot = bitmap
        if (screenshotTexture != 0) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, screenshotTexture)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, screenshot, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        }
    }

    fun renderPng(width: Int, height: Int, callback: (Result<Bitmap>) -> Unit) {
        var framebuffer = 0
        var colorTexture = 0
        var depthBuffer = 0
        try {
            val maxTextureSize = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maxTextureSize, 0)
            require(width <= maxTextureSize[0] && height <= maxTextureSize[0]) {
                "This device cannot render a ${width}x$height image."
            }

            val ids = IntArray(1)
            GLES20.glGenFramebuffers(1, ids, 0)
            framebuffer = ids[0]
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, framebuffer)

            GLES20.glGenTextures(1, ids, 0)
            colorTexture = ids[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, colorTexture)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                GLES20.GL_RGBA,
                width,
                height,
                0,
                GLES20.GL_RGBA,
                GLES20.GL_UNSIGNED_BYTE,
                null,
            )
            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER,
                GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D,
                colorTexture,
                0,
            )

            GLES20.glGenRenderbuffers(1, ids, 0)
            depthBuffer = ids[0]
            GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, depthBuffer)
            GLES20.glRenderbufferStorage(GLES20.GL_RENDERBUFFER, GLES20.GL_DEPTH_COMPONENT16, width, height)
            GLES20.glFramebufferRenderbuffer(
                GLES20.GL_FRAMEBUFFER,
                GLES20.GL_DEPTH_ATTACHMENT,
                GLES20.GL_RENDERBUFFER,
                depthBuffer,
            )
            check(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) {
                "The device could not create an export render target."
            }

            drawScene(width, height)
            val rgba = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
            GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, rgba)
            val pixels = IntArray(width * height)
            for (y in 0 until height) {
                val sourceRow = (height - 1 - y) * width * 4
                val destinationRow = y * width
                for (x in 0 until width) {
                    val offset = sourceRow + x * 4
                    val red = rgba.get(offset).toInt() and 0xFF
                    val green = rgba.get(offset + 1).toInt() and 0xFF
                    val blue = rgba.get(offset + 2).toInt() and 0xFF
                    val alpha = rgba.get(offset + 3).toInt() and 0xFF
                    pixels[destinationRow + x] = (alpha shl 24) or (red shl 16) or (green shl 8) or blue
                }
            }
            val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
            mainHandler.post { callback(Result.success(bitmap)) }
        } catch (error: OutOfMemoryError) {
            mainHandler.post { callback(Result.failure(IllegalStateException("Not enough memory for PNG export.", error))) }
        } catch (error: Exception) {
            mainHandler.post { callback(Result.failure(error)) }
        } finally {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            if (depthBuffer != 0) GLES20.glDeleteRenderbuffers(1, intArrayOf(depthBuffer), 0)
            if (colorTexture != 0) GLES20.glDeleteTextures(1, intArrayOf(colorTexture), 0)
            if (framebuffer != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(framebuffer), 0)
            GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
        }
    }

    private fun createScreenshotTexture() {
        val texture = IntArray(1)
        GLES20.glGenTextures(1, texture, 0)
        screenshotTexture = texture[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, screenshotTexture)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, screenshot, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }

    private fun drawScene(width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        GLES20.glUseProgram(program)

        val model = FloatArray(16)
        val view = FloatArray(16)
        val projection = FloatArray(16)
        val viewModel = FloatArray(16)
        val mvp = FloatArray(16)
        Matrix.setIdentityM(model, 0)
        Matrix.rotateM(model, 0, camera.pitchDegrees, 1f, 0f, 0f)
        Matrix.rotateM(model, 0, camera.yawDegrees, 0f, 1f, 0f)
        Matrix.setLookAtM(view, 0, 0f, 0f, camera.distance, 0f, 0f, 0f, 0f, 1f, 0f)
        Matrix.perspectiveM(projection, 0, 35f, width.toFloat() / height.coerceAtLeast(1), 0.1f, 20f)
        Matrix.multiplyMM(viewModel, 0, view, 0, model, 0)
        Matrix.multiplyMM(mvp, 0, projection, 0, viewModel, 0)

        val mvpLocation = GLES20.glGetUniformLocation(program, "uMvp")
        val modelLocation = GLES20.glGetUniformLocation(program, "uModel")
        val colorLocation = GLES20.glGetUniformLocation(program, "uColor")
        val useTextureLocation = GLES20.glGetUniformLocation(program, "uUseTexture")
        val screenLocation = GLES20.glGetUniformLocation(program, "uScreen")
        GLES20.glUniformMatrix4fv(mvpLocation, 1, false, mvp, 0)
        GLES20.glUniformMatrix4fv(modelLocation, 1, false, model, 0)
        GLES20.glUniform4f(colorLocation, 0.10f, 0.15f, 0.22f, 1f)
        GLES20.glUniform1f(useTextureLocation, 0f)
        GLES20.glUniform1f(screenLocation, 0f)
        drawMesh(bodyBuffer, bodyData.size / FLOATS_PER_VERTEX)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, screenshotTexture)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uTexture"), 0)
        GLES20.glUniform1f(useTextureLocation, 1f)
        GLES20.glUniform1f(screenLocation, 1f)
        GLES20.glUniform4f(colorLocation, 1f, 1f, 1f, 1f)
        drawMesh(screenBuffer, screenData.size / FLOATS_PER_VERTEX)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }

    private fun drawMesh(buffer: FloatBuffer, vertexCount: Int) {
        val positionLocation = GLES20.glGetAttribLocation(program, "aPosition")
        val normalLocation = GLES20.glGetAttribLocation(program, "aNormal")
        val uvLocation = GLES20.glGetAttribLocation(program, "aUv")
        buffer.position(0)
        GLES20.glEnableVertexAttribArray(positionLocation)
        GLES20.glVertexAttribPointer(positionLocation, 3, GLES20.GL_FLOAT, false, STRIDE_BYTES, buffer)
        buffer.position(3)
        GLES20.glEnableVertexAttribArray(normalLocation)
        GLES20.glVertexAttribPointer(normalLocation, 3, GLES20.GL_FLOAT, false, STRIDE_BYTES, buffer)
        buffer.position(6)
        GLES20.glEnableVertexAttribArray(uvLocation)
        GLES20.glVertexAttribPointer(uvLocation, 2, GLES20.GL_FLOAT, false, STRIDE_BYTES, buffer)
        buffer.position(0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, vertexCount)
        GLES20.glDisableVertexAttribArray(positionLocation)
        GLES20.glDisableVertexAttribArray(normalLocation)
        GLES20.glDisableVertexAttribArray(uvLocation)
    }

    private fun createProgram(vertexSource: String, fragmentSource: String): Int {
        val vertex = compileShader(GLES20.GL_VERTEX_SHADER, vertexSource)
        val fragment = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
        val handle = GLES20.glCreateProgram()
        GLES20.glAttachShader(handle, vertex)
        GLES20.glAttachShader(handle, fragment)
        GLES20.glLinkProgram(handle)
        val status = IntArray(1)
        GLES20.glGetProgramiv(handle, GLES20.GL_LINK_STATUS, status, 0)
        val log = GLES20.glGetProgramInfoLog(handle)
        GLES20.glDeleteShader(vertex)
        GLES20.glDeleteShader(fragment)
        check(status[0] == GLES20.GL_TRUE) { "Could not link the preview renderer: $log" }
        return handle
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        val log = GLES20.glGetShaderInfoLog(shader)
        check(status[0] == GLES20.GL_TRUE) { "Could not compile the preview renderer: $log" }
        return shader
    }

    private fun floatBuffer(values: FloatArray): FloatBuffer = ByteBuffer
        .allocateDirect(values.size * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply { put(values); position(0) }

    private fun buildBodyMesh(): FloatArray {
        val halfWidth = 0.40f
        val halfHeight = 0.83f
        val radius = 0.15f
        val halfDepth = 0.055f
        val contour = mutableListOf<Pair<Float, Float>>()
        val corners = listOf(
            Triple(halfWidth - radius, halfHeight - radius, 0f),
            Triple(-halfWidth + radius, halfHeight - radius, 90f),
            Triple(-halfWidth + radius, -halfHeight + radius, 180f),
            Triple(halfWidth - radius, -halfHeight + radius, 270f),
        )
        val segments = 8
        corners.forEach { (centerX, centerY, startDegrees) ->
            for (step in 0..segments) {
                val radians = Math.toRadians((startDegrees + 90f * step / segments).toDouble())
                contour += (centerX + radius * cos(radians).toFloat()) to
                    (centerY + radius * sin(radians).toFloat())
            }
        }

        val vertices = ArrayList<Float>(contour.size * 8 * 8)
        val center = Vertex(0f, 0f, halfDepth, 0f, 0f, 1f)
        for (index in contour.indices) {
            val next = (index + 1) % contour.size
            val first = Vertex(contour[index].first, contour[index].second, halfDepth, 0f, 0f, 1f)
            val second = Vertex(contour[next].first, contour[next].second, halfDepth, 0f, 0f, 1f)
            appendTriangle(vertices, center, first, second)

            val backCenter = Vertex(0f, 0f, -halfDepth, 0f, 0f, -1f)
            val backFirst = Vertex(first.x, first.y, -halfDepth, 0f, 0f, -1f)
            val backSecond = Vertex(second.x, second.y, -halfDepth, 0f, 0f, -1f)
            appendTriangle(vertices, backCenter, backSecond, backFirst)

            val middleX = (first.x + second.x) / 2f
            val middleY = (first.y + second.y) / 2f
            val length = sqrt(middleX * middleX + middleY * middleY).coerceAtLeast(0.001f)
            val normalX = middleX / length
            val normalY = middleY / length
            val frontA = Vertex(first.x, first.y, halfDepth, normalX, normalY, 0f)
            val frontB = Vertex(second.x, second.y, halfDepth, normalX, normalY, 0f)
            val backA = Vertex(first.x, first.y, -halfDepth, normalX, normalY, 0f)
            val backB = Vertex(second.x, second.y, -halfDepth, normalX, normalY, 0f)
            appendTriangle(vertices, frontA, backA, backB)
            appendTriangle(vertices, frontA, backB, frontB)
        }
        return vertices.toFloatArray()
    }

    private fun buildScreenMesh(): FloatArray {
        val left = -0.335f
        val right = 0.335f
        val bottom = -0.67f
        val top = 0.67f
        val z = 0.058f
        val topLeft = Vertex(left, top, z, 0f, 0f, 1f, 0f, 0f)
        val bottomLeft = Vertex(left, bottom, z, 0f, 0f, 1f, 0f, 1f)
        val bottomRight = Vertex(right, bottom, z, 0f, 0f, 1f, 1f, 1f)
        val topRight = Vertex(right, top, z, 0f, 0f, 1f, 1f, 0f)
        val vertices = ArrayList<Float>(6 * FLOATS_PER_VERTEX)
        appendTriangle(vertices, topLeft, bottomLeft, bottomRight)
        appendTriangle(vertices, topLeft, bottomRight, topRight)
        return vertices.toFloatArray()
    }

    private data class Vertex(
        val x: Float,
        val y: Float,
        val z: Float,
        val nx: Float,
        val ny: Float,
        val nz: Float,
        val u: Float = 0f,
        val v: Float = 0f,
    )

    private fun appendTriangle(output: MutableList<Float>, first: Vertex, second: Vertex, third: Vertex) {
        listOf(first, second, third).forEach { vertex ->
            output += vertex.x
            output += vertex.y
            output += vertex.z
            output += vertex.nx
            output += vertex.ny
            output += vertex.nz
            output += vertex.u
            output += vertex.v
        }
    }

    private companion object {
        const val FLOATS_PER_VERTEX = 8
        const val STRIDE_BYTES = FLOATS_PER_VERTEX * Float.SIZE_BYTES

        const val VERTEX_SHADER = """
            uniform mat4 uMvp;
            uniform mat4 uModel;
            attribute vec3 aPosition;
            attribute vec3 aNormal;
            attribute vec2 aUv;
            varying vec3 vNormal;
            varying vec2 vUv;
            void main() {
                gl_Position = uMvp * vec4(aPosition, 1.0);
                vNormal = mat3(uModel) * aNormal;
                vUv = aUv;
            }
        """

        const val FRAGMENT_SHADER = """
            precision mediump float;
            uniform vec4 uColor;
            uniform sampler2D uTexture;
            uniform float uUseTexture;
            uniform float uScreen;
            varying vec3 vNormal;
            varying vec2 vUv;
            void main() {
                if (uScreen > 0.5) {
                    vec2 p = abs(vUv * 2.0 - 1.0);
                    float radius = 0.12;
                    vec2 q = p - vec2(1.0 - radius);
                    float outside = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;
                    if (outside > 0.0) discard;
                }
                vec3 baseColor = uColor.rgb;
                if (uUseTexture > 0.5) baseColor = texture2D(uTexture, vUv).rgb;
                vec3 lightDirection = normalize(vec3(-0.35, 0.7, 1.0));
                float surfaceLight = 0.38 + 0.62 * max(dot(normalize(vNormal), lightDirection), 0.0);
                float light = mix(surfaceLight, 1.0, uUseTexture);
                gl_FragColor = vec4(baseColor * light, uColor.a);
            }
        """
    }
}

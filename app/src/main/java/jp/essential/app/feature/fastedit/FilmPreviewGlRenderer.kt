package jp.essential.app.feature.fastedit

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** デコーダーの外部テクスチャを専用スレッドで補正し、表示面へ一度だけ描く。 */
internal class FilmPreviewGlRenderer(
    private val output: SurfaceTexture,
    width: Int,
    height: Int,
    private val sourceWidth: Int,
    private val sourceHeight: Int,
    private val onReady: (Surface) -> Unit,
    private val onFailure: (Throwable) -> Unit,
    private val onTrace: ((String) -> Unit)? = null,
) {
    private val thread = HandlerThread("FilmPreviewGL").apply { start() }
    private val handler = Handler(thread.looper)
    private val closed = AtomicBoolean()
    private val outputVisible = AtomicBoolean(true)
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var window: EGLSurface = EGL14.EGL_NO_SURFACE
    private var outputSurface: Surface? = null
    private var decoderTexture: SurfaceTexture? = null
    private var decoderSurface: Surface? = null
    private var texture = 0
    private var program = 0
    private var positionLocation = 0
    private var uvLocation = 0
    private var matrixLocation = 0
    private var colorLocation = 0
    private var toneLocation = 0
    private var gradeLocations = IntArray(5)
    private var grading = PhotoColorGrading()
    private var gradeVectors = List(4) { filmGradeVector(PhotoGrade()) }
    private var mixerEnabledLocation = -1
    private var mixerBandLocations = IntArray(8) { -1 }
    private var mixer = PhotoColorMixer()
    private var lookOffsetLocation = 0
    private var effectLocation = 0
    private var clipEffectLocation = 0
    private var clipSampleBoundsLocation = 0
    private var clipEffectParams0Location = 0
    private var clipEffectParams1Location = 0
    private var clipEffectParams2Location = 0
    private var clipEffectParams3Location = 0
    private var cropTransformLocation = 0
    private var resolutionLocation = 0
    private val clipEffect = AtomicReference(FilmClipEffectFrame())
    fun setClipEffect(frame: FilmClipEffectFrame) {
        if (!closed.get() && clipEffect.getAndSet(frame) != frame) handler.post { queueDraw() }
    }
    private var outputAlphaLocation = 0
    private var width = width
    private var height = height
    private var brightness = 0f
    private var saturation = 1f
    private var contrast = 1f
    private var uOffset = 0f
    private var vOffset = 0f
    private var vignette = 0f
    private var grain = 0f
    private var shadows = 0f
    private var midtones = 0f
    private var highlights = 0f
    private var opacity = 1f
    private var panX = 0f
    private var panY = 0f
    private var zoom = 1f
    private var straightenRad = 0f
    private val requestedColor = AtomicReference(GlColorState(0f, 1f, 1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 1f, 0f))
    private val applyRequestedColor = Runnable {
        if (!closed.get()) {
            val state = requestedColor.get()
            brightness = state.brightness
            saturation = state.saturation
            contrast = state.contrast
            uOffset = state.uOffset
            vOffset = state.vOffset
            vignette = state.vignette
            grain = state.grain
            shadows = state.shadows
            midtones = state.midtones
            highlights = state.highlights
            opacity = state.opacity
            if (grading != state.grading) {
                grading = state.grading
                gradeVectors = List(4) { filmGradeVector(grading.band(it)) }
            }
            mixer = state.mixer
            panX = state.panX
            panY = state.panY
            zoom = state.zoom
            straightenRad = state.straightenRad
            queueDraw()
        }
    }
    private var hasFrame = false
    private var firstOutput = true
    private var tracedOutputVisible: Boolean? = null
    private var newFrame = false
    private var drawQueued = false
    private val matrix = FloatArray(16)
    private val vertices = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f, -1f, 0f, 0f, 1f, -1f, 1f, 0f, -1f, 1f, 0f, 1f, 1f, 1f, 1f, 1f))
        position(0)
    }
    private val drawTask = Runnable {
        drawQueued = false
        guarded {
            if (newFrame) {
                decoderTexture!!.updateTexImage()
                decoderTexture!!.getTransformMatrix(matrix)
                if (!hasFrame) onTrace?.invoke("gl-first-input")
                newFrame = false
                hasFrame = true
            }
            // 非表示中も完全透明の出力を渡し、Surfaceの準備と入力消費を継続する。
            if (hasFrame) draw()
        }
    }

    init { handler.post { guarded { initialize(); onReady(requireNotNull(decoderSurface)) } } }

    fun setColor(
        brightness: Float,
        saturation: Float,
        contrast: Float = 1f,
        filterPreset: FilmFilterPreset = FilmFilterPreset.Original,
        filterIntensity: Float = 0f,
        vignette: Float = 0f,
        grain: Float = 0f,
        shadows: Float = 0f,
        midtones: Float = 0f,
        highlights: Float = 0f,
        opacity: Float = 1f,
        manualCrop: FilmManualCrop = FilmManualCrop(),
        grading: PhotoColorGrading = PhotoColorGrading(),
        mixer: PhotoColorMixer = PhotoColorMixer(),
    ) {
        if (closed.get()) return
        val look = filmYuvLook(filterPreset, filterIntensity)
        val cropTransform = manualCrop.normalized()
        requestedColor.set(
            GlColorState(
                brightness = (brightness + look.brightnessOffset).coerceIn(-1f, 1f),
                saturation = saturation * look.saturationMultiplier,
                contrast = (contrast * look.contrastMultiplier).coerceIn(0f, 2f),
                uOffset = look.uOffset,
                vOffset = look.vOffset,
                vignette = (vignette + look.vignetteAmount).coerceIn(0f, 1f),
                grain = (grain + look.grainAmount).coerceIn(0f, 1f),
                shadows = shadows.coerceIn(-1f, 1f),
                midtones = midtones.coerceIn(-1f, 1f),
                highlights = highlights.coerceIn(-1f, 1f),
                opacity = opacity.coerceIn(0f, 1f),
                panX = cropTransform.panX,
                panY = cropTransform.panY,
                zoom = cropTransform.zoom,
                straightenRad = cropTransform.straightenRadians,
                grading = grading,
                mixer = mixer,
            ),
        )
        handler.removeCallbacks(applyRequestedColor)
        handler.post(applyRequestedColor)
    }

    fun resize(width: Int, height: Int) {
        if (closed.get()) return
        handler.post { this.width = width; this.height = height; queueDraw() }
    }

    fun setOutputVisible(visible: Boolean) {
        if (!closed.get() && outputVisible.getAndSet(visible) != visible) {
            handler.post { onTrace?.invoke("gl-output-visible:$visible"); queueDraw() }
        }
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        handler.post { release(); thread.quitSafely() }
    }

    private fun queueDraw() {
        if (!closed.get() && !drawQueued) { drawQueued = true; handler.post(drawTask) }
    }

    private fun guarded(block: () -> Unit) {
        if (closed.get()) return
        try {
            block()
        } catch (error: Exception) {
            if (closed.compareAndSet(false, true)) {
                release()
                thread.quitSafely()
                onFailure(error)
            }
        }
    }

    private fun initialize() {
        display = FilmPreviewEglDisplay.acquire()
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        val attributes = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_NONE,
        )
        check(EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0) && count[0] > 0)
        val config = requireNotNull(configs[0])
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        check(context != EGL14.EGL_NO_CONTEXT)
        outputSurface = Surface(output)
        window = EGL14.eglCreateWindowSurface(display, config, outputSurface, intArrayOf(EGL14.EGL_NONE), 0)
        check(window != EGL14.EGL_NO_SURFACE && EGL14.eglMakeCurrent(display, window, window, context))
        // 表示タイミングはTextureView側に任せ、生成側でもVSyncを待たない。
        EGL14.eglSwapInterval(display, 0)
        val vertex = compile(GLES20.GL_VERTEX_SHADER, VERTEX)
        val fragment = try {
            compile(GLES20.GL_FRAGMENT_SHADER, FRAGMENT)
        } catch (error: Exception) {
            GLES20.glDeleteShader(vertex)
            throw error
        }
        try {
            program = GLES20.glCreateProgram()
            GLES20.glAttachShader(program, vertex)
            GLES20.glAttachShader(program, fragment)
            GLES20.glLinkProgram(program)
            val linked = IntArray(1)
            GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linked, 0)
            check(linked[0] != 0) { GLES20.glGetProgramInfoLog(program) }
        } finally {
            GLES20.glDeleteShader(vertex)
            GLES20.glDeleteShader(fragment)
        }
        positionLocation = GLES20.glGetAttribLocation(program, "position")
        uvLocation = GLES20.glGetAttribLocation(program, "uv")
        matrixLocation = GLES20.glGetUniformLocation(program, "textureMatrix")
        colorLocation = GLES20.glGetUniformLocation(program, "colorSettings")
        gradeLocations = listOf("gradeShadows", "gradeMidtones", "gradeHighlights", "gradeGlobal", "gradeSettings")
            .map { GLES20.glGetUniformLocation(program, it) }.toIntArray()
        mixerEnabledLocation = GLES20.glGetUniformLocation(program, "mixerEnabled")
        mixerBandLocations = IntArray(8) { index -> GLES20.glGetUniformLocation(program, "mixerBand$index") }
        toneLocation = GLES20.glGetUniformLocation(program, "toneSettings")
        lookOffsetLocation = GLES20.glGetUniformLocation(program, "lookOffsets")
        effectLocation = GLES20.glGetUniformLocation(program, "effects")
        clipEffectLocation = GLES20.glGetUniformLocation(program, "clipEffect")
        clipSampleBoundsLocation = GLES20.glGetUniformLocation(program, "clipSampleBounds")
        clipEffectParams0Location = GLES20.glGetUniformLocation(program, "clipEffectParams0")
        clipEffectParams1Location = GLES20.glGetUniformLocation(program, "clipEffectParams1")
        clipEffectParams2Location = GLES20.glGetUniformLocation(program, "clipEffectParams2")
        clipEffectParams3Location = GLES20.glGetUniformLocation(program, "clipEffectParams3")
        cropTransformLocation = GLES20.glGetUniformLocation(program, "cropTransform")
        resolutionLocation = GLES20.glGetUniformLocation(program, "resolution")
        outputAlphaLocation = GLES20.glGetUniformLocation(program, "outputAlpha")
        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        texture = textures[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        decoderTexture = SurfaceTexture(texture).apply {
            setDefaultBufferSize(sourceWidth.coerceAtLeast(2), sourceHeight.coerceAtLeast(2))
            setOnFrameAvailableListener({ newFrame = true; queueDraw() }, handler)
        }
        decoderSurface = Surface(decoderTexture)
        check(GLES20.glGetError() == GLES20.GL_NO_ERROR)
    }

    private fun draw() {
        GLES20.glViewport(0, 0, width.coerceAtLeast(1), height.coerceAtLeast(1))
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        vertices.position(0)
        GLES20.glVertexAttribPointer(positionLocation, 2, GLES20.GL_FLOAT, false, 16, vertices)
        vertices.position(2)
        GLES20.glVertexAttribPointer(uvLocation, 2, GLES20.GL_FLOAT, false, 16, vertices)
        GLES20.glEnableVertexAttribArray(positionLocation)
        GLES20.glEnableVertexAttribArray(uvLocation)
        GLES20.glUniformMatrix4fv(matrixLocation, 1, false, matrix, 0)
        GLES20.glUniform3f(colorLocation, brightness, saturation, contrast)
        GLES20.glUniform3f(toneLocation, shadows, midtones, highlights)
        gradeVectors.forEachIndexed { index, value -> GLES20.glUniform4fv(gradeLocations[index], 1, value, 0) }
        GLES20.glUniform4f(gradeLocations[4], grading.blending, grading.balance, 0f, if (grading.isIdentity) 0f else 1f)
        GLES20.glUniform1f(mixerEnabledLocation, if (mixer.isIdentity) 0f else 1f)
        for (bandIndex in 0 until 8) {
            val b = mixer.bands[bandIndex]
            GLES20.glUniform4f(mixerBandLocations[bandIndex], b.hue, b.saturation, b.luminance, 0f)
        }
        GLES20.glUniform2f(lookOffsetLocation, uOffset, vOffset)
        GLES20.glUniform2f(effectLocation, vignette, grain)
        val motion = clipEffect.get()
        val spec = filmClipEffectDescriptor(motion.effect).shader
        GLES20.glUniform4f(clipEffectLocation, motion.effect.ordinal.toFloat(), motion.intensity, motion.seconds, motion.spatialScale)
        val bounds = motion.sampleBounds
        GLES20.glUniform4f(clipSampleBoundsLocation, bounds.left, 1f - bounds.bottom, bounds.right, 1f - bounds.top)
        GLES20.glUniform4f(clipEffectParams0Location, spec.family.id.toFloat(), spec.blurAxisX, spec.blurAxisY, spec.prismShift)
        GLES20.glUniform4f(clipEffectParams1Location, spec.glowBoost, spec.focusRadius, spec.scanlineStrength, spec.vignetteBias)
        GLES20.glUniform4f(
            clipEffectParams2Location,
            spec.tintR,
            spec.tintG,
            spec.tintB,
            if (spec.family == FilmClipEffectFamily.Glow) spec.edgeEmphasis else spec.cellPattern.toFloat(),
        )
        GLES20.glUniform4f(clipEffectParams3Location, spec.motionFreq, spec.motionAmp, spec.motionMode.toFloat(), spec.blockScale)
        GLES20.glUniform4f(cropTransformLocation, panX, panY, zoom, straightenRad)
        GLES20.glUniform2f(resolutionLocation, width.coerceAtLeast(1).toFloat(), height.coerceAtLeast(1).toFloat())
        val visible = outputVisible.get()
        GLES20.glUniform1f(outputAlphaLocation, if (visible) opacity else 0f)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        check(EGL14.eglSwapBuffers(display, window)) { "映像面を更新できませんでした" }
        if (firstOutput) { firstOutput = false; onTrace?.invoke("gl-first-output") }
        if (tracedOutputVisible != visible) { tracedOutputVisible = visible; onTrace?.invoke("gl-output-queued:$visible") }
    }

    private fun compile(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val message = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            error(message)
        }
        return shader
    }

    private fun release() {
        handler.removeCallbacks(drawTask)
        decoderTexture?.setOnFrameAvailableListener(null)
        decoderSurface?.release()
        decoderSurface = null
        decoderTexture?.release()
        decoderTexture = null
        if (display != EGL14.EGL_NO_DISPLAY) {
            if (context != EGL14.EGL_NO_CONTEXT) {
                if (program != 0) GLES20.glDeleteProgram(program)
                if (texture != 0) GLES20.glDeleteTextures(1, intArrayOf(texture), 0)
            }
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, window)
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread()
            FilmPreviewEglDisplay.release(display)
            display = EGL14.EGL_NO_DISPLAY
        }
        outputSurface?.release()
        outputSurface = null
    }
}

private data class GlColorState(
    val brightness: Float,
    val saturation: Float,
    val contrast: Float,
    val uOffset: Float,
    val vOffset: Float,
    val vignette: Float,
    val grain: Float,
    val shadows: Float,
    val midtones: Float,
    val highlights: Float,
    val opacity: Float,
    val panX: Float,
    val panY: Float,
    val zoom: Float,
    val straightenRad: Float,
    val grading: PhotoColorGrading = PhotoColorGrading(),
    val mixer: PhotoColorMixer = PhotoColorMixer(),
)

/** 複数動画面の一つを閉じても、残りの共有Displayを終了しない。 */
private object FilmPreviewEglDisplay {
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var users = 0

    @Synchronized fun acquire(): EGLDisplay {
        if (users == 0) {
            val next = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            check(next != EGL14.EGL_NO_DISPLAY)
            val version = IntArray(2)
            check(EGL14.eglInitialize(next, version, 0, version, 1))
            display = next
        }
        users++
        return display
    }

    @Synchronized fun release(value: EGLDisplay) {
        check(users > 0 && value == display)
        users--
        if (users == 0) {
            EGL14.eglTerminate(display)
            display = EGL14.EGL_NO_DISPLAY
        }
    }
}

private const val VERTEX = """
attribute vec2 position;
attribute vec2 uv;
uniform mat4 textureMatrix;
varying vec2 coordinate;
varying vec2 screenCoordinate;
void main() {
    gl_Position=vec4(position,0.0,1.0);
    screenCoordinate=uv;
    coordinate=(textureMatrix*vec4(uv,0.0,1.0)).xy;
}
"""

// 透明時も採色・補正まで通し、初めて表示するフレームへのGPU準備の集中を避ける。
// AGSL版と同じBT.601 SDR近似を、外部動画テクスチャへ適用する。
private val FRAGMENT = """
#extension GL_OES_EGL_image_external : require
precision highp float;
${filmGradingShader("vec3", "vec4")}
${filmColorMixerShader("vec3", "vec4")}
uniform samplerExternalOES video;
uniform vec3 colorSettings;
uniform vec3 toneSettings;
uniform vec2 lookOffsets;
uniform vec2 effects;
uniform vec4 clipEffect;
uniform vec4 clipSampleBounds;
uniform vec4 clipEffectParams0;
uniform vec4 clipEffectParams1;
uniform vec4 clipEffectParams2;
uniform vec4 clipEffectParams3;
uniform vec4 cropTransform;
uniform vec2 resolution;
uniform mat4 textureMatrix;
uniform float outputAlpha;
varying vec2 coordinate;
varying vec2 screenCoordinate;
vec2 videoUv(vec2 point) {
    return (textureMatrix*vec4(clamp(point,0.0,1.0),0.0,1.0)).xy;
}
vec2 applyCrop2d(vec2 uv) {
    float panX=cropTransform.x;
    float panY=cropTransform.y;
    float zoom=max(1.0,cropTransform.z);
    float angle=cropTransform.w;
    if (zoom==1.0 && panX==0.0 && panY==0.0 && angle==0.0) return uv;
    float aspect=resolution.x/max(1.0,resolution.y);
    vec2 d=uv-vec2(0.5);
    if (angle!=0.0) {
        float c=cos(-angle);
        float s=sin(-angle);
        d.x*=aspect;
        d.y=-d.y;
        d=vec2(d.x*c-d.y*s,d.x*s+d.y*c);
        d.y=-d.y;
        d.x/=aspect;
    }
    return vec2(0.5)+d/zoom+vec2(panX,-panY)*0.5*(1.0-1.0/zoom);
}
void main() {
    float family=clipEffectParams0.x;
    float intensity=clipEffect.y;
    float t=clipEffect.z;
    float spatialScale=clipEffect.w;
    float prismShift=clipEffectParams0.w;
    float glowBoost=clipEffectParams1.x;
    float focusRadius=clipEffectParams1.y;
    float scanlineStrength=clipEffectParams1.z;
    float vignetteBias=clipEffectParams1.w;
    vec3 effectTint=clipEffectParams2.xyz;
    float cellOrEdge=clipEffectParams2.w;
    float motionFreq=clipEffectParams3.x;
    float motionAmp=clipEffectParams3.y;
    float motionMode=clipEffectParams3.z;
    float blockScale=clipEffectParams3.w;

    vec2 baseUv=applyCrop2d(screenCoordinate);
    vec2 offset=vec2(0.0);
    float shift=0.0;
    float prism=prismShift*intensity;
    float topDownY=1.0-baseUv.y;

    if (intensity>0.0) {
        if (family==10.0) {
            float z=1.0;
            if (motionMode==1.0) z=1.0+motionAmp*intensity*min(1.0,t/2.0);
            else if (motionMode==2.0) z=1.0+motionAmp*intensity*(0.5+0.5*sin(motionFreq*t));
            else z=1.0+motionAmp*intensity*max(0.0,1.0-t/2.0);
            baseUv=vec2(0.5)+(baseUv-vec2(0.5))/max(0.01,z);
        } else if (family==9.0) {
            if (motionMode==1.0) {
                offset=intensity*vec2(0.025*sin(43.0*t),-0.018*sin(31.0*t));
            } else if (motionMode==2.0) {
                float decay=exp(-mod(t,0.8)*5.0);
                offset=intensity*decay*vec2(motionAmp*sin(motionFreq*t),-motionAmp*0.75*cos(47.0*t));
            } else {
                float pulse=0.5+0.5*sin(6.283*t);
                offset=intensity*pulse*vec2(motionAmp*sin(motionFreq*t),-motionAmp*0.75*cos(13.0*t));
            }
        } else if (family==8.0) {
            if (motionMode==1.0) {
                if (mod(t,0.37)<0.12) {
                    shift=motionAmp*intensity*sin(motionFreq*t+floor(topDownY*12.0));
                    offset.x=shift;
                } else {
                    prism=0.0;
                }
            } else if (motionMode==2.0) {
                if (mod(t,0.29)<0.14) {
                    shift=motionAmp*intensity*sin(motionFreq*t+floor(topDownY*16.0));
                    offset.x=shift;
                    prism=shift;
                } else {
                    prism=0.0;
                }
            } else if (motionMode==3.0) {
                prism=prismShift*intensity*sin(motionFreq*t);
            } else if (motionMode==4.0) {
                prism=(mod(t,0.24)<0.10) ? prismShift*intensity*sin(motionFreq*t) : 0.0;
            } else {
                prism=prismShift*intensity*(0.5+0.5*sin(motionFreq*t));
            }
        }
    } else {
        prism=0.0;
    }

    vec2 samplePoint=baseUv+offset;
    vec2 sampleUv=(intensity==0.0 && cropTransform.z==1.0 && cropTransform.x==0.0 && cropTransform.y==0.0 && cropTransform.w==0.0)
        ? coordinate : videoUv(samplePoint);
    vec4 source=texture2D(video,sampleUv);
    float cellEdgeDarken=1.0;

    if (intensity>0.0 && family==6.0) {
        if (cellOrEdge==2.0) {
            vec2 px=samplePoint*resolution;
            vec2 refractDelta=min(resolution.x,resolution.y)*0.014*intensity*vec2(
                sin(px.x*0.25+px.y*0.18),
                cos(px.y*0.25-px.x*0.18)
            )/resolution;
            source=texture2D(video,videoUv(samplePoint+refractDelta));
        } else {
            float block=clamp(floor($FILM_PIXEL_BLOCK_RATIO*blockScale*min(resolution.x,resolution.y)*spatialScale*intensity+0.5),1.0,$FILM_PIXEL_BLOCK_MAX);
            vec2 lower=clipSampleBounds.xy;
            vec2 upper=clipSampleBounds.zw;
            vec2 stepSize=block/resolution;
            vec2 inset=min(0.5/resolution,(upper-lower)*0.5);
            vec2 clampedPt=clamp(samplePoint,lower+inset,upper-inset);
            if (cellOrEdge==4.0) {
                float rowIndex=floor((clampedPt.y-lower.y)/stepSize.y);
                float rowOffset=mod(rowIndex,2.0)*(stepSize.x*0.5);
                vec2 start=lower+vec2(floor((clampedPt.x-lower.x+rowOffset)/stepSize.x)*stepSize.x-rowOffset,rowIndex*stepSize.y);
                vec2 center=(start+min(start+stepSize,upper))*0.5;
                source=texture2D(video,videoUv(center));
            } else {
                vec2 start=lower+floor((clampedPt-lower)/stepSize)*stepSize;
                vec2 center=(start+min(start+stepSize,upper))*0.5;
                source=texture2D(video,videoUv(center));
                if (cellOrEdge==3.0) {
                    vec2 inCell=mod((clampedPt-lower)*resolution,block);
                    if (inCell.x<2.0 || inCell.y<2.0) cellEdgeDarken=1.0-0.55*intensity;
                }
            }
        }
    } else if (intensity>0.0 && (family==1.0 || family==2.0 || family==3.0 || family==4.0)) {
        // 3点ガウス求積でボックス・ガウスぼかしを近似し、枠外の座標は反射する。
        bool gaussian=family==2.0 || family==3.0;
        float strength=(family==4.0 && cellOrEdge==0.0) ? 1.0 : intensity;
        float baseRatio=gaussian ? $FILM_BLUR_RADIUS_RATIO : $FILM_BLUR_PREVIEW_SAMPLE_RATIO;
        vec2 stepSize=baseRatio*strength*spatialScale*min(resolution.x,resolution.y)/resolution;
        stepSize.x*=clipEffectParams0.y;
        stepSize.y*=clipEffectParams0.z;
        vec2 lower=clipSampleBounds.xy;
        vec2 upper=clipSampleBounds.zw;
        vec2 span=upper-lower;
        vec2 inset=min(0.5/resolution,0.5*span);
        vec4 samples=vec4(0.0);
        for (int y=-1; y<=1; ++y) {
            for (int x=-1; x<=1; ++x) {
                vec2 point=samplePoint+vec2(float(x),float(y))*stepSize;
                point=lower+span-abs(span-mod(point-lower,2.0*span));
                point=clamp(point,lower+inset,upper-inset);
                float weightX=gaussian ? (x==0 ? 2.0/3.0 : 1.0/6.0) : (x==0 ? 4.0/9.0 : 5.0/18.0);
                float weightY=gaussian ? (y==0 ? 2.0/3.0 : 1.0/6.0) : (y==0 ? 4.0/9.0 : 5.0/18.0);
                samples+=texture2D(video,videoUv(point))*weightX*weightY;
            }
        }
        if (family==4.0) {
            if (cellOrEdge>0.0) {
                vec3 edge=abs(source.rgb-samples.rgb)*1.8*intensity;
                source.rgb=min(vec3(1.0),source.rgb+edge+effectTint*length(edge)*0.4);
            } else {
                float halo=max(0.0,dot(samples.rgb,vec3(0.299,0.587,0.114))-134.0/219.0)*glowBoost*intensity;
                source.rgb=min(vec3(1.0),source.rgb+vec3(halo)+effectTint*halo*0.65);
            }
        } else if (family==3.0) {
            float lumaSample=dot(samples.rgb,vec3(0.299,0.587,0.114));
            float sparkle=max(0.0,lumaSample-0.55)*glowBoost*intensity;
            source.rgb=min(vec3(1.0),samples.rgb+vec3(sparkle)+effectTint*intensity*0.25);
        } else if (focusRadius>0.0) {
            float dist=length(baseUv-vec2(0.5));
            float weight=clamp((dist-focusRadius)/max(0.05,focusRadius),0.0,1.0);
            source=mix(source,samples,weight);
        } else {
            source=samples;
        }
    }

    bool needColorPass=(prism!=0.0 || cellEdgeDarken!=1.0 || (intensity>0.0 && (family==5.0 || family==7.0 || vignetteBias>0.0)) ||
        colorSettings.x!=0.0 || colorSettings.y!=1.0 || colorSettings.z!=1.0 || toneSettings!=vec3(0.0) || gradeSettings.w!=0.0 || mixerEnabled!=0.0 ||
        lookOffsets.x!=0.0 || lookOffsets.y!=0.0 || effects.x!=0.0 || effects.y!=0.0);
    if (!needColorPass) {
        gl_FragColor=source*outputAlpha;
        return;
    }

    vec3 rgb=source.rgb*cellEdgeDarken;
    float y=16.0+219.0*dot(rgb,vec3(0.299,0.587,0.114));
    // 色差を輝度と別の位置から読み、書き出しと同じ方向にずらす。
    vec3 cbSource=rgb;
    vec3 crSource=rgb;
    if (prism!=0.0) {
        cbSource=texture2D(video,videoUv(samplePoint+vec2(1.5*prism,0.0))).rgb;
        crSource=texture2D(video,videoUv(samplePoint-vec2(prism,0.0))).rgb;
    }
    float u=128.0+224.0*dot(cbSource,vec3(-0.168736,-0.331264,0.5));
    float v=128.0+224.0*dot(crSource,vec3(0.5,-0.418688,-0.081312));
    y=floor(clamp((y-125.5)*colorSettings.z+125.5+colorSettings.x*255.0,0.0,255.0));
    float tone=y/255.0;
    y=clamp(y+toneSettings.x*64.0*(1.0-tone)*(1.0-tone)+toneSettings.z*64.0*tone*tone+toneSettings.y*32.0*4.0*tone*(1.0-tone),0.0,255.0);
    u=floor(clamp((u-128.0)*colorSettings.y+128.0+lookOffsets.x,0.0,255.0));
    v=floor(clamp((v-128.0)*colorSettings.y+128.0+lookOffsets.y,0.0,255.0));
    float luma=(y-16.0)/219.0;
    float cb=(u-128.0)/224.0;
    float cr=(v-128.0)/224.0;
    vec3 result=clamp(vec3(luma+1.402*cr,luma-0.344136*cb-0.714136*cr,luma+1.772*cb),0.0,1.0);

    result=applyFilmColorMixer(result);
    result=applyFilmGrading(result);
    if (intensity>0.0) {
        if (family==5.0) {
            float wave=(0.35+0.65*max(0.0,sin(motionFreq*t+baseUv.x*2.2-topDownY*1.4)))*(1.0-0.4*baseUv.x);
            result=clamp(result+effectTint*intensity*wave*(0.6+glowBoost),0.0,1.0);
        } else if (family==7.0) {
            float scan=0.5+0.5*sin(gl_FragCoord.y*1.5);
            result*=1.0-scanlineStrength*intensity*0.45*scan;
            if (motionMode==3.0) {
                float mono=dot(result,vec3(0.299,0.587,0.114));
                result=mix(result,vec3(mono*0.45,mono*1.05,mono*0.70),intensity*0.75);
            }
            result=clamp(result+effectTint*intensity*0.35,0.0,1.0);
        }
    }

    float distanceFromCenter=length(screenCoordinate-vec2(0.5));
    float edge=clamp((distanceFromCenter-0.35)/0.5,0.0,1.0);
    float totalVignette=clamp(effects.x+vignetteBias*intensity,0.0,1.0);
    result*=1.0-totalVignette*edge*edge*(3.0-2.0*edge);
    float noise=fract(sin(dot(gl_FragCoord.xy,vec2(12.9898,78.233)))*43758.5453)-0.5;
    result=clamp(result+vec3(noise*effects.y*0.28),0.0,1.0);
    gl_FragColor=vec4(result,source.a)*outputAlpha;
}
"""

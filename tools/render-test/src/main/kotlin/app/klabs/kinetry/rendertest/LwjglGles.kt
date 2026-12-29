package app.klabs.kinetry.rendertest

import app.klabs.kinetry.core.render3d.Gles
import org.lwjgl.egl.EGL10
import org.lwjgl.egl.EGL12
import org.lwjgl.opengles.GLES
import org.lwjgl.opengles.GLES20
import org.lwjgl.opengles.GLES30
import org.lwjgl.system.Configuration
import org.lwjgl.system.MemoryStack
import java.nio.Buffer
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import java.nio.ShortBuffer

/** [Gles] over LWJGL's GLES bindings (Mesa's libGLESv2 on CI). Test tool only. */
class LwjglGles : Gles {
    override fun getError() = GLES20.glGetError()
    override fun getString(name: Int): String? = GLES20.glGetString(name)
    override fun getInteger(name: Int) = GLES20.glGetInteger(name)

    override fun createShader(type: Int) = GLES20.glCreateShader(type)
    override fun shaderSource(shader: Int, source: String) = GLES20.glShaderSource(shader, source)
    override fun compileShader(shader: Int) = GLES20.glCompileShader(shader)
    override fun getShaderCompiled(shader: Int) = GLES20.glGetShaderi(shader, GLES20.GL_COMPILE_STATUS) != 0
    override fun getShaderInfoLog(shader: Int): String = GLES20.glGetShaderInfoLog(shader)
    override fun deleteShader(shader: Int) = GLES20.glDeleteShader(shader)
    override fun createProgram() = GLES20.glCreateProgram()
    override fun attachShader(program: Int, shader: Int) = GLES20.glAttachShader(program, shader)
    override fun linkProgram(program: Int) = GLES20.glLinkProgram(program)
    override fun getProgramLinked(program: Int) = GLES20.glGetProgrami(program, GLES20.GL_LINK_STATUS) != 0
    override fun getProgramInfoLog(program: Int): String = GLES20.glGetProgramInfoLog(program)
    override fun deleteProgram(program: Int) = GLES20.glDeleteProgram(program)
    override fun useProgram(program: Int) = GLES20.glUseProgram(program)
    override fun getUniformLocation(program: Int, name: String) = GLES20.glGetUniformLocation(program, name)

    override fun uniform1i(loc: Int, v: Int) = GLES20.glUniform1i(loc, v)
    override fun uniform1f(loc: Int, v: Float) = GLES20.glUniform1f(loc, v)
    override fun uniform2f(loc: Int, x: Float, y: Float) = GLES20.glUniform2f(loc, x, y)
    override fun uniform3f(loc: Int, x: Float, y: Float, z: Float) = GLES20.glUniform3f(loc, x, y, z)
    override fun uniform4f(loc: Int, x: Float, y: Float, z: Float, w: Float) = GLES20.glUniform4f(loc, x, y, z, w)
    override fun uniform3fv(loc: Int, count: Int, v: FloatArray) = GLES20.glUniform3fv(loc, v.copyOf(3 * count))
    override fun uniform4fv(loc: Int, count: Int, v: FloatArray) = GLES20.glUniform4fv(loc, v.copyOf(4 * count))
    override fun uniformMatrix4fv(loc: Int, m: FloatArray, offset: Int) = GLES20.glUniformMatrix4fv(loc, false, m.copyOfRange(offset, offset + 16))

    override fun genBuffer() = GLES20.glGenBuffers()
    override fun deleteBuffer(id: Int) = GLES20.glDeleteBuffers(id)
    override fun bindBuffer(target: Int, id: Int) = GLES20.glBindBuffer(target, id)
    override fun bufferData(target: Int, size: Int, data: Buffer?, usage: Int) = when (data) {
        null -> GLES20.glBufferData(target, size.toLong(), usage)
        is ByteBuffer -> GLES20.glBufferData(target, data, usage)
        is FloatBuffer -> GLES20.glBufferData(target, data, usage)
        is ShortBuffer -> GLES20.glBufferData(target, data, usage)
        else -> error("buffer type ${data.javaClass}")
    }
    override fun bufferSubData(target: Int, offset: Int, size: Int, data: Buffer) = when (data) {
        is ByteBuffer -> GLES20.glBufferSubData(target, offset.toLong(), data)
        is FloatBuffer -> GLES20.glBufferSubData(target, offset.toLong(), data)
        is ShortBuffer -> GLES20.glBufferSubData(target, offset.toLong(), data)
        else -> error("buffer type ${data.javaClass}")
    }

    override fun genVertexArray() = GLES30.glGenVertexArrays()
    override fun deleteVertexArray(id: Int) = GLES30.glDeleteVertexArrays(id)
    override fun bindVertexArray(id: Int) = GLES30.glBindVertexArray(id)
    override fun enableVertexAttribArray(index: Int) = GLES20.glEnableVertexAttribArray(index)
    override fun vertexAttribPointer(index: Int, size: Int, type: Int, normalized: Boolean, stride: Int, offset: Int) =
        GLES20.glVertexAttribPointer(index, size, type, normalized, stride, offset.toLong())

    override fun genTexture() = GLES20.glGenTextures()
    override fun deleteTexture(id: Int) = GLES20.glDeleteTextures(id)
    override fun activeTexture(unit: Int) = GLES20.glActiveTexture(unit)
    override fun bindTexture(target: Int, id: Int) = GLES20.glBindTexture(target, id)
    override fun texParameteri(target: Int, name: Int, value: Int) = GLES20.glTexParameteri(target, name, value)
    override fun texImage2D(target: Int, level: Int, internalFormat: Int, width: Int, height: Int, format: Int, type: Int, data: Buffer?) =
        GLES20.glTexImage2D(target, level, internalFormat, width, height, 0, format, type, data as ByteBuffer?)
    override fun compressedTexImage2D(target: Int, level: Int, internalFormat: Int, width: Int, height: Int, data: Buffer) =
        GLES20.glCompressedTexImage2D(target, level, internalFormat, width, height, 0, data as ByteBuffer)

    override fun genFramebuffer() = GLES20.glGenFramebuffers()
    override fun deleteFramebuffer(id: Int) = GLES20.glDeleteFramebuffers(id)
    override fun bindFramebuffer(target: Int, id: Int) = GLES20.glBindFramebuffer(target, id)
    override fun framebufferTexture2D(target: Int, attachment: Int, texTarget: Int, texture: Int, level: Int) =
        GLES20.glFramebufferTexture2D(target, attachment, texTarget, texture, level)
    override fun framebufferRenderbuffer(target: Int, attachment: Int, rbTarget: Int, renderbuffer: Int) =
        GLES20.glFramebufferRenderbuffer(target, attachment, rbTarget, renderbuffer)
    override fun checkFramebufferStatus(target: Int) = GLES20.glCheckFramebufferStatus(target)
    override fun genRenderbuffer() = GLES20.glGenRenderbuffers()
    override fun deleteRenderbuffer(id: Int) = GLES20.glDeleteRenderbuffers(id)
    override fun bindRenderbuffer(target: Int, id: Int) = GLES20.glBindRenderbuffer(target, id)
    override fun renderbufferStorageMultisample(target: Int, samples: Int, internalFormat: Int, width: Int, height: Int) =
        GLES30.glRenderbufferStorageMultisample(target, samples, internalFormat, width, height)
    override fun blitFramebuffer(x0: Int, y0: Int, x1: Int, y1: Int, dx0: Int, dy0: Int, dx1: Int, dy1: Int, mask: Int, filter: Int) =
        GLES30.glBlitFramebuffer(x0, y0, x1, y1, dx0, dy0, dx1, dy1, mask, filter)

    override fun viewport(x: Int, y: Int, w: Int, h: Int) = GLES20.glViewport(x, y, w, h)
    override fun clearColor(r: Float, g: Float, b: Float, a: Float) = GLES20.glClearColor(r, g, b, a)
    override fun clear(mask: Int) = GLES20.glClear(mask)
    override fun enable(cap: Int) = GLES20.glEnable(cap)
    override fun disable(cap: Int) = GLES20.glDisable(cap)
    override fun depthFunc(func: Int) = GLES20.glDepthFunc(func)
    override fun depthMask(on: Boolean) = GLES20.glDepthMask(on)
    override fun colorMask(r: Boolean, g: Boolean, b: Boolean, a: Boolean) = GLES20.glColorMask(r, g, b, a)
    override fun cullFace(mode: Int) = GLES20.glCullFace(mode)
    override fun frontFace(mode: Int) = GLES20.glFrontFace(mode)
    override fun blendFunc(src: Int, dst: Int) = GLES20.glBlendFunc(src, dst)
    override fun blendEquation(mode: Int) = GLES20.glBlendEquation(mode)
    override fun drawArrays(mode: Int, first: Int, count: Int) = GLES20.glDrawArrays(mode, first, count)
    override fun drawElements(mode: Int, count: Int, type: Int, offset: Int) = GLES20.glDrawElements(mode, count, type, offset.toLong())
    override fun readPixels(x: Int, y: Int, w: Int, h: Int, out: Buffer) =
        GLES20.glReadPixels(x, y, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, out as ByteBuffer)
}

/** A headless GLES 3 context on Mesa (EGL_PLATFORM=surfaceless): a 16x16 pbuffer, or no surface at all. */
object HeadlessEgl {
    private const val EGL_OPENGL_ES3_BIT = 0x40
    private const val EGL_OPENGL_ES_API = 0x30A0
    private const val EGL_RENDERABLE_TYPE = 0x3040

    fun start(): String {
        Configuration.EGL_LIBRARY_NAME.set(System.getenv("KT_EGL_LIB") ?: "libEGL.so.1")
        Configuration.OPENGLES_LIBRARY_NAME.set(System.getenv("KT_GLES_LIB") ?: "libGLESv2.so.2")
        MemoryStack.stackPush().use { s ->
            val dpy = EGL10.eglGetDisplay(0L /* EGL_DEFAULT_DISPLAY */)
            check(dpy != 0L) { "eglGetDisplay failed" }
            val maj = s.mallocInt(1); val min = s.mallocInt(1)
            check(EGL10.eglInitialize(dpy, maj, min)) { "eglInitialize: 0x${Integer.toHexString(EGL10.eglGetError())}" }
            check(EGL12.eglBindAPI(EGL_OPENGL_ES_API)) { "eglBindAPI" }
            fun choose(pbuffer: Boolean): Long {
                val attrs = if (pbuffer) s.ints(
                    EGL10.EGL_SURFACE_TYPE, EGL10.EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
                    EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8, EGL10.EGL_NONE,
                ) else s.ints(EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL10.EGL_NONE)
                val cfg = s.mallocPointer(1); val n = s.mallocInt(1)
                if (!EGL10.eglChooseConfig(dpy, attrs, cfg, n) || n[0] < 1) return 0L
                return cfg[0]
            }
            var config = choose(true)
            val pbuffer = config != 0L
            if (!pbuffer) config = choose(false)
            check(config != 0L) { "no GLES 3 EGL config" }
            val ctx = EGL10.eglCreateContext(dpy, config, EGL10.EGL_NO_CONTEXT, s.ints(0x3098 /* EGL_CONTEXT_CLIENT_VERSION */, 3, EGL10.EGL_NONE))
            check(ctx != 0L) { "eglCreateContext: 0x${Integer.toHexString(EGL10.eglGetError())}" }
            val surf = if (pbuffer) EGL10.eglCreatePbufferSurface(dpy, config, s.ints(EGL10.EGL_WIDTH, 16, EGL10.EGL_HEIGHT, 16, EGL10.EGL_NONE)) else EGL10.EGL_NO_SURFACE
            check(EGL10.eglMakeCurrent(dpy, surf, surf, ctx)) { "eglMakeCurrent: 0x${Integer.toHexString(EGL10.eglGetError())}" }
            GLES.createCapabilities()
            return "EGL ${maj[0]}.${min[0]}, ${GLES20.glGetString(GLES20.GL_RENDERER)}, ${GLES20.glGetString(GLES20.GL_VERSION)}" +
                (if (pbuffer) ", pbuffer" else ", surfaceless")
        }
    }
}

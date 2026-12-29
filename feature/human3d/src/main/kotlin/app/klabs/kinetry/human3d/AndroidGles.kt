package app.klabs.kinetry.human3d

import android.opengl.GLES30
import app.klabs.kinetry.core.render3d.Gles
import java.nio.Buffer

/** [Gles] over `android.opengl.GLES30`. Single-int out parameters reuse one array, so nothing allocates per call. */
class AndroidGles : Gles {
    private val one = IntArray(1)

    override fun getError() = GLES30.glGetError()
    override fun getString(name: Int): String? = GLES30.glGetString(name)
    override fun getInteger(name: Int): Int { GLES30.glGetIntegerv(name, one, 0); return one[0] }

    override fun createShader(type: Int) = GLES30.glCreateShader(type)
    override fun shaderSource(shader: Int, source: String) = GLES30.glShaderSource(shader, source)
    override fun compileShader(shader: Int) = GLES30.glCompileShader(shader)
    override fun getShaderCompiled(shader: Int): Boolean { GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, one, 0); return one[0] != 0 }
    override fun getShaderInfoLog(shader: Int): String = GLES30.glGetShaderInfoLog(shader) ?: ""
    override fun deleteShader(shader: Int) = GLES30.glDeleteShader(shader)
    override fun createProgram() = GLES30.glCreateProgram()
    override fun attachShader(program: Int, shader: Int) = GLES30.glAttachShader(program, shader)
    override fun linkProgram(program: Int) = GLES30.glLinkProgram(program)
    override fun getProgramLinked(program: Int): Boolean { GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, one, 0); return one[0] != 0 }
    override fun getProgramInfoLog(program: Int): String = GLES30.glGetProgramInfoLog(program) ?: ""
    override fun deleteProgram(program: Int) = GLES30.glDeleteProgram(program)
    override fun useProgram(program: Int) = GLES30.glUseProgram(program)
    override fun getUniformLocation(program: Int, name: String) = GLES30.glGetUniformLocation(program, name)

    override fun uniform1i(loc: Int, v: Int) = GLES30.glUniform1i(loc, v)
    override fun uniform1f(loc: Int, v: Float) = GLES30.glUniform1f(loc, v)
    override fun uniform2f(loc: Int, x: Float, y: Float) = GLES30.glUniform2f(loc, x, y)
    override fun uniform3f(loc: Int, x: Float, y: Float, z: Float) = GLES30.glUniform3f(loc, x, y, z)
    override fun uniform4f(loc: Int, x: Float, y: Float, z: Float, w: Float) = GLES30.glUniform4f(loc, x, y, z, w)
    override fun uniform3fv(loc: Int, count: Int, v: FloatArray) = GLES30.glUniform3fv(loc, count, v, 0)
    override fun uniform4fv(loc: Int, count: Int, v: FloatArray) = GLES30.glUniform4fv(loc, count, v, 0)
    override fun uniformMatrix4fv(loc: Int, m: FloatArray, offset: Int) = GLES30.glUniformMatrix4fv(loc, 1, false, m, offset)

    override fun genBuffer(): Int { GLES30.glGenBuffers(1, one, 0); return one[0] }
    override fun deleteBuffer(id: Int) { one[0] = id; GLES30.glDeleteBuffers(1, one, 0) }
    override fun bindBuffer(target: Int, id: Int) = GLES30.glBindBuffer(target, id)
    override fun bufferData(target: Int, size: Int, data: Buffer?, usage: Int) = GLES30.glBufferData(target, size, data, usage)
    override fun bufferSubData(target: Int, offset: Int, size: Int, data: Buffer) = GLES30.glBufferSubData(target, offset, size, data)

    override fun genVertexArray(): Int { GLES30.glGenVertexArrays(1, one, 0); return one[0] }
    override fun deleteVertexArray(id: Int) { one[0] = id; GLES30.glDeleteVertexArrays(1, one, 0) }
    override fun bindVertexArray(id: Int) = GLES30.glBindVertexArray(id)
    override fun enableVertexAttribArray(index: Int) = GLES30.glEnableVertexAttribArray(index)
    override fun vertexAttribPointer(index: Int, size: Int, type: Int, normalized: Boolean, stride: Int, offset: Int) =
        GLES30.glVertexAttribPointer(index, size, type, normalized, stride, offset)

    override fun genTexture(): Int { GLES30.glGenTextures(1, one, 0); return one[0] }
    override fun deleteTexture(id: Int) { one[0] = id; GLES30.glDeleteTextures(1, one, 0) }
    override fun activeTexture(unit: Int) = GLES30.glActiveTexture(unit)
    override fun bindTexture(target: Int, id: Int) = GLES30.glBindTexture(target, id)
    override fun texParameteri(target: Int, name: Int, value: Int) = GLES30.glTexParameteri(target, name, value)
    override fun texImage2D(target: Int, level: Int, internalFormat: Int, width: Int, height: Int, format: Int, type: Int, data: Buffer?) =
        GLES30.glTexImage2D(target, level, internalFormat, width, height, 0, format, type, data)
    override fun compressedTexImage2D(target: Int, level: Int, internalFormat: Int, width: Int, height: Int, data: Buffer) =
        GLES30.glCompressedTexImage2D(target, level, internalFormat, width, height, 0, data.remaining(), data)

    override fun genFramebuffer(): Int { GLES30.glGenFramebuffers(1, one, 0); return one[0] }
    override fun deleteFramebuffer(id: Int) { one[0] = id; GLES30.glDeleteFramebuffers(1, one, 0) }
    override fun bindFramebuffer(target: Int, id: Int) = GLES30.glBindFramebuffer(target, id)
    override fun framebufferTexture2D(target: Int, attachment: Int, texTarget: Int, texture: Int, level: Int) =
        GLES30.glFramebufferTexture2D(target, attachment, texTarget, texture, level)
    override fun framebufferRenderbuffer(target: Int, attachment: Int, rbTarget: Int, renderbuffer: Int) =
        GLES30.glFramebufferRenderbuffer(target, attachment, rbTarget, renderbuffer)
    override fun checkFramebufferStatus(target: Int) = GLES30.glCheckFramebufferStatus(target)
    override fun genRenderbuffer(): Int { GLES30.glGenRenderbuffers(1, one, 0); return one[0] }
    override fun deleteRenderbuffer(id: Int) { one[0] = id; GLES30.glDeleteRenderbuffers(1, one, 0) }
    override fun bindRenderbuffer(target: Int, id: Int) = GLES30.glBindRenderbuffer(target, id)
    override fun renderbufferStorageMultisample(target: Int, samples: Int, internalFormat: Int, width: Int, height: Int) =
        GLES30.glRenderbufferStorageMultisample(target, samples, internalFormat, width, height)
    override fun blitFramebuffer(x0: Int, y0: Int, x1: Int, y1: Int, dx0: Int, dy0: Int, dx1: Int, dy1: Int, mask: Int, filter: Int) =
        GLES30.glBlitFramebuffer(x0, y0, x1, y1, dx0, dy0, dx1, dy1, mask, filter)

    override fun viewport(x: Int, y: Int, w: Int, h: Int) = GLES30.glViewport(x, y, w, h)
    override fun clearColor(r: Float, g: Float, b: Float, a: Float) = GLES30.glClearColor(r, g, b, a)
    override fun clear(mask: Int) = GLES30.glClear(mask)
    override fun enable(cap: Int) = GLES30.glEnable(cap)
    override fun disable(cap: Int) = GLES30.glDisable(cap)
    override fun depthFunc(func: Int) = GLES30.glDepthFunc(func)
    override fun depthMask(on: Boolean) = GLES30.glDepthMask(on)
    override fun colorMask(r: Boolean, g: Boolean, b: Boolean, a: Boolean) = GLES30.glColorMask(r, g, b, a)
    override fun cullFace(mode: Int) = GLES30.glCullFace(mode)
    override fun frontFace(mode: Int) = GLES30.glFrontFace(mode)
    override fun blendFunc(src: Int, dst: Int) = GLES30.glBlendFunc(src, dst)
    override fun blendEquation(mode: Int) = GLES30.glBlendEquation(mode)
    override fun drawArrays(mode: Int, first: Int, count: Int) = GLES30.glDrawArrays(mode, first, count)
    override fun drawElements(mode: Int, count: Int, type: Int, offset: Int) = GLES30.glDrawElements(mode, count, type, offset)
    override fun readPixels(x: Int, y: Int, w: Int, h: Int, out: Buffer) =
        GLES30.glReadPixels(x, y, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, out)
}

package com.pacenote.render.gl

import com.pacenote.render.Gl
import org.lwjgl.opengles.GLES20
import org.lwjgl.opengles.GLES30
import java.nio.Buffer
import java.nio.ByteBuffer

/** [Gl] on LWJGL's GLES bindings, for desktop tests. Mirrors what AndroidGl does on a phone. */
class LwjglGl : Gl {
    var drawCalls = 0
    override fun createShader(type: Int): Int = GLES20.glCreateShader(type)
    override fun shaderSource(shader: Int, source: String) = GLES20.glShaderSource(shader, source)
    override fun compileShader(shader: Int) = GLES20.glCompileShader(shader)
    override fun shaderCompiled(shader: Int): Boolean = GLES20.glGetShaderi(shader, GLES20.GL_COMPILE_STATUS) != 0
    override fun shaderInfoLog(shader: Int): String = GLES20.glGetShaderInfoLog(shader)
    override fun deleteShader(shader: Int) = GLES20.glDeleteShader(shader)
    override fun createProgram(): Int = GLES20.glCreateProgram()
    override fun attachShader(program: Int, shader: Int) = GLES20.glAttachShader(program, shader)
    override fun bindAttribLocation(program: Int, index: Int, name: String) = GLES20.glBindAttribLocation(program, index, name)
    override fun linkProgram(program: Int) = GLES20.glLinkProgram(program)
    override fun programLinked(program: Int): Boolean = GLES20.glGetProgrami(program, GLES20.GL_LINK_STATUS) != 0
    override fun programInfoLog(program: Int): String = GLES20.glGetProgramInfoLog(program)
    override fun useProgram(program: Int) = GLES20.glUseProgram(program)
    override fun deleteProgram(program: Int) = GLES20.glDeleteProgram(program)
    override fun getUniformLocation(program: Int, name: String): Int = GLES20.glGetUniformLocation(program, name)
    override fun uniform1i(location: Int, x: Int) = GLES20.glUniform1i(location, x)
    override fun uniform1f(location: Int, x: Float) = GLES20.glUniform1f(location, x)
    override fun uniform2f(location: Int, x: Float, y: Float) = GLES20.glUniform2f(location, x, y)
    override fun uniform3f(location: Int, x: Float, y: Float, z: Float) = GLES20.glUniform3f(location, x, y, z)
    override fun uniform4f(location: Int, x: Float, y: Float, z: Float, w: Float) = GLES20.glUniform4f(location, x, y, z, w)
    override fun uniformMatrix4f(location: Int, m: FloatArray) = GLES20.glUniformMatrix4fv(location, false, m)
    override fun genBuffer(): Int = GLES20.glGenBuffers()
    override fun bindBuffer(target: Int, buffer: Int) = GLES20.glBindBuffer(target, buffer)
    override fun bufferData(target: Int, sizeBytes: Int, data: Buffer?, usage: Int) {
        if (data == null) GLES20.glBufferData(target, sizeBytes.toLong(), usage)
        else GLES20.glBufferData(target, slice(data, sizeBytes), usage)
    }
    override fun bufferSubData(target: Int, offsetBytes: Int, sizeBytes: Int, data: Buffer) =
        GLES20.glBufferSubData(target, offsetBytes.toLong(), slice(data, sizeBytes))
    override fun deleteBuffer(buffer: Int) = GLES20.glDeleteBuffers(buffer)
    override fun genVertexArray(): Int = GLES30.glGenVertexArrays()
    override fun bindVertexArray(array: Int) = GLES30.glBindVertexArray(array)
    override fun deleteVertexArray(array: Int) = GLES30.glDeleteVertexArrays(array)
    override fun enableVertexAttribArray(index: Int) = GLES20.glEnableVertexAttribArray(index)
    override fun vertexAttribPointer(index: Int, size: Int, type: Int, normalized: Boolean, stride: Int, offset: Int) =
        GLES20.glVertexAttribPointer(index, size, type, normalized, stride, offset.toLong())
    override fun drawArrays(mode: Int, first: Int, count: Int) { drawCalls++; GLES20.glDrawArrays(mode, first, count) }
    override fun drawElements(mode: Int, count: Int, type: Int, offsetBytes: Int) { drawCalls++; GLES20.glDrawElements(mode, count, type, offsetBytes.toLong()) }
    override fun enable(cap: Int) = GLES20.glEnable(cap)
    override fun disable(cap: Int) = GLES20.glDisable(cap)
    override fun depthFunc(func: Int) = GLES20.glDepthFunc(func)
    override fun depthMask(flag: Boolean) = GLES20.glDepthMask(flag)
    override fun blendFunc(src: Int, dst: Int) = GLES20.glBlendFunc(src, dst)
    override fun cullFace(mode: Int) = GLES20.glCullFace(mode)
    override fun frontFace(mode: Int) = GLES20.glFrontFace(mode)
    override fun viewport(x: Int, y: Int, width: Int, height: Int) = GLES20.glViewport(x, y, width, height)
    override fun clearColor(r: Float, g: Float, b: Float, a: Float) = GLES20.glClearColor(r, g, b, a)
    override fun clear(mask: Int) = GLES20.glClear(mask)
    override fun getError(): Int = GLES20.glGetError()
    override fun blendFuncSeparate(srcRgb: Int, dstRgb: Int, srcAlpha: Int, dstAlpha: Int) =
        GLES20.glBlendFuncSeparate(srcRgb, dstRgb, srcAlpha, dstAlpha)
    override fun colorMask(r: Boolean, g: Boolean, b: Boolean, a: Boolean) = GLES20.glColorMask(r, g, b, a)
    override fun polygonOffset(factor: Float, units: Float) = GLES20.glPolygonOffset(factor, units)
    override fun getInteger(pname: Int): Int = GLES20.glGetInteger(pname)
    override fun getString(name: Int): String = GLES20.glGetString(name) ?: ""
    override fun genTexture(): Int = GLES20.glGenTextures()
    override fun deleteTexture(texture: Int) = GLES20.glDeleteTextures(texture)
    override fun activeTexture(unit: Int) = GLES20.glActiveTexture(unit)
    override fun bindTexture(target: Int, texture: Int) = GLES20.glBindTexture(target, texture)
    override fun texParameteri(target: Int, pname: Int, value: Int) = GLES20.glTexParameteri(target, pname, value)
    override fun texImage2D(target: Int, internalFormat: Int, width: Int, height: Int, format: Int, type: Int) =
        GLES20.glTexImage2D(target, 0, internalFormat, width, height, 0, format, type, null as ByteBuffer?)
    override fun genFramebuffer(): Int = GLES20.glGenFramebuffers()
    override fun deleteFramebuffer(framebuffer: Int) = GLES20.glDeleteFramebuffers(framebuffer)
    override fun bindFramebuffer(target: Int, framebuffer: Int) = GLES20.glBindFramebuffer(target, framebuffer)
    override fun framebufferTexture2D(target: Int, attachment: Int, texTarget: Int, texture: Int) =
        GLES20.glFramebufferTexture2D(target, attachment, texTarget, texture, 0)
    override fun checkFramebufferStatus(target: Int): Int = GLES20.glCheckFramebufferStatus(target)
    override fun genRenderbuffer(): Int = GLES20.glGenRenderbuffers()
    override fun deleteRenderbuffer(renderbuffer: Int) = GLES20.glDeleteRenderbuffers(renderbuffer)
    override fun bindRenderbuffer(renderbuffer: Int) = GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, renderbuffer)
    override fun renderbufferStorage(internalFormat: Int, width: Int, height: Int) =
        GLES20.glRenderbufferStorage(GLES20.GL_RENDERBUFFER, internalFormat, width, height)
    override fun framebufferRenderbuffer(target: Int, attachment: Int, renderbuffer: Int) =
        GLES20.glFramebufferRenderbuffer(target, attachment, GLES20.GL_RENDERBUFFER, renderbuffer)
    override fun invalidateFramebuffer(target: Int, attachment: Int) = GLES30.glInvalidateFramebuffer(target, attachment)

    /** The renderer only ever hands over direct byte buffers; LWJGL sizes the upload from the buffer's remaining bytes. */
    private fun slice(data: Buffer, sizeBytes: Int): ByteBuffer {
        val b = (data as ByteBuffer).duplicate()
        b.limit(b.position() + sizeBytes)
        return b
    }
}

package com.pacenote.rally.gl

import android.opengl.GLES30
import com.pacenote.render.Gl
import java.nio.Buffer

/**
 * The renderer's [Gl] on a phone: every method is the GLES 3.0 call of the same name.
 * Call only on the GL thread (the scratch array is not shared safely otherwise).
 */
class AndroidGl : Gl {
    private val one = IntArray(1)

    override fun createShader(type: Int): Int = GLES30.glCreateShader(type)
    override fun shaderSource(shader: Int, source: String) = GLES30.glShaderSource(shader, source)
    override fun compileShader(shader: Int) = GLES30.glCompileShader(shader)
    override fun shaderCompiled(shader: Int): Boolean {
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, one, 0)
        return one[0] != 0
    }
    override fun shaderInfoLog(shader: Int): String = GLES30.glGetShaderInfoLog(shader) ?: ""
    override fun deleteShader(shader: Int) = GLES30.glDeleteShader(shader)
    override fun createProgram(): Int = GLES30.glCreateProgram()
    override fun attachShader(program: Int, shader: Int) = GLES30.glAttachShader(program, shader)
    override fun bindAttribLocation(program: Int, index: Int, name: String) = GLES30.glBindAttribLocation(program, index, name)
    override fun linkProgram(program: Int) = GLES30.glLinkProgram(program)
    override fun programLinked(program: Int): Boolean {
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, one, 0)
        return one[0] != 0
    }
    override fun programInfoLog(program: Int): String = GLES30.glGetProgramInfoLog(program) ?: ""
    override fun useProgram(program: Int) = GLES30.glUseProgram(program)
    override fun deleteProgram(program: Int) = GLES30.glDeleteProgram(program)
    override fun getUniformLocation(program: Int, name: String): Int = GLES30.glGetUniformLocation(program, name)

    override fun uniform1i(location: Int, x: Int) = GLES30.glUniform1i(location, x)
    override fun uniform1f(location: Int, x: Float) = GLES30.glUniform1f(location, x)
    override fun uniform2f(location: Int, x: Float, y: Float) = GLES30.glUniform2f(location, x, y)
    override fun uniform3f(location: Int, x: Float, y: Float, z: Float) = GLES30.glUniform3f(location, x, y, z)
    override fun uniform4f(location: Int, x: Float, y: Float, z: Float, w: Float) = GLES30.glUniform4f(location, x, y, z, w)
    override fun uniformMatrix4f(location: Int, m: FloatArray) = GLES30.glUniformMatrix4fv(location, 1, false, m, 0)

    override fun genBuffer(): Int {
        GLES30.glGenBuffers(1, one, 0)
        return one[0]
    }
    override fun bindBuffer(target: Int, buffer: Int) = GLES30.glBindBuffer(target, buffer)
    override fun bufferData(target: Int, sizeBytes: Int, data: Buffer?, usage: Int) = GLES30.glBufferData(target, sizeBytes, data, usage)
    override fun bufferSubData(target: Int, offsetBytes: Int, sizeBytes: Int, data: Buffer) =
        GLES30.glBufferSubData(target, offsetBytes, sizeBytes, data)
    override fun deleteBuffer(buffer: Int) {
        one[0] = buffer
        GLES30.glDeleteBuffers(1, one, 0)
    }
    override fun genVertexArray(): Int {
        GLES30.glGenVertexArrays(1, one, 0)
        return one[0]
    }
    override fun bindVertexArray(array: Int) = GLES30.glBindVertexArray(array)
    override fun deleteVertexArray(array: Int) {
        one[0] = array
        GLES30.glDeleteVertexArrays(1, one, 0)
    }
    override fun enableVertexAttribArray(index: Int) = GLES30.glEnableVertexAttribArray(index)
    override fun vertexAttribPointer(index: Int, size: Int, type: Int, normalized: Boolean, stride: Int, offset: Int) =
        GLES30.glVertexAttribPointer(index, size, type, normalized, stride, offset)

    override fun drawArrays(mode: Int, first: Int, count: Int) = GLES30.glDrawArrays(mode, first, count)
    override fun drawElements(mode: Int, count: Int, type: Int, offsetBytes: Int) = GLES30.glDrawElements(mode, count, type, offsetBytes)

    override fun enable(cap: Int) = GLES30.glEnable(cap)
    override fun disable(cap: Int) = GLES30.glDisable(cap)
    override fun depthFunc(func: Int) = GLES30.glDepthFunc(func)
    override fun depthMask(flag: Boolean) = GLES30.glDepthMask(flag)
    override fun blendFunc(src: Int, dst: Int) = GLES30.glBlendFunc(src, dst)
    override fun cullFace(mode: Int) = GLES30.glCullFace(mode)
    override fun frontFace(mode: Int) = GLES30.glFrontFace(mode)
    override fun viewport(x: Int, y: Int, width: Int, height: Int) = GLES30.glViewport(x, y, width, height)
    override fun clearColor(r: Float, g: Float, b: Float, a: Float) = GLES30.glClearColor(r, g, b, a)
    override fun clear(mask: Int) = GLES30.glClear(mask)
    override fun getError(): Int = GLES30.glGetError()
}

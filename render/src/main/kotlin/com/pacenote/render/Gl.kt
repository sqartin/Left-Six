package com.pacenote.render

import java.nio.Buffer

/**
 * The slice of OpenGL ES 3.0 the renderer uses, so the same drawing code runs on a phone
 * (`android.opengl.GLES30`) and in a desktop test (LWJGL). Every method is one GL call; the
 * names and argument orders follow GLES with the `gl` prefix dropped. Object names are plain
 * ints, 0 meaning none.
 */
interface Gl {
    // Shaders and programs.
    fun createShader(type: Int): Int
    fun shaderSource(shader: Int, source: String)
    fun compileShader(shader: Int)
    /** True if GL_COMPILE_STATUS is set. */
    fun shaderCompiled(shader: Int): Boolean
    fun shaderInfoLog(shader: Int): String
    fun deleteShader(shader: Int)
    fun createProgram(): Int
    fun attachShader(program: Int, shader: Int)
    fun bindAttribLocation(program: Int, index: Int, name: String)
    fun linkProgram(program: Int)
    /** True if GL_LINK_STATUS is set. */
    fun programLinked(program: Int): Boolean
    fun programInfoLog(program: Int): String
    fun useProgram(program: Int)
    fun deleteProgram(program: Int)
    fun getUniformLocation(program: Int, name: String): Int

    fun uniform1i(location: Int, x: Int)
    fun uniform1f(location: Int, x: Float)
    fun uniform2f(location: Int, x: Float, y: Float)
    fun uniform3f(location: Int, x: Float, y: Float, z: Float)
    fun uniform4f(location: Int, x: Float, y: Float, z: Float, w: Float)
    /** One column-major 4x4 matrix: the first 16 floats of [m]. */
    fun uniformMatrix4f(location: Int, m: FloatArray)

    // Buffers and vertex arrays.
    fun genBuffer(): Int
    fun bindBuffer(target: Int, buffer: Int)
    /** [data] may be null to only allocate; otherwise [sizeBytes] bytes are read from its position. */
    fun bufferData(target: Int, sizeBytes: Int, data: Buffer?, usage: Int)
    fun bufferSubData(target: Int, offsetBytes: Int, sizeBytes: Int, data: Buffer)
    fun deleteBuffer(buffer: Int)
    fun genVertexArray(): Int
    fun bindVertexArray(array: Int)
    fun deleteVertexArray(array: Int)
    fun enableVertexAttribArray(index: Int)
    fun vertexAttribPointer(index: Int, size: Int, type: Int, normalized: Boolean, stride: Int, offset: Int)

    fun drawArrays(mode: Int, first: Int, count: Int)
    /** Indices come from the bound element array buffer, starting [offsetBytes] into it. */
    fun drawElements(mode: Int, count: Int, type: Int, offsetBytes: Int)

    // State.
    fun enable(cap: Int)
    fun disable(cap: Int)
    fun depthFunc(func: Int)
    fun depthMask(flag: Boolean)
    fun blendFunc(src: Int, dst: Int)
    fun cullFace(mode: Int)
    fun frontFace(mode: Int)
    fun viewport(x: Int, y: Int, width: Int, height: Int)
    fun clearColor(r: Float, g: Float, b: Float, a: Float)
    fun clear(mask: Int)
    fun getError(): Int

    /** The GLES constants the renderer passes in. */
    companion object {
        const val VERTEX_SHADER = 0x8B31
        const val FRAGMENT_SHADER = 0x8B30

        const val ARRAY_BUFFER = 0x8892
        const val ELEMENT_ARRAY_BUFFER = 0x8893
        const val STATIC_DRAW = 0x88E4
        const val DYNAMIC_DRAW = 0x88E8

        const val BYTE = 0x1400
        const val UNSIGNED_BYTE = 0x1401
        const val UNSIGNED_SHORT = 0x1403
        const val UNSIGNED_INT = 0x1405
        const val FLOAT = 0x1406

        const val TRIANGLES = 0x0004

        const val DEPTH_TEST = 0x0B71
        const val CULL_FACE = 0x0B44
        const val BLEND = 0x0BE2
        const val LESS = 0x0201
        const val LEQUAL = 0x0203
        const val BACK = 0x0405
        const val CCW = 0x0901
        const val ONE = 1
        const val SRC_ALPHA = 0x0302
        const val ONE_MINUS_SRC_ALPHA = 0x0303

        const val COLOR_BUFFER_BIT = 0x4000
        const val DEPTH_BUFFER_BIT = 0x0100
        const val NO_ERROR = 0
    }
}

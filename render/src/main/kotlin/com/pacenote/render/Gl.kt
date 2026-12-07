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
    /** glBlendFuncSeparate. */
    fun blendFuncSeparate(srcRgb: Int, dstRgb: Int, srcAlpha: Int, dstAlpha: Int)
    fun colorMask(r: Boolean, g: Boolean, b: Boolean, a: Boolean)
    fun polygonOffset(factor: Float, units: Float)
    /** glGetIntegerv for a single value, e.g. [FRAMEBUFFER_BINDING]. */
    fun getInteger(pname: Int): Int
    /** glGetString, e.g. [EXTENSIONS]; empty when there is none. */
    fun getString(name: Int): String

    // Textures and framebuffers: the shadow map and the post-processing chain.
    fun genTexture(): Int
    fun deleteTexture(texture: Int)
    fun activeTexture(unit: Int)
    fun bindTexture(target: Int, texture: Int)
    fun texParameteri(target: Int, pname: Int, value: Int)
    /** Allocates a level-0 image with no data. */
    fun texImage2D(target: Int, internalFormat: Int, width: Int, height: Int, format: Int, type: Int)
    fun genFramebuffer(): Int
    fun deleteFramebuffer(framebuffer: Int)
    fun bindFramebuffer(target: Int, framebuffer: Int)
    fun framebufferTexture2D(target: Int, attachment: Int, texTarget: Int, texture: Int)
    fun checkFramebufferStatus(target: Int): Int
    fun genRenderbuffer(): Int
    fun deleteRenderbuffer(renderbuffer: Int)
    fun bindRenderbuffer(renderbuffer: Int)
    fun renderbufferStorage(internalFormat: Int, width: Int, height: Int)
    fun framebufferRenderbuffer(target: Int, attachment: Int, renderbuffer: Int)
    /** glInvalidateFramebuffer for one attachment: tells a tiled GPU not to write it back. */
    fun invalidateFramebuffer(target: Int, attachment: Int)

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
        const val ZERO = 0
        const val FRONT = 0x0404
        const val POLYGON_OFFSET_FILL = 0x8037
        const val SCISSOR_TEST = 0x0C11

        const val EXTENSIONS = 0x1F03
        const val FRAMEBUFFER_BINDING = 0x8CA6
        const val MAX_TEXTURE_SIZE = 0x0D33

        const val TEXTURE_2D = 0x0DE1
        const val TEXTURE0 = 0x84C0
        const val TEXTURE_MIN_FILTER = 0x2801
        const val TEXTURE_MAG_FILTER = 0x2800
        const val TEXTURE_WRAP_S = 0x2802
        const val TEXTURE_WRAP_T = 0x2803
        const val TEXTURE_COMPARE_MODE = 0x884C
        const val TEXTURE_COMPARE_FUNC = 0x884D
        const val COMPARE_REF_TO_TEXTURE = 0x884E
        const val NEAREST = 0x2600
        const val LINEAR = 0x2601
        const val CLAMP_TO_EDGE = 0x812F

        const val RGBA = 0x1908
        const val RGBA8 = 0x8058
        const val RGBA16F = 0x881A
        const val HALF_FLOAT = 0x140B
        const val DEPTH_COMPONENT = 0x1902
        const val DEPTH_COMPONENT16 = 0x81A5
        const val DEPTH_COMPONENT24 = 0x81A6

        const val FRAMEBUFFER = 0x8D40
        const val READ_FRAMEBUFFER = 0x8CA8
        const val DRAW_FRAMEBUFFER = 0x8CA9
        const val RENDERBUFFER = 0x8D41
        const val COLOR_ATTACHMENT0 = 0x8CE0
        const val DEPTH_ATTACHMENT = 0x8D00
        const val FRAMEBUFFER_COMPLETE = 0x8CD5
    }
}

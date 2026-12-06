package com.pacenote.render.gl

import org.lwjgl.glfw.GLFW.*
import org.lwjgl.glfw.GLFWErrorCallback
import org.lwjgl.opengles.GLES
import org.lwjgl.opengles.GLES30.*
import org.lwjgl.system.FunctionProvider
import org.lwjgl.system.Library
import org.lwjgl.system.MemoryUtil
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * A real OpenGL ES 3.0 context for tests: a hidden GLFW window whose context is created through
 * GLX with the ES profile, drawing into a framebuffer object so the size does not depend on the
 * window. With no GPU this is Mesa's llvmpipe under Xvfb.
 */
class OffscreenContext(val width: Int, val height: Int) : AutoCloseable {
    private val window: Long
    private val fbo: Int

    init {
        GLFWErrorCallback.createPrint(System.err).set()
        check(glfwInit()) { "GLFW did not start (no X display?)" }
        glfwDefaultWindowHints()
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE)
        glfwWindowHint(GLFW_CLIENT_API, GLFW_OPENGL_ES_API)
        glfwWindowHint(GLFW_CONTEXT_CREATION_API, GLFW_NATIVE_CONTEXT_API)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 0)
        window = glfwCreateWindow(64, 64, "offscreen", 0L, 0L)
        check(window != 0L) { "no GLES 3.0 context" }
        glfwMakeContextCurrent(window)
        if (GLES.getFunctionProvider() == null) {
            // LWJGL would look for EGL; here the entry points come straight from the GLX library.
            val lib: FunctionProvider = Library.loadNative(GLES::class.java, "org.lwjgl.opengles", System.getProperty("gl.lib", "libGL.so.1"))
            GLES.create(lib)
        }
        GLES.createCapabilities()

        fbo = glGenFramebuffers()
        glBindFramebuffer(GL_FRAMEBUFFER, fbo)
        val color = glGenRenderbuffers()
        glBindRenderbuffer(GL_RENDERBUFFER, color)
        glRenderbufferStorage(GL_RENDERBUFFER, GL_RGBA8, width, height)
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, color)
        val depth = glGenRenderbuffers()
        glBindRenderbuffer(GL_RENDERBUFFER, depth)
        glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH_COMPONENT24, width, height)
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, depth)
        check(glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE) { "framebuffer incomplete" }
    }

    val description: String
        get() = glGetString(GL_VERSION) + " / " + glGetString(GL_SHADING_LANGUAGE_VERSION) + " / " + glGetString(GL_RENDERER)

    fun readPixels(): BufferedImage {
        val buf = MemoryUtil.memAlloc(width * height * 4)
        try {
            glPixelStorei(GL_PACK_ALIGNMENT, 1)
            glReadPixels(0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, buf)
            val img = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
            val row = IntArray(width)
            for (y in 0 until height) {
                val base = (height - 1 - y) * width * 4
                for (x in 0 until width) {
                    val r = buf.get(base + x * 4).toInt() and 0xff
                    val g = buf.get(base + x * 4 + 1).toInt() and 0xff
                    val b = buf.get(base + x * 4 + 2).toInt() and 0xff
                    row[x] = (r shl 16) or (g shl 8) or b
                }
                img.setRGB(0, y, width, 1, row, 0, width)
            }
            return img
        } finally {
            MemoryUtil.memFree(buf)
        }
    }

    fun savePng(file: File): BufferedImage {
        file.parentFile.mkdirs()
        val img = readPixels()
        ImageIO.write(img, "png", file)
        return img
    }

    override fun close() {
        glfwMakeContextCurrent(0L)
        GLES.setCapabilities(null)
        glfwDestroyWindow(window)
    }
}

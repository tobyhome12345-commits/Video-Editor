package com.skygrade.app

import android.opengl.EGL14
import android.opengl.GLES30.*
import android.util.Half
import android.util.Log
import androidx.media3.common.util.GlUtil
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.skygrade.app.grade.*
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(AndroidJUnit4::class)
class ProbeTest {
    private fun buf(n: Int) = ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder())
    private fun log(s: String) { Log.i("PROBE", s) }

    @Test fun probe() {
        val gl = TenBitGlObjectsProvider(); val d = GlUtil.getDefaultEglDisplay()
        val c = gl.createEglContext(d, 3, GlUtil.EGL_CONFIG_ATTRIBUTES_RGBA_8888)
        gl.createFocusedPlaceholderEglSurface(c, d)
        log("renderer=${glGetString(GL_RENDERER)} version=${glGetString(GL_VERSION)}")
        for (hi in listOf(false, true)) {
            val id = GlUtil.createTexture(8, 8, false)
            val fbo = if (hi) gl.createBuffersForTexture(id, 8, 8).fboId else GlUtil.createFboForTexture(id)
            GlUtil.focusFramebufferUsingCurrentContext(fbo, 8, 8)
            glClearColor(0.25f, 0.5f, 0.75f, 1f); glClear(GL_COLOR_BUFFER_BIT)
            val a = buf(256); glReadPixels(0, 0, 8, 8, GL_RGBA, GL_UNSIGNED_BYTE, a)
            val e1 = glGetError(); val b = buf(256)
            glReadPixels(0, 0, 8, 8, GL_RGBA, GL_UNSIGNED_INT_2_10_10_10_REV, b)
            log("clear tenbit=$hi ubyte=${(0..3).map { a.get(it).toInt() and 255 }} err=$e1 packed=${b.getInt(0).toUInt().toString(16)} err=${glGetError()}")
        }
        val out = GlUtil.createTexture(8, 8, false); val fbo = GlUtil.createFboForTexture(out)
        fun sh(t: Int, s: String) = glCreateShader(t).also { glShaderSource(it, s); glCompileShader(it) }
        val p = glCreateProgram()
        glAttachShader(p, sh(GL_VERTEX_SHADER, "#version 300 es\nvoid main(){gl_Position=vec4(vec2((gl_VertexID<<1)&2,gl_VertexID&2)*2.0-1.0,0.0,1.0);}"))
        glAttachShader(p, sh(GL_FRAGMENT_SHADER, "#version 300 es\nprecision highp float;precision highp sampler3D;uniform sampler3D t;out vec4 o;void main(){o=vec4(texture(t,vec3(0.5)).rgb,1.0);}"))
        glLinkProgram(p); glUseProgram(p); log("link=${glGetProgramInfoLog(p)}")
        fun variant(name: String, upload: () -> Unit) {
            val t = IntArray(1); glGenTextures(1, t, 0)
            glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_3D, t[0])
            glTexParameteri(GL_TEXTURE_3D, GL_TEXTURE_MIN_FILTER, GL_LINEAR); glTexParameteri(GL_TEXTURE_3D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
            upload(); val e = glGetError()
            GlUtil.focusFramebufferUsingCurrentContext(fbo, 8, 8)
            glUseProgram(p); glUniform1i(glGetUniformLocation(p, "t"), 1); glDrawArrays(GL_TRIANGLES, 0, 3)
            val a = buf(256); glReadPixels(0, 0, 8, 8, GL_RGBA, GL_UNSIGNED_BYTE, a)
            log("3d $name -> ${(0..3).map { a.get(it).toInt() and 255 }} uploadErr=$e drawErr=${glGetError()}")
        }
        val v = floatArrayOf(.25f, .5f, .75f, 1f)
        fun floats() = buf(8 * 16).also { b -> repeat(8) { v.forEach { b.putFloat(it) } }; b.rewind() }
        fun halves() = buf(8 * 8).also { b -> repeat(8) { v.forEach { b.putShort(Half.toHalf(it)) } }; b.rewind() }
        fun bytes() = buf(32).also { b -> repeat(8) { v.forEach { b.put((it * 255).toInt().toByte()) } }; b.rewind() }
        variant("rgba16f/float") { glTexImage3D(GL_TEXTURE_3D, 0, GL_RGBA16F, 2, 2, 2, 0, GL_RGBA, GL_FLOAT, floats()) }
        variant("rgba16f/half") { glTexImage3D(GL_TEXTURE_3D, 0, GL_RGBA16F, 2, 2, 2, 0, GL_RGBA, GL_HALF_FLOAT, halves()) }
        variant("storage rgba16f/float") { glTexStorage3D(GL_TEXTURE_3D, 1, GL_RGBA16F, 2, 2, 2); glTexSubImage3D(GL_TEXTURE_3D, 0, 0, 0, 0, 2, 2, 2, GL_RGBA, GL_FLOAT, floats()) }
        variant("storage rgba16f/half") { glTexStorage3D(GL_TEXTURE_3D, 1, GL_RGBA16F, 2, 2, 2); glTexSubImage3D(GL_TEXTURE_3D, 0, 0, 0, 0, 2, 2, 2, GL_RGBA, GL_HALF_FLOAT, halves()) }
        variant("rgba8") { glTexImage3D(GL_TEXTURE_3D, 0, GL_RGBA8, 2, 2, 2, 0, GL_RGBA, GL_UNSIGNED_BYTE, bytes()) }
        EGL14.eglMakeCurrent(d, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT); gl.release(d)
    }
}

package com.skygrade.app.grade

import android.graphics.Bitmap
import android.opengl.GLES30
import android.opengl.GLUtils

/** A drawing on the GPU that lies over the video. It's only drawn again when something about it changes. */
internal class Overlay(private val unit: Int) {
    private var key: Any? = null
    private var texture = 0
    var width = 0
        private set
    var height = 0
        private set

    fun show(key: Any, draw: () -> Bitmap) {
        GLES30.glActiveTexture(unit)
        if (texture != 0) GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        if (this.key == key) return
        if (texture == 0) {
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            texture = ids[0]
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        }
        val bitmap = draw()
        width = bitmap.width
        height = bitmap.height
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        bitmap.recycle() // a 4K one is big
        this.key = key
    }

    fun release() {
        if (texture != 0) GLES30.glDeleteTextures(1, intArrayOf(texture), 0)
        texture = 0
        key = null
    }
}

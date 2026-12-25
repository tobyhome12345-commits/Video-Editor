// Media3 is moving this class to a module of its own, which would be one more thing to download. It works the same.
@file:Suppress("DEPRECATION")

package com.skygrade.app.grade

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.MetadataRetriever
import java.io.IOException
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

/** What an export has to know about a clip that isn't open in the player. */
data class ClipFacts(val format: Format, val durationMs: Long, /** 0 if Android won't say. */ val bytes: Long)

class NoVideoException : IOException("No video track")

/** Reads [uri] the same way the player does, but without decoding anything. Takes a moment, so call it off the main thread. */
fun readFacts(context: Context, uri: Uri): ClipFacts = MetadataRetriever.Builder(context, MediaItem.fromUri(uri)).build().use { reader ->
    try {
        val groups = reader.retrieveTrackGroups().get(30, TimeUnit.SECONDS)
        val video = (0 until groups.length).map { groups[it] }.firstOrNull { it.type == C.TRACK_TYPE_VIDEO } ?: throw NoVideoException()
        val duration = reader.retrieveDurationUs().get(30, TimeUnit.SECONDS)
        if (duration == C.TIME_UNSET || duration <= 0) throw NoVideoException()
        ClipFacts(video.getFormat(0), duration / 1000, bytes(context, uri))
    } catch (e: ExecutionException) {
        throw e.cause ?: e
    }
}

/** How big a file is, or 0 if Android won't say. */
fun bytes(context: Context, uri: Uri): Long =
    runCatching { context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull()?.coerceAtLeast(0) ?: 0

package com.bankhoknoi.schoolbell

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri

/** อ่านความยาวไฟล์เสียง (จำค่าไว้ ไม่อ่านซ้ำ) */
object SoundInfo {
    private val cache = HashMap<String, Long?>()

    fun durationMs(ctx: Context, ref: String): Long? {
        if (cache.containsKey(ref)) return cache[ref]
        val r = MediaMetadataRetriever()
        val ms = try {
            val raw = BellService.builtinRes(ref)
            if (raw != null) {
                ctx.resources.openRawResourceFd(raw).use { afd ->
                    r.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                }
            } else {
                r.setDataSource(ctx, Uri.parse(ref))
            }
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        } catch (e: Exception) {
            null
        } finally {
            try { r.release() } catch (_: Exception) {}
        }
        cache[ref] = ms
        return ms
    }

    fun format(ms: Long?): String {
        if (ms == null) return "?"
        val total = (ms + 500) / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%d:%02d", m, s)
    }

    fun text(ctx: Context, ref: String): String = format(durationMs(ctx, ref))
}

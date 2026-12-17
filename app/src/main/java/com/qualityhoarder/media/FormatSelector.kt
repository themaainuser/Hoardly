package com.qualityhoarder.media

sealed interface FormatChoice {
    data class Pick(val spec: String, val estBytes: Long, val tooBigToFetchBack: Boolean) : FormatChoice
    data object None : FormatChoice
}

object FormatSelector {
    /** [codecRank]: 0 for H.264, 1 for another MP4, 2 for the rest. */
    private class Candidate(val spec: String, val height: Int, val codecRank: Int, val size: Long?)

    /** Highest audio bitrate chosen for a video-only pair, in kbps. */
    private const val MAX_AUDIO_KBPS = 160.0

    /**
     * Ranks candidates by height desc, H.264 first (then another MP4, then the rest), size asc.
     * Prefers the best one estimated at or under [under20]; else the best at or under [under50]
     * (tooBigToFetchBack); else the best of unknown size (tooBigToFetchBack); else None.
     */
    fun choose(
        formats: List<MediaFormat>,
        under20: Long = 20L shl 20,
        under50: Long = 50L shl 20,
    ): FormatChoice {
        val ranking = compareByDescending<Candidate> { it.height }
            .thenBy { it.codecRank }
            .thenBy { it.size ?: Long.MAX_VALUE }
        val ranked = candidates(formats, under20, under50).sortedWith(ranking)
        val known = ranked.filter { it.size != null }

        known.firstOrNull { it.size!! <= under20 }?.let { return Pick(it, false) }
        known.firstOrNull { it.size!! <= under50 }?.let { return Pick(it, true) }
        if (known.isEmpty() || known.none { it.size!! <= under50 }) {
            ranked.firstOrNull { it.size == null }?.let { return Pick(it, true) }
        }
        return FormatChoice.None
    }

    private fun Pick(c: Candidate, tooBig: Boolean) =
        FormatChoice.Pick(c.spec, c.size ?: 0L, tooBig)

    // AV1 and VP9 can come as MP4 too, and are often smaller than H.264, which plays everywhere.
    private fun codecRank(f: MediaFormat): Int = when {
        f.vcodec?.startsWith("avc1") == true -> 0
        f.ext == "mp4" -> 1
        else -> 2
    }

    private fun candidates(formats: List<MediaFormat>, under20: Long, under50: Long): List<Candidate> {
        val out = mutableListOf<Candidate>()
        formats.filter { it.hasVideo && it.hasAudio }.forEach {
            out += Candidate(it.id, it.height ?: 0, codecRank(it), it.estBytes)
        }
        val audios = formats.filter { !it.hasVideo && it.hasAudio }
        formats.filter { it.hasVideo && !it.hasAudio }.groupBy { it.height ?: 0 }.forEach { (h, group) ->
            val v = group.sortedWith(
                compareBy<MediaFormat> { codecRank(it) }.thenBy { it.estBytes ?: Long.MAX_VALUE },
            ).first()
            val audio = audioFor(v, audios, under20, under50)
            if (audio == null) {
                out += Candidate(v.id, h, codecRank(v), v.estBytes)
            } else {
                val size = if (v.estBytes != null && audio.estBytes != null) v.estBytes + audio.estBytes else null
                out += Candidate("${v.id}+${audio.id}", h, codecRank(v), size)
            }
        }
        return out
    }

    /**
     * The audio to pair with [video]. The smallest track sets the pair's size tier (20 MB, else
     * 50 MB); within that tier the highest bitrate up to [MAX_AUDIO_KBPS] wins, AAC first. With
     * no known sizes or bitrates the smallest track is used.
     */
    private fun audioFor(video: MediaFormat, audios: List<MediaFormat>, under20: Long, under50: Long): MediaFormat? {
        val smallest = audios.minWithOrNull(compareBy { it.estBytes ?: Long.MAX_VALUE }) ?: return null
        val videoBytes = video.estBytes ?: return smallest
        val smallestPair = videoBytes + (smallest.estBytes ?: return smallest)
        val tier = when {
            smallestPair <= under20 -> under20
            smallestPair <= under50 -> under50
            else -> return smallest
        }
        return audios
            .filter { a ->
                val abr = a.abr
                val bytes = a.estBytes
                abr != null && abr <= MAX_AUDIO_KBPS && bytes != null && videoBytes + bytes <= tier
            }
            .sortedWith(
                compareByDescending<MediaFormat> { it.acodec?.startsWith("mp4a") == true }
                    .thenByDescending { it.abr }
                    .thenBy { it.estBytes },
            )
            .firstOrNull() ?: smallest
    }
}

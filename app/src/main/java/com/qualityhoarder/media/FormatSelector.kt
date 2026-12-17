package com.qualityhoarder.media

sealed interface FormatChoice {
    data class Pick(val spec: String, val estBytes: Long, val tooBigToFetchBack: Boolean) : FormatChoice
    data object None : FormatChoice
}

object FormatSelector {
    private class Candidate(val spec: String, val height: Int, val mp4: Boolean, val size: Long?)

    /**
     * Ranks candidates by height desc, MP4 first, size asc. Prefers the best one estimated at or
     * under [under20]; else the best at or under [under50] (tooBigToFetchBack); else the best of
     * unknown size (tooBigToFetchBack); else None.
     */
    fun choose(
        formats: List<MediaFormat>,
        under20: Long = 20L shl 20,
        under50: Long = 50L shl 20,
    ): FormatChoice {
        val ranking = compareByDescending<Candidate> { it.height }
            .thenByDescending { it.mp4 }
            .thenBy { it.size ?: Long.MAX_VALUE }
        val ranked = candidates(formats).sortedWith(ranking)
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

    private fun candidates(formats: List<MediaFormat>): List<Candidate> {
        val out = mutableListOf<Candidate>()
        formats.filter { it.hasVideo && it.hasAudio }.forEach {
            out += Candidate(it.id, it.height ?: 0, it.ext == "mp4", it.estBytes)
        }
        val audio = formats.filter { !it.hasVideo && it.hasAudio }
            .minWithOrNull(compareBy { it.estBytes ?: Long.MAX_VALUE })
        formats.filter { it.hasVideo && !it.hasAudio }.groupBy { it.height ?: 0 }.forEach { (h, group) ->
            val v = group.sortedWith(
                compareByDescending<MediaFormat> { it.ext == "mp4" }.thenBy { it.estBytes ?: Long.MAX_VALUE },
            ).first()
            if (audio == null) {
                out += Candidate(v.id, h, v.ext == "mp4", v.estBytes)
            } else {
                val size = if (v.estBytes != null && audio.estBytes != null) v.estBytes + audio.estBytes else null
                out += Candidate("${v.id}+${audio.id}", h, v.ext == "mp4", size)
            }
        }
        return out
    }
}

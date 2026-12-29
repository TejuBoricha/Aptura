package org.aptura.player.domain.model

/**
 * The languages last chosen by hand in a folder, so the next episode starts with them (launch audit ADD-01).
 * The codes are the ones in the files, such as "ja" or "eng". Null: nothing was chosen, or subtitles were turned off.
 */
data class TrackLanguages(
    val audio: String? = null,
    val subtitles: String? = null
)

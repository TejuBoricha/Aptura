package org.aptura.player.domain.model

/**
 * Which decoder a video plays with. Plain numbers and not an enum, because they are stored: in the library database, in
 * the settings and in backup files. Never change a value.
 */
object DecoderStrategy {
    /** The device's own decoder, and the software one when that fails. */
    const val AUTO = 0

    /** The device's own decoder only; a failure is reported and not worked around. */
    const val HARDWARE = 1

    /** Android's software decoder. */
    const val SOFTWARE = 2
}

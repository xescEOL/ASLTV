package com.xesc.asltv.utils

/**
 * Valors permesos per al retard de sincronització.
 *
 * Els valors negatius endarrereixen el vídeo (el reproductor principal es
 * pausa) i els positius endarrereixen l'àudio auxiliar (ràdio o YouTube).
 */
object DelayLimits {
    const val MIN_VIDEO_DELAY_SECONDS = -25
    const val MAX_AUDIO_DELAY_SECONDS = 180

    fun clamp(seconds: Int): Int =
        seconds.coerceIn(MIN_VIDEO_DELAY_SECONDS, MAX_AUDIO_DELAY_SECONDS)
}

/**
 * Passos necessaris per passar d'un retard aplicat a un altre.
 *
 * Sempre s'elimina primer el retard que hi ha en un costat del zero i després
 * s'aplica el del costat nou. Per exemple, de +10 s a -5 s: primer es recuperen
 * els 10 s d'àudio a doble velocitat i després es pausa el vídeo 5 s.
 */
data class DelayPlan(
    val audioCatchUpSeconds: Int = 0,
    val videoCatchUpSeconds: Int = 0,
    val audioPauseSeconds: Int = 0,
    val videoPauseSeconds: Int = 0
) {
    val isEmpty: Boolean
        get() = audioCatchUpSeconds == 0 &&
                videoCatchUpSeconds == 0 &&
                audioPauseSeconds == 0 &&
                videoPauseSeconds == 0
}

fun planDelayChange(currentSeconds: Int, targetSeconds: Int): DelayPlan {
    val current = DelayLimits.clamp(currentSeconds)
    val target = DelayLimits.clamp(targetSeconds)

    if (current == target) return DelayPlan()

    // Mateix costat positiu: només cal ajustar l'àudio auxiliar.
    if (current > 0 && target > 0) {
        return if (target > current) {
            DelayPlan(audioPauseSeconds = target - current)
        } else {
            DelayPlan(audioCatchUpSeconds = current - target)
        }
    }

    // Mateix costat negatiu: només cal ajustar el vídeo.
    if (current < 0 && target < 0) {
        return if (target < current) {
            DelayPlan(videoPauseSeconds = current - target)
        } else {
            DelayPlan(videoCatchUpSeconds = target - current)
        }
    }

    // Canvi de costat (o pas per zero): primer es treu tot el retard actual
    // i després s'aplica el nou.
    return DelayPlan(
        audioCatchUpSeconds = if (current > 0) current else 0,
        videoCatchUpSeconds = if (current < 0) -current else 0,
        audioPauseSeconds = if (target > 0) target else 0,
        videoPauseSeconds = if (target < 0) -target else 0
    )
}

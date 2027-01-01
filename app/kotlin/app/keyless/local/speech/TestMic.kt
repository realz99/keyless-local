package app.keyless.local.speech

import android.content.Context

/** Debug builds can hear a recording instead of the microphone; this one can't. */
internal object TestMic {
    fun clip(@Suppress("UNUSED_PARAMETER") c: Context): ShortArray? = null
}

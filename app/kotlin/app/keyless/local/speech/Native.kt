package app.keyless.local.speech

/** native/engine/src/android.rs. Every call for one handle comes from [Speech]'s thread. */
internal object Native {
    init { System.loadLibrary("keyless_engine") }

    @JvmStatic external fun pinThread(): Int
    @JvmStatic external fun load(asr: String, vad: String, para: String?, threads: Int): Long
    @JvmStatic external fun free(engine: Long)
    @JvmStatic external fun start(engine: Long, lang: String, words: Array<String>, beam: Int, live: Boolean): Long
    @JvmStatic external fun push(dictation: Long, pcm: FloatArray, n: Int): String
    @JvmStatic external fun finish(dictation: Long): String
    @JvmStatic external fun cancel(dictation: Long)
    @JvmStatic external fun loadDetector(model: String, vad: String, threads: Int): Long
    @JvmStatic external fun freeDetector(detector: Long)
    @JvmStatic external fun detect(detector: Long, pcm: FloatArray, n: Int, candidates: Array<String>, p: FloatArray): String?
}

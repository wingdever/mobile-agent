package com.wing.mobileagent.config

/**
 * The app's language (settings `ui.language`): English by default, Chinese
 * when chosen. [AppSettings] keeps it current; backend text reads it through
 * [tr], so errors, tool results and prompts follow the UI.
 */
object Lang {
    const val EN = "en"
    const val ZH = "zh"

    @Volatile var code: String = EN

    val english: Boolean get() = code != ZH
}

/** [zh] or [en], by the current [Lang]. Both are written out where the text is used. */
fun tr(zh: String, en: String): String = if (Lang.english) en else zh

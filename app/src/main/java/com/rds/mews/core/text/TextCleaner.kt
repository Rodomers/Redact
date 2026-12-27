package com.rds.mews.core.text

import android.util.Log
import com.rds.mews.core.config.RemoteCleanerConfig

object TextCleaner {
    private const val TAG = "TextCleaner"

    private val TELEGRAM_LINK_REGEX = Regex("""(?i)(https?://)?(t\.me|telegram\.me|telegram\.dog)/[a-zA-Z0-9_]+""")
    private val DEFAULT_AD_TAIL_REGEX = Regex("""(?si)(читать далее|подробности в|источник:|подписывайтесь на наш канал|смотреть продолжение).*""")
    private val DEFAULT_AD_PHRASES_REGEX = Regex("""(?i)(реклама:|спонсорский пост)""")

    private val HTML_SCRIPTS_STYLES_REGEX = Regex("""(?is)<(script|style)[^>]*>.*?</\1>""")
    private val HTML_COMMENTS_REGEX = Regex("""(?is)<!--.*?-->""")

    private val HTML_BLOCKS_REGEX = Regex("""(?i)</?(p|h[1-6]|div|ul|ol|li|blockquote)[^>]*>|<br\s*/?>""")
    private val HTML_TAGS_REGEX = Regex("""<[^>]+>""")

    private val DEFAULT_WEB_UI_GARBAGE_REGEX = Regex("""(?im)^\s*(save|share\d*|click here to share.*|googleAdd.*?info|play videoplay video|video duration.*|read more)\s*$""")
    private val DEFAULT_PUBLISH_DATE_REGEX = Regex("""(?im)^\s*Published On\s+.*$""")

    private val MULTIPLE_SPACES_REGEX = Regex("""[ \t]+""")

    private data class CompiledRules(
        val adTailRegex: Regex? = DEFAULT_AD_TAIL_REGEX,
        val adPhrasesRegex: Regex? = DEFAULT_AD_PHRASES_REGEX,
        val webUiGarbageRegex: Regex? = DEFAULT_WEB_UI_GARBAGE_REGEX,
        val publishDateRegex: Regex? = DEFAULT_PUBLISH_DATE_REGEX,
        val extraStripRegexes: List<Regex> = emptyList()
    )

    @Volatile
    private var activeRules = CompiledRules()

    fun applyConfig(config: RemoteCleanerConfig) {
        activeRules = CompiledRules(
            adTailRegex = compileOrFallback(config.adTailRegex, DEFAULT_AD_TAIL_REGEX, "ad_tail_regex"),
            adPhrasesRegex = compileOrFallback(config.adPhrasesRegex, DEFAULT_AD_PHRASES_REGEX, "ad_phrases_regex"),
            webUiGarbageRegex = compileOrFallback(config.webUiGarbageRegex, DEFAULT_WEB_UI_GARBAGE_REGEX, "web_ui_garbage_regex"),
            publishDateRegex = compileOrFallback(config.publishDateRegex, DEFAULT_PUBLISH_DATE_REGEX, "publish_date_regex"),
            extraStripRegexes = config.extraStripRegexes.mapNotNull { pattern ->
                val trimmed = pattern.trim()
                if (trimmed.isEmpty()) return@mapNotNull null
                try {
                    Regex(trimmed)
                } catch (e: Exception) {
                    Log.w(TAG, "Ignoring invalid extra_strip_regex '$trimmed': ${e.message}")
                    null
                }
            }
        )
    }

    private fun compileOrFallback(pattern: String?, fallback: Regex, name: String): Regex? {
        if (pattern == null) return fallback
        val trimmed = pattern.trim()
        if (trimmed.isEmpty()) return null
        return try {
            Regex(trimmed)
        } catch (e: Exception) {
            Log.w(TAG, "Invalid remote regex for $name, falling back to default: ${e.message}")
            fallback
        }
    }

    private fun String.safeStrip(regex: Regex?, name: String): String {
        if (regex == null) return this
        return try {
            replace(regex, "")
        } catch (e: Throwable) {
            Log.w(TAG, "Regex '$name' failed on text (len=$length): ${e.javaClass.simpleName}")
            this
        }
    }

    fun clean(rawText: String): String {
        if (rawText.isBlank()) return ""
        val rules = activeRules

        var cleaned = rawText

        cleaned = cleaned.replace(HTML_SCRIPTS_STYLES_REGEX, "")
        cleaned = cleaned.replace(HTML_COMMENTS_REGEX, "")

        cleaned = cleaned.replace(HTML_BLOCKS_REGEX, "\n")
        cleaned = cleaned.replace(HTML_TAGS_REGEX, "")

        cleaned = cleaned.replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&#39;", "'")
            .replace("&mdash;", "—")
            .replace("&laquo;", "«")
            .replace("&raquo;", "»")

        cleaned = cleaned.safeStrip(rules.webUiGarbageRegex, "web_ui_garbage_regex")
        cleaned = cleaned.safeStrip(rules.publishDateRegex, "publish_date_regex")

        cleaned = cleaned.safeStrip(rules.adTailRegex, "ad_tail_regex")
        cleaned = cleaned.replace(TELEGRAM_LINK_REGEX, "")
        cleaned = cleaned.safeStrip(rules.adPhrasesRegex, "ad_phrases_regex")
        for (extra in rules.extraStripRegexes) {
            cleaned = cleaned.safeStrip(extra, "extra_strip_regex")
        }

        cleaned = cleaned.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")

        cleaned = cleaned.replace(MULTIPLE_SPACES_REGEX, " ")

        return cleaned.trim()
    }
}

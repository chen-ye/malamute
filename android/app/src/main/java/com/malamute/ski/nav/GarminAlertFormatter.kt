package com.malamute.ski.nav

import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.settings.WatchNotificationFormat

data class FormattedWatchAlert(
    val title: String,
    val body: String
)

/**
 * Formats discrete Fenix 7 watch notifications (`ACTION`, `LIFT_UNLOAD`, `REROUTED`)
 * honoring `<= 26` char title / `<= 55` char body and Fenix 7 MIP glyph safety:
 *
 * - [WatchNotificationFormat.CLEAN_TEXT]: strictly ASCII (`0x20..0x7E`) + Latin-1 `·` (`U+00B7`)
 *   with zero unverified `CDPG_ROBOTO` symbols (`→`, `↑`, `↗`, `•`, `◆`, `✕`) or emoji arrows.
 * - [WatchNotificationFormat.EMOJI_DIFFICULTY]: adds Unicode <= 14.0 Twemoji difficulty badges
 *   (`🟢`, `🟦`, `🔴`, `⬛`, `🟧`) and `⛔` closed symbol, strictly avoiding Twemoji arrow glyphs.
 */
object GarminAlertFormatter {
    const val TITLE_MAX_LEN = SkiCueScheduler.GARMIN_TITLE_MAX
    const val BODY_MAX_LEN = SkiCueScheduler.GARMIN_BODY_MAX

    private val FORBIDDEN_SYMBOLS = setOf('→', '↑', '↗', '↖', '•', '◆', '✕', '➡', '⬆')

    fun isWatchAlertType(type: CueType): Boolean =
        type == CueType.ACTION || type == CueType.LIFT_UNLOAD || type == CueType.REROUTED

    fun format(
        event: CueEvent,
        format: WatchNotificationFormat,
        gradingSystem: GradingSystem = GradingSystem.NA
    ): FormattedWatchAlert? {
        if (event.isRepeat || !isWatchAlertType(event.type)) return null

        return when (format) {
            WatchNotificationFormat.CLEAN_TEXT -> {
                val rawTitle = event.garminTitle.orEmpty()
                val rawBody = event.garminBody.orEmpty()
                FormattedWatchAlert(
                    title = sanitizeCleanText(rawTitle, TITLE_MAX_LEN),
                    body = sanitizeCleanText(rawBody, BODY_MAX_LEN)
                )
            }

            WatchNotificationFormat.EMOJI_DIFFICULTY -> {
                formatEmojiDifficulty(event, gradingSystem)
            }
        }
    }

    private fun formatEmojiDifficulty(
        event: CueEvent,
        gradingSystem: GradingSystem
    ): FormattedWatchAlert {
        if (event.type == CueType.REROUTED) {
            val closed = sanitizeCleanText(event.closedTrailName.orEmpty(), 20)
            val rawTitle = if (event.isLiveClosure) {
                when {
                    closed.isNotEmpty() && ("⛔ $closed CLOSED").length <= TITLE_MAX_LEN ->
                        "⛔ $closed CLOSED"
                    closed.isNotEmpty() ->
                        "⛔ CLOSED: $closed"
                    else ->
                        "⛔ REROUTED"
                }
            } else {
                if (closed.isNotEmpty()) {
                    "AVOID: $closed"
                } else {
                    "REROUTED"
                }
            }
            val title = truncateSafe(stripForbiddenSymbols(rawTitle), TITLE_MAX_LEN)
            val body = sanitizeCleanText(event.garminBody.orEmpty(), BODY_MAX_LEN)
            return FormattedWatchAlert(title = title, body = body)
        }

        val title = sanitizeCleanText(event.garminTitle.orEmpty(), TITLE_MAX_LEN)
        val emoji = difficultyEmoji(event.targetDifficulty, gradingSystem)
        val cleanTarget = sanitizeCleanText(event.targetName, 36)

        val bodyRaw = if (event.type == CueType.LIFT_UNLOAD) {
            buildString {
                append(cleanTarget)
                if (!emoji.isNullOrEmpty()) append(" $emoji")
                append(" · Summit ahead")
            }
        } else {
            val after = event.nextAfterName?.let { sanitizeCleanText(it, 24) }
            buildString {
                append(cleanTarget)
                if (!emoji.isNullOrEmpty()) append(" $emoji")
                if (!after.isNullOrBlank()) append(" · Next: $after")
            }
        }

        return FormattedWatchAlert(
            title = title,
            body = truncateSafe(stripForbiddenSymbols(bodyRaw), BODY_MAX_LEN)
        )
    }

    fun difficultyEmoji(difficulty: RawDifficulty?, gradingSystem: GradingSystem): String? = when (difficulty) {
        null, RawDifficulty.LIFT, RawDifficulty.WALK -> null
        RawDifficulty.GREEN -> "🟢"
        RawDifficulty.BLUE -> "🟦"
        RawDifficulty.RED -> if (gradingSystem == GradingSystem.EU) "🔴" else "🟦"
        RawDifficulty.BLACK, RawDifficulty.DOUBLE_BLACK -> "⬛"
        RawDifficulty.SNOW_PARK -> "🟧"
    }

    fun sanitizeCleanText(raw: String, maxLen: Int): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when {
                ch in '\u0020'..'\u007E' || ch == '\u00B7' -> sb.append(ch)
                ch == '→' -> sb.append("->")
                else -> sb.append(' ')
            }
        }
        return sb.toString()
            .replace(Regex("\\s{2,}"), " ")
            .trim()
            .take(maxLen)
            .trimEnd()
    }

    fun isPureCleanText(text: String): Boolean =
        text.all { it in '\u0020'..'\u007E' || it == '\u00B7' }

    fun containsForbiddenSymbols(text: String): Boolean =
        text.any { it in FORBIDDEN_SYMBOLS || it == '\uFE0F' }

    private fun stripForbiddenSymbols(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            when {
                ch == '→' -> sb.append("->")
                ch in FORBIDDEN_SYMBOLS || ch == '\uFE0F' -> Unit
                else -> sb.append(ch)
            }
        }
        return sb.toString().replace(Regex("\\s{2,}"), " ").trim()
    }

    /**
     * Surrogate-safe UTF-16 truncation keeping length <= [maxChars] without splitting emoji pairs.
     */
    private fun truncateSafe(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text
        var end = maxChars
        if (end > 0 && Character.isHighSurrogate(text[end - 1])) {
            end--
        }
        return text.substring(0, end).trimEnd()
    }
}

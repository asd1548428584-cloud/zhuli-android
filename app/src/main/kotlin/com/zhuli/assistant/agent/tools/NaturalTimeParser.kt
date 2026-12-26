package com.zhuli.assistant.agent.tools

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters

/**
 * P2：保守的本地自然语言时间解析（纯函数）。
 *
 * 支持常见中文表达：今天/明天/后天/大后天/昨天、下周X/周X/星期X、M月D日、YYYY-MM-DD、
 * 上午/下午/晚上/中午/凌晨 + 点/时/:/：、半/一刻/三刻/分、N分钟/小时/天后、半小时后。
 * 只做确定性解析；无法确定（缺时间、非法数值、无支持格式）返回 null，由调用方以固定码拒绝，绝不猜。
 */
object NaturalTimeParser {
    private val RELATIVE = Regex("(\\d+|[一二两三四五六七八九十]+)?\\s*(个)?\\s*(半)?\\s*(分钟|分|小时|钟头|天)\\s*(之)?后")
    private val FULL_DATE = Regex("(\\d{4})\\s*[年/-]\\s*(\\d{1,2})\\s*[月/-]\\s*(\\d{1,2})\\s*日?")
    private val MONTH_DAY = Regex("(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*[日号]")
    private val NEXT_WEEK = Regex("下周([一二三四五六日天])")
    private val THIS_WEEK = Regex("(?:这|本)周([一二三四五六日天])")
    private val WEEKDAY = Regex("(?:周|星期)([一二三四五六日天])")
    private val TIME = Regex(
        "(上午|早上|清晨|凌晨|中午|下午|傍晚|晚上|夜里|夜晚)?\\s*" +
            "(\\d{1,2}|[零〇一二两三四五六七八九十]{1,3})\\s*(?:点|时|:|：)\\s*" +
            "(?:(半|一刻|三刻)|(\\d{1,2}|[零〇一二两三四五六七八九十]{1,3})\\s*分?)?",
    )

    fun parseMillis(raw: String, nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        // 纯数字按 epoch 毫秒原样交给上层校验（是否为过去/范围非法由 AgentTimeGuard 决定）。
        trimmed.toLongOrNull()?.let { return it }
        return parse(trimmed, nowMillis, zone)
    }

    fun parse(raw: String, nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val text = normalizeText(raw)
        if (text.isEmpty()) return null
        val now = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(nowMillis), zone)
        RELATIVE.find(text)?.let { match ->
            val minutes = relativeDurationMinutes(match) ?: return null
            return now.plusMinutes(minutes).toInstant().toEpochMilli()
        }

        var remaining = text
        var date: LocalDate? = null
        var oldExplicitYear = false
        var weekdayRollover = false

        FULL_DATE.find(remaining)?.let { match ->
            val year = match.groupValues[1].toIntOrNull()
            val month = match.groupValues[2].toIntOrNull()
            val day = match.groupValues[3].toIntOrNull()
            if (year == null || month == null || day == null) return null
            date = runCatching { LocalDate.of(year, month, day) }.getOrNull() ?: return null
            remaining = remaining.replaceFirst(match.value, " ")
        }
        if (date == null) {
            MONTH_DAY.find(remaining)?.let { match ->
                val month = match.groupValues[1].toIntOrNull() ?: return null
                val day = match.groupValues[2].toIntOrNull() ?: return null
                val thisYear = runCatching { LocalDate.of(now.year, month, day) }.getOrNull() ?: return null
                date = if (thisYear.isBefore(now.toLocalDate())) {
                    runCatching { LocalDate.of(now.year + 1, month, day) }.getOrNull() ?: return null
                } else {
                    thisYear
                }
                remaining = remaining.replaceFirst(match.value, " ")
            }
        }
        if (date == null) {
            NEXT_WEEK.find(remaining)?.let { match ->
                val target = weekday(match.groupValues[1]) ?: return null
                val monday = now.toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                date = monday.plusWeeks(1).with(TemporalAdjusters.nextOrSame(target))
                remaining = remaining.replaceFirst(match.value, " ")
            }
        }
        if (date == null) {
            THIS_WEEK.find(remaining)?.let { match ->
                val target = weekday(match.groupValues[1]) ?: return null
                val monday = now.toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                date = monday.with(TemporalAdjusters.nextOrSame(target))
                remaining = remaining.replaceFirst(match.value, " ")
            }
        }
        if (date == null) {
            WEEKDAY.find(remaining)?.let { match ->
                val target = weekday(match.groupValues[1]) ?: return null
                date = now.toLocalDate().with(TemporalAdjusters.nextOrSame(target))
                weekdayRollover = true
                remaining = remaining.replaceFirst(match.value, " ")
            }
        }
        if (date == null) {
            val dayOffset = when {
                "大后天" in remaining -> 3
                "后天" in remaining -> 2
                "明天" in remaining || "明日" in remaining -> 1
                "今天" in remaining || "今日" in remaining -> 0
                "昨天" in remaining -> -1
                else -> null
            }
            if (dayOffset != null) {
                date = now.toLocalDate().plusDays(dayOffset.toLong())
                remaining = remaining
                    .replace("大后天", " ")
                    .replace("后天", " ")
                    .replace("明天", " ")
                    .replace("明日", " ")
                    .replace("今天", " ")
                    .replace("今日", " ")
                    .replace("昨天", " ")
            }
        }

        val timeMatch = TIME.find(remaining) ?: return null
        val period = timeMatch.groupValues[1].takeIf { it.isNotEmpty() }
        val hourValue = parseNumber(timeMatch.groupValues[2]) ?: return null
        val minuteToken = timeMatch.groupValues[3].takeIf { it.isNotEmpty() }
        val minuteNumberToken = timeMatch.groupValues[4].takeIf { it.isNotEmpty() }
        val minuteValue = when {
            minuteToken == "半" -> 30
            minuteToken == "一刻" -> 15
            minuteToken == "三刻" -> 45
            minuteNumberToken != null -> parseNumber(minuteNumberToken) ?: return null
            else -> 0
        }
        if (hourValue !in 0..23 || minuteValue !in 0..59) return null
        val hour = adjustPeriod(hourValue, period)
        if (hour !in 0..23) return null

        val baseDate = date ?: now.toLocalDate()
        var resolved = ZonedDateTime.of(LocalDateTime.of(baseDate, LocalTime.of(hour, minuteValue)), zone)
        if (weekdayRollover && !resolved.isAfter(now)) {
            resolved = resolved.plusWeeks(1)
        }
        return resolved.toInstant().toEpochMilli()
    }

    private fun normalizeText(raw: String): String = raw.trim()
        .replace("今晚", "今天晚上")
        .replace("明晚", "明天晚上")
        .replace("今早", "今天早上")
        .replace("明早", "明天早上")
        .replace(Regex("[，。！？、；：]"), " ")
        .replace(Regex("\\s+"), " ")

    private fun relativeDurationMinutes(match: MatchResult): Long? {
        val unit = match.groupValues[4]
        val numeric = match.groupValues[1]
        val half = match.groupValues[3].isNotEmpty()
        if (unit == "天" && half) return null
        val count = when {
            numeric.isEmpty() && half -> 0L
            numeric.isEmpty() -> 1L
            else -> parseNumber(numeric)?.toLong() ?: return null
        }
        if (count < 0) return null
        return when (unit) {
            "分钟", "分" -> count + if (half) 30L else 0L
            "小时", "钟头" -> (count * 60L) + if (half) 30L else 0L
            "天" -> count * 24L * 60L
            else -> null
        }
    }

    private fun adjustPeriod(hour: Int, period: String?): Int = when (period) {
        "下午", "傍晚", "晚上", "夜里", "夜晚" -> if (hour in 1..11) hour + 12 else hour
        "中午" -> if (hour in 1..10) hour + 12 else hour
        "凌晨" -> if (hour == 12) 0 else hour
        else -> hour
    }

    private fun weekday(text: String): DayOfWeek? = when (text) {
        "一" -> DayOfWeek.MONDAY
        "二" -> DayOfWeek.TUESDAY
        "三" -> DayOfWeek.WEDNESDAY
        "四" -> DayOfWeek.THURSDAY
        "五" -> DayOfWeek.FRIDAY
        "六" -> DayOfWeek.SATURDAY
        "日", "天" -> DayOfWeek.SUNDAY
        else -> null
    }

    private fun parseNumber(token: String): Int? {
        token.trim().toIntOrNull()?.let { return it }
        if (token.isEmpty()) return null
        val digits = mapOf(
            '零' to 0, '〇' to 0, '一' to 1, '二' to 2, '两' to 2, '三' to 3, '四' to 4,
            '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9,
        )
        if ('十' in token) {
            val parts = token.split('十')
            if (parts.size != 2) return null
            val tens = if (parts[0].isEmpty()) 1 else digits[parts[0].singleOrNull() ?: return null] ?: return null
            val ones = if (parts[1].isEmpty()) 0 else digits[parts[1].singleOrNull() ?: return null] ?: return null
            return tens * 10 + ones
        }
        if (token.length == 1) return digits[token[0]] ?: return null
        return null
    }
}

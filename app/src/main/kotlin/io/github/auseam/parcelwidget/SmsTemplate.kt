package io.github.auseam.parcelwidget

import java.text.Normalizer
import java.util.Locale

internal enum class Mark(val label: String) { COMPANY("快递公司"), PLACE("取件地点"), CODE("取件码") }

internal fun templateText(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFKC).replace('—','-').replace('–','-').trim()

internal data class Slot(val before: String, val after: String, val pattern: String) {
    private val matcher = Regex(Regex.escape(before) + "(" + pattern + ")(?=" + Regex.escape(after) + ")", RegexOption.IGNORE_CASE)
    fun find(text: String): MatchGroup? {
        val hits = matcher.findAll(text).take(2).toList()
        return hits.singleOrNull()?.groups?.get(1)
    }
}

internal data class SmsTemplate(val name: String, val order: List<Mark>, val slots: List<Slot>) {
    fun extract(text: String): Pickup? {
        if (text.length !in 1..8192) return null
        val hits = slots.map { it.find(text) ?: return null }
        if (order.zipWithNext().any { (a,b) -> hits[a.ordinal].range.last >= hits[b.ordinal].range.first }) return null
        val companySlot = slots[Mark.COMPANY.ordinal]
        if (companySlot.before.lastOrNull() in listOf('【','[') && companySlot.after.firstOrNull() in listOf('】',']')) {
            val span = hits[order.first().ordinal].range.first..hits[order.last().ordinal].range.last
            if (signature.findAll(text).any { sign ->
                sign.range.first in span && hits.none { it.range.first in sign.range || it.range.last in sign.range }
            }) return null
        }
        val company = hits[0].value
        val location = hits[1].value.trim()
        val code = hits[2].value.uppercase(Locale.ROOT)
        if (location.isBlank() || !PickupRules.validCode(code)) return null
        return Pickup(code, "$company  $location", null, byTemplate = true)
    }

    companion object {
        private val signature = Regex("""[【\[][^】\]\r\n]{1,40}[】\]]""")
        // Keep only short anchors next to marked fields. Digits outside the fields may be private or variable.
        private fun anchor(chars: String): String {
            val near = chars.take(5).takeWhile { !it.isDigit() && !it.isSurrogate() && it != '\n' }
            val delimiter = near.indexOfFirst { !it.isLetterOrDigit() && !it.isWhitespace() }
            return if (delimiter >= 0) near.take(delimiter + 1) else near
        }

        private fun shape(value: String, code: Boolean): String {
            val tokens = Regex("[0-9]+|[A-Za-z]+|[^0-9A-Za-z]+")
            return tokens.findAll(value).joinToString("") {
                val part = it.value
                when {
                    part.first() in '0'..'9' -> if (code) "[0-9]{1,8}" else "[0-9]{1,4}"
                    code && part.first().isLetter() -> "[A-Za-z]{1,8}"
                    else -> Regex.escape(part)
                }
            }
        }

        fun learn(text: String, ranges: Map<Mark,IntRange>): SmsTemplate {
            require(ranges.size == Mark.entries.size) { "请标记快递公司、取件地点和取件码" }
            val order = Mark.entries.sortedBy { ranges.getValue(it).first }
            for (r in ranges.values) require(!r.isEmpty() && r.first >= 0 && r.last < text.length) { "请重新选择文字" }
            require(order.zipWithNext().all { (a,b) -> ranges.getValue(a).last < ranges.getValue(b).first }) { "三个字段不能重叠" }
            val values = Mark.entries.map { text.substring(ranges.getValue(it)) }
            require(values.take(2).all { it.length in 1..40 && it.isNotBlank() && it == it.trim() }) { "公司和地点各选 1–40 个字符，首尾不要包含空格" }
            require(PickupRules.validCode(values[2].uppercase(Locale.ROOT))) { "请选完整取件码，包括中间的分隔符" }
            val safe = requireNotNull(PickupRules.safeText(text)) { "这条短信含有安全验证或金融信息" }
            val slots = Mark.entries.map { field ->
                val range = ranges.getValue(field)
                val index = order.indexOf(field)
                val prev = order.getOrNull(index-1)?.let { ranges.getValue(it).last + 1 } ?: 0
                val next = order.getOrNull(index+1)?.let { ranges.getValue(it).first } ?: text.length
                val left = anchor(text.substring(prev,range.first).takeLast(5).reversed()).reversed()
                val right = anchor(text.substring(range.last+1,next).take(5))
                val value = values[field.ordinal]
                val pattern = when (field) {
                    Mark.COMPANY -> Regex.escape(value)
                    Mark.PLACE -> if (value.none(Char::isDigit) && left.isNotEmpty() && right.isNotEmpty())
                        """[\p{L}\p{N}· -]{1,40}?""" else shape(value,false)
                    Mark.CODE -> "(?<![A-Za-z0-9*-])" + shape(value,true) + "(?![A-Za-z0-9*-])"
                }
                Slot(left,right,pattern)
            }
            val rule = SmsTemplate(values[0],order,slots)
            require(rule.extract(safe.trim())?.let { it.code == values[2].uppercase(Locale.ROOT) && it.station == values[0]+"  "+values[1] } == true) {
                "选区无法唯一定位，请检查首尾字或换一条同格式短信"
            }
            return rule
        }
    }
}

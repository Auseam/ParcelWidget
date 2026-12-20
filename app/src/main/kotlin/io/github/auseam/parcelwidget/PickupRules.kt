package io.github.auseam.parcelwidget

import io.github.auseam.parcelwidget.util.SmsParser
import java.text.Normalizer
import java.util.Locale

data class Pickup(val code: String, val station: String, val tracking: String?, val byTemplate: Boolean = false)

object PickupRules {
    private val upstream = SmsParser()
    private val security = Regex("验证码|校验码|动态密码|支付口令|一次性密码|银行卡|登录密码|verification code|one.time password", RegexOption.IGNORE_CASE)
    private val clausePattern = Regex("""[^，,。；;！!\n]+""")
    private val caution = Regex("请勿|切勿|不要|勿向|谨防|不得泄露")
    private val financialSender = Regex("""^[【\[][^】\]]{0,16}(?:银行|支付|网银)[^】\]]{0,12}[】\]]""")
    private val writtenDate = Regex("""(?<![A-Za-z0-9])(?:19|20)\d{2}[-./](?:0?[1-9]|1[012])[-./](?:0?[1-9]|[12]\d|3[01])(?![A-Za-z0-9])""")
    private val logistics = Regex("快递|快件|包裹|驿站|丰巢|速递|快递柜|智能柜|自提柜|物流|菜鸟|兔喜|中通|圆通|申通|韵达|顺丰|极兔|邮政|京东|熊猫快收|妈妈驿站")
    private val labels = "取件码|取货码|提货码|签收码|自提码|开柜码|提货号|取件编号|取件编码|提货编码|快件码|快遞碼|取件編號|包裹碼"
    private const val codeToken = "[A-Za-z0-9]+(?:[-*][A-Za-z0-9]+)*"
    private val prefix = Regex("""(?:$labels)(?:分别)?\s*(?:是|为)?\s*[:："'“『「（(【\[]*\s*($codeToken(?:\s*[,，、/]\s*$codeToken)*)(?![A-Za-z0-9-])""")
    private val codeInstruction = """(?:请用|请凭|凭)\s*[:：“"【(]*\s*($codeToken)(?![A-Za-z0-9-])\s*[”"】)]*\s*"""
    private val general = Regex(codeInstruction + "(?:到|至|在|前往|领取|取件|取货|提取|开柜)")
    private val comePick = Regex(codeInstruction + """来取(?:件|货)?(?=\s*(?:[,，.。；;!！?？]|$))""")
    private val arrivedParcel = Regex("(?:快递|快件|包裹)(?:已到|已送达|已放|已存|待领取|待取件)")
    private val suffix = Regex("""(?<![A-Za-z0-9-])($codeToken)\s*(?:为|是)(?:您的|你的)?(?:$labels)""")
    // Some SF delivery notices put a pickup code directly after the pickup point name.
    private val sfUnlabeledCode = Regex(
        """\A\s*【顺丰速运】[^。！？!?\r\n]{0,60}您的(?:快递|快件|包裹)\s*""" +
            """(?:(SF[0-9]{10,18})\s*)?(?:已为您放在|已为您放至|已放在|已放至|已存放至|已存放在)""" +
            """[^，,。；;！？!?\r\n]{0,80}?顺丰快递[ \t]+([0-9]-[0-9]-[0-9]{5})[。.!]?\s*\z"""
    )
    private val date = Regex("""(?:(?:19|20)\d{2}[-.]?(?:0?[1-9]|1[012])[-.]?(?:0?[1-9]|[12]\d|3[01])|\d{1,2}[-.]\d{1,2}[-.](?:19|20)\d{2})""")
    private val brand = Regex("""[【\[]([^】\]\r\n]{2,20})[】\]]""")
    private val tracking = Regex("""(?:运单号|快递单号|物流单号|单号)\s*[为是:：]?\s*([A-Za-z]{0,4}\d{8,22})(?![A-Za-z0-9])""")
    private val station = Regex("""(?:已到达|已送达|已存放至|已放至|已放入|已到|到|至|在|位于)\s*([\p{IsHan}A-Za-z0-9·-]{1,28}?(?:驿站|快递柜|服务站|自提点|代收点|快递点))""")
    private val destinationStart = Regex("已为您放在|已存放在|已放在|已放至|已送达|已到达|已到|请前往")
    private val campusPoint = Regex("""南苑|(?:星苑|示例村)\s*([0-9]{1,4})\s*栋|(?<![A-Za-z0-9])(?:A7|B202)(?![A-Za-z0-9])""", RegexOption.IGNORE_CASE)
    private val carrier = Regex("菜鸟驿站|驿小哥|顺丰|中通|申通|圆通|韵达|极兔|京东|邮政|丰巢")
    internal fun campusLocation(text: String): String? =
        campusPoint.find(text)?.value?.replace(Regex("\\s+"), "")?.uppercase(Locale.ROOT)

    fun validCode(value: String): Boolean =
        value.length in 3..12 && value.matches(Regex(codeToken)) && value.any(Char::isDigit) &&
            value.count(Char::isDigit) <= 8 && !date.matches(value) && !value.contains(Regex("""\d{9}"""))

    internal fun safeText(body: String): String? {
        if (body.length !in 1..8192) return null
        val normalized = Normalizer.normalize(body, Normalizer.Form.NFKC).replace('—','-').replace('–','-')
        if (financialSender.containsMatchIn(normalized)) return null
        val withoutAdvice = clausePattern.replace(normalized) { clause ->
            if (security.containsMatchIn(clause.value) && caution.containsMatchIn(clause.value) && clause.value.none(Char::isDigit)) "。" else clause.value
        }
        return withoutAdvice.takeUnless { security.containsMatchIn(it) }
    }

    fun parse(body: String): List<Pickup> = parseWithTemplates(body, emptyList())

    internal fun parseWithTemplates(body: String, rules: List<SavedTemplate>): List<Pickup> {
        val safe = safeText(body) ?: return emptyList()
        val text = writtenDate.replace(safe,"日期")
        val custom = rules.firstNotNullOfOrNull { it.rule.extract(safe.trim()) }
        val base = upstream.parseSms(text)
        val codes = linkedSetOf<String>()
        fun add(raw: String) {
            raw.split(Regex("[,，、/]")).map { it.trim().uppercase(Locale.ROOT) }.filter(::validCode).forEach(codes::add)
        }
        prefix.findAll(text).forEach { add(it.groupValues[1]) }
        suffix.findAll(text).forEach { add(it.groupValues[1]) }
        if (logistics.containsMatchIn(text)) {
            general.findAll(text).forEach { add(it.groupValues[1]) }
            if (arrivedParcel.containsMatchIn(text)) comePick.findAll(text).forEach { add(it.groupValues[1]) }
            // Keep upstream's historical spellings and locker support under explicit pickup context.
            if (codes.isEmpty() && Regex("提货编号|收货编码|签收编码|提貨號碼|快件碼|貨品碼").containsMatchIn(text)) add(base.code)
        }
        val sfNotice = if (codes.isEmpty()) sfUnlabeledCode.find(text) else null
        if (sfNotice != null) add(sfNotice.groupValues[2])
        val address = base.address.takeIf { it.isNotBlank() && base.lockerNumber.isNotEmpty() }
            ?: station.find(text)?.groupValues?.get(1) ?: brand.find(text)?.groupValues?.get(1)
            ?: base.address.takeIf { it.isNotBlank() } ?: logistics.find(text)?.value ?: "取件点"
        val waybill = tracking.find(text)?.groupValues?.get(1)?.uppercase(Locale.ROOT)
            ?: sfNotice?.groups?.get(1)?.value
        val addressText = StringBuilder(text)
        for (pattern in listOf(prefix, suffix, general, comePick, tracking)) {
            pattern.findAll(text).forEach { match ->
                match.groups[1]?.range?.forEach { index -> addressText[index] = ' ' }
            }
        }
        val clauses = clausePattern.findAll(addressText).map { it.value }.toList()
        val destination = clauses.firstNotNullOfOrNull { clause ->
            val marker = destinationStart.find(clause) ?: return@firstNotNullOfOrNull null
            campusLocation(clause.substring(marker.range.last + 1))
        }
        val location = destination ?: campusLocation(addressText.toString())
        val label = if (location == null) address.take(40) else {
            val name = brand.find(text)?.groupValues?.get(1) ?: carrier.find(text)?.value
            listOfNotNull(name?.takeUnless { it == location }, location).joinToString("  ")
        }
        if (custom != null) {
            codes.add(custom.code)
            return codes.map { if (it == custom.code) custom.copy(tracking=waybill) else Pickup(it,label,waybill) }
        }
        return codes.map { Pickup(it, label, waybill) }
    }
}

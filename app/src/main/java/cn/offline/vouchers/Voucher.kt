package cn.offline.vouchers

import java.math.BigInteger
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

internal enum class Category(val key: String, val label: String) {
    WECHAT("wechat", "微信立减金"), ALIPAY("alipay", "支付宝立减金"), MEITUAN("meituan", "美团团购券"), DOUYIN("douyin", "抖音团购券"), OTHER("other", "其他自用");
    companion object { fun from(key: String) = values().firstOrNull { it.key == key } }
}
internal enum class VoucherStatus(val key: String, val label: String) {
    UNUSED("unused", "未使用"), USED("used", "已使用"), EXPIRED("expired", "已过期");
    companion object { fun from(key: String) = values().firstOrNull { it.key == key } }
}
internal data class Voucher(
    val id: String, val name: String, val category: String, val amountCents: Long?, val expiryDate: String?, val expiryTime: String?,
    val scope: String, val status: String, val notes: String, val createdAt: Long, val updatedAt: Long
)
internal enum class DueFilter { ALL, OVERDUE, TODAY, NEXT_7, NO_DATE }
internal enum class SortOrder { EXPIRY, UPDATED, AMOUNT }

internal object VoucherRules {
    private val dateFormatter = DateTimeFormatter.ofPattern("uuuu-MM-dd", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT)
    private val uuidPattern = Regex("(?i)^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
    const val MAX_CENTS = 99_999_999_999L
    /** 到期时间缺省值：当天最后时刻，与设计稿一致。 */
    const val DEFAULT_EXPIRY_TIME = "23:59"
    fun parseAmount(text: String): Long? {
        val value = text.trim()
        if (value.isEmpty()) return null
        require(value.length <= 12) { "金额超出允许范围" }
        require(Regex("^(0|[1-9][0-9]*)(\\.[0-9]{1,2})?$").matches(value)) { "金额须为非负元数，最多两位小数" }
        val parts = value.split('.')
        val fraction = (parts.getOrElse(1) { "" } + "00").take(2)
        val cents = BigInteger(parts[0]).multiply(BigInteger.valueOf(100)).add(BigInteger.valueOf(fraction.toLong()))
        require(cents <= BigInteger.valueOf(MAX_CENTS)) { "金额超出允许范围" }
        return cents.toLong()
    }
    fun parseDate(value: String?): LocalDate? {
        if (value.isNullOrBlank()) return null
        require(Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}$").matches(value)) { "日期格式须为 YYYY-MM-DD" }
        return try { LocalDate.parse(value, dateFormatter).also { require(it.year in 1..9999) } } catch (_: Exception) { throw IllegalArgumentException("请输入有效的日历日期") }
    }
    /** 到期时间：严格 HH:mm（00–23 时、00–59 分）。空串按缺省 23:59 处理，无到期日时返回 null。 */
    fun parseExpiryTime(value: String?, hasExpiryDate: Boolean): String? {
        if (!hasExpiryDate) return null
        val text = value?.trim().orEmpty()
        if (text.isEmpty()) return DEFAULT_EXPIRY_TIME
        require(Regex("^([01][0-9]|2[0-3]):[0-5][0-9]$").matches(text)) { "到期时间格式须为 HH:mm" }
        return text
    }
    fun amountText(cents: Long?): String = cents?.let { "¥%d.%02d".format(Locale.ROOT, it / 100, it % 100) } ?: "未填写"
    fun dueHint(v: Voucher, today: LocalDate): String? {
        if (v.status != VoucherStatus.UNUSED.key || v.expiryDate == null) return null
        val date = parseDate(v.expiryDate) ?: return null
        return when {
            date.isBefore(today) -> "到期日已过"
            date == today -> "今日到期"
            !date.isAfter(today.plusDays(7)) -> "7天内到期"
            else -> null
        }
    }
    fun validate(v: Voucher) {
        require(uuidPattern.matches(v.id)) { "记录标识无效" }
        require(v.name == v.name.trim() && v.name.isNotEmpty() && v.name.length <= 100) { "名称须为1–100个字符" }
        require(Category.from(v.category) != null) { "分类无效" }
        require(v.amountCents == null || v.amountCents in 0..MAX_CENTS) { "金额超出允许范围" }
        require(v.expiryDate == null || v.expiryDate.isNotBlank()) { "未填写日期必须为 null" }
        parseDate(v.expiryDate)
        // 到期日与到期时间同在：没有日期就没有时间，有日期就必须带时间
        require((v.expiryDate == null) == (v.expiryTime == null)) { "到期时间必须与到期日同时填写" }
        if (v.expiryTime != null) parseExpiryTime(v.expiryTime, true)
        require(v.scope.length <= 500) { "适用范围不能超过500个字符" }
        require(VoucherStatus.from(v.status) != null) { "状态无效" }
        require(v.notes.length <= 2000) { "备注不能超过2000个字符" }
        require(v.createdAt >= 0 && v.updatedAt >= v.createdAt) { "记录时间无效" }
    }
    fun filtered(records: List<Voucher>, query: String, category: String?, status: String?, due: DueFilter, sort: SortOrder, today: LocalDate): List<Voucher> {
        val needle = query.trim().lowercase(Locale.ROOT)
        val filtered = records.filter { v ->
            (needle.isEmpty() || listOf(v.name, v.scope, v.notes).any { it.lowercase(Locale.ROOT).contains(needle) }) &&
            (category == null || v.category == category) && (status == null || v.status == status) && when (due) {
                DueFilter.ALL -> true
                DueFilter.NO_DATE -> v.status == VoucherStatus.UNUSED.key && v.expiryDate == null
                else -> {
                    if (v.status != VoucherStatus.UNUSED.key || v.expiryDate == null) false else {
                        val date = parseDate(v.expiryDate)!!
                        when (due) {
                            DueFilter.OVERDUE -> date.isBefore(today)
                            DueFilter.TODAY -> date == today
                            DueFilter.NEXT_7 -> date.isAfter(today) && !date.isAfter(today.plusDays(7))
                            else -> false
                        }
                    }
                }
            }
        }
        return when (sort) {
            SortOrder.EXPIRY -> filtered.sortedWith(compareBy<Voucher>({ it.expiryDate == null }, { it.expiryDate ?: "9999-12-31" }, { it.amountCents == null }, { it.amountCents ?: 0L }).thenByDescending { it.updatedAt }.thenBy { it.id })
            SortOrder.UPDATED -> filtered.sortedWith(compareByDescending<Voucher> { it.updatedAt }.thenBy { it.id })
            SortOrder.AMOUNT -> filtered.sortedWith(compareBy<Voucher>({ it.amountCents == null }, { -(it.amountCents ?: 0L) }).thenByDescending { it.updatedAt }.thenBy { it.id })
        }
    }
}

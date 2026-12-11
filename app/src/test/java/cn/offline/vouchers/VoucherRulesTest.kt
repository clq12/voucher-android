package cn.offline.vouchers

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.util.UUID

class VoucherRulesTest {
    private fun record(name: String = "咖啡", id: String = UUID.randomUUID().toString(), status: String = "unused", date: String? = null,
                       amount: Long? = null, scope: String = "全店", notes: String = "", time: String? = if (date == null) null else VoucherRules.DEFAULT_EXPIRY_TIME) =
        Voucher(id, name, "wechat", amount, date, time, scope, status, notes, 100, 100)

    @Test fun amountIsExactAndDistinguishesNullFromZero() {
        assertNull(VoucherRules.parseAmount("  "))
        assertEquals(0L, VoucherRules.parseAmount("0")); assertEquals(0L, VoucherRules.parseAmount("0.00"))
        assertEquals(1230L, VoucherRules.parseAmount("12.3")); assertEquals(1234L, VoucherRules.parseAmount("12.34"))
        assertEquals(VoucherRules.MAX_CENTS, VoucherRules.parseAmount("999999999.99"))
        assertEquals("未填写", VoucherRules.amountText(null)); assertEquals("¥0.00", VoucherRules.amountText(0))
        listOf("-1", "1.001", "1e2", "NaN", "¥3", "1,000", "1000000000.00").forEach { bad ->
            try { VoucherRules.parseAmount(bad); fail("expected rejection: " + bad) } catch (_: IllegalArgumentException) { }
        }
    }
    @Test fun dateParsingAndDueBoundariesUseCalendarDays() {
        assertEquals(LocalDate.of(2024, 2, 29), VoucherRules.parseDate("2024-02-29"))
        listOf("2023-02-29", "2024-02-30", "2024/02/01", "0000-01-01").forEach { bad ->
            try { VoucherRules.parseDate(bad); fail("expected rejection: " + bad) } catch (_: IllegalArgumentException) { }
        }
        val today = LocalDate.of(2026, 12, 8)
        assertEquals("到期日已过", VoucherRules.dueHint(record(date = "2026-12-07"), today))
        assertEquals("今日到期", VoucherRules.dueHint(record(date = "2026-12-08"), today))
        assertEquals("7天内到期", VoucherRules.dueHint(record(date = "2026-12-15"), today))
        assertNull(VoucherRules.dueHint(record(date = "2026-12-16"), today))
        assertNull(VoucherRules.dueHint(record(status = "used", date = "2026-12-07"), today))
        assertNull(VoucherRules.dueHint(record(status = "expired", date = "2026-12-07"), today))
    }
    @Test fun filteringCombinesTextCategoryStatusAndDueAndKeepsNullsLast() {
        val today = LocalDate.of(2026, 12, 8)
        val a = record("咖啡券", date = "2026-12-09", amount = null, scope = "全店优惠")
        val b = record("咖啡券", status = "used", date = "2026-12-09", amount = 0)
        val c = record("餐饮", date = null, amount = 900)
        assertEquals(listOf(a), VoucherRules.filtered(listOf(c, b, a), "优惠", "wechat", "unused", DueFilter.NEXT_7, SortOrder.AMOUNT, today))
        assertEquals(listOf(b, a), VoucherRules.filtered(listOf(c, a, b), "咖啡", "wechat", null, DueFilter.ALL, SortOrder.AMOUNT, today))
        assertEquals(listOf(c, b, a), VoucherRules.filtered(listOf(c, a, b), "", null, null, DueFilter.ALL, SortOrder.AMOUNT, today))
    }
    @Test fun dueFiltersUseUnusedStatusAndCalendarBoundaries() {
        val today = LocalDate.of(2026, 12, 8)
        val yesterday = record(date = "2026-12-07"); val current = record(date = "2026-12-08")
        val tomorrow = record(date = "2026-12-09"); val seventh = record(date = "2026-12-15")
        val eighth = record(date = "2026-12-16"); val used = record(status = "used", date = "2026-12-07")
        val missing = record()
        val all = listOf(yesterday, current, tomorrow, seventh, eighth, used, missing)
        fun filtered(d: DueFilter) = VoucherRules.filtered(all, "", null, null, d, SortOrder.EXPIRY, today)
        assertEquals(listOf(yesterday), filtered(DueFilter.OVERDUE))
        assertEquals(listOf(current), filtered(DueFilter.TODAY))
        assertEquals(listOf(tomorrow, seventh), filtered(DueFilter.NEXT_7))
        assertEquals(listOf(missing), filtered(DueFilter.NO_DATE))
        assertEquals("used", used.status); assertEquals("unused", yesterday.status)
    }
    @Test fun searchTreatsPercentAndUnderscoreAsLiteralAndSearchesNotesIgnoringCase() {
        val literal = record(name = "50%_券", notes = "VIP门店"); val other = record(name = "普通券")
        val all = listOf(literal, other)
        fun result(q: String) = VoucherRules.filtered(all, q, null, null, DueFilter.ALL, SortOrder.EXPIRY, LocalDate.of(2026, 12, 8))
        assertEquals(listOf(literal), result("%_")); assertEquals(listOf(literal), result(" vip "))
        assertTrue(result(".*").isEmpty())
    }
    @Test fun expirySortUsesAmountAscendingAsSecondaryKey() {
        val earlier = record(name = "较早到期", date = "2026-12-08", amount = 9000)
        val sameDayHigh = record(name = "同日较高", date = "2026-12-10", amount = 1200)
        val sameDayLow = record(name = "同日较低", date = "2026-12-10", amount = 500)
        val sameDayMissing = record(name = "同日未填金额", date = "2026-12-10", amount = null)
        val later = record(name = "较晚到期", date = "2026-12-12", amount = 100)
        val all = listOf(later, sameDayMissing, sameDayHigh, earlier, sameDayLow)
        assertEquals(
            listOf(earlier, sameDayLow, sameDayHigh, sameDayMissing, later),
            VoucherRules.filtered(all, "", null, null, DueFilter.ALL, SortOrder.EXPIRY, LocalDate.of(2026, 12, 8))
        )
    }
    @Test fun stableSortPlacesMissingValuesLastAndUsesIdForTies() {
        val a = record(id = "00000000-0000-4000-8000-000000000001", amount = 0, date = "2026-12-08")
        val b = a.copy(id = "00000000-0000-4000-8000-000000000002"); val missing = record(amount = null, date = null)
        val all = listOf(missing, b, a)
        assertEquals(listOf(a, b, missing), VoucherRules.filtered(all, "", null, null, DueFilter.ALL, SortOrder.EXPIRY, LocalDate.of(2026, 12, 8)))
        assertEquals(listOf(a, b, missing), VoucherRules.filtered(all, "", null, null, DueFilter.ALL, SortOrder.AMOUNT, LocalDate.of(2026, 12, 8)))
    }
    @Test fun expiryTimeDefaultsToLastMinuteAndKeepsExplicitValue() {
        assertEquals("23:59", VoucherRules.parseExpiryTime(null, true))
        assertEquals("23:59", VoucherRules.parseExpiryTime("  ", true))
        assertEquals("23:59", VoucherRules.DEFAULT_EXPIRY_TIME)
        assertEquals("09:00", VoucherRules.parseExpiryTime("09:00", true))
        assertEquals("00:00", VoucherRules.parseExpiryTime("00:00", true))
        assertEquals("23:59", VoucherRules.parseExpiryTime("23:59", true))
        // 没有到期日就不该有时间
        assertNull(VoucherRules.parseExpiryTime(null, false))
        assertNull(VoucherRules.parseExpiryTime("09:00", false))
    }
    @Test fun expiryTimeRejectsOutOfRangeAndMalformedValues() {
        listOf("24:00", "23:60", "9:00", "239", "23-59", "10:9", "1:2", "abc", "23:59:00", " 9:00 ").forEach { bad ->
            try { VoucherRules.parseExpiryTime(bad, true); fail("expected rejection: " + bad) } catch (_: IllegalArgumentException) { }
        }
    }
    @Test fun expiryDateAndTimeMustBePresentTogether() {
        // 有日期没时间、有时间没日期都不能通过校验
        val withDateNoTime = record(date = "2026-12-10", time = null)
        val withTimeNoDate = record(date = null, time = "23:59")
        try { VoucherRules.validate(withDateNoTime); fail("expected rejection: date without time") } catch (_: IllegalArgumentException) { }
        try { VoucherRules.validate(withTimeNoDate); fail("expected rejection: time without date") } catch (_: IllegalArgumentException) { }
        // 两者都在、两者都缺都通过
        VoucherRules.validate(record(date = "2026-12-10"))
        VoucherRules.validate(record(date = "2026-12-10", time = "09:30"))
        VoucherRules.validate(record(date = null, time = null))
        // 有日期但时间格式非法也拒
        try { VoucherRules.validate(record(date = "2026-12-10", time = "24:00")); fail("expected rejection: bad time") } catch (_: IllegalArgumentException) { }
    }
}

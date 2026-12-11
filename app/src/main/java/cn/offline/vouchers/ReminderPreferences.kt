package cn.offline.vouchers

import android.app.Activity
import android.content.Context
import android.content.Intent
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

/** Reminder settings deliberately live outside vouchers.db and JSON backup v1. */
internal data class ReminderRule(val enabled: Boolean = true, val days: Int = 1, val hour: Int = 9, val minute: Int = 0) {
    init { require(days in 0..365 && hour in 0..23 && minute in 0..59) }
}
internal data class ReminderOverride(val rule: ReminderRule?, val calendar: Boolean = false)
internal data class SelectedCalendar(val id: Long, val account: String, val accountType: String, val name: String)
internal class ReminderPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("reminders-v1", Context.MODE_PRIVATE)
    var notifications: Boolean
        get() = prefs.getBoolean("notifications", true)
        set(value) { put { putBoolean("notifications", value) } }
    var calendarEnabled: Boolean
        get() = prefs.getBoolean("calendarEnabled", false)
        set(value) { put { putBoolean("calendarEnabled", value); if(value) putBoolean("calendarEverEnabled",true) } }
    val calendarEverEnabled get() = prefs.getBoolean("calendarEverEnabled",false)
    var defaults: ReminderRule
        get() = rule("default", true)
        set(value) { putRule("default", value) }
    fun saveGlobal(notifications: Boolean, rule: ReminderRule, calendar: Boolean) = put {
        putBoolean("notifications",notifications);putBoolean("calendarEnabled",calendar)
        if(calendar)putBoolean("calendarEverEnabled",true)
        writeRule(this,"default",rule)
    }
    fun override(id: String): ReminderOverride = ReminderOverride(
        if (prefs.getBoolean("override.$id", false)) rule("record.$id", true) else null,
        prefs.getBoolean("calendar.$id", false)
    )
    fun setOverride(id: String, value: ReminderOverride) = put {
        putBoolean("override.$id", value.rule != null)
        putBoolean("calendar.$id", value.calendar)
        value.rule?.let { writeRule(this, "record.$id", it) }
    }
    fun effective(id: String) = override(id).rule ?: defaults
    val installationToken: String
        get() = synchronized(ReminderCoordinator.lock) {
            prefs.getString("installationToken", null) ?: UUID.randomUUID().toString().also { value -> put { putString("installationToken", value) } }
        }
    var selectedCalendar: SelectedCalendar?
        get() = prefs.getString("calendar.account", null)?.let {
            SelectedCalendar(prefs.getLong("calendar.id", -1), it, prefs.getString("calendar.type", "").orEmpty(), prefs.getString("calendar.name", "").orEmpty())
        }
        set(value) { put {
            if (value == null) { remove("calendar.id"); remove("calendar.account"); remove("calendar.type"); remove("calendar.name") }
            else { putLong("calendar.id", value.id); putString("calendar.account", value.account); putString("calendar.type", value.accountType); putString("calendar.name", value.name) }
        } }
    fun delivered(id: String) = prefs.getString("delivered.$id", null)
    fun markDelivered(id: String, token: String) = put { putString("delivered.$id", token) }
    fun clearDelivered(id: String, previous: String?) = put { if(previous==null) remove("delivered.$id") else putString("delivered.$id",previous) }
    fun calendarLink(id: String): Long? = if (prefs.contains("event.$id")) prefs.getLong("event.$id", -1) else null
    fun linkCalendar(id: String, eventId: Long?) = put { if (eventId == null) remove("event.$id") else putLong("event.$id", eventId) }
    var error: String
        get() = prefs.getString("error", "").orEmpty()
        set(value) { put { putString("error", value) } }
    var lastRefresh: Long
        get() = prefs.getLong("lastRefresh", 0)
        set(value) { put { putLong("lastRefresh", value) } }
    private fun rule(prefix: String, fallback: Boolean) = ReminderRule(prefs.getBoolean("$prefix.enabled", fallback), prefs.getInt("$prefix.days", 1).coerceIn(0,365), prefs.getInt("$prefix.hour",9).coerceIn(0,23), prefs.getInt("$prefix.minute",0).coerceIn(0,59))
    private fun putRule(prefix: String, value: ReminderRule) = put { writeRule(this,prefix,value) }
    private fun writeRule(editor: android.content.SharedPreferences.Editor, prefix: String, value: ReminderRule) {
        editor.putBoolean("$prefix.enabled",value.enabled).putInt("$prefix.days",value.days).putInt("$prefix.hour",value.hour).putInt("$prefix.minute",value.minute)
    }
    private fun put(block: android.content.SharedPreferences.Editor.() -> Unit) = synchronized(ReminderCoordinator.lock) {
        check(prefs.edit().apply(block).commit()) { "提醒设置保存失败，请重试" }
    }
}

internal data class ReminderCandidate(val voucher: Voucher, val rule: ReminderRule, val at: Instant, val token: String)
internal object ReminderPlan {
    fun candidate(v: Voucher, rule: ReminderRule, now: Instant, zone: ZoneId): ReminderCandidate? {
        val expiry = VoucherRules.parseDate(v.expiryDate) ?: return null
        val today = now.atZone(zone).toLocalDate()
        if (!rule.enabled || v.status != VoucherStatus.UNUSED.key || expiry.isBefore(today)) return null
        // atZone resolves a DST gap forward and chooses the earlier offset in an overlap.
        val planned = expiry.minusDays(rule.days.toLong()).atTime(LocalTime.of(rule.hour,rule.minute)).atZone(zone).toInstant()
        return ReminderCandidate(v,rule,planned,"${v.id}|${v.expiryDate}|${rule.days}|${rule.hour}:${rule.minute}")
    }
    fun canCatchUp(candidate: ReminderCandidate, now: Instant, zone: ZoneId): Boolean {
        val today = now.atZone(zone).toLocalDate()
        val plannedDay = candidate.at.atZone(zone).toLocalDate()
        return !candidate.at.isAfter(now) && (plannedDay == today || plannedDay == today.minusDays(1))
    }
    fun next(candidates: List<ReminderCandidate>, now: Instant, zone: ZoneId): Instant {
        // The daily wake also removes notifications/calendar entries that became expired overnight.
        val midnight = now.atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant()
        return candidates.map { it.at }.filter { it.isAfter(now) }.minOrNull()?.let { minOf(it,midnight) } ?: midnight
    }
}

object ReminderNavigation {
    const val EXTRA_VOUCHER_ID = "cn.offline.vouchers.extra.VOUCHER_ID"
    fun openSettings(activity: Activity, voucherId: String? = null) {
        activity.startActivity(Intent(activity,ReminderSettingsActivity::class.java).apply { voucherId?.let { putExtra(EXTRA_VOUCHER_ID,it) } })
    }
}

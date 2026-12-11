package cn.offline.vouchers

import android.Manifest
import android.content.ContentProviderOperation
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import java.time.LocalDate
import java.time.ZoneId

internal data class OwnedCalendarEvent(val id: Long, val calendarId: Long, val description: String, val voucherId: String, val values: ContentValues = ContentValues())

/** Never trusts a persisted event id. Ownership is proven again inside each atomic batch. */
internal class ReminderCalendar(private val context: Context, private val preferences: ReminderPreferences) {
    private val resolver: ContentResolver get() = context.contentResolver
    private val prefix get() = "[优惠记录:${preferences.installationToken}:"
    private fun marker(voucherId: String) = "$prefix$voucherId]"
    fun permitted() = context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED && context.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED
    fun writableCalendars(): List<SelectedCalendar> {
        check(permitted()) { "日历权限未开启；请授权后重试，未影响本地记录" }
        return resolver.query(CalendarContract.Calendars.CONTENT_URI,
            arrayOf(CalendarContract.Calendars._ID,CalendarContract.Calendars.ACCOUNT_NAME,CalendarContract.Calendars.ACCOUNT_TYPE,CalendarContract.Calendars.CALENDAR_DISPLAY_NAME),
            "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ?", arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString()), null)?.use { cursor ->
            buildList { while(cursor.moveToNext()) add(SelectedCalendar(cursor.getLong(0),cursor.getString(1).orEmpty(),cursor.getString(2).orEmpty(),cursor.getString(3).orEmpty())) }
        } ?: error("日历服务未返回日历列表，请重试")
    }
    internal fun ownedEvents(): List<OwnedCalendarEvent> {
        check(permitted()) { "日历权限未开启，暂无法更新或清理已创建的日程" }
        return resolver.query(CalendarContract.Events.CONTENT_URI,
            arrayOf(CalendarContract.Events._ID,CalendarContract.Events.CALENDAR_ID,CalendarContract.Events.DESCRIPTION,CalendarContract.Events.CUSTOM_APP_PACKAGE,
                CalendarContract.Events.TITLE,CalendarContract.Events.DTSTART,CalendarContract.Events.DTEND,CalendarContract.Events.EVENT_TIMEZONE,CalendarContract.Events.ALL_DAY,CalendarContract.Events.HAS_ALARM,CalendarContract.Events.CUSTOM_APP_URI),
            "${CalendarContract.Events.CUSTOM_APP_PACKAGE} = ? AND ${CalendarContract.Events.DESCRIPTION} LIKE ? AND ${CalendarContract.Events.DELETED} = 0",
            arrayOf(context.packageName,"$prefix%"),null)?.use { cursor ->
            buildList {
                while(cursor.moveToNext()) {
                    val description = cursor.getString(2).orEmpty()
                    val firstLine = description.lineSequence().firstOrNull().orEmpty()
                    if(cursor.getString(3) != context.packageName || !firstLine.startsWith(prefix) || !firstLine.endsWith("]")) continue
                    val id = firstLine.removePrefix(prefix).removeSuffix("]")
                    if(!Regex("(?i)^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$").matches(id) || firstLine != marker(id)) continue
                    val values=ContentValues().apply { for(index in 1 until cursor.columnCount) if(!cursor.isNull(index)) put(cursor.getColumnName(index),cursor.getString(index)) }
                    add(OwnedCalendarEvent(cursor.getLong(0),cursor.getLong(1),description,id,values))
                }
            }
        } ?: error("无法读取应用创建的日程，请重试")
    }
    fun synchronize(records: List<Voucher>, zone: ZoneId, today: LocalDate) {
        // Off by default: do not even query the provider until enabled or this install has linked events.
        if(!preferences.calendarEverEnabled && !hasCalendarLinks()) return
        check(permitted()) { "日历权限未开启；日程更新/清理待重试，本地记录已保留" }
        val owned = ownedEvents().groupBy { it.voucherId }
        val selected = preferences.selectedCalendar
        val target = if(preferences.calendarEnabled) {
            check(selected != null) { "尚未选择可写日历，请在设置中明确选择保存账户" }
            writableCalendars().firstOrNull { it == selected } ?: error("所选日历不可写或身份已改变，请重新选择日历；未改动其他日程")
        } else null
        val eligible = records.filter { v ->
            preferences.calendarEnabled && preferences.override(v.id).calendar && preferences.effective(v.id).enabled && v.status == VoucherStatus.UNUSED.key && VoucherRules.parseDate(v.expiryDate)?.let { !it.isBefore(today) } == true
        }.associateBy { it.id }
        val allIds = owned.keys + eligible.keys
        val failures = mutableListOf<String>()
        for(id in allIds) {
            try {
                val events = owned[id].orEmpty().sortedBy { it.id }
                val voucher = eligible[id]
                if(voucher == null) {
                    events.forEach(::deleteOwned)
                    preferences.linkCalendar(id,null)
                } else {
                    val matching = events.firstOrNull { it.calendarId == target!!.id }
                    // Create/update the target before removing obsolete duplicates. A failed provider leaves discoverable owned events for retry.
                    val eventId = upsert(voucher,preferences.effective(id),target!!,zone,matching)
                    preferences.linkCalendar(id,eventId)
                    events.filter { it.id != eventId }.forEach(::deleteOwned)
                }
            } catch(e: Exception) { failures += "${records.firstOrNull { it.id == id }?.name ?: "已移除记录"}：${e.message ?: e.javaClass.simpleName}" }
        }
        if(failures.isNotEmpty()) error("日历同步未完成，可重试：" + failures.take(4).joinToString("；"))
    }
    private fun hasCalendarLinks() = context.getSharedPreferences("reminders-v1",Context.MODE_PRIVATE).all.keys.any { it.startsWith("event.") }
    private fun guard(event: OwnedCalendarEvent) = ContentProviderOperation.newAssertQuery(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI,event.id))
        .withSelection("${CalendarContract.Events.CUSTOM_APP_PACKAGE} = ? AND ${CalendarContract.Events.DESCRIPTION} = ? AND ${CalendarContract.Events.CALENDAR_ID} = ? AND ${CalendarContract.Events.DELETED} = 0",arrayOf(context.packageName,event.description,event.calendarId.toString()))
        .withExpectedCount(1).build()
    private fun deleteOwned(event: OwnedCalendarEvent) {
        val operations = arrayListOf(guard(event),ContentProviderOperation.newDelete(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI,event.id)).withExpectedCount(1).build())
        resolver.applyBatch(CalendarContract.AUTHORITY,operations)
    }
    private fun reminderMatches(eventId: Long, minutes: Int): Boolean = resolver.query(CalendarContract.Reminders.CONTENT_URI,
        arrayOf(CalendarContract.Reminders.MINUTES,CalendarContract.Reminders.METHOD),"${CalendarContract.Reminders.EVENT_ID} = ?",arrayOf(eventId.toString()),null)?.use { cursor ->
        cursor.count==1 && cursor.moveToFirst() && cursor.getInt(0)==minutes && cursor.getInt(1)==CalendarContract.Reminders.METHOD_ALERT
    } ?: error("无法读取日历提醒，请重试")
    private fun upsert(v: Voucher, rule: ReminderRule, calendar: SelectedCalendar, zone: ZoneId, old: OwnedCalendarEvent?): Long {
        val expiry = VoucherRules.parseDate(v.expiryDate)!!
        // Timed expiry-day event; the system calendar reminder is exactly rule.days earlier at the selected local time.
        val begin = expiry.atTime(rule.hour,rule.minute).atZone(zone).toInstant().toEpochMilli()
        val description = marker(v.id) + "\n优惠记录 · 到期提醒\n到期日：${v.expiryDate}\n适用范围：${v.scope}\n备注：${v.notes}\n由优惠记录管理；修改本行标识后 App 将不再修改此事件。"
        val values = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID,calendar.id)
            put(CalendarContract.Events.TITLE,"优惠到期：${v.name}")
            put(CalendarContract.Events.DESCRIPTION,description)
            put(CalendarContract.Events.DTSTART,begin)
            put(CalendarContract.Events.DTEND,begin + 30*60*1000)
            put(CalendarContract.Events.EVENT_TIMEZONE,zone.id)
            put(CalendarContract.Events.ALL_DAY,0)
            put(CalendarContract.Events.HAS_ALARM,1)
            put(CalendarContract.Events.CUSTOM_APP_PACKAGE,context.packageName)
            put(CalendarContract.Events.CUSTOM_APP_URI,"voucher://record/${v.id}")
        }
        val planned=expiry.minusDays(rule.days.toLong()).atTime(rule.hour,rule.minute).atZone(zone).toInstant().toEpochMilli()
        val reminderMinutes=((begin-planned)/60_000).toInt()
        if(old!=null && values.keySet().all { values.getAsString(it)==old.values.getAsString(it) } && reminderMatches(old.id,reminderMinutes)) return old.id
        val operations = ArrayList<ContentProviderOperation>()
        val insertIndex: Int
        if(old == null) {
            insertIndex = 0
            operations += ContentProviderOperation.newInsert(CalendarContract.Events.CONTENT_URI).withValues(values).build()
        } else {
            insertIndex = -1
            operations += guard(old)
            operations += ContentProviderOperation.newUpdate(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI,old.id)).withValues(values).withExpectedCount(1).build()
            operations += ContentProviderOperation.newDelete(CalendarContract.Reminders.CONTENT_URI).withSelection("${CalendarContract.Reminders.EVENT_ID} = ?",arrayOf(old.id.toString())).build()
        }
        val reminder = ContentProviderOperation.newInsert(CalendarContract.Reminders.CONTENT_URI)
            .withValue(CalendarContract.Reminders.MINUTES,reminderMinutes)
            .withValue(CalendarContract.Reminders.METHOD,CalendarContract.Reminders.METHOD_ALERT)
        if(old == null) reminder.withValueBackReference(CalendarContract.Reminders.EVENT_ID,insertIndex) else reminder.withValue(CalendarContract.Reminders.EVENT_ID,old.id)
        operations += reminder.build()
        val results = resolver.applyBatch(CalendarContract.AUTHORITY,operations)
        return old?.id ?: results[insertIndex].uri?.let(ContentUris::parseId) ?: error("日历未返回日程标识；请重试以恢复关联")
    }
}

package cn.offline.vouchers

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentProviderOperation
import android.content.ContentProviderResult
import android.content.ContentValues
import android.content.Context
import android.content.OperationApplicationException
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CalendarContract
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** A transactional provider fake executes real ContentProviderOperation guards/back references. */
class FakeReminderCalendarProvider: ContentProvider() {
    val events=linkedMapOf<Long,ContentValues>()
    val reminders=linkedMapOf<Long,ContentValues>()
    val calendars=linkedMapOf<Long,ContentValues>()
    var nextId=1L;var nextReminder=1L;var batches=0;var failReminder=false;var mutateBeforeBatch: (() -> Unit)?=null
    override fun onCreate()=true
    override fun getType(uri:Uri)="vnd.android.cursor.dir/event"
    override fun query(uri:Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):Cursor {
        val table=when(uri.pathSegments.first()){ "calendars"->calendars;"reminders"->reminders;else->events }
        val columns=projection?:arrayOf("_id")
        val result=MatrixCursor(columns)
        table.forEach{(id,value)->if(matches(uri,id,value,selection,selectionArgs))result.addRow(columns.map{if(it=="_id")id else value.get(it)}.toTypedArray())}
        return result
    }
    private fun matches(uri:Uri,id:Long,value:ContentValues,selection:String?,args:Array<out String>?):Boolean {
        uri.lastPathSegment?.toLongOrNull()?.let{if(id!=it)return false}
        val a=args.orEmpty()
        return when {
            uri.pathSegments.first()=="calendars"->(value.getAsInteger(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL)?:0)>=CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR
            uri.pathSegments.first()=="reminders"->selection==null || value.getAsString(CalendarContract.Reminders.EVENT_ID)==a.firstOrNull()
            selection?.contains("DESCRIPTION} impossible") == true->false
            selection?.contains(" LIKE ")==true->value.getAsString(CalendarContract.Events.CUSTOM_APP_PACKAGE)==a[0] && value.getAsString(CalendarContract.Events.DESCRIPTION).orEmpty().startsWith(a[1].removeSuffix("%")) && value.getAsInteger(CalendarContract.Events.DELETED)!=1
            selection?.contains("description = ?",true)==true->value.getAsString(CalendarContract.Events.CUSTOM_APP_PACKAGE)==a[0] && value.getAsString(CalendarContract.Events.DESCRIPTION)==a[1] && value.getAsString(CalendarContract.Events.CALENDAR_ID)==a[2] && value.getAsInteger(CalendarContract.Events.DELETED)!=1
            else->true
        }
    }
    override fun insert(uri:Uri,values:ContentValues?):Uri {
        check(values!=null)
        if(uri.pathSegments.first()=="reminders") {
            if(failReminder)throw IllegalStateException("injected reminder failure")
            val id=nextReminder++;reminders[id]=ContentValues(values);return Uri.withAppendedPath(uri,id.toString())
        }
        val id=nextId++;events[id]=ContentValues(values).apply{put(CalendarContract.Events.DELETED,0)};return Uri.withAppendedPath(uri,id.toString())
    }
    override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?):Int {
        var count=0;events.forEach{(id,row)->if(matches(uri,id,row,selection,selectionArgs)){row.putAll(values);count++}};return count
    }
    override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?):Int {
        val table=if(uri.pathSegments.first()=="reminders")reminders else events
        val ids=table.filter{matches(uri,it.key,it.value,selection,selectionArgs)}.keys.toList()
        ids.forEach{table.remove(it);if(table===events)reminders.entries.removeAll{entry->entry.value.getAsLong(CalendarContract.Reminders.EVENT_ID)==it}}
        return ids.size
    }
    override fun applyBatch(operations:ArrayList<ContentProviderOperation>):Array<ContentProviderResult> {
        batches++;mutateBeforeBatch?.also{mutateBeforeBatch=null;it()}
        val beforeEvents=events.mapValues{ContentValues(it.value)};val beforeReminders=reminders.mapValues{ContentValues(it.value)}
        try { return super.applyBatch(operations) }
        catch(e:Exception){events.clear();events.putAll(beforeEvents);reminders.clear();reminders.putAll(beforeReminders);throw e}
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class ReminderCalendarTest {
    private lateinit var app:Application
    private lateinit var prefs:ReminderPreferences
    private lateinit var provider:FakeReminderCalendarProvider
    private lateinit var calendar:ReminderCalendar
    private val today=LocalDate.parse("2026-12-09")
    private val zone=ZoneId.of("Asia/Shanghai")
    private val target=SelectedCalendar(10,"explicit-user@example.test","fake.account","测试日历")
    private fun voucher(date:String?="2026-12-10",status:String="unused",id:String=UUID.randomUUID().toString())=Voucher(id,"优惠","other",null,date,if(date==null)null else VoucherRules.DEFAULT_EXPIRY_TIME,"范围",status,"备注",1,2)
    @Before fun setUp(){
        app=RuntimeEnvironment.getApplication()
        app.getSharedPreferences("reminders-v1",Context.MODE_PRIVATE).edit().clear().commit()
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR,Manifest.permission.WRITE_CALENDAR)
        provider=FakeReminderCalendarProvider();provider.attachInfo(app,android.content.pm.ProviderInfo().apply{authority=CalendarContract.AUTHORITY})
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY,provider)
        provider.calendars[target.id]=ContentValues().apply{put(CalendarContract.Calendars.ACCOUNT_NAME,target.account);put(CalendarContract.Calendars.ACCOUNT_TYPE,target.accountType);put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,target.name);put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,CalendarContract.Calendars.CAL_ACCESS_OWNER)}
        prefs=ReminderPreferences(app);calendar=ReminderCalendar(app,prefs)
    }
    private fun enable(v:Voucher){prefs.calendarEnabled=true;prefs.selectedCalendar=target;prefs.setOverride(v.id,ReminderOverride(null,true))}
    @Test fun defaultCalendarOffDoesNotTouchProviderOrRequirePermission(){
        shadowOf(app).denyPermissions(Manifest.permission.READ_CALENDAR,Manifest.permission.WRITE_CALENDAR)
        calendar.synchronize(listOf(voucher()),zone,today)
        assertEquals(0,provider.batches);assertTrue(provider.events.isEmpty())
    }
    @Test fun requiresExplicitWritableAccountAndDoesNotSilentlyPickFirst(){
        val v=voucher();prefs.calendarEnabled=true;prefs.setOverride(v.id,ReminderOverride(null,true))
        try{calendar.synchronize(listOf(v),zone,today);fail("silently selected account")}catch(_:IllegalStateException){}
        assertTrue(provider.events.isEmpty());assertEquals(listOf(target),calendar.writableCalendars())
        prefs.selectedCalendar=target.copy(account="changed-account")
        try{calendar.synchronize(listOf(v),zone,today);fail("reused calendar identity accepted")}catch(_:IllegalStateException){}
        assertTrue(provider.events.isEmpty())
    }
    @Test fun createIsAtomicWithReminderAndUnchangedRefreshDoesNoWrites(){
        val v=voucher();enable(v)
        calendar.synchronize(listOf(v),zone,today)
        assertEquals(1,provider.events.size);assertEquals(1,provider.reminders.size);assertEquals(1,provider.batches)
        assertEquals(provider.events.keys.single(),prefs.calendarLink(v.id))
        calendar.synchronize(listOf(v),zone,today)
        assertEquals(1,provider.batches);assertEquals(1,provider.events.size);assertEquals(1,provider.reminders.size)
        assertTrue(provider.events.values.single().getAsString(CalendarContract.Events.DESCRIPTION).startsWith("[优惠记录:${prefs.installationToken}:${v.id}]"))
    }
    @Test fun missingMappingRecoversExistingOwnedEventWithoutDuplicating(){
        val v=voucher();enable(v);calendar.synchronize(listOf(v),zone,today)
        val id=prefs.calendarLink(v.id);prefs.linkCalendar(v.id,null)
        calendar.synchronize(listOf(v),zone,today)
        assertEquals(id,prefs.calendarLink(v.id));assertEquals(1,provider.events.size);assertEquals(1,provider.batches)
    }
    @Test fun updateKeepsEventIdentityAndExactlyOneReminder(){
        val v=voucher();enable(v);calendar.synchronize(listOf(v),zone,today)
        val id=prefs.calendarLink(v.id)
        prefs.setOverride(v.id,ReminderOverride(ReminderRule(days=0,hour=11,minute=30),true))
        calendar.synchronize(listOf(v.copy(name="新名称",expiryDate="2026-12-12",updatedAt=3)),zone,today)
        assertEquals(id,prefs.calendarLink(v.id));assertEquals(1,provider.events.size);assertEquals(1,provider.reminders.size)
        assertEquals("优惠到期：新名称",provider.events.values.single().getAsString(CalendarContract.Events.TITLE))
        assertEquals(0,provider.reminders.values.single().getAsInteger(CalendarContract.Reminders.MINUTES))
    }
    @Test fun reusedMappedIdCannotModifyUnrelatedEventAndCreatesNewOwnedOne(){
        val v=voucher();enable(v);calendar.synchronize(listOf(v),zone,today)
        val reused=prefs.calendarLink(v.id)!!
        provider.events[reused]=ContentValues().apply{put(CalendarContract.Events.TITLE,"其他日程");put(CalendarContract.Events.DESCRIPTION,"私人内容");put(CalendarContract.Events.CUSTOM_APP_PACKAGE,"other.app");put(CalendarContract.Events.CALENDAR_ID,10);put(CalendarContract.Events.DELETED,0)}
        calendar.synchronize(listOf(v.copy(name="更新")),zone,today)
        assertEquals("其他日程",provider.events[reused]!!.getAsString(CalendarContract.Events.TITLE))
        assertNotEquals(reused,prefs.calendarLink(v.id));assertEquals(2,provider.events.size)
    }
    @Test fun forgedOtherInstallTokenIsNeverModifiedOrCleaned(){
        val v=voucher();enable(v);calendar.synchronize(listOf(v),zone,today)
        provider.events[99]=ContentValues().apply{put(CalendarContract.Events.DESCRIPTION,"[优惠记录:other-install:${v.id}]\n旧安装");put(CalendarContract.Events.CUSTOM_APP_PACKAGE,app.packageName);put(CalendarContract.Events.CALENDAR_ID,10);put(CalendarContract.Events.TITLE,"其他安装");put(CalendarContract.Events.DELETED,0)}
        prefs.calendarEnabled=false;calendar.synchronize(listOf(v),zone,today)
        assertEquals(setOf(99L),provider.events.keys)
    }
    @Test fun disabledUsedExpiredMissingDateAndRemovedRecordsCleanOnlyOwnedEvents(){
        val records=listOf(voucher(),voucher(),voucher(),voucher(),voucher());records.forEach(::enable)
        calendar.synchronize(records,zone,today);assertEquals(5,provider.events.size)
        prefs.setOverride(records[0].id,ReminderOverride(ReminderRule(enabled=false),true))
        val changed=listOf(records[0],records[1].copy(status="used"),records[2].copy(expiryDate="2026-12-08"),records[3].copy(expiryDate=null,expiryTime=null))
        calendar.synchronize(changed,zone,today)
        assertTrue(provider.events.isEmpty());assertTrue(provider.reminders.isEmpty())
    }
    @Test fun providerFailureRollsBackEventAndReminderThenRetryWorks(){
        val v=voucher();enable(v);provider.failReminder=true
        try{calendar.synchronize(listOf(v),zone,today);fail("provider failure hidden")}catch(e:IllegalStateException){assertTrue(e.message!!.contains("重试"))}
        assertTrue(provider.events.isEmpty());assertTrue(provider.reminders.isEmpty());assertNull(prefs.calendarLink(v.id))
        provider.failReminder=false;calendar.synchronize(listOf(v),zone,today);assertEquals(1,provider.events.size);assertEquals(1,provider.reminders.size)
    }
    @Test fun idReusedBetweenQueryAndBatchFailsGuardAndLeavesUnrelatedRowUntouched(){
        val v=voucher();enable(v);calendar.synchronize(listOf(v),zone,today);val id=prefs.calendarLink(v.id)!!
        provider.mutateBeforeBatch={provider.events[id]!!.put(CalendarContract.Events.DESCRIPTION,"unrelated replacement")}
        try{calendar.synchronize(listOf(v.copy(name="变更")),zone,today);fail("race not rejected")}catch(_:IllegalStateException){}
        assertEquals("unrelated replacement",provider.events[id]!!.getAsString(CalendarContract.Events.DESCRIPTION))
        assertEquals("优惠到期：优惠",provider.events[id]!!.getAsString(CalendarContract.Events.TITLE))
    }
    @Test fun revokedPermissionPreservesEventsAndReturnsVisibleRetryableFailure(){
        val v=voucher();enable(v);calendar.synchronize(listOf(v),zone,today)
        shadowOf(app).denyPermissions(Manifest.permission.READ_CALENDAR,Manifest.permission.WRITE_CALENDAR)
        try{calendar.synchronize(listOf(v.copy(status="used")),zone,today);fail("missing permission hidden")}catch(e:IllegalStateException){assertTrue(e.message!!.contains("权限"))}
        assertEquals(1,provider.events.size)
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR,Manifest.permission.WRITE_CALENDAR)
        calendar.synchronize(listOf(v.copy(status="used")),zone,today);assertTrue(provider.events.isEmpty())
    }
    @Test fun daylightSavingCalendarReminderMatchesLocalWallClock(){
        val v=voucher("2026-03-09");enable(v)
        prefs.setOverride(v.id,ReminderOverride(ReminderRule(days=2,hour=9),true))
        calendar.synchronize(listOf(v),ZoneId.of("America/New_York"),LocalDate.parse("2026-03-07"))
        assertEquals(47*60,provider.reminders.values.single().getAsInteger(CalendarContract.Reminders.MINUTES))
    }
}

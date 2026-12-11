package cn.offline.vouchers

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.Executor

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class ReminderSchedulingTest {
    private lateinit var app: Application
    private lateinit var prefs: ReminderPreferences
    private lateinit var notifications: NotificationManager
    private val now=Instant.parse("2026-12-09T01:05:00Z") // Shanghai 09:05
    private val zone=ZoneId.of("Asia/Shanghai")
    private val originalExecutor=ReminderCoordinator.executor
    @Before fun setUp() {
        app=RuntimeEnvironment.getApplication()
        app.getSharedPreferences("reminders-v1",Context.MODE_PRIVATE).edit().clear().commit()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        prefs=ReminderPreferences(app)
        notifications=app.getSystemService(NotificationManager::class.java)
        notifications.cancelAll()
        ReminderCoordinator.disabledForTests=false
        ReminderCoordinator.executor=Executor{it.run()}
        ReminderCoordinator.now={now};ReminderCoordinator.zone={zone};ReminderCoordinator.readRecords={emptyList()}
    }
    @After fun tearDown() {
        ReminderCoordinator.executor=originalExecutor
        ReminderCoordinator.now={Instant.now()};ReminderCoordinator.zone={ZoneId.systemDefault()}
        ReminderCoordinator.readRecords={context->VoucherStore(context).use{it.all()}}
        notifications.cancelAll()
        ReminderAlarm(app).cancel()
    }
    private fun voucher(date:String?="2026-12-10",status:String="unused",id:String=UUID.randomUUID().toString())=Voucher(id,"测试优惠","other",null,date,if(date==null)null else VoucherRules.DEFAULT_EXPIRY_TIME,"",status,"",1,2)
    @Test fun defaultsAndOverridesPersistSeparatelyAndCalendarStartsOff() {
        assertEquals(ReminderRule(),prefs.defaults);assertTrue(prefs.notifications);assertFalse(prefs.calendarEnabled)
        val id=UUID.randomUUID().toString()
        assertEquals(ReminderRule(),prefs.effective(id));assertFalse(prefs.override(id).calendar)
        prefs.defaults=ReminderRule(days=2,hour=10,minute=30)
        prefs.setOverride(id,ReminderOverride(ReminderRule(days=0,hour=8),true))
        prefs.notifications=false
        val reopened=ReminderPreferences(app)
        assertEquals(ReminderRule(days=0,hour=8),reopened.effective(id));assertTrue(reopened.override(id).calendar)
        assertFalse(reopened.notifications);assertFalse(reopened.calendarEnabled)
        val token=reopened.installationToken;assertEquals(token,ReminderPreferences(app).installationToken)
        prefs.setOverride(id,ReminderOverride(null,false));assertEquals(prefs.defaults,prefs.effective(id))
        assertEquals(1,org.json.JSONObject(BackupCodec.encode(listOf(voucher()),0)).getInt("version"))
    }
    @Test fun ruleBoundsAndTimeAreStrict() {
        for(rule in listOf({ReminderRule(days=-1)},{ReminderRule(days=366)},{ReminderRule(hour=24)},{ReminderRule(minute=60)})) {
            try {rule();fail("invalid reminder rule accepted")} catch(_:IllegalArgumentException){}
        }
        assertEquals(365,ReminderRule(days=365).days)
    }
    @Test fun scheduleUsesLocalTimeAndDailyMidnightMaintenance() {
        val v=voucher("2026-12-11")
        val candidate=ReminderPlan.candidate(v,ReminderRule(),now,zone)!!
        assertEquals(Instant.parse("2026-12-10T01:00:00Z"),candidate.at)
        assertEquals(Instant.parse("2026-12-09T16:00:00Z"),ReminderPlan.next(listOf(candidate),now,zone))
        val today=ReminderPlan.candidate(voucher("2026-12-10"),ReminderRule(hour=10),now,zone)!!
        assertEquals(Instant.parse("2026-12-09T02:00:00Z"),ReminderPlan.next(listOf(today),now,zone))
    }
    @Test fun catchesOnlyTodayOrYesterdayAndNeverExpiredUsedMissingDateOrOff() {
        val valid=ReminderPlan.candidate(voucher(),ReminderRule(),now,zone)!!
        assertTrue(ReminderPlan.canCatchUp(valid,now,zone))
        val yesterday=ReminderPlan.candidate(voucher("2026-12-09"),ReminderRule(),now,zone)!!
        assertTrue(ReminderPlan.canCatchUp(yesterday,now,zone))
        val older=ReminderPlan.candidate(voucher("2026-12-09"),ReminderRule(days=2),now,zone)!!
        assertFalse(ReminderPlan.canCatchUp(older,now,zone))
        assertNull(ReminderPlan.candidate(voucher("2026-12-08"),ReminderRule(),now,zone))
        assertNull(ReminderPlan.candidate(voucher(status="used"),ReminderRule(),now,zone))
        assertNull(ReminderPlan.candidate(voucher(status="expired"),ReminderRule(),now,zone))
        assertNull(ReminderPlan.candidate(voucher(null),ReminderRule(),now,zone))
        assertNull(ReminderPlan.candidate(voucher(),ReminderRule(enabled=false),now,zone))
    }
    @Test fun dstGapMovesForwardAndTimezoneChangesRecomputeSameLocalTime() {
        val v=voucher("2026-03-08")
        val before=Instant.parse("2026-03-08T00:00:00Z")
        val gap=ReminderPlan.candidate(v,ReminderRule(days=0,hour=2,minute=30),before,ZoneId.of("America/New_York"))!!
        assertEquals(Instant.parse("2026-03-08T07:30:00Z"),gap.at)
        val shanghai=ReminderPlan.candidate(v,ReminderRule(days=0,hour=2,minute=30),before,zone)!!
        assertEquals(Instant.parse("2026-03-07T18:30:00Z"),shanghai.at)
        assertEquals(gap.token,shanghai.token)
    }
    @Test fun refreshPostsDeepLinkAndPersistsDedupeAcrossFreshPreferences() {
        val v=voucher();ReminderCoordinator.readRecords={listOf(v)}
        ReminderCoordinator.requestRefresh(app)
        val posted=notifications.activeNotifications.single()
        assertEquals(v.id,posted.tag)
        val tap=shadowOf(posted.notification.contentIntent).savedIntent
        assertEquals(v.id,tap.getStringExtra(ReminderNavigation.EXTRA_VOUCHER_ID))
        val token=ReminderPreferences(app).delivered(v.id);assertNotNull(token)
        notifications.cancelAll();ReminderCoordinator.requestRefresh(app)
        assertEquals(0,notifications.activeNotifications.size);assertEquals(token,prefs.delivered(v.id))
    }
    @Test fun staleAlarmRevalidatesFreshStatusAndClearsOldNotification() {
        val v=voucher();var rows=listOf(v);ReminderCoordinator.readRecords={rows}
        ReminderCoordinator.requestRefresh(app);assertEquals(1,notifications.activeNotifications.size)
        rows=listOf(v.copy(status="used",updatedAt=3))
        app.sendBroadcast(Intent(app,ReminderReceiver::class.java).setAction(ReminderAlarm.ACTION))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0,notifications.activeNotifications.size)
    }
    @Test fun disableAndPerRecordOffClearActiveNotificationsWithoutChangingRecords() {
        val v=voucher();ReminderCoordinator.readRecords={listOf(v)}
        ReminderCoordinator.requestRefresh(app);assertEquals(1,notifications.activeNotifications.size)
        prefs.setOverride(v.id,ReminderOverride(ReminderRule(enabled=false)))
        ReminderCoordinator.requestRefresh(app);assertEquals(0,notifications.activeNotifications.size)
        prefs.notifications=false;ReminderNotifications(app).test()
        assertEquals(1,notifications.activeNotifications.size)
        ReminderCoordinator.requestRefresh(app);assertEquals(0,notifications.activeNotifications.size)
        assertEquals("unused",v.status)
    }
    @Test fun deniedPermissionDoesNotConsumeDedupeAndExplicitGrantAllowsRetry() {
        val v=voucher();ReminderCoordinator.readRecords={listOf(v)}
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ReminderCoordinator.requestRefresh(app)
        assertNull(prefs.delivered(v.id));assertEquals(0,notifications.activeNotifications.size);assertTrue(prefs.error.contains("权限"))
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ReminderCoordinator.requestRefresh(app);assertEquals(1,notifications.activeNotifications.size);assertNotNull(prefs.delivered(v.id))
    }
    @Test fun blockedChannelDoesNotConsumeDedupe() {
        ReminderNotifications(app).channel()
        val channel=android.app.NotificationChannel(ReminderNotifications.CHANNEL,"test",NotificationManager.IMPORTANCE_NONE)
        notifications.deleteNotificationChannel(ReminderNotifications.CHANNEL);notifications.createNotificationChannel(channel)
        val v=voucher();ReminderCoordinator.readRecords={listOf(v)}
        ReminderCoordinator.requestRefresh(app)
        assertNull(prefs.delivered(v.id));assertEquals(0,notifications.activeNotifications.size);assertTrue(prefs.error.contains("渠道"))
    }
    @Test fun readFailurePreservesExistingAlarmAndNotificationAndDedupe() {
        val v=voucher();ReminderCoordinator.readRecords={listOf(v)};ReminderCoordinator.requestRefresh(app)
        val alarm=shadowOf(app.getSystemService(AlarmManager::class.java)).nextScheduledAlarm!!
        val token=prefs.delivered(v.id)
        ReminderCoordinator.readRecords={error("injected read failure")};ReminderCoordinator.requestRefresh(app)
        assertEquals(1,notifications.activeNotifications.size);assertEquals(token,prefs.delivered(v.id))
        assertEquals(alarm.operation,shadowOf(app.getSystemService(AlarmManager::class.java)).nextScheduledAlarm!!.operation)
        assertTrue(prefs.error.contains("未取消"))
    }
    @Test fun schedulesSingleStableAlarmWithInexactFallback() {
        val manager=app.getSystemService(AlarmManager::class.java)
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val first=ReminderAlarm(app).schedule(now.plusSeconds(100));assertFalse(first)
        val a=shadowOf(manager).nextScheduledAlarm!!
        assertEquals("voucher-reminder://alarm/next",shadowOf(a.operation).savedIntent.data.toString())
        ReminderAlarm(app).schedule(now.plusSeconds(200))
        assertEquals(1,shadowOf(manager).scheduledAlarms.size)
        assertEquals(a.operation,shadowOf(manager).nextScheduledAlarm!!.operation)
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true)
        assertTrue(ReminderAlarm(app).schedule(now.plusSeconds(300)))
    }
    @Test fun receiverRebuildsOnRebootTimezoneAndPackageAndNeverThrowsOnRejectedWork() {
        var reads=0;ReminderCoordinator.readRecords={reads++;emptyList()}
        for(action in listOf(Intent.ACTION_BOOT_COMPLETED,Intent.ACTION_MY_PACKAGE_REPLACED,Intent.ACTION_TIMEZONE_CHANGED,Intent.ACTION_TIME_CHANGED,AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED)) {
            app.sendBroadcast(Intent(app,ReminderReceiver::class.java).setAction(action));shadowOf(Looper.getMainLooper()).idle()
        }
        assertEquals(5,reads)
        var finished=0
        ReminderCoordinator.executor=Executor{throw java.util.concurrent.RejectedExecutionException()}
        ReminderCoordinator.enqueue(app){finished++};assertEquals(1,finished)
        ReminderCoordinator.requestRefresh(app) // nonthrowing public entrypoint
    }
    @Test fun staleDateOrTitleNotificationClearsWithoutReplayingDeliveredToken() {
        val v=voucher();var current=v;ReminderCoordinator.readRecords={listOf(current)}
        ReminderCoordinator.requestRefresh(app);assertEquals(1,notifications.activeNotifications.size)
        current=v.copy(name="改名");ReminderCoordinator.requestRefresh(app);assertEquals(0,notifications.activeNotifications.size)
        current=v.copy(expiryDate="2026-12-12");ReminderCoordinator.requestRefresh(app)
        assertEquals(0,notifications.activeNotifications.size)
        ReminderCoordinator.now={Instant.parse("2026-12-11T01:05:00Z")};ReminderCoordinator.requestRefresh(app)
        assertEquals(1,notifications.activeNotifications.size)
    }
    @Test fun consumedAlarmReadFailureSchedulesRetryAndRecoveryPostsOnce() {
        val v=voucher();ReminderCoordinator.readRecords={error("transient failure")}
        ReminderAlarm(app).cancel()
        ReminderCoordinator.requestRefresh(app)
        val scheduled=shadowOf(app.getSystemService(AlarmManager::class.java)).nextScheduledAlarm!!
        assertEquals(now.plusSeconds(900).toEpochMilli(),scheduled.triggerAtTime)
        assertNull(prefs.delivered(v.id))
        ReminderCoordinator.readRecords={listOf(v)};ReminderCoordinator.requestRefresh(app)
        assertEquals(1,notifications.activeNotifications.size)
        notifications.cancelAll();ReminderCoordinator.requestRefresh(app);assertEquals(0,notifications.activeNotifications.size)
    }
    @Test fun enqueueFinishesAfterReadFailureAndUnhandledProviderFailure() {
        var finished=0;ReminderCoordinator.readRecords={error("read failed")}
        ReminderCoordinator.enqueue(app){finished++};assertEquals(1,finished)
        ReminderCoordinator.readRecords={emptyList()};prefs.calendarEnabled=true
        ReminderCoordinator.enqueue(app){finished++};assertEquals(2,finished);assertTrue(prefs.error.contains("日历"))
    }
}

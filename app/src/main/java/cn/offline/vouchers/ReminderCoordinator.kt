package cn.offline.vouchers

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.Executor
import java.util.concurrent.Executors

internal class ReminderNotifications(private val context: Context) {
    private val manager get() = context.getSystemService(NotificationManager::class.java)
    fun channel() {
        val channel = NotificationChannel(CHANNEL,"优惠到期提醒",NotificationManager.IMPORTANCE_HIGH).apply {
            description = "优惠到期通知与测试提醒；横幅、锁屏、声音由系统设置控制"
            enableVibration(true)
            setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build())
        }
        manager.createNotificationChannel(channel)
    }
    fun blockedReason(): String? {
        if(Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return "通知权限未授权，请点击授权按钮"
        if(!manager.areNotificationsEnabled()) return "系统已关闭本应用通知，请前往通知设置"
        val channel = manager.getNotificationChannel(CHANNEL)
        if(channel?.importance == NotificationManager.IMPORTANCE_NONE) return "到期提醒通知渠道已关闭，请前往渠道设置"
        return null
    }
    fun channelWarning(): String? {
        val importance = manager.getNotificationChannel(CHANNEL)?.importance ?: NotificationManager.IMPORTANCE_HIGH
        return if(importance in 1 until NotificationManager.IMPORTANCE_HIGH) "通知渠道优先级较低，系统可能不显示横幅；请在渠道设置中开启横幅/铃声" else null
    }
    fun show(candidate: ReminderCandidate): Boolean {
        if(blockedReason()!=null) return false
        val v=candidate.voucher
        manager.notify(v.id,NOTICE_ID,build("优惠即将到期：${v.name}","到期日 ${v.expiryDate} · 点击查看记录",v.id)
            .apply { extras.putString("reminderFingerprint",fingerprint(candidate)) })
        return true
    }
    fun test() {
        channel()
        check(blockedReason()==null) { blockedReason().orEmpty() }
        manager.notify(TEST_TAG,NOTICE_ID,build("优惠记录测试通知","这是通知效果测试；横幅、声音和锁屏显示取决于系统设置",null))
    }
    private fun build(title: String, text: String, voucherId: String?): Notification {
        val intent=Intent(context,MainActivity::class.java).apply {
            flags=Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            data=Uri.parse("voucher-reminder://open/${voucherId ?: "settings"}")
            voucherId?.let{putExtra(ReminderNavigation.EXTRA_VOUCHER_ID,it)}
        }
        return Notification.Builder(context,CHANNEL).setSmallIcon(R.drawable.ic_voucher).setContentTitle(title).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text)).setAutoCancel(true).setCategory(Notification.CATEGORY_REMINDER)
            .setContentIntent(PendingIntent.getActivity(context,0,intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)).build()
    }
    private fun fingerprint(candidate:ReminderCandidate)="${candidate.token}|${candidate.voucher.name}"
    fun cancelInvalid(candidates: List<ReminderCandidate>, allOff: Boolean) {
        val fingerprints=candidates.associate { it.voucher.id to fingerprint(it) }
        manager.activeNotifications.filter{it.id==NOTICE_ID && (allOff || (it.tag != TEST_TAG && (it.tag !in fingerprints || it.notification.extras.getString("reminderFingerprint") != fingerprints[it.tag])))}.forEach{manager.cancel(it.tag,it.id)}
    }
    companion object { const val CHANNEL="voucher-expiry-v1"; const val NOTICE_ID=4101; const val TEST_TAG="reminder-test" }
}

internal class ReminderAlarm(private val context: Context) {
    private val manager get()=context.getSystemService(AlarmManager::class.java)
    fun exactAllowed() = Build.VERSION.SDK_INT<31 || manager.canScheduleExactAlarms()
    private fun pending()=PendingIntent.getBroadcast(context,0,Intent(context,ReminderReceiver::class.java).setAction(ACTION).setData(Uri.parse("voucher-reminder://alarm/next")),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    private val state get()=context.getSharedPreferences("reminders-v1",Context.MODE_PRIVATE)
    fun scheduleRetry(at:Instant) {
        val previous=state.getLong("alarmAt",0)
        val now=ReminderCoordinator.now().toEpochMilli()
        schedule(if(previous>now && previous<at.toEpochMilli())Instant.ofEpochMilli(previous) else at)
    }
    fun schedule(at: Instant): Boolean {
        check(state.edit().putLong("alarmAt",at.toEpochMilli()).commit()) { "无法保存闹钟状态" }
        val pi=pending()
        if(exactAllowed()) {
            try { manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at.toEpochMilli(),pi); return true }
            catch(_:SecurityException) { /* Access may be revoked between check and schedule. */ }
        }
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at.toEpochMilli(),pi)
        return false
    }
    fun cancel() { manager.cancel(pending());state.edit().remove("alarmAt").commit() }
    companion object { const val ACTION="cn.offline.vouchers.REMINDER_ALARM" }
}

/** All background work and settings commits share one lock. Read failure never means an empty database. */
object ReminderCoordinator {
    internal val lock=Any()
    internal var executor: Executor=Executors.newSingleThreadExecutor { task -> Thread(task,"voucher-reminders").apply{isDaemon=true} }
    internal var disabledForTests=false
    internal var now: () -> Instant = { Instant.now() }
    internal var zone: () -> ZoneId = { ZoneId.systemDefault() }
    internal var readRecords: (Context) -> List<Voucher> = { context -> VoucherStore(context).use { it.all() } }
    fun requestRefresh(context: Context) { enqueue(context,null) }
    internal fun enqueue(context: Context, complete: (() -> Unit)?) {
        if(disabledForTests) { complete?.invoke(); return }
        try {
            val app=context.applicationContext
            executor.execute {
                try { synchronized(lock) { refresh(app) } }
                catch(e:Exception) { runCatching { ReminderPreferences(app).error="提醒处理失败，可重试：${e.message ?: e.javaClass.simpleName}（本地记录保存不受影响）" }; runCatching { scheduleRetry(app) } }
                finally { complete?.invoke() }
            }
        } catch(_:Exception) { complete?.invoke() }
    }
    private fun scheduleRetry(context:Context) {
        val prefs=ReminderPreferences(context)
        if(prefs.notifications || prefs.calendarEnabled || prefs.calendarEverEnabled) ReminderAlarm(context).scheduleRetry(now().plusSeconds(15*60))
    }
    internal fun refresh(context: Context) {
        val prefs=ReminderPreferences(context)
        val notifications=ReminderNotifications(context)
        val alarm=ReminderAlarm(context)
        notifications.channel()
        // Explicit global OFF clears active notifications even if the database is unreadable.
        // A read failure otherwise leaves pending alarm, dedupe and calendar events untouched.
        if(!prefs.notifications) { notifications.cancelInvalid(emptyList(),true); alarm.cancel() }
        val records=try { readRecords(context) } catch(e:Exception) {
            prefs.error="读取本地记录失败，未取消已有提醒或日程；15分钟后重试：${e.message ?: e.javaClass.simpleName}"
            scheduleRetry(context)
            return
        }
        val instant=now(); val timezone=zone()
        val candidates=records.mapNotNull { ReminderPlan.candidate(it,prefs.effective(it.id),instant,timezone) }
        notifications.cancelInvalid(candidates,!prefs.notifications)
        val warnings=mutableListOf<String>()
        if(prefs.notifications) {
            notifications.blockedReason()?.let{warnings+=it}
            notifications.channelWarning()?.let{warnings+=it}
            // Persist before notify to prevent replay after receiver/process death. A system failure is explicitly rolled back for retry.
            candidates.filter{ReminderPlan.canCatchUp(it,instant,timezone) && prefs.delivered(it.voucher.id)!=it.token}.forEach { candidate ->
                if(notifications.blockedReason()==null) {
                    val previous=prefs.delivered(candidate.voucher.id)
                    prefs.markDelivered(candidate.voucher.id,candidate.token)
                    try { if(!notifications.show(candidate)) prefs.clearDelivered(candidate.voucher.id,previous) }
                    catch(e:Exception) { prefs.clearDelivered(candidate.voucher.id,previous);warnings+="通知发送失败：${e.message}" }
                }
            }
        }
        var calendarFailed=false
        runCatching{ReminderCalendar(context,prefs).synchronize(records,timezone,instant.atZone(timezone).toLocalDate())}.exceptionOrNull()?.let{calendarFailed=true;warnings+=it.message ?: "日历同步失败，请重试"}
        if(prefs.notifications || prefs.calendarEnabled || calendarFailed) {
            val next=ReminderPlan.next(if(prefs.notifications)candidates else emptyList(),instant,timezone)
            val exact=alarm.schedule(if(calendarFailed) minOf(next,instant.plusSeconds(15*60)) else next)
            if(prefs.notifications && !exact) warnings+="精确闹钟未授权，当前使用系统非精确提醒，可能延迟"
        } else alarm.cancel()
        prefs.error=warnings.distinct().joinToString("\n")
        prefs.lastRefresh=instant.toEpochMilli()
    }
}

class ReminderReceiver: BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if(intent.action !in ACTIONS) return
        val pending=goAsync()
        // enqueue owns every success/failure/rejected-executor exit and always calls finish.
        ReminderCoordinator.enqueue(context) { pending.finish() }
    }
    companion object { internal val ACTIONS=buildSet {
        add(ReminderAlarm.ACTION);add(Intent.ACTION_BOOT_COMPLETED);add(Intent.ACTION_MY_PACKAGE_REPLACED);add(Intent.ACTION_TIME_CHANGED);add(Intent.ACTION_TIMEZONE_CHANGED)
        if(Build.VERSION.SDK_INT>=31) add(AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED)
    } }
}

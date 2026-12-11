package cn.offline.vouchers

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.widget.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Native settings; permissions are requested only after an explicit button press. */
class ReminderSettingsActivity: Activity() {
    private lateinit var box: LinearLayout
    private lateinit var status: TextView
    private lateinit var enabled: CheckBox
    private lateinit var calendar: CheckBox
    private lateinit var days: EditText
    private lateinit var time: Button
    private var mode: Spinner?=null
    private var hour=9; private var minute=0
    private var voucherId: String?=null
    private lateinit var preferences: ReminderPreferences
    private val handler=Handler(Looper.getMainLooper())
    private val ticker=object:Runnable { override fun run(){updateStatus();handler.postDelayed(this,1500)} }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        preferences=ReminderPreferences(this)
        voucherId=intent.getStringExtra(ReminderNavigation.EXTRA_VOUCHER_ID)
        val root=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setOnApplyWindowInsetsListener{v,i->v.setPadding(dp(16),i.systemWindowInsetTop+dp(8),dp(16),i.systemWindowInsetBottom+dp(8));i}
        }
        root.addView(TextView(this).apply{text=if(voucherId==null)"提醒与日历设置" else "这条优惠的提醒";textSize=23f},LinearLayout.LayoutParams(-1,dp(56)))
        val scroll=ScrollView(this);box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL};scroll.addView(box);root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f));setContentView(root)
        status=label("")
        label("提醒设置与日历关联仅保存在这台手机。JSON 备份只包含优惠记录，不包含提醒设置、通知去重或日历关联；卸载后会丢失这些设置，重新安装不会修改旧安装创建的日程。")
        val override=voucherId?.let{preferences.override(it)}
        val rule=override?.rule ?: preferences.defaults
        enabled=check("App 通知总开关（不影响日历同步）",savedInstanceState?.getBoolean("enabled") ?: preferences.notifications)
        if(voucherId!=null) { enabled.visibility=android.view.View.GONE
            label("单条规则：跟随默认设置、关闭提醒，或单独设定提前天数与时间。关闭提醒会清理这条优惠的 App 通知和自有日历事件。")
            mode=Spinner(this).apply {
                adapter=ArrayAdapter(this@ReminderSettingsActivity,android.R.layout.simple_spinner_dropdown_item,listOf("跟随默认提醒","关闭这条提醒","自定义提醒"))
                setSelection(savedInstanceState?.getInt("mode") ?: when { override?.rule==null->0; !override.rule.enabled->1; else->2 })
            };box.addView(mode,LinearLayout.LayoutParams(-1,dp(50)))
        } else label("默认：提前 1 天上午 09:00；每条优惠默认跟随这里的规则。未使用、未过到期日且填写日期的记录才会提醒。")
        days=EditText(this).apply { hint="提前天数（0–365，0 为到期当天）";inputType=android.text.InputType.TYPE_CLASS_NUMBER;setText(savedInstanceState?.getString("days") ?: rule.days.toString());contentDescription=hint }
        box.addView(days,LinearLayout.LayoutParams(-1,dp(56)))
        hour=savedInstanceState?.getInt("hour") ?: rule.hour;minute=savedInstanceState?.getInt("minute") ?: rule.minute
        time=button(timeLabel()) { android.app.TimePickerDialog(this,{_,h,m->hour=h;minute=m;time.text=timeLabel()},hour,minute,true).show() }
        calendar=check(if(voucherId==null)"允许日历同步总开关（默认关闭）" else "把这条优惠加入所选系统日历（默认关闭）",savedInstanceState?.getBoolean("calendar") ?: (if(voucherId==null)preferences.calendarEnabled else override?.calendar==true))
        label("日历同步与 App 通知总开关互相独立。日历使用本条/默认提前天数与时间，关闭通知不会关闭日历。须先授权、明确选择一个可写日历，再为需要的优惠单独勾选加入日历。所选账户若为云账户，系统日历可能自行同步。")
        button("保存提醒设置") { save() }
        if(voucherId!=null) button("打开全局默认设置") { ReminderNavigation.openSettings(this) }
        button("授权系统通知") {
            if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),NOTIFICATION_PERMISSION)
            else openSystem(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,packageName))
        }
        button("发送测试通知") {
            runCatching{ReminderNotifications(this).test()}.onSuccess{toast("已发送测试通知；若没有横幅，请检查通知渠道和勿扰模式")}.onFailure{toast(it.message ?: "测试发送失败")}
        }
        button("系统通知设置") { openSystem(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,packageName)) }
        button("到期提醒渠道设置（横幅/声音/振动）") { ReminderNotifications(this).channel();openSystem(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,packageName).putExtra(Settings.EXTRA_CHANNEL_ID,ReminderNotifications.CHANNEL)) }
        button("精确提醒特殊权限（可选）") {
            if(Build.VERSION.SDK_INT>=31) openSystem(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:$packageName"))) else toast("此系统无需额外精确闹钟授权")
        }
        button("授权日历读写（自选）") {
            if(!ReminderCalendar(this,preferences).permitted()) requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR,Manifest.permission.WRITE_CALENDAR),CALENDAR_PERMISSION)
            else toast("已获得日历读写权限，请选择目标日历")
        }
        button("明确选择可写日历/账户") { pickCalendar() }
        button("立即刷新并重试失败项") { ReminderCoordinator.requestRefresh(this);toast("已请求刷新，结果会显示在本页状态中") }
        label("补发规则：只补发计划日在今天或昨天、当前仍未使用且未过到期日的提醒；更早漏过的提醒不补发。日历日程由系统日历负责提醒，可能与 App 通知重复，可单独关闭 App 通知。精确权限未开启时使用非精确闹钟，可能延迟；即使已授权，系统省电和勿扰仍可能影响到达与横幅。")
        label("一加 Ace 5 / ColorOS 16：在应用信息中检查允许通知、横幅、锁屏、声音与振动；若提醒延迟，检查电池/后台活动限制及自启动选项，按需要允许后台活动。菜单名称可能不同。强行停止后 Android 会暂停闹钟与广播，需要再次打开 App；请用测试通知检查效果。无需悬浮窗、全屏通知或修改其他日程。")
        button("应用信息与 ColorOS 电池/后台设置入口") { openSystem(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:$packageName"))) }
        button("返回") { finish() }
    }
    override fun onResume(){super.onResume();ReminderCoordinator.requestRefresh(this);handler.post(ticker)}
    override fun onPause(){handler.removeCallbacks(ticker);super.onPause()}
    override fun onSaveInstanceState(out: Bundle) {out.putBoolean("enabled",enabled.isChecked);out.putBoolean("calendar",calendar.isChecked);out.putString("days",days.text.toString());out.putInt("hour",hour);out.putInt("minute",minute);out.putInt("mode",mode?.selectedItemPosition?:0);super.onSaveInstanceState(out)}
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,grantResults:IntArray){super.onRequestPermissionsResult(requestCode,permissions,grantResults);ReminderCoordinator.requestRefresh(this);updateStatus();toast("权限结果已更新；日历仍需明确选择目标账户")}
    private fun save() {
        val daysValue=days.text.toString().toIntOrNull()
        if(daysValue==null || daysValue !in 0..365){days.error="请输入 0–365 的整数";return}
        val rule=ReminderRule(true,daysValue,hour,minute)
        val id=voucherId;val notifications=enabled.isChecked;val calendarChecked=calendar.isChecked;val selection=mode?.selectedItemPosition?:0
        val app=applicationContext
        ReminderCoordinator.executor.execute {
            val result=runCatching { synchronized(ReminderCoordinator.lock) {
                if(id==null) preferences.saveGlobal(notifications,rule,calendarChecked)
                else preferences.setOverride(id,ReminderOverride(when(selection){0->null;1->rule.copy(enabled=false);else->rule},calendarChecked))
            }; ReminderCoordinator.requestRefresh(app) }
            runOnUiThread { if(!isDestroyed && !isFinishing) { result.onSuccess{toast("设置已保存，正在更新提醒与日历")}.onFailure{toast(it.message ?: "保存设置失败，请重试")};updateStatus() } }
        }
    }
    private fun pickCalendar() {
        if(!ReminderCalendar(this,preferences).permitted()){toast("请先点击“授权日历读写”，授权后重试");return}
        val app=applicationContext
        ReminderCoordinator.executor.execute {
            val result=runCatching{ReminderCalendar(app,preferences).writableCalendars()}
            runOnUiThread {
                if(isDestroyed || isFinishing)return@runOnUiThread
                result.onSuccess { calendars ->
                    if(calendars.isEmpty()) {toast("没有可写日历，请先在系统日历中创建/启用日历");return@onSuccess}
                    val labels=calendars.map{"${it.name}\n账户：${it.account}（${it.accountType}）"}.toTypedArray()
                    AlertDialog.Builder(this).setTitle("选择保存日历（不会自动选择账户）").setItems(labels){_,index->
                        AlertDialog.Builder(this).setTitle("确认日历账户").setMessage("${labels[index]}\n如为云账户，系统日历可能同步这些优惠名称和备注。是否使用？").setNegativeButton("取消",null).setPositiveButton("使用此日历"){_,_->
                            ReminderCoordinator.executor.execute { val saved=runCatching{preferences.selectedCalendar=calendars[index];ReminderCoordinator.requestRefresh(app)};runOnUiThread { if(!isDestroyed){saved.onSuccess{toast("日历已选择；还需总开关和单条日历开关均开启")}.onFailure{toast(it.message.orEmpty())};updateStatus()} } }
                        }.show()
                    }.setNegativeButton("取消",null).show()
                }.onFailure{toast(it.message ?: "读取日历失败，请重试")}
            }
        }
    }
    private fun updateStatus() {
        if(!::status.isInitialized)return
        val notices=ReminderNotifications(this)
        val last=preferences.lastRefresh.takeIf{it>0}?.let{DateTimeFormatter.ofPattern("MM-dd HH:mm:ss",Locale.ROOT).withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(it))} ?: "尚未完成"
        status.text="通知总开关：${if(preferences.notifications)"开" else "关"}\n通知权限/渠道：${notices.blockedReason() ?: "可发送（横幅取决于系统设置）"}\n精确提醒：${if(ReminderAlarm(this).exactAllowed())"允许" else "未授权，使用可能延迟的非精确提醒"}\n日历总开关：${if(preferences.calendarEnabled)"开" else "关"}\n日历账户：${preferences.selectedCalendar?.let{"${it.name} / ${it.account}"} ?: "未选择"}\n最近刷新：$last\n${preferences.error.ifBlank{"当前无已记录错误"}}"
    }
    private fun label(value:String)=TextView(this).apply{text=value;textSize=15f;setPadding(0,dp(8),0,dp(8));box.addView(this)}
    private fun check(value:String,checked:Boolean)=CheckBox(this).apply{text=value;isChecked=checked;minHeight=dp(50);box.addView(this)}
    private fun button(value:String,click:()->Unit)=Button(this).apply{text=value;minHeight=dp(50);setOnClickListener{click()};box.addView(this,LinearLayout.LayoutParams(-1,-2))}
    private fun timeLabel()="提醒时间 %02d:%02d（本地时间）".format(Locale.ROOT,hour,minute)
    private fun dp(value:Int)=(value*resources.displayMetrics.density).toInt()
    private fun toast(value:String){Toast.makeText(this,value,Toast.LENGTH_LONG).show()}
    private fun openSystem(intent:Intent){runCatching{startActivity(intent)}.onFailure{toast("系统没有提供此设置页面，请在手机设置中搜索对应权限")}}
    companion object { private const val NOTIFICATION_PERMISSION=7101;private const val CALENDAR_PERMISSION=7102 }
}

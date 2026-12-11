package cn.offline.vouchers

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.SQLiteMode
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.Executor

@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class MainReminderIntegrationTest {
    private val work = ArrayDeque<Runnable>()
    private lateinit var app: Context
    private lateinit var real: LocalVoucherOperations
    private lateinit var operations: VoucherOperations
    private var controller: ActivityController<MainActivity>? = null
    private var refreshes = 0
    private var failRefresh = false
    private var failAll = false
    private var failWrite = false
    private val activity get() = controller!!.get()
    @Before fun setup() {
        app = RuntimeEnvironment.getApplication()
        app.deleteDatabase("vouchers.db")
        real = LocalVoucherOperations(app)
        operations = object : VoucherOperations by real {
            override fun all(): List<Voucher> { if (failAll) error("read fault"); return real.all() }
            override fun insert(v: Voucher) { if (failWrite) error("write fault"); real.insert(v) }
        }
        MainActivity.processSession = null
        MainActivity.sessionFactory = { _, saved -> VoucherSession(operations, Executor { work.add(it) },
            { Handler(Looper.getMainLooper()).post(it) }, saved, afterDataChanged = {
                refreshes++
                if (failRefresh) error("calendar/reminder unavailable")
            }) }
    }
    @After fun cleanup() {
        controller?.pause()?.stop()?.destroy()
        drain()
        MainActivity.processSession = null
        MainActivity.sessionFactory = null
        app.deleteDatabase("vouchers.db")
    }
    private fun record(name: String = "优惠券") = Voucher(UUID.randomUUID().toString(), name, "other", null,
        "2030-05-03", VoucherRules.DEFAULT_EXPIRY_TIME, "", "unused", "", 10, 20)
    private fun start(id: String? = null) {
        val launch = Intent(app, MainActivity::class.java)
        id?.let { launch.putExtra(ReminderNavigation.EXTRA_VOUCHER_ID, it) }
        controller = Robolectric.buildActivity(MainActivity::class.java, launch).create().start().resume().visible()
        shadowOf(Looper.getMainLooper()).idle()
    }
    private fun drain() {
        var n = 0
        while (work.isNotEmpty()) { check(n++ < 30); work.removeFirst().run(); shadowOf(Looper.getMainLooper()).idle() }
    }
    private fun views(v: View = activity.window.decorView): List<View> = listOf(v) +
        if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun text() = views().filterIsInstance<TextView>().joinToString("\n") { it.text.toString() }
    private fun click(label: String) {
        val target = views().filterIsInstance<Button>().first { it.text.toString() == label }
        assertTrue(target.isEnabled); target.performClick(); shadowOf(Looper.getMainLooper()).idle()
    }
    @Test fun launchFromNotificationWaitsForReadAndOpensMatchingDetail() {
        val v = record(); real.insert(v); start(v.id)
        assertTrue(activity.session.loading)
        assertFalse(text().contains("记录详情"))
        drain()
        assertTrue(text().contains("记录详情")); assertTrue(text().contains(v.name))
        assertTrue(text().contains("此记录的提醒与日历")); assertEquals(1, refreshes)
    }
    @Test fun failedReadRetainsNotificationTargetUntilRetrySucceeds() {
        val v = record(); real.insert(v); failAll = true; start(v.id); drain()
        assertNotNull(activity.session.loadError); assertEquals(0, refreshes)
        failAll = false; click("重试读取（不重复提交）"); drain()
        assertTrue(text().contains("记录详情")); assertTrue(text().contains(v.name)); assertEquals(1, refreshes)
    }
    @Test fun unavailableReminderRefreshCannotTurnCommittedWriteIntoFailure() {
        start(); drain(); failRefresh = true
        click("＋新增")
        views().filterIsInstance<EditText>().first { it.hint.toString().startsWith("名称") }.setText("已成功保存")
        click("保存"); drain()
        assertEquals("已成功保存", real.all().single().name)
        assertTrue(text().contains("记录已保存")); assertFalse(text().contains("操作未提交")); assertEquals(2, refreshes)
    }
    @Test fun failedWriteDoesNotRunRefreshAndKeepsDraft() {
        start(); drain(); failWrite = true
        click("＋新增")
        views().filterIsInstance<EditText>().first { it.hint.toString().startsWith("名称") }.setText("保存失败的草稿")
        click("保存"); drain()
        assertTrue(real.all().isEmpty()); assertEquals(1, refreshes)
        assertTrue(text().contains("操作未提交")); assertTrue(text().contains("保存失败的草稿"))
    }
    @Test fun globalAndPerRecordEntrypointsPassOnlyExpectedIdentity() {
        val v = record(); real.insert(v); start(); drain()
        click("提醒设置")
        val global = shadowOf(activity).nextStartedActivity
        assertEquals(ReminderSettingsActivity::class.java.name, global.component!!.className)
        assertNull(global.getStringExtra(ReminderNavigation.EXTRA_VOUCHER_ID))
        activity.session.openRecord(v.id)
        controller!!.pause().resume(); shadowOf(Looper.getMainLooper()).idle()
        click("此记录的提醒与日历")
        val single = shadowOf(activity).nextStartedActivity
        assertEquals(v.id, single.getStringExtra(ReminderNavigation.EXTRA_VOUCHER_ID))
    }
    @Test fun notificationDuringEditingRequiresExplicitDiscardAndKeepsDraftOnCancel() {
        val v = record(); real.insert(v); start(); drain()
        click("＋新增")
        views().filterIsInstance<EditText>().first { it.hint.toString().startsWith("名称") }.setText("不要丢掉的输入")
        controller!!.newIntent(Intent(app, MainActivity::class.java).putExtra(ReminderNavigation.EXTRA_VOUCHER_ID, v.id))
        shadowOf(Looper.getMainLooper()).idle()
        val dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
        assertTrue(dialog.isShowing)
        dialog.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("不要丢掉的输入", views().filterIsInstance<EditText>().first { it.hint.toString().startsWith("名称") }.text.toString())
        assertEquals(listOf(v), real.all())
    }
    @Test fun missingNotificationRecordShowsHomeWithoutInventingRecord() {
        start(UUID.randomUUID().toString()); drain()
        assertTrue(text().contains("该提醒对应的记录已不存在"))
        assertTrue(real.all().isEmpty()); assertFalse(text().contains("记录详情"))
    }
}

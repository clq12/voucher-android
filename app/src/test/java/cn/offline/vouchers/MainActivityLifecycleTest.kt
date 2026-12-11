package cn.offline.vouchers

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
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
import java.io.File
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.Executor

@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class MainActivityLifecycleTest {
    private class ControlledExecutor : Executor {
        val tasks = ArrayDeque<Runnable>()
        override fun execute(command: Runnable) { tasks.add(command) }
        fun next() { check(tasks.isNotEmpty()); tasks.removeFirst().run(); shadowOf(Looper.getMainLooper()).idle() }
        fun drain() { var count = 0; while (tasks.isNotEmpty()) { check(count++ < 30); next() }; shadowOf(Looper.getMainLooper()).idle() }
    }
    private class Faults(context: Context) : VoucherOperations by LocalVoucherOperations(context) {
        val real = LocalVoucherOperations(context)
        var allCalls = 0; var writes = 0; var exports = 0; var imports = 0
        var failReads = 0; var failAfterCommit = false; var failWrite = false
        var failImportMidway = false; var failStream = false
        private fun before() { if (failWrite) error("injected transaction failure") }
        private fun after() { writes++; if (failAfterCommit) { failAfterCommit = false; failReads++ } }
        override fun all(): List<Voucher> { allCalls++; if (failReads > 0) { failReads--; error("injected all failure") }; return real.all() }
        override fun insert(v: Voucher) { before(); real.insert(v); after() }
        override fun update(v: Voucher, expected: Long) { before(); real.update(v, expected); after() }
        override fun status(v: Voucher, status: String): Voucher { before(); return real.status(v, status).also { after() } }
        override fun undo(id: String, status: String, expected: Long): Voucher { before(); return real.undo(id, status, expected).also { after() } }
        override fun commit(preview: ImportPreview): ImportResult {
            before()
            if (failImportMidway) {
                val db = VoucherStore(RuntimeEnvironment.getApplication())
                try { return db.commitImport(preview) { if (it == 1) error("injected second insert failure") } }
                finally { db.close() }
            }
            return real.commit(preview).also { after() }
        }
        override fun export(uri: Uri): Int { exports++; if (failStream) error("injected expired grant"); return real.export(uri) }
        override fun read(uri: Uri): ImportPreview { imports++; return real.read(uri) }
    }
    private lateinit var app: Context
    private lateinit var executor: ControlledExecutor
    private lateinit var ops: Faults
    private var controller: ActivityController<MainActivity>? = null
    private val activity get() = controller!!.get()
    private fun session() = activity.session
    @Before fun setUp() {
        app = RuntimeEnvironment.getApplication()
        app.deleteDatabase("vouchers.db")
        executor = ControlledExecutor(); ops = Faults(app)
        MainActivity.processSession = null
        MainActivity.sessionFactory = { _, saved -> VoucherSession(ops, executor, { Handler(Looper.getMainLooper()).post(it) }, saved) }
    }
    @After fun tearDown() {
        controller?.pause()?.stop()?.destroy()
        executor.drain()
        MainActivity.processSession = null; MainActivity.sessionFactory = null
        app.deleteDatabase("vouchers.db")
    }
    private fun start(state: Bundle? = null) {
        controller = Robolectric.buildActivity(MainActivity::class.java).create(state).start().resume().visible()
        shadowOf(Looper.getMainLooper()).idle()
    }
    private fun rebuild(processLost: Boolean = false): MainActivity {
        val previous = activity
        val saved = Bundle()
        controller!!.pause().saveInstanceState(saved).stop().destroy()
        if (processLost) MainActivity.processSession = null
        start(saved)
        return previous
    }
    private fun views(view: View = activity.window.decorView): List<View> = listOf(view) +
        if (view is ViewGroup) (0 until view.childCount).flatMap { views(view.getChildAt(it)) } else emptyList()
    private fun click(label: String) { val button = views().filterIsInstance<Button>().firstOrNull { it.text.toString() == label }
        ?: error("Missing button " + label + ": " + text()); assertTrue("disabled: " + label, button.isEnabled); button.performClick(); shadowOf(Looper.getMainLooper()).idle() }
    private fun clickStartsWith(prefix: String) { val button = views().filterIsInstance<Button>().firstOrNull { it.text.toString().startsWith(prefix) }
        ?: error("Missing button prefix " + prefix + ": " + text()); assertTrue("disabled: " + prefix, button.isEnabled); button.performClick(); shadowOf(Looper.getMainLooper()).idle() }
    private fun text() = views().filterIsInstance<TextView>().joinToString("\n") { it.text.toString() }
    private fun field(hint: String) = views().filterIsInstance<EditText>().first { it.hint?.toString()?.startsWith(hint) == true }
    private fun loaded() { start(); executor.drain(); assertTrue(session().ready()) }
    private fun rec(name: String = "券", date: String? = null, amount: Long? = null, status: String = "unused", updated: Long = 10) =
        Voucher(UUID.randomUUID().toString(), name, "other", amount, date, if (date == null) null else VoucherRules.DEFAULT_EXPIRY_TIME, "", status, "", 10, updated)
    private fun file(name: String, content: String = "") = File(app.cacheDir, name).apply { writeText(content) }
    private fun choose(export: Boolean): Int {
        click(if (export) "导出" else "恢复")
        return shadowOf(activity).nextStartedActivityForResult.requestCode
    }
    private fun deliver(code: Int, uri: Uri?, result: Int = Activity.RESULT_OK) {
        MainActivity::class.java.getDeclaredMethod("onActivityResult", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Intent::class.java).apply { isAccessible = true }.invoke(activity, code, result, uri?.let { Intent().setData(it) })
        shadowOf(Looper.getMainLooper()).idle()
    }
    @Test fun exportResultWaitsForDelayedInitialReadSurvivesRebuildAndReplayRunsOnce() {
        loaded(); val code = choose(true); val target = file("export.json")
        rebuild(processLost = true) // New process-style initial read is held by ControlledExecutor.
        assertTrue(session().loading)
        deliver(code, Uri.fromFile(target)); rebuild(); deliver(code, Uri.fromFile(target))
        assertEquals(0, ops.exports); assertEquals("", target.readText())
        executor.drain()
        assertEquals(1, ops.exports); assertEquals(emptyList<Voucher>(), BackupCodec.decode(target.readText()))
        rebuild(); deliver(code, Uri.fromFile(target)); executor.drain(); assertEquals(1, ops.exports)
        assertTrue(text().contains("已导出0条记录"))
    }
    @Test fun importResultWaitsForReadThenPreviewSurvivesRebuildAndCancelDoesNotWrite() {
        loaded(); val code = choose(false); val record = rec(); val source = file("import.json", BackupCodec.encode(listOf(record), 30))
        rebuild(processLost = true); deliver(code, Uri.fromFile(source)); rebuild()
        assertEquals(0, ops.imports)
        executor.next() // Completes initial load, enqueues delayed stream read.
        rebuild(); executor.drain()
        assertEquals(1, ops.imports); assertTrue(text().contains("恢复预览")); assertEquals(0, ops.writes)
        rebuild(); deliver(code, Uri.fromFile(source)); executor.drain()
        assertTrue(text().contains("确认合并")); assertEquals(1, ops.imports)
        click("取消恢复预览"); assertTrue(ops.real.all().isEmpty()); assertEquals(0, ops.writes)
    }
    @Test fun canceledSelectionIsNotPendingAndRepeatedResultDoesNothing() {
        loaded(); val code = choose(true); rebuild(processLost = true)
        deliver(code, null, Activity.RESULT_CANCELED); rebuild(); executor.drain()
        deliver(code, Uri.fromFile(file("never.json"))); executor.drain()
        assertNull(session().pendingMessage()); assertEquals(0, ops.exports); assertEquals(0, ops.imports)
        assertTrue(text().contains("已取消文件选择"))
    }
    @Test fun failedInitialReadKeepsChosenFileAndRetryOnlyReadsThenExecutesOnce() {
        loaded(); val code = choose(true); val target = file("retry.json")
        rebuild(processLost = true); ops.failReads = 1; deliver(code, Uri.fromFile(target)); executor.drain()
        assertEquals(0, ops.exports); assertNotNull(session().loadError)
        rebuild(); assertTrue(text().contains("已保留所选文件")); assertEquals(0, ops.exports)
        click("重试读取（不重复提交）"); executor.drain()
        assertEquals(1, ops.exports); assertNull(session().loadError); assertTrue(target.length() > 0)
        deliver(code, Uri.fromFile(target)); executor.drain(); assertEquals(1, ops.exports)
    }
    @Test fun delayedSaveCompletionBelongsToNewActivityAndNeverReopensStaleDraft() {
        loaded(); click("＋新增"); field("名称").setText("保存期间旋转")
        click("保存"); assertTrue(session().busy)
        val old = rebuild(); executor.drain()
        assertTrue(old.isDestroyed); assertEquals(1, ops.writes); assertEquals("保存期间旋转", ops.real.all().single().name)
        assertTrue(text().contains("记录详情")); assertTrue(text().contains("记录已保存")); assertFalse(text().contains("新增记录"))
        rebuild(); executor.drain(); assertEquals(1, ops.writes); assertTrue(text().contains("记录详情"))
    }
    @Test fun delayedFailedSaveKeepsDraftOnCurrentActivityAndAllowsExplicitRetry() {
        loaded(); click("＋新增"); field("名称").setText("保留草稿"); ops.failWrite = true
        click("保存"); rebuild(); executor.drain()
        assertEquals("保留草稿", field("名称").text.toString()); assertTrue(text().contains("操作未提交"))
        assertTrue(ops.real.all().isEmpty()); ops.failWrite = false
        click("保存"); executor.drain(); assertEquals(1, ops.writes)
    }
    @Test fun delayedStatusUndoAndImportCommitSurviveDestroyedActivityWithoutDuplicateWrites() {
        val record = rec(); ops.real.insert(record); loaded()
        views().filterIsInstance<TextView>().first { it.text.toString() == record.name }.parent.let { (it as View).performClick() }
        click("已使用"); rebuild(); executor.drain(); assertEquals("used", ops.real.all().single().status)
        click("撤销状态更改"); rebuild(); executor.drain(); assertEquals("unused", ops.real.all().single().status)
        activity.onBackPressed(); val code = choose(false)
        val source = file("commit.json", BackupCodec.encode(listOf(rec("新记录")), 30)); deliver(code, Uri.fromFile(source))
        rebuild(); executor.drain(); assertTrue(text().contains("确认合并"))
        click("确认合并"); rebuild(); executor.drain(); assertEquals(3, ops.writes); assertEquals(2, ops.real.all().size)
        rebuild(); executor.drain(); assertEquals(3, ops.writes); assertFalse(text().contains("确认合并"))
    }
    @Test fun insertCommitThenReadFailureReportsSavedAndRetryDoesNotInsertAgain() {
        loaded(); click("＋新增"); field("名称").setText("已提交新增"); ops.failAfterCommit = true
        click("保存"); rebuild(); executor.drain(); assertCommittedReadFailure("记录已保存")
        assertEquals("已提交新增", ops.real.all().single().name)
        click("重试读取（不重复提交）"); executor.drain(); assertEquals(1, ops.writes); assertTrue(text().contains("记录详情"))
    }
    @Test fun updateCommitThenReadFailureDoesNotOfferOldVersionResave() {
        val record = rec(); ops.real.insert(record); loaded()
        views().filterIsInstance<TextView>().first { it.text.toString() == record.name }.parent.let { (it as View).performClick() }
        click("编辑记录"); field("名称").setText("已提交编辑"); ops.failAfterCommit = true
        click("保存"); executor.drain(); assertCommittedReadFailure("记录已保存")
        assertEquals("已提交编辑", ops.real.all().single().name)
        rebuild(); click("重试读取（不重复提交）"); executor.drain(); assertEquals(1, ops.writes)
        assertTrue(text().contains("记录详情")); assertFalse(text().contains("编辑记录\n取消\n保存"))
    }
    @Test fun statusAndUndoCommitThenReadFailuresPreserveActualStatusAndRetryOnlyReads() {
        val record = rec(); ops.real.insert(record); loaded()
        views().filterIsInstance<TextView>().first { it.text.toString() == record.name }.parent.let { (it as View).performClick() }
        ops.failAfterCommit = true; click("已使用"); executor.drain(); assertCommittedReadFailure("状态已更新")
        assertEquals("used", ops.real.all().single().status)
        click("重试读取（不重复提交）"); executor.drain(); assertEquals(1, ops.writes)
        ops.failAfterCommit = true; click("撤销状态更改"); rebuild(); executor.drain(); assertCommittedReadFailure("状态已撤销")
        assertEquals("unused", ops.real.all().single().status)
        click("重试读取（不重复提交）"); executor.drain(); assertEquals(2, ops.writes)
    }
    @Test fun importCommitThenReadFailureReportsRestoredAndCannotRepeatMerge() {
        loaded(); val code = choose(false); deliver(code, Uri.fromFile(file("refresh.json", BackupCodec.encode(listOf(rec()), 30))))
        executor.drain(); ops.failAfterCommit = true; click("确认合并"); rebuild(); executor.drain()
        assertCommittedReadFailure("已恢复"); assertEquals(1, ops.real.all().size); assertNull(session().preview)
        click("重试读取（不重复提交）"); executor.drain(); assertEquals(1, ops.writes); assertFalse(text().contains("确认合并"))
    }
    @Test fun failedImportTransactionRollsBackAndKeepsPreviewAcrossRecreation() {
        val local = rec("原记录"); ops.real.insert(local); loaded(); val code = choose(false)
        deliver(code, Uri.fromFile(file("rollback.json", BackupCodec.encode(listOf(rec(), rec()), 30)))); executor.drain()
        ops.failImportMidway = true; click("确认合并"); rebuild(); executor.drain()
        assertEquals(listOf(local), ops.real.all()); assertTrue(text().contains("操作未提交")); assertNotNull(session().preview)
        assertTrue(text().contains("确认合并")); assertEquals(0, ops.writes)
    }
    @Test fun chosenUriAndRequestIdentitySurviveSavedStateReconstructionBeforeDataReady() {
        loaded(); val code = choose(true); val target = file("saved-pending.json")
        rebuild(processLost = true); deliver(code, Uri.fromFile(target))
        // Kill the old queued initial read before it runs, as a lost process would.
        executor.tasks.clear()
        rebuild(processLost = true)
        assertTrue(session().loading); assertEquals(0, ops.exports)
        deliver(code, Uri.fromFile(target)); executor.drain()
        assertEquals(1, ops.exports); assertTrue(target.length() > 0)
        assertNull(session().pendingMessage()); rebuild(); executor.drain(); assertEquals(1, ops.exports)
    }
    @Test fun streamFailureSurvivesRecreationAndRequiresExplicitRetryWithoutResultReplay() {
        loaded(); val code = choose(true); val target = file("stream-retry.json"); ops.failStream = true
        deliver(code, Uri.fromFile(target)); rebuild(); executor.drain()
        assertEquals(1, ops.exports); assertTrue(text().contains("目标文件可能不完整"))
        rebuild(); deliver(code, Uri.fromFile(target)); executor.drain(); assertEquals(1, ops.exports)
        ops.failStream = false; click("重试所选文件"); rebuild(); executor.drain()
        assertEquals(2, ops.exports); assertNull(session().pendingMessage()); assertTrue(target.length() > 0)
    }
    @Test fun failedStatusAndUndoCallbacksNeverSubmitToDestroyedActivityAndKeepRealVersions() {
        val record = rec(); ops.real.insert(record); loaded()
        views().filterIsInstance<TextView>().first { it.text.toString() == record.name }.parent.let { (it as View).performClick() }
        ops.failWrite = true; click("已使用"); rebuild(); executor.drain()
        assertTrue(text().contains("操作未提交")); assertEquals("unused", ops.real.all().single().status)
        ops.failWrite = false; click("已使用"); executor.drain(); val used = ops.real.all().single()
        ops.failWrite = true; click("撤销状态更改"); rebuild(); executor.drain()
        assertEquals(used, ops.real.all().single()); assertTrue(text().contains("操作未提交"))
        assertTrue(text().contains("撤销状态更改")); assertEquals(1, ops.writes)
    }
    @Test fun homeDefaultsToUnusedAndStatusChipsFilterInPlace() {
        val earlier = rec("未使用较早", date = "2026-12-08", amount = 9000)
        val sameDayHigh = rec("未使用同日较高", date = "2026-12-10", amount = 1200)
        val sameDayLow = rec("未使用同日较低", date = "2026-12-10", amount = 500)
        val used = rec("已使用记录", date = "2026-12-11", amount = 300, status = "used")
        listOf(sameDayHigh, earlier, used, sameDayLow).forEach { ops.real.insert(it) }
        loaded()

        val initial = text()
        assertTrue(initial.contains(earlier.name)); assertTrue(initial.contains(sameDayLow.name)); assertTrue(initial.contains(sameDayHigh.name))
        assertFalse(initial.contains(used.name)); assertTrue(initial.indexOf(earlier.name) < initial.indexOf(sameDayLow.name))
        assertTrue(initial.indexOf(sameDayLow.name) < initial.indexOf(sameDayHigh.name))
        assertTrue(initial.contains("当前只显示未使用优惠")); assertTrue(initial.contains("优惠记录"))

        clickStartsWith("已使用 ")
        val afterUsed = text()
        assertTrue(afterUsed.contains(used.name)); assertFalse(afterUsed.contains(earlier.name)); assertFalse(afterUsed.contains(sameDayLow.name))
        assertTrue(afterUsed.contains("当前只显示已使用优惠")); assertFalse(afterUsed.contains("记录详情"))

        rebuild()
        val afterRebuild = text()
        assertTrue(afterRebuild.contains(used.name)); assertFalse(afterRebuild.contains(earlier.name))
        assertTrue(afterRebuild.contains("当前只显示已使用优惠")); assertFalse(afterRebuild.contains("记录详情"))

        rebuild(processLost = true); executor.drain()
        val afterProcessLoss = text()
        assertTrue(afterProcessLoss.contains(used.name)); assertFalse(afterProcessLoss.contains(earlier.name))
        assertTrue(afterProcessLoss.contains("当前只显示已使用优惠")); assertFalse(afterProcessLoss.contains("记录详情"))

        clickStartsWith("全部 ")
        val afterAll = text()
        assertTrue(afterAll.contains(used.name)); assertTrue(afterAll.contains(earlier.name)); assertTrue(afterAll.contains("当前显示全部优惠"))
    }
    private fun assertCommittedReadFailure(success: String) {
        assertNotNull(session().loadError); assertFalse(session().ready()); assertTrue(text().contains(success))
        assertTrue(text().contains("但重新读取失败")); assertFalse(text().contains("操作未提交")); assertFalse(text().contains("保存失败"))
        assertFalse(views().filterIsInstance<Button>().any { it.text.toString() == "保存" || it.text.toString() == "＋新增" })
    }
}

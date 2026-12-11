package cn.offline.vouchers

import android.app.Application
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.SQLiteMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class VoucherStoreTest {
    private lateinit var app: Application
    private lateinit var store: VoucherStore
    @Before fun setUp() {
        app = RuntimeEnvironment.getApplication()
        app.deleteDatabase("vouchers.db")
        store = VoucherStore(app)
    }
    @After fun tearDown() { store.close(); app.deleteDatabase("vouchers.db") }
    private fun rec(id: String = UUID.randomUUID().toString(), name: String = "券", updated: Long = 100) =
        Voucher(id, name, "other", null, null, null, "", "unused", "", 50, updated)

    @Test fun failedMidImportRollsBackEveryInsertAndPreservesLocalData() {
        val local = rec(name = "原有记录")
        store.insert(local)
        val preview = store.makePreview(listOf(rec(), rec()))
        try {
            store.commitImport(preview) { if (it == 1) error("injected disk failure after first insert") }
            fail("expected injected failure")
        } catch (_: IllegalStateException) { }
        assertEquals(listOf(local), store.all())
        store.close()
        store = VoucherStore(app)
        assertEquals(listOf(local), store.all())
    }
    @Test fun previewAndCancelDoNotWriteAndMergeKeepsLocalConflicts() {
        val same = rec(name = "相同")
        val local = rec(name = "本地")
        store.insert(same); store.insert(local)
        val fresh = rec()
        val preview = store.makePreview(listOf(same, local.copy(name = "备份冲突"), fresh))
        assertEquals(1, preview.sameCount); assertEquals(1, preview.conflictCount); assertEquals(1, preview.newCount)
        assertEquals(setOf(same, local), store.all().toSet()) // Preview/cancel has no write.
        assertEquals(ImportResult(1, 1, 1), store.commitImport(preview))
        assertEquals(setOf(same, local, fresh), store.all().toSet())
        val second = store.makePreview(preview.records)
        assertEquals(ImportResult(0, 2, 1), store.commitImport(second))
        assertEquals(setOf(same, local, fresh), store.all().toSet())
        assertEquals(ImportResult(0, 0, 0), store.commitImport(store.makePreview(emptyList())))
        assertEquals(3, store.all().size)
    }
    @Test fun rejectsPreviewAfterLocalDataChanges() {
        val preview = store.makePreview(listOf(rec()))
        val later = rec()
        store.insert(later)
        try { store.commitImport(preview); fail("stale preview accepted") } catch (_: VersionConflictException) { }
        assertEquals(listOf(later), store.all())
    }
    @Test fun statusAndUndoPersistAndRejectSubsequentEdits() {
        val original = rec(); store.insert(original)
        val changed = store.setStatus(original.id, "used", original.updatedAt, 101)
        assertEquals("used", store.all().single().status)
        val undone = store.undoStatus(original.id, "unused", changed.updatedAt, 102)
        assertEquals("unused", undone.status)
        val edited = undone.copy(name = "后续编辑", updatedAt = 103)
        store.update(edited, undone.updatedAt)
        try { store.undoStatus(original.id, "used", undone.updatedAt, 104); fail("stale undo accepted") }
        catch (_: VersionConflictException) { }
        assertEquals(edited, store.all().single())
    }
    @Test fun failedAndStaleUpdatesKeepOriginalNullValuesAndCreationTime() {
        val original = rec(); store.insert(original)
        try { store.update(original.copy(name = "", updatedAt = 101), 100); fail("invalid update") }
        catch (_: IllegalArgumentException) { }
        try { store.update(original.copy(createdAt = 51, updatedAt = 101), 100); fail("changed creation time") }
        catch (_: IllegalArgumentException) { }
        try { store.update(original.copy(amountCents = 0, updatedAt = 102), 99); fail("stale update") }
        catch (_: VersionConflictException) { }
        assertEquals(original, store.all().single())
        store.update(original.copy(amountCents = 0, updatedAt = 103), 100)
        assertEquals(0L, store.all().single().amountCents)
    }
    @Test fun corruptExistingDatabaseIsNotDeletedOrReplacedByEmptyData() {
        store.insert(rec()); store.close()
        val path = app.getDatabasePath("vouchers.db")
        val damaged = "not a sqlite database; preserve this evidence".toByteArray()
        path.writeBytes(damaged)
        store = VoucherStore(app)
        try { store.all(); fail("corruption treated as empty database") } catch (_: android.database.sqlite.SQLiteException) { }
        assertTrue(path.exists()); assertArrayEquals(damaged, path.readBytes())
    }
    @Test fun newerSchemaIsRejectedWithoutDestructiveFallback() {
        val local = rec(); store.insert(local)
        store.writableDatabase.version = 3 // 比当前 schema 2 更新
        store.close(); store = VoucherStore(app)
        try { store.all(); fail("newer schema silently replaced") } catch (_: IllegalStateException) { }
        val raw = android.database.sqlite.SQLiteDatabase.openDatabase(app.getDatabasePath("vouchers.db").path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY)
        raw.use { db -> db.rawQuery("SELECT name FROM vouchers", null).use { c -> assertTrue(c.moveToFirst()); assertEquals(local.name, c.getString(0)) } }
    }
    @Test fun migrationFromSchemaOneAddsDefaultExpiryTimeAndKeepsData() {
        val dated = rec(name = "有到期日").copy(expiryDate = "2026-12-10", expiryTime = "23:59", updatedAt = 100)
        val undated = rec(name = "无到期日")
        store.insert(dated); store.insert(undated); store.close()
        // 按 v1 结构重建：去掉 expiry_time 列，让下次打开时走 v1 → v2 迁移
        val path = app.getDatabasePath("vouchers.db")
        val raw = android.database.sqlite.SQLiteDatabase.openDatabase(path.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE)
        raw.use { db ->
            db.execSQL("CREATE TABLE vouchers_v1 (id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, category TEXT NOT NULL, amount_cents INTEGER, expiry_date TEXT, scope TEXT NOT NULL, status TEXT NOT NULL, notes TEXT NOT NULL, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)")
            db.execSQL("INSERT INTO vouchers_v1 SELECT id,name,category,amount_cents,expiry_date,scope,status,notes,created_at,updated_at FROM vouchers")
            db.execSQL("DROP TABLE vouchers"); db.execSQL("ALTER TABLE vouchers_v1 RENAME TO vouchers")
            db.execSQL("CREATE INDEX idx_vouchers_expiry ON vouchers(expiry_date)")
            db.version = 1
        }
        store = VoucherStore(app)
        val all = store.all().associateBy { it.name }
        // 旧数据没有到期时间：有日期的补缺省 23:59，没有日期的仍为 null，其余字段原样保留
        assertEquals("23:59", all.getValue("有到期日").expiryTime)
        assertEquals("2026-12-10", all.getValue("有到期日").expiryDate)
        assertEquals(100L, all.getValue("有到期日").updatedAt)
        assertNull(all.getValue("无到期日").expiryTime)
        assertNull(all.getValue("无到期日").expiryDate)
    }
}

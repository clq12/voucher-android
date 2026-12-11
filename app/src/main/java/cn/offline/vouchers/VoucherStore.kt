package cn.offline.vouchers

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.UUID

internal data class ImportPreview(val records: List<Voucher>, val snapshot: List<Voucher>, val sameCount: Int, val conflictCount: Int, val newCount: Int)
internal data class ImportResult(val added: Int, val identical: Int, val conflicts: Int)

internal class VoucherStore(context: Context) : SQLiteOpenHelper(context.applicationContext, "vouchers.db", null, 2, android.database.DatabaseErrorHandler { _ -> }) {
    override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE vouchers (id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, category TEXT NOT NULL, amount_cents INTEGER, expiry_date TEXT, expiry_time TEXT, scope TEXT NOT NULL, status TEXT NOT NULL, notes TEXT NOT NULL, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX idx_vouchers_expiry ON vouchers(expiry_date)")
    }
    // v1 → v2：加到期时间列。旧记录只填了日期，按缺省补当天最后时刻，不丢任何数据。
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion == 1 && newVersion == 2) {
            db.execSQL("ALTER TABLE vouchers ADD COLUMN expiry_time TEXT")
            db.execSQL("UPDATE vouchers SET expiry_time = ? WHERE expiry_date IS NOT NULL AND expiry_time IS NULL", arrayOf(VoucherRules.DEFAULT_EXPIRY_TIME))
            return
        }
        throw IllegalStateException("不支持的数据库版本：$oldVersion → $newVersion")
    }
    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) { throw IllegalStateException("数据库版本较新，拒绝降级打开") }

    @Synchronized fun all(): List<Voucher> = readAll(readableDatabase)
    @Synchronized fun insert(v: Voucher) = transaction { db ->
        VoucherRules.validate(v)
        val values = values(v)
        check(db.insertOrThrow("vouchers", null, values) != -1L)
    }
    @Synchronized fun update(v: Voucher, expectedUpdatedAt: Long) = transaction { db ->
        VoucherRules.validate(v)
        require(v.updatedAt > expectedUpdatedAt) { "更新时间必须晚于原版本" }
        val original = find(db, v.id) ?: throw VersionConflictException()
        require(v.createdAt == original.createdAt) { "创建时间不能修改" }
        val values = values(v)
        require(v.id.isNotBlank())
        val count = db.update("vouchers", values, "id = ? AND updated_at = ?", arrayOf(v.id, expectedUpdatedAt.toString()))
        if (count != 1) throw VersionConflictException()
    }
    @Synchronized fun setStatus(id: String, status: String, expectedUpdatedAt: Long, now: Long): Voucher = transaction { db ->
        require(VoucherStatus.from(status) != null)
        val old = find(db, id) ?: throw VersionConflictException()
        if (old.updatedAt != expectedUpdatedAt) throw VersionConflictException()
        val changed = old.copy(status = status, updatedAt = maxOf(now, old.updatedAt + 1, old.createdAt))
        val count = db.update("vouchers", values(changed), "id = ? AND updated_at = ?", arrayOf(id, expectedUpdatedAt.toString()))
        if (count != 1) throw VersionConflictException()
        changed
    }
    @Synchronized fun undoStatus(id: String, originalStatus: String, expectedCurrentUpdatedAt: Long, now: Long): Voucher = transaction { db ->
        require(VoucherStatus.from(originalStatus) != null)
        val current = find(db, id) ?: throw VersionConflictException()
        if (current.updatedAt != expectedCurrentUpdatedAt) throw VersionConflictException()
        val restored = current.copy(status = originalStatus, updatedAt = maxOf(now, current.updatedAt + 1, current.createdAt))
        if (db.update("vouchers", values(restored), "id = ? AND updated_at = ?", arrayOf(id, expectedCurrentUpdatedAt.toString())) != 1) throw VersionConflictException()
        restored
    }
    @Synchronized fun makePreview(records: List<Voucher>): ImportPreview {
        require(records.map { it.id }.toSet().size == records.size) { "备份内存在重复记录标识" }
        records.forEach(VoucherRules::validate)
        val snapshot = all()
        val byId = snapshot.associateBy { it.id }
        var same = 0; var conflicts = 0; var new = 0
        records.forEach { record -> val old = byId[record.id]; when { old == null -> new++; old == record -> same++; else -> conflicts++ } }
        return ImportPreview(records.toList(), snapshot, same, conflicts, new)
    }
    @Synchronized fun commitImport(preview: ImportPreview, beforeInsert: (Int) -> Unit = {}): ImportResult = transaction { db ->
        val current = readAll(db)
        if (current != preview.snapshot) throw VersionConflictException()
        val byId = current.associateBy { it.id }
        var added = 0; var identical = 0; var conflicts = 0
        preview.records.forEach { v ->
            VoucherRules.validate(v)
            when (byId[v.id]) {
                null -> { beforeInsert(added); db.insertOrThrow("vouchers", null, values(v)); added++ }
                v -> identical++
                else -> conflicts++
            }
        }
        ImportResult(added, identical, conflicts)
    }
    private fun <T> transaction(block: (SQLiteDatabase) -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        try { val result = block(db); db.setTransactionSuccessful(); return result } finally { db.endTransaction() }
    }
    private fun values(v: Voucher) = ContentValues().apply {
        put("id", v.id); put("name", v.name.trim()); put("category", v.category)
        if (v.amountCents == null) putNull("amount_cents") else put("amount_cents", v.amountCents)
        if (v.expiryDate == null) putNull("expiry_date") else put("expiry_date", v.expiryDate)
        if (v.expiryTime == null) putNull("expiry_time") else put("expiry_time", v.expiryTime)
        put("scope", v.scope); put("status", v.status); put("notes", v.notes); put("created_at", v.createdAt); put("updated_at", v.updatedAt)
    }
    private fun readAll(db: SQLiteDatabase): List<Voucher> = db.rawQuery("SELECT id,name,category,amount_cents,expiry_date,expiry_time,scope,status,notes,created_at,updated_at FROM vouchers ORDER BY id", null).use { c ->
        buildList { while (c.moveToNext()) add(c.voucher()) }
    }
    private fun find(db: SQLiteDatabase, id: String): Voucher? = db.rawQuery("SELECT id,name,category,amount_cents,expiry_date,expiry_time,scope,status,notes,created_at,updated_at FROM vouchers WHERE id = ?", arrayOf(id)).use { if (it.moveToFirst()) it.voucher() else null }
    private fun Cursor.voucher(): Voucher { val v = Voucher(getString(0),getString(1),getString(2),if (isNull(3)) null else getLong(3),if (isNull(4)) null else getString(4),if (isNull(5)) null else getString(5),getString(6),getString(7),getString(8),getLong(9),getLong(10)); VoucherRules.validate(v); return v }
}
internal class VersionConflictException : IllegalStateException("记录已发生变化，请重新加载后再操作")

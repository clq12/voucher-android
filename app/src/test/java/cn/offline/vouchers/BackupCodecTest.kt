package cn.offline.vouchers

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class BackupCodecTest {
    private fun record(id: String = UUID.randomUUID().toString(), amount: Long? = null) =
        Voucher(id, "券", "other", amount, null, null, "", "unused", "", 10, 20)
    @Test fun backupRoundTripsNullAndZeroAsDifferentValues() {
        val input = listOf(record(amount = null), record(amount = 0))
        val json = BackupCodec.encode(input, 50)
        assertTrue(json.contains("\"amountCents\": null"))
        assertTrue(json.contains("\"amountCents\": 0"))
        assertEquals(input, BackupCodec.decode(json))
        assertEquals(emptyList<Voucher>(), BackupCodec.decode(BackupCodec.encode(emptyList(), 50)))
    }
    @Test fun rejectsWrongVersionsTypesMissingFieldsEnumsIdsAndDates() {
        val json = BackupCodec.encode(listOf(record(amount = 12)), 50)
        listOf(
            json.replace("\"version\": 1", "\"version\": 2"),
            json.replace("\"version\": 1", "\"version\": 1.0"),
            json.replace("voucher-android-backup", "old-plugin-backup"),
            json.replace("\"amountCents\": 12", "\"amountCents\": 12.0"),
            json.replace("\"amountCents\": 12", "\"amountCents\": \"12\""),
            json.replace("\"amountCents\": 12", "\"amountCents\": -1"),
            json.replace("\"notes\": \"\",", ""),
            json.replace("\"expiryDate\": null", "\"expiryDate\": \"2023-02-29\""),
            json.replace("\"expiryDate\": null", "\"expiryDate\": \"\""),
            json.replace("\"category\": \"other\"", "\"category\": \"unknown\""),
            json.replace("\"status\": \"unused\"", "\"status\": \"unknown\""),
            json.replace("\"createdAt\": 10", "\"createdAt\": 30")
        ).forEach { assertRejected(it) }
        assertRejected(json.replace(Regex("[0-9a-f]{8}-[0-9a-f-]{27}"), "invalid-id"))
    }
    @Test fun rejectsDuplicateIdsAndDuplicateJsonFields() {
        val duplicate = record(id = "00000000-0000-4000-8000-000000000001")
        assertRejected(BackupCodec.encode(listOf(duplicate, duplicate.copy(name = "副本")), 50))
        assertRejected(BackupCodec.encode(listOf(duplicate), 50).replace("\"version\": 1", "\"version\": 2, \"version\": 1"))
    }
    @Test fun rejectsTruncationTrailingContentAndNonJsonExtensions() {
        val json = BackupCodec.encode(listOf(record()), 50)
        listOf(json.dropLast(2), json + " junk", json.replace("\"version\"", "version"),
            json.replace("\"version\"", "'version'"), json.replace("\"version\": 1", "/*comment*/\"version\": 1"),
            json.replace("\"version\": 1", "\"version\": 01"), json.dropLast(1) + ",}").forEach { assertRejected(it) }
    }
    @Test fun rejectsOversizedInputBeforeParsing() { assertRejected(" ".repeat(BackupCodec.MAX_BYTES + 1)) }
    @Test fun oldBackupsWithoutExpiryTimeStillRestoreWithTheDefault() {
        // 旧版备份没有 expiryTime 字段：有到期日的按缺省 23:59 补齐，没有到期日的仍为 null
        val withDate = record(id = "00000000-0000-4000-8000-000000000001").copy(expiryDate = "2026-12-10", expiryTime = VoucherRules.DEFAULT_EXPIRY_TIME)
        val noDate = record(id = "00000000-0000-4000-8000-000000000002")
        val json = BackupCodec.encode(listOf(withDate, noDate), 50)
            .replace("\"expiryTime\": \"23:59\",", "").replace("\"expiryTime\": null,", "")
        assertFalse("旧备份不应包含新字段", json.contains("expiryTime"))
        val decoded = BackupCodec.decode(json)
        assertEquals("23:59", decoded.single { it.id == withDate.id }.expiryTime)
        assertNull(decoded.single { it.id == noDate.id }.expiryTime)
    }
    @Test fun expiryTimeRoundTripsAndExplicitNullFallsBackToTheDefault() {
        val dated = record(id = "00000000-0000-4000-8000-000000000001").copy(expiryDate = "2026-12-10", expiryTime = "09:30")
        assertTrue(BackupCodec.encode(listOf(dated), 50).contains("\"expiryTime\": \"09:30\""))
        assertEquals(dated, BackupCodec.decode(BackupCodec.encode(listOf(dated), 50)).single())
        // 显式写了 null 时间但有到期日：读入时补齐缺省值，而不是把整条当作非法数据拒掉
        val explicitNull = BackupCodec.encode(listOf(dated), 50).replace("\"expiryTime\": \"09:30\"", "\"expiryTime\": null")
        assertEquals("23:59", BackupCodec.decode(explicitNull).single().expiryTime)
    }
    private fun assertRejected(text: String) {
        try { BackupCodec.decode(text); fail("invalid backup accepted: " + text.take(100)) }
        catch (_: IllegalArgumentException) { } catch (_: org.json.JSONException) { }
    }
}

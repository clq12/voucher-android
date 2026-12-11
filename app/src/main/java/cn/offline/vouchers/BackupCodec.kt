package cn.offline.vouchers

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.nio.charset.StandardCharsets
import java.util.HashSet
import android.util.JsonReader
import android.util.JsonToken
import java.io.StringReader

internal object BackupCodec {
    const val MAX_BYTES = 20 * 1024 * 1024
    const val MAX_RECORDS = 10_000
    private val fields = listOf("id", "name", "category", "amountCents", "expiryDate", "scope", "status", "notes", "createdAt", "updatedAt")
    /** 到期时间是可选字段：旧备份（v1，无此字段）读入时按缺省 23:59 补齐，新备份写出。 */
    private val optionalFields = listOf("expiryTime")
    fun encode(records: List<Voucher>, exportedAt: Long): String {
        require(records.size <= MAX_RECORDS && exportedAt >= 0)
        val root = JSONObject().put("format", "voucher-android-backup").put("version", 1).put("exportedAt", exportedAt)
        val array = JSONArray()
        records.forEach { v ->
            VoucherRules.validate(v)
            array.put(JSONObject().put("id", v.id).put("name", v.name).put("category", v.category)
                .put("amountCents", v.amountCents ?: JSONObject.NULL).put("expiryDate", v.expiryDate ?: JSONObject.NULL)
                .put("expiryTime", v.expiryTime ?: JSONObject.NULL)
                .put("scope", v.scope).put("status", v.status).put("notes", v.notes)
                .put("createdAt", v.createdAt).put("updatedAt", v.updatedAt))
        }
        return root.put("records", array).toString(2).also {
            require(it.toByteArray(StandardCharsets.UTF_8).size <= MAX_BYTES) { "备份内容超过20MiB，请减少记录内容后重试" }
        }
    }
    fun decode(text: String): List<Voucher> {
        require(text.toByteArray(StandardCharsets.UTF_8).size <= MAX_BYTES) { "备份文件超过20MiB限制" }
        try { validateJsonSyntax(text) } catch (e: Exception) { throw IllegalArgumentException("JSON 格式无效：" + e.message, e) }
        val tokener = JSONTokener(text)
        val value = tokener.nextValue()
        require(tokener.nextClean() == '\u0000') { "JSON 文件包含多余内容" }
        require(value is JSONObject) { "备份根节点须为对象" }
        val root = value as JSONObject
        listOf("format", "version", "exportedAt", "records").forEach { require(root.has(it)) { "备份缺少必需字段：$it" } }
        require(root.get("format") is String && root.getString("format") == "voucher-android-backup") { "文件格式不受支持" }
        require(exactLong(root.get("version"), "version") == 1L) { "备份版本不受支持" }
        require(exactLong(root.get("exportedAt"), "exportedAt") >= 0) { "导出时间无效" }
        val array = root.get("records")
        require(array is JSONArray && array.length() <= MAX_RECORDS) { "记录列表无效或超过10000条" }
        val seen = HashSet<String>()
        return (array as JSONArray).let { a ->
            (0 until a.length()).map { index ->
                val obj = a.get(index)
                require(obj is JSONObject) { "第${index + 1}条记录不是对象" }
                val row = obj as JSONObject
                fields.forEach { require(row.has(it)) { "第${index + 1}条记录缺少字段：$it" } }
                val id = requireString(row, "id")
                require(seen.add(id)) { "备份文件内存在重复记录标识" }
                val amountValue = row.get("amountCents")
                val amount = if (amountValue === JSONObject.NULL) null else exactLong(amountValue, "amountCents")
                val expiryValue = row.get("expiryDate")
                val expiry = if (expiryValue === JSONObject.NULL) null else requireString(row, "expiryDate")
                // 到期时间：旧备份没有这个字段，按到期日补缺省 23:59；新备份按原值读
                val expiryTimeValue = if (row.has("expiryTime")) row.get("expiryTime") else JSONObject.NULL
                val expiryTime = if (expiryTimeValue === JSONObject.NULL) null else requireString(row, "expiryTime")
                val v = Voucher(id, requireString(row,"name"), requireString(row,"category"), amount, expiry, expiryTime,
                    requireString(row,"scope"), requireString(row,"status"), requireString(row,"notes"),
                    exactLong(row.get("createdAt"),"createdAt"), exactLong(row.get("updatedAt"),"updatedAt"))
                val normalized = VoucherRules.parseExpiryTime(v.expiryTime, v.expiryDate != null)?.let { v.copy(expiryTime = it) } ?: v
                VoucherRules.validate(normalized)
                normalized
            }
        }
    }
    // Android's JSONObject accepts non-JSON extensions. Validate syntax and duplicate keys first.
    private fun validateJsonSyntax(text: String) {
        JsonReader(StringReader(text)).use { reader ->
            reader.isLenient = false
            fun consume(depth: Int) {
                require(depth <= 64) { "JSON 嵌套层数过多" }
                when (reader.peek()) {
                    JsonToken.BEGIN_OBJECT -> {
                        reader.beginObject()
                        val names = HashSet<String>()
                        while (reader.hasNext()) {
                            require(names.add(reader.nextName())) { "JSON 包含重复字段" }
                            consume(depth + 1)
                        }
                        reader.endObject()
                    }
                    JsonToken.BEGIN_ARRAY -> {
                        reader.beginArray()
                        while (reader.hasNext()) consume(depth + 1)
                        reader.endArray()
                    }
                    JsonToken.STRING, JsonToken.NUMBER -> reader.nextString()
                    JsonToken.BOOLEAN -> reader.nextBoolean()
                    JsonToken.NULL -> reader.nextNull()
                    else -> throw IllegalArgumentException("JSON 格式无效")
                }
            }
            consume(0)
            require(reader.peek() == JsonToken.END_DOCUMENT) { "JSON 文件包含多余内容" }
        }
    }
    private fun requireString(obj: JSONObject, key: String): String {
        val value = obj.get(key)
        require(value is String) { "$key 必须是文本" }
        return value as String
    }
    private fun exactLong(value: Any, field: String): Long {
        require(value is Byte || value is Short || value is Int || value is Long) { "$field 必须是整数" }
        return (value as Number).toLong()
    }
}

# 1.3.0 到期时间字段：交付和验证

日期：2026-12-11。本版本在设计稿新增「到期时间」字段后，同步 Android 工程的数据契约、存储、备份格式与界面；尚未在实体手机或模拟器安装运行。

## 文件与 APK 身份

- APK：`dist/voucher-records-1.3.0-debug.apk`
- 完整源码包：`dist/voucher-android-source-1.3.0.zip`（59 个归档条目）
- 校验值：`dist/voucher-android-1.3.0-checksums.txt`（两个文件的 SHA-256 与字节数以该文件为准，避免在包内重复记录自身哈希）
- 本机构建与验证证据：`verification/expiry-time-1.3.0/`

| 项目 | 值 |
|---|---|
| 大小 | 922,771 字节 |
| SHA-256 | `8874ED1A565F803525FAE4A6E9B39B4653FCEA575E6FE894936C075FEA8F106E` |
| 包名 | `cn.offline.vouchers` |
| 版本 | 1.3.0 (`versionCode` 4) |
| 系统版本 | minSdk 26 / targetSdk 35 / compileSdk 35 |
| 权限 | VIBRATE、POST_NOTIFICATIONS、SCHEDULE_EXACT_ALARM、RECEIVE_BOOT_COMPLETED、READ_CALENDAR、WRITE_CALENDAR（与 1.2.0 相同，未新增） |
| 签名 | Android Debug RSA-2048，APK v2；证书 SHA-256 `e07fb0c768fb9104837abb19b37f61d20d71b24189c9f5f7e5851b02f06c18ff` |

签名证书、包名与 1.2.0 / 1.1.0 debug 包逐项比对一致（见 `verification/expiry-time-1.3.0/upgrade-signature-comparison.txt`），版本号已递增，可作为个人测试的覆盖升级候选；未在手机上实际安装验证。请先导出 JSON 备份，不要为排除安装问题直接卸载旧版。

## 本次功能变化

1. **新增到期时间字段**：`expiryTime`，可空、严格 `HH:mm`（00–23 时、00–59 分），与 `expiryDate` 必须同时存在或同时为空。填写到期日时表单默认 `23:59`（`VoucherRules.DEFAULT_EXPIRY_TIME`），可手动修改；清除到期日会一并清除到期时间。
2. **数据结构**：`Voucher` 新增 `expiryTime`；`VoucherRules.validate` 校验配对关系与格式。
3. **SQLite 迁移**：schema 1 → 2 显式升级，新增 `expiry_time` 列，并对旧记录中已填写到期日的按缺省补 `23:59`、没有到期日的保持 `NULL`；不删除或重建表，不做 destructive fallback。新装库直接建含新列的 v2 表。
4. **备份契约**：导出的 JSON `version` 仍为 1，但每条记录新增 `expiryTime` 字段（可空）。读取时该字段缺失按旧备份处理：有到期日补缺省 `23:59`，无到期日为 `null`。双向兼容经两种方式核对：新 App 读旧备份由本轮单元测试覆盖；旧 App 读新备份则通过核对归档的 1.2.0 源码 `decode` 确认——它只 `require(row.has(it))` 检查必需字段存在、不拒绝额外字段（见 `.tools/delivery-source-1.2.0/.../BackupCodec.kt` 第 51 行），因此会正常解析并忽略 `expiryTime`。未用旧版可执行文件实测。
5. **界面**：新增/编辑表单在「到期日」后增加「到期时间 HH:mm（默认 23:59）」输入；详情页「到期日」后新增「到期时间」行。表单未保存判断（`dirty`）已纳入到期时间，旋转/Activity 重建会保留该输入。
6. 到期时间只作为「当天之内何时算到期」的说明，不改变到期日本身，不参与到期排序、提醒日计算或 `dueHint` 派生提示。

## 本机构建验证

在工程目录使用 JDK 17、Android SDK 35、Build Tools 35.0.0 和工程内 Gradle 缓存，实际执行：

```powershell
$env:JAVA_HOME = 'C:/Android/jdk-17'
$env:ANDROID_HOME = 'C:/Android/Sdk'
$env:GRADLE_USER_HOME = "$PWD/.gradle-user-home"
.\gradlew.bat --no-daemon --console=plain :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

三项任务均退出码 0，Gradle 输出 `BUILD SUCCESSFUL`。测试 XML 共 **76 项**，失败 0、错误 0、跳过 0：

| 测试类 | 数量 | 相对 1.2.0 |
|---|---|---|
| VoucherRulesTest | 10 | +3（到期时间缺省、格式拒绝、日期时间配对） |
| BackupCodecTest | 7 | +2（旧备份无该字段可恢复、显式 null 补缺省） |
| VoucherStoreTest | 8 | +1（v1 → v2 迁移保留数据并补缺省） |
| MainActivityLifecycleTest | 16 | — |
| MainReminderIntegrationTest | 7 | — |
| ReminderCalendarTest | 12 | — |
| ReminderSchedulingTest | 16 | — |

Lint 为 **0 errors、4 warnings**；警告与 1.2.0 完全一致（`ApplySharedPref`、`OldTargetApi`、两项 `SetTextI18n`），本轮未新增 Lint 问题，未使用 lint baseline 或忽略项。

同时核验：`aapt2 dump badging` 输出包名/`versionCode` 4/`versionName` 1.3.0 与权限列表符合预期；`apksigner verify --verbose --print-certs` 通过 APK v2 签名。完整 Gradle 日志、测试 XML、Lint 报告、APK 元数据与签名输出位于 `verification/expiry-time-1.3.0/`。

源码包收纳 59 个归档条目，已逐项核对包含关键源码、规格、交付说明、测试证据和 Gradle Wrapper，且不含构建输出、缓存、APK、`local.properties`、签名私钥或 `.gradle`；条目名统一为正斜杠，并用系统解压器试解压成功，另逐条校验了本地头 CRC 与解压后 CRC 一致。APK 与源码包的 SHA-256、文件大小见 `dist/voucher-android-1.3.0-checksums.txt`。

## 未验证边界

本轮只完成本机构建、Robolectric/单元测试和 APK 静态签名核验，没有连接、安装或操作用户手机。真实触控、大字体、小屏、键盘、旋转、通知、日历、系统文件选择器和 ColorOS 后台行为仍需按 `docs/VALIDATION.md` 的 M01–M13 在设备上验收；到期时间输入框的真实键盘输入与 `23:59` 默认值也在待验范围内。备份兼容只是单元测试层面的 JSON 解析验证，未用真实旧版导出文件实测。
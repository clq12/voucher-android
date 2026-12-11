# 1.1.0 通知与日历升级：最终交付和验证

日期：2026-12-09。适用于一加 Ace 5 / ColorOS 16 的使用说明见 [COLOROS16_GUIDE.md](COLOROS16_GUIDE.md)；该设备尚未实际安装验证。

## 文件

- APK：`dist/voucher-records-1.1.0-debug.apk`
- 完整源码包：`dist/voucher-android-source-1.1.0.zip`
- 最新测试、构建和 APK 身份证据：`verification/reminders-1.1.0/`

## APK 身份

| 项目 | 值 |
|---|---|
| 大小 | 919,155 字节 |
| SHA-256 | 5E68A8C27CF3B0BF4B5597310C3D49B710C18A2C157C0EA3E7BDAD0B0D86C52E |
| 包名 | `cn.offline.vouchers` |
| 版本 | 1.1.0 (`versionCode` 2) |
| 系统版本 | minSdk 26 / targetSdk 35 / compileSdk 35 |
| 权限 | 通知、可选精确闹钟、重启后重排及用户选择后读写日历 |
| 签名 | Android Debug RSA-2048，APK v2；证书 SHA-256 `e07fb0c768fb9104837abb19b37f61d20d71b24189c9f5f7e5851b02f06c18ff` |

新 APK 和先前 1.0.0 APK 均通过 `apksigner verify`；两者证书 SHA-256 一致，包名一致，版本号递增，因此签名身份与包信息允许作为覆盖升级包。未在手机上实际安装，设备侧升级结果仍待验收。debug 包供个人测试，不是商店发布版；请勿为排除安装问题而卸载旧版，卸载前先导出 JSON 备份。

## 本机构建验证

在工程目录使用 JDK 17、Android SDK 35 和工程内 Gradle 缓存，本轮实际运行：

```powershell
.\gradlew.bat --no-daemon --offline :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --console=plain
```

结果：三项任务全部通过，Gradle 输出 `BUILD SUCCESSFUL`；测试 XML 共 **68 项**、失败 0、错误 0、跳过 0：

- BackupCodecTest：5
- MainActivityLifecycleTest：15
- MainReminderIntegrationTest：7
- ReminderCalendarTest：12
- ReminderSchedulingTest：16
- VoucherRulesTest：6
- VoucherStoreTest：7

Lint：**0 errors、4 warnings**。警告是 `ApplySharedPref`、固定 targetSdk 35 对应的 `OldTargetApi`，以及 `MainActivity`/`ReminderSettingsActivity` 各一项 `SetTextI18n`。没有使用 lint baseline 或忽略检查；原 `ProtectedPermissions` 阻塞已通过针对这项权限的 manifest 局部 suppression 处理，Lint 本轮通过。完整 Gradle、Lint 和 APK 元数据报告在 `verification/reminders-1.1.0/`。

源码包只收纳工程源文件、文档、构建脚本和本轮验证记录；不包含 APK、构建输出、依赖缓存、签名私钥或用户数据。源码 ZIP 已检查 59 个归档文件条目，确认包含关键源码、规格、交付说明和测试证据，且未包含构建/缓存文件。APK 与源码包的 SHA-256、文件大小见 `dist/voucher-android-1.1.0-checksums.txt`。

## 功能与仍未验证事项

1.1.0 包含提前一天 09:00 的默认提醒、逐条配置、测试通知、系统通知设置入口及可选的系统日历同步。精确闹钟特殊权限是可选的；未授权会退回可能延迟的非精确提醒。ColorOS 的横幅、锁屏、声音、后台限制、系统日历实际兼容性、设备重启后的通知，以及手机上的覆盖安装均尚未真机/模拟器验收。单元测试、Lint 和 APK 签名检查不能替代这些设备测试；完整清单见 `VALIDATION.md` 中 M01–M13。

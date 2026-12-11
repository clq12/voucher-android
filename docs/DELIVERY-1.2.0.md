# 1.2.0 首页筛选与排序更新：交付和验证

日期：2026-12-09。本版本在 1.1.0 的离线记录、提醒和日历能力之上，同步最新首页交互；尚未在实体手机或模拟器安装运行。

## 文件与 APK 身份

- APK：`dist/voucher-records-1.2.0-debug.apk`
- 完整源码包：`dist/voucher-android-source-1.2.0.zip`
- 校验值：`dist/voucher-android-1.2.0-checksums.txt`
- 本机构建与验证证据：`verification/filters-1.2.0/`

| 项目 | 值 |
|---|---|
| 大小 | 921,519 字节 |
| SHA-256 | `7350A85653909AE8481901DF56847F6E3C98C2E4A82E3D3CFF3D9CB2355F4CCB` |
| 包名 | `cn.offline.vouchers` |
| 版本 | 1.2.0 (`versionCode` 3) |
| 系统版本 | minSdk 26 / targetSdk 35 / compileSdk 35 |
| 签名 | Android Debug RSA-2048，APK v2；证书 SHA-256 `e07fb0c768fb9104837abb19b37f61d20d71b24189c9f5f7e5851b02f06c18ff` |

签名证书与现有 1.1.0 debug 包一致，版本号已递增，可作为个人测试的覆盖升级候选；未在手机上实际安装验证。请先导出 JSON 备份，不要为排除安装问题直接卸载旧版。

## 本次功能变化

1. 首页状态入口改为“全部 / 未使用 / 已使用 / 已过期”，点击只刷新当前首页列表，不跳转到其他列表页。
2. 没有已保存筛选状态的首次首页默认只显示未使用优惠；显式选择的状态在 Activity 重建和进程丢失重建后恢复。
3. 默认排序改为到期日由近到远；同一到期日按金额从低到高，未知金额在后，再以更新时间和记录标识稳定排序。
4. “清空搜索与筛选”显式恢复为显示全部优惠；用户仍可在当前页重新选择任一状态。

## 本机构建验证

在工程目录使用 JDK 17、Android SDK 35 和工程内 Gradle 缓存，实际执行：

```powershell
.\gradlew.bat --no-daemon --console=plain :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

三项任务均退出码 0，Gradle 输出 `BUILD SUCCESSFUL`。测试 XML 共 **70 项**，失败 0、错误 0、跳过 0：

- BackupCodecTest：5
- MainActivityLifecycleTest：16
- MainReminderIntegrationTest：7
- ReminderCalendarTest：12
- ReminderSchedulingTest：16
- VoucherRulesTest：7
- VoucherStoreTest：7

新增测试覆盖：首页首次默认未使用、状态按钮仅在当前页过滤、状态筛选在 Activity 重建和进程丢失重建后保持，以及到期日优先且同日金额从低到高。Lint 为 **0 errors、4 warnings**；警告仍是 `ApplySharedPref`、`OldTargetApi` 和两项既有 `SetTextI18n`，本次改动未新增 Lint 问题。完整 Gradle 日志、测试 XML、Lint 报告、APK 元数据与签名输出位于 `verification/filters-1.2.0/`。

源码包只收纳工程源文件、文档、构建脚本和本轮验证记录；不包含 APK、构建输出、依赖缓存、签名私钥或用户数据。源码 ZIP 已检查 59 个归档文件条目，确认包含关键源码、规格、交付说明、测试证据和 Gradle Wrapper，且未包含构建/缓存文件。APK 与源码包的 SHA-256、文件大小见 `dist/voucher-android-1.2.0-checksums.txt`。

## 未验证边界

本轮只完成本机构建、Robolectric/单元测试和 APK 静态签名核验，没有连接、安装或操作用户手机。真实触控、大字体、小屏、键盘、旋转、通知、日历、系统文件选择器和 ColorOS 后台行为仍需按 `docs/VALIDATION.md` 的 M01–M13 在设备上验收。

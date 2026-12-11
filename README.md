# 优惠记录（Android 离线版）

1.3.0 新增「到期时间」字段：填写到期日时默认当天 23:59，可改成当天任意时刻，清除到期日会一并清除时间。它同步了 1.2.0 的首页交互——默认只显示未使用优惠，状态筛选只在当前页面完成；默认按到期日由近到远排序，同一到期日按金额从低到高排序——并保留 1.1.0 的可选到期通知和系统日历同步。数据库结构从 1 版升到 2 版（显式迁移，旧记录自动补默认时间，不丢数据）；JSON 备份保持 version 1 并新增可选 `expiryTime`，新旧版本互相都能读。详见 [1.3.0 交付与验证说明](docs/DELIVERY-1.3.0.md)、[ColorOS 16 使用指引](docs/COLOROS16_GUIDE.md)、[升级规格](docs/REMINDERS_SPEC.md) 和 [1.2.0 交付与验证说明](docs/DELIVERY-1.2.0.md)。

独立原生 Android 应用，支持 Android 8.0 及以上；记录保存在本机私有 SQLite 中，无账号或 App 云同步，不申请网络或广泛存储权限。通知和日历功能需由你在手机上主动授权；日历仅维护本 App 创建的事件。卸载会删除本地数据库和提醒设置，请先导出重要记录。

## 安装

最终可安装文件：`dist/voucher-records-1.3.0-debug.apk`；完整源码包：`dist/voucher-android-source-1.3.0.zip`（只含工程源文件、文档、构建脚本和本轮验证记录，不含 APK、构建输出、依赖缓存、签名私钥或用户数据）。这是在 1.2.0 上新增到期时间字段的个人 debug 包；先导出 JSON 备份，然后可尝试直接覆盖安装，包名和证书与 1.2.0 / 1.1.0 一致。ColorOS 16 手机上提醒横幅、后台送达与日历行为仍未实机验证。安装说明、版本信息、验证证据及限制见 [1.3.0 交付与验证说明](docs/DELIVERY-1.3.0.md)。本项目不会连接或操作你的手机。

这是已签名的个人测试 debug 包，包名 `cn.offline.vouchers`，版本 `1.3.0`（`versionCode` 4），minSdk26 / targetSdk35。不是商店发布或正式 release 签名。新版已与现有 1.2.0 APK 核对签名证书一致；建议先导出 JSON 备份，再尝试覆盖安装。工程不分发任何签名私钥；在另一台电脑重建通常会使用不同的本机 debug 签名，可能无法覆盖安装。若遇到签名冲突，不要在没有备份时直接卸载。

## 构建（Windows PowerShell）

准备 JDK17、Android SDK35 及 Build Tools35.0.0，在本目录执行下列命令；路径按自己的安装位置修改，环境设置只影响当前终端：

```powershell
$env:JAVA_HOME = 'C:/路径/jdk-17'
$env:ANDROID_HOME = 'C:/路径/Android/Sdk'
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
$env:GRADLE_USER_HOME = "$PWD/.gradle-user-home"
$env:PATH = "$env:JAVA_HOME/bin;$env:PATH"
.\gradlew.bat --version
.\gradlew.bat --no-daemon :app:testDebugUnitTest
.\gradlew.bat --no-daemon :app:lintDebug
.\gradlew.bat --no-daemon :app:assembleDebug
```

工具链固定为 Gradle8.9（Wrapper 内设置官方 SHA256）、AGP8.7.2、Kotlin2.1.10、Java17。首次构建需要联网下载 Gradle 和 Maven 依赖，应用运行不需要联网。原始 APK 生成于 `app/build/outputs/apk/debug/app-debug.apk`；测试 HTML 报告在 `app/build/reports/tests/testDebugUnitTest/index.html`，lint 报告在 `app/build/reports/lint-results-debug.html`。

若首次下载遇到限速，先检查日志，不要把长时间下载当成测试已通过。当前工作区为恢复构建保留了 `.tools/verified-maven` 中与官方校验一致的 `nativeruntime-dist-compat:1.0.16`，设置文件只在这个目录存在时使用它，干净工程直接使用 Google/Maven Central。Robolectric 的运行时 SDK 下载保存在工程内 `.tools/robolectric-m2`。这些缓存和构建日志均不是应用运行依赖，也不包含在可移植源码包中。恢复下载的精确来源和官方校验记录见 `tools/test-diagnostics/FINISHER.md`。

## 日常使用

首页默认只显示未使用优惠；点击“全部 / 未使用 / 已使用 / 已过期”只在当前页面筛选，不会跳转到其他列表。首页可新增、搜索和组合筛选五类优惠：微信立减金、支付宝立减金、美团团购券、抖音团购券、其他自用。搜索名称、适用范围和备注，分类、手动状态与到期筛选同时生效；默认按到期日由近到远排序，同一到期日按金额从低到高排序，也支持最近更新、金额高到低排序，并提供清空搜索与筛选入口。详情可编辑和切换三状态；状态更改后可在详情撤销，后续编辑过的记录不会被旧撤销覆盖。

金额精确到分，空白表示未填写，`0` 表示已登记零元。到期日是日历日期；昨天、今天及未来7天的提示只显示提醒，不会改变用户手动设置的未使用/已使用/已过期状态。填写到期日时到期时间默认当天 23:59，可改成当天任意时刻，仅说明“当天之内何时算到期”，不改变到期日本身、不参与排序与提醒日计算。表单返回时确认放弃未保存改动，校验或写入失败会保留输入；旋转及系统保存状态后的 Activity 重建保留草稿，草稿不进入正式列表和备份。不承诺强行停止或卸载后恢复未保存草稿。

## 备份与恢复

首页“导出”通过系统文件选择器生成完整 JSON v1；保存到自己可找到的位置，确认导出成功后再卸载。备份是可读明文，请自行保管。导出失败时目标文件可能不完整，应重新导出；本地数据库不受影响。应用关闭 Android 自动备份，主要依靠你显式导出的文件保留数据。备份的 `version` 保持 1；1.3.0 起每条记录多一个可选的 `expiryTime` 字段，1.2.0 及更早版本导出、没有该字段的文件照样可以恢复（有到期日时按默认 23:59 补上），1.2.0 的应用读 1.3.0 的备份也能解析其余字段。

“恢复”选择本 App 的 JSON 备份，文件上限20MiB、最多10000条。先完整校验并预览总数、新增、相同重复及同标识冲突数量，取消预览不写入数据库。确认后固定采用“合并并保留本地”：新 id 新增；同 id 同内容跳过；同 id 内容冲突保留本机版本，不按时间较新自动覆盖。同内容但不同 id 视为不同记录。空备份不会清空数据，同一文件再次恢复不会重复新增。

恢复在单一 SQLite 事务中执行，中途失败整批回滚；预览后本地记录变化会要求重新预览。无效 JSON、未知版本、缺字段、非法金额/日期、重复标识等拒绝整批。首次版本不兼容旧插件或其他应用格式，没有旧数据迁移。系统文件提供者可能自行提供云盘位置；请按自己的需要选择，本应用没有云同步。

## 验证边界

最新升级包的构建、测试、Lint、APK 元数据及签名证据见[1.3.0 交付说明](docs/DELIVERY-1.3.0.md)和 `verification/expiry-time-1.3.0/`；首页筛选与排序那一轮的记录见 `verification/filters-1.2.0/`。本轮本机构建通过 76 项测试、Lint 0 错误（4 项警告）和 assembleDebug；尚未在实体手机或模拟器安装运行。一加 Ace 5 / ColorOS 16 上的真实通知、日历、系统文件选择器、触控、键盘、小屏/大字、旋转和系统后台行为仍待设备验收，详见 `docs/VALIDATION.md` 的 M01–M13。

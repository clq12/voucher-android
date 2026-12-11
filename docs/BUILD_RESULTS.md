# 实现阶段构建与测试结果

2026-12-08，在现有工程上接续修复，未重建工程。工具链 Java17.0.20.1 / Gradle8.9 / AGP8.7.2 / Kotlin2.1.10 / compile及targetSDK35 / minSDK26。仅当前进程配置环境。

## 必需门禁

| 命令（工程根目录） | 实际结果 | 证据 |
| --- | --- | --- |
| `.\gradlew.bat --no-daemon :app:testDebugUnitTest` | exit0，17秒；18项，0失败/0错误 | `verification/final-test.log`；BackupCodecTest5项、VoucherRulesTest6项、VoucherStoreTest7项 |
| `.\gradlew.bat --no-daemon :app:lintDebug` | exit0，22秒；0错误、2警告 | `verification/final-lint.log`、`verification/lint-results-debug.txt` |
| `.\gradlew.bat --no-daemon :app:assembleDebug` | exit0，9秒 | `verification/final-assemble.log` |

最终 test job `pwsh-89b948d6b14549a0`；lint/assemble job `pwsh-9950dd5cc9e24811`（该顺序job中初次test因新增测试局部函数排版编译失败，已修正并用前述job完整重跑exit0；lint、assemble各自exit0）。没有忽略失败、没有禁用测试或新增lint baseline。

剩余两个 lint 警告已审阅：OldTargetApi 是按已通过规格固定 target35，相比当前最新SDK的提示；SetTextI18n 指向固定 Locale.ROOT 的 YYYY-MM-DD 日期格式，这是数据契约输入格式，首版中文界面暂不做多语言资源整理。没有崩溃/API兼容/权限 lint 错误。已修复API26不支持的浅色导航栏属性（移至values-v27）和布局方向常量。编译仍提示兼容API26使用的旧Insets/返回接口deprecated，不影响当前门禁；设备行为待实测。

## 运行到的测试边界

- 精确金额、null与0、越界及非法格式、严格闰日、日期昨天/今天/+1/+7/+8、状态保持人工、组合AND、普通子串搜索含百分号/下划线及大小写、稳定排序/null置后。
- Android实际JSONObject与严格JsonReader校验：null/0往返、未知格式/版本、非整数及字符串伪整数、负金额、缺字段、非法枚举/日期/UUID/时间、重复id/重复字段、注释/单引号/无引号/前导零/多余逗号等非JSON、截断、尾随内容、20MiB上限。
- 显式 Robolectric SQLiteMode.NATIVE，使用真实SQLite事务：已有数据与中途新增均在注入失败后回滚，重新打开仍保持；预览/取消零写入，冲突保留本地，二次导入无新增，空导入不清库，旧预览拒绝，状态及撤销版本校验，失败更新保护null/0及createdAt，损坏库原字节保留，新schema拒绝且记录仍在。

## APK 核验

- 交付：`dist/voucher-records-1.0.0-debug.apk`，918010字节。
- SHA256：`825026f28502d5d40e88e900a5cb258894b3b499721227590a93dd8d80c640fa`。
- 包名 `cn.offline.vouchers`，版本1.0.0(1)，min26 / target35；有独立启动入口与图标。
- `aapt dump permissions` 仅输出包名，没有 uses-permission。
- `apksigner verify --verbose --print-certs` exit0，APK v2签名通过，Android Debug RSA2048签名。证书SHA256 `e07fb0c768fb9104837abb19b37f61d20d71b24189c9f5f7e5851b02f06c18ff`。
- 原始输出见 `verification/apk-badging.txt`、`verification/apk-signature.txt`、`verification/apk-permissions.txt`。源码包不包含签名私钥、Gradle/Maven缓存、local.properties或构建目录。

## 手机验证边界

未连接、安装或操作用户手机，也未在模拟器安装。本表是实现阶段边界，不能视作独立复核通过；由后续成员独立验证。

| 验证项 | 状态 | 已有证据与未验证部分 |
| --- | --- | --- |
| M01 | 未验证 | 规则及SQLite往返已测，真实首启与设备重启未测 |
| M02 | 未验证 | 金额/日期校验已测，真实字段交互未测 |
| M03 | 未验证 | AND/搜索/排序单测通过，真实控件未测 |
| M04 | 未验证 | 到期边界与SQLite状态撤销已测，跨日设备显示未测 |
| M05 | 未验证 | 实现SavedInstanceState草稿与版本恢复，旋转/Activity重建未人工测 |
| M06 | 未验证 | 源码有隐藏提示及清空筛选入口，触控未测 |
| M07 | 未验证 | 编解码及预览零写入已测，系统文件选择器未测 |
| M08 | 未验证 | SQLite合并/冲突/重复已测，实际文件流未测 |
| M09 | 未验证 | 非法JSON和真实SQLite失败原子性已测，手机磁盘故障未测 |
| M10 | 未验证 | 原生SQLite损坏保护及写入失败已测，UI读取失败态未人工测 |
| M11 | 未验证 | 流close/flush在成功反馈前执行，文件提供者失败未实测 |
| M12 | 未验证 | 单列可滚动/adjustResize/Insets已实现，实际小屏大字键盘安全区未测 |
| M13 | 未验证 | APK无权限、关闭自动备份及无云代码静态核对，设备断网完整流程未测 |

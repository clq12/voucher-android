# 独立验证记录

2026-12-08，release-verifier，任务 t3 / attempt 98f7d244-471b-49f6-8d9c-733b8408fcf9。接续现有工程，只人工新增本文件；没有修改实现、测试或构建配置，没有清理或重新下载依赖缓存。

## 结论

独立构建与数据安全验证通过，可进入独立 review 门禁。18 项测试全部通过；lint 为 0 错误、2 警告；debug APK 构建、元数据和签名核验通过。没有发现阻止后续 review 的实现缺陷。本结论不是手机人工验收，也不是最终交付集成批准；M01–M13 均尚未在真实设备或模拟器运行。

现有 dist 候选与此次重建 APK 的文件哈希不同，但逐条对比全部 15 个 ZIP 条目的解压后 SHA256 完全一致（包括三个 DEX、Manifest、资源、Kotlin 内建数据）；条目压缩长度也一致，顺序和容器开销有差异。两个 APK 均通过相同证书的 v2 签名检查。未将差异归因于功能或源码变化；最终统一哪一个包及其哈希由 review 后的 integration 处理。本任务没有覆盖 dist 文件。

## 独立执行与证据

已先阅读 SPEC.md、VALIDATION.md、BUILD_RESULTS.md、README.md、所有 Gradle 配置、Wrapper 配置、Manifest、数据抽取规则、主题资源及全部四个 Kotlin 实现文件和三个测试文件。开发者结果仅作为待复核材料，以下结果来自本次实际执行。

工程根目录仅为当前 PowerShell 进程设置：JAVA_HOME=C:/Android/jdk-17，ANDROID_HOME 与 ANDROID_SDK_ROOT=C:/Android/Sdk，GRADLE_USER_HOME=工程/.gradle-user-home，PATH 前置 Java bin。保留 .tools/robolectric-m2 与 verified-maven 缓存。

后台 job：pwsh-cc99d06fc84d4260；已完整收集，最终状态 completed，真实整体 exit code 0。每条 Gradle 命令后立即读取 LASTEXITCODE，输出 INDEPENDENT_*_EXIT 标记。使用 --rerun-tasks 让相关任务重新执行。

| 实际命令 | 真实退出码 | 结果 |
| --- | --- | --- |
| ./gradlew.bat --no-daemon --version | 0 | Gradle8.9；Launcher JVM17.0.20.1，Daemon JVM C:/Android/jdk-17 |
| ./gradlew.bat --no-daemon :app:testDebugUnitTest --rerun-tasks | 0 | BUILD SUCCESSFUL in 25s，26 actionable tasks 全部 executed；18 tests，0 skipped/0 failures/0 errors |
| ./gradlew.bat --no-daemon :app:lintDebug --rerun-tasks | 0 | BUILD SUCCESSFUL in 31s，26 actionable tasks 全部 executed；0 errors, 2 warnings |
| ./gradlew.bat --no-daemon :app:assembleDebug --rerun-tasks | 0 | BUILD SUCCESSFUL in 18s，33 actionable tasks 全部 executed |

新生成的报告：app/build/test-results/testDebugUnitTest/TEST-cn.offline.vouchers.BackupCodecTest.xml（5项）、VoucherRulesTest.xml（6项）、VoucherStoreTest.xml（7项），测试时间戳为 2026-12-08T11:46:15 至 11:46:18；HTML 测试报告在 app/build/reports/tests/testDebugUnitTest/index.html。lint 已阅读 app/build/reports/lint-results-debug.txt，HTML 同目录。

Gradle --version 中 Kotlin1.9.23 是 Gradle 自带脚本 Kotlin；项目 Android 插件固定 Kotlin2.1.10、AGP8.7.2，Java/Kotlin JVM target17，compile/target35、min26、Build Tools35.0.0，配置与基线一致。

Lint 两项警告已逐项审阅：

- OldTargetApi：target35 按已通过规格固定；当前 lint 推荐更高目标版本，不构成本次 API35 基线错误。
- SetTextI18n：MainActivity 日期选择后使用 Locale.ROOT 格式化固定 YYYY-MM-DD，符合备份/日期输入契约；多语言资源整理不在本次需求内。

编译还报告旧 Insets 访问器和 onBackPressed 接口 deprecated。未出现编译、API兼容或权限 lint 错误；真实 API26/API35 的键盘、返回与手势行为仍待设备验证。

## 数据安全与测试审阅

| 关注点 | 本次实际证据 | 边界/不足 |
| --- | --- | --- |
| SQLite 恢复原子性与重开 | VoucherStoreTest 明确 @SQLiteMode(SQLiteMode.Mode.NATIVE)，failedMidImportRollsBackEveryInsertAndPreservesLocalData 在首条新增成功后、第二条前注入异常；断言仅原记录保留，close 后新建 Store 再读仍一致 | 使用原生 SQLite 的 JVM/Robolectric 事务；不是手机磁盘耗尽或进程中断测试 |
| 读取失败保护 | corruptExistingDatabaseIsNotDeletedOrReplacedByEmptyData 将库替换成损坏字节，all 抛 SQLiteException 且原字节完全保留；newerSchemaIsRejectedWithoutDestructiveFallback 验证新版本拒绝后原记录仍可只读查询 | UI 读取错误态、按钮限制、真实 I/O/权限故障只做静态审阅，没有 Activity 测试 |
| 金额空值与精度 | amountIsExactAndDistinguishesNullFromZero 测空白/null、0、12.3/12.34、上限、非法格式和越界；BackupCodec 测 null/0 JSON 往返；Store 测失败更新保留 null，成功更新为0 | BigInteger 转整数分、SQLite INTEGER、Long；无 Float/Double 金额运算；真机输入法未测 |
| 日期与状态 | 两个日期测试覆盖闰年/非法日、昨天/今天/+1/+7/+8，unused 参与提示/到期筛选，used/expired 不被日期自动改写 | 设备时区变化、午夜与前后台 UI 刷新只静态审阅；固定 LocalDate 参数不等于手机跨日验收 |
| 搜索/筛选/排序 | AND 组合、名称/范围/备注、不区分大小写、百分号/下划线普通子串、稳定 id 次序、空金额/空日期最后通过 | 真正控件交互、清空筛选和可见性提示未测 |
| 非法备份整批拒绝 | 5 项 BackupCodecTest 覆盖错误格式/版本、1.0和字符串伪整数、负金额、缺字段、非法枚举/UUID/日期/时间关系、重复id/字段、截断/尾随内容/非JSON扩展、20MiB超限 | 10000条数量上限、64层嵌套、非法 UTF8 文件流只有实现检查，没有专门执行的测试；未把这些写为已动态验证 |
| 预览/取消/合并 | previewAndCancelDoNotWriteAndMergeKeepsLocalConflicts 验证预览不写库、新增/相同/冲突统计、保留本地、二次导入零新增、空导入不清库；rejectsPreviewAfterLocalDataChanges 拒绝旧快照 | 同内容不同id按新记录处理来自代码策略；系统对话框取消和实际 URI 流未运行 |
| 状态/撤销/更新冲突 | statusAndUndoPersistAndRejectSubsequentEdits、failedAndStaleUpdatesKeepOriginalNullValuesAndCreationTime 验证状态持久化、撤销及旧版本拒绝、createdAt保护与失败不变 | 撤销测试在同 Store 内读回，未单独覆盖撤销后重开；界面撤销没有定时关闭测试 |

静态复核：VoucherStore 所有正式写入包在 beginTransaction / setTransactionSuccessful / finally endTransaction 中；恢复在同一事务中先读并比较完整预览快照，按 id 合并并跳过本地冲突；同步 Store 方法与 Activity 单线程 executor 串行化 I/O。参数化 id/版本条件防止旧编辑和旧撤销覆盖。损坏处理器不执行默认删库，升降版本拒绝，不做 destructive fallback。

MainActivity 区分 loading、真正空库、筛选无结果、读取失败；dataReady 在读取失败时拒绝保存/导出/恢复，失败显示说明并允许重试。表单校验/写入失败保留输入，保存成功在数据库提交后处理。导出先完整 encode 一致快照，OutputStream 的 write/flush/use-close 完成后才反馈成功；恢复先有限读取、严格 UTF8/JSON 校验和预览，确认后提交。close/flush 故障与系统文件提供者行为仍无运行证据。

## APK 与源码包核验

使用 C:/Android/Sdk/build-tools/35.0.0/aapt.exe 与 apksigner.bat，当前进程 Java17。aapt dump badging、dump permissions、dump xmltree AndroidManifest.xml 均 exit0；两个 APK 的 apksigner verify --verbose --print-certs 均 exit0。

| 包 | 大小 | SHA256 |
| --- | --- | --- |
| 现有 dist/voucher-records-1.0.0-debug.apk | 918010字节 | 825026f28502d5d40e88e900a5cb258894b3b499721227590a93dd8d80c640fa |
| 本次重建 app/build/outputs/apk/debug/app-debug.apk | 867815字节 | 1b3e0682f09a259fc7b59eaf9bd5cfc2122c4edb08277f753e513cee1f50726e |

- 包名 cn.offline.vouchers；versionName1.0.0 / versionCode1；minSdk26 / targetSdk35；独立 MAIN/LAUNCHER 入口 cn.offline.vouchers.MainActivity，应用标签“优惠记录”。
- dump permissions 只有 package 行，无 uses-permission；源码无 INTERNET、账号或广泛存储请求，无 WebView/宿主入口或云同步依赖。
- 编译 Manifest 的 allowBackup=false、fullBackupContent=false；dataExtractionRules 指向排除 cloud-backup 与 device-transfer 根域的规则。声明系统文件选择器，不依赖宿主或网络服务。
- APK v2=true，1名签名者，Android Debug RSA2048。证书 SHA256 e07fb0c768fb9104837abb19b37f61d20d71b24189c9f5f7e5851b02f06c18ff。v1/v3/v4=false，与min26的v2签名范围一致；这证明签名验证，不证明已在设备安装。
- 源码包 dist/voucher-android-source-1.0.0.zip，91610字节、47条目。逐项列举并规范化 Windows 反斜杠后核对，不含 build/dist/.gradle/.gradle-user-home/.tools/.git、local.properties 或 keystore/jks/p12/pfx/pem/key。20个实际实现/测试/Wrapper/构建文件与当前工作树逐文件 SHA256 相同；含 Wrapper JAR，缓存和私钥未分发。
- 当前源码包尚不含本次新增的独立验证文档；integration 应在 review 后统一最终包、最终哈希和最新文档，再重打源码包。

辅助诊断有两次 PowerShell foreach 直接接管道的解析失败（exit1），修正为收集数组后管道后执行成功；没有文件写入或 APK 变化，也没有隐瞒或代替三门禁结果。

## 设备与手机验证边界

只检查了现有进程与本机模拟器文件：emulator/qemu 运行进程0，C:/Users/Administrator/.android/avd 下 ini 配置0，C:/Android/Sdk/emulator/emulator.exe 不存在。没有已知可用的获授权非用户测试设备。未调用 adb 连接、枚举、安装或操作用户手机，未启动模拟器，未启动替代网页服务。

| 项目 | 手机状态 | 本次可确认的部分与剩余验证 |
| --- | --- | --- |
| M01 首启、五类、金额、重开 | 未验证 | 金额规则、SQLite回滚后重开已测；真实首启、设备重启和五类输入未测 |
| M02 编辑与非法输入 | 未验证 | 金额/日期及失败更新保护已测；字段错误显示与草稿保留交互未测 |
| M03 搜索筛选排序 | 未验证 | 普通子串/AND/null最后/稳定排序测试通过；控件操作和空态显示未测 |
| M04 到期、三状态、撤销 | 未验证 | 日期边界、状态写入/撤销版本冲突已测；设备跨日与触控未测 |
| M05 草稿退出/旋转/后台/重建 | 未验证 | 静态看到放弃确认、Bundle保存输入及原记录版本；实际 Activity 重建、系统返回与草稿恢复未测 |
| M06 筛选下隐藏/清空入口 | 未验证 | 静态看到保存/状态隐藏提示及清空筛选入口；实际提示与操作未测 |
| M07 导出/恢复选择器/取消 | 未验证 | 编解码、预览零写入已测；系统选择器、真实URI流和取消未测 |
| M08 重复/冲突合并 | 未验证 | 原生SQLite合并与二次导入测试通过；真实文件恢复流程未测 |
| M09 损坏备份/中途失败 | 未验证 | 严格解析与注入中途异常整批SQLite回滚已测；手机磁盘故障未测 |
| M10 数据库加载/写入失败 | 未验证 | 损坏库字节保留、schema拒绝、失败更新已测；UI错误态和真实不可写未测 |
| M11 提供者取消/不可写/close失败 | 未验证 | 静态确认成功提示在flush/close之后、失败告知文件可能不完整；故障提供者未测 |
| M12 小屏/大字/键盘/API35安全区 | 未验证 | 静态看到ScrollView、48dp按钮、adjustResize与Insets；真实布局可达性、遮挡和系统手势未测 |
| M13 离线完整流程/权限/自动备份 | 未验证 | APK无权限、Manifest关闭自动备份、无云/宿主代码已核对；设备断网运行未测 |

没有将规则单测或静态审阅替代上述手机状态。交付允许按规格在无设备时说明限制，但应保留手机清单供用户自行验证。

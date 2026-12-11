# 二轮独立复核与最新修复验证

2026-12-08，reviewer；t9 attempt 0e1f71b5-9317-458e-93cf-1dc029e06850。结论：pass，R1/R2/R3已解决，本轮未发现阻碍交付的未解决缺陷。复核者未实现本轮产品修复，只新增本文件并实际独立重跑门禁；旧REVIEW.md保留为第一轮历史，不覆盖其结论。可进入integration统一最终包，不能直接把旧dist当修复版本交付。

## 当前复核字节身份

| 文件 | SHA256 |
| --- | --- |
| docs/SPEC.md | 71fdba3531a605493c0182297f9a96d8598249f0b5805f23780cce1dd0eb0eb7 |
| docs/VALIDATION.md | 1fd0f56ac962e20676b42561da3da91b6345a8cf500583633c67e73468510836 |
| app/src/main/java/cn/offline/vouchers/MainActivity.kt | f544a495c2687adab5b20ce6778a7ff9efd53e77ded5c30a66a23d32f24b1455 |
| app/src/test/java/cn/offline/vouchers/MainActivityLifecycleTest.kt | 34129206443acd98f827e05f060bafa5f61d5e2d742f6d01e6ec297bf2e8bfe3 |
| app/src/main/java/cn/offline/vouchers/VoucherStore.kt | 838cf4b1f842df73f0257b311d74960e57d801ff71ee8cd2965c72e02696ed53 |
| app/src/main/java/cn/offline/vouchers/BackupCodec.kt | 11de6a3ecda18a38bcde0eabcd2c1c1777ca3030d09851354aa98bfa0dfaee2e |
| app/src/main/java/cn/offline/vouchers/Voucher.kt | 26ce539281dd6a3a88e0c93fd9f26d506f76a49302676bc54b8a7059c81b74cd |
| 本轮独立重建 app/build/outputs/apk/debug/app-debug.apk | cc7e360ebf84fa21c6352cd86d834b28760d5ae6ea12f1f8eaba2db44974bb5b |

SPEC/VALIDATION身份与首轮复核相同，当前需求仍符合t1。三数据层文件与首轮完全相同，原有事务/冲突/损坏保护结论已再次审阅；本次新的独立执行覆盖最新MainActivity，不将旧t3对旧字节的通过结论套用到新修复。

## R1–R3 逐项关闭依据

| 发现 | 代码路径复核 | 本轮实际重跑的回归证据 | 结论 |
| --- | --- | --- | --- |
| R1 SAF重建首载结果丢失 | MainActivity:93–108先保留请求身份/授权；VoucherSession:187–218、271–315保存activeCode/pending，data未就绪不消费；load后drain；已交付或取消的requestCode重放不重复 | 生命周期测试112–149、214–231：延迟初载、process-style SavedState重建、RESULT_OK重复、取消、加载失败重试、流失败显式重试 | resolved |
| R2旧Activity回调/结果丢失 | MainActivity:37、42–54会话独立于Activity并detach观察者；Session仅持application operations/主线程可替换observer；任务不持旧窗口、不在destroy关闭executor；routeVersion阻止旧草稿覆盖提交路由；预览为页面状态 | 测试150–175、207–241：延迟保存/失败草稿/状态/撤销/读恢复/合并中销毁旧实例，再排空任务和主队列；新实例显示结果/预览；无重复写、无旧窗口与关闭executor异常 | resolved |
| R3提交后刷新失败误报 | Session:227–269单独runCatching(transaction)与runCatching(all)；提交成功先保留committed路由/真实notice；刷新失败设置loadError，只显示读取重试页:61–77；load只重读 | 测试176–205覆盖insert/update/setStatus/undo/commitImport真实成功后注入all失败：库实际已变、提示承认提交、无写按钮、重试不增加writes；事务自身失败仍保留草稿/恢复预览及原数据 | resolved |

已完整逐行阅读317行MainActivity/Session与248行新测试。新测试不只是调用helper：Robolectric实际建立/暂停/保存状态/销毁/重建MainActivity，点击真实Button，经reflection调用实际protected onActivityResult；ControlledExecutor延迟真实操作；Faults包装LocalVoucherOperations，实际ContentResolver文件流与SQLiteMode.NATIVE，事务后故障在真实写入返回后注入。恢复中途失败在真实首条插入之后注入，检查全事务回滚。

process-style测试用保存Bundle和丢弃session模拟进程重建，不等于真实系统杀进程；URI为测试文件，未验证真实系统DocumentsProvider授权。该边界不削弱本轮对旧Activity持有/错误提交语义的受控回归证据，也不得外推为手机SAF通过。

## 规格其余覆盖复核

- 五分类、全字段、新增编辑/详情、普通子串搜索、AND组合分类/状态/到期筛选、稳定排序/null最后仍保留；首页读取中/空库/无结果/读失败有独立路径。
- 金额仍以BigInteger精确解析为Long整数分，null与0分开；日期严格LocalDate，不把日历日期变UTC；状态不被日期改写。前台恢复渲染与60秒跨日刷新保留。
- UI草稿在pause/save时记录输入、稳定新增id及原编辑版本；路由版本避免已提交后旧表单覆盖；状态撤销仍通过updatedAt校验阻止覆盖后续修改。未承诺强停后未保存草稿恢复。
- 所有SQLite正式写事务仍有finally结束，版本升降拒绝、损坏错误处理不删库；readAll验证字段；恢复比较完整预览快照，新增/相同/冲突保留本地及整批失败回滚不变。
- 严格JSON/UTF8、整数类型、必需字段、重复id/字段拒绝、版本/日期/范围校验、20MiB/10000条及深度限制仍在；先预览、取消不写；导出flush/use-close成功后才反馈。
- Java17/Gradle8.9/AGP8.7.2/Kotlin2.1.10/min26/compile及target35不变；原生独立离线，无账号、平台自动读取、云同步、旧数据迁移或宿主依赖。

## 本轮独立实际命令

环境仅当前PowerShell：JAVA_HOME=C:/Android/jdk-17，ANDROID_HOME/ANDROID_SDK_ROOT=C:/Android/Sdk，GRADLE_USER_HOME=工程/.gradle-user-home，PATH前置JDKbin。未清缓存、未禁用测试或lint、未修改产品/测试/build配置。

| 实际命令 | 结果 | 证据 |
| --- | --- | --- |
| ./gradlew.bat --no-daemon :app:testDebugUnitTest --rerun-tasks | exit0，30s，26tasks全部executed | job pwsh-3386b42df3e347ab completed已收集 |
| ./gradlew.bat --no-daemon :app:lintDebug --rerun-tasks | exit0，32s，26tasks全部executed | job pwsh-cd55fc82cd564dae，REVIEW_LINT_EXIT=0 |
| ./gradlew.bat --no-daemon :app:assembleDebug --rerun-tasks | exit0，19s，33tasks全部executed | 同job，REVIEW_ASSEMBLE_EXIT=0，整体completed exit0 |
| apksigner verify --verbose --print-certs 最新重建APK | exit0 | v2=true，Debug RSA2048单签名 |
| aapt dump permissions / badging / xmltree Manifest | exit0 | 包名/SDK/无权限/备份禁用核对 |
| Get-FileHash与读取当前XML/lint | exit0 | 当前字节身份及33项结果见本文件 |

测试XML实际读取：BackupCodecTest5、MainActivityLifecycleTest15、VoucherRulesTest6、VoucherStoreTest7，共33项，0failure/0error/0skipped；本轮时间戳2026-12-08T12:48:49–12:48:59。报告位于app/build/test-results/testDebugUnitTest/；不以修复者旧报告替代此次结果。

最新lint报告0 errors,2 warnings，逐项重读：OldTargetApi是已固定target35提示；SetTextI18n是Locale.ROOT的YYYY-MM-DD格式。没有新lint错误、没有baseline或排除。编译仍有旧Insets/onBackPressed deprecated警告；API35键盘/安全区行为不能由lint保证。

## 最新APK与集成要求

本轮重建APK874707字节，SHA256见身份表。v2签名证书SHA256 e07fb0c768fb9104837abb19b37f61d20d71b24189c9f5f7e5851b02f06c18ff，与原个人debug签名一致；包名cn.offline.vouchers，version1.0.0(1)，min26/target35，独立Launcher。permissions只有package行，没有uses-permission。编译Manifest allowBackup=false、fullBackupContent=false，dataExtractionRules存在。

修复者APK的dc514f2c...与本轮容器哈希不同，本轮重建产物身份以上述cc7e360e...为准，不混用旧报告hash。integration须从本轮已复核工作树选定最终APK，重新核其签名/哈希并替换旧dist；旧dist825026f2...及旧source zip不含本轮修复，不可作为最终交付。源码zip应重打，加入最新修复与测试、独立报告，排除私钥/缓存/构建文件；最终一一对应由integration执行。本轮未覆盖dist和既有源码zip。

## 手机运行边界

未连接、安装或操作用户手机，也未在模拟器安装。M01–M13仍是设备未验证：真实SAF提供者授权/取消/close故障、Android26/35键盘和insets、小屏大字、真实旋转/系统杀进程、设备持久化和断网完整流程不得写为通过。此次Robolectric活动回归和原生SQLite测试增强了生命周期证据，仍不是实体手机/模拟器人工验收。无设备交付按规格明确说明此限制即可。

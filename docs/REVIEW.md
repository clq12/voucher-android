# 独立代码复核（t4 / round 1）

日期：2026-12-08。reviewer，attempt ddc2b181-4b1b-4133-a83d-c9e8f7cf1bf0。结论：needs_revision，阻止当前候选直接交付，交由质量流程安排 repair。没有修改实现、测试、Gradle配置或交付包；只新增此复核记录。

## 复核对象与规格身份

已重新阅读当前 SPEC.md 全文与 VALIDATION.md；需求、五分类、金额/日期、手动三状态、SQLite/JSON、工具链和无设备边界仍与t1通过基线一致。补充当前字节身份如下，不重开或改写t1历史结论。

| 对象 | 当前 SHA256 |
| --- | --- |
| docs/SPEC.md | 71fdba3531a605493c0182297f9a96d8598249f0b5805f23780cce1dd0eb0eb7 |
| docs/VALIDATION.md | 1fd0f56ac962e20676b42561da3da91b6345a8cf500583633c67e73468510836 |
| docs/VERIFICATION.md | 910f4e0c8fa82ee177fa866b45d54e891f0b2c3b6d82c0b9ee2bdd2191f64068 |
| app/src/main/java/cn/offline/vouchers/MainActivity.kt | 971930a4e1c326c654ac3dc49c25d0b4990d3cebbc25aa8e60580c79a245cebb |
| 同目录 VoucherStore.kt | 838cf4b1f842df73f0257b311d74960e57d801ff71ee8cd2965c72e02696ed53 |
| 同目录 BackupCodec.kt | 11de6a3ecda18a38bcde0eabcd2c1c1777ca3030d09851354aa98bfa0dfaee2e |
| 同目录 Voucher.kt | 26ce539281dd6a3a88e0c93fd9f26d506f76a49302676bc54b8a7059c81b74cd |

## 阻碍交付的发现

### R1 / high：重建后首载期间的 SAF 结果被丢弃

位置：MainActivity.kt:28、47–49（dataReady:27）。

onCreate总是异步load且loading=true。文件选择器期间旋转或进程重建后，onActivityResult可能在该load成功前收到RESULT_OK；export/importFile开头dataReady直接return。代码没有保存URI、待处理操作或重放机制，load结束也不会恢复这个结果。用户已选定导出目标时还可能留下系统创建的空文件，却没有真正导出；恢复选择则被静默丢掉（只短暂提示“返回首页重试”，该动作也不会重放选择）。这不是用户主动取消。

要求：将成功选择结果建模为可持有的待处理操作，在数据库成功加载后恰好执行一次，明确区分取消、暂未就绪与加载失败；跨重建保留操作类型、URI及所需授权/权限状态，失败提供清晰重试。不能仅在loading时忽略结果或要求用户无解释地重新选文件。

验证：受控阻塞初始db.all，在数据库完成前给重建Activity送入导出/恢复RESULT_OK，解除阻塞后验证执行一次且读写正确；覆盖取消零操作、加载失败保留/明确处理待办、旋转后结果重放不重复。

### R2 / high：后台完成回调绑定已销毁 Activity，可崩溃并遗失操作结果

位置：MainActivity.kt:32、40–41、45、48–50（只有load的done在34行检查isDestroyed）。

每个Activity有独立executor，onDestroy只把db.close排到队尾再shutdown，已有任务仍会完成。importFile完成后无条件向旧Activity主线程调用preview(p).show()；在读取慢文件或解码期间旋转后，这会对已销毁窗口调用AlertDialog.show，存在BadTokenException/WindowLeaked路径。saveForm成功且当前筛选隐藏时也对旧Activity显示对话框；状态/撤销失败回调调用load会向已shutdown的executor提交而抛RejectedExecutionException。异常发生于runOnUiThread的Runnable内，外围worker try/catch不能捕捉它。即使不触发对话框，提交结果也只更新旧实例，新实例可能保留过时表单/版本，不知道操作是否已完成。

要求：后台操作及完成结果的生命周期应独立于旧Activity，保存待办/提交结果、由当前有效实例观察和消费，协调旧实例销毁与新实例初载。销毁/停止后不得对旧窗口显示对话框或向关闭executor提交。不能仅加isDestroyed并丢弃结果；必须保留用户草稿、实际提交状态和待显示预览，防止重复提交/过时表单。

验证：用受控延迟worker或文件提供者在保存、状态/撤销、恢复读取和预览阶段触发Activity重建，完成旧任务并排空主线程；断言无BadToken/RejectedExecution、旧实例不显示窗口，新实例正确呈现草稿或已提交结果、预览可继续、无重复写入。现有18项测试没有Activity测试，此发现来自明确代码路径，未宣称真机复现。

### R3 / high：已提交后的读取失败被误报为未提交，且未进入读失败保护

位置：MainActivity.kt:41、45、50；VoucherStore.kt:79–82。

saveForm先db.insert/update完成事务，再db.all；恢复先commitImport提交，再db.all。二者在同一个try内，任何后续all失败都会进入相同catch：保存显示“保存失败，输入已保留”；恢复显示“恢复未提交，原记录未改动”，但前面的数据库事务早已成功。保存路径还不设置loadError/触发受保护重载，旧rows继续显示、其他依赖完整数据的操作仍可执行。用户按错误提示重试新增时将遇主键冲突，或误以为恢复未新增而做其他恢复操作。状态路径也把提交后的刷新失败混成“状态更新失败”。

要求：分开记录写事务结果和后续刷新结果。只有事务自身抛错才能声称未提交/回滚；已提交后all失败必须保留真实提交状态，说明“已保存/已恢复，但重新读取失败”，进入明确读取错误保护并支持只重读重试，不能再次盲写同一操作。统一保存、状态/撤销与恢复的成功/错误语义。

验证：注入insert/update/setStatus/commitImport成功且紧随的all失败，断言数据库实际变更保留、界面不声称回滚、读取保护生效且重试只读不重复提交；另测事务自身失败时草稿保留/整批回滚仍成立。

## 需求覆盖和已通过部分

| 范围 | 静态审阅及已有动态证据 | 结论 |
| --- | --- | --- |
| 五类、完整字段、列表/详情/新增编辑、普通子串搜索、AND组合筛选、稳定排序 | 阅读全部四个实现文件和三个测试；规则6项XML零失败 | 主体覆盖 |
| 金额分/null与0、日历日期、三手动状态/派生提醒 | BigInteger精确解析、Long/INTEGER；严格LocalDate；7天边界/三状态单测；onResume和60秒跨日刷新 | 规则成立，未做设备跨日验收 |
| 草稿与状态撤销 | Bundle保存输入/原记录版本、脏退出确认、参数化updatedAt冲突检查 | 一般表单路径存在；生命周期R1/R2与提交反馈R3必须修复；撤销入口目前没有短时到期，仅作为后续小改进提示 |
| SQLite与加载保护 | 私有SQLite唯一源、事务finally、无损坏删库、schema拒绝；NATIVE测试覆盖中途插入后整批回滚、重开、损坏字节保留、版本拒绝 | 数据层证据保留；UI提交后读取失败保护仍有R3 |
| JSON备份恢复 | UTF8严格解码、20MiB/10000条、重复字段/ID、整数/枚举/日期/时间检查；预览完整快照，冲突保留本地，二次导入零新增 | 存储/解析主体符合，SAF生命周期R1/R2必须修复 |
| 工具链与离线边界 | Wrapper8.9校验、AGP8.7.2/Kotlin2.1.10/JDK17/min26/SDK35；无网络权限/宿主；自动备份关闭 | 符合；API35键盘/insets、小屏大字、实际SAF未验证，不把静态布局当作设备通过 |

## 构建与产物核对

- 已阅读BUILD_RESULTS.md和独立VERIFICATION.md，核对三个现有final日志的BUILD SUCCESSFUL。t3独立--rerun-tasks三门禁均exit0来自依赖任务证据；本轮未无意义重跑相同套件。
- 实际读取当前测试XML：BackupCodecTest5、VoucherRulesTest6、VoucherStoreTest7，共18项，failure/error/skipped均0；审阅完整测试源码，NATIVE回滚测试确实在首条新增后注入失败，且close/reopen验证保留。没有把内存列表测试当SQLite事务测试。
- 实际阅读lint报告：0错误2警告。OldTargetApi符合固定target35；SetTextI18n为Locale.ROOT固定日期。生命周期回调缺陷不会被这两个警告或lint成功排除。
- 本轮实际运行apksigner verify --verbose --print-certs，dist候选v2签名通过、1名Debug RSA2048，证书SHA256 e07fb0c768fb9104837abb19b37f61d20d71b24189c9f5f7e5851b02f06c18ff。aapt验证包名cn.offline.vouchers、version1.0.0(1)、min26/target35、独立入口，permissions仅package行。
- dist APK当前SHA256 825026f28502d5d40e88e900a5cb258894b3b499721227590a93dd8d80c640fa；t3重建APK当前SHA256 1b3e0682f09a259fc7b59eaf9bd5cfc2122c4edb08277f753e513cee1f50726e。再次独立逐ZIP条目SHA256比对：各15条、载荷差异0。容器字节不同已记录，不能混用最终哈希；修复后须重新构建，integration再统一交付包。
- 源码zip当前SHA256 a05009ee0841255805ce5046c4ae230f780bb5590fbc47c3de0eb7689a1ce360，共47条目。规范化路径并排除目录条目后20个实际实现/测试/配置/Wrapper文件与工作树完全一致；无build/dist/Gradle缓存/.tools/local.properties/私钥文件。初次目录条目被误计为差异已校正，真实文件差异0。只包含FINISHER诊断说明，不含工具归档；integration在修复复核后须补最新验证/复核文档并重打包。

## 设备边界

未连接、安装或操作用户手机或模拟器。本轮不宣称动态复现R1–R3；发现依据是静态线程/生命周期调用顺序及事务边界。M01–M13继续全部标为设备未验证。应增加上述受控JVM/Activity回归测试验证修复，仍不替代真实文件提供者、Android26/35键盘/安全区和设备持久化的人工验收。

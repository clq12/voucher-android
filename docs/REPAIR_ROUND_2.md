# t8 修复记录：文件结果、Activity 重建与提交反馈

2026-12-08，android-finisher，attempt `0deaad79-2123-4d2a-8223-1129efb841f0`。依据当前 REVIEW.md 重新定位并确认 R1/R2/R3 均存在后修复。此文是实现/测试证据，不是独立复核通过；等待 t9 独立复核，再由 integration 统一交付。

## 范围与实现

产品源码只修改 `app/src/main/java/cn/offline/vouchers/MainActivity.kt`。新增测试 `app/src/test/java/cn/offline/vouchers/MainActivityLifecycleTest.kt`；未修改数据库/业务规则/JSON契约源码、build配置或原18项测试。

- R1：文件选择请求使用单调递增 requestCode；活动请求、操作类型、URI、返回授权flags、待处理/失败状态进入会话及 SavedInstanceState。重复RESULT_OK、取消后的重放和已消费请求均不再触发流操作。数据未就绪时保留待处理文件，首次加载成功后才执行；加载失败显示读取保护及“重试读取（不重复提交）”，不会要求无解释重选。流失败保留原位置和明确“重试所选文件/取消待处理文件”路径；支持持久授权时调用系统takePersistableUriPermission，授权过期明确重选。
- R2：同一文件内的 VoucherSession 拥有单个串行executor，LocalVoucherOperations只持有application Context和SQLite存储。任务与提交/失败/预览状态不持有Activity；Activity在onResume注册当前观察者，在onPause/onDestroy按实例身份解除；不在销毁时关闭操作executor。恢复预览作为页面状态显示，不向旧窗口show对话框。旧实例销毁后，完成结果继续存于会话，当前或下一个前台实例渲染；草稿、稳定新增id、原编辑版本保留。提交结果切换routeVersion，旧表单onPause/onSave不会覆盖已提交路由。读取错误页也不会回写过时表单。
- R3：统一write执行器先单独取得事务结果，再单独all重读。事务抛错才显示“操作未提交，输入和原记录已保留”；事务返回成功后即保留实际提交状态、清理已提交预览并切换正确页面。后续all失败显示“已保存/已恢复/状态已更新/已撤销，但重新读取失败”，进入只读错误页，隐藏写入控件，重试只调用all，不再运行事务。insert/update/setStatus/undo/commitImport均走该边界。

会话跨同进程Activity重建保留正在运行的任务与预览。系统保存状态可恢复尚未执行的SAF待办；若进程在流已启动后消失，保存的运行中请求恢复为需用户显式重试的状态，避免无法确定完成与否时自动重写文件。本轮不承诺强制停止/设备断电后后台操作恰好一次；没有把process-style模拟说成真实系统杀进程验收。

## 受控回归测试

MainActivityLifecycleTest共15项，显式SQLiteMode.NATIVE，ControlledExecutor暂存后台任务，测试实际按钮点击、受保护的onActivityResult回调、Bundle保存/Activity销毁/新建、主线程回调排空、ContentResolver真实文件流，以及真实SQLite数据库。Faults仅包裹实际LocalVoucherOperations：先运行真实事务后注入下一次all失败；真实恢复中途失败则在第二条插入前注入并检验事务回滚。不是只测试新helper的同义逻辑。

| 覆盖 | 测试证据 |
| --- | --- |
| SAF延迟初载+重建+RESULT_OK重放 | 导出及恢复分别验证流执行1次、预览数据正确；空导出可解码 |
| SavedState待处理URI | 丢弃旧进程样式队列与session，重建Activity恢复pending，再排空只执行1次；取消及已消费requestCode不重放 |
| 用户取消/初载失败/流失败 | 取消0次流操作；加载失败保留URI且明确只读重试；授权故障保留所选文件并仅显式重试 |
| 延迟保存/状态/撤销/读恢复/合并重建 | 在task运行前销毁旧Activity、创建新实例后完成task与主队列；结果在新界面可继续，无旧窗口/关闭executor异常，写次数不重复 |
| 保存事务失败 | 原SQLite无新增，输入在新Activity保留，用户显式重试成功 |
| 状态和撤销失败 | 销毁旧Activity后失败回调不提交新load到旧executor，原状态/updatedAt及撤销入口保留 |
| insert/update成功后all失败 | 数据实际变更可直接从SQLite读到；新界面承认已保存、无新增/保存按钮；重试写计数不增加 |
| setStatus/undo成功后all失败 | SQLite实际状态保持；界面明确已更新/已撤销，只读重试不重复状态事务 |
| commitImport成功后all失败 | 实际新增存在，预览已清除，界面准确已恢复；重试不再合并 |
| commitImport事务中途失败 | 首条新增后第二条前故障，整个SQLite事务回滚保留原记录；新Activity仍持预览可继续 |

## 最终门禁

工作目录 voucher-android/；只为当前进程设置JAVA_HOME=C:/Android/jdk-17、ANDROID_HOME/ANDROID_SDK_ROOT=C:/Android/Sdk、GRADLE_USER_HOME=$PWD/.gradle-user-home及PATH。

最终job `pwsh-03e4183551454d0a`，已收集完成，exit0，末行 `test=0 lint=0 assemble=0`：

| 命令 | 结果 | 实际证据 |
| --- | --- | --- |
| `.\gradlew.bat --no-daemon :app:testDebugUnitTest` | exit0，28s | 33项，0failure/0error/0skipped；新Activity15、Backup5、Rules6、Store7；app/build/test-results/testDebugUnitTest/TEST-*.xml |
| `.\gradlew.bat --no-daemon :app:lintDebug` | exit0，24s | app/build/reports/lint-results-debug.txt：0 errors, 2 warnings |
| `.\gradlew.bat --no-daemon :app:assembleDebug` | exit0，9s | app/build/outputs/apk/debug/app-debug.apk真实生成 |

两项lint警告仍是已知OldTargetApi（规格固定target35）与SetTextI18n（Locale.ROOT固定日历输入格式）；没有禁用检查或加入baseline。首次编译测试曾因onActivityResult为protected失败，已改为测试reflection调用；首轮lint指出授权bitmask参数WrongConstant，已改为明确授权常量分支并完整重跑三门禁。中间失败不作为通过证据。

所有自有job均已收集：编译pwsh-36107c233c7b47e5 exit0；初测试pwsh-d73de336e6af4900编译失败；修正后pwsh-63176ca5c5984072 exit0；中间三门禁pwsh-b30dbaa5ed1a42be test0/lint1/assemble0；最终结果以上述pwsh-03e4183551454d0a为准。

## 当前字节身份与交接

| 文件 | SHA256 |
| --- | --- |
| MainActivity.kt | f544a495c2687adab5b20ce6778a7ff9efd53e77ded5c30a66a23d32f24b1455 |
| MainActivityLifecycleTest.kt | 34129206443acd98f827e05f060bafa5f61d5e2d742f6d01e6ec297bf2e8bfe3 |
| app/build/outputs/apk/debug/app-debug.apk（新修复构建） | dc514f2ca6e8034b0d27f93c08d47791c953bca69c8b7c830c603818f3beb238 |
| dist/voucher-records-1.0.0-debug.apk（未覆盖的旧候选） | 825026f28502d5d40e88e900a5cb258894b3b499721227590a93dd8d80c640fa |

未改dist APK或源码zip、README、既有验证记录；原t3验证只证明旧代码，不代表本次修复获独立验证。新构建由t9复核后交integration重新签名核验/统一交付身份。未连接、安装或操作用户手机，也未在模拟器安装；M01–M13真实设备边界仍为未验证。Robolectric Activity及文件流测试不替代真实文件提供者授权、Android26/35键盘/安全区或设备系统杀进程验收。

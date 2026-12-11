# 验证约定与需求阶段证据

本文区分本阶段已核对事实、工程阶段必须执行的门禁和需要 Android 运行环境的项目。当前只完成需求，未声明 APK 已存在或测试通过。

## 1. 需求阶段实际核对

| 检查 | 结果 | 证据与限制 |
| --- | --- | --- |
| 原参考五类与三状态 | 已核对 | 只读旧参考 docs/DETAIL.md 与 client.js；wechat/alipay/meituan/douyin/other，unused/used/expired。没有导入其数据或代码存储方案 |
| Java | 已核对 | C:/Android/jdk-17/bin/java.exe -version 返回 Temurin OpenJDK17.0.20.1，命令退出码0 |
| 已安装平台 | 已核对 | C:/Android/Sdk/platforms 下 android-35、android-36 |
| 已安装 Build tools | 已核对 | 34.0.0、35.0.0、36.0.0 |
| sdkmanager | 已核对 | C:/Android/Sdk/cmdline-tools/latest/bin/sdkmanager.bat 存在 |
| adb | 仅核对文件存在 | E:/CLQruanjian/platform-tools/adb.exe 存在；没有连接、安装或操作用户手机 |
| 最终 AGP8.7.2 POM | HEAD HTTP200 | https://dl.google.com/dl/android/maven2/com/android/tools/build/gradle/8.7.2/gradle-8.7.2.pom |
| 最终 Kotlin2.1.10 POM | HEAD HTTP200 | https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-gradle-plugin/2.1.10/kotlin-gradle-plugin-2.1.10.pom |
| Gradle8.9 分发地址 | HEAD HTTP200 | https://services.gradle.org/distributions/gradle-8.9-bin.zip |
| 初步版本网络探测 | HEAD HTTP200 | AGP8.7.3 和 Kotlin2.0.21 POM 也可达，但不作为最终选型 |
| 官方页面在线读取 | 未成功 | Android AGP/Kotlin-support 页面 web_fetch 返回 fetch failed；Kotlin项目配置页 PowerShell 请求返回连接关闭，退出码1。另一个 Android官方页面请求未及时结束，已取消 |
| 搜索工具 | 不可用 | web_search 返回HTTP402余额不足；未更改用户账号、服务商或任何系统配置 |

HTTP200仅表示当次小请求/HEAD可达，不证明完整下载、传递依赖解析、校验和或构建成功。上述网络问题目前不构成需求阻断；构建阶段如遇真实下载或兼容错误，保留源地址、命令、退出码和日志，再报告 captain。不能把文档访问失败误写为依赖不可下载，也不能把HEAD成功写为APK已构建。

## 2. 工程构建门禁

建议从 voucher-android/ 执行以下当前进程配置，不改系统设置：

~~~powershell
$env:JAVA_HOME = 'C:/Android/jdk-17'
$env:ANDROID_HOME = 'C:/Android/Sdk'
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
$env:GRADLE_USER_HOME = "$PWD/.gradle-user-home"
$env:PATH = "$env:JAVA_HOME/bin;$env:PATH"
./gradlew.bat --version
./gradlew.bat :app:testDebugUnitTest
./gradlew.bat :app:lintDebug
./gradlew.bat :app:assembleDebug
~~~

- 三个 app 命令是必需门禁，每项记录退出码、报告/日志路径及结果；错误不得忽略或换成空任务。Wrapper --version 应确认Gradle8.9、JVM17。
- 单元测试重点验证独立业务逻辑和备份策略：精确金额解析及null/0，合法/非法/闰年日期，本地日期的到期边界（昨天、今天、+1、+7、+8），手动三状态不被日期改写，搜索组合筛选和排序null置后。
- 备份测试覆盖未知版本、坏类型、小数整数伪装、缺字段、非法枚举/日期/UUID、截断、文件内重复id、同id相同/冲突、空数组、二次导入和取消无修改。
- SQLite事务和加载失败应有真正使用数据库的验证（本地 Robolectric 或 Android运行测试），不能仅用内存列表模拟后宣称验证SQLite回滚。故障注入恢复中途失败后原记录与新增记录数量均不得变化；预览后本地变化应拒绝旧预览。若无Android运行环境，只能报告静态复核/已有测试的实际边界。
- lintDebug 必须审阅报告中的崩溃、API兼容、权限、系统栏和可访问性问题；不要只运行不看结果。
- assembleDebug 后核对真实APK路径、大小、SHA-256、包名、min/targetSdk与签名。能使用已有 build-tools 的 aapt/apksigner 核对；不能用文件后缀代替可安装性证据。
- 工程交付说明写明Windows重建步骤、依赖首次下载、debug签名和备份/恢复策略，不含绝对私有工作区路径作为必需条件。不向用户承诺 release签名、商店发布或自动升级。

## 3. Android运行验证清单

此清单可由已授权的本地测试设备/模拟器执行；不得为验收自行安装到用户手机。测试时记录API级别、屏幕规格和应用版本。理想覆盖API26及API35；若只有一个环境，如实写明覆盖范围。

| 编号 | 操作 | 期望 |
| --- | --- | --- |
| M01 | 首启，建立五类记录，分别输入null、0、12.34金额 | 空库提示正确，保存后列表/详情与重启后数据一致，null和0显示不同 |
| M02 | 编辑名称、范围、备注，提交非法名称/金额/日期 | 合法改动持久化，非法输入给出字段错误，草稿保留 |
| M03 | 搜索名称/范围/备注，叠加分类+状态+到期筛选，切换三种排序 | AND语义正确、空结果与空库不同、无日期/未知金额排序正确 |
| M04 | 记录到期日昨天/今天/+7/+8，分别切换三状态 | 日期提示边界正确，状态不自动变化，可标记及撤销，结果重启后保持 |
| M05 | 打开详情、编辑，按返回/取消；旋转、切后台、Activity重建 | 全字段可读，脏草稿有放弃确认，恢复后输入不丢失；不声称强停后恢复 |
| M06 | 保持不匹配的筛选新增/改状态 | 保存成功但隐藏的提示明确，清空筛选后可找到记录 |
| M07 | 系统文件选择器导出，再选文件恢复并取消预览 | JSON可再读取；预览取消完全不写库；取消选择器不是错误 |
| M08 | 原文件恢复两次，准备同id不同内容及新id混合文件 | 相同重复跳过、冲突保留本地、新记录新增；统计准确，无静默覆盖 |
| M09 | 恢复截断文件、未知version、非法金额、重复id；中途模拟写入失败 | 失败整批无变化，明确错误，不假报成功；原记录仍可查看 |
| M10 | 模拟数据库加载失败/不可写 | 不出现假空库、不自动删库、不覆盖数据；写入失败保留草稿并可重试 |
| M11 | 取消文件提供者、不可写目的URI、导出close失败 | 不报假成功，库未改变，提示目的文件可能不完整 |
| M12 | 大字体、小屏、长名称/备注、键盘展开、API35手势导航 | 控件可触达，保存入口不被遮住，系统栏不遮内容，状态有文本标识 |
| M13 | 断网运行全部本地流程、检查权限与自动备份配置 | 基本功能不依赖网络，不请求账号/广泛存储/INTERNET，自动云备份禁用 |

## 4. 无实际设备时的交付边界

允许在设备不可用时交付通过本机构建与静态/单元检查的APK，但必须把“未在真实设备或模拟器安装运行”写入交付结果。不能声称文件选择器、触控/键盘、旋转恢复、设备持久化、SQLite运行时故障回滚或Android26/35系统行为已人工验收。

没有设备不等于不执行Gradle三门禁、APK清单/签名检查和可在JVM完成的业务测试。若Robolectric覆盖了特定SQLite行为，可单独列出证据，但仍不能替代系统文件选择器与实际屏幕验证。手机清单M01–M13必须逐项标为已通过、失败或未验证，并说明设备限制。

需求阶段未运行任何 app 构建门禁或 M01–M13；这些是工程和交付阶段的工作，不是本任务完成证据。

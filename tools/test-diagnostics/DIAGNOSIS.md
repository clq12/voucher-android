# testDebugUnitTest 长时间无输出诊断

诊断范围：只读现有 builder job pwsh-bc036b8bf79a4386，没有启动重复测试、构建或停止其进程；仅写入此诊断目录。未修改产品源码、测试、Gradle 配置或依赖缓存。

## 结论

测试尚未进入 Test Executor；Gradle 正在下载较大的 org.robolectric:nativeruntime-dist-compat:1.0.16 JAR，网络慢且仍有字节进展。证据不支持“Robolectric测试本体死循环”“Kotlin daemon不退出导致测试失败”或“所有执行者均空闲”。一次线程采样无法证明永远不会有其他问题。

## 进程身份与线程证据

- CIM命令行、jcmd -l 及 jcmd VM.command_line 交叉确认：7180为GradleWrapperMain，36604为GradleDaemon8.9，43416为KotlinCompileDaemon；43416不是test worker。其19线程、DestroyJavaVM和RMI Accept等待属于编译守护进程快照，不能用来判断测试是否正常执行。
- gradle-daemon-36604-thread.txt：1692–1727行 Execution worker Thread7 在 ParallelResolveArtifactSet/DefaultBuildOperationQueue.waitForCompletion 等待依赖解析。
- 同栈3606–3668行 Unconstrained build operations Thread127 在 NioSocketImpl.timedRead → SSLSocket → ContentLengthInputStream → Gradle DownloadAction → downloadByCoords。它是实际活跃下载执行者，主协调线程awaitCompletion只是依赖等待结果。
- app/build/test-results 和 app/build/tmp/testDebugUnitTest 在诊断时不存在；没有Gradle Test Executor JVM。测试编译class存在，但不能据此声称测试已执行。
- 只采集上述两个JVM各一次Thread.print；没有重复轮询线程栈、重启任务或杀进程。

## 下载身份及进展

临时文件 .gradle-user-home/.tmp/gradle_download11593944216580322714bin：第一次读取大小52,566,237（mtime18:37:38），后续60,647,262（mtime18:44:39），最终61,734,768（mtime18:46:27），均为2026-12-08本地时间。这是文件字节增长证据，不以CPU增长推断正常。缓存中 native distribution 1.0.16只有POM，没有JAR；其他Robolectric4.14.1主JAR已缓存。

对 Maven Central 官方源做单次1200字节Range请求，HTTP206、Content-Range bytes0-1199/157996126。官方前1200字节与临时文件完全相同，确认缺失native JAR身份。请求响应头已去除无关cookie；prefix仅是诊断样本，不是可用归档。

可信下载地址：
https://repo.maven.apache.org/maven2/org/robolectric/nativeruntime-dist-compat/1.0.16/nativeruntime-dist-compat-1.0.16.jar

官方校验地址：同URL追加 .sha256 或 .sha1；本次成功读取：

- SHA256：2f4e879b00eed634d0e43353ecff80db4d5ce24b3b213d1e6053cb21b0ced10f
- SHA1：ef05f75ca93873db8afb4642c32ba816e67856bc（同时由官方HTTP头确认）
- 完整长度：157996126字节。

HEAD请求曾超时，不能将其当作源不可用；后续Range与checksum成功。未下载完整JAR，因此这里不宣称完整归档已校验。

## builder 可执行下一步

1. 原任务仍有下载进展，可由builder继续收集同一job输出和少量临时文件大小证据，避免重复测试/下载争用带宽。
2. 如需加速，由builder先管理其原job（优先正常取消/等待退出，确认无写入），再将该精确坐标JAR下载到新的独占路径，使用有限超时，核对完整157996126字节与上述Maven Central SHA256；镜像来源也必须比对这个官方值。不写正在下载的临时文件、不把部分归档标为完成。
3. 在原进程停止后才可用已校验JAR按Gradle依赖缓存格式安全预置（内容目录SHA1为ef05f75ca93873db8afb4642c32ba816e67856bc），或通过受控本地Maven仓库解析精确相同坐标。选择、缓存管理和任何配置改动由builder执行并记录，本支持任务不直接操作。
4. 然后由builder运行同一testDebugUnitTest，必要时附 --info --stacktrace 获取精确解析URL和测试启动日志。当前证据不支持先禁用并行、删缓存或跳过测试。不要用排除Robolectric、删测试或改成纯内存模拟替代SQLite测试。
5. 运行时 android-all SDK JAR尚未进入下载阶段；如果后续真正启动Test Executor后出现MavenDependencyResolver网络等待，须另外识别具体SDK坐标并用Maven Central checksum核验，不能把当前结论外推为运行时SDK已准备完成。

本任务是诊断支持，不是测试通过或t3独立验证结论。

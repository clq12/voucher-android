# 接续构建记录

保留前成员全部工程与源码，2026-12-08 接续 t2 attempt 9。

- 接续时 job_list 为空、无 java/curl 进程。旧诊断 PID 和 job 不再有效。
- native runtime 官方坐标 org.robolectric:nativeruntime-dist-compat:1.0.16。Central 首次 lint GET/HEAD 返回 HTTP429。
- 对官方、腾讯、阿里镜像各一次 1MiB Range 有限测速；选择 https://mirrors.cloud.tencent.com/nexus/repository/maven-public/org/robolectric/nativeruntime-dist-compat/1.0.16/nativeruntime-dist-compat-1.0.16.jar 。
- 下载 job pwsh-b5d3f23b346b4ac4：约29秒完成，157996126字节，SHA256 2f4e879b00eed634d0e43353ecff80db4d5ce24b3b213d1e6053cb21b0ced10f，SHA1 ef05f75ca93873db8afb4642c32ba816e67856bc，均与前阶段 Maven Central 官方值一致。
- 确认无 Java 进程后将已验完整 JAR 复制到工程内 Gradle 内容缓存对应 SHA1 目录。没有修改未完成临时下载。
- lint初次 job pwsh-5027149a218d41fb（exit1）：依赖429；第二次与assemble顺序 job pwsh-2278f9b3211240b2：lint1（HEAD429）、assemble0。日志 finisher-lint-utf8.log / finisher-lint-2.log / finisher-assemble-1.log。
- 离线解析仍报告 No cached version：Gradle 除内容文件还需仓库元数据。改用工程内 `.tools/verified-maven` 可选本地仓库，仅匹配已校验的 native-runtime 模块；干净工程回退正常 Google/Maven Central。
- test job pwsh-010c64ffaa274e0e 已启动 Gradle Test Executor 1，但单次线程栈显示 MavenArtifactFetcher 下载 SDK 等待；停止该 job 后确认无 Java，再恢复精确 SDK，不跳过测试。
- 从固定 Robolectric 4.14.1 字节码确认 API35 的 SDK 坐标为 org.robolectric:android-all-instrumented:15-robolectric-12650502-i7。job pwsh-7dfdb973191d49b6 下载腾讯镜像完整 JAR 199527464 字节，并取得 Maven Central 官方 `.jar.sha512`：87bdd0341838f5f630e1ff412ab29cb2f06e0f8cb7751f14679d11b4ee6084873001f8f6a8581ae6e139fa7c9a654b632412827430f984ebecc3c2588674f7e7，完整文件与官方一致；SHA256 33c2d7cc4186d4605269d5d411fa1818972c5b30a9f70bfbbd3d430b076af52f。
- SDK 缓存仅放在工程内 `.tools/robolectric-m2`；单元测试通过 `maven.repo.local` 使用该隔离目录，未预置用户全局 m2。
- job pwsh-94ae00a4916e4790 顺序运行 test/lint。test 首次真正通过（22s），含显式 SQLiteMode.NATIVE 的损坏库保护、更新冲突、恢复中途失败整批回滚、预览取消/重复/冲突/空导入及未知 schema 保护。其后 lint 下载自身依赖，单次线程快照确认仍是 DownloadAction，非分析器死循环；进一步增强业务规则测试后最终test18项零失败（job pwsh-89b948d6b14549a0 exit0）、lint0错误2警告、assemble exit0（job pwsh-9950dd5cc9e24811中lint0/assemble0）。lint下载其kotlin-reflect依赖后发现真实6错误，已修复5处WrongConstant与API27样式位置。最终结果与设备未测边界见 docs/BUILD_RESULTS.md。

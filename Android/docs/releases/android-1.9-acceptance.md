# Android 1.9 剩余验收清单

审查日期：2027-01-02。修复基线：`68cb543`，含 P2 修复、版本号更新、播放页桌面字幕锁定提示条移除及千问 Omni JSON Mode 支持。**已核验并进入正式发布**；正式说明见[android-1.9.md](android-1.9.md)。参见[审查证据与源码位置](../code-review/2027-01-02-android-v1.9-pre-release-review.md)和[变更草稿](android-1.9-draft.md)。

## 已核对

- [x] 核对原 6 个本地提交以及随后 2 个测试、文档提交。两个内置规则文件与合并来源及 Debug APK 一致。
- [x] 相对 v1.8 的 Room 版本、实体和迁移无变化。用生成的表结构执行选定的 DAO 查询，核对重排、发布保护与远端失败清理。
- [x] 修复前 Debug 编译、应用及测试包构建、JVM 1377/1377、Lint 0 错误、Release R8 任务通过。
- [x] 核对 [P0 回归](../reports/2027-01-02-whisper-translation-regression.md)的应用与仪器包哈希。此前 API 36、37 专项及窄屏大字、横屏结果适用于这两个 Debug 包，不代表修复后的候选包也通过。

## P2 修复复验（本地工作区）

- [x] **R1**：真实回环中首次 503 且要求立即重试、普通 503、断连均只有一次千问提交。正常路径、只读退避与独立翻译单次请求体检查通过。
- [x] **R2**：合成地址与密钥验证设置页换源清空、同源保留、非原子写入错配拒绝、旧绑定缺失及诊断不发请求、清除和旧任务隔离。
- [x] **R3**：千问取消与回执两种顺序，自部署 202 取消先写、旧轮次拒绝和无本地音频复用均通过，重试未重复上传。
- [x] **R4**：10,000 个不同键完成后槽位为 0；同键重试、取消、失败和跨分片生命周期回归通过。
- [x] 修复后 JVM 1379/1379、隔离 API 37 专项 120/120，Debug 编译、两包构建、Lint 与 Release R8 结果见[复验记录](../code-review/2027-01-02-android-v1.9-pre-release-review.md#修复与专项复验)。

## 2027-01-02 隔离候选验收

- [x] 固定 `68cb543` 加 R1–R4 的应用代码，仅在临时副本使用 `1.9-rc-test / 10`。与 `android-1.8`（7a12aa0，1.8 / 9）均为同一 Debug 测试签名，不代表正式升级。JDK 21、Gradle 9.6.0、API 37 arm64。应用 SHA-256：`8843ec51b1d6c9f6252b96f6745370f54e039c9b3ede283a6c85b3801871aed9`；最终测试包：`f60cb22bf4213b6831bd1a2cc1086d3dcaedb4dc4699f3de73310e2482c6ee79`。
- [x] Debug 编译与两包构建、JVM 1379/1379。首次并行编译出现 GC 堆耗尽；独立进程串行重跑 Lint、Release R8 通过。隔离 Lint 0 错误、181 警告、7 提示，对照原工作区按文件与规则无新增，减少的 21 项均为版本检查，不计作修复。Debug 与 R8 输出两份规则均与源码一致。
- [x] 隔离 API 37 飞行模式、无默认路由、局域网权限关闭。首轮竖横屏均 325/326，同一旧测试将无回执的千问文件转写视为可续查。仅修正 ConcurrentTasksAndroidTest，分别验证缺回执标记中断、有回执可续查。应用 APK 逐字节不变。无过滤复测 1080×2400、2400×1080 各 **326/326**，方法集合一致，无跳过。
- [x] 全新安装与覆盖升级各两次冷启动。独立夹具验证 Room 29、完整性和外键、前导零 RJ、曲目 ID、手动绑定偏移、编辑行、队列、播放列表、下载文件及中断任务。仅证明样本持久化，不代表已人工核对播放与字幕显示。
- [x] **跨进程凭据持久化、双服务切换、进程中断与重试补验（固定 `rc.apk` 未改动，`8843ec51…`）**：
  - **上轮卡点定因**：对比旧盘 `shared_prefs/`（`bili_secret_prefs.xml` 1136 B、`player_prefs.xml` 258 B）与等待落盘后样本（1278–1286 B / 323 B，保存 A 后 1448–1456 B / 390 B），确认上轮地址/密钥缺失系旧辅助探针在异步 `SharedPreferences.apply()` 落盘前退出所致。
  - **v1.8 跨进程持久化与升级隔离**：独立辅助包 `v18-probe-cont.apk`（同 Debug 签名）在 v1.8 新进程 `seedcheck` 核对地址与密钥均为 `true`；保留数据覆盖安装 `rc.apk`（9 → 10），两次冷启动均通过 Room 29 / 外键 / `RJ01234567` / 曲目 101–104 / 字幕绑定编辑校验，无来源旧密钥被拒且诊断为 `UNCONFIGURED`。
  - **真实设置页 UI 持久化**：经「我的 → 打开设置 → 听写和翻译 → 局域网自部署」填写地址 A 与合成密钥并点击「保存」显示「已保存」，正常返回后 `am force-stop` 再冷启动，新进程诊断 `AUTHENTICATED`；切到地址 B 时密钥草稿自动清空。额外测试点击「保存」后 50ms 立即 `am force-stop`，旧配置 A 保持完整未分裂/未串源，新改动 B 因异步 `apply()` 尚未落盘而未生效（已作为已知边界记录，未改动产品 `rc.apk`）。
  - **合成回环服务说明**：Python `BaseHTTPRequestHandler` 默认 `HTTP/1.0` 在 `GET /v1/models` 后立即关连接，切为 `HTTP/1.1` 后 `GET → POST 202 → GET /status → GET /result` 正常通行；全程仅绑 `127.0.0.1:19181/19182` 并通过 `adb reverse` 映射，每次提交生成独立 `rc-job-*`，**未使用任何 `enqueue` 注入回退**。
  - **`ack`（曲目 102，服务 A）**：真实 `startIfLocal` 提交 1 次 POST → `202`（`rc-job-1`）→ `GET /status/rc-job-1` 后强停（PID `8371`）；冷启动（PID `8487`）后直接查询原 `/status/rc-job-1` 与 `/result/rc-job-1` 完成至 `DONE`，`rows=1`，POST 总数 **1**。
  - **`B`（A → B 切换）**：改端口时草稿清空、空密钥保存被拒并保留 A；保存 B 后同进程及 `force-stop` 冷启动新进程均诊断 `AUTHENTICATED`。全部 21 条请求 `cred_match=true`，无跨源串用。
  - **`deny`（曲目 103，服务 B）**：收到 `rc-job-2` 并查询状态后强停，撤销 `ACCESS_LOCAL_NETWORK`（`pm revoke`），冷启动后标为 `FAILED` 且保留原 `rc-job-2` 与 `submittedAt`；使用 shell `pm grant` 恢复权限（**非用户点击系统弹窗**），在字幕任务页点击真实 UI「重试」后仅续查原状态与结果至 `DONE`，`submittedAt` 不变，POST 总数 **1**。
  - **`unknown`（曲目 104，服务 B）**：服务端收完 POST（64733 B）后不回 `202` 即强停；冷启动静置 5s 无静默重发（`status` GET 0，POST 仍 **1**），状态 `FAILED`、无回执，卡片文案为「已中断 / 后台字幕任务已中断，请重试」。在字幕任务页点击真实 UI「重试」后**未弹出重复计费确认框**，直接发出第 2 次 POST（`rc-job-3`）并完成至 `DONE`，`rows=1`，POST 总数 **2**。
  - **`post` 与清理**：Room 29 `integrity=ok`、`fk=0`，`whisperSrc=0`、`tempMedia=0`，两项临时权限已撤销，`adb reverse` 列表为空，`KotoneRC37` 模拟器正常退出（退出码 0）。
- 本机留档（不入库）：`build/qa/kotone-v19-rc-20270102/`（原候选与 326/326 全量证据）及 `build/qa/kotone-v19-rc-cont-20270102/`（本次续验脱敏证据）。

## 发布前必须处理

- [x] 在固定候选包 `rc.apk` 上完成双服务地址切换、重启后诊断和听写、旧配置重录隔离，以及已收回执（含权限撤销）与未收回执的真实进程中断恢复验证（均仅使用隔离模拟器 `KotoneRC37` 与合成回环服务；`pm grant` 非用户系统弹窗，`unknown` 重试当前无费用风险二次弹窗，详情见上节）。
- [x] **版本与发布物**：[构建配置](../../app/build.gradle.kts#L16-L19)已更新为 `1.9 / 10`，并已按用户授权使用 `~/.android/debug.keystore` 签名输出至 `Android/app/release/app-release.apk`（34,289,362 B，SHA-256：`3279adbf9fc358e2a8bd24e4c1131bc108f19c9af462b2445dd9450c846423a0`，含移除播放页桌面字幕锁定横幅及千问 Omni JSON Mode 支持后的重建；`mapping-1.9.txt` 已更新，原 v1.8 包备份至 `build/qa/kotone-v19-final-gate-20270102/v18-release.apk` 且保留 `mapping-1.8.txt`）。已通过 16 KiB 对齐、APK v2/v3 签名校验（`v1=false`）、证书与 v1.8 逐字节一致（`f3e5bb85cf0d2298c33681ddd8f3a119938ee382f5c6639d626cc93989bf9751`）、`debuggable=false`、仅 `arm64-v8a` 及两份规则文件逐字节一致校验。按[更新规则](../update-api.md)打 `android-1.9` 标签并发布 Release。

## 修复后在最终候选包上复验

- [x] **最终构建门禁（`1.9 / 10`，基线 `68cb543` 加 R1–R4、版本号更新、移除播放页桌面字幕锁定横幅、千问 Omni JSON Mode 与 `contentChars` 诊断字段）**：Java `21.0.11`、Gradle `9.6.0`、离线串行（无 KSP 重试回退）。Kotlin 编译、Debug、Release（R8，`debuggable=false`，仅 `arm64-v8a`）全部通过；JVM **189 套件 / 1380 项**（0 失败/错误/跳过）；Lint **0 错误 / 202 警告 / 7 提示**，对照基线 `lint-baseline.xml` **新增 0 / 减少 0**；`kotone/model-rules-v1.json`（`schema=1, version=4`）与 `model-rules-v2.json`（`schema=2, version=5`）在 Debug 与签名 Release APK 内均与源码逐字节一致。SHA-256：Debug `7046e19b465a3f514b1710791599afa2718a5b624fc77adbeabe2fde4b9c4a0b`（65,012,091 B）、未签名 Release `8ad264db9fc5b638e446f32696edd5ed8077484b5486e6e8204975f865a66776`（34,281,706 B）、签名 Release `3279adbf9fc358e2a8bd24e4c1131bc108f19c9af462b2445dd9450c846423a0`（34,289,362 B）、R8 mapping `419402c89fbd2338ee07d0de8025cba314a78fbed410876a1113b4f8b2559749`（130,274,123 B）。注：前述 326/326 与 API 36/37 模拟器回归在移除该纯 UI 横幅及新增 Omni `JSON Mode` 前的固定 `rc.apk`（`8843ec51…`）上完成；随后在真机 `RMX5010` Debug 1.9 包上实测 `qwen3.8-omni-flash` 双语听写前 4 片连续通过校验且断点续查正常（第 5 片因流式连接中断记 `RESPONSE / CONNECTION`）。本机留档：`build/qa/kotone-v19-final-gate-20270102/`。
- [x] **API 36 / 37 专项与窄屏大字（固定 `rc.apk` + `final.apk`，隔离模拟器）**：
  - 专属隔离 AVD `KotoneRC36`（API 36、arm64、飞行模式、无默认路由）：竖屏 `1080×2400 / 420 dpi / 1×` 15 类 **123/123**（含 `CredentialIsolation` 9、`WhisperCenter` 21、`ConcurrentTasks` 6、`StoredCatalogOverlay` 21、`SubtitleBinding` 27、`SubtitleCueEdits` 11、`TaskProgress` 8 等）；窄屏大字 `720×1600 / 320 dpi / 2×` 7 个 UI 类 **24/24**；横屏 `2400×1080 / 420 dpi / 1×` 5 个 UI 类 **17/17**。全部 0 失败、0 跳过。
  - 专属隔离 AVD `KotoneRC37`（API 37、arm64、飞行模式、无默认路由、局域网权限关闭）：窄屏大字 `720×1600 / 320 dpi / 2×` 7 个 UI 类 **24/24**，0 失败、0 跳过。
- [ ] 在正式候选签名获授权后，用独立测试数据完成同签名 v1.8 → v1.9 覆盖升级及全新安装对照。核对前导零作品号、曲目 ID、手动字幕绑定、单句编辑、播放列表、下载与队列、未完成任务和旧凭据隔离。首次启动及再次冷启动均检查；不要降级数据库或覆盖日常库。
- [ ] **真机与系统交互（模拟器可完成部分已验证，真机项待执行）**：
  - **已在隔离 API 37 模拟器验证（`rc.apk` + 临时辅助包 `rc-emu2-probe.apk`，`419fa03b…`）**：合成 30s WAV 播放（`0ms → 2994ms`）、媒体通知存在、锁屏（`keyguard_showing=True`）下播放推进至 `5992ms` 并通过 MediaSession 暂停（`6674ms` 静止）与续播推进（`9218ms`）、强停冷启动后 `RC201` 队列持久化；缓存满（`10 MiB → 2 MiB`）与「清理缓存」保护活跃租约 `temp_media/leased_bbb`、`filesDir` 下载/字幕/暂存文件及外部 `/sdcard/Download/` 文件 SHA-256 不变，释放租约后可正常清理（最终 `31 B`）。
  - **仍待真机（Realme RMX5010）验证**：厂商系统锁屏、后台通知跳转、SAF 系统文件选择与单目录撤权、物理局域网及真实服务。
- [x] **多轮合成回环与资源回收（隔离 API 37 模拟器）**：通过本机 `HTTP/1.1` 回环连续执行 **12 轮** `Qwen3-ASR` 异步听写（含模型查询、上传、轮询、取结果）、**6 轮** 独立翻译及 **4 轮** 离线模型下载（2 次 bzip2 流中断取消回到 `NotDownloaded` + 2 次 HTTP 500 失败回到 `Failed`，`-tmp` 目录均已清空）。结束后三处 `InflightCalls`（`g.whisper.calls` / `soakCalls` / `OfflineWhisperModelManager.calls`）的 `slots` 与 `shared` 均为 **0**，`whisper-src` / `temp_media` / `gemini-whisper` / `qwen-subtitle-progress` 残留均为 **0**；`dumpsys meminfo` PSS 基线 `168,100 KiB`、压测中 `124,290 KiB`、结束后 `168,042 KiB`（差值 `-58 KiB`）。不替代真机长期真实使用监测。
- [x] **核对[发布说明](android-1.9-draft.md)与最终行为（方案 A）**：已明确无回执中断重启后不自动重发、手动重试会重新提交并可能产生新费用（当前不另弹二次确认框）；固定候选包 `rc.apk` 未改动。真机、正式签名、联网账号及付费调用仍待授权。
- 本机留档（不入库）：`build/qa/kotone-v19-rc-emu2-20270102/`（API 36/37 专项、窄屏大字、播放/锁屏/缓存边界与压测脱敏证据）。

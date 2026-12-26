# 测试与模拟器验证指南

## 1. 本地模拟器（`audiotest_api36`）

- 本机已配置可复用 headless AVD `audiotest_api36`（Pixel 6，Android 16 / API 36，`system-images;android-36.1;google_apis_playstore;arm64-v8a`）。
- 模拟器包与 AVD 分别位于 `~/Library/Android/sdk` 与 `~/.android/avd`；缺失时使用 `sdkmanager` 安装 `emulator` 及上述系统镜像。

```sh
export PATH="$HOME/Library/Android/sdk/platform-tools:$HOME/Library/Android/sdk/emulator:$PATH"
emulator -avd audiotest_api36 -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -no-snapshot &
adb wait-for-device
adb shell 'while [ "$(getprop sys.boot_completed)" != "1" ]; do sleep 2; done'

cd Android
export GRADLE_USER_HOME="$HOME/.gradle"
./gradlew :app:connectedDebugAndroidTest --no-configuration-cache \
  -Pandroid.testInstrumentationRunnerArguments.class=com.nanahoshi.audioplayer.data.StoredCatalogOverlayAndroidTest

adb emu kill
```

## 2. 仪器测试与真机边界

- `-Pandroid.testInstrumentationRunnerArguments.class` 传入逗号分隔多个类时只会执行第一个，须逐类运行；不传该参数则运行全部仪器测试。
- `espresso-core` 已升级至 `3.7.0`（`androidx-junit` 升级至 `1.3.0`），已解决 API 36 下 Compose UI `InputManager.getInstance()` 的反射异常，这不代表新增迁移或系统入口已通过设备测试。
- 单元测试不得调用 Android 的 `org.json`，解析测试使用适合 JVM 的实现。
- 真机为 Realme RMX5010（沙箱内无法通过 adb 访问）。无论真机或模拟器，安装应用均须用户明确授权；编译通过、模拟器运行结果与真机对通知、存储和系统交互的验证须分别说明，不得互相替代。

- `JaChapterSplitIntegrationAndroidTest` 使用生成的 PCM WAV 和由合成扫频信号编码的 AAC M4A、MP3 测试文件。中间章从新解码器读取，与原轨连续解码的对应采样比较。AAC M4A 和 MP3 使用同一次对齐检查章内、章首及章尾的波形相关性。测试同时覆盖重切、删除、恢复和发布回滚。

## Wave 1–3 与审查修复回归范围

| 范围 | JVM 单测 | 需另行验证 |
| --- | --- | --- |
| Wave 1：L02b / L03 | `WaveOneTest`、`PostReviewTest`：副本保护、游离队列解析保护、别名与占用、时长冲突拒绝自动修复、目录匹配、缺失与移动、恢复日志冲突隔离 | `Migration27To28AndroidTest` 已在 `audiotest_api36` 通过（v28 结构、目录层级、字幕偏移与外键）；另须真机测 SAF 撤权、重扫及原地换绑 |
| Wave 2：P03a / S04a | `StereoChannelAudioProcessorTest`、`EmbeddedMediaMetadataTest`、`JaChapterResolverTest`：平衡、章节、同步歌词、共享探测取消隔离与来源顺序 | 实测双声道输出、M4B 跳章与章末定时 |
| Wave 3：P02 | `PlaybackSnapshotStoreTest`：快照重建、并发懒连接、按钮路由、陈旧快照回退、封面尺寸和磁贴状态 | 检查冷进程添加小组件、展开磁贴不启动播放服务；空队列进入应用，有队列首次点击能续播，清队列后旧按钮不误播 |

2026-12-19 在无界面 `audiotest_api36`（API 36）完成全量 `:app:connectedDebugAndroidTest` 回归：**55 个测试类、214 个用例、0 失败、0 错误、0 跳过**（覆盖 `Migration27To28AndroidTest`、`SubtitleBindingAndroidTest` 27 条、`LibraryFilterSheetAndroidTest` 3 条与 `LocalRemoval*AndroidTest` 18 条），并完成 `MainActivity` 冷启动冒烟（`1376 ms`，`AndroidRuntime:E` 为空）。

设备验证项不是通过记录。授权安装后还需分别在 API 34 前后检查悬浮窗授权跳转、授权后开关同步、暂停时定时及取消、服务销毁后磁贴不可用，以及离线封面占位、系统保存弹窗旋转重建与深浅色布局。

## v1.8 候选增量验证

- JVM：`SubtitleCueEditsTest`、`CurrentSubtitlesTest`、`SubtitleExporterTest`（F17：普通百分秒、整份毫秒、连续碰撞、双语对齐、多行与调轴往返）、`StereoPeakLimiterTest`、`StereoChannelAudioProcessorTest` 和 `LoudnessBoostControllerTest`。打包仪器 APK 不代表设备执行。
- S04b：`EmbeddedContainerTest` 使用 `app/src/test/resources/embedded/` 中的 FFmpeg 静音样本，无需联网或本机安装 FFmpeg。2 秒 AAC M4B（`+disable_chpl+faststart`）只有 QuickTime 章节轨，检查 0 / 735 / 1299 ms、章末定时边界及纯文本歌词。两段 libmp3lame 静音加 ID3v2.3 SYLT（第 2、10 帧）和 USLT，24 kHz 对应 48 / 240 ms，44.1 kHz 对应 52 / 261 ms。另用 `Mp4ChapterTracksTest`、`Mp3FrameHeaderTest`、`EmbeddedPlainLyricsTest` 检查坏表、越界、时间基、标签误判和回退。
- 设备另验：用较长 M4B 从本地和 SAF 跳章、设章末定时，比较两种时间基的同步歌词；分别在有绑定字幕和无同步字幕时打开纯歌词，检查大字滚动、关闭和切歌，不替换字幕或串到下一首。
- 仅在获准的隔离设备上运行历史迁移、`Migration28To29AndroidTest`、`SubtitleCueEditsAndroidTest` 和 `SubtitleSearchScaleAndroidTest`。后者默认 8 轨；在本页定向命令中使用完整类名 `com.nanahoshi.audioplayer.data.SubtitleSearchScaleAndroidTest` 并追加 `-Pandroid.testInstrumentationRunnerArguments.kotoneScale=true` 才启动 100/500/1000/5000 轨测试。固定每轨 40 句双语，10 次预热、100 次计时；核对差分、缺页重建、临时负偏移和文件替换/删除。记录 KotoneScale 日志中的耗时（ns）、库增量（字节）和进程内存（KiB）；VmHWM 为进程累计峰值。
- 测试库只能升级。勿将 v1.7 安装到已升级 v29 的数据目录。真机另验峰值保护开关、会话重建、旁路与 Release 冒烟。应用专属 Profile 的采集与收益判断见[独立实验](../experiments/profile/README.md)。

<a id="phase1-api36"></a>
### 2026-12-26 第一阶段：隔离模拟器全量回归

- 校验 12 月 24 日候选快照的 92 个文件和 APK 哈希后，复用原 Debug 与 AndroidTest APK。以 `-read-only -no-snapshot` 启动 `audiotest_api36`（API 36，arm64），在新建且已解锁的临时用户 10 下安装并运行，结束后关闭模拟器。仅操作 `emulator-5554`，未操作真机。
- 本轮命令：`adb -s emulator-5554 shell am instrument --user 10 -w -r com.nanahoshi.audioplayer.test/androidx.test.runner.AndroidJUnitRunner`。无类名或方法过滤，不启用 `kotoneScale`。复跑时先核对 AVD、序列号和临时用户，勿照搬用户编号。
- **58 类、222 例、失败 0、错误 0、运行器内跳过 0，154.442 秒**。按类名和方法名与 12 月 19 日 XML 比对，原 214 例均通过；新增 `Migration28To29AndroidTest` 1 例、`SubtitleCueEditsAndroidTest` 6 例、`SubtitleSearchScaleAndroidTest` 1 例通过。迁移用例使用含数据的 v28 测试库并比对新装结构，非旧 APK 原地升级。检索只验证默认 8 轨，不是性能结论。
- 首轮源码共 223 个 `@Test`，其中 `WhisperCenterAndroidTest.queuedAndResumedQwen3JobsFailWhenLocalNetworkPermissionIsMissing` 标注 `@SdkSuppress(minSdkVersion = 37)`，API 36 发现测试时已过滤，待 API 37 补测。
- 空库 `MainActivity` 单次 Debug 冷启动 `TotalTime=2733 ms`，不作性能基准。短边 360dp、2 倍字体下，系统深浅色竖屏均可见空库提示；深色横屏 800×360dp 时搜索、导入和导航仍可见，但空库提示不显示，恢复 1 倍字体后横屏 UI 树仍未出现该提示。修复与复验见下。

#### 交互修复后的全量复跑

- 在独立临时目录创建同镜像 API 36 AVD（非个人设备），只用其默认用户 0。重启后核对已装应用和测试 APK 的 SHA-256，指定该模拟器运行 `am instrument --user 0 -w -r com.nanahoshi.audioplayer.test/androidx.test.runner.AndroidJUnitRunner`，不传过滤参数。**59 类、227 例，失败、错误、运行器内跳过均为 0，137.863 秒**。原 222 例全部保留，API 37 限定的 1 例仍未运行。
- 新增的 `SubtitleEditUiAndroidTest` 4 例覆盖长按原文、空白拦截、译文清空、原句序号、状态恢复与切歌、280dp 宽度及 2 倍字号。新增 `SubtitleCueEditsAndroidTest.editQueuedBehindPublicationRejectsStaleBaseWithoutLosingPriorEdit` 验证发布持锁时排队的旧基准编辑会被拒绝，已有本地原文与新译文均保留。5 例单跑和全量均通过。
- 另用系统文件选择器导入 24 kHz 静音 MP3（ID3v2.3 USLT 内含定时 LRC）。在播放器修改首句但不保存，竖屏 → 横屏 → 竖屏后对话框及草稿仍在。保存后强制停止应用并重新启动，进程变更后修改和已编辑标记仍在；恢复原文后标记消失，原文件 SHA-256 不变。该检查不等于未保存草稿能跨进程恢复。
- 空库复查：360×800dp 深色与浅色 2 倍字体、800×360dp 深色 1 倍和 2 倍字体，四种情况下 UI 树都包含空库标题和导入说明。检查的是可访问文本，不代表每一行同时可见。

<a id="scale-api36"></a>
### 字幕检索规模实测（2026-12-26，API 36 模拟器）

使用全新隔离 AVD，启动时数据分区可用 4.9 GiB。对 `SubtitleSearchScaleAndroidTest` 单独传入 `-e kotoneScale true`。每轨 40 句双语，10 个查询轮换，预热 10 次后实测 100 次。四档结果均与线性检索的曲目、顺序和时间一致；临时负偏移、缓存缺页回填、替换和删除后失效检查均通过。用例共耗时 139.057 秒。

| 轨数 | 初建 ms | 更新 ms | 重建 ms | 热查 P50 ms | 热查 P95 ms | 库增量 MiB | PSS MiB |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 100 | 581.85 | 22.09 | 476.82 | 18.93 | 32.24 | 0.98 | 245.11 |
| 500 | 2479.46 | 30.90 | 2266.36 | 46.29 | 75.15 | 5.16 | 243.03 |
| 1000 | 4038.59 | 69.16 | 8581.09 | 69.61 | 101.92 | 10.48 | 240.22 |
| 5000 | 20652.98 | 288.59 | 27708.05 | 217.77 | 334.87 | 54.65 | 248.17 |

初建及重建含一次无命中检索，更新含替换一份字幕后的一次检索。重建前已删掉一份字幕文件。库增量按 WAL checkpoint 后的主库长度计算。PSS 为各档结束时采样，进程累计 VmHWM 均为 511,092 KiB，不是各档单独增量。未做旧版同机对照，不据此宣称加速。千轨 P95 超过 50 ms 的决策标准针对**真机**，不能由模拟器结果直接启动 FTS4。

首次使用已有 AVD 的只读副本时，100 轨通过，500 轨查询「ガ」预期 80 条、实际为空。该环境报告 LOW，检查时仅余 144 MiB，更新测试 APK 也因空间不足被拒。样本在缓存目录，不能排除系统回收；没有直接证据证明原因。未修改检索逻辑，在新 AVD 先复测 500 轨再跑四档均通过。规模测试现要求每档开始前至少 1 GiB 可用，结果不符时额外检查样本数量；后续受控复现见下。

<a id="search-study-api36"></a>
### 字幕检索分项与低存储故障对照（2026-12-26）

在同一个临时 API 36 AVD（用户 0）依次运行带相同计时点的优化前、后 Debug 版。每档重建独立测试库，固定每轨 40 句双语 LRC，10 种查询轮转，预热 10 次、实测 100 次。逐次核对线性结果的曲目、顺序和起始时间，不允许回退。规模测试的源文件和数据库改放独立的 `noBackupFilesDir` 子目录，结束即清理。两轮均通过四档差分、实时负偏移、缺页修复、替换、删除和重建。

数值为优化前 → 后，耗时单位 ms。P50/P95 取第 50/95 个有序样本，校验轨数是每次热查的平均数取整；初建、更新、重建各只测一次。下表不与上节另一次运行混算。

| 轨数 | P50 | P95 | 校验轨数 | 初建 | 更新 | 重建 |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 100 | 19.58 → 13.86 | 54.63 → 23.91 | 100 → 41 | 870.84 → 1131.96 | 22.25 → 41.68 | 499.09 → 864.21 |
| 500 | 54.49 → 17.80 | 197.90 → 53.00 | 500 → 151 | 4261.07 → 2874.08 | 39.80 → 49.18 | 2768.36 → 2683.18 |
| 1000 | 74.34 → 27.21 | 123.02 → 91.64 | 1000 → 311 | 6502.45 → 5805.49 | 70.07 → 69.17 | 5353.87 → 7400.94 |
| 5000 | 276.39 → 90.69 | 436.38 → 411.30 | 5000 → 936 | 25058.46 → 35136.30 | 280.84 → 482.82 | 30859.08 → 30117.55 |

| 轨数 | 曲目与可见性 | 索引及来源元数据 | 文件状态校验与按需重建 | 候选查询与复核 | 组装结果 |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 100 | 4.96 → 5.63 | 4.62 → 4.72 | 3.01 → 1.29 | 10.40 → 3.11 | 0.44 → 0.48 |
| 500 | 13.83 → 10.16 | 15.09 → 5.95 | 23.15 → 3.94 | 23.60 → 5.64 | 0.42 → 0.35 |
| 1000 | 16.30 → 16.88 | 15.59 → 8.24 | 30.36 → 8.08 | 17.67 → 8.82 | 0.30 → 0.44 |
| 5000 | 73.65 → 77.87 | 61.94 → 17.75 | 133.61 → 27.16 | 29.79 → 19.56 | 0.65 → 0.71 |

第二张表为各阶段的热查均值，不是 P95 的拆分。文件校验包含状态摘要计算，元数据包含派生表完整性和绑定查询，偏移表读取由候选阶段移到元数据阶段。未启用探针时不记录查询、文件地址或阶段日志。四档库增量与上节相同，进程累计 VmHWM 377,380 → 425,708 KiB，五千轨结束时 PSS 256,484 → 252,986 KiB。

默认每轨 5 条、总计 80 条，高频命中通常只需校验首批 16 轨，但曲目列表和可见性仍全量读取，稀疏和无命中可能查完整库。千轨 P50 下降 63.4%、P95 下降 25.5%；五千轨 P95 仅下降 5.7%，初建及单文件更新这轮反而变慢。不要据此推断真机达标或冷查询普遍加速。

#### 如何区分源消失与索引写不进

- **只移走测试字幕**：单独指定 `SubtitleSearchScaleAndroidTest` 并传 `-e kotoneEviction true`（Gradle 用 `-Pandroid.testInstrumentationRunnerArguments.kotoneEviction=true`，不与 `kotoneScale` 同用）。按旧布局在隔离缓存根目录建 500 轨，临时改名合成字幕子目录，保留数据库和音频，再恢复目录。「ガ」按线性参照得到 80 → 0 → 80 条，没有走写入异常回退。移走时 500 条索引状态仍在，句数全为 0。这是模拟源文件不可见，不是 Android 自动回收的证据。
- **只拒绝派生表写入**：`SubtitleSearchStorageAndroidTest` 三例分别测试原索引复用、源替换/移除/恢复、私有触发器 `RAISE(ABORT)`。写入失败时事务回滚、旧行仍在，但只返回新源命中，解除后重建。
- **只限制测试库容量**：`SubtitleSearchFullDiskAndroidTest` 核对独立库路径，在单连接测试库用 `PRAGMA max_page_count` 禁止扩页，确认探针抛出 `SQLiteFullException`。索引发布失败后仍按上限返回当前源前 5 条，不返回旧词，文件和绑定不变。恢复限额后重建 100 句，无回退。同路径同长度同修改时间的原子替换及源仍在时空索引重试也通过。未填满设备分区，不能覆盖系统级 ENOSPC 或证明历史 LOW 的具体原因。

**全量复验**：本轮 Debug 及测试 APK 的安装前后 SHA-256 一致。仅在临时 API 36 AVD 用户 0 无筛选运行，61 类、231 例，158.700 秒，失败、错误及运行器内跳过均为 0。按类名和方法名核对，上一轮 227 例全部保留，新增存储相关 4 例。API 37 限定的 1 例仍不在运行集内。两种 500 轨及以上的专项均另行运行，未计入全量用例数。已关闭并删除本次临时 AVD，未触碰真机。

## 第三阶段：真机功能验收

按[验收表](plans/2026-12-26-android-v1.8-device-acceptance.md)准备独立 QA、导入合成样本、记录用户观察和只读核对结果。已核对主机解析与处理链，真机实播逐项另记。**不使用日常应用覆盖安装来验证。** 检索性能后续测试见[交接文档](plans/2026-12-26-android-subtitle-search-handoff.md)，与本次功能验证分开。

<a id="external-subtitle-dialog"></a>
### 外部字幕选择弹窗（2026-12-26，API 36 隔离模拟器）

- `ui.components.ExternalSubtitleDialogAndroidTest`：保留原弹窗按钮槽布局时 3 例中 2 例失败，普通文件名下副本按钮为 192.33–240.33 dp，取消按钮为 196.33–244.33 dp，垂直重叠约 44 dp。改为同列滚动后，360×800 dp 竖屏和 800×360 dp 横屏分别在系统字号 1×、2× 下执行，每种配置 3/3 通过（12 次执行，不是 12 个独立测试）。
- 检查长文件名、按钮行间距（设计值 8 dp）、至少 48 dp 高的触控区、滚动后实际点击与回调分派、忙碌时禁用。另跑 `SubtitleBindingAndroidTest`、`SubtitleEditUiAndroidTest`、`SubtitleCueEditsAndroidTest` 共 38/38 通过。本次仅定向复验，未重跑全量。
- 模拟器验证的是组件及独立 QA 调试包的更新、启动；真机文件选择器与实际绑定的结果见[第三阶段验收记录](plans/2026-12-26-android-v1.8-device-acceptance.md)。

<a id="player-playlist"></a>
### 播放页加入播放列表（2026-12-26，API 36 隔离模拟器）

- 在旧独立 QA 导入合成曲目 `KotoneTest`，播放后确认原菜单无该项。覆盖更新新版独立 QA，原曲目保留。「更多播放操作 → 稍后听」下方出现「加入播放列表」。从空列表新建 `QATest`，提示「已加入播放列表」；再次选择同一列表，提示「当前曲目已在该播放列表中」。返回「列表」确认仅 1 首，详情为原曲目。
- 定向仪器测试 `PlaylistCreationTransactionTest`、`PlayerCollectionActionAndroidTest`、`BiliCollectionAndroidTest` 共 11/11 通过。覆盖跨列表追加、顺序、重复加入不更新时间、已删除目标、无效曲目、在线只读列表与创建回滚。
- 定向 JVM 测试 `PersonalCollectionsTest`、`QueueMutationCoordinatorTest` 共 16/16 通过。本次未重跑全量；真机新增入口另验，不计入 F1、F2。

<a id="phase4"></a>
## v1.8 第四阶段最终回归（2026-12-27）

相对 `android-1.7` 的[增量审查及修复记录](plans/2026-12-26-android-v1.8-phase4-handoff.md)。在 Android 目录依次执行以下两条命令，均退出 0：

```sh
./gradlew :app:compileDebugKotlin :app:testDebugUnitTest :app:assembleDebugAndroidTest :app:assembleDebug :app:lintDebug --continue --no-configuration-cache --offline --max-workers=1 '-Dorg.gradle.jvmargs=-Xmx4096m -Dfile.encoding=UTF-8'
./gradlew :app:assembleRelease --no-configuration-cache --offline --max-workers=1 '-Dorg.gradle.jvmargs=-Xmx4096m -Dfile.encoding=UTF-8'
```

| 检查 | 结果 |
| --- | --- |
| JVM | 177 套件，1,267 例通过，无失败、错误或跳过。相对第二阶段 1,262 例新增 3 例 MP4、2 例 LRC 往返。 |
| Lint / 构建 | Lint 0 错误、200 警告、7 提示。Debug、AndroidTest、未签名 Release（R8）均构建成功，生成映射文件；主包仍为 1.7 / 8、arm64-v8a。 |
| API 36 全量 | 隔离 AVD `kotone_dialog_goymxm`，核实序列号、AVD、API 和用户 0，核对已安装两包 SHA-256 与最终产物一致。未指定类或方法，运行 AndroidJUnitRunner，140.879 秒，63 类、242 例通过，无失败、错误或跳过。 |
| 仪器增量 | 逐条比对类名和方法名，第二阶段 231 例全部保留。新增 11 例：字幕删除保护 4、远端字幕编辑 3、外部字幕弹窗 3、播放列表追加 1。定向复验不另计入总数。 |

**补测与边界**：模拟器章末自动暂停后重开定时面板，活动定时已清除；单曲循环 7 次采样均在播放，进度回到开头后继续推进。仅验证 B 的章末定时和 E5 循环状态，不代替真机听感。模拟器已关闭，本阶段未操作真机。

API 36 不会运行要求 API 37 的 `WhisperCenterAndroidTest.queuedAndResumedQwen3JobsFailWhenLocalNetworkPermissionIsMissing`，不计入 242 例。F3 单目录撤权仍未验证；签名包升级、冷启动和播放冒烟留待第五阶段，不能用本轮构建结果替代。

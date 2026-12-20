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

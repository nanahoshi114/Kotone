# 听写与翻译专项回归 · 2027-01-02

基线 `2c9cb5c`，修复提交 `b47f4e1`。仅改动仪器测试，修复前后 Debug 应用 APK 的 SHA-256 一致。以下为[听写与翻译](../whisper-api.md)专项，不代表全应用仪器测试通过。

## 发现与复测

首次在 API 36 按类运行时，独立翻译与润色登记、按来源指纹保存译文两项等待服务启动 5 秒后超时。另一个检查过期听写记录的用例在组内通过，清空临时应用数据后单独执行也超时。原因是测试没有准备有效的翻译配置，部分用例还共用偏好。此时 `TranslateCenter.submit` 会在登记服务请求前返回，等待启动没有意义。

为测试单独准备模拟目录、凭据和选中型号，隔离文件、偏好和数据库，保留原超时与业务校验。三项逐一复测通过。另新增 Gemini 单段双语回归，确认不需要独立翻译密钥，模拟服务只收到一次生成请求。两套系统最终均逐方法核对，无意外跳过。

## 结果

- Kotlin 编译、Debug 应用及仪器包构建通过；JVM 189 个套件，1377/1377；Lint 0 错误、202 警告、7 提示。
- 两个全新 ARM64 模拟器，竖屏 1080×2400、420 dpi、默认字号。表内为通过数，类名省略包前缀 `com.nanahoshi.audioplayer.`。

| 测试类 | API 36 | API 37 |
| --- | ---: | ---: |
| `data.CredentialIsolationAndroidTest` | 8 | 8 |
| `data.SubtitleInputAndroidTest` | 3 | 3 |
| `data.WhisperDaoAndroidTest` | 2 | 2 |
| `data.WhisperCenterAndroidTest` | 19 | 22 |
| `data.SubtitleBindingAndroidTest` | 27 | 27 |
| `data.StoredCatalogOverlayAndroidTest` | 21 | 21 |
| `settings.CloudModelPickerAndroidTest` | 2 | 2 |
| `settings.QwenThinkingAndroidTest` | 3 | 3 |
| `ui.player.SubtitleTranslationActionAndroidTest` | 2 | 2 |
| `ui.player.SubtitleLanguageAndroidTest` | 3 | 3 |
| `data.RemoteSubtitleEditAndroidTest` | 3 | 3 |
| `data.SubtitleCueEditsAndroidTest` | 11 | 11 |
| `data.TaskProgressAndroidTest` | 8 | 8 |
| `data.AudioPcmReaderAndroidTest` | 2 | 2 |
| **合计** | **114** | **117** |

API 37 多出的三个用例验证自部署 Qwen3-ASR 在局域网权限缺失时拒绝执行、恢复权限后复用原任务、已提交任务无本地音频时仍保留身份。API 36 按 SDK 条件过滤这三项。API 37 开始与结束时均未授予局域网权限。

两个系统还分别在 720×1600、320 dpi、2 倍字体和 2400×1080、420 dpi、默认字体下，复测表中两个设置类及两个播放器界面类。每组 10/10，不重复计入竖屏结果。API 36 的附加测试在修复过程中完成，API 37 使用最终测试包。

## 复现与限制

从 Android 目录执行：

```sh
export GRADLE_USER_HOME="$HOME/.gradle"
./gradlew :app:compileDebugKotlin :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug :app:testDebugUnitTest --rerun --offline --continue --no-configuration-cache
```

离线构建要求本机已缓存依赖。按[测试指南](../testing.md#云端模型目录与千问分片回归)在获授权的隔离模拟器上安装两包，不自动授予全部权限。指定模拟器序列号，按表逐类运行，例如：

```sh
adb -s "${SERIAL:?请指定隔离模拟器序列号}" shell am instrument -w -r \
  -e class com.nanahoshi.audioplayer.data.WhisperCenterAndroidTest \
  com.nanahoshi.audioplayer.test/androidx.test.runner.AndroidJUnitRunner
```

核对方法名、成功数、失败及跳过状态，不只检查 adb 退出码。测试时启用飞行模式并禁用 Wi-Fi 和移动数据，使用合成音频、拦截器和本机回环服务。未操作真机，未调用付费模型；不验证实际账号权限、计费、线上识别质量或物理局域网。

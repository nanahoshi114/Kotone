# T02c 独立实验（未接入产品构建）

仅供另行授权的专用测试设备，不能在个人正式包上运行。Android 根工程不 include 这里。依赖和设备尚未验收；脚本会安装实验端和测试 APK，禁止未经授权执行。参见 [AndroidX Benchmark](https://developer.android.com/jetpack/androidx/releases/benchmark)。

1. 用独立产品副本建立非 debuggable、允许 shell profiling 的 Release 实验变体，applicationId 追加 .lab；在实验副本的 application 下声明 profileable android:shell="true"。不要替换正式包。用同一测试签名和 R8 配置制作 A（仅原有传递 Profile）与 B（另含采集的应用 Profile），只改变 Profile 输入。
2. 仅连接一台已授权的 API 34+ arm64 测试机。安装 A。在音频库根目录仅放一个标题为 KotoneLabTrack 的本地长音频，配套贯穿全曲的字幕 LabCue；回到库根，使用简体中文和默认字号、竖屏，关闭自动弹窗。若基准环境重置数据，先重新准备数据。未命中指定控件时测试失败，不接受空流程。
3. 另获依赖下载授权后预取本项目依赖。设置 ANDROID_SERIAL，执行 sh run.sh collect；检查输出的文本 Profile，放入 B 副本的 app/src/main/baseline-prof.txt，重新构建并核实实际打包。分别安装 A、B，执行 sh run.sh measure，分别保留 JSON 和 trace。两组都要求 APK 含基准文件，避免拿无编译与带编译作误导性对比。
4. 固定设备、电量区间和温度，A/B 与 B/A 各做一轮，报告冷/热启动首帧、阅读器帧耗时 P50/P95、异常值和包体增量。没有可复现收益则不合入。未运行不得记录为通过。

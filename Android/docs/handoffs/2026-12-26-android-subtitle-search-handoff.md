# Kotone Android 字幕检索性能后续交接

> 2026-12-26，独立待办。S03a 分批校验已落地，本次只交接，不继续调优。**先拆分五千轨的曲目读取、身份解析、隐藏过滤；另测单文件更新和冷建库。不要先换全文索引。** 检索性能、真机大库压测和 Baseline Profile 实验不计入本轮功能验收。

## 代码入口与当前边界

- 界面入口是 [`SubtitleSearchSheet`](../../app/src/main/java/com/nanahoshi/audioplayer/ui/components/SubtitleSearchSheet.kt)：非空输入默认等 300 ms，提交立即查询；切词、范围或关闭时由 `LaunchedEffect` 重启/取消。`PlayerViewModel` 与 `LibraryViewModel` 经 [`AppGraph`](../../app/src/main/java/com/nanahoshi/audioplayer/AppGraph.kt) 调用仓库；命中后关闭面板，不代表跳转已成功。
- [`SubtitleSearchRepository`](../../app/src/main/java/com/nanahoshi/audioplayer/data/SubtitleSearchRepository.kt) 负责目录/曲目范围、内容身份、隐藏过滤及组装，默认每轨 5 条、总计 80 条。`jumpToHit` 重新校验身份、可见性、版本、范围和命中文本，再交给播放器。
- [`SubtitleSearchCache`](../../app/src/main/java/com/nanahoshi/audioplayer/data/SubtitleSearchCache.kt) 串行执行校验与缓存查询：先查足够填满总限额的前缀（默认 16 轨），其后每批 384 轨；派生行未齐全、源失效或不可信时按需重建。[`SubtitleSearchDao`](../../app/src/main/java/com/nanahoshi/audioplayer/data/db/SubtitleDaos.kt) 的 `candidates` 是对归一化文本的 `instr` 分页，不是词元索引。
- [`SubtitleSearchIndex`](../../app/src/main/java/com/nanahoshi/audioplayer/playback/SubtitleSearchIndex.kt) 保存编辑投影后的未偏移文本及检索键；[`SubtitleSearch`](../../app/src/main/java/com/nanahoshi/audioplayer/playback/SubtitleSearch.kt) 定义 NFKC、简单大小写折叠、双语子串匹配及原文 UTF-16 高亮，是结果语义的参照。
- 详见[实施计划](../plans/2026-12-23-android-v1.8-implementation-plan.md)：S03a 仅模拟器专项通过、待真机；代码已集成，后续优化未执行，FTS4 未引入。交接与发布验收、设备授权分开记录。

## 已有数据：只作对照，不混算基线

[早期单独压测](../testing.md#scale-api36)的千轨 P95 为 101.92 ms、五千轨为 334.87 ms，不是下表的对照组。

**同一 AVD 优化前 → 后**：[`testing.md` 分项对照](../testing.md#search-study-api36)，每档独立测试库、两版 Debug，依次运行，非交替随机试验。P50/P95 取 100 次有序样本的第 50/95 个；校验轨数为热查均值取整。

| 轨数 | 热查 P50 ms | 热查 P95 ms | 校验轨数 | 初建 ms | 更新 ms | 重建 ms |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 100 | 19.58 → 13.86 | 54.63 → 23.91 | 100 → 41 | 870.84 → 1131.96 | 22.25 → 41.68 | 499.09 → 864.21 |
| 500 | 54.49 → 17.80 | 197.90 → 53.00 | 500 → 151 | 4261.07 → 2874.08 | 39.80 → 49.18 | 2768.36 → 2683.18 |
| 1,000 | 74.34 → 27.21 | 123.02 → 91.64 | 1,000 → 311 | 6502.45 → 5805.49 | 70.07 → 69.17 | 5353.87 → 7400.94 |
| 5,000 | 276.39 → 90.69 | 436.38 → 411.30 | 5,000 → 936 | 25058.46 → 35136.30 | 280.84 → 482.82 | 30859.08 → 30117.55 |

初建、更新、重建各只测一次；初建及重建含一次无命中检索，更新含替换单份字幕后的检索。千轨 P95 降 25.5%，五千轨只降 5.7%；小库及五千轨初建、单文件更新出现回退，不能称全路径加速。五千轨结束 PSS 为 256,484 → 252,986 KiB，累计 VmHWM 为 377,380 → 425,708 KiB；无总 GC 停顿、能耗、冷启动收益或稳定达标证据。

**瓶颈线索**：下表只列优化后各阶段热查均值（ms），不是 P95 的拆分；文件校验含摘要计算，元数据含派生表完整性和绑定查询。

| 轨数 | 目录与可见性 | 索引及来源元数据 | 文件校验与重建 | 候选查询与复核 | 组装 ms |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 16.88 | 8.24 | 8.08 | 8.82 | 0.44 |
| 5,000 | 77.87 | 17.75 | 27.16 | 19.56 | 0.71 |

大库中曲目、目录、身份与可见性合计耗时最高；稠密查询常在首批 16 轨完成校验，稀疏或无命中会扫全库。以上不能定位目录内部耗在哪一步，也不能替代真机分项或断定数据库是首要瓶颈。

## 下一步实验：按此顺序，一次只改一个变量

1. **分场景重测。** 冻结当前工作树和 APK 哈希；沿用历史混合查询，再把首批满额、稀疏（含库尾命中）、完全无命中分开统计。各组建议预热 10 次、计时 100 次，同设备新旧版至少交替 3 轮，记录温度、空闲空间、实际句数、检索阶段耗时、校验轨数、PSS 和 VmHWM。分别报告各轮 P50/P95；界面防抖与仓库耗时分开算。
2. **先查全量读取。** 将 `catalogNs` 拆成目录、曲目、`resolveTracks`、隐藏过滤；若证实首批满额仍受全表读取拖累，试验按稳定库序分批解析身份和可见性，与全量快照对照，特别测同加入时间、并发变动和跨批隐藏项。别用跨查询缓存换速度。
3. **再查无命中与初建。** 分开统计 `completeTracks` 行数核对、文件 stat、目录枚举、摘要、候选页、源解析和 Room 事务。比较单次查询内相同来源去重、按变更写入或有界小批事务。每项单独做 A/B，记录 WAL 与主库大小、回滚、取消、首次可用耗时；单文件替换需区分重写一轨与查询整库的成本，不得把工作挪出计时窗口。
4. **最后决定是否评估 S03b。** 单独获授权后，用真机、至少千轨百万字固定语料，明确字数统计、构建变体和热状态。现有 Debug 样本不能代替该门槛。仅真机热查 P95 > 50 ms，且排查非索引瓶颈后仍有候选召回瓶颈，才评估 FTS4。分词不能等同任意子串：候选必须覆盖全部真实命中，仍由原匹配器复核。简繁映射须另有授权；不原地改写已发布的 v29。

**接受标准**：差分零不一致，正常查询无意外回退，下面的失效、取消、跳转测试通过。仅保留多轮可复现、有分项证据的收益；写入、内存或长尾回退须单列并评审，不以单次 P50 取代结论。没有已批准的冷建库耗时阈值。

## 后续改动的硬约束

- 保持源编辑投影、未偏移索引快照及查询时叠加 pending 偏移；显示顺序沿用库顺序，不按 SQL 顺序截断。保留每轨/总计限额、原文及译文命中判定和高亮规则；原语言、译文、`%`、`_`、全半角、组合字符及大小写边界均须对照线性结果。
- 隐藏作品/条目、缺失身份或关闭字幕不得返回；过滤随新查询快照生效，不跨查询缓存隐藏结果。源移走、替换、恢复或绑定变化必须同步失效，同路径同长度同修改时间替换也不能复用旧行；外部 URI 与无稳定目录视图不视为可复用。无源索引不得回退为旧命中。
- 索引是可重建派生数据，永远不能把上次成功结果当作本次读取失败的回退。事务失败须回滚旧/中间行且只查当前源；本轮隔离测试仅覆盖派生写入故障及 SQLite 页数限额，不证明系统级低存储或历史 LOW 的具体原因。重试恢复须重建缓存，不改绑定、用户字幕或文件。
- `CancellationException` 必须继续抛出，不落入线性回退；批处理、分页、组装保留协作取消。若实验新增预取、并发写或跨页缓存，必须保证取消后不能发布半成品、污染下一次查询或遗留占用。错误结果、取消和跳转不可用是三种情况，不合并成旧结果或成功跳转。
- 保留 `jumpToHit` 的重新校验，任何身份、隐藏、修订/作用域或文本不符均不跳转、不自动纠正为旧位置。不可新增查询文本、媒体地址、凭证等日志；性能探针默认关闭。不得删改既有断言、强制关闭缓存回退或降低语义来换取耗时。

## 复现参数与证据入口

- [`SubtitleSearchScaleAndroidTest`](../../app/src/androidTest/java/com/nanahoshi/audioplayer/data/SubtitleSearchScaleAndroidTest.kt) 默认只跑 8 轨正确性；向完整测试类传 `-Pandroid.testInstrumentationRunnerArguments.kotoneScale=true`（等价的 instrumentation 参数 `-e kotoneScale true`）才跑 100 / 500 / 1,000 / 5,000 轨。运行环境要求 `app.cacheDir` 至少 1 GiB 可用；曾有低空间空结果，先按[测试指南](../testing.md)确认隔离设备与空间。历史完整类名及设备前提见 [`testing.md`](../testing.md)。
- 固定语料每轨 40 个双语 LRC 句，每句的日文混合原文和中文译文共用时间戳；10 个查询轮转：`ガ`、`kotone`、`中文`、`%_`、`missing`、`１-３９`、`音声`、`テスト`、`100%`、`第1 `。规模档先轮转 10 次预热，再计 100 次；逐次核对线性结果的曲目顺序、轨 ID 与起始时间，禁止异常回退。真机压测前另核对实际字符数。
- 同用例还检查负偏移 `-1500 ms` 不重写索引、清空索引句后重试、单句替换后全库扫描、删源清零，以及清空两派生表后由无命中查询重建。`kotoneEviction=true` 只做 500 轨移走/放回（命中 80 → 0 → 80），与规模档互斥；它不是系统回收实验。
- 异常与回退另有 [`SubtitleSearchStorageAndroidTest`](../../app/src/androidTest/java/com/nanahoshi/audioplayer/data/SubtitleSearchStorageAndroidTest.kt) 三例和 [`SubtitleSearchFullDiskAndroidTest`](../../app/src/androidTest/java/com/nanahoshi/audioplayer/data/SubtitleSearchFullDiskAndroidTest.kt)，[`SubtitleSearchTest`](../../app/src/test/java/com/nanahoshi/audioplayer/playback/SubtitleSearchTest.kt) 只管匹配/高亮。规模用例本身不覆盖隐藏与取消；触及这些路径须补回归，并保留源失效、失败回滚、释放限额后自修和同机前后差分。新实现须同时过语义、失效、取消、跳转与性能验收，不能只交 P50。


仅在已授权且核实为隔离模拟器的目标上，安装匹配的原包名 Debug 与测试 APK 后执行（不是独立 QA 包）：

```sh
adb -s "$AVD_SERIAL" shell am instrument -w -r \
  -e class com.nanahoshi.audioplayer.data.SubtitleSearchScaleAndroidTest \
  -e kotoneScale true com.nanahoshi.audioplayer.test/androidx.test.runner.AndroidJUnitRunner
```

只收集本轮 `KotoneScale` 日志；同时核对运行器成功、四档样本数和线性断言，不能只看 adb 退出码。将结果附在独立性能报告，不覆盖历史基线。

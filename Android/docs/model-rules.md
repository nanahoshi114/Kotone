# Kotone 云端模型规则维护指南

**新客户端规则文件**： [model-rules-v2.json](../app/src/main/resources/kotone/model-rules-v2.json) · [GitHub main 发布地址（首次发布前可能返回 404）](https://raw.githubusercontent.com/nanahoshi114/Kotone/main/Android/app/src/main/resources/kotone/model-rules-v2.json) · [听写与翻译接口](whisper-api.md#云端模型目录)

**先确认目标 APK。** 文件名的 v1/v2 是格式，JSON 的 `version` 是内容版本，两条通道独立递增。新 APK 内置 v2 文件，不靠联网完成首次迁移。

| 客户端 | 读取的文件 | 维护方式 |
| --- | --- | --- |
| 支持旧规则的 APK | [model-rules-v1.json](../app/src/main/resources/kotone/model-rules-v1.json)（`schema: 1`，迁移基线为内容版本 4） | 保留原地址、原字段和独立版本。只改老客户端能执行的能力、推荐、停用和原有四项 controls |
| 支持本次迁移的 APK | [model-rules-v2.json](../app/src/main/resources/kotone/model-rules-v2.json)（`schema: 2`，起始内容版本 5） | 可改下述全部运行策略；不修改 `legacy` |

**不要把 v2 覆盖到 v1 地址。** 要两代同步推荐或新增兼容型号，分别修改两份完整文件并分别校验、递增版本。若新型号必须依赖 v2 的特殊参数、上下文或解析模式，不能仅删字段后发给 v1；必要时在 v1 显式停用，防止旧目录自动识别。旧 APK 不会通过刷新获得 v2 逻辑。新客户端不合并两个版本，不读取旧规则缓存；按账号和服务复用旧目录证据，刷新后另存新目录，旧缓存不被覆盖。

平台目录决定账号能看到哪些型号，`models` 补充或限制型号能做什么，`recommendations` 只决定哪些可用项置顶。规则不负责开通权限，也不控制本机模型或自部署服务。

| 要做什么 | 改哪里 |
| --- | --- |
| 推荐、取消推荐、调整顺序 | [修改推荐名单](#修改推荐名单)，不改 `models` 的排列顺序 |
| 默认型号、替代建议、最低 Token | [平台默认值](#平台默认值) |
| 分片、文件上限、ASR 上下文与时间戳 | [听写策略](#听写策略) |
| 官方新型号还没出现 | [先查目录](#排查型号为什么没出现)，再决定是否[新增规则](#新增或调整型号) |
| 修正思考开关、强度或请求参数 | [调整 controls](#请求参数-controls)，同组有例外时先拆组 |
| 让某个型号不再可选 | [停用型号](#停用型号)，不要直接删掉内置 ID |
| 发布或撤回一次变更 | [校验与发布](#校验与发布) · [回退与排错](#回退与排错) |

**每次发布都要递增 `version`，包括只调顺序、取消推荐或回退。** 例如 v2 已发布内容版本 5，下一次用 6。发布的是完整 JSON，不是增量片段。

## 文件结构

v2 顶层必填 `schema`、`version`、`defaults`、`audioDefaults`、`legacy` 和 `models`，可选 `recommendations`。每个模型组必填 `service` 和 `ids`。仅为某个 ID 设置例外时，先拆出独立组并保留原有能力和 controls。**不要通过调整模型组顺序来推荐。**

下文 JSON 均为局部示例。以下新增策略均为 **v2 专用**，v1 仍只支持模型组中的 `service/ids/language/audio/controls/disabled`，controls 仅有 `thinking/efforts/jsonSchema/zeroTemperature`。

### 平台默认值

`defaults` 必须各有一条 `GOOGLE`、`QWEN`、`DEEPSEEK`。千问三个服务点共用 `QWEN`，不共享密钥。以下是一个平台的值：

```json
{
  "translation": "qwen3.8-flash",
  "whisper": "qwen-audio-3.1-asr-flash-filetrans",
  "thinking": false,
  "effort": "medium",
  "efforts": ["low", "medium", "xhigh"],
  "minOutputTokens": 8192,
  "minReasoningTokens": 8192
}
```

- `translation` 与 `whisper` 是没有已存型号时的回退值，必须引用同平台已启用且符合用途的 ID。独立 DeepSeek 不填 `whisper`。**默认、推荐、用户选择是三件事**：默认不是自动购买或切换授权，仍要有该账号的可用目录项；推荐只影响显示顺序。停用默认项时须同时换默认值。
- `thinking`、`effort`、`efforts` 分别是默认开关、默认档位、无型号档位信息时的平台备选列表。档位不能重复，默认档位必须在列表内。已有合法用户设置优先于型号默认值，再回退到平台值；强制思考和目录否定不因默认值放宽。千问 Omni 按型号保存，翻译和 Gemini 听写沿用原偏好作用域。
- 可选 `aliases` 如 `{"retired-id":"replacement-id"}`。原名须未声明或已停用，替代项须为同平台启用项；不允许自指、链式或循环。原名退出候选列表，仅在用户原选择不可用、目标也通过当前用途筛选时提示替代项，**须本人重新选择保存**。不会改写排队任务及请求中的付费型号。旧版 Google 已有两项名称归一化由 `legacy.googleAliases` 保持，不随新建议变动。
- `minOutputTokens`（翻译和默认 Omni）、`minWhisperTokens`（可选，仅 Gemini/Omni）、`minReasoningTokens`（思考输出）均为 **1–1,048,576 的整数**，也可直接写在单个模型组覆盖。听写读取型号、平台的 `minWhisperTokens`，均未填时用有效的 `minOutputTokens`。FILE/SHORT 不检查文本预算。平台已知上限不足时筛掉相应用途或思考选项；未知不据此拒绝。不会改写供应商返回的上限。旧缓存可能已合并预算或固化否定，调整阈值后建议刷新一次。
- 仅 Google 必填 `geminiThinking`。`budgetPrefixes` 用小写前缀映射关闭时的预算（0–24576），按最长前缀匹配，仅影响请求格式，不扩展 ID。`budgets` 将开启时档位映射为 1–24576，缺档回退到必填的 `medium`。其余型号用 `thinkingLevel`，关闭时取 `offLevel`。Google 不允许 `max`。

### 听写策略

`audioDefaults` 必须包含以下四项。型号覆盖写在模型组根部，覆盖对象要写全，**不是增量合并**。所有字节数均为整数，时长单位为毫秒。

| 协议 | 平台通用设置 | 单型号覆盖 | 限制 |
| --- | --- | --- | --- |
| FILE | `fileMaxBytes` | `maxFileBytes` | 新文件提交前检查，1–1,073,741,824 字节；已有远程任务只轮询 |
| SHORT | `short` | `chunkLimits` | 必填 `targetMs/windowMs/tailMs/maxMs/maxRequestBytes`，不填 `bilingualMs` |
| OMNI | `omni` | `chunkLimits` | 同 SHORT；可另填双语目标 `bilingualMs`，省略则使用单语目标 |
| GEMINI | `gemini` | `geminiLimits` | 必填 `targetMs/bilingualMs/windowMs/tailMs/maxFileBytes/directMaxBytes`；两项目标各 180000–1800000，每段文件 1 字节至 2 GiB，直传 0 至 min(16 MiB, 单段上限)，0 禁止直传 |

- `windowMs` 是切点搜索半窗（1000–30000），`tailMs` 是可合并尾段（0–60000）。千问单、双语分别校验：目标 > 3 × 半窗 + 尾段；目标 + 半窗 + 尾段 ≤ `maxMs` ≤ 300000。最坏 WAV 转 Base64 后加 128000 字节预留必须放得进 `maxRequestBytes`，该值最多 10000000。实际发送时再验整个请求体。不能靠配置绕过客户端资源上限。
- 仅 SHORT 可用 `contextAsr: true`（默认 false）和 `timestampMode`（默认 `SENTENCE`，或 `FIXED_WORDS`）。前者影响作品背景与前文是否随请求发出，必须核实服务支持；授权摘要与任务身份同步区分，旧任务不会因新规则多发背景。后者在有词级结果时按 fixed 标记判断完成。分片参数、时间戳或生效思考参数变化后不能混用不兼容断点。
- **不要修改 `legacy`**。它记录旧任务的裸地址、无协议标识的 9 个千问型号、旧上下文和词级解析身份、未存思考参数的断点以及历史 Google 映射。远程更新要求与 APK 内置值完全一致。新增型号只加到 `models`，不加到旧路由表。

例如，假设新型号兼容现有文件上传、提交、轮询、字幕结果结构，只需把下列一组加入 `models`，换成目录返回的真实 ID；如需推荐，再加入听写推荐数组：

```json
{"service": "QWEN", "ids": ["example-next-filetrans"], "audio": "FILE"}
```

## 修改推荐名单

例如，要让千问翻译优先推荐 DeepSeek，再推荐 Qwen4 Max，只替换 `recommendations.QWEN` 的值，保留其他平台。下例同时保留三款听写推荐：

```json
{
  "whisper": ["qwen-audio-4-asr", "qwen-audio-3.1-asr-flash-filetrans", "qwen3.8-omni-flash"],
  "translation": ["deepseek-v4.1-flash-1214", "qwen4-max"]
}
```

- `whisper` 和 `translation` 分别对应听写、翻译。前面的 ID 优先；某账号不能使用第一项时跳过它，其他可用推荐依次置顶。普通项保持原顺序。
- 只取消一项：从对应数组移除该 ID。取消整个用途：填 `[]` 或省略该字段。省略整个平台或 `recommendations` 就不设置相应推荐。
- 同一平台、同一用途内不能重复。听写推荐必须在该平台的 `models` 中声明 `audio`，翻译推荐必须声明 `language: true`。支持两种用途的 ID 可以在两个数组各出现一次。
- **目录中没有，只跳过该项；规则中没有，整份更新被拒绝。** 自动识别的型号要推荐时，也要先补完整的 `models` 条目。拼写错误、跨平台引用、推荐已停用型号也会导致整份更新失败。
- 不要在 ID 中写“（推荐）”。应用只在显示时加后缀，保存、排队和请求始终用原始 ID，不会因为推荐变更自动切换用户的选择。

## 新增或调整型号

### 先确定平台和精确 ID

以实际请求的平台为准，不按模型品牌归类。先用目标账号和服务地址刷新目录，再对照该平台的接口文档核实输入、输出、流式能力、时间戳及可选参数。不要把密钥、原始响应、用户音频或字幕写进规则或提交记录。

| `service` / 推荐配置键 | 从目录取 ID | 注意 |
| --- | --- | --- |
| `GOOGLE` | `name` 去掉开头的 `models/` | 例如 `models/gemini-helium` 写作 `gemini-helium`。不要填会被客户端改写的旧别名 |
| `QWEN` | `model` 原值 | 千问原服务、北京、DashScope 共用此键，不能写 `BEIJING` 或 `DASHSCOPE`。保留 `MiniMax/MiniMax-M4` 的大小写和厂商前缀 |
| `DEEPSEEK` | `id` 原值 | 仅指 DeepSeek 独立平台。通过千问调用的 `deepseek-v4.1-flash-1214` 仍属于 `QWEN` |

ID **区分大小写、逐字匹配**，不支持通配符、正则或自动扩展日期后缀。同一平台的一个 ID 只能出现一次；不同平台可有同名 ID。每段须匹配 `[A-Za-z0-9][A-Za-z0-9_.-]{0,127}`，只有千问允许用一个 `/` 分隔两段，总长不超过 160 个字符。

### 写入 models

下列示例是 `models` 数组中的**单个对象**。已有同名 ID 就修改原条目，不要重复追加。一个对象内的所有 `ids` 共用用途和参数；若只有一个型号不同，先从旧组移出它，再新建一组，旧组为空则移除空组。

**例一：仅用于翻译的通用语言模型。** 下列 ID 为演示值，维护时换成目录返回的真实 ID。确认支持字幕指令、但没有核实可选参数时，省略 `controls`，使用平台默认行为。

```json
{
  "service": "QWEN",
  "ids": ["vendor/example-chat"],
  "language": true
}
```

**例二：同一型号既听写又翻译。** 以下是文件中的现有写法，供比对，不要再加一次。

```json
{
  "service": "GOOGLE",
  "ids": ["gemini-4-hydrogen"],
  "language": true,
  "audio": "GEMINI",
  "controls": {
    "thinking": "SWITCH",
    "efforts": ["low", "medium", "high", "xhigh"]
  }
}
```

`language` 表示能否执行字幕翻译指令，默认 `false`。它不等于“能接收文字”，也不表示要接入纯翻译模型。`audio` 默认不设置。启用的条目至少要声明一种用途。**命中精确规则后，客户端不会自动补齐省略的另一种用途。** 例如，只写 `language: true` 的 Gemini 型号不会进入听写列表。

| `audio` | 平台 | 适用协议 | 能同时设 `language: true` 吗 |
| --- | --- | --- | --- |
| 不填 | 三个平台 | 仅用于通用语言模型翻译 | 启用时必须设为 `true` |
| `GEMINI` | `GOOGLE` | Files API 上传音频，流式输出结构化字幕 | 可以 |
| `FILE` | `QWEN` | 整文件异步转写、轮询和取回结果 | 不可以 |
| `SHORT` | `QWEN` | 短音频分片 ASR，返回带时间信息的识别结果 | 不可以 |
| `OMNI` | `QWEN` | 兼容 `chat/completions` 的多模态音频分片，流式返回文本 | 可以，须另行核实纯文本指令能力 |

`GEMINI` 和 `OMNI` 可以在听写时直接生成日中双语；这与 `language` 控制的独立翻译是两回事。`SHORT` 不会自动启用上下文辅助识别：目前只有 `qwen-audio-4-asr` 走这条专用逻辑。已有策略可在上述范围内调整；新请求协议、全新时间戳结构、鉴权、地址、提示词或解析逻辑仍需更新 APK。

### 请求参数 controls

| 字段 | 默认值 | 维护规则 |
| --- | --- | --- |
| `thinking` | `"AUTO"` | `AUTO`：能力未核实，沿用平台默认；`NONE`：无思考开关；`SWITCH`：用户可切换；`ALWAYS`：必开，不发送关闭指令 |
| `efforts` | `[]` | 非空时只能搭配 `SWITCH` 或 `ALWAYS`。可选 `minimal`、`low`、`medium`、`high`、`xhigh`、`max`，不得重复。只列该型号实际接受的档位 |
| `defaultThinking`（v2） | 平台值 | 仅 `SWITCH` 可设，布尔值 |
| `defaultEffort`（v2） | 平台值 | 必须在本组 `efforts` 内；与目录取交集后不可用则回退 |
| `thinkingProtocol`（v2） | `STANDARD` | 仅千问可切换的翻译模型可改为 `TYPE`（enabled/disabled）或 `ADAPTIVE_SPLIT`（adaptive/disabled，启用时分离推理） |
| `jsonSchema` | `false` | 仅 `QWEN` 且 `language: true` 可开启。仅在翻译请求需要结构化结果、目录未明确否定时使用 |
| `jsonObject`（v2） | `false` | 仅 `QWEN` 且 `audio: "OMNI"` 可开启。目录未明确否定 `structured` 时，向 `chat/completions` 发送 `response_format: {"type": "json_object"}` |
| `zeroTemperature` | `false` | 仅在千问或 DeepSeek 的兼容翻译请求未启用思考时尝试发送 `temperature: 0`；不支持温度参数就省略 |

- Google 不允许 `ALWAYS`、`max` 和 `zeroTemperature: true`。要让客户端发送思考配置，须使用 `SWITCH` 且有可用档位。非 Gemini 2.5 的当前实现关闭开关时使用 `low`，不等于完全不思考。
- 目录给出可用档位时取交集。`SWITCH` 可能因目录能力不足而不显示；`ALWAYS` 不会变成可关闭。`AUTO` 与 `NONE` 都不强制向平台发送“关闭思考”参数。
- 独立 DeepSeek 使用 `thinking.type`，千问通常使用 `enable_thinking`，部分直供模型有例外。不要把请求参数原样写进 `controls`。新增参数协议需先更新客户端，不能只推送规则。

### 千问思考规则

以请求的**完整 ID 和部署方**为准。下表按内容版本 5 的规则分组说明；具体快照以 [JSON](../app/src/main/resources/kotone/model-rules-v2.json) 为准，不做前缀匹配。先查[思考模式](https://platform.qianwenai.com/docs/developer-guides/text-generation/thinking)，再核对 [Chat Completions](https://platform.qianwenai.com/docs/api-reference/chat/openai-chat) 和对应直供文档。不要套用 Responses 或 Anthropic 的枚举。

| 型号或部署 | 思考模式 | 实际可选的 `reasoning_effort` |
| --- | --- | --- |
| Qwen4 Max | 可开关 | `low / high / xhigh` |
| Qwen3.8 Max、Flash，Qwen3.6 Flash | 可开关 | `low / medium / xhigh` |
| Qwen3.7 Max Preview、Max 2026-05-17 | 必开 | 无独立档位 |
| 其余在列 Qwen3.7、3.6 Plus、3.5 Plus/Flash、Qwen Plus（自 2025-04-28）、Flash | 可开关 | 无独立档位；Token 预算不是档位 |
| Qwen Max、Plus 2025-01-25、Long、3 Coder Flash | 不发送思考参数 | — |
| DeepSeek V4.1 Flash（含 1017、1214 和 [万擎直供](https://platform.qianwenai.com/docs/developer-guides/third-party-models/deepseek-kuaishou)）、无前缀 V4 Pro 0813、V4 Flash 0731 | 可开关 | `low / high / max` |
| DeepSeek V4 Pro、万擎 V4 Pro（含 0813） | 可开关 | `high / max` |
| [硅基流动](https://platform.qianwenai.com/docs/developer-guides/third-party-models/deepseek-siliconflow) V3.2、V3.1 Terminus；R1；早期 V3 | 依次为可开关、必开、不发送 | 无独立档位 |
| [GLM](https://platform.qianwenai.com/docs/developer-guides/third-party-models/glm) 5.4、5.3（含 Prime 和在列直供版本） | 必开 | `low / high / max` |
| 无前缀 GLM 5.2（含 Fast Preview）、5.1、5 | 可开关 | `minimal / low / medium / high / xhigh`，仅 5.2 另有 `max` |
| [智谱直供](https://platform.qianwenai.com/docs/developer-guides/third-party-models/glm-zhipu) `ZHIPU/GLM-5.2`、5.1、5 | 可开关 | 5.2 为 `low / high / max`，其余不发档位 |
| [Kimi 千问部署](https://platform.qianwenai.com/docs/developer-guides/third-party-models/kimi) K3.1 Pro、K3 | 可开关 | `low / high / max`，仅 K3.1 Pro 另有 `medium` |
| K3.1 Pro Prime、在列 K2.6/K2.5；K2.7 Code | 前者可开关，Code 必开 | 不发档位 |
| [月之暗面直供](https://platform.qianwenai.com/docs/developer-guides/third-party-models/kimi-moonshot) `kimi/kimi-k3`、K3.1 Pro 及 Highspeed | 必开 | 仅 `max`，不外推到新版本 |
| [MiniMax 直供](https://platform.qianwenai.com/docs/developer-guides/third-party-models/minimax-minimaxi) M4、M3.1 Flash；M3；在列 M2 系列 | 依次为必开、可开关、必开 | 仅前两款有 `low / medium / high / xhigh / max` |
| [阶跃星辰](https://platform.qianwenai.com/docs/developer-guides/third-party-models/stepfun) Step 5、5 Preview、3.7 Flash | 必开 | `low / medium / high` |
| [Ling](https://platform.qianwenai.com/docs/developer-guides/third-party-models/antdigital)、[MiMo](https://platform.qianwenai.com/docs/developer-guides/third-party-models/mimo)、[Xing](https://platform.qianwenai.com/docs/developer-guides/third-party-models/xing)、[Unisound U2](https://platform.qianwenai.com/docs/developer-guides/third-party-models/unisound) | 可开关 | 不发档位；U2 只有示例，未据此推断完整枚举 |
| [听写 3.8 Omni Flash](https://platform.qianwenai.com/docs/developer-guides/speech/multimodal-speech) | 可开关，默认开 | `low / medium / xhigh`，默认 `xhigh` |
| 听写 3 Omni Flash；[3.5 Omni](https://platform.qianwenai.com/docs/resources/faq-text-generation) | 前者默认关闭、可切换；后者无开关 | 无档位，ASR 也不发思考参数 |

- **映射与例外**：`none` 用开关表示，兼容别名不重复展示。只在思考生效且档位有效时发 `reasoning_effort`，不混发 `thinking_budget`。MiniMax M3 用 `thinking.type=adaptive/disabled`，开启时用 `reasoning_split=true` 将推理过程与字幕分开；Unisound U2 用 `thinking.type=enabled/disabled`。无前缀 GLM 5.2/5.1/5 的通用 Chat 表与 GLM 专页不一致，采用后者逐型号的参数表。
- **目录与规则**：没有 `Reasoning` 标签不等于明确否定；只有精确规则能补足开关。`thinking:false`、空档位列表或已知思考输出不足 8192 时不发送思考参数。旧目录若将缺失标签记成否定，手动刷新一次，之后仍用本地缓存。
- **未核实的型号**：`kimi/kimi-k3.2-flash` 和 [`kimi/kimi-k2.8-preview`](https://platform.qianwenai.com/docs/models/kimi-k2-8-preview-by-moonshot) 未找到完整的千问 Chat 开关、档位约定。仅在目录证明可生成文本时按 `AUTO` 使用，不假定与 K3 相同。`qwen3.8-plus`、`MiniMax-M4`（无前缀）保留原规则，不视为已在北京目录核实。

## 停用型号

当前规则在 `QWEN` 中用两个 `disabled: true` 组停用 14 个完整 ID。第一组是指定开源型号：Qwen3.5 的 27B、35B-A3B、122B-A10B、397B-A17B，3.6 的 27B、35B-A3B，3.8 的 27B、2.4T-A95B，4 的 35B-A3B 和 DeepSeek R1 Distill Qwen 1.5B。第二组是[决策模型](https://platform.qianwenai.com/docs/api-reference/decision-model-api)、[两款深度研究](https://platform.qianwenai.com/docs/developer-guides/text-generation/deep-research)和[文档抽取](https://platform.qianwenai.com/docs/developer-guides/text-generation/document-understanding)。不要仅删除条目：有 `TG` 和文本模态的记录可能再次自动入选。此处没有按厂商、参数规模、名称子串或前缀屏蔽。

若只是不想推荐，改推荐数组即可。若要**从可选列表移除**一个型号，先从两个推荐数组移除该 ID，同时更新引用它的默认值和替代建议，再从原组拆出来，保留原平台和 ID，单列 `disabled: true`。不要同时声明 `language: true` 或 `audio`，移除原有 `controls`、时长、上下文、时间戳和预算覆盖等字段。

例如，假设要停用千问 3.1 文件转写、保留同组的 3.0，先从 `recommendations.QWEN.whisper` 移除 3.1，并将 `defaults.QWEN.whisper` 改为仍可用的型号，再用下列两个对象替换原 `FILE` 组（不要把外层数组嵌入 `models`）：

```json
[
  {"service": "QWEN", "ids": ["qwen-audio-3.0-asr-flash-filetrans"], "audio": "FILE"},
  {"service": "QWEN", "ids": ["qwen-audio-3.1-asr-flash-filetrans"], "disabled": true}
]
```

远程文件必须覆盖目标 APK 内置的全部 `平台 + ID`。内置音频型号仍启用时，不能删除或更换其 `audio` 协议。保留停用条目可兼容旧版 APK，也能防止型号被自动识别重新放行。恢复时用更高版本重新声明原协议和所需用途。已选型号失效时应用提示重选，不静默替换，也不会改写已排队任务的协议。

## 排查型号为什么没出现

按顺序查，避免把目录或协议问题误当作缺少规则：

1. **目录是否列出？** 核对平台、账号权限、地域和精确 ID。新上架的型号要在对应服务点「刷新列表」。规则不能添加目录中不存在的型号；列出也不代表实测推理成功。
2. **是否已被排除？** 停用、同一 ID 的能力信息冲突、明确不输出文本、纯翻译、语音合成、实时专用、向量或重排等型号不会因推荐而放行。目录明确否定音频输入时不能用于听写。
3. **是否符合下表？** 缺少部分字段时可由精确规则补充，但不能覆盖明确的能力冲突。表中的上限指模型输出 token 上限，未知值不因这一项被拒绝。
4. **是否已有精确规则限制用途？** 检查 `disabled`、`language`、`audio` 和是否误用同名的其他平台。仅添加到推荐数组不会增加用途。

| 用途 | 没有精确规则时如何识别 | 有规则后仍需注意 |
| --- | --- | --- |
| 独立翻译 | 都要明确文本输入和输出。Google 还要 `generateContent`；千问要 `TG` 且非 ASR；独立 DeepSeek 按文本模态判断 | 已知输出上限至少 8,192；Google 仍必须列出 `generateContent`；千问若返回了 `capabilities`，其中须含 `TG` |
| Google 听写 | `generateContent`、文本和音频输入、文本输出、流式及结构化输出均明确支持 | `generateContent` 必需，已知上限至少 16,384；不能明确否定文本输入、流式或结构化输出 |
| 千问多模态听写 | 明确文本和音频输入、文本输出、`Multimodal-Omni`，未否定流式 | 已知上限至少 8,192；不能明确否定文本输入或流式。若有能力列表，至少包含 `Multimodal-Omni` 或 `TG` |
| 千问文件或短音频 ASR | 不靠名字或 `ASR` 标签猜协议 | 必须有 `FILE` 或 `SHORT` 规则；若有能力列表，须含 `ASR` |

表中 Token 值为本次迁移的默认值，v2 按[平台默认值](#平台默认值)及型号覆盖计算。

## 校验与发布

### 修改前和发布前

1. 以最新已发布的完整 JSON 为起点。更新远端跟踪分支后，可用 `git show origin/main:Android/app/src/main/resources/kotone/model-rules-v2.json` 查看发布基线。首次发布若远端尚无 v2，先比对 v1 基线中的全部 ID、用途、原有 controls、停用和推荐顺序，核实 v2 内置文件；切勿把 v2 内容写到 v1 路径。核对差异，保留其他维护者新增的 ID 和参数。`version` 取高于已发布和目标客户端内置版本的整数，不复用旧号。
2. 文件必须是 UTF-8 标准 JSON，不加注释、尾逗号、重复键或未知字段。总大小不超过 **128 KiB**；新通道 `schema` 必须为 `2`（旧通道仍为 `1`）；`version` 范围 `1..2147483647`；`models` 允许 1–512 组，每组 1–128 个 ID，全文件不超过 2,048 个平台与 ID 组合。
3. 在含客户端源码的工作区，从**仓库根目录**执行：

```sh
(
  set -e
  for n in 1 2; do
    python3 -m json.tool "Android/app/src/main/resources/kotone/model-rules-v$n.json" >/dev/null
  done
  cd Android
  export GRADLE_USER_HOME="$HOME/.gradle"
  ./gradlew :app:testDebugUnitTest --no-configuration-cache \
    --tests 'com.nanahoshi.audioplayer.data.ModelRulesTest' \
    --tests 'com.nanahoshi.audioplayer.data.ModelRecommendationsTest' \
    --tests 'com.nanahoshi.audioplayer.data.QwenThinkingTest' \
    --tests 'com.nanahoshi.audioplayer.data.CloudModelCatalogTest' \
    --tests 'com.nanahoshi.audioplayer.data.ModelPolicyTest' \
    --tests 'com.nanahoshi.audioplayer.data.QwenAudioProtocolTest' \
    --tests 'com.nanahoshi.audioplayer.data.QwenChunkSessionTest' \
    --tests 'com.nanahoshi.audioplayer.data.Gemini*'
)
```

语法检查不能替代应用校验。新代码的单测校验 v2，不是 v1 客户端兼容性证明；若改动 v1，另在对应旧版源码与测试环境校验该文件。上面的单测会读取本地资源，验证规则解析、推荐、目录筛选和更新逻辑，不调用收费模型。**本地测试用的是修改后的内置文件**，仍需与已发布版本逐项比对 ID 和音频协议，防止新 APK 能读、旧 APK 拒收。改动协议或请求字段时，另按[相关测试清单](testing.md#云端模型目录与千问分片回归)补充用例；安装设备、真实推理需另获授权。

### 单独发布并验收

1. 获得发布授权后，从最新 `origin/main` 创建独立工作树，按目标通道复制已通过测试的 JSON 并单独提交。推送前用 `git log --oneline origin/main..HEAD` 和 `git diff --name-status origin/main HEAD` 核对，应该只有一个提交，且只改 `Android/app/src/main/resources/kotone/model-rules-v2.json`。若仅维护旧 APK，以下命令的文件名也相应换成 v1。两代分别验证线上文件。本地有其他未推送提交时，**只暂存 JSON 仍可能连带推送历史提交**。只做快进更新；远端变化则重新核对，不强推。
2. 发布到 `nanahoshi114/Kotone` 的 `main` 后，仍在仓库根目录核对应用实际读取的文件。以下命令不带平台密钥，不跟随重定向：

```sh
(
  set -e
  file=Android/app/src/main/resources/kotone/model-rules-v2.json
  copy=$(mktemp)
  trap 'rm -f "$copy"' EXIT
  http_code=$(curl -q -sS --max-time 5 -o "$copy" -w '%{http_code}' \
    "https://raw.githubusercontent.com/nanahoshi114/Kotone/main/$file")
  printf 'HTTP %s\n' "$http_code"
  test "$http_code" = 200
  cmp "$file" "$copy"
  echo "线上文件与本地一致"
)
```

3. 在支持相应字段的应用中，进入「设置 → 听写和翻译 → 模型 → 刷新列表」。检查弹窗顶部规则版本、两种用途的可选项和推荐顺序。缺席的推荐不应出现，选中项不应被替换。重开列表应复用缓存。若要验证真实升级，用内置版本低于线上版本的兼容客户端；同版本只能验证读取，不能证明覆盖成功。

## 回退与排错

**回退内容，不回退版本号。** 例如 v2 通道的内容版本 6 推荐顺序有误，用版本 7 恢复版本 5 的顺序，保留其他变更。若版本 6 已随 APK 增加型号，版本 7 要保留其 ID，必要时标记停用。直接还原到版本 5、删除远程文件或同版本重新上传，都不会撤销已缓存的版本 6。

| 现象 | 检查与处理 |
| --- | --- |
| GitHub 已改，应用仍显示旧版 | 规则只在首次获取目录或主动刷新时并行检查。版本相同不重写，较低版本不会安装。检查是否发布到正确分支、Raw 内容是否更新，以及平台目录是否完整获取 |
| 提示继续使用本机规则 | 独立匿名 GET 限时 5 秒，只收 HTTP 200，不带业务凭据或 Cookie，不跟随重定向。检查大小、编码、字段、推荐引用和内置 ID 覆盖。未知字段会使不支持该字段的旧客户端拒绝整版 |
| 规则下载成功，目录请求失败 | 仅当目录所有分页成功、请求仍属于当前配置时才接纳更新。失败保留原目录；成功的空目录会替换旧结果。反过来，仅规则失败不阻止目录用本机规则刷新 |
| 另一个平台的列表没有变化 | 规则全局共用；目录按平台、服务地址和密钥隔离。有能力证据的缓存会在下次读取时重新筛选，旧缓存或新上架型号需手动刷新对应目录 |
| 型号可选但调用失败 | 目录查询不做推理探测。核对真实调用权限、响应结构和参数支持。新协议、字段类型、鉴权方式、请求地址或提示词不能通过规则下发，须修改客户端 |

**要扩展规则格式时**，先让客户端能解析和执行新字段，再发布依赖它的规则。继续服务旧 APK 时保留原 JSON 格式、缓存键和 URL；将来再加不兼容字段须另开通道，不可只改 `schema`。

### 源码入口

- [ModelPolicy.kt](../app/src/main/java/com/nanahoshi/audioplayer/data/ModelPolicy.kt)：平台默认、历史兼容映射、文件和分片参数的范围与跨字段校验。
- [ModelRules.kt](../app/src/main/java/com/nanahoshi/audioplayer/data/ModelRules.kt)：`RuleBook.parse` 校验格式，`update` 对比内置规则，`ModelRules.install` 决定是否保存。
- [CloudModelCatalog.kt](../app/src/main/java/com/nanahoshi/audioplayer/data/CloudModelCatalog.kt)：`evidence` 读取目录，`ModelFacts.classify` 筛选用途，`ModelCatalog.stored` 重算缓存。
- [CloudModelPicker.kt](../app/src/main/java/com/nanahoshi/audioplayer/ui/settings/CloudModelPicker.kt)：`CatalogRequests.open` 协调刷新，`pickerChoices` 排序。
- [TranslatePlatforms.kt](../app/src/main/java/com/nanahoshi/audioplayer/data/TranslatePlatforms.kt)、[TranslateClient.kt](../app/src/main/java/com/nanahoshi/audioplayer/data/TranslateClient.kt)、[GeminiApiSupport.kt](../app/src/main/java/com/nanahoshi/audioplayer/data/GeminiApiSupport.kt)、[QwenAudioProtocol.kt](../app/src/main/java/com/nanahoshi/audioplayer/data/QwenAudioProtocol.kt)：核对真正发送的参数和听写请求。

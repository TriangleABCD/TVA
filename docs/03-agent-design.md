# 03. TVA Agent 引擎与 6 大能力详细设计

> **设计哲学**：TVA 内置的不是“万能通用聊天机器人”，而是一个**高确定性、有界步数、工具驱动、低 Token 消耗的垂直影视 Agent**。能用确定性规则和代码解决的绝不浪费大模型 Token，把 LLM 用在刀刃上（语义推理、模糊匹配、内容清洗、字幕润色、DOM 解析修复）。

---

## 1. 模型接入与双模型路由（LLM Provider Layer）

* **通用协议**：原生兼容标准 **OpenAI Chat Completions API**（含 `tools` / `tool_choice`、`response_format: json_object`、SSE 流式输出），一次对接即可支持 DeepSeek、OpenAI、Gemini (OpenAI 兼容端点)、通义千问、智谱、硅基流动、OpenRouter 以及局域网 Ollama。
* **双模型智能路由（省钱 + 提速）**：
  * **Fast 模型（默认主力，如 `deepseek-chat` / `gemini-flash`）**：负责模糊片名推理、场景荐片、防剧透伴看、源清洗分类、字幕批量精翻、广告段识别。要求延迟低（TTFT < 1.5s）、单价极低。
  * **Smart 模型（可选高级槽位，默认复用 Fast）**：专门用于 **QuickJS 小爬虫自愈** 和复杂配置诊断，提升代码修复一次通过率。
* **无 Key 降级**：未配置 API Key 时，TVA 依然是一款完整流畅的现代原生 TVBox 播放器，所有基础播放、手动导入源、确定性规则剪枝与测活均正常工作。

---

## 2. 端侧轻量 Agent Runtime 架构

用纯 Kotlin 协程实现一个极简、可控的 ReAct Tool-Calling 引擎（核心代码 < 400 行，无第三方重框架依赖）：

```kotlin
// 核心状态流（驱动 TV 灵动胶囊与手机 TemPad 日志面板）
sealed interface AgentEvent {
    data class Thinking(val summary: String) : AgentEvent
    data class ToolStarted(val toolName: String, val displayLabel: String) : AgentEvent
    data class ToolFinished(val toolName: String, val success: Boolean, val brief: String) : AgentEvent
    data class StreamingDelta(val text: String) : AgentEvent
    data class StructuredResult<T>(val payload: T) : AgentEvent
    data class Failed(val reason: String, val recoverable: Boolean) : AgentEvent
}
```

### 运行时硬性护栏（Guardrails）
1. **步数上限**：每个 Workflow 设定严格 `maxSteps`（寻源最多 8 步，搜片最多 4 步，伴看最多 2 步，爬虫修复最多 5 步），防止死循环烧干 API 额度。
2. **超时与取消**：绑定 Compose/ViewModel 生命周期或后台 WorkManager，用户按返回键或超时立即取消协程与底层 HTTP 请求。
3. **工具白名单隔离**：每个场景 Workflow 只能访问自己声明的 Tool 子集（例如“防剧透伴看”绝对不能调用“修改源配置”工具）。
4. **消费透明**：本地统计每次任务消耗的 `prompt_tokens` / `completion_tokens`，在 TemPad 和设置页展示本月估算用量并支持设定每日预算上限。

---

## 3. 端侧 Tool Registry（工具清单）

| 工具名 | 所属引擎 | 功能描述 |
| --- | --- | --- |
| `fetch_candidate_indexes` | `:engine:tvbox` | 从用户配置/公开可配置的源导航索引或搜索 API 抓取候选 TVBox JSON / M3U 链接 |
| `fetch_and_parse_config` | `:engine:tvbox` | 拉取指定 URL，解析并校验其是否为合法的 TVBox JSON 或 CMS 站点集合 |
| `probe_site_health` | `:engine:playback` | 对站点执行“首页分类 → 关键词搜索 → 详情页 → 播放流 L1/L2 探针”全链路验活，返回健康分与首帧耗时 |
| `commit_timeline_snapshot` | `:core:database` | 将验证通过的站点集合保存为新的「神圣时间线」快照并应用生效 |
| `rollback_timeline_snapshot` | `:core:database` | 回滚至上一版稳定快照 |
| `search_active_sources` | `:engine:tvbox` | 在本地已验活源中并发搜索指定片名，返回聚合去重后的可播候选 |
| `fetch_media_metadata` | `:core:network` | 查询 TMDB / 豆瓣公开元数据（规范片名、年份、海报、简介、演职员表） |
| `get_playback_context` | `:engine:playback` | 读取当前播放影片元信息、季/集号、播放时间戳 `positionMs` |
| `read_subtitle_window` | `:engine:playback` | 读取当前影片在 `[t - window, t]` 时间窗内的字幕文本（**硬性截断 `t` 之后的内容，物理级防剧透**） |
| `fetch_sanitized_dom` | `:core:network` | 拉取目标影视网页并用 Jsoup 剥离 script/style/SVG/广告噪音，压缩至 < 4KB 骨架 DOM |
| `test_quickjs_spider` | `:engine:tvbox` | 在受限 QuickJS 沙箱里运行候选 JS 爬虫并执行 3 项自动断言测试 |
| `save_quickjs_spider` | `:core:database` | 仅当断言全部通过后，持久化新版本 JS 爬虫并保留旧版本备份 |

---

## 4. 六大核心 Agent 工作流详细设计

### 工作流 1：自动寻源 & 真·起播探针（F0 · 神圣时间线维护）
* **触发时机**：① 用户点击「一键寻源体检」；② 后台周期巡检发现活跃源可用率 < 40%；③ 搜索/播放连续 3 次全部失败。
* **执行流水线**：
  1. **候选发现**：调用 `fetch_candidate_indexes`（读取用户可自定义的公开 GitHub 列表/订阅聚合页/联网搜索接口）收集候选链接，由 LLM 过滤掉明显过期（如两年前死链）、广告引流或格式无关的条目，挑出 Top 5~10 候选。
  2. **并发验活（核心）**：对候选配置里的站点执行并发真机级探针：
     * 步骤 A：校验首页/分类接口响应时间与返回条目数。
     * 步骤 B：用固定热门片名抽样发起搜索，确认返回有效详情页。
     * 步骤 C：抽取 1~2 条播放地址，调用 `PlaybackProbe` 探测真实 HTTP/m3u8 分片可达性、首帧延迟 `ttffMs` 与分辨率。
  3. **综合健康分计算（确定性公式）**：
     $$\text{Score} = 0.35 \times \text{PlaySuccessRate} + 0.25 \times \text{SpeedScore} + 0.20 \times \text{ResolutionScore} + 0.20 \times \text{CleanlinessScore}$$
  4. **原子提交与回滚**：仅当新方案健康分 **严格高于** 当前配置（或当前源已不可用）时，调用 `commit_timeline_snapshot` 原子切换，并通过 L1 状态胶囊通知用户。

### 工作流 2：模糊记忆搜片 & 非空气场景荐片（F1）
* **模糊搜片**：
  1. 用户输入自然语言描述（如“男主被困在火星种土豆的电影”）。
  2. LLM 结构化输出 Top 3 候选标准中/英文片名与年份（JSON Schema）。
  3. 并行调用 `search_active_sources` 检索所有活跃源，并用 `PlaybackProbe` L1 快速预检首条线路。
  4. 合并 `fetch_media_metadata` 海报与评分，直接返回原生大屏卡片；焦点自动落在可播最高清项。
* **非空气场景荐片**：
  1. 用户点击场景胶囊（如 `⏱ 90分钟轻松下饭`）或在 TemPad 输入偏好。
  2. 结合 Room 中的**观影历史**（自动排除已看过影片），让 LLM 生成 12~15 部候选片单（含 15 字内大屏推荐理由）。
  3. 后台并发调用 `search_active_sources` 过滤掉“当前源搜不到或验活失败”的影片。
  4. **仅向大屏输出 6~8 部“100% 当下点开即播”的影片海报墙**，彻底杜绝“空气片单”。

### 工作流 3：防剧透伴看问答（F2 · Pause & Ask）
* **防剧透双保险机制**：
  1. **数据层物理隔离**：`read_subtitle_window` 工具代码层强制只读取 `cue.endTimeMs <= currentPositionMs` 的字幕，**绝不把后续时间轴文本送进 Prompt**。
  2. **Prompt 层强约束**：System Prompt 明确传入 `当前进度：第 S 季 第 E 集 MM:SS`，硬性规定“只能讨论该时间点及之前已揭晓的剧情，若用户问题涉及后续反转，必须回答‘此处涉及后续剧情，已为你开启防剧透保护’”。
* **大屏友好输出协议**：强制 JSON 输出：
  ```json
  {
    "answer": "不超过 120 字的精炼核心回答，最多分 3 行。",
    "followUpChips": ["他和主角第一季有什么过节？", "再回顾一下本集开头的线索"]
  }
  ```

### 工作流 4：源清洗（剪枝） & 无缝换源续播（F3）
* **两级剪枝管道（低成本高精度）**：
  * **L1 确定性规则剪枝（0 Token，毫秒级）**：正则过滤 `TC`/`TS`/`枪版`/`抢先版`/`CAM`/`清晰版(低分辨率)`、黑名单赌博水印域名与广告切片特征（如 m3u8 中异常插入不同域名的独立 `.ts` 广告分片）。
  * **L2 LLM 辅助判别（仅对模糊/新站触发并缓存域名信誉）**：针对标题混乱、真假画质难辨或疑似挂羊头卖狗肉的搜索结果，让 Fast 模型批量清洗归类并记住该站点信誉分，避免重复调用。
* **无缝换源时间线同步**：播放报错/卡顿触发自动切线 → 读取两路源字幕（若均有），选取当前时刻前后 3 句台词做归一化文本匹配算出时间偏移 $\Delta t$ → 精准 `seekTo(t + Δt)`。

### 工作流 5：AI 字幕双语精翻 & 中插广告跳过（F4）
* **上下文语境精翻**：
  1. 解析外挂 SRT/ASS/VTT 字幕文件，按每批 **40 条台词**切片（同时附带前 5 条已译台词作为上下文 + 一份动态维护的「专有名词/人名对照表 Glossary」，确保全剧人名不飘移）。
  2. 优先翻译“当前播放时间点之后最近的 2 个分片”（实现**边看边译、5 秒内就能看到 AI 精翻双语字幕**），剩余分片后台低并发补全。
  3. 全量结果按 `(mediaKey, subtitleHash, targetLang)` 存入 Room 缓存，同一集绝不重复花钱。
* **中插口播广告跳过**：
  * 扫描当前集字幕文本，先用规则初筛“高概率商业广告关键词/品牌口播段”，再将疑似片段（前后各 20 秒字幕带时间戳）交给 Fast 模型确认起止时间 `[adStartMs, adEndMs]`。
  * 播到 `adStartMs` 自动 `seekTo(adEndMs)`，右上角弹胶囊提示；若误跳，5 秒内按遥控器 **返回键** 立刻回跳并记录负反馈。

### 工作流 6：QuickJS 小爬虫自愈（F5）
* **安全前提**：仅作用于 QuickJS 站点脚本；沙箱禁用本地文件读写、禁用任意系统调用、仅允许访问该站点所属白名单域名。
* **自愈闭环**：
  1. **故障捕获**：某常用 JS 站点连续 3 次解析返回空列表或抛出 Selector 异常 → 触发后台自愈任务（同一站点 24 小时内最多尝试 1 次，防反复刷 Token）。
  2. **骨架 DOM 采集**：调用 `fetch_sanitized_dom` 获取目标站点首页/搜索页/详情页的精简 HTML 骨架。
  3. **定向补丁生成**：将旧 JS 脚本 + 报错信息 + 新 DOM 骨架交给 Smart 模型，要求只输出修复后的标准 TVA JS Spider 代码。
  4. **三项强制断言（沙箱评测）**：在 `test_quickjs_spider` 中自动验证：
     * 断言 1：`homeContent()` 返回分类与推荐影片数 ≥ 5；
     * 断言 2：`searchContent("测试关键词")` 返回结构合法结果 ≥ 1；
     * 断言 3：`detailContent()` + `playerContent()` 提取的 URL 通过 `PlaybackProbe` 探测。
  5. **严格采纳与回滚**：3 项全绿才调用 `save_quickjs_spider` 热更新并留存旧版备份；任一项失败则直接丢弃补丁并标记该站待人工处理。

---

## 5. 隐私与安全设计

* **密钥安全**：用户 API Key 仅存放在本机 Android Keystore 加密存储中，除直接发往用户配置的模型端点外，绝不上传至任何第三方服务器。
* **局域网访问鉴权**：TemPad 局域网网页启用一次性 6 位配对码 / 二维码内嵌短时 Token，防止同 Wi-Fi 下其他设备误改配置。
* **内容合规边界**：源码与默认安装包完全空壳，不包含任何内置盗版资源站或第三方聚合源链接。

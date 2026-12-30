<div align="center">

<img src="app/src/main/res/drawable/tv_banner.png" alt="TVA — TV Agent Banner" width="520" />

# TVA — TV Agent

**面向 Android TV 的原生 AI 影视聚合播放器 · 自动找源 · 语音搜片 · 热门短剧 · 高清直播**

[![Platform](https://img.shields.io/badge/Platform-Android%20TV%20(API%2026%2B)-3DDC84?logo=android&logoColor=white)](https://developer.android.com/tv)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Jetpack Compose](https://img.shields.io/badge/UI-Jetpack%20Compose-4285F4?logo=jetpackcompose&logoColor=white)](https://developer.android.com/jetpack/compose)
[![Media3](https://img.shields.io/badge/Player-Media3%20ExoPlayer%201.8-F59E0B)](https://developer.android.com/media/media3)
[![AI](https://img.shields.io/badge/AI-DeepSeek%20%2F%20OpenAI%20Compatible-0EA5E9)](https://platform.deepseek.com/)
[![License](https://img.shields.io/badge/License-MIT-green.svg)](LICENSE)

*名字灵感致敬漫威「时间变异管理局 / Time Variance Authority」：让家里的大屏观影体验始终在线、不折腾。*

</div>

---

## 为什么做 TVA？

传统开源电视影视软件（TVBox 及其衍生版）功能强大，但日常给家人用时常遇到几个高频痛点：

| 常见痛点 | TVA 的解法 |
| --- | --- |
| **片源隔几个月就失效**，到处找链接、逐个粘贴试播 | 内置轻量 **AI Agent**：只需配一个 OpenAI 兼容 API Key（推荐 DeepSeek），自动检索、实测起播、测速打分、快照备份与一键回滚 |
| **垃圾源与硬广泛滥**，搜一部剧冒出几十条枪版/水印源 | **智能过滤排序**：自动识别并隐藏低质/广告线路，优先选中高清直连源，播放异常自动切备用线路 |
| **遥控器打字极其痛苦**，系统输入法难用、语音键被厂商劫持 | **内置电视 26 键键盘 + 首字母实时联想**（如 `LLDQ` →《流浪地球2》）+ **确定键触发 DeepSeek 官方语音搜片** + 手机扫码语音备用 |
| **HLS 快进卡死 / 退出重进仍转圈** | 深度加固 **Media3 HLS 管道**：容忍高频 `#EXT-X-DISCONTINUITY` 切片、550ms 连续快进防抖、6 秒停滞自动重建解码管道、绝不保存未渲染画面的卡死进度 |
| **遥控器操作繁琐、家人学不会** | 遵循 **7 键极简遥控器交互**（仅依赖 `↑ ↓ ← → 确定 返回 菜单`），大图标首页 + 全程通俗中文，零专业术语 |

---

## 界面预览

| 首页大图标功能坞与精选片墙 | 电视 26 键键盘 + 首字母联想 + DeepSeek 语音搜片 |
| :---: | :---: |
| ![首页界面](docs/screenshots/01-home.png) | ![搜片与语音](docs/screenshots/02-search-voice.png) |

| 热门短剧专区（多源聚合去重 + 分类频道） | 高清电视直播（多线路合并 + 频道抽屉） |
| :---: | :---: |
| ![热门短剧](docs/screenshots/03-short-drama.png) | ![电视直播](docs/screenshots/04-live-tv.png) |

| 播放器控制浮层（AI 伴看 / 字幕 / 跳过广告 / 短剧连播） | 独立观看历史与一键续播 |
| :---: | :---: |
| ![播放器浮层](docs/screenshots/05-player-overlay.png) | ![观看历史](docs/screenshots/06-watch-history.png) |

---

## 核心特性

### 1. 智能片源管理与自愈 Agent
- **一键找源与实测验证**：并发拉取并解析 CMS JSON/XML 接口，真实探测播放流连通性与首帧延迟，自动淘汰失效源与广告线路。
- **AI 联网自动寻源**：内置 `web_search` / `web_fetch` 工具链，由大模型自行检索、验证并生成可用配置快照。
- **快照备份与一键回滚**：每次换源自动留档历史版本，换坏随时一键恢复。
- **QuickJS 规则自愈（支持 Diff 审核）**：支持在手机伴侣页可视化查看 AI 生成的规则修复补丁，确认后再应用。

### 2. 专为客厅遥控器打造的极速搜片
- **内置 6×6 电视网格键盘（`A-Z` + `0-9`）**：彻底告别笨重的系统输入法弹窗。
- **拼音首字母实时联想**：输入 `LLDQ`、`MCDJJ` 等首字母即刻联想热门影视片名，点一下直接全源并发搜片。
- **DeepSeek 官方语音搜片（免额外密钥）**：直接复用你已配置的 DeepSeek API Key 调用官方 `POST /v1/tools/asr` 接口；通过遥控器**确定键**调用电视远场麦克风录音（绕开系统对物理语音键的劫持），并附带实时音量跳动条与手机扫码语音备用通道。
- **AI 模糊剧情搜片 & 场景荐片**：忘了片名直接说“男主被困在火星种土豆的电影”，AI 自动推理片名并在你当前片源里实测可播后呈现（拒绝“空气推荐”）。

### 3. 热门短剧专区与刷剧体验
- **自动发现原生短剧源**：扫描当前可用片源中的短剧 / AI 短剧分类并按片名与海报自动去重，提供「全部热播 / AI短剧 / 逆袭 / 甜宠 / 战神 / 古风 / 穿越 / 悬疑 / 都市」频道筛选与「仅搜短剧」模式。
- **百集分段选集 & 遥控器刷剧**：超过 30 集自动分段（`1-30 集`、`31-60 集`…），短剧播放中支持 **↑ / ↓ 键直接切上一集/下一集**、左/右键 10 秒快进退、每集结束自动连播。

### 4. 高清电视直播（IPTV + EPG）
- 支持标准 M3U / TXT 直播源自动合并同名多线路，后台智能清洗失效源；
- 直播播放中支持 **↑ / ↓ 键秒换台**、**左/右键切线路**、单路黑屏或断流自动无缝切备用线路，内置频道抽屉与 EPG 节目单。

### 5. 观影增强与 Media3 播放加固
- **零密钥自动检索字幕 & AI 双语精翻**：起播时后台静默匹配外挂字幕（默认不叠盖内嵌中字，按需一键开启），支持多份候选字幕切换、±0.5 秒时间轴微调与 AI 双语精翻。
- **防剧透 AI 伴看问答**：按确定/菜单键呼出「AI 伴看问答」，仅基于当前已看进度结合字幕上下文回答人物关系与前情回顾，严防剧透。
- **中插广告自动跳过**：自动识别并跳过片中口播广告，5 秒内按返回键可一键回看。
- **深度加固的 HLS 快进引擎**：启用 `FLAG_DETECT_ACCESS_UNITS | FLAG_ALLOW_NON_IDR_KEYFRAMES` + `SeekParameters.CLOSEST_SYNC` + 硬解失败自动回退软解 + 550ms 快进防抖 + 6 秒停滞自动软重建解码管道，彻底解决国内 CMS 切片快进卡死与进度污染问题。
- **详情页可折叠聚焦简介**：长简介默认折叠 3 行，光标移至简介块按确定键平滑展开/收起，且焦点回到顶部区域时自动平滑回顶，避免长选集列表遮挡封面与简介。

### 6. 局域网手机伴侣页（TemPad）
- 电视端内置轻量级 HTTP 服务（默认端口 `9527`），手机与电视在同一 Wi-Fi 下扫码即开，无需安装额外手机 App：
  - 手机快速填写与测试 DeepSeek / SiliconFlow / OpenAI 兼容 API Key（密钥仅保存在电视本地）；
  - 手机输入片源订阅链接、推送搜索词、推送外挂字幕文件、查看与审核 AI 修复补丁。

---

## 快速上手（30 秒完成配置）

1. **安装到电视 / 电视盒子**：将编译好的 APK 通过 U 盘、局域网传输或 `adb install` 安装到 Android TV（Android 8.0 / API 26 及以上）。
2. **扫码配置 AI 密钥（可选，但强烈推荐）**：打开右上角「📱 手机与AI设置」，用手机微信或浏览器扫描屏幕二维码，填入你的 **DeepSeek API Key**（或任意 OpenAI 兼容接口）并保存。
3. **开始看片**：
   - 点右上角「📡 片源管理」→「一键自动找片源」或「AI 联网找源」；
   - 或直接进首页「📺 电视直播」「🔥 热门短剧」「🔍 搜片 / 语音」开始体验。

### 7 键遥控器操作速查

| 场景 | 按键 | 功能 |
| --- | --- | --- |
| **全局** | `↑ ↓ ← →` / `确定` / `返回` | 移动焦点 / 确认 / 返回上一页（首页连按两次返回退出） |
| **影视播放中** | `←` / `→` | 快退 / 快进 15 秒（短剧 10 秒，连续按自动防抖合并） |
| **影视播放中** | `确定` / `菜单` | 打开/收起播放控制浮层（换线路、选集、字幕、倍速、AI 伴看） |
| **短剧播放中** | `↑` / `↓` | 直接切换上一集 / 下一集 |
| **电视直播中** | `↑` / `↓` | 秒切上一频道 / 下一频道 |
| **电视直播中** | `←` / `→` | 切换当前频道备用线路 |
| **电视直播中** | `确定` / `菜单` | 打开频道列表抽屉 / 直播源设置 |

---

## 项目架构

采用清晰的 **9 模块 Kotlin + Gradle 多模块架构**（`compileSdk = 36` / `minSdk = 26` / JVM 17）：

```text
TVA/
├── app/                     # Android TV 主应用（Compose UI、导航、ViewModel、语音录制）
├── core/
│   ├── model/               # 跨模块纯数据模型（影视、直播、字幕、Agent 状态）
│   ├── network/             # OkHttp 客户端、协程可取消请求与网络配置
│   ├── database/            # Room 持久化（源配置快照、观看历史、直播源、爬虫缓存）
│   └── designsystem/        # TVA 深色大屏主题、焦点放大动效与电视专用组件
├── engine/
│   ├── tvbox/               # CMS JSON/XML 聚合引擎、QuickJS 运行时、健康度探针、源剪枝器
│   ├── playback/            # 加固版 Media3 ExoPlayer 工厂、SRT 字幕解析器
│   └── agent/               # OpenAI 兼容客户端、DeepSeek ASR、首字母联想、自动搜字幕、各类 AI 工作流
├── companion/
│   └── tempad/              # 电视端嵌入式局域网 Web 服务器与手机伴侣前端页面
└── docs/                    # 完整产品定义、技术架构、Agent 设计文档与界面截图
```

更详细的设计文档可查阅 [`docs/`](docs/) 目录：
1. [产品定义与大屏交互设计](docs/01-product-and-ux.md)
2. [客户端技术架构与模块划分](docs/02-architecture.md)
3. [TVA Agent 引擎与核心能力设计](docs/03-agent-design.md)
4. [分阶段开发路线图与里程碑](docs/04-roadmap-and-milestones.md)

---

## 本地编译与开发

### 环境要求
- **JDK 21**（或 JDK 17+）
- **Android SDK**（`compileSdk 36`，`build-tools 36.x`）

### 编译调试包与运行单元测试

```bash
git clone git@github.com:TriangleABCD/TVA.git
cd TVA

# 运行全模块单元测试
./gradlew :engine:tvbox:testDebugUnitTest :engine:playback:testDebugUnitTest :engine:agent:testDebugUnitTest :app:testDebugUnitTest

# 构建 Debug APK（产物位于 app/build/outputs/apk/debug/app-debug.apk）
./gradlew :app:assembleDebug
```

### 构建签名正式包（Release APK）

在项目根目录创建 `signing.properties`（该文件及 `*.jks` 已在 `.gitignore` 中排除，请勿提交到仓库）：

```properties
storeFile=your-release.jks
storePassword=YOUR_STORE_PASSWORD
keyAlias=your-alias
keyPassword=YOUR_KEY_PASSWORD
```

然后执行：

```bash
./gradlew :app:assembleRelease
```

---

## 合规与免责声明

1. **本项目为纯开源技术学习与研究项目**，本质为 Android TV 空壳播放器、本地网络请求调度工具及大模型 Agent 端侧实践示例。
2. 项目源码与仓库中**不包含、不托管、不存储任何受版权保护的影视资源、视频流或第三方私密接口**；所有数据源与大模型 API Key 均由用户自行在本地设备配置与管理，密钥仅保存在设备本地，绝不上传至除用户所配置模型服务商外的任何第三方服务器。
3. 请勿将本项目用于任何违反当地法律法规或侵犯第三方知识产权的用途，使用本项目产生的一切后果由使用者自行承担。

---

## License

本项目采用 [MIT License](LICENSE) 开源。欢迎提交 Issue 与 Pull Request 一起完善！

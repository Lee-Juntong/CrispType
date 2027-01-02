<div align="center">

<img src="docs/brand-logo.png" width="112" height="112" alt="轻言 CrispType Logo" />

# 轻言 CrispType

**端侧优先 · 数据去向 100% 透明的 Android 8.0–16 全机型中英双语与离线大模型语音输入法**  
*On-Device-First, Data-Transparent Bilingual (CN/EN) & Offline Streaming-ASR Keyboard for All Android 8.0–16 Phones*

[![Latest Release](https://img.shields.io/github/v/release/Lee-Juntong/CrispType?style=flat-square&logo=github&label=Release&color=2563EB)](https://github.com/Lee-Juntong/CrispType/releases/latest)
[![Direct Download](https://img.shields.io/badge/Download-Latest%20APK-1D4ED8?style=flat-square&logo=android&logoColor=white)](https://github.com/Lee-Juntong/CrispType/releases/latest/download/CrispType-android-arm64-latest.apk)
[![Platform](https://img.shields.io/badge/Android-8.0--16%20(arm64--v8a)-059669?style=flat-square&logo=android&logoColor=white)](#下载与安装)
[![Website](https://img.shields.io/badge/Website-crisptype.exusiai.uk-0EA5E9?style=flat-square)](https://crisptype.exusiai.uk/)
[![Zero Telemetry](https://img.shields.io/badge/Privacy-Zero%20Telemetry%20%2F%20No%20Relay-10B981?style=flat-square)](#数据去向架构)
[![License: MITNC-1.1](https://img.shields.io/badge/License-MITNC--1.1%20(MIT%20%2B%20No%20Capture)-F59E0B?style=flat-square)](LICENSE)

**简体中文**：[设计初衷](#为什么做轻言) · [数据去向架构](#数据去向架构) · [v2.6 核心特性](#核心特性) · [7 档离线语音](#7-档端侧离线语音矩阵) · [下载与构建](#下载与安装) · [许可证](#许可证)  
**English**: [Why CrispType](#why-crisptype) · [Data-Flow Architecture](#data-flow-architecture) · [v2.6 Key Features](#key-features) · [7-Tier Offline ASR](#7-tier-on-device-asr-matrix) · [Install & Build](#installation--reproducible-build) · [License](#license)

</div>

## 为什么做轻言

日常使用手机输入法时，用户往往面临两难：绑定单一超级应用的输入法受限于特定宿主生态；而传统商业联网输入法普遍带有后台遥测、云端词频画像与黑盒语音上传，用户无从确认自己的按键记录与麦克风音频究竟流向了哪里。

**轻言（CrispType）的目标很纯粹：做一款兼容所有 Android 8.0 – Android 16（`arm64-v8a`）手机、不绑定任何应用或单一手机厂商系统生态、端侧算力拉满、且让用户 100% 看清每一字节数据去向的独立跨应用输入法。**

| 核心维度 | 轻言 CrispType `v2.6.1` | 传统商业联网输入法 | 单一生态绑定输入法 |
| :--- | :--- | :--- | :--- |
| **系统与机型兼容** | **全系 Android 8.0 – Android 16 (`arm64-v8a`) 手机通用**（自适应手势底栏与屏幕圆角） | 通用安卓，但后台常驻服务较重 | 通用安卓，但强绑定单一应用账号 |
| **按键、上下文与词频** | **100% 留存本机应用沙箱**，端侧光标上下文语义消歧 + SAF `.zip` 离线备份 | 默认同步云端账号体系与行为画像 | 依附宿主生态云端同步 |
| **语音识别主引擎** | **79MB–2.24GB 7 档本地离线大模型** + 中文语音智能免句号 + 退格改词本机热词进化 | 强依赖厂商私有云端语音服务 | 强依赖平台自有云端服务 |
| **双语词库与双拼** | **189.7 万全领域现代词条 + 42.0 万对话二元语法** + **56 字符单缓冲中英混输** + **5 大双拼** | 依赖云端长句联想 | 双拼与高阶极客定制受限 |
| **密码填充与剪贴板** | **Android 11+ 原生内联自动填充** + `EXTRA_IS_SENSITIVE` 密码零留存 | 剪贴板常驻留存且权限繁杂 | 系统密码库联动与定制有限 |
| **可选云端 / 端侧小模型** | **默认关闭**；开启仅直连**用户自备 API 或本机回环小模型**，零中转服务器 | 经由厂商中转服务器闭源处理 | 锁定单一平台接口，不可自配 |
| **数据去向可审计** | 内置**实时数据去向账本**与全量公开源码 | 闭源黑盒，无法验证外发内容 | 闭源黑盒，无法自主审计 |

## 数据去向架构

轻言不包含任何官方后台服务器、统计 SDK 或崩溃上报组件。所有输入行为与网络边界严格遵循以下架构：

```mermaid
flowchart LR
    subgraph Device["📱 手机本机应用沙箱 (默认 100% 闭环 · 0 字节外发)"]
        KB["全拼 / 5 大双拼 / 56 字符中英混输<br/>189.7 万 mmap 词库 & 端侧上下文语义消歧"]
        AUTO["Android 11+ 系统内联自动填充<br/>敏感剪贴板防留存 & 验证码快填"]
        MIC["麦克风 16kHz 收音<br/>常驻内存 Silero-VAD"]
        ASR["端侧 Sherpa-ONNX 推理<br/>79MB ~ 2.24GB 离线大模型 & 中文免句号"]
        STATS["本地输入统计看板 & SAF 备份<br/>字数 · 语速 · 中英占比 · 端侧率"]
        KB --> STATS
        AUTO --> KB
        MIC --> ASR --> STATS
    end

    subgraph PublicReadOnly["🌐 公开只读资源源 (单向下载 · 不携带个人数据)"]
        MODELS["HuggingFace / ModelScope<br/>离线语音模型权重"]
        HOT["GitHub 开源词表<br/>现代增量新热词 (.dict.yaml)"]
    end

    subgraph UserOwnedAPI["🔑 用户自备直连 API / 本机回环 (默认关闭 · 零第三方中转)"]
        CLOUD["阿里云百炼 / 硅基流动 / Groq<br/>或本机 127.0.0.1 端侧小模型 (MiniCPM5 / Qwen3.5 / Gemma-4)"]
    end

    MODELS -. "仅手动下载模型时单向拉取" .-> ASR
    HOT -. "增量同步公开热词 (可随时关闭)" .-> KB
    MIC == "仅用户手动开启并填入自有端点时直连" ==> CLOUD
```

## 核心特性

### 0. 189.7 万全领域现代双语词库、零堆内存分块 `mmap` 引擎、拼音原地回改与光标触底防消失（`v2.6` 全新升级）
- **189.7 万全领域现代双语词库 + 42.0 万真实对话二元语法 + 零堆内存分块前缀 `mmap` 引擎**：内置词库从 29.1 万跨越式扩充至 **1,840,035 条现代中文词条（覆盖日常口语、2026 消费品牌/健身卡券/本地生活 O2O/地名/百科专名/八大专业领域）、57,382 条全 A–Z 英文词条、567,486 组高频多字简拼索引与 420,000 组口语对话二元语法**（100% 宽松开源协议）；全新设计 64 词前缀压缩分块 `MappedByteBuffer` 引擎（`CTB2 v3`），APK 高压缩打包（下载体积仅约 `38.5 MB`）+ 首次安装单次原子解包至系统页缓存（JVM 堆增量仅 `< 2 MB`、`O(log B)` 毫秒级并发定位），并彻底修复全小写拼音在中英混输下被短英文缩写误抢占的问题（如 `lekecika` / `lkck` 精准命中 `乐刻次卡`，同时完整保留显式大写 `这个项目的CI流程` / `我们是AI公司` 与品牌词混输）。
- **中文拼音预编辑串原地点击/横滑回改与光标横滑触底零失焦防消失**：中文输入过程中发现前序拼音字母输错或漏输时，可直接手动点击输入框下划线拼音串内的任意前序字母（或在空格键/26 键区横滑移动拼音内光标），按退格删改并原地插入新字母后无缝继续正常选词，不丢失、不提前截断当前拼音串；同时将全局横滑移动光标升级为 `setSelection` 直达定位 + 首尾边界防越界锁止 + UAX #29 多码点 Emoji / `ImageSpan` 原子步进，彻底消除滑到输入框最左或最右边界时焦点跳出输入框导致光标消失的问题。
- **100% 端侧上下文语义感知选词（`beforeCursor` + `afterCursor`）与现代口语首词重标定**：在非密码/非无痕输入框内纯本地读取光标前后上下文，驱动双向跨词搭配粘合、应用包名隔离的当前会话专名词频自适应与六大领域（AI 编程、数学学术、办公文档、财经法律、日常聊天、生活购物）同音词实时消歧；引入逐音节字频熟悉度校验压制生僻古文同音词。
- **中文候选常驻自愈架构、双拇指滚敲防重击与富文本表情（`ImageSpan`）一键退格**：启用 `android:largeHeap` 与 `<10ms` 核心词表瞬时预热自愈架构；修复双指高速交替敲击长按误触发并加入悬浮按键放大镜；对聊天应用内置富文本表情（如 `[庆祝]`）与 `@群成员` 标签派发原生 `KEYCODE_DEL` 实现**单次点击整颗退格**，同时保留多码点组合 Unicode Emoji（ZWJ / 国旗 / 肤色）原子整簇退格。
- **中文语音末尾智能免句号与 2026 端侧小模型预设**：中文/粤语语音定稿默认自动去除末尾生硬的陈述句号（完整保留句中分句标点、`？`/`！` 与日文假名句号），并内置 `MiniCPM5-1B`、`MNN-Pocket-0.3B`、`Qwen3.5-2B`、`Qwen3.5-0.8B`、`Hunyuan-1.8B`、`Gemma-4-E2B` 端侧小模型预设。

### 1. 键盘横滑速率双模手势、8105 现代字频校准与一键双栏符号库（`v2.3 – v2.4`）
- **横滑速率双模手势**：慢速左右平推（`< 750 dp/s`）顺滑逐字移动光标，快速左右横扫（`>= 760 dp/s`）一键切换左/右单手模式；全 7 档离线语音与云端语音均支持实时流式预览。
- **26 键黄金比例大逗号布局与双栏锁定符号面板**：左下角配备免长按一键直达「**符**」独立按键（左侧 8 大分类导航轨 + 右侧宽幅网格 + 底部「**🔒 锁定**」连续输入开关）与独立「**123**」分体九宫格数字键；逗号加宽 **26%** 并采用定制光学居中矢量大逗号字形，全系 Android 8.0–16 全面屏手势底栏与屏幕圆角自动适配。

### 2. 五大双拼方案、单缓冲区中英混输与堆外 `mmap` 二元词库（`v2.0+`）
- **全拼 + 五大主流双拼 100% 音节覆盖**：内置 **全拼（默认）、小鹤双拼、自然码、微软双拼、通用双拼（`; = ing`）、智能 ABC**，覆盖全部 415 个标准拼音音节。
- **堆外 `MappedByteBuffer` 零堆内存词库与候选词长按固定/删除**：`crisptype_mmap.bin` 采用 APK 高压缩打包 + 本地单次原子解包内存映射（`O(log B)` 零堆内存二分检索）；长按任意候选词即可弹出悬浮胶囊 **「固定首位 / 取消固定 | 删除该词 | 撤销删除」**。

### 3. Android 11+ 系统级密码库内联自动填充、动态宏与离线语音退格自学习（`v2.0+`）
- **原生内联自动填充与剪贴板隐私保护**：零第三方闭源依赖实现 Android 11+ (`API 30+`) 标准 `InlineSuggestionsRequest` v1 协议，支持系统密码服务、第三方密码管理器与通行密钥（Passkeys），遵循 Android 13+ `EXTRA_IS_SENSITIVE` 密码防留存并提供 3 分钟短信验证码快填芯片。
- **候选栏动态宏、精确计算器与语音退格改词进化**：输入 `rq`、`sj`、`xq`、`dt`、`ts`、`nl` 即时输出日期、时间、时间戳与干支农历；输入 `=128*3.5` 或 `v128*3.5` 给出 `BigDecimal` 精确结果；语音上屏后退格手打修正专有名词可一键加入本机语音热词表。

## 7 档端侧离线语音矩阵

内置跨芯片平台指令集（`asimddp` / `i8mm`）与运存分级检测，自动为高通骁龙、联发科天玑、三星 Exynos、Google Tensor、海思麒麟与紫光展锐等全系安卓机型标注 **`推荐`** 档位，支持断点续传下载：

| 模型档位 | 体积 | 支持语种 | 推荐硬件平台 | 特点定位 |
| :--- | :---: | :---: | :--- | :--- |
| **Paraformer 轻量版** | `79 MB` | 中 / 英 | 4GB+ 入门机型（如骁龙 680） | 极低内存占用，入门芯片秒级响应 |
| **SenseVoice 均衡版 (INT8)** | `229 MB` | 中/英/粤/日/韩 | 6GB+ 主流中端机型 | 自带标点，五语种独立开关与中英混输 |
| **FireRedASR2-CTC 极速版** | `740 MB` | 中 / 英 | 8GB+ 次旗舰/旗舰芯片 | 非自回归并行架构，长句吞吐极快 |
| **SenseVoice 无损版 (FP32)** | `894 MB` | 中/英/粤/日/韩 | 8GB+ 次旗舰/旗舰芯片 | FP32 全精度权重，抗噪与混输细节更佳 |
| **Qwen3-ASR 0.6B (INT8)** | `937 MB` | 多语种 + 方言 | 8GB+ 旗舰芯片 | 原生支持自定义热词偏置与多种中文方言 |
| **FireRedASR2-AED 1.1B** | `1.46 GB` | 中 / 英 | 12GB+ 旗舰芯片（骁龙 8 Gen 2/3/Elite、天玑 9300+） | 注意力编解码旗舰 + 独立 `CT-Transformer` 标点模型 |
| **Qwen3-ASR 1.7B (INT8)** | `2.24 GB` | 52 语种/方言 | 12GB/16GB+ 顶级旗舰芯片 | 端侧离线参数上限，复杂长句语义理解最强 |

## 下载与安装

1. **一键直链下载最新版**：点击 [**下载最新正式版 APK**](https://github.com/Lee-Juntong/CrispType/releases/latest/download/CrispType-android-arm64-latest.apk)，或前往 [**GitHub Releases**](https://github.com/Lee-Juntong/CrispType/releases/latest) / [**官方网站 crisptype.exusiai.uk**](https://crisptype.exusiai.uk/) 下载当前版本 [`CrispType-android-arm64-v2.6.1.apk`](https://github.com/Lee-Juntong/CrispType/releases/download/v2.6.1/CrispType-android-arm64-v2.6.1.apk)（支持所有 Android 8.0 – Android 16 的 `arm64-v8a` 手机）。
2. 安装后打开桌面 **「轻言 CrispType」** 应用，按向导依次点击 **「1. 启用输入法」** 与 **「2. 切换为轻言」**。
3. 如需离线语音输入，在设置页「语音输入与模型管理」中点选任意带 **`推荐`** 标记的模型即可一键下载至本机。

> **无损覆盖升级承诺**：所有官方 Release 安装包均使用同一把持久化发布密钥签名（证书 SHA-256 指纹：`a525587df0695f95172b5ada789d07c11f3a63f3f537b4478abf4df83b026cae`，当前安装包 APK SHA-256 指纹：`6182d161c61a640913d060d1b2557b814925a2fea3fd6c1ae4434e201eb5269a`）。从旧版直接覆盖安装即可无缝升级至 `v2.6.1`，**已下载的离线语音模型、个人词频、自定义热词与本地统计数据均完整保留**。

## 从源码构建

```bash
# 1. 生成宽松协议双语词库、自适应图标资源并编译堆外内存映射二进制词库
pip install pillow wordfreq
python3 scripts/build_permissive_lexicons.py
python3 scripts/materialize_v173_assets.py
python3 scripts/compile_binary_lexicon.py

# 2. 使用 Gradle 构建 Release 安装包 (需配置 ANDROID_HOME 与 JDK 17)
./gradlew assembleRelease
```

完整的命令行 Android SDK（`aapt2` + `kotlinc 2.0.21` + `d8` + `sherpa-onnx v2.0.4`）构建与自动同步 README / 官网工作流详见 [`.github/workflows/release-apk.yml`](.github/workflows/release-apk.yml)。

## 许可证

本项目源码采用 [**MIT + No Capture License (`MITNC-1.1`)**](LICENSE)（`LicenseRef-MITNC-1.1`，源自 `MIT + NO CLAUDE` 的行为准则通用演进版）授权：

- **`NC` 代表 `No Capture`（而非 Non-Commercial）**：对未被排除的所有个人开发者、学术研究者与商业公司授予完整 MIT 权限——**100% 允许免费商用、修改、分支分发与出售**。
- **反公开知识攫取与 AI 训练保留**：明确保留全部文本与数据挖掘（TDM / AI 训练，含欧盟 `2019/790` 指令第 4(3) 条及全球同等法律）权利；任何利用公开作品训练通用基础模型、却对公众施加**非对称科研限制**或**非对称 VIP 特权门控**的 AI 控制集团均属被排除方（Excluded Party），不享有本许可证授予的任何权利。

内置词库与第三方开源组件许可声明详见 [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md)。

<br />

<div align="center">

## English Documentation

**[ ⬆ 回到中文说明 ](#-为什么做轻言)**

</div>

## Why CrispType

Mobile keyboard users often face a trade-off: keyboards tied to a single super-app are constrained by their host ecosystem, while traditional cloud-connected commercial keyboards frequently bundle background telemetry, cloud profile syncing, and opaque voice uploads—leaving users unable to verify where their keystrokes and microphone audio actually go.

**CrispType (轻言) is built as an independent, vendor-neutral Android Input Method Engine for all Android 8.0–16 (`arm64-v8a`) phones that maximizes on-device intelligence while making every byte of data flow 100% transparent and auditable.**

| Dimension | CrispType (轻言) `v2.6.1` | Traditional Cloud Commercial IMEs | Single-Ecosystem-Bound IMEs |
| :--- | :--- | :--- | :--- |
| **Device Compatibility** | **All Android 8.0 – Android 16 (`arm64-v8a`) phones** (adaptive gesture insets & screen corners) | Universal Android, heavy background daemons | Universal Android, tied to host app account |
| **Keystrokes, Context & Lexicon** | **100% inside local app sandbox**, on-device cursor context LM + SAF `.zip` backup | Synced to vendor accounts & cloud profiles by default | Tied to host ecosystem cloud sync |
| **Primary Speech Engine** | **7-tier local offline ASR (`79MB–2.24GB`)** + Chinese trailing-period strip + hotword learning | Relies heavily on proprietary vendor cloud ASR | Relies on platform-owned cloud ASR |
| **Bilingual Lattice & Shuangpin** | **1.90M modern entries + 420K dialogue bigrams** + **56-char CN+EN lattice** + **5 Shuangpin** | Depends on cloud sentence prediction | Limited Shuangpin & power-user tuning |
| **Autofill & Clipboard Privacy** | **Android 11+ native Inline Autofill** + `EXTRA_IS_SENSITIVE` password masking | Persistent clipboard retention & broad permissions | Limited password-manager integration |
| **Optional Cloud / Local SLM** | **OFF by default**; direct to **user-owned API keys or local loopback SLMs**, zero relay servers | Routed through closed vendor relay servers | Locked to a single platform, non-configurable |
| **Data-Flow Auditability** | Built-in **live Data-Destination Ledger** + source-available codebase | Closed-source black box | Closed-source black box |

## Data-Flow Architecture

CrispType operates **zero developer-owned backend servers, zero analytics SDKs, and zero crash-reporting trackers**:

```mermaid
flowchart LR
    subgraph Sandbox["📱 On-Device App Sandbox (100% Local Loop by Default · 0 Bytes Sent)"]
        KB_EN["Quanpin / 5 Shuangpin / 56-Char Mixed CN+EN<br/>1.90M mmap Lexicon & Surrounding Context LM"]
        AUTO_EN["Android 11+ Native Inline Autofill<br/>Sensitive-Clip Guard & OTP Quick-Fill"]
        MIC_EN["16kHz Mic Capture<br/>RAM-Cached Silero-VAD"]
        ASR_EN["On-Device Sherpa-ONNX<br/>79MB ~ 2.24GB Offline Models & Period Strip"]
        STATS_EN["Local Stats & SAF .zip Backup<br/>Chars · WPM · CN/EN Share"]
        KB_EN --> STATS_EN
        AUTO_EN --> KB_EN
        MIC_EN --> ASR_EN --> STATS_EN
    end

    subgraph ReadOnly["🌐 Public Read-Only Sources (One-Way Pull · Zero Personal Data)"]
        MODELS_EN["HuggingFace / ModelScope<br/>Offline ASR Model Weights"]
        HOT_EN["GitHub Open Dictionaries<br/>Incremental Hotwords (.dict.yaml)"]
    end

    subgraph BYOK["🔑 User-Owned Direct API / Local Loopback (OFF by Default · Zero Relay)"]
        CLOUD_EN["Bailian / SiliconFlow / Groq<br/>or Local 127.0.0.1 SLM (MiniCPM5 / Qwen3.5 / Gemma-4)"]
    end

    MODELS_EN -. "One-way download on explicit user tap" .-> ASR_EN
    HOT_EN -. "Optional public hotword sync (can be disabled)" .-> KB_EN
    MIC_EN == "Direct connection only when user enables & supplies endpoint" ==> CLOUD_EN
```

## Key Features

### 0. 1.90M Full-Domain Modern Bilingual Lexicon, Zero-Heap Block `mmap` Index, In-Place Pinyin Preedit Editing & Boundary-Safe Cursor Scrubbing (`New in v2.6`)
- **1,897,417 Permissive Bilingual Entries + 420,000 Spoken Bigrams + Zero-Heap Front-Coded Block `mmap`**: Off-heap `crisptype_mmap.bin` (`CTB2 v3`) scales from 291K to **1,840,035 modern Chinese entries (covering daily speech, 2026 consumer/O2O/fitness brands, place names, encyclopedic entities, and 8 THUOCL specialist domains), 57,382 full A–Z English entries, 567,486 multi-initial Jianpin keys, and 420,000 conversational bigrams** packed with `DEFLATE-9` (`~38.5 MB` APK) and atomically mapped with `< 2 MB` JVM heap delta and thread-safe `O(log B)` 64-entry front-coded block search, while eliminating lowercase acronym collisions (`ci`/`ai`) in 56-character single-buffer CN+EN mixed typing.
- **In-Place Pinyin Preedit Cursor Editing & Boundary-Safe Zero-Focus-Escape Cursor Scrubbing**: Tap directly onto any earlier letter inside an underlined Pinyin preedit (or scrub left/right across the spacebar or keyboard body) to Backspace and insert replacement letters in-place without losing or prematurely committing the composing buffer; horizontal cursor scrubbing now uses boundary-clamped `setSelection` with UAX #29 ZWJ/flag/skin-tone and `ImageSpan` cluster stepping so scrubbing to index `0` or `text.length` never triggers Android/Compose spatial focus escape or cursor disappearance.
- **100% On-Device Surrounding Editor Context (`beforeCursor` + `afterCursor`) & Spoken Mandarin Calibration**: Reads surrounding editor context locally in non-sensitive fields for bidirectional collocation glue, package-scoped session Cache-LM, and 6-domain homophone disambiguation, paired with per-syllable character familiarity checks that demote archaic literary homophones.
- **Self-Healing Lexicon Architecture, Two-Thumb Rollover & 1-Tap Rich-Emoji Backspace**: Enables `android:largeHeap` with `<10ms` core lexicon instant warm-up; eliminates accidental long-press triggers during fast two-thumb rollover typing with a floating keycap magnifier; dispatches genuine `KEYCODE_DEL` for chat custom `ImageSpan` emojis (`[庆祝]`) and `@mentions` so they delete cleanly in **1 tap** while keeping atomic multi-codepoint Unicode ZWJ/flag/skin-tone deletion.
- **Smart Trailing-Period Removal for Chinese Voice & 2026 On-Device SLM Presets**: Strips stiff trailing declarative periods in Chinese/Cantonese voice dictation (preserving mid-sentence punctuation, `?`/`!`, and Japanese Kana `。`), and adds `MiniCPM5-1B`, `MNN-Pocket-0.3B`, `Qwen3.5-2B`, `Qwen3.5-0.8B`, `Hunyuan-1.8B`, and `Gemma-4-E2B` presets.

### 1. Velocity-Gated Dual Gestures, Ergonomic Vector-Comma 26-Key Layout & Locked Symbol Library (`v2.3 – v2.4`)
- **Dual Horizontal Gestures**: Slow horizontal glide (`< 750 dp/s`) scrubs the cursor smoothly; fast horizontal flick (`>= 760 dp/s`) toggles left/right one-handed mode.
- **Ergonomic 26-Key Proportions across All Android 8.0–16 Phones**: Dedicated 1-tap **`符`** (two-column categorized symbol library with **`🔒 Lock`** continuous entry) and **`123`** (split numpad), **+26% widened** optical vector comma, and universal Android 8.0–16 navigation-bar inset & rounded-corner adaptation.

### 2. 5 Mainstream Shuangpin Schemas, Single-Buffer CN+EN Mixed Lattice & Off-Heap `mmap` Lexicon (`v2.0+`)
- **Quanpin + 5 Shuangpin Schemas (100% 415-Syllable Coverage)**: Supports **Full Pinyin (default), Xiaohe, Ziranma, Microsoft, Common (`; = ing`), and Smart ABC** with long-press candidate **Pin to #1, Delete, or Undo Delete**.

### 3. Android 11+ Native Inline Autofill, Dynamic Macros & Post-Edit Voice Learning (`v2.0+`)
- **System Inline Autofill & Clipboard Security**: Zero-`androidx` `InlineSuggestionsRequest` v1 for password managers and Passkeys, Android 13+ `EXTRA_IS_SENSITIVE` password masking, and 3-minute OTP quick-fill chips.
- **Dynamic Macros, Exact Calculator & Post-Edit Hotwords**: `rq`, `sj`, `xq`, `dt`, `ts`, `nl` date/time/lunar candidates, `=128*3.5` / `v128*3.5` exact `BigDecimal` math, and one-tap voice hotword learning after backspace corrections.

## 7-Tier On-Device ASR Matrix

CrispType inspects ARM CPU ISA extensions (`asimddp` / `i8mm`), core count, and RAM to highlight the optimal tier across Qualcomm Snapdragon, MediaTek Dimensity, Samsung Exynos, Google Tensor, HiSilicon Kirin, and Unisoc devices:

| Model Tier | Size | Languages | Recommended Hardware | Profile |
| :--- | :---: | :---: | :--- | :--- |
| **Paraformer Lite** | `79 MB` | ZH / EN | 4GB+ entry devices (e.g. Snapdragon 680) | Ultra-low RAM footprint, snappy on ARMv8.0 |
| **SenseVoice Balanced (INT8)** | `229 MB` | ZH/EN/YUE/JA/KO | 6GB+ mainstream mid-range phones | Built-in punctuation & per-language toggles |
| **FireRedASR2-CTC Fast** | `740 MB` | ZH / EN | 8GB+ sub-flagship / flagship SoCs | Non-autoregressive parallel CTC throughput |
| **SenseVoice Lossless (FP32)** | `894 MB` | ZH/EN/YUE/JA/KO | 8GB+ sub-flagship / flagship SoCs | Full FP32 precision for noisy & mixed speech |
| **Qwen3-ASR 0.6B (INT8)** | `937 MB` | Multilingual + Dialects | 8GB+ flagship SoCs | Native custom hotword bias & Chinese dialects |
| **FireRedASR2-AED 1.1B** | `1.46 GB` | ZH / EN | 12GB+ flagships (8 Gen 2/3/Elite, Dimensity 9300+) | AED flagship + standalone `CT-Transformer` punctuation |
| **Qwen3-ASR 1.7B (INT8)** | `2.24 GB` | 52 Languages / Dialects | 12GB/16GB+ top-tier flagships | Maximum on-device parameter ceiling & context accuracy |

## Installation & Reproducible Build

1. **Direct Latest APK**: Click [**Download Latest Release APK**](https://github.com/Lee-Juntong/CrispType/releases/latest/download/CrispType-android-arm64-latest.apk), or download **[`CrispType-android-arm64-v2.6.1.apk`](https://github.com/Lee-Juntong/CrispType/releases/download/v2.6.1/CrispType-android-arm64-v2.6.1.apk)** from [**GitHub Releases**](https://github.com/Lee-Juntong/CrispType/releases/latest) or [**crisptype.exusiai.uk**](https://crisptype.exusiai.uk/) (`arm64-v8a`, all Android 8.0 – Android 16 phones).
2. Open **CrispType (轻言)** and follow the two-step setup wizard (**Enable IME** → **Select CrispType**).
3. *(Optional)* Download any **`Recommended`** offline voice model in Settings for 100% offline streaming dictation.

> **Seamless In-Place Upgrade Guarantee**: All official releases are signed with the same persistent release certificate (SHA-256: `a525587df0695f95172b5ada789d07c11f3a63f3f537b4478abf4df83b026cae`, current APK SHA-256: `6182d161c61a640913d060d1b2557b814925a2fea3fd6c1ae4434e201eb5269a`). Installing `v2.6.1` updates in place while **preserving all multi-GB offline voice models, learned user vocabulary, custom hotwords, and local statistics**.

```bash
# Build permissive 1.90M lexicons, adaptive icons & off-heap mmap binary dictionary
pip install pillow wordfreq
python3 scripts/build_permissive_lexicons.py
python3 scripts/materialize_v173_assets.py
python3 scripts/compile_binary_lexicon.py

# Build release APK via Gradle (requires ANDROID_HOME and JDK 17)
./gradlew assembleRelease
```

See [`.github/workflows/release-apk.yml`](.github/workflows/release-apk.yml) for the standalone command-line Android SDK (`aapt2` + `kotlinc 2.0.21` + `d8` + `sherpa-onnx v2.0.4`) build and automatic README/website release sync pipeline.

## License

CrispType's original source code is licensed under the [**MIT + No Capture License (`MITNC-1.1`)**](LICENSE) (`SPDX-License-Identifier: LicenseRef-MITNC-1.1`), the conduct-based v1.1 generalization of `MIT + NO CLAUDE` (`MITNC-1.0`):

- **`NC` means `No Capture` — NOT Non-Commercial**: Commercial use, modification, forking, distribution, and resale are **100% free** for every person, researcher, startup, and enterprise that is not an Excluded Party.
- **Anti-Capture & TDM Reservation**: All text-and-data-mining (TDM) and AI-training rights (including EU Directive `2019/790` Art. 4(3) and global equivalents) are expressly reserved. Any Controlled Group that trains a general-purpose AI model on publicly available works while imposing **Asymmetric Research Restrictions** or **Asymmetric VIP Gating** is an Excluded Party and receives zero rights under this license.

Bundled permissive lexicons and third-party open-source notices (`Apache-2.0`, `MIT`, `CC-BY-4.0`, `CC0-1.0`, `The Unlicense`) are documented in [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).

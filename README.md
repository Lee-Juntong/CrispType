<div align="center">

<img src="docs/brand-logo.png" width="112" height="112" alt="轻言 CrispType Logo" />

# 轻言 CrispType

**端侧优先 · 数据去向 100% 透明的全安卓中英双语与离线大模型语音输入法**  
*On-Device-First, Data-Transparent Bilingual (CN/EN) & Offline Streaming-ASR Keyboard for Android 8.0–16*

[![Latest Release](https://img.shields.io/github/v/release/Lee-Juntong/CrispType?style=flat-square&logo=github&label=Release&color=2563EB)](https://github.com/Lee-Juntong/CrispType/releases/latest)
[![Platform](https://img.shields.io/badge/Android-8.0--16%20(arm64--v8a)-059669?style=flat-square&logo=android&logoColor=white)](#下载与安装)
[![On-Device ASR](https://img.shields.io/badge/On--Device%20ASR-79MB%20--%202.24GB-06B6D4?style=flat-square)](#7-档端侧离线语音矩阵)
[![Zero Telemetry](https://img.shields.io/badge/Privacy-Zero%20Telemetry%20%2F%20No%20Relay-10B981?style=flat-square)](#数据去向架构)
[![License: MITNC-1.1](https://img.shields.io/badge/License-MITNC--1.1%20(MIT%20%2B%20No%20Capture)-F59E0B?style=flat-square)](LICENSE)

**简体中文**：[设计初衷](#为什么做轻言) · [数据去向架构](#数据去向架构) · [v2.3 核心特性](#核心特性) · [7 档离线语音](#7-档端侧离线语音矩阵) · [下载与构建](#下载与安装) · [许可证](#许可证)  
**English**: [Why CrispType](#why-crisptype) · [Data-Flow Architecture](#data-flow-architecture) · [v2.3 Key Features](#key-features) · [7-Tier Offline ASR](#7-tier-on-device-asr-matrix) · [Install & Build](#installation--reproducible-build) · [License](#license)

</div>

## 为什么做轻言

日常使用手机输入法时，用户往往面临两难：绑定单一超级应用的输入法受限于特定宿主生态；而传统商业联网输入法普遍带有后台遥测、云端词频画像与黑盒语音上传，用户无从确认自己的按键记录与麦克风音频究竟流向了哪里。

**轻言（CrispType）的目标很纯粹：做一款不绑定任何应用生态、端侧算力拉满、且让用户 100% 看清每一字节数据去向的独立跨应用输入法。**

| 核心维度 | 轻言 CrispType `v2.3` | 传统商业联网输入法 | 单一生态绑定输入法 |
| :--- | :--- | :--- | :--- |
| **按键与个人词频** | **100% 留存本机应用沙箱**，支持本地 `.zip` 离线备份恢复 | 默认同步云端账号体系与行为画像 | 依附宿主生态云端同步 |
| **语音识别主引擎** | **79MB–2.24GB 7 档本地离线大模型** + 退格改词本机热词进化 | 强依赖厂商私有云端语音服务 | 强依赖平台自有云端服务 |
| **中英混输与双拼** | **单缓冲区免切换整句中英混输** + **5 大主流双拼方案** + 堆外 `mmap` 词库 | 依赖云端长句联想 | 双拼与高阶极客定制受限 |
| **密码填充与剪贴板** | **Android 11+ 原生内联自动填充** + `EXTRA_IS_SENSITIVE` 密码零留存 | 剪贴板常驻留存且权限繁杂 | 系统密码库联动与定制有限 |
| **可选云端接口** | **默认关闭**；开启仅直连**用户自备 API**，零中转服务器 | 经由厂商中转服务器闭源处理 | 锁定单一平台接口，不可自配 |
| **数据去向可审计** | 内置**实时数据去向账本**与全量公开源码 | 闭源黑盒，无法验证外发内容 | 闭源黑盒，无法自主审计 |

## 数据去向架构

轻言不包含任何官方后台服务器、统计 SDK 或崩溃上报组件。所有输入行为与网络边界严格遵循以下架构：

```mermaid
flowchart LR
    subgraph Device["📱 手机本机应用沙箱 (默认 100% 闭环 · 0 字节外发)"]
        KB["全拼 / 5 大双拼 / 单缓冲中英混输<br/>堆外 mmap 二元词库 & 候选词长按固定"]
        AUTO["Android 11+ 系统内联自动填充<br/>敏感剪贴板防留存 & 验证码快填"]
        MIC["麦克风 16kHz 收音<br/>常驻内存 Silero-VAD"]
        ASR["端侧 Sherpa-ONNX 推理<br/>79MB ~ 2.24GB 离线大模型"]
        STATS["本地输入统计看板 & SAF 备份<br/>字数 · 语速 · 中英占比 · 端侧率"]
        KB --> STATS
        AUTO --> KB
        MIC --> ASR --> STATS
    end

    subgraph PublicReadOnly["🌐 公开只读资源源 (单向下载 · 不携带个人数据)"]
        MODELS["HuggingFace / ModelScope<br/>离线语音模型权重"]
        HOT["GitHub 开源词表<br/>现代增量新热词 (.dict.yaml)"]
    end

    subgraph UserOwnedAPI["🔑 用户自备直连 API (默认关闭 · 无任何第三方中转)"]
        CLOUD["阿里云百炼 / 硅基流动 / Groq<br/>或本机 127.0.0.1 回环模型"]
    end

    MODELS -. "仅手动下载模型时单向拉取" .-> ASR
    HOT -. "增量同步公开热词 (可随时关闭)" .-> KB
    MIC == "仅用户手动开启并填入自有 Key 时 HTTPS 直连" ==> CLOUD
```

## 核心特性

### 0. 8105 现代通用字频校准、26 键黄金比例大逗号与一键双栏符号库（`v2.3` 全新升级）
- **8105 现代字频重标定、多音字跨音节隔离与简拼词序校准**：基于现代通用规范 8105 字频标准与口语习惯校准全部 414 个音节前 8 位常用单字与日常高频词组；单字自学习严格绑定当前输入拼音（彻底杜绝高频单字累计后污染生僻多音读音），关闭双字词后的跨词尾字强行续词，并保证多音节完整简拼严格优先于单字前缀回退（`dz → 打字/地址/电子/导致`、`zj → 自己/最近/直接`）。
- **26 键黄金比例大逗号布局与双栏锁定符号面板**：左下角配备免长按一键直达「**符**」独立按键（左侧 8 大分类导航轨 + 右侧宽幅网格 + 底部「**🔒 锁定**」连续输入开关）与独立「**123**」分体九宫格数字键；空格两侧「**，**」「**。**」升级为加宽主色白键（逗号加宽 **26%** 并采用定制光学居中矢量大逗号字形）；三排 26 字母统一等宽错位排布，角标移至右上角，候选展开面板新增左侧「**全部 / 单字 / 二字 / 多字**」快速筛选栏。

### 1. 五大双拼方案、单缓冲区中英混输与堆外 `mmap` 二元词库（`v2.0` 全新升级）
- **全拼 + 五大主流双拼 100% 音节覆盖**：内置 **全拼（默认）、小鹤双拼、自然码、微软双拼、通用双拼（`; = ing`）、智能 ABC**，覆盖全部 415 个标准拼音音节，在采用 `;` 键的方案下自动呈现第二行独立 `;` 键帽。
- **单缓冲区中英免切换整句混输**：中文模式下无需切换键盘即可连续输入中英混合长句（如 `wozaiyonggithubxiedaima` → `我在用GitHub写代码`、`mingtiankaizoomhuiyi` → `明天开Zoom会议`、`fageemail` → `发个email`、`maileiphone` → `买了iPhone`），内置短词拼音碰撞降权保护（输入 `women` 始终优先 `我们`）与 ~120 项科技品牌标准大小写还原。
- **堆外 `MappedByteBuffer` 零拷贝词库与候选词长按固定/删除**：`crisptype_mmap.bin` 采用 APK 无压缩页对齐内存映射，包含 **20.5 万中文词条、2.5 万英文词条与 6,408 组静态二元语法搭配（`O(log B)` 零堆内存二分检索）**；长按顶栏或展开面板中的任意候选词即可弹出悬浮胶囊 **「固定首位 / 取消固定 | 删除该词 | 撤销删除」**。

### 2. Android 11+ 系统级密码库内联自动填充与剪贴板隐私保护（`v2.0` 全新升级）
- **原生内联自动填充（Inline Autofill）**：零第三方闭源依赖实现 Android 11+ (`API 30+`) 标准 `InlineSuggestionsRequest` v1 样式协议，原生支持系统密码服务、第三方密码管理器与通行密钥（Passkeys）在键盘顶栏直接弹出安全填充芯片。
- **剪贴板敏感屏蔽与验证码快填**：严格遵循 Android 13+ `ClipDescription.EXTRA_IS_SENSITIVE` 标志（复制密码时绝不写入历史记录或落盘），未置顶剪贴板记录 1 小时自动过期清理；智能提取短信/邮件中的 4–8 位验证码并在顶栏提供 3 分钟时效的一键快填提示（自动过滤年份、金额与银行卡尾号误判）。
- **无痕暂停记忆与场景自适应**：识别宿主输入框 `IME_FLAG_NO_PERSONALIZED_LEARNING` 与密码框标志自动进入无痕模式（暂停词频记忆与自造词），并在终端（如 Termux / SSH）及网址/邮箱栏自动切换初始英文状态。

### 3. 动态日期/农历/算式计算器宏、智能交替引号与四档线性马达触感（`v2.0` 全新升级）
- **候选栏动态宏与实时计算器**：输入 `rq`/`date`、`sj`/`time`、`xq`、`dt`、`ts`、`nl`/`lunar` 即时输出当前日期、时间、星期、Unix 时间戳与传统干支农历；输入 `=128*3.5` 或 `v128*3.5` 直接通过安全递归下降解析器与 `BigDecimal` 去噪给出精确结果（`448` / `128*3.5=448`），并支持高频情绪词 Emoji 候选点缀。
- **智能开闭引号交替与丰富版式定制**：中文模式下自动检测光标前未闭合引号状态，成对交替输出 `“` 与 `”`；支持 **独立顶部数字行 (`1–0`)**、**五档键盘高度比例 (`90%–115%`)**、**四档 X 轴线性马达语义触感（关闭 / 轻柔 / 清脆标准 / 强劲）**、智能半角 `.` / `,` / `:`（保护未上屏 `www.baidu.com` 域名直出）及收起键盘自动复位大写锁定。

### 4. 端侧优先的预热式整句离线语音与退格改词自学习
- **唤起即预热，按住空格极速收音**：打开键盘异步预热离线语音模型与常驻内存 `Silero-VAD`，长按空格即刻收音，说话时原位实时流式预览，松手后完整上下文整句解码并 `< 0.2ms` 无损剥离口语停顿语气词。
- **语音退格改词热词进化（`v2.0` 新增）**：语音上屏后若立即退格并手打修正专有名词，顶栏自动轻提示一键将该词加入本机语音热词与同音纠偏词表，全程 100% 端侧演进。

### 5. 本地输入统计看板与 SAF 离线备份恢复（`.zip`）
- 设置页内置纯本地统计面板（语音/打字字数、活跃均速、中英文双色占比条、端侧完成率与实时网络端点清单）；新增基于 Android SAF 的 **本地 `.zip` 模块化备份与恢复**（严格防路径穿越校验，导出个人词频、自定义热词、固定候选词、常用语与设置项，并**自动剔除私密云端 API Key**）。

## 7 档端侧离线语音矩阵

内置跨芯片平台指令集（`asimddp` / `i8mm`）与运存分级检测，自动标注当前机型 **`推荐`** 档位，支持应用内断点续传下载：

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

1. 前往 [**GitHub Releases**](https://github.com/Lee-Juntong/CrispType/releases/latest) 下载最新的 `CrispType-android-arm64-v2.3.0.apk`（支持 Android 8.0 – Android 16 的 `arm64-v8a` 设备）。
2. 安装后打开桌面 **「轻言 CrispType」** 应用，按向导依次点击 **「1. 启用输入法」** 与 **「2. 切换为轻言」**。
3. 如需离线语音输入，在设置页「语音输入与模型管理」中点选任意带 **`推荐`** 标记的模型即可一键下载至本机。

> **无损覆盖升级承诺**：所有官方 Release 安装包均使用同一把持久化发布密钥签名（证书 SHA-256 指纹：`a525587df0695f95172b5ada789d07c11f3a63f3f537b4478abf4df83b026cae`）。从旧版直接覆盖安装即可无缝升级至 `v2.3.0`，**已下载的离线语音模型、个人词频、自定义热词与本地统计数据均完整保留**。

## 从源码构建

```bash
# 1. 生成自适应图标资源与编译堆外内存映射二进制词库
pip install pillow
python3 scripts/materialize_v173_assets.py
python3 scripts/compile_binary_lexicon.py

# 2. 使用 Gradle 构建 Release 安装包 (需配置 ANDROID_HOME 与 JDK 17)
./gradlew assembleRelease
```

完整的命令行 Android SDK（`aapt2` + `kotlinc 2.0.21` + `d8` + `sherpa-onnx v2.0.4`）可复现构建脚本详见 [`.github/workflows/release-apk.yml`](.github/workflows/release-apk.yml)。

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

**CrispType (轻言) is built as an independent, ecosystem-agnostic Android Input Method Engine that maximizes on-device intelligence while making every byte of data flow 100% transparent and auditable.**

| Dimension | CrispType (轻言) `v2.3` | Traditional Cloud Commercial IMEs | Single-Ecosystem-Bound IMEs |
| :--- | :--- | :--- | :--- |
| **Keystrokes & User Lexicon** | **100% inside local app sandbox**, plus SAF `.zip` local backup & restore | Synced to vendor accounts & cloud profiles by default | Tied to host ecosystem cloud sync |
| **Primary Speech Engine** | **7-tier local offline ASR models (`79MB–2.24GB`)** + post-edit hotword learning | Relies heavily on proprietary vendor cloud ASR | Relies on platform-owned cloud ASR |
| **Bilingual Lattice & Shuangpin** | **Single-buffer CN+EN mixed lattice** + **5 Shuangpin schemas** + off-heap `mmap` | Depends on cloud sentence prediction | Limited Shuangpin & power-user tuning |
| **Autofill & Clipboard Privacy** | **Android 11+ native Inline Autofill** + `EXTRA_IS_SENSITIVE` password masking | Persistent clipboard retention & broad permissions | Limited password-manager integration |
| **Optional External API** | **OFF by default**; direct connection to **user-owned API keys only**, zero relay servers | Routed through closed vendor relay servers | Locked to a single platform, non-configurable |
| **Data-Flow Auditability** | Built-in **live Data-Destination Ledger** + source-available codebase | Closed-source black box | Closed-source black box |

## Data-Flow Architecture

CrispType operates **zero developer-owned backend servers, zero analytics SDKs, and zero crash-reporting trackers**:

```mermaid
flowchart LR
    subgraph Sandbox["📱 On-Device App Sandbox (100% Local Loop by Default · 0 Bytes Sent)"]
        KB_EN["Quanpin / 5 Shuangpin / Mixed CN+EN Lattice<br/>Off-Heap mmap Bigrams & Candidate Pin/Delete"]
        AUTO_EN["Android 11+ Native Inline Autofill<br/>Sensitive-Clip Guard & OTP Quick-Fill"]
        MIC_EN["16kHz Mic Capture<br/>RAM-Cached Silero-VAD"]
        ASR_EN["On-Device Sherpa-ONNX<br/>79MB ~ 2.24GB Offline Models"]
        STATS_EN["Local Stats & SAF .zip Backup<br/>Chars · WPM · CN/EN Share"]
        KB_EN --> STATS_EN
        AUTO_EN --> KB_EN
        MIC_EN --> ASR_EN --> STATS_EN
    end

    subgraph ReadOnly["🌐 Public Read-Only Sources (One-Way Pull · Zero Personal Data)"]
        MODELS_EN["HuggingFace / ModelScope<br/>Offline ASR Model Weights"]
        HOT_EN["GitHub Open Dictionaries<br/>Incremental Hotwords (.dict.yaml)"]
    end

    subgraph BYOK["🔑 User-Owned Direct API (OFF by Default · Zero Relay Servers)"]
        CLOUD_EN["Bailian / SiliconFlow / Groq<br/>or Local 127.0.0.1 Endpoint"]
    end

    MODELS_EN -. "One-way download on explicit user tap" .-> ASR_EN
    HOT_EN -. "Optional public hotword sync (can be disabled)" .-> KB_EN
    MIC_EN == "Direct HTTPS only when user enables & supplies own API Key" ==> CLOUD_EN
```

## Key Features

### 0. Modern 8105 Character Calibration, Ergonomic Vector-Comma 26-Key Layout & Two-Column Locked Symbol Library (`New in v2.3`)
- **Modern 8105 Character Ranking, Polyphone Isolation & Full-Span Jianpin Precedence**: Calibrates top-8 single characters across all 414 Mandarin syllables against modern 8105 character frequency + everyday spoken usage; binds single-character user learning strictly to the typed Pinyin reading (preventing frequent characters from leaking onto archaic polyphone readings), disables cross-word tail-character gluing after multi-character words, and keeps full-span Jianpin phrases strictly above partial prefix fallbacks (`dz → 打字/地址/电子/导致`, `zj → 自己/最近/直接`).
- **Ergonomic 26-Key Proportions, Widened Vector Comma & 1-Tap Locked Symbol Panel**: Restores dedicated 1-tap **`符`** (two-column categorized symbol library with a **`🔒 Lock`** toggle for continuous symbol entry) and **`123`** (3-zone split numpad) keys on the bottom-left; widens the comma key by **+26%** with an optically centered custom vector glyph; unifies all 26 letter keys at `1.00` width with top-right sub-symbols, edge hit-absorbers, and a left word-length filter rail in the expanded candidate drawer.

### 1. 5 Mainstream Shuangpin Schemas, Single-Buffer CN+EN Mixed Lattice & Off-Heap `mmap` Lexicon (`New in v2.0`)
- **Quanpin + 5 Shuangpin Schemas (100% 415-Syllable Coverage)**: Supports **Full Pinyin (default), Xiaohe, Ziranma, Microsoft, Common (`; = ing`), and Smart ABC** with an automatic dedicated `;` key on Row 2 for semicolon-final schemas.
- **Single-Buffer Chinese + English Mixed Lattice**: Type continuous mixed sentences in Chinese mode without switching layouts (`wozaiyonggithubxiedaima` → `我在用GitHub写代码`, `mingtiankaizoomhuiyi` → `明天开Zoom会议`, `fageemail` → `发个email`, `maileiphone` → `买了iPhone`), with Pinyin-collision protection (`women` stays `我们`) and ~120 canonical tech/brand casings.
- **Zero-Copy `MappedByteBuffer` Binary Lexicon & Candidate Long-Press Pin/Delete**: Page-aligned uncompressed `crisptype_mmap.bin` packs **205,247 Chinese entries, 25,037 English entries, and 6,408 sorted 64-bit FNV-1a Mandarin Bigrams** (`O(log B)` zero-heap lookup). Long-press any candidate chip to **Pin to #1, Delete, or Undo Delete**.

### 2. Android 11+ Native Inline Autofill & Clipboard Security (`New in v2.0`)
- **System Inline Autofill**: Zero-`androidx` implementation of the Android 11+ (`API 30+`) `InlineSuggestionsRequest` v1 wire protocol, rendering password manager credentials, Passkeys, and system autofill chips directly inside the keyboard top bar.
- **Sensitive-Clip Privacy & 3-Minute OTP Chip**: Honors Android 13+ `ClipDescription.EXTRA_IS_SENSITIVE` (never persists copied passwords), auto-expires unpinned clips after 1 hour, and extracts 4–8 digit SMS/email verification codes into a one-tap chip while filtering out years, prices, and card tail numbers.
- **Auto-Incognito & Context-Aware Initial Mode**: Honors `IME_FLAG_NO_PERSONALIZED_LEARNING` and password fields by pausing all word/bigram learning, and automatically starts in English mode inside terminal apps (e.g. Termux, SSH) and URL/email fields.

### 3. Dynamic Date/Lunar/Calculator Macros, Smart Alternating Quotes & 4-Tier Linear-Motor Haptics (`New in v2.0`)
- **Dynamic Macros & Inline Calculator**: Type `rq`/`date`, `sj`/`time`, `xq`, `dt`, `ts`, or `nl`/`lunar` for instant date, time, weekday, timestamp, and traditional Chinese Lunar calendar candidates; type `=128*3.5` or `v128*3.5` for exact `BigDecimal`-rounded math (`448` / `128*3.5=448`), plus inline Emoji decorators.
- **Smart Alternating Quotes & Ergonomic Customization**: Context-aware alternating `“` / `”` quotes, optional **dedicated top `1–0` Number Row**, **5-tier keyboard height scaling (`90%–115%`)**, **4-tier X-axis linear-motor semantic haptics**, smart contextual `.` / `,` / `:` (preserving unconfirmed URL tokens like `www.baidu.com`), and automatic Caps-Lock reset on keyboard close.

### 4. Pre-Warmed Whole-Sentence Offline Streaming Speech & Post-Edit Hotword Evolution
- **Instant Space-Hold Dictation**: Asynchronously pre-warms the selected `sherpa-onnx` offline recognizer and RAM-resident `Silero-VAD`; streams interim text live while speaking and performs whole-sentence decoding + `< 0.2ms` lossless filler removal on release.
- **On-Device Voice Post-Edit Learning (`New in v2.0`)**: When you backspace and type a proper-noun correction immediately after voice dictation, CrispType offers a one-tap banner to add the word into your local voice hotword and homophone-rectification table.

### 5. Local Input Statistics & SAF `.zip` Offline Backup/Restore
- Local-only statistics dashboard (voice/typing character counts, active WPM, bilingual share bar, on-device ratio, and live network endpoint ledger) paired with Zip-Slip-hardened **Android SAF `.zip` export & restore** (automatically stripping private cloud API keys on export).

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

1. Download **`CrispType-android-arm64-v2.3.0.apk`** from [**GitHub Releases**](https://github.com/Lee-Juntong/CrispType/releases/latest) (`arm64-v8a`, Android 8.0 – Android 16).
2. Open **CrispType (轻言)** and follow the two-step setup wizard (**Enable IME** → **Select CrispType**).
3. *(Optional)* Download any **`Recommended`** offline voice model in Settings for 100% offline streaming dictation.

> **Seamless In-Place Upgrade Guarantee**: All official releases are signed with the same persistent release certificate (SHA-256: `a525587df0695f95172b5ada789d07c11f3a63f3f537b4478abf4df83b026cae`). Installing `v2.3.0` updates in place while **preserving all multi-GB offline voice models, learned user vocabulary, custom hotwords, and local statistics**.

```bash
# Materialize adaptive icons & compile off-heap mmap binary dictionary
pip install pillow
python3 scripts/materialize_v173_assets.py
python3 scripts/compile_binary_lexicon.py

# Build release APK via Gradle (requires ANDROID_HOME and JDK 17)
./gradlew assembleRelease
```

See [`.github/workflows/release-apk.yml`](.github/workflows/release-apk.yml) for the standalone command-line Android SDK (`aapt2` + `kotlinc 2.0.21` + `d8` + `sherpa-onnx v2.0.4`) build pipeline.

## License

CrispType's original source code is licensed under the [**MIT + No Capture License (`MITNC-1.1`)**](LICENSE) (`SPDX-License-Identifier: LicenseRef-MITNC-1.1`), the conduct-based v1.1 generalization of `MIT + NO CLAUDE` (`MITNC-1.0`):

- **`NC` means `No Capture` — NOT Non-Commercial**: Commercial use, modification, forking, distribution, and resale are **100% free** for every person, researcher, startup, and enterprise that is not an Excluded Party.
- **Anti-Capture & TDM Reservation**: All text-and-data-mining (TDM) and AI-training rights (including EU Directive `2019/790` Art. 4(3) and global equivalents) are expressly reserved. Any Controlled Group that trains a general-purpose AI model on publicly available works while imposing **Asymmetric Research Restrictions** or **Asymmetric VIP Gating** is an Excluded Party and receives zero rights under this license.

Bundled permissive lexicons and third-party open-source notices (`Apache-2.0`, `MIT`, `The Unlicense`) are documented in [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).

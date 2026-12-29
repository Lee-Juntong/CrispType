<div align="center">

<img src="docs/brand-logo.png" width="112" height="112" alt="轻言 CrispType Logo" />

# 轻言 CrispType

**端侧优先 · 数据去向 100% 透明的全安卓中英双语与离线大模型语音输入法**

[![Latest Release](https://img.shields.io/github/v/release/Lee-Juntong/CrispType?style=flat-square&logo=github&label=Release&color=2563EB)](https://github.com/Lee-Juntong/CrispType/releases/latest)
[![Platform](https://img.shields.io/badge/Android-8.0--16%20(arm64--v8a)-059669?style=flat-square&logo=android&logoColor=white)](#下载与安装)
[![On-Device ASR](https://img.shields.io/badge/On--Device%20ASR-79MB%20--%202.24GB-06B6D4?style=flat-square)](#7-档端侧离线语音矩阵)
[![Zero Telemetry](https://img.shields.io/badge/Privacy-Zero%20Telemetry%20%2F%20No%20Relay-10B981?style=flat-square)](#数据去向架构)
[![License](https://img.shields.io/badge/License-MITNC--1.1-F59E0B?style=flat-square)](LICENSE)

[设计初衷](#为什么做轻言) · [数据去向架构](#数据去向架构) · [核心特性](#核心特性) · [7 档端侧语音矩阵](#7-档端侧离线语音矩阵) · [下载与安装](#下载与安装) · [从源码构建](#从源码构建)

</div>

## 为什么做轻言

日常使用手机输入法时，用户往往面临两难：绑定单一超级应用的输入法受限于特定生态定位；而通用商业联网输入法普遍带有后台遥测、云端词频同步与黑盒语音上传，用户无法知晓自己的按键记录与麦克风音频究竟流向了哪里。

**轻言（CrispType）的目标很纯粹：做一款不绑定任何应用生态、端侧算力拉满、且让用户 100% 看清每一字节数据去向的独立跨应用输入法。**

| 核心维度 | 轻言 CrispType | 传统商业联网输入法 | 单一生态绑定输入法 |
| :--- | :--- | :--- | :--- |
| **按键与个人词频** | **100% 留存本机应用沙箱**，零上传 | 默认同步云端账号体系与画像 | 依附宿主生态云端同步 |
| **语音识别主引擎** | **79MB–2.24GB 7 档本地离线大模型** | 强依赖厂商私有云端语音服务 | 强依赖平台自有云端服务 |
| **可选云端接口** | **默认关闭**；开启仅直连**用户自备 API**，零中转服务器 | 经由厂商中转服务器闭源处理 | 锁定单一平台接口，不可自配 |
| **数据去向可审计** | 内置**实时数据去向账本**与全量开源代码 | 闭源黑盒，无法验证外发内容 | 闭源，无法自审计 |
| **跨系统/机型体验** | **Android 8.0–16 全品牌原生自适应**，无广告无皮肤商城 | 弹窗、热词广告与后台常驻服务多 | 跨应用及极客定制空间有限 |

## 数据去向架构

轻言不包含任何官方后台服务器、统计 SDK 或崩溃上报组件。所有输入行为与网络边界严格遵循以下架构：

```mermaid
flowchart LR
    subgraph Device["📱 手机本机应用沙箱 (默认 100% 闭环 · 0 字节外发)"]
        KB["26 键中英双语打字\n个人自学习词频 & 自造词"]
        MIC["麦克风 16kHz 收音\n常驻内存 Silero-VAD"]
        ASR["端侧 Sherpa-ONNX 推理\n79MB ~ 2.24GB 离线大模型"]
        STATS["本地输入统计看板\n字数 · 语速 · 中英占比 · 端侧率"]
        KB --> STATS
        MIC --> ASR --> STATS
    end

    subgraph PublicReadOnly["🌐 公开只读资源源 (单向下载 · 不携带个人数据)"]
        MODELS["HuggingFace / ModelScope\n离线语音模型权重"]
        HOT["GitHub 开源词表\n现代增量新热词 (.dict.yaml)"]
    end

    subgraph UserOwnedAPI["🔑 用户自备直连 API (默认关闭 · 无任何第三方中转)"]
        CLOUD["阿里云百炼 / 硅基流动 / Groq\n或本机 127.0.0.1 回环模型"]
    end

    MODELS -. "仅点击下载模型时单向拉取" .-> ASR
    HOT -. "增量同步公开热词 (可随时关闭)" .-> KB
    MIC == "仅用户手动开启开关并填入自有 Key 时 HTTPS 直连" ==> CLOUD
```

## 核心特性

### 1. 端侧优先的预热式整句离线语音
- **唤起即预热，按住空格秒收音**：打开键盘后台异步预热离线语音模型与内存常驻 `Silero-VAD`（默认保活 15 分钟，支持系统 `onTrimMemory` 瞬时让出运存），`185ms` 长按空格即刻收音，配备底部麦克风 `28ms` 触控防爆音淡入与抗瞬态增益控制。
- **实时流式预览 + 整句不断裂定稿**：说话过程中基于语音活动门控在目标输入框原位实时流式出字；松手后采用完整上下文整句解码（自动合并思考微停顿并保留 `240ms/300ms` 首尾静音缓冲），兼顾低延迟与长句语义准确率。
- **无损口语净音**：本机 `< 0.2ms` 剥离“呃、嗯、那个呃”等口语停顿冗余，同时精准保护正常中文叠字（如“昨天天气”、“好好”）与短句应答。

### 2. 纯净 26 键中英双语、英文拼写纠错与标点联动
- **双语零干扰体验**：默认关闭中英文与数字交界处的强制自动加空格；英文支持 **「单字直出（默认）」** 与 **「词语联想」** 顶栏一键切换；单步原子 `InputConnection.commitText` 替换机制，完美兼容 Jetpack Compose、Gemini 与 WebView 输入框。
- **英文错词智能矫正**：内置位掩码预筛 + 加权 Damerau-Levenshtein（邻键误触、字母按反、漏打/多打、发音混淆与撇号缩写）纠错引擎。即使在「单字直出」模式下打错单词（如 `tpye` $\rightarrow$ `type`、`definately` $\rightarrow$ `definitely`），候选栏也会实时给出正确建议，敲完空格后仍支持一键回溯替换。
- **全半角标点自动联动**：切换至英文模式时，26 键上滑副符号、底栏 `,` / `.`、`符` 面板默认页及 `123` 数字盘运算符同步切换为半角 ASCII。

### 3. 四层现代热词同步与打字/语音双端同音纠偏
- **413 标准拼音音节全覆盖 + 23 万现代词库**：内置 100% 宽松许可证（MIT / Apache-2.0）现代中英词库与高频 AI、科技、消费及二次元热词，支持全拼、简拼、全简混输与 Viterbi 整句组词。
- **免注音热词与双引擎联动**：支持一键同步开源社区增量热词、72 小时静默更新、免写拼音直接添加自定义新词及导入本地 `Download/crisptype_dicts` 下的 `.dict.yaml / .txt` 词表。新增热词不仅立刻用于拼音打字，还会同步注入 `Qwen3-ASR` 原生热词偏置并为全系语音模型提供 `< 0.3ms` 音节锚点同音字纠偏（例如语音将“硅基流动”误听为“归基流动”时自动修正）。

### 4. 本地输入统计与数据去向看板
- 设置页内置纯本地统计面板，实时记录 **语音输入字数、累计收音次数与语音平均速度（字/分）**、**键盘打字字数与活跃输入均速（字/分）**、**中英文双语输入占比条** 以及 **本机端侧处理率 vs 自配外部接口字数**，支持随时一键清空。

### 5. 70% 紧凑单手模式与全品牌 Android 8.0–16 适配
- **单指横滑 70% 贴边单手布局**：在字母区向左/向右横滑即可切换至 70% 宽度的左/右手紧凑单手键盘（`1.5dp` 超窄贴边、`0.90x` 字号与物理底角单侧贴合圆角），反向横滑或轻点侧栏即刻恢复全宽。
- **全品牌系统自适应**：动态读取 `WindowInsets` 与屏幕圆角曲率，原生适配 Pixel/AOSP、Samsung One UI、ColorOS/一加、OriginOS、MagicOS、HarmonyOS/EMUI 与 HyperOS 的手势导航、Android 15/16 Edge-to-Edge 及三键导航栏防遮挡。

## 7 档端侧离线语音矩阵

轻言内置多芯片指令集（`asimddp` / `i8mm`）与运存分级检测，覆盖高通骁龙、联发科天玑、三星 Exynos、Google Tensor、海思麒麟与紫光展锐机型，在设置页自动标注 **`推荐`** 档位，所有模型均可在应用内一键断点续传下载：

| 模型档位 | 体积 | 支持语种 | 推荐硬件平台 | 特点定位 |
| :--- | :---: | :---: | :--- | :--- |
| **Paraformer 轻量版** | `79 MB` | 中 / 英 | 4GB+ 入门机型（如骁龙 680） | 极低内存占用，老机型秒级响应 |
| **SenseVoice 均衡版 (INT8)** | `229 MB` | 中/英/粤/日/韩 | 6GB+ 主流中端机型 | 自带标点，五语种独立开关与中英混输 |
| **FireRedASR2-CTC 极速版** | `740 MB` | 中 / 英 | 8GB+ 次旗舰/旗舰芯片 | 非自回归并行架构，长句吞吐极快 |
| **SenseVoice 无损版 (FP32)** | `894 MB` | 中/英/粤/日/韩 | 8GB+ 次旗舰/旗舰芯片 | FP32 全精度权重，抗噪与混输细节更佳 |
| **Qwen3-ASR 0.6B (INT8)** | `937 MB` | 多语种 + 方言 | 8GB+ 旗舰芯片 | 原生支持自定义热词偏置与多种中文方言 |
| **FireRedASR2-AED 1.1B** | `1.46 GB` | 中 / 英 | 12GB+ 旗舰芯片（骁龙 8 Gen 2/3/Elite、天玑 9300+） | 注意力编解码旗舰 + 独立 `CT-Transformer` 标点大模型 |
| **Qwen3-ASR 1.7B (INT8)** | `2.24 GB` | 52 语种/方言 | 12GB/16GB+ 顶级旗舰芯片 | 端侧离线参数上限，复杂长句语义理解最强 |

## 下载与安装

1. 前往 [**GitHub Releases**](https://github.com/Lee-Juntong/CrispType/releases/latest) 下载最新的 `CrispType-android-arm64-v1.8.0.apk`（支持 Android 8.0 至 Android 16 的 64 位设备）。
2. 安装后打开桌面 **「轻言 CrispType」** 应用，按向导依次点击 **「1. 启用输入法」** 与 **「2. 切换为轻言」**。
3. 如需使用离线语音，在设置页「语音输入与模型管理」中点选任意带 **`推荐`** 标记的模型即可一键下载至本机。

> **无损覆盖升级承诺**：所有官方 Release 安装包均使用同一把持久化发布密钥签名（证书 SHA-256 指纹：`a525587df0695f95172b5ada789d07c11f3a63f3f537b4478abf4df83b026cae`）。后续升级新版本直接覆盖安装即可，**已下载的数 GB 离线语音模型、个人自学习词频、自定义热词与本地统计数据均完整保留**。

## 从源码构建

项目采用纯原生 Kotlin 零第三方广告/统计依赖架构，可通过 Android Studio / Gradle 或命令行 Android SDK 工具链可复现构建：

```bash
# 1. 生成自适应桌面图标资源与构建宽松许可证基础词库 (首次构建可选)
pip install pillow
python3 scripts/materialize_v173_assets.py

# 2. 使用 Gradle 构建 Release 安装包 (需配置 ANDROID_HOME 与 JDK 17)
./gradlew assembleRelease
```

完整的无 Gradle 纯 Android SDK (`aapt2` + `kotlinc 2.0.21` + `d8` + `sherpa-onnx v2.0.4`) 可复现流水线详见 [`.github/workflows/release-apk.yml`](.github/workflows/release-apk.yml)。

## 许可证

本项目源码采用 [**MIT Non-Commercial License 1.1 (`MITNC-1.1`)**](LICENSE) 授权（个人使用、学术研究、安全审计与非商业修改分发完全自由；商业用途需取得作者书面授权，且明确保留 TDM / AI 训练权利）。内置词库与第三方开源组件许可声明详见 [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md)。

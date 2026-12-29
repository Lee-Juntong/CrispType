# 轻言 CrispType (v1.7.3)

**轻言（CrispType）** 是一款面向 **全品牌 Android 8.0–16（`arm64-v8a`）** 的开源纯净 26 键中英文双语与本地离线流式语音输入法（许可证：`MITNC-1.1`）。

## 核心特性

- **全安卓机型通用适配**：动态感知 `WindowInsets` 导航栏高度（自动兼容全面屏手势、Android 15/16 Edge-to-Edge 与传统三键导航栏防遮挡）及屏幕物理圆角曲率，覆盖骁龙、天玑、三星 Exynos、Google Tensor、海思麒麟与紫光展锐全系设备画像。
- **中英双模式、英文错词矫正与全半角标点联动**：
  - 英文默认采用「单字直出」，也可在键盘顶栏一键切换「词语联想」；切换至英文模式时，26 键上滑副符号、底栏标点、`符` 面板与 `123` 键盘自动切换为半角 ASCII。
  - 内置加权 Damerau-Levenshtein 英文拼写纠错模型，打错单词时在候选栏实时提供正确拼写建议（敲完空格后仍支持一键回溯替换）。
  - 单步原子 `InputConnection.commitText` 上屏机制，彻底兼容 Jetpack Compose / WebView 输入框。
- **紧凑 70% 贴边单手模式**：在键盘区向左/向右单指横滑即可切换至 70% 宽度的左/右手紧凑单手布局，反向横滑或点击侧栏即可恢复全宽。
- **7 档本地离线语音 + 可选云端直连（默认纯离线）**：
  - 支持 `Paraformer 79MB`、`SenseVoice 229MB / 894MB (FP32)`、`FireRedASR2-CTC 740MB`、`Qwen3-ASR 0.6B (937MB) / 1.7B (2.24GB)`、`FireRedASR2-AED 1.1B + CT-Transformer 标点 (1.46GB)` 共 7 档本地模型。
  - 唤起键盘后台自动预热模型与内存级 `Silero-VAD`，支持按住空格实时流式预览、整句高精度定稿及口语冗余语气词过滤。
  - 可选配置阿里云百炼、硅基流动、Groq 或 OpenAI 兼容语音接口（默认关闭，仅用户手动开启时调用，无网自动回退本地模型）。
- **现代新热词同步与双端联动**：内置 23 万现代中英词库与高频新热词，支持一键/定期增量同步在线热词、免注音添加自定义热词及导入 `.dict.yaml / .txt` 词表，热词同时作用于拼音打字与语音识别同音纠偏。

## 许可证

本项目采用 **MIT Non-Commercial License 1.1 (`MITNC-1.1`)** 授权，详见 [`LICENSE`](LICENSE) 与 [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md)。

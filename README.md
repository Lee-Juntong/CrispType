# 轻言 CrispType v1.2.0

[![License: MITNC-1.1](https://img.shields.io/badge/License-MITNC--1.1-red.svg)](LICENSE)

**轻言（CrispType）** 是一款专为 **小米 14 Pro（骁龙 8 Gen 3 `arm64-v8a` · Xiaomi HyperOS）** 深度调优、同时无缝自适应全品牌 Android 8.0+ 机型的中英文双语 + 端侧离线「去无意义停顿 / 去语气助词」语音输入法。

本项目原创源码与架构采用 **[MIT + No Capture License (MITNC-1.1)](LICENSE)**（`SPDX-License-Identifier: LicenseRef-MITNC-1.1`）发布。

## 核心架构与合规词库设计

| 模块 | 采用基座与许可边界 | v1.2.0 工程设计与深度优化 |
| :--- | :--- | :--- |
| **1:1 小米 HyperOS 极简 UI** | 原生自定义 Canvas 键帽引擎 `HyperOsKeyCapView.kt` (`MITNC-1.1`) | `#EFF1F5` 浅灰磨砂底板 + `#FFFFFF` 纯白微立体键帽（`#DFE3EA` 功能键、1dp 底部立体阴影、7.5dp 圆角）；全字母键顶栏副符号（`1..0`、`~!@#%“”*?`、`()-_:;、`，支持**任意键上滑或长按直出**）；7 键底栏 `符 \| 123 \| , \| [🎤+␣] \| 。 \| 中/英 \| ↵`（绝对居中矢量空心圆中文句号 `。` + 左右底角 `22dp` 外圆角贴合手机屏幕 R 角 + 全面屏手势条避让 + 折叠屏/平板 `sw600dp+` 自动居中缩宽）。 |
| **双层合规双语词库架构** | 内置 **Apache-2.0 + MIT + Unlicense**（零 GPL 传染）+ 可选本机直连在线导入 | 出厂内置 **190,017 条 100% 宽松合规中英词条**（Google AOSP `PinyinIME` 6.5 万真实语料词频 + `mozillazg` MIT 现代词组/成语共 165,000 中文词条 + 25,017 英文/技术词条），确保仓库与安装包 **100% 纯净适用 `MITNC-1.1`**；同时在 App 设置页提供**「一键在线拉取雾凇 (`rime-ice`) 22万+ 完整增强词库」**（手机直连上游下载至本机私有目录并实时热重载，支持随时一键切回内置纯净词库）。 |
| **零常驻负担动态运存离线语音** | [`k2-fsa/sherpa-onnx`](https://github.com/k2-fsa/sherpa-onnx) `v2.0.4` (`Apache-2.0`) + `Silero VAD` (`MIT`) | **录音同步懒预热 + 3 分钟闲置自动卸载 (`recognizer.release()`) + `onTrimMemory()` 系统低内存瞬时回收**：平时打字仅占 **~55–65 MB**；按住语音键说话期间后台并行加载模型（松手 **0 冷启动等待**），闲置或游戏/相机内存吃紧时自动释放 ~300 MB 原生堆。提供 **229MB SenseVoiceSmall 旗舰双语版** 与 **79MB Paraformer-Small 轻量省运存版** 一键镜像下载。 |
| **三级停顿与语气词净音管线** | `DisfluencyOptimizer.kt` (`MITNC-1.1`) + 可选 `Qwen3.5-0.8B` 端侧润色 | **Tier-1**：自动合并 `≤ 1.90s` 句中思考停顿并桥接为 `160ms` 自然气口，100% 消除传统 VAD 断句碎裂与 SenseVoice 短语气词日文假名幻觉（`あ/うん`），识别提速 27%–39%；**Tier-2 (`<0.2ms`)**：剥离 `呃/嗯/唔/uh/um`、口吃去重（保护 `看看/想想` 等 35 组叠词）、口误自愈（`周三，呃不对，周四`→`周四`）及**多义口癖上下文消歧**（删句首废话 `呃，那个我今天…`，保留指代 `把那个配置文件` 与判断 `这就是…`）；**Tier-3（可选懒触发）**：默认预设 **2026.03 `Qwen3.5-0.8B-Q4_K_M`**（非思考模式零延迟 + `<transcript>` 三重反幻觉护栏 + `llama-server --sleep-idle-seconds 180` 自动休眠）。 |

## 持久化签名与一键激活 GitHub Actions 自动发版

1. **配置持久化签名密钥（保证后续升级无缝覆盖安装）**：在仓库 `Settings -> Secrets and variables -> Actions` 中添加私有密钥包 `CRISPTYPE_SIGNING_README.txt` 中的 4 项 Secrets：`SIGNING_KEYSTORE_BASE64`、`SIGNING_KEY_ALIAS`、`SIGNING_STORE_PASSWORD`、`SIGNING_KEY_PASSWORD`。
2. **激活自动构建并发布 Release APK**：打开 [`ci/release-apk.yml`](ci/release-apk.yml) 点击右上角 **Edit**，将路径重命名为 `.github/workflows/release-apk.yml` 提交即可自动编译并发布 `v1.2.0` Release APK；或直接在 [新建 Release 页面](https://github.com/Lee-Juntong/CrispType/releases/new?tag=v1.2.0&title=CrispType+v1.2.0) 拖入已签名的 `CrispType-android-arm64-v1.2.0.apk`。

第三方宽松开源组件声明详见 [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md)。

# Third-Party Open-Source Notices

CrispType (轻言) original source code, architecture, disfluency pipeline, and UI renderer are licensed under **MITNC-1.1** (`LicenseRef-MITNC-1.1`, see [`LICENSE`](LICENSE)).

All pre-bundled third-party libraries and lexicon datasets distributed with CrispType use permissive licenses (**Apache-2.0**, **MIT**, and **The Unlicense**) with **zero GPL/AGPL/CC-BY-SA copyleft data bundled**:

1. **`k2-fsa/sherpa-onnx` (`v2.0.4`)** — Licensed under the **Apache License 2.0** (`https://github.com/k2-fsa/sherpa-onnx`).
2. **`Silero VAD`** — Licensed under the **MIT License** (`https://github.com/snakers4/silero-vad`).
3. **`mozillazg/pinyin-data` & `mozillazg/phrase-pinyin-data` (`pinyin.txt`, `zdic_cibs.txt`, `zdic_cybs.txt`; excluding `cc_cedict.txt`)** — Licensed under the **MIT License** (`https://github.com/mozillazg/pinyin-data`, `https://github.com/mozillazg/phrase-pinyin-data`).
4. **`first20hours/google-10000-english`** — Licensed under the **MIT License**, and **`dwyl/english-words`** — Released under **The Unlicense** (Public Domain).
5. **Android Open Source Project `PinyinIME` 65,105-word Mandarin Frequency Dictionary** — Licensed under the **Apache License 2.0**:

> **Note on Optional End-User Runtime Downloads**: Optional speech recognition weights (`SenseVoiceSmall`, `Paraformer-Small`) and optional third-party extended dictionaries (`iDvel/rime-ice`, GPL-3.0) are **not** bundled in this repository or APK. If an end user chooses to trigger the in-app online downloader, files are fetched directly from upstream hosts onto the user's local device private storage (`filesDir`) for personal runtime use.

```text
Copyright (c) 2009, The Android Open Source Project

   Licensed under the Apache License, Version 2.0 (the "License");
   you may not use this file except in compliance with the License.

   Unless required by applicable law or agreed to in writing, software
   distributed under the License is distributed on an "AS IS" BASIS,
   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
   See the License for the specific language governing permissions and
   limitations under the License.
```

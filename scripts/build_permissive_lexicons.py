#!/usr/bin/env python3
# SPDX-License-Identifier: LicenseRef-MITNC-1.1
# Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.
"""
Builds 100% GPL-free, permissive-licensed (Apache-2.0 + MIT + Unlicense) bundled CN/EN lexicons
and empirical spoken Mandarin bigrams for CrispType (轻言) v2.5.0:
  1. Android AOSP PinyinIME rawdict_utf16_65105_freq.txt (Apache-2.0, 65,105 corpus-weighted entries)
  2. fxsjy/jieba dict.txt (MIT, 349,046 corpus-weighted modern Chinese words, annotated with mozillazg MIT pinyin)
  3. mozillazg/pinyin-data kMandarin_8105.txt (MIT, 8,105 standard Hanzi)
  4. mozillazg/phrase-pinyin-data pinyin.txt + zdic_cibs.txt + zdic_cybs.txt (MIT, strictly excluding CC-CEDICT)
  5. rspeer/wordfreq (Apache-2.0) modern spoken/web Mandarin & full A-Z English Zipf frequencies
  6. dwyl/english-words (Unlicense) + curated modern mobile/UI/conversational & 2026 AI/TCS vocabulary (MITNC-1.1)
  7. Empirical spoken Mandarin bigrams mined from Apache-2.0 multi-turn dialogue corpora (kdconv, crosswoz, ShareGPT-90k)
"""
import json
import math
import os
import re
import subprocess
import zipfile
from collections import Counter

ROOT_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS_DIR = os.path.join(ROOT_DIR, "app", "src", "main", "assets")
CACHE_DIR = os.environ.get("LEX_CACHE_DIR", "/tmp/crisptype_work/lex_sources")
os.makedirs(ASSETS_DIR, exist_ok=True)
os.makedirs(CACHE_DIR, exist_ok=True)

UA = "Mozilla/5.0 (compatible; Google-Agent; +https://developers.google.com/crawling/docs/crawlers-fetchers/google-agent)"

SOURCES = {
    "rawdict_utf16_65105_freq.txt": "https://raw.githubusercontent.com/dongyuwei/web-pinyin-ime/master/ime/src/script/rawdict_utf16_65105_freq.txt",
    "jieba_dict.txt": "https://raw.githubusercontent.com/fxsjy/jieba/master/jieba/dict.txt",
    "kMandarin_8105.txt": "https://raw.githubusercontent.com/mozillazg/pinyin-data/master/kMandarin_8105.txt",
    "moz_pinyin.txt": "https://raw.githubusercontent.com/mozillazg/phrase-pinyin-data/master/pinyin.txt",
    "zdic_cibs.txt": "https://raw.githubusercontent.com/mozillazg/phrase-pinyin-data/master/zdic_cibs.txt",
    "zdic_cybs.txt": "https://raw.githubusercontent.com/mozillazg/phrase-pinyin-data/master/zdic_cybs.txt",
    "words_alpha.txt": "https://raw.githubusercontent.com/dwyl/english-words/master/words_alpha.txt",
}

for fname, url in SOURCES.items():
    fpath = os.path.join(CACHE_DIR, fname)
    if not os.path.exists(fpath) or os.path.getsize(fpath) == 0:
        subprocess.run(["curl", "--retry", "4", "-L", "-sS", "-A", UA, "-o", fpath, url], check=True)

TONE_MAP = {
    "ā": "a", "á": "a", "ǎ": "a", "à": "a",
    "ē": "e", "é": "e", "ě": "e", "è": "e",
    "ī": "i", "í": "i", "ǐ": "i", "ì": "i",
    "ō": "o", "ó": "o", "ǒ": "o", "ò": "o",
    "ū": "u", "ú": "u", "ǔ": "u", "ù": "u",
    "ǖ": "v", "ǘ": "v", "ǚ": "v", "ǜ": "v", "ü": "v",
    "ń": "n", "ň": "n", "ǹ": "n", "ḿ": "m",
}

def strip_tone(syl: str) -> str:
    out = []
    for ch in syl.strip().lower():
        if ch in TONE_MAP:
            out.append(TONE_MAP[ch])
        elif "a" <= ch <= "z":
            out.append(ch)
    return "".join(out)

cn_entries = {}
char_default_py = {}
phrase_known_py = {}

def add_cn(word: str, py_parts: list[str], weight: int):
    if not word or len(word) > 8 or not py_parts:
        return
    clean_parts = [strip_tone(p) for p in py_parts]
    if any(not p for p in clean_parts):
        return
    joined = "'".join(clean_parts)
    key = (word, joined)
    if weight > cn_entries.get(key, -1):
        cn_entries[key] = weight
    if len(word) >= 2 and word not in phrase_known_py:
        phrase_known_py[word] = clean_parts

with open(os.path.join(CACHE_DIR, "kMandarin_8105.txt"), "r", encoding="utf-8") as f:
    for line in f:
        s = line.strip()
        if not s or s.startswith("#") or ":" not in s or "#" not in s:
            continue
        left, comment = s.split("#", 1)
        hanzi = comment.strip()[:1]
        pys_all = [strip_tone(x) for x in left.split(":", 1)[1].strip().split(",") if strip_tone(x)]
        if hanzi and pys_all:
            char_default_py[hanzi] = pys_all[0]
            for idx, py_one in enumerate(pys_all[:3]):
                add_cn(hanzi, [py_one], 420 if idx == 0 else 240)

COMMON_CHAR_DEFAULTS = {
    "的": "de", "了": "le", "着": "zhe", "得": "de", "地": "de",
    "和": "he", "还": "hai", "都": "dou", "为": "wei", "长": "chang",
    "行": "xing", "重": "zhong", "发": "fa", "只": "zhi", "要": "yao",
    "会": "hui", "好": "hao", "看": "kan", "没": "mei", "大": "da",
    "中": "zhong", "上": "shang", "下": "xia", "不": "bu", "一": "yi",
    "什": "shen", "么": "me", "觉": "jue", "乐": "le", "数": "shu",
    "调": "tiao", "传": "chuan", "弹": "tan", "更": "geng", "相": "xiang",
    "选": "xuan", "词": "ci", "滑": "hua", "划": "hua", "特": "te",
}
char_default_py.update(COMMON_CHAR_DEFAULTS)

aosp_text = open(os.path.join(CACHE_DIR, "rawdict_utf16_65105_freq.txt"), "rb").read().decode("utf-16")
for line in aosp_text.splitlines():
    parts = line.strip().split()
    if len(parts) >= 4:
        word = parts[0]
        try:
            freq = max(0.5, float(parts[1]))
        except ValueError:
            freq = 10.0
        pys = parts[3:]
        len_mult = 1.35 if len(word) >= 2 else 0.95
        wt = int(math.sqrt(freq) * 90.0 * len_mult) + (700 if len(word) >= 2 else 450)
        add_cn(word, pys, wt)
        if len(word) == 1 and pys:
            sp = strip_tone(pys[0])
            if sp and freq > 5000:
                char_default_py[word] = sp

for fname, base_wt in [
    ("moz_pinyin.txt", 720),
    ("zdic_cybs.txt", 520),
    ("zdic_cibs.txt", 380),
]:
    with open(os.path.join(CACHE_DIR, fname), "r", encoding="utf-8") as f:
        for line in f:
            s = line.split("#", 1)[0].strip()
            if not s or ":" not in s:
                continue
            word, py_str = s.split(":", 1)
            word = word.strip()
            pys = [strip_tone(x) for x in py_str.strip().split()]
            if 2 <= len(word) <= 7 and len(pys) == len(word) and all(pys):
                phrase_known_py[word] = pys
                add_cn(word, pys, base_wt)

with open(os.path.join(CACHE_DIR, "jieba_dict.txt"), "r", encoding="utf-8") as f:
    for line in f:
        parts = line.strip().split()
        if len(parts) < 2:
            continue
        word = parts[0]
        if not (2 <= len(word) <= 6):
            continue
        if not all("\u4e00" <= ch <= "\u9fff" for ch in word):
            continue
        try:
            freq = int(parts[1])
        except ValueError:
            continue
        if freq < 3:
            continue
        pys = phrase_known_py.get(word)
        if pys is None:
            fallback = [char_default_py.get(ch, "") for ch in word]
            if all(fallback):
                pys = fallback
        if pys is not None:
            wt = int(math.sqrt(freq) * 145.0) + 850
            add_cn(word, pys, wt)

try:
    from wordfreq import get_frequency_dict
    HAS_WORDFREQ = True
except ImportError:
    HAS_WORDFREQ = False

if HAS_WORDFREQ:
    zh_freq_dict = get_frequency_dict("zh")
    for w, prob in zh_freq_dict.items():
        if not (2 <= len(w) <= 7) or prob <= 0.0:
            continue
        if not all("\u4e00" <= ch <= "\u9fff" for ch in w):
            continue
        zf = math.log10(prob) + 9.0
        if zf < 2.15:
            continue
        pys = phrase_known_py.get(w)
        if pys is None:
            fallback = [char_default_py.get(ch, "") for ch in w]
            if all(fallback):
                pys = fallback
        if pys is not None:
            wt = int(((zf - 1.85) ** 2.35) * 4350.0) + 913
            if wt % 500 == 0:
                wt += 7
            add_cn(w, pys, min(wt, 175003))

MODERN_PHRASES = [
    ("轻言", "qing'yan", 220001),
    ("轻言输入法", "qing'yan'shu'ru'fa", 215001),
    ("输入法", "shu'ru'fa", 165001),
    ("另外", "ling'wai", 148001),
    ("需要", "xu'yao", 172001),
    ("我需要", "wo'xu'yao", 155001),
    ("时候", "shi'hou", 178001),
    ("的时候", "de'shi'hou", 168001),
    ("上滑", "shang'hua", 142001),
    ("下滑", "xia'hua", 132001),
    ("左滑", "zuo'hua", 128001),
    ("右滑", "you'hua", 128001),
    ("横滑", "heng'hua", 120001),
    ("长按", "chang'an", 132001),
    ("双击", "shuang'ji", 125001),
    ("点击", "dian'ji", 140001),
    ("手势", "shou'shi", 135001),
    ("选词", "xuan'ci", 145001),
    ("候选词", "hou'xuan'ci", 136001),
    ("词库", "ci'ku", 138001),
    ("功能", "gong'neng", 162001),
    ("中文", "zhong'wen", 165001),
    ("英文", "ying'wen", 158001),
    ("英语", "ying'yu", 158001),
    ("粤语", "yue'yu", 135001),
    ("日语", "ri'yu", 138001),
    ("韩语", "han'yu", 135001),
    ("单手", "dan'shou", 135001),
    ("单手模式", "dan'shou'mo'shi", 142001),
    ("设置", "she'zhi", 165001),
    ("界面", "jie'mian", 148001),
    ("输入框", "shu'ru'kuang", 142001),
    ("流式", "liu'shi", 128001),
    ("流式输出", "liu'shi'shu'chu", 138001),
    ("语音输入", "yu'yin'shu'ru", 152001),
    ("语音", "yu'yin", 156001),
    ("输出", "shu'chu", 145001),
    ("输入", "shu'ru", 165001),
    ("修改", "xiu'gai", 148001),
    ("你好", "ni'hao", 175001),
    ("为什么", "wei'shen'me", 180001),
    ("不知道", "bu'zhi'dao", 176001),
    ("现在", "xian'zai", 186001),
    ("可以", "ke'yi", 190001),
    ("没有", "mei'you", 190001),
    ("不是", "bu'shi", 192001),
    ("知道", "zhi'dao", 188001),
    ("怎么", "zen'me", 186001),
    ("怎么办", "zen'me'ban", 172001),
    ("怎么样", "zen'me'yang", 168001),
    ("什么", "shen'me", 190001),
    ("这个", "zhe'ge", 186001),
    ("那个", "na'ge", 165001),
    ("我们", "wo'men", 188001),
    ("你们", "ni'men", 165001),
    ("他们", "ta'men", 165001),
    ("今天", "jin'tian", 182001),
    ("觉得", "jue'de", 178001),
    ("已经", "yi'jing", 178001),
    ("我觉得", "wo'jue'de", 176001),
    ("你觉得", "ni'jue'de", 152001),
    ("我现在", "wo'xian'zai", 154001),
    ("我已经", "wo'yi'jing", 152001),
    ("我可以", "wo'ke'yi", 152001),
    ("我知道", "wo'zhi'dao", 156001),
    ("我不知道", "wo'bu'zhi'dao", 154001),
    ("我在用", "wo'zai'yong", 158001),
    ("你在用", "ni'zai'yong", 138001),
    ("正在用", "zheng'zai'yong", 146001),
    ("在用", "zai'yong", 148001),
    ("老师", "lao'shi", 172001),
    ("历史", "li'shi", 160001),
    ("临时", "lin'shi", 140001),
    ("来说", "lai'shuo", 136001),
    ("原来", "yuan'lai", 168001),
    ("这里", "zhe'li", 166001),
    ("晚上", "wan'shang", 166001),
    ("是不是", "shi'bu'shi", 164001),
    ("能不能", "neng'bu'neng", 160001),
    ("有没有", "you'mei'you", 162001),
    ("好不好", "hao'bu'hao", 154001),
    ("差不多", "cha'bu'duo", 158001),
    ("没问题", "mei'wen'ti", 162001),
    ("没关系", "mei'guan'xi", 160001),
    ("吃了", "chi'le", 158001),
    ("买了", "mai'le", 145001),
    ("去了", "qu'le", 145001),
    ("来了", "lai'le", 152001),
    ("好了", "hao'le", 156001),
    ("算了", "suan'le", 146001),
    ("算了吧", "suan'le'ba", 132001),
    ("好用", "hao'yong", 158001),
    ("好用多了", "hao'yong'duo'le", 168001),
    ("顺手多了", "shun'shou'duo'le", 142001),
    ("差远了", "cha'yuan'le", 136001),
    ("有一说一", "you'yi'shuo'yi", 132001),
    ("没必要", "mei'bi'yao", 144001),
    ("看情况", "kan'qing'kuang", 138001),
    ("无所谓", "wu'suo'wei", 140001),
    ("来不及", "lai'bu'ji", 142001),
    ("加上", "jia'shang", 146001),
    ("好看", "hao'kan", 156001),
    ("很快", "hen'kuai", 152001),
    ("测试", "ce'shi", 162001),
    ("意义", "yi'yi", 156001),
    ("设计", "she'ji", 156001),
    ("便宜", "pian'yi", 154001),
    ("编译", "bian'yi", 138001),
    ("变异", "bian'yi", 140001),
    ("线程", "xian'cheng", 132001),
    ("现成", "xian'cheng", 136001),
    ("语料", "yu'liao", 128001),
    ("预料", "yu'liao", 134001),
    ("引理", "yin'li", 124001),
    ("引力", "yin'li", 132001),
    ("上界", "shang'jie", 124001),
    ("下界", "xia'jie", 124001),
    ("上街", "shang'jie", 128001),
    ("收敛", "shou'lian", 132001),
    ("手链", "shou'lian", 126001),
    ("同构", "tong'gou", 118001),
    ("子图", "zi'tu", 112001),
    ("超立方体", "chao'li'fang'ti", 108001),
    ("样本压缩", "yang'ben'ya'suo", 112001),
    ("上冻", "shang'dong", 54001),
    ("智能体", "zhi'neng'ti", 148001),
    ("提示词", "ti'shi'ci", 146001),
    ("思维链", "si'wei'lian", 138001),
    ("多模态", "duo'mo'tai", 142001),
    ("上下文", "shang'xia'wen", 150001),
    ("小模型", "xiao'mo'xing", 144001),
    ("端侧", "duan'ce", 144001),
    ("端侧模型", "duan'ce'mo'xing", 148001),
    ("大模型", "da'mo'xing", 160001),
    ("微调", "wei'tiao", 138001),
    ("算力", "suan'li", 146001),
    ("量化", "liang'hua", 140001),
    ("推理", "tui'li", 144001),
    ("容错", "rong'cuo", 128001),
    ("内卷", "nei'juan", 126001),
    ("情绪价值", "qing'xu'jia'zhi", 132001),
    ("松弛感", "song'chi'gan", 128001),
    ("草台班子", "cao'tai'ban'zi", 126001),
    ("性价比", "xing'jia'bi", 146001),
]
for w, py, wt in MODERN_PHRASES:
    cn_entries[(w, py)] = max(wt, cn_entries.get((w, py), 0))

singles = [item for item in cn_entries.items() if len(item[0][0]) == 1]
multis = [item for item in cn_entries.items() if len(item[0][0]) >= 2]
singles_sorted = sorted(singles, key=lambda x: -x[1])
multis_sorted = sorted(multis, key=lambda x: (-x[1], len(x[0][0])))[: (235000 - len(singles_sorted))]
sorted_cn = sorted(singles_sorted + multis_sorted, key=lambda x: (-x[1], len(x[0][0])))

en_entries = {}
valid_alpha_set = set()
with open(os.path.join(CACHE_DIR, "words_alpha.txt"), "r", encoding="utf-8") as f:
    for line in f:
        w = line.strip()
        if 2 <= len(w) <= 22 and w.isalpha() and w.isascii():
            valid_alpha_set.add(w.lower())

if HAS_WORDFREQ:
    en_freq_dict = get_frequency_dict("en")
    for w, prob in sorted(en_freq_dict.items(), key=lambda kv: -kv[1]):
        if prob <= 0.0:
            continue
        wl = w.lower()
        if not (2 <= len(wl) <= 22 and wl.isalpha() and wl.isascii()):
            continue
        if len(wl) <= 3 and wl not in valid_alpha_set:
            continue
        zf = math.log10(prob) + 9.0
        if zf < 2.35:
            continue
        wt = int(((zf - 1.80) ** 2.15) * 2600.0) + 450
        en_entries[wl] = (wl, min(wt, 96000))
        if len(en_entries) >= 56000:
            break

if len(en_entries) < 20000:
    per_letter = {}
    for wl in sorted(valid_alpha_set, key=lambda s: (len(s), s)):
        c0 = wl[0]
        if per_letter.get(c0, 0) < 2000:
            per_letter[c0] = per_letter.get(c0, 0) + 1
            en_entries[wl] = (wl, max(400, 12000 - len(wl) * 700))

CURATED_TECH_AI_2026 = [
    ("CrispType", 99999), ("Neon", 99600), ("Astra", 99600), ("Opus", 99650),
    ("Sonnet", 99550), ("Haiku", 99300), ("Carbon", 99450), ("Claude", 99750),
    ("Gemini", 99800), ("DeepSeek", 99850), ("ChatGPT", 99850), ("OpenAI", 99800),
    ("Anthropic", 99400), ("Qwen", 99650), ("MiniCPM", 99550), ("Hunyuan", 99400),
    ("Gemma", 99450), ("Llama", 99500), ("Mistral", 99300), ("Grok", 99300),
    ("Perplexity", 99200), ("OpenCode", 99550), ("Windsurf", 99500), ("Cursor", 99650),
    ("Copilot", 99500), ("Trae", 99100), ("VSCode", 99500), ("Neovim", 99100),
    ("Ollama", 99400), ("vLLM", 99450), ("GGUF", 99450), ("LoRA", 99300),
    ("ONNX", 99450), ("MNN", 99350), ("NCNN", 99100), ("TensorRT", 99250),
    ("MLX", 99150), ("Triton", 99150), ("Sherpa", 99200), ("Paraformer", 98800),
    ("SenseVoice", 99100), ("SiliconFlow", 99200), ("DashScope", 99150),
    ("OpenRouter", 99200), ("HuggingFace", 99400), ("LangChain", 99200),
    ("LlamaIndex", 99100), ("GitHub", 99950), ("GitLab", 99300), ("Gitee", 98900),
    ("Android", 99900), ("Xiaomi", 99850), ("HyperOS", 99800), ("HarmonyOS", 99400),
    ("ColorOS", 99100), ("OriginOS", 99100), ("MagicOS", 99100), ("OneUI", 99100),
    ("Snapdragon", 99650), ("Dimensity", 99200), ("Qualcomm", 99200), ("NVIDIA", 99600),
    ("Apple", 99600), ("iPhone", 99650), ("iPad", 99400), ("macOS", 99450), ("iOS", 99550),
    ("Linux", 99550), ("Ubuntu", 99250), ("Debian", 99100), ("Windows", 99550),
    ("Docker", 99550), ("Kubernetes", 99350), ("Tailscale", 98900), ("Cloudflare", 99300),
    ("Vercel", 99150), ("Supabase", 99150), ("Redis", 99250), ("MySQL", 99250),
    ("Postgres", 99250), ("SQLite", 99250), ("Python", 99650), ("Kotlin", 99550),
    ("Java", 99500), ("JavaScript", 99500), ("TypeScript", 99550), ("Golang", 99300),
    ("Rust", 99450), ("Swift", 99300), ("React", 99450), ("Vue", 99300), ("Angular", 99150),
    ("NextJS", 99200), ("FastAPI", 99250), ("PyTorch", 99500), ("TensorFlow", 99300),
    ("NumPy", 99250), ("SciPy", 99150), ("Gradle", 99100), ("CMake", 99000),
    ("Lean", 99500), ("Mathlib", 99400), ("CaDiCaL", 99150), ("Kissat", 99000),
    ("Coq", 98900), ("Agda", 98800), ("Isabelle", 98800), ("LaTeX", 99350),
    ("arXiv", 99400), ("Zenodo", 99000), ("API", 99650), ("SDK", 99200), ("NDK", 98900),
    ("APK", 99450), ("AAB", 98900), ("JNI", 98900), ("LLM", 99650), ("SLM", 99350),
    ("ASR", 99300), ("TTS", 99150), ("VAD", 99000), ("RAG", 99350), ("MCP", 99400),
    ("Agent", 99450), ("Token", 99300), ("Prompt", 99350), ("Benchmark", 99150),
    ("Latency", 99000), ("Deploy", 99100), ("Container", 99100), ("Release", 99100),
    ("README", 99200), ("LICENSE", 99000), ("MITNC", 99100),
    ("WeChat", 99400), ("WhatsApp", 99300), ("Telegram", 99350), ("Discord", 99300),
    ("YouTube", 99500), ("TikTok", 99350), ("Bilibili", 99300), ("Zoom", 99200),
]
for w, wt in CURATED_TECH_AI_2026:
    en_entries[w.lower()] = (w, wt)

out_cn = os.path.join(ASSETS_DIR, "cn_lexicon.tsv")
out_en = os.path.join(ASSETS_DIR, "en_lexicon.tsv")
with open(out_cn, "w", encoding="utf-8") as f:
    for (w, py), wt in sorted_cn:
        f.write(f"{py}\t{w}\t{wt}\n")
with open(out_en, "w", encoding="utf-8") as f:
    for k, (w, wt) in sorted(en_entries.items(), key=lambda x: -x[1][1]):
        f.write(f"{k}\t{w}\t{wt}\n")

print(f"Built {len(sorted_cn):,} permissive CN ({len(singles_sorted):,} single-char + {len(multis_sorted):,} phrases) + {len(en_entries):,} permissive EN entries.")

DIALOGUE_SOURCES = [
    ("kdconv_film.json", "https://huggingface.co/datasets/thu-coai/kdconv/resolve/main/film/train.json", None),
    ("kdconv_music.json", "https://huggingface.co/datasets/thu-coai/kdconv/resolve/main/music/train.json", None),
    ("kdconv_travel.json", "https://huggingface.co/datasets/thu-coai/kdconv/resolve/main/travel/train.json", None),
    ("crosswoz.zip", "https://huggingface.co/datasets/ConvLab/crosswoz/resolve/main/data.zip", None),
    ("comp_cn_cont.jsonl", "https://huggingface.co/datasets/shareAI/ShareGPT-Chinese-English-90k/resolve/main/sharegpt_jsonl/computer_cn_26k_continue.jsonl", None),
    ("comp_zh_20m.jsonl", "https://huggingface.co/datasets/shareAI/ShareGPT-Chinese-English-90k/resolve/main/sharegpt_jsonl/computer_zh_26k(fixed).jsonl", "0-20971519"),
    ("gen_zh_cont.jsonl", "https://huggingface.co/datasets/shareAI/ShareGPT-Chinese-English-90k/resolve/main/sharegpt_jsonl/unknow_zh_38k_continue.jsonl", None),
]

harvest_dir = os.environ.get("HARVEST_CACHE_DIR", "/tmp/harvest_corpora")
os.makedirs(harvest_dir, exist_ok=True)
utterances = []

for fname, durl, byte_range in DIALOGUE_SOURCES:
    fpath = os.path.join(harvest_dir, fname)
    if not os.path.exists(fpath) or os.path.getsize(fpath) < 1024:
        cmd = ["curl", "--retry", "3", "--max-time", "25", "-L", "-sS", "-A", UA]
        if byte_range:
            cmd += ["-r", byte_range]
        cmd += ["-o", fpath, durl]
        subprocess.run(cmd, check=False)
    if not os.path.exists(fpath) or os.path.getsize(fpath) < 1024:
        continue
    try:
        if fname.startswith("kdconv_") and fname.endswith(".json"):
            data = json.loads(open(fpath, "r", encoding="utf-8", errors="ignore").read())
            for conv in data:
                for msg in conv.get("messages", []):
                    m = msg.get("message", "")
                    if m:
                        utterances.append(m)
        elif fname == "crosswoz.zip":
            with zipfile.ZipFile(fpath, "r") as zf:
                for zname in zf.namelist():
                    if zname.endswith(".json") and "train" in zname:
                        raw_js = zf.read(zname).decode("utf-8", errors="ignore")
                        obj = json.loads(raw_js)
                        items = obj.values() if isinstance(obj, dict) else obj
                        for dialog in items:
                            msgs = dialog.get("messages", []) if isinstance(dialog, dict) else []
                            for msg in msgs:
                                content = msg.get("content", "") if isinstance(msg, dict) else ""
                                if content:
                                    utterances.append(content)
        elif fname.endswith(".jsonl"):
            with open(fpath, "r", encoding="utf-8", errors="ignore") as jf:
                for raw_line in jf:
                    raw_line = raw_line.strip()
                    if not raw_line.startswith("{"):
                        continue
                    try:
                        row = json.loads(raw_line)
                    except Exception:
                        continue
                    for turn in row.get("conversation", row.get("conversations", [])):
                        if isinstance(turn, dict):
                            for k in ("human", "assistant", "value", "content"):
                                v = turn.get(k)
                                if isinstance(v, str) and v:
                                    utterances.append(v)
    except Exception:
        pass

known_vocab = {w for (w, _), _ in sorted_cn if 1 <= len(w) <= 4}
cjk_clause_re = re.compile(r"[\u4e00-\u9fff]{2,40}")

def segment_max_match(clause: str) -> list[str]:
    tokens = []
    i = 0
    n = len(clause)
    while i < n:
        matched = None
        for L in (4, 3, 2):
            if i + L <= n and clause[i:i+L] in known_vocab:
                matched = clause[i:i+L]
                i += L
                break
        if matched is None:
            matched = clause[i]
            i += 1
        tokens.append(matched)
    return tokens

bigram_counts = Counter()
for utt in utterances:
    for clause in cjk_clause_re.findall(utt):
        toks = segment_max_match(clause)
        for idx in range(len(toks) - 1):
            w1, w2 = toks[idx], toks[idx + 1]
            if w1 == w2 and len(w1) == 1:
                continue
            if len(w1) <= 3 and len(w2) <= 4:
                bigram_counts[(w1, w2)] += 1

out_bigrams = os.path.join(ASSETS_DIR, "mined_bigrams.tsv")
kept_bigrams = [(pair, cnt) for pair, cnt in bigram_counts.most_common(90000) if cnt >= 2][:60000]
with open(out_bigrams, "w", encoding="utf-8") as bf:
    for (w1, w2), cnt in kept_bigrams:
        bonus = min(48000, int(11500 + math.log1p(cnt) * 5600))
        bf.write(f"{w1}\t{w2}\t{bonus}\n")

print(f"Mined {len(kept_bigrams):,} empirical spoken bigrams from {len(utterances):,} Apache-2.0 dialogue utterances.")

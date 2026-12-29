#!/usr/bin/env python3
# SPDX-License-Identifier: LicenseRef-MITNC-1.1
# Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.
"""
Builds 100% GPL-free, permissive-licensed (Apache-2.0 + MIT + Unlicense) bundled CN/EN lexicons
for CrispType (轻言) v1.3.1:
  1. Android AOSP PinyinIME rawdict_utf16_65105_freq.txt (Apache-2.0, 65,105 corpus-weighted entries)
  2. fxsjy/jieba dict.txt (MIT, 349,046 corpus-weighted modern Chinese words, annotated with mozillazg MIT pinyin)
  3. mozillazg/pinyin-data kMandarin_8105.txt (MIT, 8,105 standard Hanzi)
  4. mozillazg/phrase-pinyin-data pinyin.txt + zdic_cibs.txt + zdic_cybs.txt (MIT, strictly excluding CC-CEDICT)
  5. Curated modern mobile/UI/conversational Chinese phrases (MITNC-1.1)
  6. first20hours/google-10000-english 20k.txt (MIT) + dwyl/english-words (Unlicense) + tech vocabulary
"""
import math
import os
import urllib.request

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
    "en_20k.txt": "https://raw.githubusercontent.com/first20hours/google-10000-english/master/20k.txt",
    "words_alpha.txt": "https://raw.githubusercontent.com/dwyl/english-words/master/words_alpha.txt",
}

import subprocess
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

# 1. Single-character primary pronunciations from kMandarin_8105 (MIT)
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

# Common polyphonic character defaults when annotating unannotated jieba phrases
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

# 2. Android AOSP PinyinIME corpus-weighted entries (Apache-2.0)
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
        # Boost multi-character words slightly over raw single chars for natural phrase-first selection
        len_mult = 1.35 if len(word) >= 2 else 0.95
        wt = int(math.sqrt(freq) * 90.0 * len_mult) + (700 if len(word) >= 2 else 450)
        add_cn(word, pys, wt)
        if len(word) == 1 and pys:
            sp = strip_tone(pys[0])
            if sp and freq > 5000:
                char_default_py[word] = sp

# 3. Load ALL mozillazg MIT phrase pronunciations (no alphabetical truncation!)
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

# 4. Merge fxsjy/jieba 349k modern corpus word frequencies (MIT)!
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

# 5. Curated modern daily conversational, mobile gesture & tech Chinese phrases (MITNC-1.1)
MODERN_PHRASES = [
    ("轻言", "qing'yan", 220000),
    ("轻言输入法", "qing'yan'shu'ru'fa", 215000),
    ("输入法", "shu'ru'fa", 165000),
    ("另外", "ling'wai", 148000),
    ("需要", "xu'yao", 172000),
    ("我需要", "wo'xu'yao", 155000),
    ("时候", "shi'hou", 178000),
    ("的时候", "de'shi'hou", 168000),
    ("上滑", "shang'hua", 142000),
    ("上划", "shang'hua", 136000),
    ("下滑", "xia'hua", 132000),
    ("下划", "xia'hua", 122000),
    ("左滑", "zuo'hua", 128000),
    ("右滑", "you'hua", 128000),
    ("横滑", "heng'hua", 120000),
    ("长按", "chang'an", 132000),
    ("双击", "shuang'ji", 125000),
    ("点击", "dian'ji", 140000),
    ("手势", "shou'shi", 135000),
    ("特效", "te'xiao", 140000),
    ("能有", "neng'you", 126000),
    ("选词", "xuan'ci", 145000),
    ("候选词", "hou'xuan'ci", 136000),
    ("词库", "ci'ku", 138000),
    ("功能", "gong'neng", 162000),
    ("垃圾", "la'ji", 136000),
    ("很垃圾", "hen'la'ji", 132000),
    ("好垃圾", "hao'la'ji", 124000),
    ("太丑了", "tai'chou'le", 125000),
    ("中文", "zhong'wen", 165000),
    ("英文", "ying'wen", 158000),
    ("英语", "ying'yu", 158000),
    ("粤语", "yue'yu", 135000),
    ("日语", "ri'yu", 138000),
    ("韩语", "han'yu", 135000),
    ("单手", "dan'shou", 135000),
    ("单手模式", "dan'shou'mo'shi", 142000),
    ("正常模式", "zheng'chang'mo'shi", 130000),
    ("设置", "she'zhi", 165000),
    ("设置界面", "she'zhi'jie'mian", 138000),
    ("界面", "jie'mian", 148000),
    ("输入框", "shu'ru'kuang", 142000),
    ("流式", "liu'shi", 132000),
    ("流式输出", "liu'shi'shu'chu", 138000),
    ("语音输入", "yu'yin'shu'ru", 152000),
    ("语音", "yu'yin", 156000),
    ("输出", "shu'chu", 145000),
    ("输入", "shu'ru", 155000),
    ("改动", "gai'dong", 128000),
    ("修改", "xiu'gai", 148000),
    ("你好", "ni'hao", 175000),
    ("为什么", "wei'shen'me", 172000),
    ("不知道", "bu'zhi'dao", 165000),
    ("现在", "xian'zai", 172000),
    ("可以", "ke'yi", 180000),
    ("没有", "mei'you", 178000),
    ("怎么", "zen'me", 174000),
    ("什么", "shen'me", 176000),
    ("这个", "zhe'ge", 175000),
    ("那个", "na'ge", 165000),
    ("我们", "wo'men", 180000),
    ("你们", "ni'men", 165000),
    ("他们", "ta'men", 165000),
    ("觉得", "jue'de", 162000),
    ("希望", "xi'wang", 158000),
    ("支持", "zhi'chi", 160000),
    ("默认", "mo'ren", 146000),
    ("开启", "kai'qi", 142000),
    ("关闭", "guan'bi", 142000),
    ("恢复", "hui'fu", 145000),
    ("丝滑", "si'hua", 132000),
    ("流畅", "liu'chang", 138000),
    ("卡顿", "ka'dun", 128000),
    ("延迟", "yan'chi", 134000),
    ("报错", "bao'cuo", 136000),
    ("修复", "xiu'fu", 140000),
    ("优化", "you'hua", 146000),
    ("更新", "geng'xin", 150000),
    ("下载", "xia'zai", 152000),
    ("安装", "an'zhuang", 150000),
    ("测试", "ce'shi", 150000),
    ("代码", "dai'ma", 152000),
    ("仓库", "cang'ku", 138000),
    ("开源", "kai'yuan", 145000),
    ("小米", "xiao'mi", 158000),
    ("小米 14 Pro", "xiao'mi", 150000),
    ("澎湃 OS", "peng'pai", 152000),
    ("骁龙 8 Gen 3", "xiao'long", 148000),
    ("人工智能", "ren'gong'zhi'neng", 168000),
    ("大模型", "da'mo'xing", 160000),
    ("端侧模型", "duan'ce'mo'xing", 148000),
    ("语音转文字", "yu'yin'zhuan'wen'zi", 155000),
    ("中英双语", "zhong'ying'shuang'yu", 155000),
    ("中英文混输", "zhong'ying'wen'hun'shu", 155000),
    ("剪贴板", "jian'tie'ban", 136000),
    ("微信", "wei'xin", 165000),
    ("小红书", "xiao'hong'shu", 142000),
    ("抖音", "dou'yin", 145000),
]
for w, py, wt in MODERN_PHRASES:
    cn_entries[(w, py)] = max(wt, cn_entries.get((w, py), 0))

# Keep ALL 8,105 single characters + top multi-char phrases up to 200,000 entries total!
singles = [item for item in cn_entries.items() if len(item[0][0]) == 1]
multis = [item for item in cn_entries.items() if len(item[0][0]) >= 2]
singles_sorted = sorted(singles, key=lambda x: -x[1])
multis_sorted = sorted(multis, key=lambda x: (-x[1], len(x[0][0])))[: (205000 - len(singles_sorted))]
sorted_cn = sorted(singles_sorted + multis_sorted, key=lambda x: (-x[1], len(x[0][0])))

en_entries = {}
with open(os.path.join(CACHE_DIR, "en_20k.txt"), "r", encoding="utf-8") as f:
    for idx, line in enumerate(f):
        w = line.strip()
        if 2 <= len(w) <= 24 and w.isalpha():
            wt = max(500, 50000 - idx * 2)
            en_entries[w.lower()] = (w, wt)

with open(os.path.join(CACHE_DIR, "words_alpha.txt"), "r", encoding="utf-8") as f:
    for line in f:
        w = line.strip()
        if 4 <= len(w) <= 16 and w.isalpha() and w.lower() not in en_entries:
            en_entries[w.lower()] = (w, 350)
            if len(en_entries) >= 25000:
                break

for w, wt in [
    ("CrispType", 99999), ("GitHub", 99995), ("Android", 99990), ("Xiaomi", 99900),
    ("HyperOS", 99850), ("Snapdragon", 99800), ("deploy", 99500), ("Docker", 99500),
    ("container", 99000), ("build", 99000), ("latency", 98500), ("fix", 98500),
    ("API", 99600), ("SDK", 98000), ("APK", 99200), ("ONNX", 98500),
    ("SenseVoice", 98500), ("Paraformer", 98200), ("Qwen", 98500), ("Kotlin", 98500),
    ("Gradle", 98000), ("Lean", 98800), ("Mathlib", 98500), ("Python", 99000),
    ("Linux", 99000), ("Release", 98500), ("Tailscale", 98200), ("MITNC", 99000),
]:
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

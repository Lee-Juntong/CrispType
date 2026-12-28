#!/usr/bin/env python3
# SPDX-License-Identifier: LicenseRef-MITNC-1.1
# Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.
"""
Builds 100% GPL-free, permissive-licensed (Apache-2.0 + MIT + Unlicense) bundled CN/EN lexicons
for CrispType (轻言):
  1. Android AOSP PinyinIME rawdict_utf16_65105_freq.txt (Apache-2.0, 65,105 corpus-weighted entries)
  2. mozillazg/pinyin-data kMandarin_8105.txt (MIT, 8,105 standard Hanzi)
  3. mozillazg/phrase-pinyin-data pinyin.txt + zdic_cibs.txt + zdic_cybs.txt (MIT, strictly excluding CC-CEDICT)
  4. first20hours/google-10000-english 20k.txt (MIT) + dwyl/english-words (Unlicense) + tech vocabulary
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
    "kMandarin_8105.txt": "https://raw.githubusercontent.com/mozillazg/pinyin-data/master/kMandarin_8105.txt",
    "moz_pinyin.txt": "https://raw.githubusercontent.com/mozillazg/phrase-pinyin-data/master/pinyin.txt",
    "zdic_cibs.txt": "https://raw.githubusercontent.com/mozillazg/phrase-pinyin-data/master/zdic_cibs.txt",
    "zdic_cybs.txt": "https://raw.githubusercontent.com/mozillazg/phrase-pinyin-data/master/zdic_cybs.txt",
    "en_20k.txt": "https://raw.githubusercontent.com/first20hours/google-10000-english/master/20k.txt",
    "words_alpha.txt": "https://raw.githubusercontent.com/dwyl/english-words/master/words_alpha.txt",
}

for fname, url in SOURCES.items():
    fpath = os.path.join(CACHE_DIR, fname)
    if not os.path.exists(fpath) or os.path.getsize(fpath) == 0:
        req = urllib.request.Request(url, headers={"User-Agent": UA})
        with urllib.request.urlopen(req, timeout=45) as resp, open(fpath, "wb") as out:
            out.write(resp.read())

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

def add_cn(word: str, py_parts: list[str], weight: int):
    if not word or len(word) > 8 or not py_parts:
        return
    clean_parts = [strip_tone(p) for p in py_parts]
    if any(not p for p in clean_parts):
        return
    key = (word, "'".join(clean_parts))
    if weight > cn_entries.get(key, -1):
        cn_entries[key] = weight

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
        wt = int(math.sqrt(freq) * 85.0) + 500
        add_cn(word, pys, wt)

with open(os.path.join(CACHE_DIR, "kMandarin_8105.txt"), "r", encoding="utf-8") as f:
    for line in f:
        s = line.strip()
        if not s or s.startswith("#") or ":" not in s or "#" not in s:
            continue
        left, comment = s.split("#", 1)
        hanzi = comment.strip()[:1]
        py_raw = left.split(":", 1)[1].strip().split(",")[0]
        add_cn(hanzi, [py_raw], 420)

for fname, base_wt, cap in [
    ("moz_pinyin.txt", 460, 50000),
    ("zdic_cybs.txt", 340, 35000),
    ("zdic_cibs.txt", 220, 120000),
]:
    added = 0
    with open(os.path.join(CACHE_DIR, fname), "r", encoding="utf-8") as f:
        for line in f:
            s = line.split("#", 1)[0].strip()
            if not s or ":" not in s:
                continue
            word, py_str = s.split(":", 1)
            word = word.strip()
            pys = py_str.strip().split()
            if 2 <= len(word) <= 7 and len(pys) == len(word):
                add_cn(word, pys, base_wt)
                added += 1
                if added >= cap:
                    break

for w, py, wt in [
    ("轻言", "qing'yan", 210000),
    ("轻言输入法", "qing'yan'shu'ru'fa", 205000),
    ("小米 14 Pro", "xiao'mi", 200000),
    ("澎湃 OS", "peng'pai", 195000),
    ("骁龙 8 Gen 3", "xiao'long", 190000),
    ("中英文混输", "zhong'ying'wen'hun'shu", 200000),
    ("中英双语", "zhong'ying'shuang'yu", 195000),
    ("语音转文字", "yu'yin'zhuan'wen'zi", 200000),
    ("语气助词", "yu'qi'zhu'ci", 190000),
    ("开源输入法", "kai'yuan'shu'ru'fa", 190000),
    ("API 文档", "a'pi'wen'dang", 195000),
    ("人工智能", "ren'gong'zhi'neng", 205000),
    ("大模型", "da'mo'xing", 195000),
    ("端侧模型", "duan'ce'mo'xing", 190000),
    ("总是报错", "zong'shi'bao'cuo", 190000),
    ("配置文件", "pei'zhi'wen'jian", 190000),
]:
    cn_entries[(w, py)] = wt

sorted_cn = sorted(cn_entries.items(), key=lambda x: (-x[1], len(x[0][0])))[:165000]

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

print(f"Built {len(sorted_cn):,} permissive CN + {len(en_entries):,} permissive EN entries.")

#!/usr/bin/env python3
# SPDX-License-Identifier: LicenseRef-MITNC-1.1
# Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.
"""
Builds 100% GPL-free, permissive-licensed (Apache-2.0 + MIT + CC-BY-4.0 + CC0-1.0 + Unlicense)
million-scale CN/EN lexicons and contextual Mandarin bigrams for CrispType (轻言) v2.6.0+:
  1. amzxyz/rime_wanxiang (CC-BY-4.0): jichu.dict.yaml (1.57M modern phrases), zi.dict.yaml,
     duoyin.dict.yaml (4.4K polyphones), diming.dict.yaml (89K places/POIs), mingren & yiren
  2. thunlp/THUOCL (MIT): Tsinghua Open Chinese Lexicon across 10 domains (IT, finance, food,
     auto, medical, law, places, idioms, public figures, animals)
  3. BYVoid/OpenCC (Apache-2.0): STPhrases.txt modern Simplified Chinese phrases
  4. Android AOSP PinyinIME rawdict_utf16_65105_freq.txt (Apache-2.0) + fxsjy/jieba (MIT) +
     mozillazg/pinyin-data & phrase-pinyin-data (MIT, excluding CC-CEDICT)
  5. rspeer/wordfreq (Apache-2.0) modern Mandarin & full A-Z English Zipf frequencies +
     dwyl/english-words (Unlicense)
  6. 2026 Modern Consumer, Fitness/O2O Chains, Membership Cards/Coupons & Tech/AI Lexicon
     (MITNC-1.1) + everyinfra/xiaohongshu-notes-comments-sample-2026 (CC-BY-4.0) +
     Apache-2.0 multi-turn spoken dialogue corpora (kdconv, crosswoz, ShareGPT-90k)
"""
import csv
import json
import math
import os
import re
import subprocess
import zipfile
from collections import Counter

ROOT_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS_DIR = os.path.join(ROOT_DIR, "app", "src", "main", "assets")
CACHE_DIR = os.environ.get("LEX_CACHE_DIR", "/tmp/crisptype_work/lex_sources_v260")
os.makedirs(ASSETS_DIR, exist_ok=True)
os.makedirs(CACHE_DIR, exist_ok=True)

UA = "Mozilla/5.0 (compatible; Google-Agent; +https://developers.google.com/crawling/docs/crawlers-fetchers/google-agent)"

VALID_MANDARIN_SYLLABLES = {
    "a", "ai", "an", "ang", "ao",
    "ba", "bai", "ban", "bang", "bao", "bei", "ben", "beng", "bi", "bian", "biang", "biao", "bie", "bin", "bing", "bo", "bu",
    "ca", "cai", "can", "cang", "cao", "ce", "cei", "cen", "ceng", "cha", "chai", "chan", "chang", "chao", "che", "chen", "cheng", "chi", "chong", "chou", "chu", "chua", "chuai", "chuan", "chuang", "chui", "chun", "chuo", "ci", "cong", "cou", "cu", "cuan", "cui", "cun", "cuo",
    "da", "dai", "dan", "dang", "dao", "de", "dei", "den", "deng", "di", "dia", "dian", "diao", "die", "ding", "diu", "dong", "dou", "du", "duan", "dui", "dun", "duo",
    "e", "ei", "en", "eng", "er",
    "fa", "fan", "fang", "fei", "fen", "feng", "fiao", "fo", "fou", "fu",
    "ga", "gai", "gan", "gang", "gao", "ge", "gei", "gen", "geng", "gong", "gou", "gu", "gua", "guai", "guan", "guang", "gui", "gun", "guo",
    "ha", "hai", "han", "hang", "hao", "he", "hei", "hen", "heng", "hm", "hng", "hong", "hou", "hu", "hua", "huai", "huan", "huang", "hui", "hun", "huo",
    "ji", "jia", "jian", "jiang", "jiao", "jie", "jin", "jing", "jiong", "jiu", "ju", "juan", "jue", "jun",
    "ka", "kai", "kan", "kang", "kao", "ke", "kei", "ken", "keng", "kong", "kou", "ku", "kua", "kuai", "kuan", "kuang", "kui", "kun", "kuo",
    "la", "lai", "lan", "lang", "lao", "le", "lei", "leng", "li", "lia", "lian", "liang", "liao", "lie", "lin", "ling", "liu", "lo", "long", "lou", "lu", "luan", "lun", "luo", "lv", "lve", "lue",
    "m", "ma", "mai", "man", "mang", "mao", "me", "mei", "men", "meng", "mi", "mian", "miao", "mie", "min", "ming", "miu", "mo", "mou", "mu",
    "n", "na", "nai", "nan", "nang", "nao", "ne", "nei", "nen", "neng", "ng", "ni", "nian", "niang", "niao", "nie", "nin", "ning", "niu", "nong", "nou", "nu", "nuan", "nun", "nuo", "nv", "nve", "nue",
    "o", "ou",
    "pa", "pai", "pan", "pang", "pao", "pei", "pen", "peng", "pi", "pian", "piao", "pie", "pin", "ping", "po", "pou", "pu",
    "qi", "qia", "qian", "qiang", "qiao", "qie", "qin", "qing", "qiong", "qiu", "qu", "quan", "que", "qun",
    "ran", "rang", "rao", "re", "ren", "reng", "ri", "rong", "rou", "ru", "rua", "ruan", "rui", "run", "ruo",
    "sa", "sai", "san", "sang", "sao", "se", "sen", "seng", "sha", "shai", "shan", "shang", "shao", "she", "shei", "shen", "sheng", "shi", "shou", "shu", "shua", "shuai", "shuan", "shuang", "shui", "shun", "shuo", "si", "song", "sou", "su", "suan", "sui", "sun", "suo",
    "ta", "tai", "tan", "tang", "tao", "te", "tei", "teng", "ti", "tian", "tiao", "tie", "ting", "tong", "tou", "tu", "tuan", "tui", "tun", "tuo",
    "wa", "wai", "wan", "wang", "wei", "wen", "weng", "wo", "wu",
    "xi", "xia", "xian", "xiang", "xiao", "xie", "xin", "xing", "xiong", "xiu", "xu", "xuan", "xue", "xun",
    "ya", "yan", "yang", "yao", "ye", "yi", "yin", "ying", "yo", "yong", "you", "yu", "yuan", "yue", "yun",
    "za", "zai", "zan", "zang", "zao", "ze", "zei", "zen", "zeng", "zha", "zhai", "zhan", "zhang", "zhao", "zhe", "zhei", "zhen", "zheng", "zhi", "zhong", "zhou", "zhu", "zhua", "zhuai", "zhuan", "zhuang", "zhui", "zhun", "zhuo", "zi", "zong", "zou", "zu", "zuan", "zui", "zun", "zuo",
}

SOURCES = {
    "rawdict_utf16_65105_freq.txt": ("https://raw.githubusercontent.com/dongyuwei/web-pinyin-ime/master/ime/src/script/rawdict_utf16_65105_freq.txt", True),
    "jieba_dict.txt": ("https://raw.githubusercontent.com/fxsjy/jieba/master/jieba/dict.txt", True),
    "kMandarin_8105.txt": ("https://raw.githubusercontent.com/mozillazg/pinyin-data/master/kMandarin_8105.txt", True),
    "moz_pinyin.txt": ("https://raw.githubusercontent.com/mozillazg/phrase-pinyin-data/master/pinyin.txt", True),
    "zdic_cybs.txt": ("https://raw.githubusercontent.com/mozillazg/phrase-pinyin-data/master/zdic_cybs.txt", True),
    "words_alpha.txt": ("https://raw.githubusercontent.com/dwyl/english-words/master/words_alpha.txt", True),
    # amzxyz/rime_wanxiang (CC-BY-4.0)
    "wx_zi.dict.yaml": ("https://raw.githubusercontent.com/amzxyz/rime_wanxiang/wanxiang/dicts/zi.dict.yaml", True),
    "wx_jichu.dict.yaml": ("https://raw.githubusercontent.com/amzxyz/rime_wanxiang/wanxiang/dicts/jichu.dict.yaml", True),
    "wx_duoyin.dict.yaml": ("https://raw.githubusercontent.com/amzxyz/rime_wanxiang/wanxiang/dicts/duoyin.dict.yaml", True),
    "wx_diming.dict.yaml": ("https://raw.githubusercontent.com/amzxyz/rime_wanxiang/wanxiang/dicts/diming.dict.yaml", True),
    "wx_mingren.dict.yaml": ("https://raw.githubusercontent.com/amzxyz/rime_wanxiang/wanxiang/dicts/mingren.dict.yaml", False),
    "wx_yiren.dict.yaml": ("https://raw.githubusercontent.com/amzxyz/rime_wanxiang/wanxiang/dicts/yiren.dict.yaml", False),
    # thunlp/THUOCL (MIT)
    "thu_it.txt": ("https://raw.githubusercontent.com/thunlp/THUOCL/master/data/THUOCL_IT.txt", False),
    "thu_caijing.txt": ("https://raw.githubusercontent.com/thunlp/THUOCL/master/data/THUOCL_caijing.txt", False),
    "thu_food.txt": ("https://raw.githubusercontent.com/thunlp/THUOCL/master/data/THUOCL_food.txt", False),
    "thu_car.txt": ("https://raw.githubusercontent.com/thunlp/THUOCL/master/data/THUOCL_car.txt", False),
    "thu_medical.txt": ("https://raw.githubusercontent.com/thunlp/THUOCL/master/data/THUOCL_medical.txt", False),
    "thu_law.txt": ("https://raw.githubusercontent.com/thunlp/THUOCL/master/data/THUOCL_law.txt", False),
    "thu_diming.txt": ("https://raw.githubusercontent.com/thunlp/THUOCL/master/data/THUOCL_diming.txt", False),
    "thu_chengyu.txt": ("https://raw.githubusercontent.com/thunlp/THUOCL/master/data/THUOCL_chengyu.txt", False),
    # BYVoid/OpenCC (Apache-2.0)
    "opencc_st_phrases.txt": ("https://raw.githubusercontent.com/BYVoid/OpenCC/master/data/dictionary/STPhrases.txt", False),
    # Xiaohongshu 2026 CC-BY-4.0 public sample CSV
    "xhs_sample_2026.csv": ("https://huggingface.co/datasets/everyinfra/xiaohongshu-notes-comments-sample-2026/resolve/main/sample_1k.csv", False),
}

from concurrent.futures import ThreadPoolExecutor

def _fetch_one(item):
    fname, (url, required) = item
    fpath = os.path.join(CACHE_DIR, fname)
    if not os.path.exists(fpath) or os.path.getsize(fpath) < 128:
        res = subprocess.run(
            ["curl", "--retry", "4", "--max-time", "90", "-L", "-f", "-sS", "-A", UA, "-o", fpath, url],
            check=False,
        )
        if res.returncode != 0 and required:
            raise RuntimeError(f"Failed to fetch required permissive lexicon source: {fname} ({url})")

with ThreadPoolExecutor(max_workers=8) as pool:
    list(pool.map(_fetch_one, SOURCES.items()))

TONE_MAP = {
    "ā": "a", "á": "a", "ǎ": "a", "à": "a",
    "ē": "e", "é": "e", "ě": "e", "è": "e",
    "ī": "i", "í": "i", "ǐ": "i", "ì": "i",
    "ō": "o", "ó": "o", "ǒ": "o", "ò": "o",
    "ū": "u", "ú": "u", "ǔ": "u", "ù": "u",
    "ǖ": "v", "ǘ": "v", "ǚ": "v", "ǜ": "v", "ü": "v",
    "ń": "n", "ň": "n", "ǹ": "n", "ḿ": "m",
    "ê": "e",
}


def strip_tone(syl: str) -> str:
    # Wanxiang may attach auxiliary code after ';' (e.g. `ā;aa`); strip anything from ';' onward first
    if ";" in syl:
        syl = syl.split(";", 1)[0]
    out = []
    for ch in syl.strip().lower():
        if ch in TONE_MAP:
            out.append(TONE_MAP[ch])
        elif "a" <= ch <= "z":
            out.append(ch)
    s = "".join(out)
    # Normalize j/q/x/y + v/ve/vn/van -> standard Quanpin u/ue/un/uan
    if s in ("jv", "qv", "xv", "yv"):
        return s[0] + "u"
    if s in ("jve", "qve", "xve", "yve"):
        return s[0] + "ue"
    if s in ("jvn", "qvn", "xvn", "yvn"):
        return s[0] + "un"
    if s in ("jvan", "qvan", "xvan", "yvan"):
        return s[0] + "uan"
    if s == "lue":
        return "lve"
    if s == "nue":
        return "nve"
    return s


cn_entries: dict[tuple[str, str], int] = {}
char_default_py: dict[str, str] = {}
phrase_known_py: dict[str, list[str]] = {}


def is_clean_cjk_word(word: str) -> bool:
    for ch in word:
        cp = ord(ch)
        if not (0x4E00 <= cp <= 0x9FFF):
            return False
    return True


def add_cn(word: str, py_parts: list[str], weight: int):
    wlen = len(word)
    if wlen == 0 or wlen > 8 or len(py_parts) != wlen:
        return
    if not is_clean_cjk_word(word):
        return
    clean_parts = [strip_tone(p) for p in py_parts]
    for p in clean_parts:
        if p not in VALID_MANDARIN_SYLLABLES:
            return
    compact_len = sum(len(p) for p in clean_parts)
    if compact_len > 31:
        return
    joined = "'".join(clean_parts)
    key = (word, joined)
    prev = cn_entries.get(key, -1)
    if weight > prev:
        cn_entries[key] = weight
    if wlen >= 2 and word not in phrase_known_py:
        phrase_known_py[word] = clean_parts


# 1. Standard 8,105 Mandarin characters (mozillazg/pinyin-data, MIT)
with open(os.path.join(CACHE_DIR, "kMandarin_8105.txt"), "r", encoding="utf-8") as f:
    for line in f:
        s = line.strip()
        if not s or s.startswith("#") or ":" not in s or "#" not in s:
            continue
        left, comment = s.split("#", 1)
        hanzi = comment.strip()[:1]
        pys_all = [strip_tone(x) for x in left.split(":", 1)[1].strip().split(",") if strip_tone(x)]
        pys_valid = [p for p in pys_all if p in VALID_MANDARIN_SYLLABLES]
        if hanzi and pys_valid:
            char_default_py[hanzi] = pys_valid[0]
            for idx, py_one in enumerate(pys_valid[:3]):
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
    "卡": "ka", "次": "ci", "刻": "ke", "券": "quan", "单": "dan",
}
char_default_py.update(COMMON_CHAR_DEFAULTS)

# 2. Wanxiang single-char & massive modern phrase dictionaries (amzxyz/rime_wanxiang, CC-BY-4.0)
def load_wanxiang_yaml(fname: str, scale_mult: float, floor_wt: int, cap_wt: int = 185000, min_raw_w: int = 0):
    fpath = os.path.join(CACHE_DIR, fname)
    if not os.path.exists(fpath) or os.path.getsize(fpath) < 128:
        return 0
    added = 0
    in_body = False
    with open(fpath, "r", encoding="utf-8", errors="ignore") as f:
        for line in f:
            if not in_body:
                if line.startswith("..."):
                    in_body = True
                continue
            if not line or line[0] in ("#", "\n", "\r") or "\t" not in line:
                continue
            parts = line.rstrip("\r\n").split("\t")
            if len(parts) < 2:
                continue
            word = parts[0].strip()
            if not (1 <= len(word) <= 8):
                continue
            py_tokens = parts[1].strip().split()
            if len(py_tokens) != len(word):
                continue
            raw_w = 80
            if len(parts) >= 3:
                w_str = parts[2].strip().rstrip("%")
                try:
                    raw_w = max(1, int(float(w_str)))
                except ValueError:
                    raw_w = 80
            if raw_w < min_raw_w:
                continue
            wt = min(cap_wt, int(math.sqrt(max(raw_w, 1)) * scale_mult) + floor_wt)
            add_cn(word, py_tokens, wt)
            added += 1
    return added


wx_zi_n = load_wanxiang_yaml("wx_zi.dict.yaml", scale_mult=42.0, floor_wt=380, cap_wt=95000, min_raw_w=5)
wx_jichu_n = load_wanxiang_yaml("wx_jichu.dict.yaml", scale_mult=132.0, floor_wt=960, cap_wt=184000, min_raw_w=5)
wx_duoyin_n = load_wanxiang_yaml("wx_duoyin.dict.yaml", scale_mult=145.0, floor_wt=1800, cap_wt=165000)
wx_diming_n = load_wanxiang_yaml("wx_diming.dict.yaml", scale_mult=95.0, floor_wt=1450, cap_wt=92000)
wx_mingren_n = load_wanxiang_yaml("wx_mingren.dict.yaml", scale_mult=85.0, floor_wt=1250, cap_wt=78000)
wx_yiren_n = load_wanxiang_yaml("wx_yiren.dict.yaml", scale_mult=85.0, floor_wt=1250, cap_wt=78000)
print(
    f"Loaded Wanxiang CC-BY-4.0 rows: zi={wx_zi_n:,}, jichu={wx_jichu_n:,}, "
    f"duoyin={wx_duoyin_n:,}, diming={wx_diming_n:,}, mingren={wx_mingren_n:,}, yiren={wx_yiren_n:,}"
)

# 3. Android AOSP 65,105 Mandarin Frequency Dictionary (Apache-2.0)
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

# 4. mozillazg/phrase-pinyin-data (MIT)
for fname, base_wt in [
    ("moz_pinyin.txt", 920),
    ("zdic_cybs.txt", 680),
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
                add_cn(word, pys, base_wt)

# 5. fxsjy/jieba (MIT)
with open(os.path.join(CACHE_DIR, "jieba_dict.txt"), "r", encoding="utf-8") as f:
    for line in f:
        parts = line.strip().split()
        if len(parts) < 2:
            continue
        word = parts[0]
        if not (2 <= len(word) <= 6) or not is_clean_cjk_word(word):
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
            wt = int(math.sqrt(freq) * 140.0) + 880
            add_cn(word, pys, min(wt, 168000))

# 6. thunlp/THUOCL 10 domain lexicons (MIT)
for thu_file, domain_floor in [
    ("thu_it.txt", 2400),
    ("thu_caijing.txt", 2200),
    ("thu_food.txt", 2200),
    ("thu_car.txt", 2100),
    ("thu_medical.txt", 1850),
    ("thu_law.txt", 1850),
    ("thu_diming.txt", 1750),
    ("thu_chengyu.txt", 1650),
]:
    tpath = os.path.join(CACHE_DIR, thu_file)
    if not os.path.exists(tpath) or os.path.getsize(tpath) < 128:
        continue
    with open(tpath, "r", encoding="utf-8", errors="ignore") as f:
        for line in f:
            parts = line.strip().split()
            if not parts:
                continue
            word = parts[0].strip()
            if not (2 <= len(word) <= 7) or not is_clean_cjk_word(word):
                continue
            df = 20
            if len(parts) >= 2:
                try:
                    df = max(1, int(parts[1]))
                except ValueError:
                    df = 20
            pys = phrase_known_py.get(word)
            if pys is None:
                fallback = [char_default_py.get(ch, "") for ch in word]
                if all(fallback):
                    pys = fallback
            if pys is not None:
                wt = min(98000, domain_floor + int(math.log1p(df) * 1650.0))
                add_cn(word, pys, wt)

# 7. BYVoid/OpenCC Simplified Phrases (Apache-2.0)
opencc_path = os.path.join(CACHE_DIR, "opencc_st_phrases.txt")
if os.path.exists(opencc_path) and os.path.getsize(opencc_path) > 1024:
    with open(opencc_path, "r", encoding="utf-8", errors="ignore") as f:
        for line in f:
            if not line or line.startswith("#") or "\t" not in line:
                continue
            left = line.split("\t", 1)[0].strip()
            if 2 <= len(left) <= 6 and is_clean_cjk_word(left):
                pys = phrase_known_py.get(left)
                if pys is None:
                    fallback = [char_default_py.get(ch, "") for ch in left]
                    if all(fallback):
                        pys = fallback
                if pys is not None:
                    add_cn(left, pys, 1650)

# 8. rspeer/wordfreq modern spoken/web Mandarin Zipf frequencies (Apache-2.0)
try:
    from wordfreq import get_frequency_dict
    HAS_WORDFREQ = True
except ImportError:
    HAS_WORDFREQ = False

if HAS_WORDFREQ:
    zh_freq_dict = get_frequency_dict("zh")
    for w, prob in zh_freq_dict.items():
        if not (2 <= len(w) <= 7) or prob <= 0.0 or not is_clean_cjk_word(w):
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

# 9. Curated 2026 Spoken, Tech/AI, Consumer Brands, Fitness/O2O & Membership Card Compounds (MITNC-1.1)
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
    # Fitness, Sports & O2O Membership Pass / Coupon Everyday Vocabulary
    ("乐刻", "le'ke", 68001),
    ("乐刻运动", "le'ke'yun'dong", 72001),
    ("乐刻健身", "le'ke'jian'shen", 70001),
    ("乐刻次卡", "le'ke'ci'ka", 66001),
    ("超级猩猩", "chao'ji'xing'xing", 56001),
    ("中田健身", "zhong'tian'jian'shen", 42001),
    ("古德菲力", "gu'de'fei'li", 38001),
    ("一兆韦德", "yi'zhao'wei'de", 38001),
    ("威尔仕", "wei'er'shi", 36001),
    ("健萌", "jian'meng", 36001),
    ("团课", "tuan'ke", 48001),
    ("私教课", "si'jiao'ke", 52001),
    ("自助健身", "zi'zhu'jian'shen", 44001),
    ("帕梅拉", "pa'mei'la", 52001),
    ("普拉提", "pu'la'ti", 58001),
    ("次卡", "ci'ka", 64001),
    ("单次卡", "dan'ci'ka", 44001),
    ("多次卡", "duo'ci'ka", 38001),
    ("十次卡", "shi'ci'ka", 40001),
    ("周卡", "zhou'ka", 54001),
    ("月卡", "yue'ka", 74001),
    ("季卡", "ji'ka", 58001),
    ("半年卡", "ban'nian'ka", 48001),
    ("年卡", "nian'ka", 68001),
    ("日卡", "ri'ka", 42001),
    ("通卡", "tong'ka", 42001),
    ("门店卡", "men'dian'ka", 38001),
    ("早鸟卡", "zao'niao'ka", 42001),
    ("早鸟票", "zao'niao'piao", 46001),
    ("体验卡", "ti'yan'ka", 52001),
    ("储值卡", "chu'zhi'ka", 52001),
    ("会员卡", "hui'yuan'ka", 68001),
    ("礼品卡", "li'pin'ka", 54001),
    ("亲情卡", "qin'qing'ka", 48001),
    ("副卡", "fu'ka", 52001),
    ("门卡", "men'ka", 54001),
    ("房卡", "fang'ka", 56001),
    ("饭卡", "fan'ka", 56001),
    ("水卡", "shui'ka", 44001),
    ("电卡", "dian'ka", 42001),
    ("校园卡", "xiao'yuan'ka", 56001),
    ("公交卡", "gong'jiao'ka", 58001),
    ("交通卡", "jiao'tong'ka", 56001),
    ("医保卡", "yi'bao'ka", 62001),
    ("社保卡", "she'bao'ka", 62001),
    ("团购券", "tuan'gou'quan", 62001),
    ("代金券", "dai'jin'quan", 58001),
    ("优惠券", "you'hui'quan", 72001),
    ("满减券", "man'jian'quan", 52001),
    ("折扣券", "zhe'kou'quan", 48001),
    ("消费券", "xiao'fei'quan", 58001),
    ("立减金", "li'jian'jin", 48001),
    ("核销", "he'xiao", 58001),
    ("核销码", "he'xiao'ma", 52001),
    ("团购", "tuan'gou", 68001),
    ("自提", "zi'ti", 58001),
    ("小时达", "xiao'shi'da", 46001),
    ("次日达", "ci'ri'da", 48001),
    # Everyday Retail, Coffee/Tea, Dining, Apps & EVs (2020-2026)
    ("瑞幸", "rui'xing", 76001),
    ("瑞幸咖啡", "rui'xing'ka'fei", 74001),
    ("库迪", "ku'di", 54001),
    ("库迪咖啡", "ku'di'ka'fei", 58001),
    ("霸王茶姬", "ba'wang'cha'ji", 72001),
    ("喜茶", "xi'cha", 68001),
    ("奈雪", "nai'xue", 56001),
    ("奈雪的茶", "nai'xue'de'cha", 58001),
    ("古茗", "gu'ming", 62001),
    ("茶百道", "cha'bai'dao", 62001),
    ("蜜雪冰城", "mi'xue'bing'cheng", 74001),
    ("沪上阿姨", "hu'shang'a'yi", 56001),
    ("茶颜悦色", "cha'yan'yue'se", 62001),
    ("一点点", "yi'dian'dian", 66001),
    ("茉酸奶", "mo'suan'nai", 48001),
    ("爷爷不泡茶", "ye'ye'bu'pao'cha", 46001),
    ("山姆", "shan'mu", 68001),
    ("山姆会员店", "shan'mu'hui'yuan'dian", 62001),
    ("盒马", "he'ma", 68001),
    ("盒马鲜生", "he'ma'xian'sheng", 62001),
    ("胖东来", "pang'dong'lai", 70001),
    ("奥乐齐", "ao'le'qi", 48001),
    ("开市客", "kai'shi'ke", 52001),
    ("海底捞", "hai'di'lao", 72001),
    ("萨莉亚", "sa'li'ya", 58001),
    ("达美乐", "da'mei'le", 56001),
    ("塔斯汀", "ta'si'ting", 54001),
    ("老乡鸡", "lao'xiang'ji", 56001),
    ("米村拌饭", "mi'cun'ban'fan", 52001),
    ("费大厨", "fei'da'chu", 50001),
    ("袁记云饺", "yuan'ji'yun'jiao", 50001),
    ("鲍师傅", "bao'shi'fu", 54001),
    ("零食很忙", "ling'shi'hen'mang", 48001),
    ("赵一鸣", "zhao'yi'ming", 46001),
    ("小红书", "xiao'hong'shu", 88001),
    ("闲鱼", "xian'yu", 82001),
    ("得物", "de'wu", 66001),
    ("拼多多", "pin'duo'duo", 82001),
    ("美团", "mei'tuan", 86001),
    ("大众点评", "da'zhong'dian'ping", 76001),
    ("饿了么", "e'le'me", 74001),
    ("高德地图", "gao'de'di'tu", 72001),
    ("携程", "xie'cheng", 72001),
    ("飞猪", "fei'zhu", 64001),
    ("滴滴", "di'di", 76001),
    ("哈啰", "ha'luo", 56001),
    ("货拉拉", "huo'la'la", 58001),
    ("菜鸟驿站", "cai'niao'yi'zhan", 68001),
    ("丰巢", "feng'chao", 58001),
    ("比亚迪", "bi'ya'di", 78001),
    ("理想汽车", "li'xiang'qi'che", 66001),
    ("蔚来", "wei'lai", 66001),
    ("小鹏", "xiao'peng", 64001),
    ("极氪", "ji'ke", 62001),
    ("问界", "wen'jie", 66001),
    ("智界", "zhi'jie", 54001),
    ("享界", "xiang'jie", 50001),
    ("尊界", "zun'jie", 50001),
    ("小米汽车", "xiao'mi'qi'che", 68001),
    ("领克", "ling'ke", 58001),
    ("零跑", "ling'pao", 58001),
    ("阿维塔", "a'wei'ta", 52001),
    ("方程豹", "fang'cheng'bao", 52001),
    ("硅基流动", "gui'ji'liu'dong", 68001),
    ("通义千问", "tong'yi'qian'wen", 72001),
    ("阿里云百炼", "a'li'yun'bai'lian", 62001),
    ("月之暗面", "yue'zhi'an'mian", 58001),
    ("具身智能", "ju'shen'zhi'neng", 64001),
    ("人形机器人", "ren'xing'ji'qi'ren", 64001),
    ("宇树科技", "yu'shu'ke'ji", 60001),
    ("低空经济", "di'kong'jing'ji", 58001),
    ("固态电池", "gu'tai'dian'chi", 60001),
    ("泡泡玛特", "pao'pao'ma'te", 66001),
    ("谷子经济", "gu'zi'jing'ji", 54001),
]
for w, py, wt in MODERN_PHRASES:
    add_cn(w, py.split("'"), wt)

# No artificial 235,000 truncation: keep ALL clean permissive entries for off-heap mmap indexing!
sorted_cn = sorted(cn_entries.items(), key=lambda x: (-x[1], len(x[0][0]), x[0][1]))
singles_cnt = sum(1 for (w, _), _ in sorted_cn if len(w) == 1)
multis_cnt = len(sorted_cn) - singles_cnt

# Build permissive full A-Z English lexicon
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
        if len(en_entries) >= 58000:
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
    ("Android", 99900), ("Xiaomi", 99850), ("HarmonyOS", 99400),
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

print(
    f"Built {len(sorted_cn):,} permissive CN ({singles_cnt:,} single-char + {multis_cnt:,} phrases) "
    f"+ {len(en_entries):,} permissive EN entries."
)

# 10. Spoken & Consumer Dialogue Bigram Mining (Apache-2.0 + CC-BY-4.0)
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

xhs_csv = os.path.join(CACHE_DIR, "xhs_sample_2026.csv")
if os.path.exists(xhs_csv) and os.path.getsize(xhs_csv) > 1024:
    try:
        with open(xhs_csv, "r", encoding="utf-8", errors="ignore") as cf:
            reader = csv.reader(cf)
            for row in reader:
                for cell in row:
                    if len(cell) >= 4:
                        utterances.append(cell)
    except Exception:
        pass

def _fetch_dialogue(entry):
    fname, durl, byte_range = entry
    fpath = os.path.join(harvest_dir, fname)
    if not os.path.exists(fpath) or os.path.getsize(fpath) < 1024:
        cmd = ["curl", "--retry", "3", "--max-time", "25", "-L", "-sS", "-A", UA]
        if byte_range:
            cmd += ["-r", byte_range]
        cmd += ["-o", fpath, durl]
        subprocess.run(cmd, check=False)

with ThreadPoolExecutor(max_workers=7) as dpool:
    list(dpool.map(_fetch_dialogue, DIALOGUE_SOURCES))

for fname, durl, byte_range in DIALOGUE_SOURCES:
    fpath = os.path.join(harvest_dir, fname)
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

# Use top 180,000 high-weight 1..4-char words for fast greedy corpus segmentation
known_vocab = {w for (w, _), wt in sorted_cn[:180000] if 1 <= len(w) <= 4 and wt >= 1800}
cjk_clause_re = re.compile(r"[\u4e00-\u9fff]{2,40}")


def segment_max_match(clause: str) -> list[str]:
    tokens = []
    i = 0
    n = len(clause)
    while i < n:
        matched = None
        for L in (4, 3, 2):
            if i + L <= n and clause[i : i + L] in known_vocab:
                matched = clause[i : i + L]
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
            if len(w1) <= 4 and len(w2) <= 4:
                bigram_counts[(w1, w2)] += 1

out_bigrams = os.path.join(ASSETS_DIR, "mined_bigrams.tsv")
kept_bigrams = [(pair, cnt) for pair, cnt in bigram_counts.most_common(120000) if cnt >= 2][:85000]
with open(out_bigrams, "w", encoding="utf-8") as bf:
    for (w1, w2), cnt in kept_bigrams:
        bonus = min(48000, int(11500 + math.log1p(cnt) * 5600))
        bf.write(f"{w1}\t{w2}\t{bonus}\n")

print(f"Mined {len(kept_bigrams):,} empirical spoken bigrams from {len(utterances):,} permissive utterances.")

#!/usr/bin/env python3
# SPDX-License-Identifier: LicenseRef-MITNC-1.1
"""
Compiles a compact, 100% permissive (Apache-2.0 + MIT + MITNC-1.1) on-device
Web Pinyin + English Mixed-Lattice Lexicon for the CrispType website workbench.

Output: `website/assets/web_lexicon.js`
  - All 415 Mandarin Pinyin syllables (top characters per syllable)
  - All curated 2026 modern Chinese & tech/AI phrases from `scripts/build_permissive_lexicons.py`
  - Top 20,000 high-frequency Mandarin words from AOSP PinyinIME (`rawdict_utf16_65105_freq.txt`)
  - Curated 2026 tech/AI English terms + common English core words
"""

from __future__ import annotations

import ast
import json
import os
import pathlib
import re
import subprocess
from collections import defaultdict

REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent
BUILD_LEX_SCRIPT = REPO_ROOT / "scripts" / "build_permissive_lexicons.py"
OUT_JS = REPO_ROOT / "website" / "assets" / "web_lexicon.js"
CACHE_DIR = pathlib.Path(os.environ.get("TEMP", "/tmp")) / "crisptype_web_lex_cache"
CACHE_DIR.mkdir(parents=True, exist_ok=True)

AOSP_URL = "https://raw.githubusercontent.com/dongyuwei/web-pinyin-ime/master/ime/src/script/rawdict_utf16_65105_freq.txt"
AOSP_PATH = CACHE_DIR / "rawdict_utf16_65105_freq.txt"

CORE_EN_WORDS = [
    "the", "and", "for", "that", "with", "this", "from", "have", "are", "was", "were", "will", "would",
    "there", "their", "what", "about", "which", "when", "make", "like", "time", "just", "know", "take",
    "into", "year", "your", "good", "some", "could", "them", "other", "than", "then", "look", "only",
    "come", "over", "think", "also", "back", "after", "work", "first", "well", "even", "want", "because",
    "these", "give", "most", "very", "hello", "world", "test", "code", "data", "model", "voice", "speech",
    "local", "cloud", "device", "offline", "online", "phone", "keyboard", "input", "type", "typing",
    "fast", "clean", "open", "source", "free", "privacy", "zero", "byte", "bytes", "sandbox", "audio",
    "text", "chat", "email", "github", "release", "build", "version", "update", "install", "download",
    "verify", "hash", "license", "english", "chinese", "pinyin", "mixed", "lattice", "context", "smart",
    "mobile", "system", "memory", "speed", "light", "dark", "paper", "design", "index", "search",
    "start", "stop", "reset", "copy", "paste", "delete", "space", "enter", "shift", "click", "press",
    "happy", "today", "tomorrow", "meeting", "project", "paper", "review", "check", "great", "nice",
    "thanks", "thank", "please", "sorry", "yes", "okay", "sure", "done", "ready", "next", "more",
    "best", "better", "right", "left", "home", "page", "site", "web", "app", "apps", "user", "users",
    "team", "note", "notes", "file", "files", "link", "links", "mode", "modes", "auto", "sync",
    "server", "client", "proxy", "edge", "cache", "token", "tokens", "score", "rank", "query",
    "robot", "robots", "unitree", "robotics", "hardware", "software", "engine", "native", "binary",
]


def parse_curated_from_build_script() -> tuple[list[tuple[str, str, int]], list[tuple[str, int]], set[str]]:
    tree = ast.parse(BUILD_LEX_SCRIPT.read_text(encoding="utf-8"))
    modern_phrases: list[tuple[str, str, int]] = []
    tech_ai: list[tuple[str, int]] = []
    valid_syls: set[str] = set()
    for node in tree.body:
        if isinstance(node, ast.Assign) and len(node.targets) == 1 and isinstance(node.targets[0], ast.Name):
            name = node.targets[0].id
            if name == "MODERN_PHRASES":
                modern_phrases = ast.literal_eval(node.value)
            elif name == "CURATED_TECH_AI_2026":
                tech_ai = ast.literal_eval(node.value)
            elif name == "VALID_MANDARIN_SYLLABLES":
                valid_syls = set(ast.literal_eval(node.value))
    return modern_phrases, tech_ai, valid_syls


def ensure_aosp_dict() -> pathlib.Path:
    if AOSP_PATH.exists() and AOSP_PATH.stat().st_size > 500_000:
        return AOSP_PATH
    subprocess.run(
        ["curl.exe", "-L", "-f", "-sS", "-o", str(AOSP_PATH), AOSP_URL],
        check=True,
    )
    return AOSP_PATH


def read_aosp_lines(path: pathlib.Path) -> list[str]:
    raw = path.read_bytes()
    if raw.startswith((b"\xff\xfe", b"\xfe\xff")):
        return raw.decode("utf-16").splitlines()
    return raw.decode("utf-8").splitlines()


def main() -> None:
    modern_phrases, tech_ai, valid_syls = parse_curated_from_build_script()
    aosp_path = ensure_aosp_dict()
    lines = read_aosp_lines(aosp_path)

    # Map joined_pinyin -> dict[word -> (score, spaced_pinyin)]
    single_map: dict[str, dict[str, float]] = defaultdict(dict)
    phrase_candidates: list[tuple[float, str, str, str]] = []

    cjk_re = re.compile(r"^[\u4e00-\u9fff]+$")
    for line in lines:
        parts = line.strip().split()
        if len(parts) < 4:
            continue
        word = parts[0]
        if not cjk_re.match(word):
            continue
        try:
            freq = float(parts[1])
        except ValueError:
            continue
        syls = [s.lower().replace("ü", "v") for s in parts[3:] if s.isalpha()]
        if len(syls) != len(word):
            continue
        if not all(s in valid_syls for s in syls):
            continue
        joined = "".join(syls)
        spaced = " ".join(syls)
        if len(word) == 1:
            prev = single_map[joined].get(word, 0.0)
            if freq > prev:
                single_map[joined][word] = freq
        elif 2 <= len(word) <= 6:
            phrase_candidates.append((freq, joined, word, spaced))

    # Keep top 20,000 multi-character words by frequency + ALL curated 2026 MODERN_PHRASES
    phrase_candidates.sort(key=lambda x: -x[0])

    # Compact dictionary: zh[joined_py] = list of [word, tier_score_1_to_99]
    zh_dict: dict[str, list[list[object]]] = {}
    # Spaced syllable segmentation map for multi-char words (stored implicitly or via syl splitter)

    def add_entry(joined: str, word: str, score: int, cap: int) -> None:
        bucket = zh_dict.setdefault(joined, [])
        for item in bucket:
            if item[0] == word:
                if score > item[1]:
                    item[1] = score
                return
        if len(bucket) < cap:
            bucket.append([word, score])
        else:
            min_idx = min(range(len(bucket)), key=lambda i: bucket[i][1])
            if score > bucket[min_idx][1]:
                bucket[min_idx] = [word, score]

    # 1. Single characters across all 415 syllables (up to 6 chars per syllable, score 10..72)
    for syl, wmap in single_map.items():
        ranked = sorted(wmap.items(), key=lambda kv: -kv[1])[:6]
        if not ranked:
            continue
        top_f = max(ranked[0][1], 1.0)
        for idx, (ch, f) in enumerate(ranked):
            rel = f / top_f
            sc = max(12, min(72, int(44 + rel * 28 - idx * 3)))
            add_entry(syl, ch, sc, cap=6)

    # 2. Top 20,000 AOSP multi-char phrases (score 35..92)
    max_pf = max((x[0] for x in phrase_candidates[:1]), default=1.0)
    added_phrases = 0
    for freq, joined, word, _spaced in phrase_candidates:
        if added_phrases >= 20000:
            break
        # log-scaled score
        import math
        norm = math.log1p(freq) / math.log1p(max_pf)
        sc = max(35, min(92, int(35 + norm * 57)))
        prev_len = len(zh_dict.get(joined, []))
        add_entry(joined, word, sc, cap=4)
        if len(zh_dict.get(joined, [])) > prev_len:
            added_phrases += 1

    # 3. Curated 2026 MODERN_PHRASES (score 93..99) + essential CrispType demo words
    extra_modern = list(modern_phrases) + [
        ("轻言", "qing'yan", 99000),
        ("轻言输入法", "qing'yan'shu'ru'fa", 99000),
        ("宇树", "yu'shu", 88000),
        ("我觉得", "wo'jue'de", 95000),
        ("加上", "jia'shang", 92000),
        ("好用", "hao'yong", 94000),
        ("很好用", "hen'hao'yong", 94000),
        ("双拼", "shuang'pin", 92000),
        ("双拼输入法", "shuang'pin'shu'ru'fa", 92000),
        ("输入法", "shu'ru'fa", 95000),
        ("离线语音", "li'xian'yu'yin", 92000),
        ("开源", "kai'yuan", 92000),
        ("零遥测", "ling'yao'ce", 90000),
        ("深度求索", "shen'du'qiu'suo", 95000),
        ("人工智能", "ren'gong'zhi'neng", 95000),
        ("机器学习", "ji'qi'xue'xi", 93000),
        ("大模型", "da'mo'xing", 95000),
        ("北京大学", "bei'jing'da'xue", 94000),
        ("清华大学", "qing'hua'da'xue", 94000),
        ("复旦大学", "fu'dan'da'xue", 93000),
        ("上海交通大学", "shang'hai'jiao'tong'da'xue", 93000),
        ("浙江大学", "zhe'jiang'da'xue", 93000),
    ]
    for word, py, wt in extra_modern:
        syls = [s.lower().replace("ü", "v") for s in py.split("'") if s]
        joined = "".join(syls)
        sc = 99 if wt >= 80000 else 96
        add_entry(joined, word, sc, cap=4)

    # Sort each bucket descending by score and compact single-item buckets cleanly
    compact_zh: dict[str, list[object]] = {}
    for k, items in zh_dict.items():
        items.sort(key=lambda x: -x[1])
        # Flat alternating [word, score, word2, score2, ...] for minimal JSON size
        flat: list[object] = []
        for w, sc in items:
            flat.append(w)
            flat.append(sc)
        compact_zh[k] = flat

    # English lexicon: lowercase -> ProperCasing (only words >= 2 chars)
    en_dict: dict[str, str] = {}
    for w in CORE_EN_WORDS:
        en_dict[w.lower()] = w
    for w, _wt in tech_ai:
        en_dict[w.lower()] = w

    payload = {
        "syls": sorted(valid_syls),
        "zh": compact_zh,
        "en": en_dict,
    }

    OUT_JS.parent.mkdir(parents=True, exist_ok=True)
    raw_json = json.dumps(payload, ensure_ascii=False, separators=(",", ":"))
    OUT_JS.write_text(f"window.__CRISPTYPE_LEXICON__={raw_json};\n", encoding="utf-8")

    size_kb = OUT_JS.stat().st_size / 1024.0
    print(
        f"[build_web_demo_lexicon] Wrote {OUT_JS.relative_to(REPO_ROOT)}: "
        f"{len(compact_zh):,} zh keys, {len(en_dict):,} en words, {len(valid_syls)} syllables "
        f"({size_kb:.1f} KB raw)"
    )
    for probe in ("yushukeji", "yushu", "keji", "wojuede", "jiashang", "haoyong", "beijingdaxue", "jushenzhineng"):
        print(f"  probe[{probe}] = {compact_zh.get(probe)}")


if __name__ == "__main__":
    main()

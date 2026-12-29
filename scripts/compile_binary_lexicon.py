#!/usr/bin/env python3
# SPDX-License-Identifier: LicenseRef-MITNC-1.1
# Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.
"""
Compiles `cn_lexicon.tsv`, `en_lexicon.tsv`, and a curated permissive Mandarin contextual
Bigram table into a flat little-endian memory-mapped binary asset (`assets/crisptype_mmap.bin`,
stored uncompressed `ZIP_STORED` inside the APK for <2ms zero-copy `MappedByteBuffer` mapping).
"""
import struct
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
ASSETS = REPO / "app/src/main/assets"
OUT_BIN = ASSETS / "crisptype_mmap.bin"

FNV_OFFSET_64 = 0xCBF29CE484222325
FNV_PRIME_64 = 0x100000001B3
MASK64 = (1 << 64) - 1


def to_signed_64(u: int) -> int:
    u &= MASK64
    return u - (1 << 64) if (u & (1 << 63)) else u


def compute_pair_hash64(prev_word: str, next_word: str) -> int:
    h = FNV_OFFSET_64
    for ch in prev_word:
        c = ord(ch)
        h = ((h ^ (c & 0xFF)) * FNV_PRIME_64) & MASK64
        h = ((h ^ ((c >> 8) & 0xFF)) * FNV_PRIME_64) & MASK64
    h = ((h ^ 0) * FNV_PRIME_64) & MASK64
    for ch in next_word:
        c = ord(ch)
        h = ((h ^ (c & 0xFF)) * FNV_PRIME_64) & MASK64
        h = ((h ^ ((c >> 8) & 0xFF)) * FNV_PRIME_64) & MASK64
    return to_signed_64(h)


# High-signal permissive daily Mandarin & tech contextual Bigram collocations
STATIC_BIGRAMS = [
    ("我", "在", 48000), ("我在", "用", 48000), ("在", "用", 46000),
    ("今天", "天气", 42000), ("今天", "下午", 38000), ("今天", "晚上", 38000), ("今天", "早上", 34000),
    ("明天", "上午", 38000), ("明天", "下午", 38000), ("明天", "早上", 35000), ("明天", "见", 36000),
    ("现在", "开始", 36000), ("现在", "可以", 38000), ("现在", "已经", 36000), ("已经", "完成", 42000),
    ("没有", "问题", 48000), ("没", "问题", 46000), ("非常", "感谢", 45000), ("非常", "方便", 40000),
    ("非常", "好", 38000), ("可以", "直接", 42000), ("可以", "看看", 36000), ("帮我", "看看", 42000),
    ("发给", "我", 42000), ("发给", "你", 40000), ("告诉", "我", 40000), ("联系", "我", 36000),
    ("什么", "时候", 48000), ("什么", "意思", 45000), ("怎么", "样", 46000), ("怎么", "办", 45000),
    ("为", "什么", 48000), ("因", "为", 44000), ("所", "以", 44000), ("但", "是", 44000),
    ("虽", "然", 42000), ("如", "果", 45000), ("或", "者", 42000), ("而", "且", 40000),
    ("输", "入", 42000), ("输入", "法", 52000), ("语音", "输入", 48000), ("语音", "识别", 50000),
    ("离线", "模型", 48000), ("离线", "语音", 48000), ("端侧", "优先", 48000), ("端侧", "模型", 45000),
    ("数据", "去向", 48000), ("开源", "项目", 48000), ("开源", "社区", 42000), ("代码", "仓库", 44000),
    ("人工", "智能", 50000), ("大", "模型", 48000), ("深度", "学习", 45000), ("机器", "学习", 45000),
    ("操作", "系统", 46000), ("手机", "输入法", 46000), ("单手", "模式", 46000), ("双语", "混输", 45000),
    ("自动", "填充", 46000), ("验证", "码", 50000), ("剪贴", "板", 48000), ("快捷", "短语", 42000),
    ("候选", "词", 46000), ("拼音", "输入", 44000), ("小鹤", "双拼", 50000), ("自然", "码", 45000),
    ("微软", "双拼", 45000), ("编译", "打包", 42000), ("覆盖", "安装", 44000), ("无缝", "升级", 42000),
    ("下午", "开会", 38000), ("线上", "会议", 40000), ("发送", "消息", 40000), ("收到", "消息", 38000),
    ("下载", "完成", 42000), ("正在", "下载", 42000), ("连接", "成功", 40000), ("设置", "页面", 40000),
    ("内存", "占用", 44000), ("响应", "速度", 44000), ("平均", "速度", 42000), ("准确", "率", 45000),
    ("能", "天使", 48000), ("轻", "言", 48000), ("硅基", "流动", 48000), ("通义", "千问", 48000),
    ("我们", "一起", 38000), ("我们", "可以", 40000), ("你们", "好", 36000), ("大家", "好", 42000),
    ("不好", "意思", 46000), ("没", "关系", 46000), ("不用", "谢", 44000), ("辛", "苦了", 44000),
    ("早点", "休息", 44000), ("注意", "安全", 44000), ("一路", "顺风", 42000), ("生日", "快乐", 46000),
    ("新年", "快乐", 46000), ("周末", "愉快", 42000), ("工作", "顺利", 42000), ("身体", "健康", 42000),
]


def build():
    bigram_map = {}
    for w1, w2, bonus in STATIC_BIGRAMS:
        h = compute_pair_hash64(w1, w2)
        bigram_map[h] = max(bigram_map.get(h, 0), bonus)

    # Also mine natural 4-character idioms/compounds (AB + CD) from cn_lexicon.tsv for rich 2+2 contextual bigrams!
    cn_entries = []
    two_char_freq = {}
    cn_tsv = ASSETS / "cn_lexicon.tsv"
    for line in cn_tsv.read_text(encoding="utf-8").splitlines():
        if not line or line.startswith("#"):
            continue
        parts = line.split("\t")
        if len(parts) < 3:
            continue
        py, wd, wt_s = parts[0].strip(), parts[1].strip(), parts[2].strip()
        try:
            wt = int(wt_s)
        except ValueError:
            continue
        py_b = py.encode("ascii", errors="ignore")
        wd_b = wd.encode("utf-8")
        if 1 <= len(py_b) <= 250 and 1 <= len(wd_b) <= 250:
            cn_entries.append((py_b, wd_b, wt))
            if len(wd) == 2 and wt >= 2500:
                two_char_freq[wd] = max(two_char_freq.get(wd, 0), wt)

    # Mine high-frequency 4-char phrases whose left & right 2-char halves are both common words
    for _, wd_b, wt in cn_entries:
        wd = wd_b.decode("utf-8")
        if len(wd) == 4 and wt >= 1800:
            left, right = wd[:2], wd[2:]
            if left in two_char_freq and right in two_char_freq:
                h = compute_pair_hash64(left, right)
                bonus = min(36000, 12000 + wt * 2)
                if bonus > bigram_map.get(h, 0):
                    bigram_map[h] = bonus

    en_entries = []
    en_tsv = ASSETS / "en_lexicon.tsv"
    for line in en_tsv.read_text(encoding="utf-8").splitlines():
        if not line or line.startswith("#"):
            continue
        parts = line.split("\t")
        if len(parts) < 3:
            continue
        lk, wd, wt_s = parts[0].strip(), parts[1].strip(), parts[2].strip()
        try:
            wt = int(wt_s)
        except ValueError:
            continue
        lk_b = lk.encode("ascii", errors="ignore")
        wd_b = wd.encode("utf-8")
        if 1 <= len(lk_b) <= 250 and 1 <= len(wd_b) <= 250:
            en_entries.append((lk_b, wd_b, wt))

    sorted_bigrams = sorted(bigram_map.items(), key=lambda kv: kv[0])

    bigram_buf = bytearray()
    for h64, bonus in sorted_bigrams:
        bigram_buf += struct.pack("<qi", h64, bonus)

    cn_buf = bytearray()
    for py_b, wd_b, wt in cn_entries:
        cn_buf += struct.pack("<B", len(py_b)) + py_b + struct.pack("<B", len(wd_b)) + wd_b + struct.pack("<i", wt)

    en_buf = bytearray()
    for lk_b, wd_b, wt in en_entries:
        en_buf += struct.pack("<B", len(lk_b)) + lk_b + struct.pack("<B", len(wd_b)) + wd_b + struct.pack("<i", wt)

    header_size = 32
    bigram_off = header_size
    cn_off = bigram_off + len(bigram_buf)
    en_off = cn_off + len(cn_buf)

    header = struct.pack(
        "<IIIIIIII",
        0x32425443,  # "CTB2"
        1,           # version 1
        len(sorted_bigrams),
        bigram_off,
        len(cn_entries),
        cn_off,
        len(en_entries),
        en_off,
    )

    OUT_BIN.write_bytes(header + bigram_buf + cn_buf + en_buf)
    print(
        f"Built {OUT_BIN.name}: {OUT_BIN.stat().st_size:,} bytes | "
        f"Bigrams={len(sorted_bigrams):,} | CN={len(cn_entries):,} | EN={len(en_entries):,}"
    )


if __name__ == "__main__":
    build()

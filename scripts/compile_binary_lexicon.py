#!/usr/bin/env python3
# SPDX-License-Identifier: LicenseRef-MITNC-1.1
# Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.
"""
Compiles `cn_lexicon.tsv`, `en_lexicon.tsv`, Mainstream Conversational Mandarin Frequency
Calibration, and a curated permissive Mandarin contextual Bigram table into a flat little-endian
memory-mapped binary asset (`assets/crisptype_mmap.bin`, stored uncompressed `ZIP_STORED` inside
the APK for <2ms zero-copy `MappedByteBuffer` mapping).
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


# Mainstream Conversational Mandarin Core Phrase Calibration (v2.2.0):
# Ensures 2-letter and 3-letter Jianpin (`dz`, `zj`, `ds`, `sj`, `dj`, `sh`, `hh`, `wl`, `zc`, etc.)
# match natural everyday Chinese typing expectations instead of synthetic buzzwords.
CORE_MANDARIN_WEIGHTS = {
    ("wo'men", "我们"): 96000, ("ni'men", "你们"): 82000, ("ta'men", "他们"): 84000,
    ("zi'ji", "自己"): 92000, ("da'jia", "大家"): 86000, ("zan'men", "咱们"): 62000,
    ("shen'me", "什么"): 95000, ("zen'me", "怎么"): 93000, ("zhe'me", "这么"): 68000, ("na'me", "那么"): 64000,
    ("zhe'ge", "这个"): 92000, ("na'ge", "那个"): 84000, ("zhe'li", "这里"): 72000, ("na'li", "那里"): 64000,
    ("zhe'yang", "这样"): 78000, ("na'yang", "那样"): 56000, ("zen'yang", "怎样"): 54000,
    ("ke'yi", "可以"): 96000, ("mei'you", "没有"): 95000, ("zhi'dao", "知道"): 88000,
    ("jue'de", "觉得"): 86000, ("xian'zai", "现在"): 90000, ("shi'hou", "时候"): 90000,
    ("yi'jing", "已经"): 84000, ("hai'shi", "还是"): 85000, ("jiu'shi", "就是"): 86000,
    ("bu'shi", "不是"): 85000, ("dou'shi", "都是"): 76000, ("dan'shi", "但是"): 88000,
    ("yin'wei", "因为"): 84000, ("suo'yi", "所以"): 82000, ("ru'guo", "如果"): 85000,
    ("sui'ran", "虽然"): 76000, ("bu'guo", "不过"): 74000, ("er'qie", "而且"): 72000,
    ("huo'zhe", "或者"): 70000, ("ran'hou", "然后"): 78000, ("ling'wai", "另外"): 72000,
    ("qi'shi", "其实"): 78000, ("ke'neng", "可能"): 78000, ("ying'gai", "应该"): 76000,
    ("xu'yao", "需要"): 84000, ("xi'wang", "希望"): 74000, ("xi'huan", "喜欢"): 78000,
    ("gan'jue", "感觉"): 76000, ("wen'ti", "问题"): 84000, ("yi'ge", "一个"): 88000,
    ("yi'xia", "一下"): 78000, ("yi'qi", "一起"): 76000, ("yi'zhi", "一直"): 72000,
    ("yi'ban", "一般"): 66000, ("yi'yang", "一样"): 72000, ("yi'hou", "以后"): 68000,
    ("yi'qian", "以前"): 64000, ("zhi'qian", "之前"): 72000, ("zhi'hou", "之后"): 72000,
    ("zhi'jie", "直接"): 78000, ("zhi'jian", "之间"): 64000, ("zui'jin", "最近"): 82000,
    ("zui'hou", "最后"): 70000, ("zong'jie", "总结"): 62000, ("zai'jia", "在家"): 58000,
    ("zeng'jia", "增加"): 56000, ("zong'he", "综合"): 56000, ("zhang'hao", "账号"): 58000,

    # `dz` & high-frequency 2-initial daily words
    ("da'zi", "打字"): 74000, ("di'zhi", "地址"): 71000, ("dian'zi", "电子"): 66000,
    ("dao'zhi", "导致"): 64000, ("dian'zan", "点赞"): 58000, ("dong'zuo", "动作"): 55000,
    ("dui'zhang", "队长"): 52000, ("du'zi", "独自"): 48000, ("du'zhe", "读者"): 46000,
    ("duo'zhong", "多种"): 45000, ("ding'zhi", "定制"): 44000, ("da'zi", "搭子"): 32000,

    # Daily life, time, communication, work & tech
    ("shi'jian", "时间"): 86000, ("shou'ji", "手机"): 83000, ("shu'ju", "数据"): 74000,
    ("shi'jie", "世界"): 70000, ("shui'jiao", "睡觉"): 68000, ("she'ji", "设计"): 66000,
    ("sheng'ji", "升级"): 60000, ("shi'ji", "实际"): 58000, ("shi'jian", "事件"): 52000,
    ("jin'tian", "今天"): 86000, ("ming'tian", "明天"): 82000, ("zuo'tian", "昨天"): 78000,
    ("xuan'ze", "选择"): 76000, ("xia'zai", "下载"): 72000, ("xian'zhi", "限制"): 56000, ("xi'zao", "洗澡"): 52000,
    ("gong'zuo", "工作"): 82000, ("guan'zhu", "关注"): 68000, ("ge'zhong", "各种"): 64000,
    ("gong'zi", "工资"): 58000, ("gui'ze", "规则"): 54000,
    ("peng'you", "朋友"): 82000, ("pian'yi", "便宜"): 58000, ("pin'yin", "拼音"): 56000,
    ("dian'nao", "电脑"): 74000, ("dong'xi", "东西"): 80000, ("da'xue", "大学"): 68000,
    ("duan'xin", "短信"): 56000, ("dan'xin", "担心"): 58000, ("dui'xiang", "对象"): 56000,
    ("di'fang", "地方"): 74000, ("duo'shao", "多少"): 74000, ("dang'shi", "当时"): 64000,
    ("da'suan", "打算"): 62000, ("dian'shi", "电视"): 56000,
    ("dian'ji", "点击"): 66000, ("duo'jiu", "多久"): 60000, ("deng'ji", "等级"): 52000,
    ("sheng'huo", "生活"): 76000, ("she'hui", "社会"): 70000, ("shang'hai", "上海"): 68000,
    ("shuo'hua", "说话"): 66000, ("shi'he", "适合"): 62000,
    ("ha'ha", "哈哈"): 86000, ("hao'hao", "好好"): 68000, ("hen'hao", "很好"): 66000,
    ("hai'hao", "还好"): 64000, ("he'he", "呵呵"): 52000, ("hei'hei", "嘿嘿"): 48000,
    ("xie'xie", "谢谢"): 84000, ("xin'xi", "信息"): 76000, ("xue'xi", "学习"): 75000,
    ("xue'xiao", "学校"): 70000, ("xiao'xi", "消息"): 72000, ("xiu'xi", "休息"): 64000,
    ("wei'le", "为了"): 78000, ("wei'lai", "未来"): 72000, ("wang'luo", "网络"): 68000,
    ("wu'li", "物理"): 54000, ("wu'liao", "无聊"): 52000,
    ("zheng'chang", "正常"): 74000, ("zhi'chi", "支持"): 76000, ("zhe'ci", "这次"): 68000,
    ("zhu'ce", "注册"): 62000, ("zao'can", "早餐"): 54000,
    ("xia'ci", "下次"): 70000, ("xian'chang", "现场"): 66000, ("xuan'chuan", "宣传"): 56000,
    ("xing'cheng", "行程"): 54000,
    ("ping'tai", "平台"): 72000, ("pu'tong", "普通"): 66000,
    ("gai'bian", "改变"): 66000, ("guan'bi", "关闭"): 64000, ("gen'ben", "根本"): 62000, ("gong'bu", "公布"): 56000,
    ("tui'jian", "推荐"): 70000, ("tiao'jian", "条件"): 66000, ("ti'jiao", "提交"): 62000, ("tong'ji", "统计"): 58000,
    ("xia'lai", "下来"): 68000, ("xiao'lv", "效率"): 66000, ("xi'lie", "系列"): 62000,
    ("xin'li", "心里"): 60000, ("xin'li", "心理"): 58000,
    ("shu'liang", "数量"): 64000, ("shun'li", "顺利"): 62000, ("shi'li", "实力"): 58000, ("si'lu", "思路"): 56000,
    ("ben'lai", "本来"): 66000, ("bi'li", "比例"): 60000, ("ban'li", "办理"): 58000, ("bao'liu", "保留"): 56000,
    ("qian'mian", "前面"): 66000, ("quan'mian", "全面"): 62000, ("qian'ming", "签名"): 54000,
    ("hou'mian", "后面"): 68000, ("hao'ma", "号码"): 60000, ("hua'mian", "画面"): 58000,
    ("tu'pian", "图片"): 68000, ("tou'piao", "投票"): 52000,
    ("fa'piao", "发票"): 58000, ("fen'pei", "分配"): 54000,
    ("shu'ru", "输入"): 68000, ("sheng'ri", "生日"): 62000, ("shou'ru", "收入"): 58000,
    ("shuo'ming", "说明"): 66000, ("shang'mian", "上面"): 64000, ("sheng'ming", "生命"): 56000, ("shi'ma", "是吗"): 54000,
    ("wai'mian", "外面"): 66000, ("wan'mei", "完美"): 62000, ("wo'mei", "我没"): 56000, ("wen'ming", "文明"): 54000,
    ("zhou'mo", "周末"): 60000, ("zheng'ming", "证明"): 58000, ("zhuan'men", "专门"): 56000,
    ("kan'kan", "看看"): 72000, ("fang'fa", "方法"): 70000, ("jian'dan", "简单"): 68000,
    ("ji'de", "记得"): 66000, ("jue'ding", "决定"): 68000, ("ji'shu", "技术"): 72000,
    ("jie'shao", "介绍"): 64000, ("jie'shu", "结束"): 64000, ("jie'shou", "接受"): 60000,
    ("zhen'de", "真的"): 78000, ("zi'dong", "自动"): 66000, ("zhong'dian", "重点"): 64000,
    ("zui'da", "最大"): 62000, ("zhao'dao", "找到"): 64000,
    ("bu'hui", "不会"): 78000, ("bu'neng", "不能"): 76000, ("bu'yao", "不要"): 76000,
    ("bu'yong", "不用"): 70000, ("bu'hao", "不好"): 66000,
    ("chu'lai", "出来"): 72000, ("qi'lai", "起来"): 70000, ("hui'lai", "回来"): 68000,
    ("jin'lai", "进来"): 58000, ("guo'lai", "过来"): 68000,
    ("ni'hao", "你好"): 88000, ("zai'jian", "再见"): 68000, ("wan'an", "晚安"): 64000,
    ("chi'fan", "吃饭"): 68000, ("chu'fa", "出发"): 62000, ("chong'fu", "重复"): 54000,
    ("che'hui", "撤回"): 56000, ("chang'he", "场合"): 52000,
    ("zheng'zai", "正在"): 74000, ("zhen'zheng", "真正"): 64000, ("zhe'zhong", "这种"): 68000,
    ("ruan'jian", "软件"): 66000, ("xi'tong", "系统"): 70000, ("dai'ma", "代码"): 64000,
    ("she'zhi", "设置"): 68000, ("gong'neng", "功能"): 68000, ("geng'xin", "更新"): 64000,
    ("wei'shen'me", "为什么"): 92000, ("bu'zhi'dao", "不知道"): 88000, ("zen'me'yang", "怎么样"): 84000,
    ("zen'me'ban", "怎么办"): 80000, ("mei'guan'xi", "没关系"): 76000, ("bu'hao'yi'si", "不好意思"): 78000,
    ("de'shi'hou", "的时候"): 80000, ("shi'bu'shi", "是不是"): 82000, ("ke'bu'ke'yi", "可不可以"): 74000,
    ("you'mei'you", "有没有"): 82000, ("cha'bu'duo", "差不多"): 76000,
}

BRAND_EXEMPT = {("qing'yan", "轻言"), ("qing'yan'shu'ru'fa", "轻言输入法")}
ARCHAIC_DEMOTE = {("shen'me", "甚么"): 3200}


def calibrate_cn_weight(py: str, wd: str, wt: int):
    syls = [s for s in py.split("'") if s]
    if len(wd) >= 2 and len(syls) != len(wd):
        return None
    key = (py, wd)
    if key in ARCHAIC_DEMOTE:
        return ARCHAIC_DEMOTE[key]
    if key in CORE_MANDARIN_WEIGHTS:
        base_natural = 0 if (wt >= 52000 and wt % 500 == 0) else wt
        return max(base_natural, CORE_MANDARIN_WEIGHTS[key])
    if key in BRAND_EXEMPT:
        return wt
    if len(wd) >= 2 and wt >= 52000 and wt % 500 == 0:
        return 16000 + (wt - 52000) // 10
    return wt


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

    merged_cn = {}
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
            raw_wt = int(wt_s)
        except ValueError:
            continue
        wt = calibrate_cn_weight(py, wd, raw_wt)
        if wt is None:
            continue
        key = (py, wd)
        if wt > merged_cn.get(key, -1):
            merged_cn[key] = wt

    for (py, wd), cwt in CORE_MANDARIN_WEIGHTS.items():
        if cwt > merged_cn.get((py, wd), -1):
            merged_cn[(py, wd)] = cwt

    cn_entries = []
    for (py, wd), wt in sorted(merged_cn.items(), key=lambda kv: (-kv[1], kv[0][0])):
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

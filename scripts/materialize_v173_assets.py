#!/usr/bin/env python3
# SPDX-License-Identifier: LicenseRef-MITNC-1.1
"""Materializes CrispType v1.7.3 Adaptive Launcher Icons (Exusiai Halo edition) and 2026 Modern Hotword Pack."""
import base64
import io
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter

ICON_MASTER_B64 = """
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
W+1dsuyZJk86alXxL3py49S6kjiOf7QQm40ML9GEPN9rIz6k997uKqpqtzhuVGQeI5S7m3C6FDD048EcxqZlXm9WLSyudfPvVdKL
k9FYyNz0Sj2ZvZXoRUeBRlWlPiV7m35JN7LFWTmfBLvYLKwmSjIqZGG+yr5WWNxsrl7cbJCRm6Ki5F3Kl7QQQkZGeHqFaPb4spSR
ufJLgXIyKiRu6r5AblW8rbYskJWWRosuRZWvbdvsSkjcBWD9yEm8WuFMtwkV7m2JQXjdNPHiQHjHkpIso1oXFi1lkC5C99HRW7B2
7CyO0eLBQW4IR2C7hhDZWY03HPkjxjxX5IA36pmMANuoMrTYcbhOxjCTYLuTzAoMqsZYm425HRKxjI5+afiGEFtgpOyGY25tsFYR
i1iOSViCeYCXCwuUBspSbbHoZSLXNlbw1Lxax+dVEUfkrKKLyVeUIviJVZQ4MuIq2Rtj3jdWsFfM4hofuqSKEm2FZwwnHVU5UKfU
M8VVXM7TE+alqYxJI13eaCO46+4uveezftg1zgsSUVMItS0Wo/bel1g70MoOCR9y4jmN+YK10hDy5pNyOXkuyabE4zC26zeY5Zhs
ZQcKyuj2MBm1fD1t6m7G1+tfqWcQcMVGv8PVVdwproAcdDkpzPDM4naN4+QPabD7lWHAbuOIp3P4bp66piuBMyGEyQuPIPB8HxXV
+yfgKr4rr31VVJ9b+HqMg1+oykNYzn3Gl2C4jrgDJ5A7K632l8B8McLR6JwzTN1iOmaWxRxSFlKHc3Pf8qVx5kWB62XAs1jCk3l+
Gg68r/zaqPY3+up2zL8RUnBYqs9yL6uYEdp+o8K639buItIdpmosja9/1vqxG4BwuLsu5l7ZsCF2/Tu2rRq17BU6sWg/aajp3et+
FHdaU8V8U1uv8V1eq1jmGpncC4RM7rGgANAA5AAAKhptUka8XeVYp7Ewr4aMm3Tk1qovS/ceRidq6FKu4uKkutn0uouOuHaxg/tr
Rphb/F1vqj8HWVl9W8L1rfFQUc9/uKiGS/xJXzlh1oN09jvql/r+/lhHhtbe6ZZrkvev37e4KhLYjFR0hVfikC/avL3xj73+p9ER
pXCMxu7QofdTQn6Ait0Tg4G/1ihH+SRfzL58xa9UC32Q/FPM1+cjMhOOqrPY3M1+N7v+xPanLOpm/wCKThCn20ynj9rIWrjta4Vp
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
F7ppknTZDaK8o3LSN+E4x3MKqY/AITTZLDmhvsKkoMs2ydMLLnd5ItkFt7IgfuL+xDZXcWDbUVmn6pT6hp1VNQV9NKJaapppTHLC
8bOa5pu0jqFt/wBm3pr67pUUGj9qumScQ0rbMbrunMa2rA6zQ4bKfvmlrj0JWn8lnNVRU07XNJsvDx2AoYuNqiv6l/DYipRf0Wfa
Phntm7L+OqSN3DXHGl1k7hmjnqRTVTT0MUvddf2AruUj3OaHNY4sOzgLg+9fAKuog8jvNDwNri9kfTuJuLdCI+s/FGsaSG7Cj1We
ID3NcAsHVyLcf0JeaNJDHby1R97+efpWAW3+UF8Qqbtw7ZqNobT9qHErGgYDtTdJ+VdWbPSI7c49u0/Wz/CfE76Y1ReT11wkg3yy
HUz7Wd5tt1nvNvkj4r4sj0ju3T/tN1c+0Q/1aIPSN7dMf3y9WP4MH9Wm+aK/9S943y6muTPtEC3qPipXaftgvjAPSN7dDj9UvVvx
IP6tGHpGdufPtK1X8SD+rS+Z8Q/5l7yPzhS6mfZvvN6iyx3h1HxXxo/5RfbiTf8AVK1U/gw/1aKPSK7cCP3SdUP4EH9Wm+Z8R/Uv
eN840lyZ9krjqPisgtvuvjcPSK7cBn9UjVT/AOHB/VqY9Irtvt+6Rqv4kH9Wm+Z8R/Uvf+gvnGl1M+xxLb7rl233C+OB9Irtw/7S
NU8/BB/VrH/KJ7cAf3SNU/Eg/q0/zPiP6l7/ANBfOVLqZ9kMdVy46i/tXxv/AOUX24A/uk6r7O5B/VqJ9Ivtx/7SdV/Eg/q0vmfE
f1L3/oP85Uupn2TFrf71wW724svjQfSN7crW/VK1UfgQf1agfSL7crfumauPYIf6tP8AM+I/qXv/AEH+caXUz7PCwN7j4qYzgWK+
K7/SH7cXj90/Wx/BfE36GKpqu3DtlqwWz9qHErmncM1N0f5NkyyevzkveL5wpv8AlZ9wSHsYXOY5rRkuLTYe9ec8UdtPZXwPFJ/Z
PxzpVFUNH7ThqRU1Lj0EUXedf2gL4oapxbxbrgI1rinWdXB3FZqs0oPuc4hdabE1hPcaGXOe6LXVunkq/nn5EJY9/wAqN/u1f029
U1OjqdG7J9Ml0GneCx2vakxpqyOsMIu2I/fPLnDoCtCqqsrdQ1Wp1DUKuevr6mUy1FVUyuklmed3Oc65cT1JQu71We7stJh8HRw6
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
NzzWDuVwZ3Qjz0S5KJN9ly+LKJSHR//Z
"""

MODERN_CN_HOTWORDS = [
    ("neng'tian'shi", "能天使", 148000),
    ("xin'yue'neng'tian'shi", "新约能天使", 138000),
    ("a'pu'lu'pai", "阿噗噜派", 138000),
    ("la'te'lan", "拉特兰", 138000),
    ("qi'e'wu'liu", "企鹅物流", 138000),
    ("ming'ri'fang'zhou", "明日方舟", 146000),
    ("luo'de'dao", "罗德岛", 140000),

    # 1. AI、大模型与开发者前沿
    ("zhi'neng'ti", "智能体", 148000),
    ("tui'li'mo'xing", "推理模型", 136000),
    ("si'wei'lian", "思维链", 135000),
    ("ti'shi'ci", "提示词", 145000),
    ("duo'mo'tai", "多模态", 142000),
    ("ju'shen'zhi'neng", "具身智能", 138000),
    ("suan'li", "算力", 152000),
    ("liang'hua'mo'xing", "量化模型", 128000),
    ("zheng'liu'mo'xing", "蒸馏模型", 124000),
    ("kai'yuan'mo'xing", "开源模型", 132000),
    ("duan'ce'da'mo'xing", "端侧大模型", 132000),
    ("yu'yin'da'mo'xing", "语音大模型", 134000),
    ("shi'jue'da'mo'xing", "视觉大模型", 128000),
    ("shen'du'qiu'suo", "深度求索", 140000),
    ("tong'yi'qian'wen", "通义千问", 142000),
    ("qian'wen", "千问", 140000),
    ("bai'lian", "百炼", 132000),
    ("gui'ji'liu'dong", "硅基流动", 140000),
    ("dou'bao", "豆包", 148000),
    ("zhi'pu", "智谱", 136000),
    ("zhi'pu'qing'yan", "智谱清言", 134000),
    ("qing'yan", "清言", 126000),
    ("yue'zhi'an'mian", "月之暗面", 134000),
    ("wen'xin'yi'yan", "文心一言", 136000),
    ("hun'yuan", "混元", 130000),
    ("騰'xun'hun'yuan".replace("騰", "teng"), "腾讯混元", 128000),
    ("zhi'shi'ku", "知识库", 140000),
    ("xiang'liang'shu'ju'ku", "向量数据库", 128000),
    ("jian'suo'zeng'qiang", "检索增强", 126000),
    ("shang'xia'wen'chuang'kou", "上下文窗口", 126000),
    ("shen'du'si'kao", "深度思考", 140000),
    ("lian'wang'sou'suo", "联网搜索", 138000),
    ("ben'di'bu'shu", "本地部署", 136000),
    ("si'you'hua'bu'shu", "私有化部署", 128000),
    ("gong'zuo'liu", "工作流", 138000),
    ("dai'ma'bu'quan", "代码补全", 130000),
    ("sheng'cheng'shi'ren'gong'zhi'neng", "生成式人工智能", 132000),
    ("ren'xing'ji'qi'ren", "人形机器人", 140000),
    ("ji'qi'gou", "机器狗", 132000),
    ("yu'shu", "宇树", 136000),
    ("yu'shu'ke'ji", "宇树科技", 134000),
    ("zhi'yuan'ji'qi'ren", "智元机器人", 126000),
    ("nao'ji'jie'kou", "脑机接口", 134000),
    ("liang'zi'ji'suan", "量子计算", 134000),

    # 2. 手机数码与硬件生态
    ("yuan'sheng'hong'meng", "原生鸿蒙", 138000),
    ("hong'meng'xi'tong", "鸿蒙系统", 138000),
    ("peng'pai", "澎湃", 138000),
    ("zhe'die'ping", "折叠屏", 146000),
    ("san'zhe'die", "三折叠", 138000),
    ("kuo'zhe'die", "阔折叠", 124000),
    ("ling'dong'dao", "灵动岛", 138000),
    ("gao'shua", "高刷", 134000),
    ("hu'yan'ping", "护眼屏", 132000),
    ("qian'wang'chang'jiao", "潜望长焦", 132000),
    ("chao'sheng'bo'zhi'wen", "超声波指纹", 132000),
    ("wei'xing'tong'xin", "卫星通信", 136000),
    ("wei'xing'xiao'xi", "卫星消息", 128000),
    ("dan'hua'jia", "氮化镓", 132000),
    ("ci'xi'chong'dian", "磁吸充电", 130000),
    ("shan'chong", "闪充", 134000),
    ("tai'jin'shu", "钛金属", 132000),
    ("gui'tan'dian'chi", "硅碳电池", 128000),
    ("xiao'long", "骁龙", 146000),
    ("tian'ji", "天玑", 142000),
    ("qi'lin'xin'pian", "麒麟芯片", 134000),
    ("yun'dong'xiang'ji", "运动相机", 132000),
    ("kai'fang'shi'er'ji", "开放式耳机", 128000),
    ("zhi'neng'yan'jing", "智能眼镜", 134000),
    ("zhi'neng'jie'zhi", "智能戒指", 128000),
    ("da'jiang", "大疆", 144000),
    ("ying'shi", "影石", 130000),

    # 3. 新能源汽车、智驾与新经济
    ("zhi'jia", "智驾", 146000),
    ("gao'jie'zhi'jia", "高阶智驾", 136000),
    ("wu'tu'zhi'jia", "无图智驾", 132000),
    ("duan'dao'duan", "端到端", 142000),
    ("cheng'shi'ling'hang", "城市领航", 130000),
    ("gao'su'ling'hang", "高速领航", 128000),
    ("zi'dong'bo'che", "自动泊车", 136000),
    ("dai'ke'bo'che", "代客泊车", 126000),
    ("shao'bing'mo'shi", "哨兵模式", 134000),
    ("ji'guang'lei'da", "激光雷达", 138000),
    ("zeng'cheng", "增程", 138000),
    ("cha'hun", "插混", 136000),
    ("chun'dian", "纯电", 140000),
    ("chao'chong", "超充", 138000),
    ("zhao'wa'shan'chong", "兆瓦闪充", 126000),
    ("gu'tai'dian'chi", "固态电池", 140000),
    ("ban'gu'tai'dian'chi", "半固态电池", 128000),
    ("huan'dian'zhan", "换电站", 132000),
    ("di'kong'jing'ji", "低空经济", 140000),
    ("fei'xing'qi'che", "飞行汽车", 134000),
    ("shou'fa'jing'ji", "首发经济", 128000),
    ("yin'fa'jing'ji", "银发经济", 130000),
    ("gu'zi'jing'ji", "谷子经济", 136000),
    ("xin'zhi'sheng'chan'li", "新质生产力", 140000),
    ("yi'jiu'huan'xin", "以旧换新", 142000),
    ("guo'bu", "国补", 144000),
    ("xiao'fei'quan", "消费券", 140000),
    ("xiao'mi'qi'che", "小米汽车", 140000),
    ("hong'meng'zhi'xing", "鸿蒙智行", 138000),
    ("wen'jie", "问界", 140000),
    ("zhi'jie", "智界", 132000),
    ("xiang'jie", "享界", 128000),
    ("zun'jie", "尊界", 128000),
    ("wei'lai", "蔚来", 142000),
    ("xiao'peng", "小鹏", 142000),
    ("ji'ke", "极氪", 140000),
    ("bi'ya'di", "比亚迪", 148000),
    ("teng'shi", "腾势", 134000),
    ("fang'cheng'bao", "方程豹", 132000),
    ("yang'wang", "仰望", 134000),
    ("ling'pao", "零跑", 136000),
    ("a'wei'ta", "阿维塔", 132000),
    ("lan'tu", "岚图", 130000),

    # 4. 新消费、餐饮茶饮与零售品牌
    ("pang'dong'lai", "胖东来", 148000),
    ("ba'wang'cha'ji", "霸王茶姬", 148000),
    ("pao'pao'ma'te", "泡泡玛特", 144000),
    ("la'bu'bu", "拉布布", 142000),
    ("rui'xing", "瑞幸", 146000),
    ("rui'xing'ka'fei", "瑞幸咖啡", 140000),
    ("ku'di", "库迪", 138000),
    ("ku'di'ka'fei", "库迪咖啡", 134000),
    ("xi'cha", "喜茶", 144000),
    ("nai'xue", "奈雪", 138000),
    ("mi'xue'bing'cheng", "蜜雪冰城", 144000),
    ("cha'bai'dao", "茶百道", 138000),
    ("gu'ming", "古茗", 138000),
    ("hu'shang'a'yi", "沪上阿姨", 134000),
    ("cha'yan'yue'se", "茶颜悦色", 138000),
    ("shan'mu'hui'yuan'dian", "山姆会员店", 136000),
    ("he'ma", "盒马", 142000),
    ("ao'le'qi", "奥乐齐", 130000),
    ("sa'li'ya", "萨莉亚", 138000),
    ("hai'di'lao", "海底捞", 144000),
    ("ta'si'ting", "塔斯汀", 134000),
    ("yuan'ji'yun'jiao", "袁记云饺", 130000),
    ("hao'xiang'lai", "好想来", 130000),
    ("ling'shi'hen'mang", "零食很忙", 130000),
    ("ming'chuang'you'pin", "名创优品", 136000),
    ("xiao'hong'shu", "小红书", 150000),
    ("dou'yin", "抖音", 152000),
    ("shi'pin'hao", "视频号", 144000),
    ("xian'yu", "闲鱼", 146000),
    ("pin'duo'duo", "拼多多", 148000),
    ("mei'tuan", "美团", 148000),
    ("de'wu", "得物", 138000),

    # 5. 互联网热梗与年轻态生活高频词
    ("qing'xu'jia'zhi", "情绪价值", 148000),
    ("song'chi'gan", "松弛感", 146000),
    ("ban'wei", "班味", 142000),
    ("qu'ban'wei", "去班味", 136000),
    ("cao'tai'ban'zi", "草台班子", 144000),
    ("qu'mei", "祛魅", 142000),
    ("ying'kong", "硬控", 140000),
    ("shui'ling'ling", "水灵灵", 138000),
    ("tou'gan", "偷感", 136000),
    ("xian'yan'bao", "显眼包", 142000),
    ("da'zi", "搭子", 144000),
    ("fan'da'zi", "饭搭子", 142000),
    ("lv'you'da'zi", "旅游搭子", 136000),
    ("yun'dong'da'zi", "运动搭子", 132000),
    ("te'zhong'bing'lv'you", "特种兵旅游", 136000),
    ("fan'xiang'lv'you", "反向旅游", 132000),
    ("bai'ren'fan", "白人饭", 138000),
    ("piao'liang'fan", "漂亮饭", 134000),
    ("chi'gu", "吃谷", 136000),
    ("tong'bao", "痛包", 136000),
    ("mang'he", "盲盒", 142000),
    ("yin'cang'kuan", "隐藏款", 136000),
    ("hong'wen", "红温", 138000),
    ("zheng'huo", "整活", 140000),
    ("tuan'bo", "团播", 134000),
    ("wei'duan'ju", "微短剧", 138000),
    ("zhong'cao", "种草", 144000),
    ("ba'cao", "拔草", 136000),
    ("bi'lei", "避雷", 144000),
    ("ping'ti", "平替", 144000),
    ("zui'ti", "嘴替", 138000),
    ("hu'lian'wang'zui'ti", "互联网嘴替", 134000),
    ("dian'zi'zha'cai", "电子榨菜", 136000),
    ("sai'bo", "赛博", 138000),
    ("chen'jin'shi", "沉浸式", 142000),
    ("ba'fang'lai'cai", "八方来财", 140000),
    ("jie'hao'yun", "接好运", 136000),
    ("shang'an", "上岸", 144000),
    ("nei'juan", "内卷", 146000),
    ("tang'ping", "躺平", 146000),
    ("zi'qia", "自洽", 138000),
    ("bian'jie'gan", "边界感", 140000),
    ("pei'de'gan", "配得感", 134000),
    ("zhu'ti'xing", "主体性", 134000),
    ("ke'li'du", "颗粒度", 138000),
    ("dui'qi", "对齐", 140000),
    ("bi'huan", "闭环", 140000),
    ("zhua'shou", "抓手", 136000),
    ("fu'pan", "复盘", 144000),
    ("拉'qi".replace("拉", "la"), "拉齐", 132000),
    ("fu'neng", "赋能", 138000),
    ("心'zhi'fu'dan".replace("心", "xin"), "心智负担", 130000),
    ("xing'jia'bi", "性价比", 148000),
    ("zhi'jia'bi", "质价比", 134000),

    # 6. 游戏、动漫与影视文娱热词
    ("hei'shen'hua", "黑神话", 146000),
    ("hei'shen'hua'wu'kong", "黑神话悟空", 144000),
    ("ying'shen'tu", "影神图", 132000),
    ("jue'qu'ling", "绝区零", 140000),
    ("ming'chao", "鸣潮", 140000),
    ("yuan'shen", "原神", 146000),
    ("xing'qiong'tie'dao", "星穹铁道", 142000),
    ("beng'huai'xing'qiong'tie'dao", "崩坏星穹铁道", 138000),
    ("yan'yun'shi'liu'sheng", "燕云十六声", 138000),
    ("wu'xian'nuan'nuan", "无限暖暖", 134000),
    ("san'jiao'zhou'xing'dong", "三角洲行动", 138000),
    ("an'qu'tu'wei", "暗区突围", 136000),
    ("wu'wei'qi'yue", "无畏契约", 140000),
    ("yong'jie'wu'jian", "永劫无间", 138000),
    ("jin'chan'chan", "金铲铲", 138000),
    ("wang'zhe'rong'yao", "王者荣耀", 148000),
    ("he'ping'jing'ying", "和平精英", 142000),
    ("liu'fang'zhi'lu", "流放之路", 134000),
    ("huan'shou'pa'lu", "幻兽帕鲁", 136000),
    ("shuang'cheng'zhi'zhan", "双城之战", 134000),
    ("ne'zha", "哪吒", 144000),
    ("mo'tong'nao'hai", "魔童闹海", 136000),
    ("lang'lang'shan", "浪浪山", 132000),
    ("su'chao", "苏超", 134000),
    ("cun'chao", "村超", 134000),

    # 7. 健康、民生与日常高频新词
    ("ao'si'ta'wei", "奥司他韦", 138000),
    ("ma'ba'luo'sha'wei", "玛巴洛沙韦", 132000),
    ("jia'liu", "甲流", 140000),
    ("zhi'yuan'ti", "支原体", 136000),
    ("nuo'ru'bing'du", "诺如病毒", 134000),
    ("yi'sheng'jun", "益生菌", 138000),
    ("kong'tang", "控糖", 138000),
    ("qing'duan'shi", "轻断食", 136000),
    ("sheng'tong", "生酮", 132000),
    ("pa'mei'la", "帕梅拉", 134000),
    ("pu'la'ti", "普拉提", 136000),
    ("ba'duan'jin", "八段锦", 136000),
    ("tui'hei'su", "褪黑素", 136000),
    ("ge'shui'hui'suan", "个税汇算", 134000),
    ("zhuan'xiang'fu'jia'kou'chu", "专项附加扣除", 132000),
    ("gong'ji'jin", "公积金", 146000),
    ("yi'bao'ma", "医保码", 136000),

]

MODERN_EN_HOTWORDS = [
    ("exusiai", "Exusiai", 24000),
    ("arknights", "Arknights", 23000),

    ("deepseek", "DeepSeek", 24000),
    ("gemini", "Gemini", 24000),
    ("claude", "Claude", 23500),
    ("chatgpt", "ChatGPT", 24500),
    ("openai", "OpenAI", 23500),
    ("anthropic", "Anthropic", 21000),
    ("qwen", "Qwen", 22500),
    ("cursor", "Cursor", 22500),
    ("copilot", "Copilot", 22500),
    ("ollama", "Ollama", 21000),
    ("vllm", "vLLM", 20500),
    ("gguf", "GGUF", 20000),
    ("lora", "LoRA", 20500),
    ("agent", "Agent", 22000),
    ("rag", "RAG", 20500),
    ("mcp", "MCP", 20500),
    ("labubu", "Labubu", 21500),
    ("siliconflow", "SiliconFlow", 21000),
    ("groq", "Groq", 21000),
    ("hyperos", "HyperOS", 21000),
    ("oneui", "OneUI", 20500),
    ("coloros", "ColorOS", 20500),
    ("originos", "OriginOS", 20500),
    ("magicos", "MagicOS", 20500),
    ("harmonyos", "HarmonyOS", 21000),

]

def main():
    root = Path(__file__).resolve().parent.parent
    res = root / "app/src/main/res"
    assets = root / "app/src/main/assets"

    old_vec = res / "drawable/ic_launcher.xml"
    if old_vec.exists():
        old_vec.unlink()

    src = Image.open(io.BytesIO(base64.b64decode(ICON_MASTER_B64))).convert("RGBA").resize((1024, 1024), Image.Resampling.LANCZOS)
    centered = src.filter(ImageFilter.GaussianBlur(radius=28))
    inner_956 = src.resize((956, 956), Image.Resampling.LANCZOS)
    m1024 = Image.new("L", (956, 956), 0)
    ImageDraw.Draw(m1024).rounded_rectangle([32, 32, 924, 924], radius=110, fill=255)
    m1024 = m1024.filter(ImageFilter.GaussianBlur(radius=18))
    centered.paste(inner_956, (34, 50), m1024)

    adapt_bg = centered.resize((432, 432), Image.Resampling.LANCZOS).filter(ImageFilter.GaussianBlur(radius=22))
    inner_img = centered.resize((302, 302), Image.Resampling.LANCZOS)
    mask = Image.new("L", (302, 302), 0)
    ImageDraw.Draw(mask).rounded_rectangle([22, 22, 280, 280], radius=44, fill=255)
    mask = mask.filter(ImageFilter.GaussianBlur(radius=13))
    adapt_full = adapt_bg.copy()
    adapt_full.paste(inner_img, (65, 65), mask)

    (res / "drawable-xxhdpi").mkdir(parents=True, exist_ok=True)
    adapt_full.save(res / "drawable-xxhdpi/ic_launcher_adaptive_canvas.png", format="PNG", optimize=True)

    def make_squircle(base_img, out_px, rad_ratio):
        ss = out_px * 4
        im = base_img.resize((ss, ss), Image.Resampling.LANCZOS)
        mk = Image.new("L", (ss, ss), 0)
        ImageDraw.Draw(mk).rounded_rectangle([0, 0, ss - 1, ss - 1], radius=int(ss * rad_ratio), fill=255)
        out = Image.new("RGBA", (ss, ss), (0, 0, 0, 0))
        out.paste(im, (0, 0), mk)
        return out.resize((out_px, out_px), Image.Resampling.LANCZOS)

    for folder, sz in {"mipmap-mdpi": 48, "mipmap-hdpi": 72, "mipmap-xhdpi": 96, "mipmap-xxhdpi": 144, "mipmap-xxxhdpi": 192}.items():
        d = res / folder
        d.mkdir(parents=True, exist_ok=True)
        make_squircle(centered, sz, 0.23).save(d / "ic_launcher.png", format="PNG", optimize=True)
        make_squircle(centered, sz, 0.50).save(d / "ic_launcher_round.png", format="PNG", optimize=True)

    make_squircle(centered, 256, 0.26).save(res / "drawable-xxhdpi/ic_brand_logo.png", format="PNG", optimize=True)

    cn_path = assets / "cn_lexicon.tsv"
    if cn_path.exists():
        cn_entries = {}
        for line in cn_path.read_text(encoding="utf-8").splitlines():
            parts = line.split("\t")
            if len(parts) >= 3:
                k = (parts[0], parts[1])
                cn_entries[k] = max(int(parts[2]), cn_entries.get(k, 0))
        for py, w, wt in MODERN_CN_HOTWORDS:
            cn_entries[(py, w)] = max(wt, cn_entries.get((py, w), 0))
        with cn_path.open("w", encoding="utf-8") as f:
            for (py, w), wt in sorted(cn_entries.items(), key=lambda x: -x[1]):
                f.write(f"{py}\t{w}\t{wt}\n")

    en_path = assets / "en_lexicon.tsv"
    if en_path.exists():
        en_entries = {}
        for line in en_path.read_text(encoding="utf-8").splitlines():
            parts = line.split("\t")
            if len(parts) >= 3:
                k = parts[0]
                wt = int(parts[2])
                if k not in en_entries or wt > en_entries[k][1]:
                    en_entries[k] = (parts[1], wt)
        for k, w, wt in MODERN_EN_HOTWORDS:
            if k not in en_entries or wt > en_entries[k][1]:
                en_entries[k] = (w, wt)
        with en_path.open("w", encoding="utf-8") as f:
            for k, (w, wt) in sorted(en_entries.items(), key=lambda x: -x[1][1]):
                f.write(f"{k}\t{w}\t{wt}\n")

    print("Materialized CrispType v1.7.3 adaptive icons & hotwords cleanly.")

if __name__ == "__main__":
    main()

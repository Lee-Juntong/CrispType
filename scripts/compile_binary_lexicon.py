#!/usr/bin/env python3
# SPDX-License-Identifier: LicenseRef-MITNC-1.1
# Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.
"""
Compiles `cn_lexicon.tsv`, `en_lexicon.tsv`, Mainstream Conversational Mandarin Frequency
Calibration, and an expanded permissive Mandarin contextual Bigram table into a zero-heap
prefix-compressed block-indexed memory-mapped binary asset (`assets/crisptype_mmap.bin`,
stored uncompressed `ZIP_STORED` inside the APK for <2ms zero-copy `MappedByteBuffer` mapping).

Format (`MAGIC = 0x32425443` "CTB2", `VERSION = 3`, 64-byte little-endian header):
  First 32 bytes remain 100% compatible with CI release metadata readers:
    [0..3]   magic = 0x32425443 ("CTB2")
    [4..7]   version = 3
    [8..11]  bigramCount (B)
    [12..15] bigramOffset (64)
    [16..19] totalCnCount (C, ~1.65M+ Chinese entries)
    [20..23] hotCnStreamOffset (top ~52,000 hot CN entries for <50ms RAM warm-up)
    [24..27] enCount (E, ~58,000+ English entries)
    [28..31] enStreamOffset
  Extended v3 Off-Heap Index Directory (bytes 32..63):
    [32..35] hotCnCount
    [36..39] cnBlockCount (64 entries per block, sorted by compact_pinyin ASC, -qWeight ASC)
    [40..43] cnBlockDirOffset (cnBlockCount * int32 offsets)
    [44..47] cnBlocksDataOffset
    [48..51] jpEntryCount (~320,000+ Jianpin entries, top 40 per Jianpin key)
    [52..55] jpBlockCount (64 entries per block, sorted by jianpin_key ASC, -qWeight ASC)
    [56..59] jpBlockDirOffset (jpBlockCount * int32 offsets)
    [60..63] jpBlocksDataOffset
"""
import struct
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
ASSETS = REPO / "app/src/main/assets"
OUT_BIN = ASSETS / "crisptype_mmap.bin"

FNV_OFFSET_64 = 0xCBF29CE484222325
FNV_PRIME_64 = 0x100000001B3
MASK64 = (1 << 64) - 1
BLOCK_SIZE = 64
HOT_CN_MULTI_CAP = 46000
MAX_BIGRAM_CAP = 420000
MAX_JP_PER_KEY = 16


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


def encode_uleb128(val: int) -> bytes:
    out = bytearray()
    v = val & 0xFFFFFFFF
    while True:
        b = v & 0x7F
        v >>= 7
        if v:
            out.append(b | 0x80)
        else:
            out.append(b)
            break
    return bytes(out)


def compute_compact_and_mask(py_seg: str) -> tuple[bytes, int, bytes] | None:
    syls = [s for s in py_seg.split("'") if s]
    if not syls:
        return None
    compact_parts = []
    jp_parts = []
    mask = 0
    pos = 0
    for idx, s in enumerate(syls):
        compact_parts.append(s)
        jp_parts.append(s[0])
        pos += len(s)
        if idx < len(syls) - 1:
            if pos - 1 >= 31:
                return None
            mask |= (1 << (pos - 1))
    compact_str = "".join(compact_parts)
    if not (1 <= len(compact_str) <= 31):
        return None
    try:
        c_bytes = compact_str.encode("ascii")
        jp_bytes = "".join(jp_parts).encode("ascii")
    except UnicodeEncodeError:
        return None
    return c_bytes, mask, jp_bytes


PACKED_MODERN_8105_SINGLE_CHARS = [
    "a:啊680,阿368,吖202,锕20,嗄8,呵8,腌6|ai:爱449,艾223,哎205,唉192,哀185,挨160,埃160,矮159|an:按460,安440,案340,暗300,岸187,俺140,黯126,庵84|ang:昂159,肮88,盎73,卬24|ao:傲215,奥211,熬130,敖108,澳102,懊98,凹98,嗷92|ba:吧780,把740,八348,爸311,巴307,罢233,拔209,霸188|bai:白523,百382,败270,摆266,拜234,柏139,掰79,伯42|ban:半400,办381,般379,板295,班293,伴214,版191,搬174|bang:帮373,膀204,邦180,棒156,绑141,榜126,傍118,磅78|bao:保367,报366,包335,宝316,抱306,暴248,爆218,薄193",
    "bei:被573,备361,北344,背330,呗257,杯252,辈246,悲232|ben:本543,奔241,笨172,贲59,苯51,锛28,畚20,犇16|beng:崩260,蹦240,泵150,绷111,迸93,甭77,嘣58,镚18|bi:比482,必379,毕287,笔244,避242,闭233,鼻217,逼215|bian:边533,便471,变439,遍236,编205,辩160,鞭146,辨135|biang:𰻝7|biao:表426,标267,镖146,彪126,飙82,婊76,骠52,镳51|bie:别496,憋126,瘪80,鳖68,蹩54,癿8|bin:宾280,滨250,彬220,斌180,鬓81,缤69,镔67,濒67|bing:并460,兵416,冰310,病303,柄156,饼124,禀117,秉97",
    "bo:波274,伯249,博213,薄194,脖182,拨174,播161,勃159|bu:不1160,部493,步397,布321,补223,怖173,捕162,卜140|ca:擦208,嚓92|cai:才557,菜249,彩244,采241,财231,材223,猜212,蔡162|can:参276,残231,惨227,餐219,灿152,惭108,蚕88,璨72|cang:藏264,苍216,仓150,舱128,沧121,伧31,鸧11|cao:草282,操232,肏210,艹195,曹94,嘈88,糙83,槽82|ce:测249,侧218,册137,策136,厕130,恻69|cei:𤭢36|cen:岑78,涔64,参7",
    "ceng:曾327,层277,蹭107,噌60,嶒13|cha:差318,查284,察283,茶236,插205,诧144,叉137,岔103|chai:拆171,柴145,钗94,差77,豺55,侪31,茝26,虿18|chan:产326,颤217,缠195,禅131,蝉108,搀99,铲97,婵91|chang:常480,长460,场420,唱340,厂192,尝186,昌163,畅147|chao:超364,朝343,潮192,吵181,嘲149,抄132,炒122,巢110|che:车430,彻206,扯188,撤177,澈115,掣70,砗22,坼21|chen:沉344,陈343,臣236,晨223,尘220,趁185,辰177,衬134|cheng:成604,城420,程321,称289,承269,诚224,盛219,乘188|chi:吃442,持330,迟220,赤208,痴192,池188,尺172,齿165",
    "chong:冲367,充282,重179,虫177,崇175,宠162,忡89,憧82|chou:抽244,仇222,臭184,丑169,愁167,筹138,瞅124,酬114|chu:出521,处460,楚346,除322,初292,触223,厨164,础153|chua:欻8|chuai:揣109,踹102,搋26,嘬6,啜6|chuan:传392,穿329,船265,川216,喘181,串158,钏49,椽37|chuang:床295,窗252,创243,疮77,闯71,怆67,幢17,噇11|chui:吹223,垂183,锤120,捶94,炊74,槌56,陲47,棰26|chun:春283,纯223,唇203,蠢146,淳95,醇82,椿48,鹑42|chuo:戳99,啜74,龊69,辍55,绰50,踔20,惙10,逴8",
    "ci:次520,词420,此400,刺278,辞187,慈166,赐159,磁109|cong:从585,匆207,聪192,丛161,葱104,琮53,淙52,囱51|cou:凑170,辏23,腠16|cu:粗202,促179,醋117,簇96,猝82,蹙79,蹴44,卒30|cuan:窜148,蹿83,篡68,撺42,攒24,汆21,爨19,镩10|cui:脆195,催163,翠160,崔152,摧125,粹120,悴95,璀71|cun:存299,村265,寸162,忖106,皴24,邨18,蹲6|cuo:错364,措174,挫115,搓110,撮78,磋77,蹉40,锉39|da:大860,打680,答357,达348,搭190,哒99,瘩92,嗒91|dai:带447,代378,待334,呆286,袋253,戴214,黛135,歹126",
    "dan:但796,单348,淡306,担289,弹268,蛋238,丹238,胆220|dang:当602,党234,荡228,挡223,档147,铛84,裆67,宕49|dao:到840,倒399,道395,刀345,导299,岛213,盗190,叨126|de:的1883,得420,地360,德346,嘚26,锝21,底8|dei:得783,嘚7|den:扽17|deng:等496,灯249,登224,瞪213,邓157,凳119,蹬103,噔80|di:地842,第541,弟377,底358,低331,帝330,敌309,抵205|dia:嗲33|dian:点634,电426,店268,殿228,典206,颠140,垫112,甸102",
    "diao:掉320,调311,屌167,雕160,吊148,钓105,刁102,叼83|die:爹197,蝶164,跌162,叠135,碟112,迭99,谍95,喋83|ding:定555,顶272,丁246,盯224,订147,叮144,鼎142,钉127|diu:丢215,铥7|dong:动578,东476,洞251,懂246,冬200,董192,冻138,栋131|dou:都860,斗315,抖217,豆175,逗148,兜128,陡123,窦93|du:度362,独293,毒261,读256,杜220,肚205,赌182,督173|duan:断351,段315,短265,端251,锻120,缎84,煅38,椴26|dui:对820,队420,堆208,兑92,怼33,碓26,祋7,𬭚6|dun:顿315,盾179,蹲148,敦119,沌101,遁99,吨95,钝89",
    "duo:多669,躲236,朵219,夺208,堕112,哆112,踱97,跺97|e:饿360,额340,呃310,恶300,俄161,愕135,鹅112,噩109|ei:欸30,诶7|en:嗯680,恩320,摁73,蒽19,奀6|eng:嗯855,鞥7|er:而692,儿563,二502,尔378,耳291,饵71,迩56,贰53|fa:发632,法559,罚168,乏157,伐140,阀85,筏69,砝42|fan:翻436,反419,饭321,烦266,凡258,犯237,范227,番226|fang:放804,房384,防281,方265,仿256,芳208,访189,妨130|fei:飞457,非415,费291,菲237,废196,妃167,肥166,啡154",
    "fen:分542,份301,纷255,奋243,愤216,粉198,氛168,吩152|feng:风511,封264,凤249,峰235,疯234,锋230,枫209,丰205|fiao:覅7|fo:佛297|fou:否292,缶24|fu:服460,付440,复400,父380,夫371,福370,副320,府289|ga:尬164,嘎117,伽95,噶63,旮52,咖44,尕43,尜21|gai:该431,改302,盖229,概229,丐130,钙52,溉46,赅35|gan:感539,干413,敢355,赶320,甘199,尴164,杆144,肝113|gang:刚454,港189,钢180,岗136,冈110,缸107,纲106,罡94",
    "gao:高542,告395,搞251,糕143,稿142,膏98,羔72,皋64|ge:个880,哥410,各366,格343,歌261,革210,隔205,阁179|gei:给569|gen:跟452,根371,亘67,艮54,哏29,茛28|geng:更468,耿139,哽101,耕100,羹76,庚73,梗71,赓51|gong:公501,工418,功379,攻335,宫287,共277,供214,恭186|gou:够353,狗244,构199,勾174,购168,沟158,钩116,苟105|gu:古380,故360,顾340,股280,姑273,骨255,孤233,谷222|gua:挂245,瓜175,刮136,寡134,卦113,呱82,褂74,剐60|guai:怪392,乖193,拐151,掴44,夬15",
    "guan:关465,管384,官351,观320,馆231,惯224,冠157,贯155|guang:光512,广273,逛150,咣75,犷57,胱39,桄16,洸12|gui:鬼324,贵279,规264,归243,跪183,柜166,诡152,瑰141|gun:滚220,棍152,衮82,鲧32,磙22,辊19,绲18|guo:过788,国577,果505,郭194,锅155,裹151,蝈59,聒48|ha:哈370,蛤76,铪15,虾6|hai:还820,孩419,海380,害347,骇140,嗨100,骸85,亥81|han:汉380,含340,寒330,喊320,汗260,韩244,涵144,翰142|hang:行556,航180,杭117,夯44,沆32,颃18,绗13,巷6|hao:好920,号420,毫283,豪221,浩210,耗169,昊133,郝120",
    "he:和980,何479,合398,喝342,呵317,河285,赫183,核168|hei:黑424,嘿258,嗨9,𬭶7|hen:很780,狠275,恨260,痕195,𬣳6|heng:哼239,横228,衡168,恒154,亨108,蘅55,珩54,姮39|hong:红423,轰206,洪201,虹162,宏161,鸿157,哄152,弘121|hou:后757,候501,厚233,吼198,侯194,猴153,喉149,逅64|hu:乎408,呼332,忽320,护313,胡295,虎277,湖260,糊231|hua:话620,花422,化380,华357,划275,画269,滑200,哗149|huai:坏271,怀144,淮120,槐106,徊94,踝64|huan:换387,缓291,还281,环252,幻236,唤191,欢165,患155",
    "huang:黄337,皇330,晃223,慌217,荒191,恍156,谎142,惶137|hui:会840,回460,挥295,灰219,慧207,辉204,恢204,毁197|hun:混264,婚254,魂250,昏217,浑208,荤66,馄50,诨40|huo:或848,活427,火410,伙306,获235,惑225,货202,祸170|ji:几560,机520,级460,及440,集420,记399,季390,击388|jia:家665,加428,价276,假273,架253,甲237,佳210,夹187|jian:见603,间578,剑407,件378,建322,键304,简302,渐302|jiang:将547,江342,讲305,降232,蒋192,奖184,僵167,姜157|jiao:叫476,教397,交372,脚347,角314,较282,娇218,焦191|jie:接465,解426,姐408,结404,界374,节304,杰259,街255",
    "jin:进552,今429,金424,紧400,近376,尽358,仅294,禁277|jing:经631,竟408,惊408,静382,精377,睛345,警287,京278|jiong:囧149,炯100,窘96,迥64,炅45,颎34,扃22,冏20|jiu:就960,九367,酒347,久303,旧286,救285,究244,舅153|ju:巨350,举340,居308,局294,具287,据280,句237,聚226|juan:卷284,娟154,倦131,捐107,眷102,绢91,鹃86,涓65|jue:觉527,绝379,决366,爵170,诀140,嚼109,掘106,角103|jun:均257,君248,军239,俊235,郡141,峻118,钧114,骏101|ka:卡280,咖155,喀104,咔87,咯37,胩13,佧6|kai:开654,凯209,慨151,铠106,楷74,恺70,揩61,锴51",
    "kan:看820,堪182,砍174,刊129,侃120,坎117,勘78,槛73|kang:抗244,康225,扛106,亢98,炕94,慷91,糠52,伉41|kao:靠300,考143,烤136,铐77,拷72,犒52,尻26,栲20|ke:可680,刻384,克354,客339,科275,课237,颗210,咳162|kei:剋22|ken:肯307,恳120,啃97,垦62,裉22,龈8|keng:坑141,吭112,铿66,硁12|kong:空447,恐300,控244,孔225,崆77,箜32,倥29,硿10|kou:口527,扣169,寇129,叩98,抠72,蔻56,芤15,筘14|ku:苦359,哭291,酷220,裤180,库180,枯143,骷123,窟105",
    "kua:夸173,跨150,垮103,胯75,挎73,侉33,姱10|kuai:快481,块296,筷115,会67,蒯50,哙45,侩39,脍38|kuan:宽209,款191,髋27|kuang:况333,狂293,矿155,旷121,眶115,框108,匡95,筐82|kui:亏186,愧172,溃140,盔128,魁123,窥112,奎103,葵83|kun:困228,昆148,坤133,捆108,鲲52,琨47,锟42,髡24|kuo:括193,扩165,阔156,廓89,蛞18,适6|la:啦615,拉177,辣160,垃130,腊120,喇114,蜡107,落76|lai:来840,莱199,赖181,籁76,睐65,癞63,濑55,徕42|lan:蓝287,烂197,懒182,拦178,篮166,岚150,兰139,栏136",
    "lang:狼269,浪256,郎212,朗197,廊151,螂83,琅82,啷69|lao:老621,劳232,牢184,姥130,捞111,唠97,佬89,烙87|le:了1450,乐354,勒197,叻29,饹15,泐13,鳓11,仂10|lei:雷315,类311,泪289,累233,勒197,嘞186,蕾160,磊124|leng:冷396,愣218,楞124,棱90,塄28,崚13,堎6|li:里789,力593,理487,李443,立424,离415,利399,梨351|lia:俩18|lian:连533,脸482,联306,练302,恋234,怜216,炼212,莲205|liang:两593,量406,亮340,良267,凉226,梁219,辆200,粮171|liao:聊420,料380,了220,疗168,辽132,廖113,撩99,寥98",
    "lie:列235,裂209,猎176,咧142,烈136,劣133,冽79,趔60|lin:林440,临262,琳200,淋152,邻141,麟135,凛128,拎114|ling:令379,灵370,领359,另324,凌262,玲202,零201,龄179|liu:流402,刘363,留354,六329,柳251,溜183,琉105,榴89|lo:咯37|long:龙448,隆192,笼167,拢133,胧125,珑118,咙114,聋96|lou:楼333,搂162,漏145,髅123,露120,陋116,喽110,娄78|lu:路430,露324,陆287,鲁230,录204,撸203,卢168,鹿139|luan:乱340,卵95,鸾80,峦66,挛64,銮52,孪52,栾51|lun:论349,伦218,轮217,仑125,沦105,抡82,纶64,囵42",
    "luo:落395,罗355,洛236,络178,裸148,逻126,骆123,萝116|lv:绿235,律227,率225,旅210,吕184,缕127,侣117,驴112|lve:略253,掠160,锊15,圙6,䂮6|ma:吗760,嘛460,妈420,马400,麻273,骂252,码202,玛188|mai:买298,卖254,埋192,脉190,麦183,迈160,霾61,劢22|man:满418,慢361,漫223,曼196,蛮174,瞒151,蔓117,馒87|mang:忙373,芒215,茫186,氓126,莽116,盲112,蟒89,邙44|mao:毛296,冒239,貌204,猫191,矛168,帽148,贸132,茂122|me:么76|mei:没840,每420,美400,妹311,眉270,梅261,媚176,魅157",
    "men:们397,门227,闷220,懑49,扪47,焖40,钔13,呇7|meng:梦332,猛280,蒙250,孟203,盟201,朦127,萌117,懵88|mi:密304,米303,迷285,秘274,弥169,蜜155,眯153,咪114|mian:面664,免249,勉169,绵162,眠154,棉128,缅85,冕79|miao:妙247,秒165,描163,苗151,庙146,渺129,瞄124,淼72|mie:灭320,蔑111,咩90,乜44,篾36|min:民373,敏217,抿100,悯97,闵92,珉74,泯72,闽68|ming:明520,名480,命380,鸣194,冥181,铭149,茗101,瞑65|miu:谬90,缪88|mo:摸340,默330,末310,模300,魔280,莫240,磨205,摩205",
    "mou:某265,谋220,眸143,缪88,牟86,哞41,鍪24,侔19|mu:目433,母341,木312,模274,慕213,幕213,姆192,穆154|na:那820,哪580,拿480,娜248,纳234,呐132,捺76,衲70|nai:奶340,耐300,奈260,乃160,鼐35,氖32,萘26,艿25|nan:难500,男440,南420,喃189,楠148,腩60,囡54,赧50|nang:囊136,囔96,馕32,攮25,曩22,齉14|nao:脑346,闹250,恼187,挠125,瑙58,孬55,呶47,淖38|ne:呢740,讷78,哪7|nei:内448,馁64,哪7|nen:嫩142,恁56,堧9",
    "neng:能760|ni:你1280,尼244,泥183,逆154,拟135,腻126,倪115,霓105|nian:年603,念315,黏78,拈74,捻71,碾68,撵67,蔫61|niang:娘324,酿102,嬢7|niao:鸟210,尿127,袅91,茑27,脲10,溺6|nie:捏160,聂120,孽107,涅91,蹑84,嗫64,啮43,臬37|nin:您308|ning:宁257,凝222,狞112,拧109,柠71,咛64,泞61,佞46|niu:牛256,扭208,纽127,妞124,钮80,拗75,忸47,狃19|nong:弄277,农222,浓198,哝77,侬59,脓58,秾21,𬪩6",
    "nou:耨23|nu:怒295,努220,奴194,弩116,驽42,孥24,傉17,胬13|nuan:暖200|nuo:诺220,挪131,懦95,喏72,糯59,娜35,傩35,搦31|nv:女597,钕17,恧16,衄14|nve:虐114,疟36|o:哦560,噢320,嚄9,喔7|ou:欧380,偶200,呕109,殴84,鸥75,藕63,区47,怄41|pa:怕403,爬212,帕155,啪155,趴147,扒105,琶72,耙56|pai:派310,排291,拍291,牌232,徘92,湃82,俳28,哌16",
    "pan:盘246,判220,叛169,盼151,潘146,攀129,畔103,蹒65|pang:旁325,胖210,庞184,彷100,乓71,螃67,滂46,逄28|pao:跑352,炮209,泡179,抛178,袍164,咆103,刨73,庖41|pei:陪243,配241,佩199,培170,赔144,裴111,沛104,呸98|pen:喷179,盆146,湓17|peng:碰234,朋164,鹏158,捧149,砰138,蓬130,篷125,彭119|pi:皮300,批225,屁202,疲175,匹169,劈164,披161,脾153|pian:片367,偏232,骗210,篇193,翩119,便49,骈39,蹁28|piao:飘258,漂235,票204,瞟105,嫖84,瓢74,缥72,剽55|pie:撇132,瞥123,苤17,氕8,𬭯6",
    "pin:品316,拼211,贫158,频151,聘127,嫔72,颦57,姘38|ping:平441,凭227,评206,瓶198,屏164,萍161,苹120,坪97|po:破337,婆260,迫211,颇186,坡157,魄156,泼133,泊125|pou:剖89,抔23,裒21,掊20|pu:普258,扑238,铺185,朴147,仆145,谱123,葡112,菩110|qi:起580,气480,期440,其420,奇384,七380,器300,骑279|qia:卡63,恰53,掐46,洽37,髂17,拤7,袷6,葜6|qian:前620,钱540,千400,潜198,牵189,倩178,浅175,签172|qiang:强432,枪285,墙253,抢225,腔141,呛98,跄97,蔷87|qiao:巧234,悄231,瞧211,敲197,桥189,乔185,俏134,翘120",
    "qie:且400,切373,窃132,怯127,妾116,茄91,惬82,趄59|qin:亲435,秦275,琴202,侵173,勤165,寝151,擒123,钦120|qing:请834,轻470,清454,青375,情276,庆214,晴196,倾193|qiong:穷192,琼134,穹91,茕38,邛35,筇33,蛩25,銎23|qiu:求350,球336,秋267,丘146,邱121,囚111,裘76,酋74|qu:去860,取323,区299,趣246,曲236,屈187,躯166,驱153|quan:全503,权285,拳241,圈230,劝194,泉183,犬124,券99|que:却527,确345,缺221,雀146,瘸81,鹊71,阙69,阕45|qun:群306,裙160,逡43,麇24,囷12|ran:然789,染186,燃182,冉119,髯71,苒55,蚺34,䎃6",
    "rang:让573,嚷151,壤89,攘87,瓤34,禳30,穰29,瀼11|rao:绕198,扰184,饶162,娆68,桡22,荛19|re:热328,惹185|ren:人880,任431,认411,忍301,仁210,刃161,韧96,壬53|reng:仍288,扔193|ri:日491,驲9|rong:容392,荣215,融190,蓉154,绒99,溶94,戎86,榕79|rou:肉274,柔162,揉149,蹂69,糅40,鞣27,𫐓6|ru:如652,入444,辱162,乳150,儒137,茹133,汝115,蠕79|rua:挼7",
    "ruan:软233,阮118,瓀8,堧8,朊6,媆6|rui:瑞203,锐179,蕊128,睿104,芮77,蚋31,蕤28,枘17|run:润175,闰55|ruo:若359,弱254,偌83,箬31,婼17,爇13,蒻11,鄀9|sa:撒193,洒169,飒82,仨63,萨61,卅36,靸20,挲17|sai:赛253,塞221,腮98,噻49,鳃27|san:三555,散295,伞117,叁64,馓20,毵15,糁6|sang:丧187,桑182,嗓149,搡59,颡21,磉10|sao:扫216,骚153,嫂151,搔84,臊64,瘙32,缫23,埽20|se:色495,瑟159,涩145,塞36,啬33,穑31,铯18,璱13",
    "sen:森235|seng:僧161|sha:啥384,傻236,杀177,刹177,莎175,煞151,纱145,沙126|shai:晒576,筛356,色38,酾9|shan:山450,删402,闪313,善254,扇162,衫156,珊145,擅124|shang:上860,伤383,商305,尚256,赏206,晌135,裳123,殇60|shao:少490,烧232,稍224,绍212,哨133,邵117,勺99,梢96|she:设420,社400,舍320,射300,蛇202,舌180,涉158,摄158|shei:谁396|shen:神712,深710,身319,甚318,什298,伸273,沈225,审176",
    "sheng:生686,声616,圣283,胜282,升254,省231,剩223,盛219|shi:是1380,实545,十541,时540,事480,师455,使437,屎431|shou:手580,收480,受440,首400,守296,熟274,兽256,授189|shu:书398,数386,术319,树297,属278,熟274,叔254,束245|shua:刷160,耍151,唰91|shuai:帅222,摔177,甩171,衰131,率84,蟀59|shuan:栓78,拴76,涮66,闩48,腨7|shuang:双389,爽186,霜165,孀44,鹴15,骦14,礵8,漴6|shui:水540,谁500,睡440,税144,帨12,说6|shun:顺293,瞬230,吮71,舜69,楯19",
    "shuo:说860,烁140,硕123,朔95,铄43,槊43,搠32,妁31|si:四460,似413,斯401,思400,死380,司350,丝333,私222|song:送336,松292,宋238,耸154,𪨊100,诵100,怂100,颂99|sou:搜167,艘161,嗽111,嗖97,叟76,飕74,擞65,馊52|su:速380,诉360,苏340,素240,宿211,俗189,肃185,塑133|suan:算421,酸180,蒜87,狻42|sui:虽415,随389,岁293,碎226,遂138,隋107,髓95,祟90|sun:孙285,损202,笋70,隼61,荪44,狲39,飧26,榫26|suo:所608,索261,缩196,锁189,梭114,琐101,嗍74,唆68|ta:他1120,她880,它560,塔210,踏192,拓145,塌135,榻90",
    "tai:太492,台337,态298,抬267,泰192,胎138,汰87,苔71|tan:谈310,叹285,弹268,探244,坦199,贪162,坛154,摊149|tang:躺226,汤185,糖144,趟139,烫125,堂125,唐123,膛121|tao:套298,逃277,讨247,桃175,涛174,掏172,陶168,滔121|te:特427,忑90,慝17,铽15,忒6|tei:忒77|teng:疼224,腾168,藤144,滕75,誊39,螣15,縢11,䲢10|ti:提391,题384,体357,替225,踢180,梯175,蹄122,惕108|tian:天768,田264,甜200,添151,填132,舔107,恬91,腆74|tiao:条377,调311,跳309,挑235,眺83,迢75,窕62,佻51",
    "tie:铁307,贴206,帖113,餮49,萜12|ting:听533,停344,厅251,挺243,庭223,廷188,婷184,亭152|tong:同546,通411,痛333,统303,童215,铜153,筒138,桶133|tou:头679,投273,偷269,透262,骰66,钭6|tu:图460,土360,突340,徒229,吐223,途201,涂175,屠153|tuan:团341,湍57,抟33,彖22,疃20,猯8,煓6|tui:推302,退301,腿246,颓105,褪85,忒76,蜕63,煺16|tun:吞186,屯96,臀95,豚56,囤54,饨51,暾24,鲀18|tuo:拖295,脱273,托242,妥149,拓145,陀112,驼108,唾101|wa:哇382,瓦176,娃175,挖155,袜94,蛙90,娲78,洼77",
    "wai:外516,歪157,崴60|wan:完540,晚500,万480,玩460,弯188,碗180,湾175,婉157|wang:网480,往460,望440,王430,忘400,亡248,汪168,妄140|wei:为780,微398,位380,未351,围333,威303,卫303,味300|wen:问566,文462,温291,闻278,稳220,吻198,纹161,雯140|weng:翁133,嗡122,瓮67,蓊27,蕹14,鹟13,𬭩10,滃9|wo:我1360,握264,窝170,卧169,沃133,喔111,倭105,涡101|wu:无645,物416,五409,武387,务320,屋279,舞273,吴268|xi:西460,喜440,洗420,系380,息367,戏350,细326,希325|xia:下780,夏257,吓257,侠183,霞179,瞎147,狭124,暇117",
    "xian:现560,先540,线420,显351,险276,仙274,咸260,鲜243|xiang:想740,向542,相499,像485,象392,响344,香315,降231|xiao:小780,笑360,消356,校327,晓276,萧264,效245,销197|xie:写520,些500,谢460,血378,邪208,协195,鞋180,斜175|xin:新516,心453,信450,欣238,辛206,馨148,薪118,歆101|xing:行556,性426,星381,形366,兴366,醒307,幸297,型247|xiong:兄331,胸256,雄253,凶211,熊192,汹125,匈105,芎26|xiu:修337,秀270,休262,宿211,羞196,袖178,绣122,嗅106|xu:许425,续321,需311,须279,虚263,徐248,绪209,序176|xuan:选302,玄236,宣224,旋208,轩202,悬165,喧121,璇113",
    "xue:学542,血378,雪361,穴170,薛144,削138,靴92,谑67|xun:寻261,训242,迅228,巡161,讯160,询159,逊135,循130|ya:呀336,亚303,压286,雅276,牙252,丫211,吖201,讶200|yan:眼440,言420,演380,严360,烟340,验248,研240,燕236|yang:样520,阳380,养360,杨329,扬275,洋250,仰201,央195|yao:要880,摇332,药270,妖245,腰233,咬223,遥213,耀192|ye:也1150,业378,夜369,爷330,叶327,野274,液172,耶170|yi:一960,意615,以540,已460,衣383,亿364,易339,依336|yin:因524,音400,引300,隐295,银279,阴277,印260,吟196|ying:应475,影396,英331,营271,迎245,硬242,鹰202,赢183",
    "yo:哟143,育9,唷7|yong:用584,永279,拥251,勇242,涌211,佣153,庸138,泳114|you:有1180,又540,由436,友368,游310,右298,优245,犹235|yu:于540,与500,语460,雨420,鱼400,玉344,余289,遇281|yuan:原480,远460,元450,员400,院380,愿322,园242,源235|yue:月540,越480,约420,跃206,岳188,悦183,乐156,曰153|yun:云440,运420,晕220,允171,韵147,芸142,孕128,蕴118|za:咋170,砸134,杂109,咂68,匝55,扎35,臜21,拶6|zai:在1240,再520,载186,灾160,宰141,栽118,哉101,仔98|zan:咱259,赞209,暂202,攒90,簪69,瓒59,錾26,糌25",
    "zang:脏185,葬140,藏77,赃74,臧64,奘51,牂16,驵13|zao:早406,造306,遭208,糟173,澡141,躁139,燥114,凿90|ze:则400,责320,择300,泽212,啧110,仄44,笮26,帻23|zei:贼202,鲗10|zen:怎538,谮22|zeng:增228,赠110,憎92,曾51,锃49,缯45,甑30,罾17|zha:扎220,炸212,眨169,诈121,乍106,喳99,渣91,栅82|zhai:摘147,宅137,寨132,债128,窄117,斋105,翟79,择17|zhan:站386,战376,展317,占235,斩172,沾147,蘸129,绽128|zhang:张480,长450,章360,掌304,丈232,帐196,仗171,障149",
    "zhao:找445,照340,招321,赵304,召187,罩182,着169,爪154|zhe:这960,着520,者456,折236,哲187,遮155,浙102,辙84|zhei:这1081|zhen:真594,阵367,震263,镇241,珍212,针192,振184,朕139|zheng:正569,整375,政329,争316,证292,征221,郑215,睁213|zhi:只620,知540,直480,至440,之420,指380,值375,制368|zhong:中820,种548,重487,终377,众357,钟288,忠210,仲160|zhou:周383,州270,皱213,洲196,咒177,宙144,舟139,骤128|zhu:住480,主460,注400,助360,祝340,著260,朱253,珠243|zhua:抓160,爪155,髽10,挝6",
    "zhuai:拽130,跩7|zhuan:转422,专269,赚164,传145,砖124,撰86,篆57,馔36|zhuang:装340,状267,庄241,撞230,壮206,妆139,桩110,幢104|zhui:追303,坠144,缀89,锥84,惴75,赘74,椎68,骓35|zhun:准359,谆54,肫21,窀14,衠10,𬘯6,屯6|zhuo:桌266,卓182,着169,捉166,琢120,灼115,拙102,浊95|zi:字520,子500,自480,资306,紫261,姿190,滋174,吱131|zong:总422,宗261,纵206,踪202,综113,棕86,鬃55,粽53|zou:走574,奏172,揍106,邹96,诹25,驺23,陬19,鄹14|zu:组342,足338,族285,祖228,阻213,租170,卒124,诅104",
    "zuan:钻189,攥88,纂50,缵24,躜15,赚6|zui:最543,嘴351,罪252,醉211,蕞19,觜6,槜6,咀6|zun:尊240,遵134,樽48,鳟27,撙17,噂7,𨱔6,嶟6|zuo:做590,作532,坐401,左310,座276,昨232,佐134,琢120",
]


def _build_single_char_table():
    out = {}
    for chunk in PACKED_MODERN_8105_SINGLE_CHARS:
        for group in chunk.split("|"):
            if ":" not in group:
                continue
            py, rest = group.split(":", 1)
            cmap = {}
            min_wt = 10**9
            for item in rest.split(","):
                if len(item) < 2:
                    continue
                ch = item[0]
                wt = int(item[1:]) * 100
                cmap[ch] = wt
                if wt < min_wt:
                    min_wt = wt
            if cmap:
                out[py] = (cmap, max(450, min_wt - 200))
    return out


MODERN_SINGLE_CHAR_TABLE = _build_single_char_table()

CORE_MANDARIN_WEIGHTS = {
    ("chi'le", "吃了"): 158000,
    ("mai'le", "买了"): 145000,
    ("qu'le", "去了"): 145000,
    ("lai'le", "来了"): 152000,
    ("hao'le", "好了"): 156000,
    ("suan'le", "算了"): 146000,
    ("hao'kan", "好看"): 156000,
    ("hen'kuai", "很快"): 152000,
    ("ce'shi", "测试"): 162000,
    ("yi'yi", "意义"): 156000,
    ("she'ji", "设计"): 158000,
    ("pian'yi", "便宜"): 156000,
    ("bian'yi", "编译"): 142000,
    ("bian'yi", "变异"): 140000,
    ("shang'dong", "上冻"): 54000,
    ("lao'shi", "老师"): 176000,
    ("li'shi", "历史"): 162000,
    ("lin'shi", "临时"): 142000,
    ("yuan'lai", "原来"): 172000,
    ("wo'jue'de", "我觉得"): 178000,
    ("hao'yong", "好用"): 160000,
    ("hao'yong'duo'le", "好用多了"): 172000,
    ("jia'shang", "加上"): 148000,
    ("wo'zai'yong", "我在用"): 162000,
    ("xie'dai'ma", "写代码"): 154000,
    ("zen'me'ban", "怎么办"): 172000,
    ("xian'cheng", "线程"): 132000,
    ("xian'cheng", "现成"): 138000,
    ("yu'liao", "语料"): 128000,
    ("yu'liao", "预料"): 136000,
    ("yin'li", "引理"): 124000,
    ("yin'li", "引力"): 134000,
    ("shang'jie", "上界"): 124000,
    ("shang'jie", "上街"): 130000,
    ("shou'lian", "收敛"): 132000,
    ("shou'lian", "手链"): 128000,
    ("ke'yi", "可以"): 190000,
    ("mei'you", "没有"): 190000,
    ("bu'shi", "不是"): 192000,
    ("shen'me", "什么"): 190000,
    ("wo'men", "我们"): 188000,
    ("zhi'dao", "知道"): 188000,
    ("xian'zai", "现在"): 186000,
    ("zen'me", "怎么"): 186000,
    ("zhe'ge", "这个"): 186000,
    ("jin'tian", "今天"): 182000,
    ("wei'shen'me", "为什么"): 180000,
    ("shi'hou", "时候"): 178000,
    ("yi'jing", "已经"): 178000,
    ("jue'de", "觉得"): 178000,
    ("bu'zhi'dao", "不知道"): 176000,
    ("ni'hao", "你好"): 175000,
    ("le'ke", "乐刻"): 68000,
    ("le'ke'yun'dong", "乐刻运动"): 72000,
    ("le'ke'jian'shen", "乐刻健身"): 70000,
    ("le'ke'ci'ka", "乐刻次卡"): 66000,
    ("ci'ka", "次卡"): 64000,
    ("yue'ka", "月卡"): 74000,
    ("nian'ka", "年卡"): 68000,
    ("ji'ka", "季卡"): 58000,
    ("zhou'ka", "周卡"): 54000,
}

BRAND_EXEMPT = {
    ("qing'yan", "轻言"),
    ("qing'yan'shu'ru'fa", "轻言输入法"),
    ("le'ke", "乐刻"),
    ("le'ke'yun'dong", "乐刻运动"),
    ("le'ke'jian'shen", "乐刻健身"),
    ("le'ke'ci'ka", "乐刻次卡"),
}
ARCHAIC_DEMOTE = {
    ("chi'le", "敕勒"): 1800,
    ("ce'shi", "侧室"): 1600,
    ("ce'shi", "策士"): 4200,
    ("yi'yi", "熠熠"): 2200,
    ("she'ji", "社稷"): 3400,
    ("shang'dong", "上东"): 3200,
    ("bian'yi", "便宜"): 900,
    ("lao'shi", "老实"): 36000,
    ("chong", "种"): 600,
    ("dai", "大"): 950,
    ("di", "的"): 1800,
    ("di", "睇"): 900,
    ("dun", "不"): 450,
    ("gu", "家"): 550,
    ("hu", "和"): 600,
    ("huo", "和"): 850,
    ("ma", "么"): 600,
    ("mao", "冇"): 900,
    ("mie", "乜"): 900,
    ("mo", "没"): 1200,
    ("nei", "那"): 1600,
    ("qu", "佢"): 900,
    ("shen'me", "甚么"): 3200,
    ("shui", "说"): 750,
    ("shuo", "数"): 700,
    ("xi", "係"): 900,
    ("xian", "咁"): 500,
    ("xian", "见"): 650,
    ("yue", "说"): 650,
    ("zhi", "识"): 650,
}

RARE_CLASSICAL_CHARS = set(
    "敕熠稷嫡庶妾婢妃嫔朕陛薨诰祠祀祭祷禅衲僧道妖魔鬼怪仙侠剑诀斩煞噬魂魄尸棺墓冢祠庙殿阁亭轩廊榭舫斋庵寺观阙宫阙卿相侯伯子男爵禄俸赋税徭役兵戈甲胄旌旗鼓角烽燧城池关隘塞漠胡虏夷狄蛮戎羌羯氐鲜卑契丹女真蒙古满洲"
)


def _apply_rare_char_penalty(wd: str, wt: int) -> int:
    if len(wd) >= 2:
        rare_cnt = sum(1 for ch in wd if ch in RARE_CLASSICAL_CHARS)
        if rare_cnt >= 2:
            return min(wt, 2600)
        if rare_cnt == 1 and wt < 45000:
            return max(900, wt // 4)
    return wt


def calibrate_cn_weight(py: str, wd: str, wt: int) -> int | None:
    syls = [s for s in py.split("'") if s]
    if len(wd) >= 2 and len(syls) != len(wd):
        return None
    key = (py, wd)
    if key in ARCHAIC_DEMOTE:
        return ARCHAIC_DEMOTE[key]
    if len(wd) == 1 and "'" not in py and py in MODERN_SINGLE_CHAR_TABLE:
        cmap, tail_cap = MODERN_SINGLE_CHAR_TABLE[py]
        if wd in cmap:
            return cmap[wd]
        return min(wt, tail_cap)
    if key in CORE_MANDARIN_WEIGHTS:
        base_natural = 0 if (wt >= 52000 and wt % 500 == 0) else wt
        return max(base_natural, CORE_MANDARIN_WEIGHTS[key])
    if key in BRAND_EXEMPT:
        return wt
    if len(wd) >= 2 and wt >= 52000 and wt % 500 == 0:
        return 16000 + (wt - 52000) // 10
    return _apply_rare_char_penalty(wd, wt)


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
    ("乐刻", "次卡", 52000), ("乐刻", "运动", 50000), ("乐刻", "健身", 50000), ("乐刻", "月卡", 48000),
    ("乐刻", "季卡", 46000), ("乐刻", "年卡", 46000), ("乐刻", "团课", 46000), ("购买", "次卡", 44000),
    ("健身", "次卡", 46000), ("游泳", "次卡", 44000), ("团购", "次卡", 44000), ("核销", "次卡", 42000),
    ("我们", "一起", 38000), ("我们", "可以", 40000), ("你们", "好", 36000), ("大家", "好", 42000),
    ("不好", "意思", 46000), ("没", "关系", 46000), ("不用", "谢", 44000), ("辛", "苦了", 44000),
    ("早点", "休息", 44000), ("注意", "安全", 44000), ("一路", "顺风", 42000), ("生日", "快乐", 46000),
    ("新年", "快乐", 46000), ("周末", "愉快", 42000), ("工作", "顺利", 42000), ("身体", "健康", 42000),
]


def _common_prefix_len(a: bytes, b: bytes) -> int:
    limit = min(len(a), len(b), 31)
    i = 0
    while i < limit and a[i] == b[i]:
        i += 1
    return i


def encode_cn_blocks(sorted_records: list[tuple[bytes, int, bytes, int]]) -> tuple[bytes, bytes, int]:
    """
    sorted_records: list of `(compact_bytes, break_mask, word_utf8_bytes, q_weight_u16)`
    sorted by `(compact_bytes ASC, -q_weight_u16 ASC, word_utf8_bytes ASC)`.
    Returns `(block_dir_bytes, blocks_data_bytes, block_count)` where `block_dir` stores relative
    offsets from `cnBlocksDataOffset`.
    """
    dir_offsets = []
    data_buf = bytearray()
    n = len(sorted_records)
    for start in range(0, n, BLOCK_SIZE):
        dir_offsets.append(len(data_buf))
        chunk = sorted_records[start : start + BLOCK_SIZE]
        prev_key = b""
        prev_mask = -1
        for idx, (c_bytes, mask, w_bytes, q_wt) in enumerate(chunk):
            w_len = len(w_bytes)
            if idx > 0 and c_bytes == prev_key and w_len <= 63:
                if mask == prev_mask:
                    data_buf.append(0xC0 | w_len)
                    data_buf += w_bytes
                    data_buf += struct.pack("<H", q_wt)
                else:
                    data_buf.append(0x80 | w_len)
                    data_buf += encode_uleb128(mask)
                    data_buf += w_bytes
                    data_buf += struct.pack("<H", q_wt)
                    prev_mask = mask
            else:
                shared = 0 if idx == 0 else _common_prefix_len(prev_key, c_bytes)
                suffix = c_bytes[shared:]
                data_buf.append(shared)  # bit 7 == 0 (0..31)
                data_buf.append(len(suffix))
                data_buf += suffix
                data_buf += encode_uleb128(mask)
                data_buf.append(w_len)
                data_buf += w_bytes
                data_buf += struct.pack("<H", q_wt)
                prev_key = c_bytes
                prev_mask = mask

    dir_buf = bytearray()
    for off in dir_offsets:
        dir_buf += struct.pack("<I", off)
    return bytes(dir_buf), bytes(data_buf), len(dir_offsets)


def encode_jp_blocks(sorted_jp: list[tuple[bytes, bytes, int]]) -> tuple[bytes, bytes, int]:
    """
    sorted_jp: list of `(jp_bytes, word_utf8_bytes, q_weight_u16)`
    sorted by `(jp_bytes ASC, -q_weight_u16 ASC)`.
    """
    dir_offsets = []
    data_buf = bytearray()
    n = len(sorted_jp)
    for start in range(0, n, BLOCK_SIZE):
        dir_offsets.append(len(data_buf))
        chunk = sorted_jp[start : start + BLOCK_SIZE]
        prev_key = b""
        for idx, (jp_bytes, w_bytes, q_wt) in enumerate(chunk):
            w_len = len(w_bytes)
            if idx > 0 and jp_bytes == prev_key and w_len <= 63:
                data_buf.append(0x80 | w_len)
                data_buf += w_bytes
                data_buf += struct.pack("<H", q_wt)
            else:
                shared = 0 if idx == 0 else _common_prefix_len(prev_key, jp_bytes)
                suffix = jp_bytes[shared:]
                data_buf.append(shared)
                data_buf.append(len(suffix))
                data_buf += suffix
                data_buf.append(w_len)
                data_buf += w_bytes
                data_buf += struct.pack("<H", q_wt)
                prev_key = jp_bytes

    dir_buf = bytearray()
    for off in dir_offsets:
        dir_buf += struct.pack("<I", off)
    return bytes(dir_buf), bytes(data_buf), len(dir_offsets)


def build():
    bigram_map: dict[int, int] = {}
    for w1, w2, bonus in STATIC_BIGRAMS:
        h = compute_pair_hash64(w1, w2)
        bigram_map[h] = max(bigram_map.get(h, 0), bonus)

    merged_cn: dict[tuple[str, str], int] = {}
    two_char_freq: dict[str, int] = {}
    one_char_freq: dict[str, int] = {}

    cn_tsv = ASSETS / "cn_lexicon.tsv"
    with cn_tsv.open("r", encoding="utf-8") as f:
        for line in f:
            if not line or line[0] == "#":
                continue
            parts = line.rstrip("\n").split("\t")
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
    for py, (cmap, _) in MODERN_SINGLE_CHAR_TABLE.items():
        for ch, swt in cmap.items():
            if (py, ch) not in ARCHAIC_DEMOTE and swt > merged_cn.get((py, ch), -1):
                merged_cn[(py, ch)] = swt

    # Prepare full CN list, hot CN startup stream, and Jianpin groups
    full_cn_records = []
    hot_singles = []
    hot_multis = []
    jp_buckets: dict[bytes, list[tuple[int, bytes]]] = {}

    for (py, wd), wt in sorted(merged_cn.items(), key=lambda kv: (-kv[1], kv[0][0])):
        wd_b = wd.encode("utf-8")
        if not (1 <= len(wd_b) <= 63):
            continue
        parsed = compute_compact_and_mask(py)
        if parsed is None:
            continue
        c_bytes, mask, jp_bytes = parsed
        q_wt = min(65535, max(1, (wt + 2) // 4))
        full_cn_records.append((c_bytes, mask, wd_b, q_wt))

        py_b = py.encode("ascii")
        wlen = len(wd)
        if wlen == 1:
            hot_singles.append((py_b, wd_b, wt))
            if wt >= 350:
                one_char_freq[wd] = max(one_char_freq.get(wd, 0), wt)
        else:
            if len(hot_multis) < HOT_CN_MULTI_CAP:
                hot_multis.append((py_b, wd_b, wt))
            if wlen == 2 and wt >= 1800:
                two_char_freq[wd] = max(two_char_freq.get(wd, 0), wt)
            if 2 <= len(jp_bytes) <= 8 and wt >= 2250:
                b_list = jp_buckets.setdefault(jp_bytes, [])
                if len(b_list) < MAX_JP_PER_KEY:
                    b_list.append((q_wt, wd_b))

    # Load empirical spoken Mandarin bigrams
    mined_tsv = ASSETS / "mined_bigrams.tsv"
    if mined_tsv.exists():
        with mined_tsv.open("r", encoding="utf-8") as f:
            for line in f:
                parts = line.rstrip("\n").split("\t")
                if len(parts) >= 3:
                    w1, w2 = parts[0].strip(), parts[1].strip()
                    try:
                        b_sc = int(parts[2].strip())
                    except ValueError:
                        continue
                    if w1 and w2:
                        h = compute_pair_hash64(w1, w2)
                        if b_sc > bigram_map.get(h, 0):
                            bigram_map[h] = min(65535, b_sc)

    # Mine structural 3..5-char compound transitions from high-confidence modern phrases
    for (py, wd), wt in merged_cn.items():
        n_w = len(wd)
        if n_w == 3 and wt >= 2600:
            for split_k in (1, 2):
                left, right = wd[:split_k], wd[split_k:]
                l_ok = (left in one_char_freq) if split_k == 1 else (left in two_char_freq)
                r_ok = (right in one_char_freq) if (3 - split_k) == 1 else (right in two_char_freq)
                if l_ok and r_ok:
                    h = compute_pair_hash64(left, right)
                    bonus = min(34000, 10500 + wt // 3)
                    if bonus > bigram_map.get(h, 0):
                        bigram_map[h] = bonus
        elif n_w == 4 and wt >= 1800:
            left, right = wd[:2], wd[2:]
            if left in two_char_freq and right in two_char_freq:
                h = compute_pair_hash64(left, right)
                bonus = min(38000, 12000 + wt)
                if bonus > bigram_map.get(h, 0):
                    bigram_map[h] = bonus

    # Cap bigrams to top MAX_BIGRAM_CAP by bonus score, then sort ascending by signed hash64
    if len(bigram_map) > MAX_BIGRAM_CAP:
        top_bg = sorted(bigram_map.items(), key=lambda kv: -kv[1])[:MAX_BIGRAM_CAP]
        sorted_bigrams = sorted(top_bg, key=lambda kv: kv[0])
    else:
        sorted_bigrams = sorted(bigram_map.items(), key=lambda kv: kv[0])

    bigram_buf = bytearray()
    for h64, bonus in sorted_bigrams:
        bigram_buf += struct.pack("<qH", h64, min(65535, max(1, bonus)))

    # Sort full CN index by (compact_bytes ASC, -q_wt ASC, word_utf8 ASC)
    full_cn_records.sort(key=lambda r: (r[0], -r[3], r[2]))
    cn_dir_bytes, cn_data_bytes, cn_block_count = encode_cn_blocks(full_cn_records)

    # Flatten & sort Jianpin index by (jp_bytes ASC, -q_wt ASC)
    flat_jp = []
    for jp_b in sorted(jp_buckets.keys()):
        items = jp_buckets[jp_b]
        seen_w = set()
        for q_wt, wd_b in items:
            if wd_b not in seen_w:
                seen_w.add(wd_b)
                flat_jp.append((jp_b, wd_b, q_wt))
    jp_dir_bytes, jp_data_bytes, jp_block_count = encode_jp_blocks(flat_jp)

    # Pack hot CN startup stream (singles + top 46,000 phrases)
    hot_cn_entries = hot_singles + hot_multis
    hot_cn_buf = bytearray()
    for py_b, wd_b, wt in hot_cn_entries:
        hot_cn_buf += struct.pack("<B", len(py_b)) + py_b + struct.pack("<B", len(wd_b)) + wd_b + struct.pack("<i", wt)

    # Pack EN startup stream
    en_entries = []
    en_tsv = ASSETS / "en_lexicon.tsv"
    with en_tsv.open("r", encoding="utf-8") as f:
        for line in f:
            if not line or line[0] == "#":
                continue
            parts = line.rstrip("\n").split("\t")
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

    en_buf = bytearray()
    for lk_b, wd_b, wt in en_entries:
        en_buf += struct.pack("<B", len(lk_b)) + lk_b + struct.pack("<B", len(wd_b)) + wd_b + struct.pack("<i", wt)

    # Align major sections to 4-byte boundaries
    def pad4(buf: bytearray):
        rem = len(buf) % 4
        if rem:
            buf += b"\x00" * (4 - rem)

    body = bytearray()
    header_size = 64

    bigram_off = header_size + len(body)
    body += bigram_buf
    pad4(body)

    cn_dir_off = header_size + len(body)
    body += cn_dir_bytes
    cn_data_off = header_size + len(body)
    body += cn_data_bytes
    pad4(body)

    jp_dir_off = header_size + len(body)
    body += jp_dir_bytes
    jp_data_off = header_size + len(body)
    body += jp_data_bytes
    pad4(body)

    hot_cn_off = header_size + len(body)
    body += hot_cn_buf
    pad4(body)

    en_off = header_size + len(body)
    body += en_buf

    header = struct.pack(
        "<IIIIIIIIIIIIIIII",
        0x32425443,             # [0..3]   "CTB2"
        3,                      # [4..7]   version = 3
        len(sorted_bigrams),    # [8..11]  bigramCount
        bigram_off,             # [12..15] bigramOffset
        len(full_cn_records),   # [16..19] totalCnCount (read by CI release sync!)
        hot_cn_off,             # [20..23] hotCnStreamOffset
        len(en_entries),        # [24..27] enCount
        en_off,                 # [28..31] enStreamOffset
        len(hot_cn_entries),    # [32..35] hotCnCount
        cn_block_count,         # [36..39] cnBlockCount
        cn_dir_off,             # [40..43] cnBlockDirOffset
        cn_data_off,            # [44..47] cnBlocksDataOffset
        len(flat_jp),           # [48..51] jpEntryCount
        jp_block_count,         # [52..55] jpBlockCount
        jp_dir_off,             # [56..59] jpBlockDirOffset
        jp_data_off,            # [60..63] jpBlocksDataOffset
    )

    OUT_BIN.write_bytes(header + body)
    print(
        f"Built {OUT_BIN.name} (v3 off-heap block-indexed): {OUT_BIN.stat().st_size:,} bytes "
        f"({OUT_BIN.stat().st_size / (1024 * 1024):.2f} MB) | "
        f"TotalCN={len(full_cn_records):,} ({cn_block_count:,} blocks, {(len(cn_dir_bytes)+len(cn_data_bytes))/(1024*1024):.2f} MB) | "
        f"Jianpin={len(flat_jp):,} ({(len(jp_dir_bytes)+len(jp_data_bytes))/(1024*1024):.2f} MB) | "
        f"Bigrams={len(sorted_bigrams):,} ({len(bigram_buf)/(1024*1024):.2f} MB) | "
        f"HotCN={len(hot_cn_entries):,} | EN={len(en_entries):,}"
    )


if __name__ == "__main__":
    build()

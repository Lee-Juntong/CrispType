// SPDX-License-Identifier: LicenseRef-MITNC-1.1
// Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.

package io.github.leejuntong.crisptype

import kotlin.math.max

/**
 * CrispType (轻言) v2.2.0 — Mainstream Conversational Mandarin Frequency Calibration.
 *
 * Ensures 2-letter and 3-letter Jianpin (`dz -> 打字/地址/电子/导致`, `zj -> 自己/最近/直接`,
 * `ds -> 但是/都是/多少`, `sj -> 时间/手机/数据`, `hh -> 哈哈/好好`, `sh -> 时候/生活/社会`, etc.)
 * align with everyday Chinese typing intuition instead of flat synthetic buzzword weights.
 */
internal object MandarinLexiconCalibration {

    val BRAND_EXEMPT_KEYS: Set<Pair<String, String>> = setOf(
        "qing'yan" to "轻言",
        "qing'yan'shu'ru'fa" to "轻言输入法"
    )

    val ARCHAIC_DEMOTE_WEIGHTS: Map<Pair<String, String>, Int> = mapOf(
        ("shen'me" to "甚么") to 3_200
    )

    val CORE_MANDARIN_PHRASE_WEIGHTS: Map<Pair<String, String>, Int> = mapOf(
        ("wo'men" to "我们") to 96000,
        ("ni'men" to "你们") to 82000,
        ("ta'men" to "他们") to 84000,
        ("zi'ji" to "自己") to 92000,
        ("da'jia" to "大家") to 86000,
        ("zan'men" to "咱们") to 62000,
        ("shen'me" to "什么") to 95000,
        ("zen'me" to "怎么") to 93000,
        ("zhe'me" to "这么") to 68000,
        ("na'me" to "那么") to 64000,
        ("zhe'ge" to "这个") to 92000,
        ("na'ge" to "那个") to 84000,
        ("zhe'li" to "这里") to 72000,
        ("na'li" to "那里") to 64000,
        ("zhe'yang" to "这样") to 78000,
        ("na'yang" to "那样") to 56000,
        ("zen'yang" to "怎样") to 54000,
        ("ke'yi" to "可以") to 96000,
        ("mei'you" to "没有") to 95000,
        ("zhi'dao" to "知道") to 88000,
        ("jue'de" to "觉得") to 86000,
        ("xian'zai" to "现在") to 90000,
        ("shi'hou" to "时候") to 90000,
        ("yi'jing" to "已经") to 84000,
        ("hai'shi" to "还是") to 85000,
        ("jiu'shi" to "就是") to 86000,
        ("bu'shi" to "不是") to 85000,
        ("dou'shi" to "都是") to 76000,
        ("dan'shi" to "但是") to 88000,
        ("yin'wei" to "因为") to 84000,
        ("suo'yi" to "所以") to 82000,
        ("ru'guo" to "如果") to 85000,
        ("sui'ran" to "虽然") to 76000,
        ("bu'guo" to "不过") to 74000,
        ("er'qie" to "而且") to 72000,
        ("huo'zhe" to "或者") to 70000,
        ("ran'hou" to "然后") to 78000,
        ("ling'wai" to "另外") to 72000,
        ("qi'shi" to "其实") to 78000,
        ("ke'neng" to "可能") to 78000,
        ("ying'gai" to "应该") to 76000,
        ("xu'yao" to "需要") to 84000,
        ("xi'wang" to "希望") to 74000,
        ("xi'huan" to "喜欢") to 78000,
        ("gan'jue" to "感觉") to 76000,
        ("wen'ti" to "问题") to 84000,
        ("yi'ge" to "一个") to 88000,
        ("yi'xia" to "一下") to 78000,
        ("yi'qi" to "一起") to 76000,
        ("yi'zhi" to "一直") to 72000,
        ("yi'ban" to "一般") to 66000,
        ("yi'yang" to "一样") to 72000,
        ("yi'hou" to "以后") to 68000,
        ("yi'qian" to "以前") to 64000,
        ("zhi'qian" to "之前") to 72000,
        ("zhi'hou" to "之后") to 72000,
        ("zhi'jie" to "直接") to 78000,
        ("zhi'jian" to "之间") to 64000,
        ("zui'jin" to "最近") to 82000,
        ("zui'hou" to "最后") to 70000,
        ("zong'jie" to "总结") to 62000,
        ("zai'jia" to "在家") to 58000,
        ("zeng'jia" to "增加") to 56000,
        ("zong'he" to "综合") to 56000,
        ("zhang'hao" to "账号") to 58000,
        ("da'zi" to "打字") to 74000,
        ("di'zhi" to "地址") to 71000,
        ("dian'zi" to "电子") to 66000,
        ("dao'zhi" to "导致") to 64000,
        ("dian'zan" to "点赞") to 58000,
        ("dong'zuo" to "动作") to 55000,
        ("dui'zhang" to "队长") to 52000,
        ("du'zi" to "独自") to 48000,
        ("du'zhe" to "读者") to 46000,
        ("duo'zhong" to "多种") to 45000,
        ("ding'zhi" to "定制") to 44000,
        ("da'zi" to "搭子") to 32000,
        ("shi'jian" to "时间") to 86000,
        ("shou'ji" to "手机") to 83000,
        ("shu'ju" to "数据") to 74000,
        ("shi'jie" to "世界") to 70000,
        ("shui'jiao" to "睡觉") to 68000,
        ("she'ji" to "设计") to 66000,
        ("sheng'ji" to "升级") to 60000,
        ("shi'ji" to "实际") to 58000,
        ("shi'jian" to "事件") to 52000,
        ("jin'tian" to "今天") to 86000,
        ("ming'tian" to "明天") to 82000,
        ("zuo'tian" to "昨天") to 78000,
        ("xuan'ze" to "选择") to 76000,
        ("xia'zai" to "下载") to 72000,
        ("xian'zhi" to "限制") to 56000,
        ("xi'zao" to "洗澡") to 52000,
        ("gong'zuo" to "工作") to 82000,
        ("guan'zhu" to "关注") to 68000,
        ("ge'zhong" to "各种") to 64000,
        ("gong'zi" to "工资") to 58000,
        ("gui'ze" to "规则") to 54000,
        ("peng'you" to "朋友") to 82000,
        ("pian'yi" to "便宜") to 58000,
        ("pin'yin" to "拼音") to 56000,
        ("dian'nao" to "电脑") to 74000,
        ("dong'xi" to "东西") to 80000,
        ("da'xue" to "大学") to 68000,
        ("duan'xin" to "短信") to 56000,
        ("dan'xin" to "担心") to 58000,
        ("dui'xiang" to "对象") to 56000,
        ("di'fang" to "地方") to 74000,
        ("duo'shao" to "多少") to 74000,
        ("dang'shi" to "当时") to 64000,
        ("da'suan" to "打算") to 62000,
        ("dian'shi" to "电视") to 56000,
        ("dian'ji" to "点击") to 66000,
        ("duo'jiu" to "多久") to 60000,
        ("deng'ji" to "等级") to 52000,
        ("sheng'huo" to "生活") to 76000,
        ("she'hui" to "社会") to 70000,
        ("shang'hai" to "上海") to 68000,
        ("shuo'hua" to "说话") to 66000,
        ("shi'he" to "适合") to 62000,
        ("ha'ha" to "哈哈") to 86000,
        ("hao'hao" to "好好") to 68000,
        ("hen'hao" to "很好") to 66000,
        ("hai'hao" to "还好") to 64000,
        ("he'he" to "呵呵") to 52000,
        ("hei'hei" to "嘿嘿") to 48000,
        ("xie'xie" to "谢谢") to 84000,
        ("xin'xi" to "信息") to 76000,
        ("xue'xi" to "学习") to 75000,
        ("xue'xiao" to "学校") to 70000,
        ("xiao'xi" to "消息") to 72000,
        ("xiu'xi" to "休息") to 64000,
        ("wei'le" to "为了") to 78000,
        ("wei'lai" to "未来") to 72000,
        ("wang'luo" to "网络") to 68000,
        ("wu'li" to "物理") to 54000,
        ("wu'liao" to "无聊") to 52000,
        ("zheng'chang" to "正常") to 74000,
        ("zhi'chi" to "支持") to 76000,
        ("zhe'ci" to "这次") to 68000,
        ("zhu'ce" to "注册") to 62000,
        ("zao'can" to "早餐") to 54000,
        ("xia'ci" to "下次") to 70000,
        ("xian'chang" to "现场") to 66000,
        ("xuan'chuan" to "宣传") to 56000,
        ("xing'cheng" to "行程") to 54000,
        ("ping'tai" to "平台") to 72000,
        ("pu'tong" to "普通") to 66000,
        ("gai'bian" to "改变") to 66000,
        ("guan'bi" to "关闭") to 64000,
        ("gen'ben" to "根本") to 62000,
        ("gong'bu" to "公布") to 56000,
        ("tui'jian" to "推荐") to 70000,
        ("tiao'jian" to "条件") to 66000,
        ("ti'jiao" to "提交") to 62000,
        ("tong'ji" to "统计") to 58000,
        ("xia'lai" to "下来") to 68000,
        ("xiao'lv" to "效率") to 66000,
        ("xi'lie" to "系列") to 62000,
        ("xin'li" to "心里") to 60000,
        ("xin'li" to "心理") to 58000,
        ("shu'liang" to "数量") to 64000,
        ("shun'li" to "顺利") to 62000,
        ("shi'li" to "实力") to 58000,
        ("si'lu" to "思路") to 56000,
        ("ben'lai" to "本来") to 66000,
        ("bi'li" to "比例") to 60000,
        ("ban'li" to "办理") to 58000,
        ("bao'liu" to "保留") to 56000,
        ("qian'mian" to "前面") to 66000,
        ("quan'mian" to "全面") to 62000,
        ("qian'ming" to "签名") to 54000,
        ("hou'mian" to "后面") to 68000,
        ("hao'ma" to "号码") to 60000,
        ("hua'mian" to "画面") to 58000,
        ("tu'pian" to "图片") to 68000,
        ("tou'piao" to "投票") to 52000,
        ("fa'piao" to "发票") to 58000,
        ("fen'pei" to "分配") to 54000,
        ("shu'ru" to "输入") to 68000,
        ("sheng'ri" to "生日") to 62000,
        ("shou'ru" to "收入") to 58000,
        ("shuo'ming" to "说明") to 66000,
        ("shang'mian" to "上面") to 64000,
        ("sheng'ming" to "生命") to 56000,
        ("shi'ma" to "是吗") to 54000,
        ("wai'mian" to "外面") to 66000,
        ("wan'mei" to "完美") to 62000,
        ("wo'mei" to "我没") to 56000,
        ("wen'ming" to "文明") to 54000,
        ("zhou'mo" to "周末") to 60000,
        ("zheng'ming" to "证明") to 58000,
        ("zhuan'men" to "专门") to 56000,
        ("kan'kan" to "看看") to 72000,
        ("fang'fa" to "方法") to 70000,
        ("jian'dan" to "简单") to 68000,
        ("ji'de" to "记得") to 66000,
        ("jue'ding" to "决定") to 68000,
        ("ji'shu" to "技术") to 72000,
        ("jie'shao" to "介绍") to 64000,
        ("jie'shu" to "结束") to 64000,
        ("jie'shou" to "接受") to 60000,
        ("zhen'de" to "真的") to 78000,
        ("zi'dong" to "自动") to 66000,
        ("zhong'dian" to "重点") to 64000,
        ("zui'da" to "最大") to 62000,
        ("zhao'dao" to "找到") to 64000,
        ("bu'hui" to "不会") to 78000,
        ("bu'neng" to "不能") to 76000,
        ("bu'yao" to "不要") to 76000,
        ("bu'yong" to "不用") to 70000,
        ("bu'hao" to "不好") to 66000,
        ("chu'lai" to "出来") to 72000,
        ("qi'lai" to "起来") to 70000,
        ("hui'lai" to "回来") to 68000,
        ("jin'lai" to "进来") to 58000,
        ("guo'lai" to "过来") to 68000,
        ("ni'hao" to "你好") to 88000,
        ("zai'jian" to "再见") to 68000,
        ("wan'an" to "晚安") to 64000,
        ("chi'fan" to "吃饭") to 68000,
        ("chu'fa" to "出发") to 62000,
        ("chong'fu" to "重复") to 54000,
        ("che'hui" to "撤回") to 56000,
        ("chang'he" to "场合") to 52000,
        ("zheng'zai" to "正在") to 74000,
        ("zhen'zheng" to "真正") to 64000,
        ("zhe'zhong" to "这种") to 68000,
        ("ruan'jian" to "软件") to 66000,
        ("xi'tong" to "系统") to 70000,
        ("dai'ma" to "代码") to 64000,
        ("she'zhi" to "设置") to 68000,
        ("gong'neng" to "功能") to 68000,
        ("geng'xin" to "更新") to 64000,
        ("wei'shen'me" to "为什么") to 92000,
        ("bu'zhi'dao" to "不知道") to 88000,
        ("zen'me'yang" to "怎么样") to 84000,
        ("zen'me'ban" to "怎么办") to 80000,
        ("mei'guan'xi" to "没关系") to 76000,
        ("bu'hao'yi'si" to "不好意思") to 78000,
        ("de'shi'hou" to "的时候") to 80000,
        ("shi'bu'shi" to "是不是") to 82000,
        ("ke'bu'ke'yi" to "可不可以") to 74000,
        ("you'mei'you" to "有没有") to 82000,
        ("cha'bu'duo" to "差不多") to 76000
    )

    fun calibrateBuiltInCnWeight(
        pySegmented: String,
        word: String,
        rawWeight: Int,
        isOnlineHotwordFeed: Boolean = false
    ): Int? {
        if (word.isEmpty()) return null
        if (word.length >= 2) {
            var sylCount = 0
            var segLen = 0
            for (i in pySegmented.indices) {
                if (pySegmented[i] == '\'') {
                    if (segLen > 0) {
                        sylCount++
                        segLen = 0
                    }
                } else {
                    segLen++
                }
            }
            if (segLen > 0) sylCount++
            if (sylCount != word.length) return null
        }

        val key = pySegmented to word
        ARCHAIC_DEMOTE_WEIGHTS[key]?.let { return it }

        CORE_MANDARIN_PHRASE_WEIGHTS[key]?.let { coreWt ->
            val baseNatural = when {
                rawWeight >= 52_000 && rawWeight % 500 == 0 -> 0
                isOnlineHotwordFeed -> rawWeight.coerceAtMost(22_000)
                else -> rawWeight
            }
            return max(baseNatural, coreWt)
        }

        if (key in BRAND_EXEMPT_KEYS) return rawWeight
        if (isOnlineHotwordFeed) return rawWeight.coerceAtMost(22_000)

        if (word.length >= 2 && rawWeight >= 52_000 && rawWeight % 500 == 0) {
            return 16_000 + (rawWeight - 52_000) / 10
        }
        return rawWeight
    }
}

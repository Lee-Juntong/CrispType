// SPDX-License-Identifier: LicenseRef-MITNC-1.1
// Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.

package io.github.leejuntong.crisptype

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.TypedValue
import android.view.View
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Persistent Quick Phrases (常用语) manager with dynamic date/time chips.
 */
class QuickPhraseManager(context: Context) {
    private val prefs = context.getSharedPreferences("crisptype_quick_phrases", Context.MODE_PRIVATE)

    companion object {
        private const val KEY_PHRASES = "phrases_json_v1"
        private val DEFAULT_PHRASES = listOf(
            "好的，收到，谢谢！",
            "我现在不方便接听，稍后回复您。",
            "麻烦发一下详细地址或定位～",
            "没问题，我马上处理。",
            "正在路上，大概十分钟到。"
        )
    }

    fun getPhrases(): List<String> {
        val raw = prefs.getString(KEY_PHRASES, null) ?: return DEFAULT_PHRASES
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val s = arr.optString(i).trim()
                if (s.isNotEmpty()) list.add(s)
            }
            list
        } catch (_: Throwable) {
            DEFAULT_PHRASES
        }
    }

    fun addPhrase(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val cur = getPhrases().toMutableList()
        cur.remove(clean)
        cur.add(0, clean)
        save(cur.take(36))
    }

    fun removePhrase(text: String) {
        val cur = getPhrases().toMutableList()
        cur.remove(text)
        save(cur)
    }

    fun resetDefaults() {
        save(DEFAULT_PHRASES)
    }

    private fun save(list: List<String>) {
        val arr = JSONArray()
        for (s in list) arr.put(s)
        prefs.edit().putString(KEY_PHRASES, arr.toString()).apply()
    }

    fun dynamicDateTimeSnippets(): List<Pair<String, String>> {
        val now = Date()
        val d1 = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(now)
        val d2 = SimpleDateFormat("yyyy年M月d日", Locale.getDefault()).format(now)
        val t1 = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
        return listOf(
            "日期 $d1" to d1,
            "中文日期" to d2,
            "时间 $t1" to t1
        )
    }
}

/**
 * Lightweight, zero-dependency Simplified -> Traditional Chinese character converter
 * covering daily high-frequency Simplified characters and common phrases.
 */
object TraditionalChineseConverter {
    private val S2T_PAIRS = arrayOf(
        "万萬","与與","专專","业業","东東","丝絲","丢丟","两兩","严嚴","丧喪","个個","丰豐","临臨","为為","丽麗","举舉","么麼","义義","乌烏","乐樂",
        "乔喬","习習","乡鄉","书書","买買","乱亂","争爭","于於","亏虧","云雲","亚亞","产產","亩畝","亲親","亿億","仅僅","从從","仑侖","仓倉","仪儀",
        "们們","价價","众眾","优優","伙夥","会會","伞傘","伟偉","传傳","伤傷","伦倫","伪偽","伫佇","体體","余餘","佣傭","佥僉","侠俠","侣侶","侥僥",
        "侦偵","侧側","侨僑","侩儈","侪儕","侬儂","俣俁","俦儔","俨儼","俩倆","俪儷","俭儉","债債","倾傾","偬傯","偻僂","偾僨","偿償","傥儻","傧擯",
        "储儲","傩儺","儿兒","兑兌","兖兗","党黨","兰蘭","关關","兴興","兹茲","养養","兽獸","冁囅","内內","冈岡","册冊","写寫","军軍","农農","冲衝",
        "决決","况況","冻凍","净淨","凄淒","凉涼","凌凌","减減","凑湊","凛凜","几幾","凤鳳","凫鳧","凭憑","凯凱","击擊","凼氹","凿鑿","刍芻","划劃",
        "刘劉","则則","刚剛","创創","删刪","别別","刬剗","刭剄","刮颳","制製","刹剎","刽劊","劐劐","剂劑","剐剮","剑劍","剥剝","剧劇","劝勸","办辦",
        "功功","务務","劢勱","动動","励勵","劲勁","劳勞","势勢","勋勳","勐猛","勚勩","匀勻","匦匭","匮匱","区區","医醫","华華","协協","单單","卖賣",
        "卢盧","卤滷","卧臥","卫衛","却卻","卺巹","厂廠","厅廳","历歷","厉厲","压壓","厌厭","厍厙","厕廁","厢廂","厣厴","厦廈","厨廚","厩廄","厮廝",
        "县縣","参參","叆靉","叇靆","双雙","发發","变變","叙敘","叠疊","叶葉","号號","叹嘆","叽嘰","吁籲","后後","吓嚇","吕呂","吗嗎","吣唚","吨噸",
        "听聽","启啟","吴吳","呒嘸","呓囈","呕嘔","呖嚦","呗唄","员員","呙咼","呛嗆","呜嗚","咏詠","咔咔","咙嚨","咛嚀","咝噝","咤吒","咴咴","咸鹹",
        "哌哌","响響","哑啞","哒噠","哓嘵","哔嗶","哕噦","哗嘩","哙噲","哜嚌","哝噥","哟喲","唛嘜","唝嗊","唠嘮","唡啢","唢嗩","唣唕","唤喚","唧唧",
        "啧嘖","啬嗇","啭囀","啮嚙","啰囉","啴嘽","啸嘯","喷噴","喽嘍","喾嚳","嗫囁","呵呵","嗳噯","嘘噓","嘤嚶","嘱囑","噜嚕","噼噼","嚣囂","嚯嚯",
        "团團","园園","困睏","囱囪","围圍","囵圇","国國","图圖","圆圓","圣聖","圹壙","场場","坂阪","坏壞","坐坐","坑坑","块塊","坚堅","坛壇","坜壢",
        "坝壩","坞塢","坟墳","坠墜","垄壟","垅壟","垆壚","垒壘","垦墾","垧坰","垩堊","垫墊","垭埡","垯墶","垱壋","垲塏","垴堖","埘塒","埙塤","埚堝",
        "垫墊","垵垵","堑塹","堕墮","堞堞","墙牆","壮壯","声聲","壳殼","壶壺","处處","备備","复復","够夠","头頭","夸誇","夹夾","夺奪","奁奩","奂奐",
        "奋奮","奖獎","奥奧","妆妝","妇婦","妈媽","妩嫵","妪嫗","妫媯","姗姍","姜姜","娄婁","娅婭","娆嬈","娇嬌","娈孌","娱娛","娲媧","娴嫻","婳嫿",
        "婴嬰","婵嬋","婶嬸","媪媼","嫒嬡","嫔嬪","嫱嬙","嬷嬤","孙孫","学學","孪孿","宁寧","它它","宄宄","宠寵","审審","宪憲","宫宮","宽寬","宾賓",
        "寝寢","对對","寻尋","导導","寿壽","将將","尔爾","尘塵","尝嘗","尧堯","尴尷","尸屍","尽盡","层層","屃屓","屉屜","届屆","属屬","屡屢","屦屨",
        "屿嶼","岁歲","岂豈","岖嶇","岗崗","岘峴","岙岙","岚嵐","岛島","岭嶺","岳嶽","岽崠","岿巋","峃嶨","峄嶧","峡峽","峣嶢","峤嶠","峥崢","峦巒",
        "崂嶗","崃崍","崄嶮","崭嶄","嵘嶸","嵚嶔","嵛崳","嵝嶁","嵴嵴","巅巔","巩鞏","巯巰","币幣","帅帥","师師","帏幃","帐帳","帘簾","帜幟","带帶",
        "帧幀","帮幫","帱幬","帻幘","帼幗","幂冪","幞幞","干幹","并並","广廣","庄莊","庆慶","庐廬","庑廡","库庫","应應","庙廟","庞龐","废廢","庼廎",
        "廪廩","开開","异異","弃棄","弑弒","张張","弥彌","弪弳","弯彎","弹彈","强強","归歸","当當","录錄","彦彥","彻徹","径徑","徕徠","御禦","忆憶",
        "忏懺","忧憂","忾愾","怀懷","态態","怂慫","怃憮","怄慪","怅悵","怆愴","怜憐","总總","怼懟","怿懌","恋戀","恳懇","恶惡","恸慟","恹懨","恺愷",
        "恻惻","恼惱","恽惲","悦悅","悫慤","悬懸","悭慳","悯憫","惊驚","惧懼","惨慘","惩懲","惫憊","惬愜","惭慚","惮憚","惯慣","惰惰","恼惱","想念",
        "愤憤","愦憒","愿願","慑懾","慭憖","憷怵","懑懣","懒懶","懔懍","戆戇","戏戲","戗戧","战戰","戬戩","户戶","扎紮","扑撲","扦扦","执執","扩擴",
        "扪捫","扫掃","扬揚","扭扭","扮扮","扯扯","扰擾","扳扳","扶扶","批批","扼扼","找找","承承","技技","抄抄","抉抉","把把","抑抑","抒抒","抓抓",
        "投投","抖抖","抗抗","折摺","抚撫","抛拋","抟摶","抠摳","抡掄","抢搶","护護","报報","担擔","拟擬","拢攏","拣揀","拥擁","拦攔","拧擰","拨撥",
        "择擇","挂掛","挚摯","挛攣","掗","挝撾","挞撻","挟挾","挠撓","挡擋","挢撟","挣掙","挤擠","挥揮","挦撏","捞撈","损損","捡撿","换換","捣搗",
        "据據","掳擄","掴摑","掷擲","掸撣","掺摻","掼摜","揸揸","揽攬","揿撳","搀攙","搁擱","搂摟","搅攪","携攜","摄攝","摅攄","摆擺","摇搖","摈擯",
        "摊攤","撄攖","撑撐","撵攆","撷擷","撸擼","撺攛","擞擻","攒攢","敌敵","敛斂","数數","斋齋","斓斕","斗鬥","斩斬","断斷","无無","旧舊","时時",
        "旷曠","旸暘","昙曇","昼晝","昽曚","显顯","晋晉","晒曬","晓曉","晔曄","晕暈","晖暉","暂暫","暧曖","札劄","术術","朴樸","机機","杀殺","杂雜",
        "权權","条條","来來","杨楊","杩榪","杰傑","极極","构構","枞樅","枢樞","枣棗","枥櫪","枧梘","枨棖","枪槍","枫楓","枭梟","柜櫃","柠檸","柽檉",
        "栀梔","栅柵","标標","栈棧","栉櫛","栊櫳","栋棟","栌櫨","栎櫟","栏欄","树樹","栖棲","样樣","栾欒","栳栲","桠椏","桡橈","桢楨","档檔","桤榿",
        "桥橋","桦樺","桧檜","桨槳","桩樁","梦夢","检檢","棂欞","椁槨","椟櫝","椠槧","椤欏","椭橢","楼樓","榄欖","榇櫬","榈櫚","榉櫸","槛檻","槟檳",
        "槠櫧","横橫","樯檣","樱櫻","橥櫫","橱櫥","橹櫓","橼櫞","檐檐","檩檁","欢歡","欤歟","欧歐","歼殲","殁歿","殇殤","残殘","殒殞","殓殮","殚殫",
        "殡殯","殴毆","毁毀","毂轂","毕畢","毙斃","毡氈","毵毿","氇氌","气氣","氢氫","氩氬","氲氳","汇匯","汉漢","污汙","汤湯","汹洶","决決","汽汽",
        "沃沃","沈瀋","沉沉","沌沌","沏沏","沐沐","沓沓","沔沔","沙沙","沛沛","沟溝","没沒","沣灃","沤漚","沥瀝","沦淪","沧滄","沨渢","沩溈","沪滬",
        "泞濘","泪淚","泶澩","泷瀧","泸瀘","泺濼","泻瀉","泼潑","泽澤","泾涇","洁潔","洒灑","洼窪","浃浹","浅淺","浆漿","浇澆","浈湞","浊濁","测測",
        "浍澮","济濟","浏瀏覽","浑渾","浒滸","浓濃","浔潯","涛濤","涝澇","涞淶","涟漣","涠潿","涡渦","涣渙","涤滌","润潤","涧澗","涨漲","涩澀","渊淵",
        "渌淥","渍漬","渎瀆","渐漸","渑澠","渔漁","渖淰","渗滲","温溫","游遊","湾灣","湿濕","溃潰","溅濺","溆漵","溉溉","溏溏","源源","溜溜","溟溟",
        "溢溢","溥溥","溦溦","溪溪","溯溯","溱溱","溲溲","溴溴","溶溶","溺溺","溠溠","滁滁","滂滂","滃滃","沧滄","灭滅","灯燈","灰灰","灵靈","灶竈",
        "灸灸","灼灼","灾災","灿燦","炀煬","炉爐","炖燉","炜煒","炝熗","点點","炼煉","炽熾","烁爍","烂爛","烃烴","烛燭","烟煙","烦煩","烧燒","烨燁",
        "烩燴","烫燙","烬燼","热熱","焕煥","焖燜","焘燾","爱愛","爷爺","牍牘","牵牽","牺犧","犊犢","状狀","犷獷","犸獁","犹猶","狈狽","狍狍","狝獮",
        "狞獰","独獨","狭狹","狮獅","狯獪","狰猙","狱獄","狲猻","猃獫","猎獵","猕獼","猡玀","猪豬","猫貓","猬蝟","献獻","獭獺","玑璣","玛瑪","玮瑋",
        "环環","现現","玱瑲","玺璽","珉珉","珏珏","珐琺","珑瓏","珰璫","珲琿","琎璡","琏璉","琐瑣","琼瓊","瑶瑤","瑷璦","璇璇","璎瓔","瓒瓚","瓮甕",
        "电電","画畫","畅暢","畲畬","畴疇","疖癤","疗療","疟瘧","疠癘","疡瘍","疬癧","疮瘡","疯瘋","疱疱","疴痾","痈癰","痉痙","痒癢","痖瘂","痨癆",
        "痪瘓","痫癇","痴癡","瘅癉","瘆瘮","瘗瘞","瘘瘺","瘪癟","瘫癱","瘾癮","瘿癭","癞癩","癣癬","癫癲","皑皚","皱皺","皲皸","盏盞","盐鹽","监監",
        "盖蓋","盗盜","盘盤","眍瞘","眦眥","眬矓","着著","睁睜","睐睞","睑瞼","瞒瞞","瞩矚","矫矯","矶磯","矾礬","矿礦","砀碭","码碼","砖磚","砗硨",
        "砚硯","砜碸","砺礪","砻礱","砾礫","础礎","硕碩","硖硤","硗磽","确確","碱鹼","碍礙","碛磧","碜磣","礼禮","祎禕","祢禰","祯禎","祷禱","祸禍",
        "禀稟","禄祿","禅禪","离離","秃禿","秆稈","种種","积積","称稱","秽穢","秾穠","稆","税稅","稣穌","稳穩","穑穡","穷窮","窃竊","窍竅","窾",
        "窑窯","窜竄","窝窩","窥窺","窦竇","窭窶","竖豎","竞競","笃篤","笋筍","笔筆","笕筧","笺箋","笼籠","笾籩","筑築","筚篳","筛篩","筝箏","筹籌",
        "签簽","简簡","箓籙","箦簀","箧篋","箨籜","箩籮","箪簞","箫簫","篑簣","篓簍","篮籃","篱籬","簖斷","籁籟","籴糴","类類","籼秈","粜糶","粝糲",
        "粤粵","粪糞","粮糧","糁糝","糇餱","紧緊","絷縶","纠糾","纡紆","红紅","纣紂","纤纖","纥紇","约約","级級","纨紈","纩纊","纪紀","纫紉","纬緯",
        "纭紜","纯純","纰紕","纱紗","纲綱","纳納","纵縱","纶綸","纷紛","纸紙","纹紋","纺紡","纽紐","纾紓","线線","绀紺","绁紲","绂紱","练練","组組",
        "绅紳","细細","织織","终終","绉縐","绊絆","绋紼","绌絀","绍紹","绎繹","经經","绐紿","绑綁","绒絨","结結","绔絝","绕繞","绗絎","绘繪","给給",
        "绚絢","绛絳","络絡","绝絕","绞絞","统統","绠綆","绡綃","绢絹","绣繡","绥綏","绦絛","继繼","绨綈","绩績","绪緒","绫綾","续續","绮綺","绯緋",
        "绰綽","绱緔","绲緄","绳繩","维維","绵綿","绶綬","绷繃","绸綢","绺綹","绻綣","综綜","绽綻","绾綰","绿綠","缀綴","缁緇","缂緙","缃緗","缄緘",
        "缅緬","缆纜","缇緹","缈緲","缉緝","缊縕","缋繢","缌緦","缍綞","缎緞","缏緶","缑緱","缒縋","缓緩","缔締","缕縷","编編","缗緡","缘緣","缙縉",
        "缚縛","缛縟","缜縝","缝縫","缟縞","缠纏","缡縭","缢縊","缣縑","缤繽","缥縹","缦縵","缧縲","缨纓","缩縮","缪繆","缫繅","缬纈","缭繚","缮繕",
        "缯繒","缰韁","缱繾","缲繰","缳繯","缴繳","缵纘","罂罌","网網","罗羅","罚罰","罢罷","罴羆","羁羈","羟羥","羡羨","翘翹","翚翬","耸聳","耻恥",
        "聂聶","聋聾","职職","聍聹","联聯","聩聵","聪聰","肃肅","肠腸","肤膚","肮骯","肾腎","肿腫","胀脹","胁脅","胄冑","胆膽","胜勝","胧朧","胨腖",
        "胪臚","胫脛","胶膠","脉脈","脍膾","脏臟","脐臍","脑腦","脓膿","脔臠","脚腳","脱脫","脶腡","脸臉","腊臘","腌醃","腘膕","腭齶","腻膩","腼靦",
        "腽膃","腾騰","膑臏","舆輿","舍捨","舒舒","舔舔","辞辭","辟闢","农農","边邊","辽遼","达達","迁遷","过過","迈邁","运運","还還","这這","进進",
        "远遠","违違","连連","迟遲","迩邇","迳逕","迹跡","适適","选選","逊遜","递遞","逦邐","逻邏","遗遺","遥遙","邓鄧","邝鄺","邬鄔","邮郵","邹鄒",
        "邺鄴","邻鄰","郁鬱","郄郄","郏郟","郐鄶","郑鄭","郓鄆","郦酈","郧鄖","郸鄲","酝醞","酱醬","酽釅","酾釃","酿釀","释釋","里裡","鉴鑒","銮鑾",
        "錾鏨","钆釓","钇釔","针針","钉釘","钊釗","钋釙","钌釕","钍釷","钏釧","钐釤","钒釩","钓釣","钔鍆","钕釹","钗釵","钙鈣","钚鈈","钛鈦","钜鉅",
        "钝鈍","钞鈔","钟鐘","钠鈉","钡鋇","钢鋼","钣鈑","钤鈐","钥鑰","钦欽","钧鈞","钨鎢","钩鉤","钪鈧","钫鈁","钬鈥","钭鈄","钮鈕","钯鈀","钰鈺",
        "钱錢","钲鉦","钳鉗","钴鈷","钵鉢","钶鈳","钷鉕","钚鈈","钹鈸","钺鉞","钻鑽","钼鉬","钽鉭","钾鉀","钿鈿","铀鈾","铁鐵","铂鉑","铃鈴","铄鑠",
        "铅鉛","铆鉚","铇鉋","铈鈰","铉鉉","铊鉈","铋鉍","铌鈮","铍鈹","铎鐸","铜銅","铝鋁","铡鍘","铠鎧","铨銓","铢銖","铣銑","铤鋌","铥銩","铧鏵",
        "铨銓","铩鎩","铪鉿","铫銚","铬鉻","铭銘","铮錚","铯銫","铰鉸","铱銥","铲鏟","铳銃","铴鐋","铵銨","银銀","铷銣","铸鑄","铹鐒","铺鋪","链鏈",
        "铿鏗","销銷","锁鎖","锂鋰","锃鋥","锄鋤","锅鍋","锆鋯","锇鋨","锈鏽","锉銼","锊鋝","锋鋒","锌鋅","锍鋶","锎鐦","锏鐧","锐銳","锑銻","锒鋃",
        "锓鋟","锔鋦","锕錒","锖錆","锗鍺","锘鍩","错錯","锚錨","锛錛","锜錡","锝鍀","锞錁","锟錕","锡錫","锢錮","锣鑼","锤錘","锥錐","锦錦","锨鍁",
        "锩錈","锪鍃","锫錇","锭錠","键鍵","锯鋸","锰錳","锱錙","锲鍥","锴鍇","锵鏘","锶鍶","锷鍔","锸鍤","锹鍬","钟鍾","锻鍛","锼鎪","锾鍰","锿鎄",
        "镀鍍","镁鎂","镂鏤","镃鎡","镄鐨","镅鎇","镇鎮","镈鎛","镉鎘","镊鑷","镌鐫","镍鎳","镎錼","镏鎦","镐鎬","镑鎊","镒鎰","镓鎵","镔鑌","镖鏢",
        "镗鏜","镘鏝","镙鏍","镛鏞","镜鏡","镝鏑","镞鏃","镠鐏","镡鐔","镢鐝","镣鐐","镤鏷","镥鑥","镦鐓","镧鑭","镨鐠","镩鑹","镪鏹","镫鐙","镬鑊",
        "镭鐳","镯鐲","镰鐮","镱鐿","镲鑔","镳鑣","镶鑲","长長","门門","闩閂","闪閃","闫閆","闭閉","问問","闯闖","闰閏","闱闈","闲閒","闳閎","间間",
        "闵閔","闶閌","闷悶","闸閘","闹鬧","闺閨","闻聞","闼闥","闽閩","闾閭","闿闓","阀閥","阁閣","阂閡","阃閫","阄鬮","阅閱","阆閬","阉閹","阎閻",
        "阏閼","阐闡","阑闌","阒闃","阔闊","阕闋","阖闔","阗闐","阙闕","阚闞","队隊","阳陽","阴陰","阵陣","阶階","际際","陆陸","陇隴","陈陳","陉陘",
        "陕陝","陧隉","陨隕","险險","随隨","隐隱","隶隸","隽雋","难難","雏雛","雠讎","雳靂","雾霧","霁霽","霉黴","霭靄","靓靚","静靜","靥靨","鞑韃",
        "鞒鞽","鞯韉","鞴鞴","韦韋","韧韌","韨韍","韩韓","韪韙","韫韞","韬韜","韵韻","页頁","顶頂","顷頃","顸頇","项項","顺順","须須","顼頊","顽頑",
        "顾顧","顿頓","颀頎","颁頒","颂頌","颃頏","预預","颅顱","领領","颇頗","颈頸","颉頡","颊頰","颌頜","颍潁","颏頦","颐頤","频頻","颓頹","颔頷",
        "颖穎","颗顆","题題","颙顒","颚顎","颛顓","颜顏","额額","颞顳","颟顢","颠顛","颡顙","颢顥","颤顫","颦顰","颧顴","风風","飏颺","飐颭","飑颮",
        "飒颯","飓颶","飕颼","飘飄","飙飆","飚飆","飞飛","飨饗","餍饜","饥饑","饧餳","饨飩","饩餼","饪飪","饫飫","饬飭","饭飯","饮飲","饯餞","饰飾",
        "饱飽","饲飼","饴飴","饵餌","饶饒","饷餉","饺餃","饼餅","饽餑","饿餓","馀餘","馁餒","馄餛","馅餡","馆館","馇餷","馈饋","馊餿","馋饞","馍饃",
        "馏餾","馐饈","馑饉","馒饅","馓饊","馔饌","马馬","驭馭","驮馱","驯馴","驰馳","驱驅","驳駁","驴驢","驵駔","驶駛","驷駟","驸駙","驹駒","驺騶",
        "驻駐","驼駝","驽駑","驾駕","驿驛","骀駘","骁驍","骂罵","骄驕","骅驊","骆駱","骇駭","骈駢","骊驪","骋騁","验驗","骎駸","骏駿","骐騏","骑騎",
        "骒騍","骓騅","骖驂","骗騙","骘騭","骚騷","骛騖","骜驁","骝騮","骞騫","骟騸","骠驃","骡騾","骢驄","骣驏","骤驟","骥驥","骧驤","髅髏","髋髖",
        "髌髕","鬓鬢","魇魘","魉魎","鱼魚","鲁魯","鲂魴","鲅鮁","鲈鱸","鲋鮒","鲍鮑","鲎鱟","鲐鲐","鲑鮭","鲒鮚","鲔鮪","鲕鮞","鲚鱭","鲛鮫","鲜鮮",
        "鲞鯗","鲟鱘","鲠鯁","鲡鰻","鲢鰱","鲣鰹","鲤鯉","鲥鰣","鲦鰷","鲧鯀","鲨鯊","鲩鯇","鲫鯽","鲭鯖","鲮鯪","鲰鯫","鲱鯡","鲲鯤","鲳鯧","鲴鯝",
        "鲵鯢","鲶鯰","鲷鯛","鲸鯨","鲺虱","鲻鯔","鲼鱝","鲽鰈","鳄鱷","鳅鰍","鳆鰒","鳇鰉","鳊鯿","鳋鰠","鳌鰲","鳍鰭","鳎鰨","鳏鰥","鳐鰩","鳓鰳",
        "鳔鰾","鳕鱈","鳖鱉","鳗鰻","鳘鰵","鳙鱅","鳝鱔","鳞鱗","鳟鱒","鳢鱧","鸟鳥","鸠鳩","鸡雞","鸢鳶","鸣鳴","鸥鷗","鸦鴉","鸨鴇","鸩鴆","鸪鴣",
        "鸫鶇","鸬鸕","鸭鴨","鸮鴞","鸯鴦","鸰鴒","鸱鴟","鸲鴝","鸳鴛","鸵鴕","鸶鷥","鸷鷙","鸸鴯","鸹鴰","鸺鵂","鸽鴿","鸾鸞","鸿鴻","鹁鵓","鹂鸝",
        "鹃鵑","鹄鵠","鹅鵝","鹆鵒","鹇鷳","鹈鵜","鹉鵡","鹊鵲","鹋鶓","鹌鵪","鹏鵬","鹎鵯","鹑鶉","鹕鶘","鹗鶚","鹘鶻","鹚鶿","鹛鶥","鹜鶩","鹞鷂",
        "鹣鶼","鹤鶴","鹦鸚","鹧鷓","鹨鷚","鹩鷯","鹪鷦","鹫鷲","鹬鷸","鹭鷺","鹰鷹","鹱鸌","鹳鸛","麦麥","麸麩","黄黃","黉黌","黩黷","黪黲","黾黽",
        "鼋鼉","鼍鼉","鼹鼴","齐齊","齑齏","齿齒","龀齔","龃齟","龄齡","龅齙","龆齠","龇齜","龈齦","龉齬","龊齪","龋齲","龌齷","龙龍","龚龔","龛龕",
        "龟龜","语語","认認","识識","设設","词詞","译譯","试試","诗詩","诚誠","话話","诞誕","询詢","该該","详詳","语語","误誤","说說","请請","诸諸",
        "诺諾","读讀","诽誹","课課","谁誰","调調","谅諒","谈談","谊誼","谋謀","谍諜","谎謊","谏諫","谐諧","谒謁","谓謂","谔諤","谕諭","谖諼","谗讒",
        "谘諮","谙諳","谚諺","谛諦","谜謎","谝諞","谟謨","谠讜","谡謖","谢謝","谣謠","谤謗","谥諡","谦謙","谧謐","谨謹","谩謾","谪謫","谫譾","谬謬",
        "谭譚","谮譖","谯譙","谰讕","谱譜","谲譎","谳讞","谴譴","谵譫","谶讖","贝貝","贞貞","负負","财財","贡貢","贫貧","货貨","质質","贩販","贪貪",
        "贬貶","购購","贮貯","贯貫","贰貳","贱賤","贲賁","贳貰","贴貼","贵貴","贶貺","贷貸","贸貿","费費","贺賀","贻貽","贼賊","贽贄","贾賈","贿賄",
        "赀貲","赁賃","赂賂","赃贓","资資","赅賅","赆贐","赇賕","赈賑","赉賚","赊賒","赋賦","赌賭","赍齎","赎贖","赏賞","赐賜","赑贔","赒賙","赓賡",
        "赔賠","赕賧","赖賴","赗賵","赘贅","赙賻","赚賺","赛賽","赜賾","赝贗","赞贊","赟贇","赠贈","赡贍","赢贏","赣贛","车車","轧軋","轨軌","轩軒",
        "轫軔","转轉","轭軛","轮輪","软軟","轰轟","轱軲","轲軻","轳轤","轴軸","轵軹","轶軼","轷軤","轸軫","轹轢","轺輀","轻輕","轼軾","载載","轾輊",
        "轿轎","辀輈","辁輇","辂輅","较較","辄輒","辅輔","辆輛","辇輦","辈輩","辉輝","辊輥","辋輞","辌輬","辍輟","辎輜","辏輳","辐輻","辑輯","辒轀",
        "输輸","辔轡","辕轅","辖轄","辗輾","辘轆","辙轍","辚轔"
    )

    private val map: HashMap<Char, Char> by lazy {
        val m = HashMap<Char, Char>(2048)
        for (p in S2T_PAIRS) {
            if (p.length == 2 && p[0] != p[1]) {
                m[p[0]] = p[1]
            }
        }
        m
    }

    fun toTraditional(text: String): String {
        if (text.isEmpty()) return text
        var changed = false
        val sb = StringBuilder(text.length)
        for (ch in text) {
            val t = map[ch]
            if (t != null) {
                sb.append(t)
                changed = true
            } else {
                sb.append(ch)
            }
        }
        return if (changed) sb.toString() else text
    }
}

/**
 * Custom Canvas-rendered Xiaomi HyperOS Vector Toolbar Icon View (v1.4.0):
 * Pure anti-aliased geometric icons with zero bitmap blur and zero font tofu dependencies!
 */
class ToolbarIconView(
    context: Context,
    var icon: Icon,
    var isActive: Boolean = false,
    var isDarkTheme: Boolean = false,
    var badgeText: String = "",
    onClickAction: (() -> Unit)? = null
) : View(context) {

    enum class Icon {
        GRID_TOOLBOX,
        CURSOR_EDIT,
        QUICK_PHRASE,
        CLIPBOARD,
        VOICE_MIC,
        ONE_HANDED,
        EMOJI_SMILE,
        HIDE_KEYBOARD,
        CLOSE_X,
        TRAD_HAN,
        SETTINGS_SLIDERS
    }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val rect = RectF()
    private val path = Path()

    init {
        isClickable = true
        if (onClickAction != null) {
            setOnClickListener { onClickAction() }
        }
    }

    private fun dp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f) return

        val accent = if (isDarkTheme) Color.parseColor("#3B82F6") else Color.parseColor("#2563EB")
        val pillBg = when {
            isActive -> if (isDarkTheme) Color.parseColor("#1E3A8A") else Color.parseColor("#DBEAFE")
            isPressed -> if (isDarkTheme) Color.parseColor("#252936") else Color.parseColor("#E2E6EE")
            else -> Color.TRANSPARENT
        }
        if (pillBg != Color.TRANSPARENT) {
            fillPaint.color = pillBg
            val padH = dp(3f)
            val padV = dp(4f)
            rect.set(padH, padV, w - padH, h - padV)
            canvas.drawRoundRect(rect, dp(11f), dp(11f), fillPaint)
        }

        val fg = if (isActive) accent else {
            if (isDarkTheme) Color.parseColor("#C6CCD8") else Color.parseColor("#4B5563")
        }
        strokePaint.color = fg
        strokePaint.strokeWidth = dp(1.85f)
        fillPaint.color = fg

        val cx = w / 2f
        val cy = h / 2f

        when (icon) {
            Icon.GRID_TOOLBOX -> {
                val s = dp(5.4f)
                val g = dp(1.5f)
                val r = dp(1.8f)
                rect.set(cx - g - s, cy - g - s, cx - g, cy - g)
                canvas.drawRoundRect(rect, r, r, strokePaint)
                rect.set(cx + g, cy - g - s, cx + g + s, cy - g)
                canvas.drawRoundRect(rect, r, r, strokePaint)
                rect.set(cx - g - s, cy + g, cx - g, cy + g + s)
                canvas.drawRoundRect(rect, r, r, strokePaint)
                rect.set(cx + g, cy + g, cx + g + s, cy + g + s)
                canvas.drawRoundRect(rect, r, r, strokePaint)
            }
            Icon.CURSOR_EDIT -> {
                // Classic I-Beam cursor + left/right directional chevrons
                val topY = cy - dp(7.2f)
                val botY = cy + dp(7.2f)
                val capW = dp(3.0f)
                canvas.drawLine(cx, topY, cx, botY, strokePaint)
                canvas.drawLine(cx - capW, topY, cx + capW, topY, strokePaint)
                canvas.drawLine(cx - capW, botY, cx + capW, botY, strokePaint)

                val ax = dp(8.2f)
                val aw = dp(2.8f)
                canvas.drawLine(cx - ax + aw, cy - aw, cx - ax, cy, strokePaint)
                canvas.drawLine(cx - ax, cy, cx - ax + aw, cy + aw, strokePaint)
                canvas.drawLine(cx + ax - aw, cy - aw, cx + ax, cy, strokePaint)
                canvas.drawLine(cx + ax, cy, cx + ax - aw, cy + aw, strokePaint)
            }
            Icon.QUICK_PHRASE -> {
                // Rounded speech bubble with two clean text lines
                val bw = dp(8.2f)
                val bh = dp(6.4f)
                rect.set(cx - bw, cy - bh - dp(0.8f), cx + bw, cy + bh - dp(0.8f))
                canvas.drawRoundRect(rect, dp(4.2f), dp(4.2f), strokePaint)
                canvas.drawLine(cx - dp(2.8f), cy + bh - dp(0.8f), cx - dp(4.6f), cy + bh + dp(2.6f), strokePaint)
                canvas.drawLine(cx - dp(4.6f), cy + bh + dp(2.6f), cx + dp(0.8f), cy + bh - dp(0.8f), strokePaint)
                canvas.drawLine(cx - dp(4.4f), cy - dp(2.4f), cx + dp(4.4f), cy - dp(2.4f), strokePaint)
                canvas.drawLine(cx - dp(4.4f), cy + dp(1.2f), cx + dp(1.8f), cy + dp(1.2f), strokePaint)
            }
            Icon.CLIPBOARD -> {
                val bw = dp(6.8f)
                val bh = dp(7.8f)
                rect.set(cx - bw, cy - bh + dp(1.4f), cx + bw, cy + bh)
                canvas.drawRoundRect(rect, dp(2.4f), dp(2.4f), strokePaint)
                rect.set(cx - dp(3.4f), cy - bh - dp(0.8f), cx + dp(3.4f), cy - bh + dp(2.6f))
                canvas.drawRoundRect(rect, dp(1.4f), dp(1.4f), fillPaint)
                canvas.drawLine(cx - dp(3.6f), cy + dp(0.2f), cx + dp(3.6f), cy + dp(0.2f), strokePaint)
                canvas.drawLine(cx - dp(3.6f), cy + dp(3.8f), cx + dp(1.8f), cy + dp(3.8f), strokePaint)
            }
            Icon.VOICE_MIC -> {
                val capW = dp(3.0f)
                val capH = dp(4.8f)
                val micCy = cy - dp(2.4f)
                rect.set(cx - capW, micCy - capH, cx + capW, micCy + capH * 0.75f)
                canvas.drawRoundRect(rect, capW, capW, strokePaint)
                val arcR = dp(5.8f)
                rect.set(cx - arcR, micCy - dp(2.2f), cx + arcR, micCy + dp(5.5f))
                canvas.drawArc(rect, 0f, 180f, false, strokePaint)
                canvas.drawLine(cx, micCy + dp(5.5f), cx, cy + dp(7.6f), strokePaint)
                canvas.drawLine(cx - dp(3.2f), cy + dp(7.6f), cx + dp(3.2f), cy + dp(7.6f), strokePaint)
            }
            Icon.ONE_HANDED -> {
                // Outer phone/screen frame + docked mini-keyboard block inside
                val ow = dp(8.0f)
                val oh = dp(6.8f)
                rect.set(cx - ow, cy - oh, cx + ow, cy + oh)
                canvas.drawRoundRect(rect, dp(2.6f), dp(2.6f), strokePaint)
                fillPaint.alpha = 190
                rect.set(cx - dp(1.2f), cy - dp(1.5f), cx + ow - dp(2.0f), cy + oh - dp(2.0f))
                canvas.drawRoundRect(rect, dp(1.4f), dp(1.4f), fillPaint)
                fillPaint.alpha = 255
            }
            Icon.EMOJI_SMILE -> {
                val r = dp(7.8f)
                canvas.drawCircle(cx, cy, r, strokePaint)
                canvas.drawCircle(cx - dp(2.8f), cy - dp(1.8f), dp(1.1f), fillPaint)
                canvas.drawCircle(cx + dp(2.8f), cy - dp(1.8f), dp(1.1f), fillPaint)
                rect.set(cx - dp(3.8f), cy - dp(1.2f), cx + dp(3.8f), cy + dp(4.2f))
                canvas.drawArc(rect, 15f, 150f, false, strokePaint)
            }
            Icon.HIDE_KEYBOARD -> {
                // Top horizontal bar + clean downward chevron
                val dx = dp(5.6f)
                val dy = dp(3.0f)
                path.reset()
                path.moveTo(cx - dx, cy - dy * 0.5f)
                path.lineTo(cx, cy + dy * 1.1f)
                path.lineTo(cx + dx, cy - dy * 0.5f)
                canvas.drawPath(path, strokePaint)
                canvas.drawLine(cx - dx, cy + dp(6.2f), cx + dx, cy + dp(6.2f), strokePaint)
            }
            Icon.CLOSE_X -> {
                val r = dp(4.8f)
                canvas.drawLine(cx - r, cy - r, cx + r, cy + r, strokePaint)
                canvas.drawLine(cx + r, cy - r, cx - r, cy + r, strokePaint)
            }
            Icon.TRAD_HAN -> {
                textPaint.color = fg
                textPaint.textSize = dp(13.5f)
                val label = if (badgeText.isNotEmpty()) badgeText else "繁"
                val rFrame = dp(7.8f)
                rect.set(cx - rFrame, cy - rFrame, cx + rFrame, cy + rFrame)
                canvas.drawRoundRect(rect, dp(3.5f), dp(3.5f), strokePaint)
                val fm = textPaint.fontMetrics
                canvas.drawText(label, cx, cy - (fm.ascent + fm.descent) / 2f, textPaint)
            }
            Icon.SETTINGS_SLIDERS -> {
                val lx = cx - dp(7.2f)
                val rx = cx + dp(7.2f)
                val y1 = cy - dp(4.4f)
                val y2 = cy + dp(4.4f)
                canvas.drawLine(lx, y1, rx, y1, strokePaint)
                canvas.drawLine(lx, y2, rx, y2, strokePaint)
                canvas.drawCircle(cx - dp(2.4f), y1, dp(2.3f), fillPaint)
                canvas.drawCircle(cx + dp(2.6f), y2, dp(2.3f), fillPaint)
            }
        }
    }
}

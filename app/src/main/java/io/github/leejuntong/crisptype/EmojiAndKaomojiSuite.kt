// SPDX-License-Identifier: LicenseRef-MITNC-1.1
// Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.

package io.github.leejuntong.crisptype

import android.content.Context
import java.util.Locale

/**
 * CrispType (轻言) v2.1.0 — Rich Categorized Emoji (530+) & Kaomoji (175+) Suite,
 * On-Device Recent Favorites Memory, Grapheme-Cluster Safe Emoji Backspace,
 * and Dual Emoji + Kaomoji Inline Candidate Decorator.
 */
object EmojiAndKaomojiSuite {

    enum class DrawerMode(val pillTitle: String) {
        EMOJI("😊 表情"),
        KAOMOJI("颜文字"),
        SYMBOLS("# 符号")
    }

    data class ItemCategory(
        val id: String,
        val title: String,
        val defaultColumns: Int,
        val items: List<String>
    )

    private const val PREFS_FILE = "crisptype_emoji_kaomoji_v210"
    private const val KEY_RECENT_EMOJI = "recent_emoji_v1"
    private const val KEY_RECENT_KAOMOJI = "recent_kaomoji_v1"
    private const val KEY_RECENT_SYMBOL = "recent_symbol_v1"
    private const val MAX_RECENT_SYMBOL = 28
    private const val KEY_LAST_EXPRESSIVE_MODE = "last_expressive_mode"
    private const val SEP = "\u001F"
    private const val MAX_RECENT_EMOJI = 28
    private const val MAX_RECENT_KAOMOJI = 18

    private val DEFAULT_SEED_EMOJIS = listOf(
        "😊", "😂", "🤣", "🥹", "😍", "🥰", "😘",
        "😭", "🥺", "🤔", "😎", "🥳", "😅", "🙄",
        "👍", "🙏", "👏", "🫶", "❤️", "🔥", "✨",
        "🎉", "✅", "❌", "🚀", "🧋", "🐱", "🐶"
    )

    private val DEFAULT_SEED_KAOMOJIS = listOf(
        "(≧▽≦)", "(｡･ω･｡)", "(*^▽^*)", "(•̀ᴗ•́)و",
        "(｡･ω･｡)ﾉ♡", "(づ｡◕‿‿◕｡)づ", "¯\\_(ツ)_/¯", "_(:з」∠)_",
        "(╥﹏╥)", "( ´･･)ﾉ(._.`)", "(ง •_•)ง", "(╯°□°）╯︵ ┻━┻"
    )

    val EMOJI_CATEGORIES: List<ItemCategory> = listOf(
        ItemCategory(
            id = "smileys",
            title = "笑脸",
            defaultColumns = 7,
            items = listOf(
                "😊", "😀", "😃", "😄", "😁", "😆", "😅",
                "😂", "🤣", "🥲", "🥹", "☺️", "😇", "🙂",
                "🙃", "😉", "😌", "😍", "🥰", "😘", "😗",
                "😙", "😚", "😋", "😛", "😝", "😜", "🤪",
                "🤨", "🧐", "🤓", "😎", "🥸", "🤩", "🥳",
                "😏", "😒", "😞", "😔", "😟", "😕", "🙁",
                "☹️", "😣", "😖", "😫", "😩", "🥺", "😢",
                "😭", "😤", "😠", "😡", "🤬", "🤯", "😳",
                "🥵", "🥶", "😱", "😨", "😰", "😥", "😓",
                "🤗", "🤔", "🫣", "🤭", "🫢", "🫡", "🤫",
                "🫠", "🤥", "😶", "🫥", "😐", "😑", "😬",
                "🫨", "🙄", "😯", "😦", "😧", "😮", "😲",
                "🥱", "😴", "🤤", "😪", "😵", "😵‍💫", "🤐",
                "🥴", "🤢", "🤮", "🤧", "😷", "🤒", "🤕",
                "🤑", "🤠", "😈", "👿", "👻", "💀", "☠️",
                "🤡", "💩", "🤖", "👽", "👾", "🎃", "😺",
                "😸", "😹", "😻", "😼", "😽", "🙀", "😿"
            )
        ),
        ItemCategory(
            id = "gestures_hearts",
            title = "手势",
            defaultColumns = 7,
            items = listOf(
                "👍", "👎", "👏", "🙌", "👐", "🤲", "🤝",
                "🙏", "✌️", "🤞", "🫰", "🤟", "🤘", "👌",
                "🤌", "🤏", "👈", "👉", "👆", "👇", "☝️",
                "✋", "🤚", "🖐️", "🖖", "👋", "🤙", "💪",
                "🦾", "✍️", "🤳", "💅", "🫶", "🫂", "🙇",
                "🤦", "🤷", "🙆", "🙅", "🙋", "🫡", "💃",
                "❤️", "🧡", "💛", "💚", "💙", "💜", "🖤",
                "🤍", "🤎", "💔", "❤️‍🔥", "❤️‍🩹", "❣️", "💕",
                "💞", "💓", "💗", "💖", "💘", "💝", "💟",
                "💋", "💯", "💢", "💥", "💫", "💦", "💨",
                "💬", "💭", "🗯️", "💤", "👀", "🧠", "🫀"
            )
        ),
        ItemCategory(
            id = "animals_nature",
            title = "萌宠",
            defaultColumns = 7,
            items = listOf(
                "🐱", "🐈", "🐈‍⬛", "🐶", "🐕", "🐩", "🐭",
                "🐹", "🐰", "🦊", "🐻", "🐼", "🐻‍❄️", "🐨",
                "🐯", "🦁", "🐮", "🐷", "🐸", "🐵", "🙈",
                "🙉", "🙊", "🐔", "🐧", "🐦", "🐤", "🐣",
                "🐥", "🦆", "🦅", "🦉", "🦇", "🐺", "🐴",
                "🦄", "🐝", "🐛", "🦋", "🐌", "🐞", "🐢",
                "🐍", "🦖", "🦕", "🐙", "🦑", "🦐", "🦞",
                "🦀", "🐡", "🐠", "🐟", "🐬", "🐳", "🦈",
                "🦢", "🦩", "🦚", "🦜", "🌸", "🌹", "🌺",
                "🌻", "🌼", "🌷", "🌱", "🪴", "🌲", "🌳",
                "🌴", "🌵", "🍀", "🍁", "🍂", "🍃", "☀️",
                "🌤️", "⛅", "🌧️", "⛈️", "❄️", "☃️", "🌈",
                "🌙", "⭐", "🌟", "✨", "⚡", "🔥", "🌊"
            )
        ),
        ItemCategory(
            id = "food_drink",
            title = "美食",
            defaultColumns = 7,
            items = listOf(
                "🧋", "☕", "🍵", "🧃", "🥛", "🍺", "🍻",
                "🥂", "🍷", "🥃", "🍸", "🍹", "🍾", "🧊",
                "🍎", "🍐", "🍊", "🍋", "🍌", "🍉", "🍇",
                "🍓", "🫐", "🍒", "🍑", "🥭", "🍍", "🥥",
                "🥝", "🍅", "🥑", "🍆", "🥔", "🥕", "🌽",
                "🌶️", "🥒", "🥬", "🥦", "🧄", "🧅", "🍄",
                "🥜", "🌰", "🍞", "🥐", "🥖", "🥯", "🥞",
                "🧇", "🧀", "🍖", "🍗", "🥩", "🥓", "🍔",
                "🍟", "🍕", "🌭", "🥪", "🌮", "🌯", "🥗",
                "🥘", "🍝", "🍜", "🍲", "🍛", "🍣", "🍱",
                "🥟", "🦪", "🍤", "🍙", "🍚", "🍘", "🍥",
                "🥮", "🍢", "🍡", "🍧", "🍨", "🍦", "🧁",
                "🍰", "🎂", "🍮", "🍭", "🍬", "🍫", "🍿",
                "🍩", "🍪", "🍯", "🥢", "🍽️", "🥄", "🍴"
            )
        ),
        ItemCategory(
            id = "celebration_fun",
            title = "娱乐",
            defaultColumns = 7,
            items = listOf(
                "🎉", "🎊", "🎈", "🎂", "🎀", "🎁", "🧧",
                "🎇", "🎆", "🧨", "✨", "🪄", "🪩", "🏆",
                "🥇", "🥈", "🥉", "🏅", "🎖️", "🎗️", "🎫",
                "🎟️", "🎪", "🎭", "🎨", "🎬", "🎤", "🎧",
                "🎼", "🎹", "🥁", "🎷", "🎺", "🎸", "🎻",
                "🎲", "♟️", "🎯", "🎳", "🎮", "🕹️", "🎰",
                "🧩", "🧸", "🪅", "🪆", "⚽", "🏀", "🏈",
                "⚾", "🥎", "🎾", "🏐", "🏉", "🎱", "🏓",
                "🏸", "🥊", "🥋", "⛳", "⛸️", "🎣", "🤿",
                "🎿", "🛷", "🏃", "🚴", "🏊", "🧘", "🛌"
            )
        ),
        ItemCategory(
            id = "tech_office",
            title = "数码",
            defaultColumns = 7,
            items = listOf(
                "💻", "🖥️", "🖨️", "⌨️", "🖱️", "💽", "💾",
                "💿", "📀", "📱", "📲", "☎️", "📞", "📺",
                "📷", "📸", "📹", "🎥", "🎙️", "🧭", "⏱️",
                "⏰", "🔋", "🪫", "🔌", "💡", "🔦", "🕯️",
                "💰", "💴", "💵", "💶", "💷", "💸", "💳",
                "🧾", "💎", "⚖️", "🧰", "🔧", "🔨", "🛠️",
                "🔩", "⚙️", "🧪", "🧬", "🔬", "🔭", "📡",
                "💉", "💊", "🩹", "🩺", "📚", "📖", "🔖",
                "📝", "✏️", "🖊️", "🖌️", "📁", "📂", "📅",
                "📆", "📈", "📉", "📊", "📋", "📌", "📍",
                "📎", "📏", "📐", "✂️", "🔒", "🔓", "🔑",
                "🛡️", "🪪", "📦", "📫", "📣", "🔔", "🔕"
            )
        ),
        ItemCategory(
            id = "travel_badges",
            title = "出行",
            defaultColumns = 7,
            items = listOf(
                "🚀", "🛸", "✈️", "🛫", "🛬", "🚁", "🚂",
                "🚆", "🚇", "🚉", "🚌", "🚑", "🚒", "🚓",
                "🚕", "🚗", "🚙", "🚚", "🏎️", "🏍️", "🛵",
                "🚲", "🛴", "⛽", "🚨", "🚥", "🚦", "⚓",
                "⛵", "🚤", "🚢", "🗽", "🗼", "🏰", "🏯",
                "🎡", "🎢", "🏖️", "🏝️", "⛰️", "🗻", "🏕️",
                "🏠", "🏡", "🏢", "🏥", "🏦", "🏨", "🏫",
                "✅", "❌", "⭕", "❗", "❓", "‼️", "⁉️",
                "⚠️", "🚫", "♻️", "💯", "🆕", "🆓", "🆗",
                "🆙", "🆒", "🆚", "🔝", "🔜", "🔄", "🔁"
            )
        )
    )

    val KAOMOJI_CATEGORIES: List<ItemCategory> = listOf(
        ItemCategory(
            id = "happy_cute",
            title = "开心",
            defaultColumns = 3,
            items = listOf(
                "(≧▽≦)", "(｡･ω･｡)", "(*^▽^*)",
                "( ´▽` )ﾉ", "(•̀ᴗ•́)و", "(〃'▽'〃)",
                "(๑•̀ㅂ•́)و✧", "ヾ(≧▽≦*)o", "(*≧ω≦)",
                "(✿◡‿◡)", "(｡♥‿♥｡)", "o(*￣▽￣*)ブ",
                "(☆▽☆)", "(๑˃̵ᴗ˂̵)و", "٩(๑>◡<๑)۶",
                "♪(^∇^*)", "(●'◡'●)", "(*^‿^*)",
                "(≧∀≦)ゞ", "╰(*°▽°*)╯", "(◍•ᴗ•◍)",
                "(◕‿◕✿)", "(^_−)☆", "(〃∀〃)",
                "ヽ(✿ﾟ▽ﾟ)ノ", "(๑´ڡ`๑)", "( =①ω①=)",
                "(ﾉ◕ヮ◕)ﾉ*:･ﾟ✧", "✧*｡٩(ˊᗜˋ*)و✧*｡", "(*˘︶˘*).｡.:*♡",
                "☆*: .｡. o(≧▽≦)o .｡.:*☆", "(o゜▽゜)o☆"
            )
        ),
        ItemCategory(
            id = "love_hug",
            title = "贴贴",
            defaultColumns = 3,
            items = listOf(
                "(づ￣ 3￣)づ", "(｡･ω･｡)ﾉ♡", "(´▽`ʃ♡ƪ)",
                "(♥ω♥*)", "(´,,•ω•,,)♡", "(*´∀`)~♥",
                "(✿ ♥‿♥)", "(つ´ω`)つ", "(♡˙︶˙♡)",
                "(*╯3╰)", "(´ε｀ )♡", "(◍•ᴗ•◍)❤",
                "( ˘ ³˘)♥", "(*´艸`*)", "(〃▽〃)",
                "(*ﾉωﾉ)", "(´∀｀)♡", "ヽ(♡‿♡)ノ",
                "(づ｡◕‿‿◕｡)づ", "(っ´ω`)ﾉ(╥ω╥)",
                "(っ˘з(˘⌣˘ )", "(⊃｡•́‿•̀｡)⊃",
                "(⁄ ⁄•⁄ω⁄•⁄ ⁄)", "♡(*´∀｀*)人(*´∀｀*)♡"
            )
        ),
        ItemCategory(
            id = "shock_awkward",
            title = "震惊",
            defaultColumns = 3,
            items = listOf(
                "¯\\_(ツ)_/¯", "(¬_¬)", "(⊙_⊙)",
                "(°ー°〃)", "(；一_一)", "(￣_￣|||)",
                "(⊙x⊙;)", "(°ロ°)", "(￣▽￣)\"",
                "(-_-;)", "(・_・;)", "(´-ω-`)",
                "(￣ー￣)", "(눈_눈)", "(◐‿◑)",
                "(⊙_⊙)？", "Σ(ﾟдﾟ;)", "(⁰▿⁰)",
                "(・・?)", "╮(╯▽╰)╭", "┐(´д｀)┌",
                "┐(￣ヘ￣)┌", "(￣ε(#￣)", "( ´_ゝ｀)",
                "(⊙﹏⊙)", "Σ(っ °Д °;)っ", "━━∑(￣□￣*|||━━"
            )
        ),
        ItemCategory(
            id = "sad_lazy",
            title = "躺平",
            defaultColumns = 3,
            items = listOf(
                "(╥﹏╥)", "( T_T )", "_(:з」∠)_",
                "(:3[▓▓]", "(´；ω；`)", "(｡•́︿•̀｡)",
                "( >﹏<。)", "(ಥ_ಥ)", "(つД`)ノ",
                "QAQ", "TAT", "QwQ",
                "qvq", "〒_〒", "(˘•ω•˘)",
                "o(╥﹏╥)o", "(；′⌒`)", "(っ °Д °;)っ",
                "orz", "OTZ", "(；へ：)",
                "(っ- ‸ - ς)", "(｡•ˇ‸ˇ•｡)", "( ´•̥̥̥ω•̥̥̥` )",
                "( ´･･)ﾉ(._.`)", "(;´༎ຶД༎ຶ`)", "(´-﹏-`；)"
            )
        ),
        ItemCategory(
            id = "smug_flip",
            title = "得意",
            defaultColumns = 3,
            items = listOf(
                "(ง •_•)ง", "(￣︶￣)↗", "(▀̿Ĺ̯▀̿ ̿)",
                "( •̀ ω •́ )✧", "(｀・ω・´)", "╭(╯^╰)╮",
                "(￣^￣)ゞ", "(╬ Ò﹏Ó)", "(ノ｀Д´)ノ",
                "(▼皿▼#)", "(ง'̀-'́)ง", "┌( ಠ_ಠ)┘",
                "(σ｀д′)σ", "(￣_,￣ )", "✧(≖ ◡ ≖✿)",
                "(¬‿¬)", "φ(゜▽゜*)♪", "(╬▔皿▔)╯",
                "(╯°□°）╯︵ ┻━┻", "┬─┬ ノ( ' - 'ノ)",
                "哼(ˉ(∞)ˉ)唧", "┻━┻ ︵ヽ(`Д´)ﾉ︵ ┻━┻"
            )
        ),
        ItemCategory(
            id = "pets_daily",
            title = "日常",
            defaultColumns = 3,
            items = listOf(
                "(=^･ω･^=)", "(=^･ｪ･^=)", "ฅ^•ﻌ•^ฅ",
                "(ฅ´ω`ฅ)", "ʕ•ᴥ•ʔ", "ଲ(ⓛ ω ⓛ)ଲ",
                "(｡･∀･)ﾉﾞ", "( ^_^ )/~~", "٩(ˊᗜˋ*)و",
                "(￣～￣)嚼!", "(￣┰￣*)", "( ˘•ω•˘ )",
                "(乂｀д´)", "(￣▽￣)~*", "ヾ(•ω•`)o",
                "(*￣3￣)╭", "ヾ(^▽^*)))", "(～￣▽￣)～",
                "[]~(￣▽￣)~*", "(¦3[▓▓]", "(∪.∪ )...zzz",
                "૮₍ ˶ᵔ ᵕ ᵔ˶ ₎ა", "૮꒰ ˶• ༝ •˶꒱ა", "( ´･･)ﾉ(._.`)摸摸",
                "早安(｡･∀･)ﾉﾞ", "晚安(:3[▓▓]", "加油(ง •_•)ง", "收到(￣^￣)ゞ"
            )
        )
    )

    fun getLastExpressiveMode(context: Context): DrawerMode {
        val sp = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
        return if (sp.getString(KEY_LAST_EXPRESSIVE_MODE, "EMOJI") == "KAOMOJI") {
            DrawerMode.KAOMOJI
        } else {
            DrawerMode.EMOJI
        }
    }

    fun saveLastExpressiveMode(context: Context, mode: DrawerMode) {
        if (mode == DrawerMode.EMOJI || mode == DrawerMode.KAOMOJI) {
            context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LAST_EXPRESSIVE_MODE, mode.name)
                .apply()
        }
    }

    fun getRecentEmojis(context: Context): List<String> {
        val raw = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
            .getString(KEY_RECENT_EMOJI, null)
        if (raw.isNullOrBlank()) return DEFAULT_SEED_EMOJIS
        val parsed = raw.split(SEP).filter { it.isNotBlank() }
        return if (parsed.isEmpty()) DEFAULT_SEED_EMOJIS else parsed
    }

    fun getRecentKaomojis(context: Context): List<String> {
        val raw = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
            .getString(KEY_RECENT_KAOMOJI, null)
        if (raw.isNullOrBlank()) return DEFAULT_SEED_KAOMOJIS
        val parsed = raw.split(SEP).filter { it.isNotBlank() }
        return if (parsed.isEmpty()) DEFAULT_SEED_KAOMOJIS else parsed
    }

    fun recordEmojiUsed(context: Context, emoji: String, isIncognito: Boolean) {
        if (isIncognito || emoji.isBlank()) return
        val list = ArrayList<String>(MAX_RECENT_EMOJI + 2)
        list.add(emoji)
        for (item in getRecentEmojis(context)) {
            if (item != emoji && list.size < MAX_RECENT_EMOJI) list.add(item)
        }
        context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RECENT_EMOJI, list.joinToString(SEP))
            .apply()
    }

    private val DEFAULT_SEED_SYMBOLS = listOf(
        "，", "。", "？", "！", "、", "：", "；", "“”",
        "（）", "【】", "《》", "——", "…", "·", "～", "@",
        "#", "¥", "%", "&", "*", "+", "-", "=",
        "/", "_", "「」", "→"
    )

    fun getRecentSymbols(context: Context): List<String> {
        val raw = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
            .getString(KEY_RECENT_SYMBOL, null)
        if (raw.isNullOrBlank()) return DEFAULT_SEED_SYMBOLS
        val parsed = raw.split(SEP).filter { it.isNotBlank() }
        if (parsed.isEmpty()) return DEFAULT_SEED_SYMBOLS
        val merged = ArrayList<String>(MAX_RECENT_SYMBOL)
        for (s in parsed) if (s !in merged) merged.add(s)
        for (s in DEFAULT_SEED_SYMBOLS) {
            if (merged.size >= MAX_RECENT_SYMBOL) break
            if (s !in merged) merged.add(s)
        }
        return merged.take(MAX_RECENT_SYMBOL)
    }

    fun recordSymbolUsed(context: Context, symbol: String, isIncognito: Boolean) {
        if (isIncognito || symbol.isBlank()) return
        val list = ArrayList<String>(MAX_RECENT_SYMBOL + 2)
        list.add(symbol)
        for (old in getRecentSymbols(context)) {
            if (old != symbol && list.size < MAX_RECENT_SYMBOL) list.add(old)
        }
        context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RECENT_SYMBOL, list.joinToString(SEP))
            .apply()
    }

    fun recordKaomojiUsed(context: Context, kaomoji: String, isIncognito: Boolean) {
        if (isIncognito || kaomoji.isBlank()) return
        val list = ArrayList<String>(MAX_RECENT_KAOMOJI + 2)
        list.add(kaomoji)
        for (item in getRecentKaomojis(context)) {
            if (item != kaomoji && list.size < MAX_RECENT_KAOMOJI) list.add(item)
        }
        context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RECENT_KAOMOJI, list.joinToString(SEP))
            .apply()
    }

    fun chunkKaomojiRows(items: List<String>, baseCols: Int = 3): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var current = ArrayList<String>(baseCols)
        var targetCols = baseCols
        for (item in items) {
            val itemNeedsWide = item.length >= 12
            if (current.isEmpty()) {
                targetCols = if (itemNeedsWide) 2 else baseCols
                current.add(item)
            } else if (itemNeedsWide && targetCols > 2) {
                if (current.size == 1) {
                    targetCols = 2
                    current.add(item)
                    rows.add(current)
                    current = ArrayList(baseCols)
                } else {
                    rows.add(current)
                    current = ArrayList(2)
                    targetCols = 2
                    current.add(item)
                }
            } else {
                current.add(item)
                if (current.size >= targetCols) {
                    rows.add(current)
                    current = ArrayList(baseCols)
                }
            }
        }
        if (current.isNotEmpty()) rows.add(current)
        return rows
    }

    private fun isEmojiModifierOrVariation(cp: Int): Boolean =
        cp == 0xFE0E || cp == 0xFE0F || cp == 0x20E3 ||
            cp in 0x1F3FB..0x1F3FF || cp in 0xE0020..0xE007F ||
            Character.getType(cp) == Character.NON_SPACING_MARK.toInt() ||
            Character.getType(cp) == Character.ENCLOSING_MARK.toInt()

    private fun isRegionalIndicator(cp: Int): Boolean = cp in 0x1F1E6..0x1F1FF

    fun computeLastGraphemeClusterLength(beforeCursor: String): Int {
        val len = beforeCursor.length
        if (len == 0) return 0
        if (len == 1) return 1

        var cursor = len

        fun stepBackBaseAndModifiers(): Int {
            while (cursor > 0) {
                val cp = Character.codePointBefore(beforeCursor, cursor)
                val w = Character.charCount(cp)
                if (isEmojiModifierOrVariation(cp) && cursor - w > 0) {
                    cursor -= w
                } else {
                    cursor -= w
                    return cp
                }
            }
            return 0
        }

        val lastBase = stepBackBaseAndModifiers()

        if (isRegionalIndicator(lastBase) && cursor > 0) {
            var rCount = 0
            var probe = cursor
            while (probe > 0) {
                val cp = Character.codePointBefore(beforeCursor, probe)
                if (!isRegionalIndicator(cp)) break
                rCount++
                probe -= Character.charCount(cp)
            }
            if (rCount % 2 == 1) {
                val prevCp = Character.codePointBefore(beforeCursor, cursor)
                cursor -= Character.charCount(prevCp)
            }
            return (len - cursor).coerceAtLeast(1)
        }

        while (cursor > 0) {
            val prevCp = Character.codePointBefore(beforeCursor, cursor)
            if (prevCp == 0x200D && cursor - 1 > 0) {
                cursor -= 1
                stepBackBaseAndModifiers()
            } else {
                break
            }
        }

        return (len - cursor).coerceAtLeast(1)
    }

    fun resolveShortcutCandidates(cleanKeyLower: String): List<DynamicCandidateMacros.MacroCandidate> =
        when (cleanKeyLower) {
            "ywz", "yanwenzi" -> listOf(
                DynamicCandidateMacros.MacroCandidate("(≧▽≦)", "颜文字", 1),
                DynamicCandidateMacros.MacroCandidate("_(:з」∠)_", "颜文字", 2),
                DynamicCandidateMacros.MacroCandidate("¯\\_(ツ)_/¯", "颜文字", 3),
                DynamicCandidateMacros.MacroCandidate("(｡･ω･｡)ﾉ♡", "颜文字", 4),
                DynamicCandidateMacros.MacroCandidate("(╯°□°）╯︵ ┻━┻", "颜文字", 5),
                DynamicCandidateMacros.MacroCandidate("(╥﹏╥)", "颜文字", 6),
                DynamicCandidateMacros.MacroCandidate("(•̀ᴗ•́)و", "颜文字", 7),
                DynamicCandidateMacros.MacroCandidate("(=^･ω･^=)", "颜文字", 8)
            )
            "bq", "biaoqing", "emoji" -> listOf(
                DynamicCandidateMacros.MacroCandidate("😊", "表情", 1),
                DynamicCandidateMacros.MacroCandidate("😂", "表情", 2),
                DynamicCandidateMacros.MacroCandidate("🤣", "表情", 3),
                DynamicCandidateMacros.MacroCandidate("🥹", "表情", 4),
                DynamicCandidateMacros.MacroCandidate("❤️", "表情", 5),
                DynamicCandidateMacros.MacroCandidate("👍", "表情", 6),
                DynamicCandidateMacros.MacroCandidate("🎉", "表情", 7),
                DynamicCandidateMacros.MacroCandidate("🔥", "表情", 8)
            )
            else -> emptyList()
        }

    private val WORD_TO_EXPRESSIONS: Map<String, List<String>> = mapOf(
        "开心" to listOf("😊", "(≧▽≦)"),
        "高兴" to listOf("😄", "(*^▽^*)"),
        "快乐" to listOf("🥳", "ヾ(≧▽≦*)o"),
        "好耶" to listOf("🥳", "╰(*°▽°*)╯"),
        "太棒了" to listOf("🎉", "(๑•̀ㅂ•́)و✧"),
        "哈哈" to listOf("😂", "(≧▽≦)"),
        "哈哈哈" to listOf("🤣", "ヾ(≧▽≦*)o"),
        "哈哈哈哈" to listOf("🤣", "(≧▽≦)"),
        "笑死" to listOf("🤣", "😂"),
        "笑哭" to listOf("😂", "🤣"),
        "微笑" to listOf("🙂", "(✿◡‿◡)"),
        "卖萌" to listOf("🥺", "(｡･ω･｡)"),
        "可爱" to listOf("🥰", "(｡･ω･｡)"),
        "乖巧" to listOf("🥰", "(●'◡'●)"),
        "嘻嘻" to listOf("😁", "(*^‿^*)"),
        "嘿嘿" to listOf("🤭", "(〃'▽'〃)"),
        "得意" to listOf("😎", "(￣︶￣)↗"),
        "酷" to listOf("😎", "(▀̿Ĺ̯▀̿ ̿)"),
        "帅" to listOf("😎", "( •̀ ω •́ )✧"),
        "喜欢" to listOf("❤️", "(｡･ω･｡)ﾉ♡"),
        "爱你" to listOf("❤️", "( ˘ ³˘)♥"),
        "爱心" to listOf("❤️", "💕"),
        "比心" to listOf("🫶", "(｡･ω･｡)ﾉ♡"),
        "贴贴" to listOf("🫂", "(づ｡◕‿‿◕｡)づ"),
        "抱抱" to listOf("🫂", "(づ￣ 3￣)づ"),
        "摸摸" to listOf("🫂", "( ´･･)ﾉ(._.` )".replace(" )", ")")),
        "摸摸头" to listOf("🫂", "( ´･･)ﾉ(._.` )".replace(" )", ")")),
        "亲亲" to listOf("😘", "(*╯3╰)"),
        "么么哒" to listOf("😘", "(づ￣ 3￣)づ"),
        "害羞" to listOf("☺️", "(⁄ ⁄•⁄ω⁄•⁄ ⁄)"),
        "脸红" to listOf("😳", "(〃▽〃)"),
        "感动" to listOf("🥹", "(´▽`ʃ♡ƪ)"),
        "哭" to listOf("😭", "(╥﹏╥)"),
        "大哭" to listOf("😭", "o(╥﹏╥)o"),
        "泪目" to listOf("🥹", "(´；ω；`)"),
        "破防" to listOf("🥹", "(╥﹏╥)"),
        "难过" to listOf("😢", "(｡•́︿•̀｡)"),
        "伤心" to listOf("💔", "(ಥ_ಥ)"),
        "心碎" to listOf("💔", "😢"),
        "委屈" to listOf("🥺", "(｡•́︿•̀｡)"),
        "求求" to listOf("🥺", "🙏"),
        "拜托" to listOf("🙏", "(•̀ᴗ•́)و"),
        "叹气" to listOf("😮‍💨", "(´-ω-`)"),
        "心累" to listOf("😮‍💨", "_(:з」∠)_"),
        "无语" to listOf("😅", "¯\\_(ツ)_/¯"),
        "摊手" to listOf("🤷", "¯\\_(ツ)_/¯"),
        "尴尬" to listOf("😅", "(￣_￣|||)"),
        "流汗" to listOf("💦", "(-_-;)"),
        "汗颜" to listOf("😅", "(￣▽￣)\""),
        "裂开" to listOf("🫠", "━━∑(￣□￣*|||━━"),
        "社死" to listOf("🫠", "🫣"),
        "躺平" to listOf("🛌", "_(:з」∠)_"),
        "摆烂" to listOf("🫠", "_(:з」∠)_"),
        "咸鱼" to listOf("🐟", "_(:з」∠)_"),
        "佛系" to listOf("🧘", "(￣ー￣)"),
        "吃瓜" to listOf("🍉", "👀"),
        "围观" to listOf("👀", "🍉"),
        "小丑" to listOf("🤡", "🃏"),
        "幽灵" to listOf("👻", "💀"),
        "生气" to listOf("😠", "╭(╯^╰)╮"),
        "愤怒" to listOf("😡", "(╬ Ò﹏Ó)"),
        "掀桌" to listOf("(╯°□°）╯︵ ┻━┻", "😡"),
        "哼" to listOf("😤", "╭(╯^╰)╮"),
        "白眼" to listOf("🙄", "(¬_¬)"),
        "震惊" to listOf("😱", "Σ(っ °Д °;)っ"),
        "惊讶" to listOf("😮", "(⊙_⊙)"),
        "懵" to listOf("😵‍💫", "(⊙_⊙)？"),
        "害怕" to listOf("😨", "(⊙﹏⊙)"),
        "救命" to listOf("🆘", "Σ(っ °Д °;)っ"),
        "困" to listOf("🥱", "(:3[▓▓]"),
        "睡觉" to listOf("😴", "(∪.∪ )...zzz"),
        "晚安" to listOf("🌙", "(:3[▓▓]"),
        "早安" to listOf("☀️", "(｡･∀･)ﾉﾞ"),
        "早上好" to listOf("☀️", "(｡･∀･)ﾉﾞ"),
        "你好" to listOf("👋", "( ´▽` )ﾉ"),
        "哈喽" to listOf("👋", "(｡･∀･)ﾉﾞ"),
        "拜拜" to listOf("👋", "( ^_^ )/~~"),
        "再见" to listOf("👋", "( ^_^ )/~~"),
        "加油" to listOf("💪", "(ง •_•)ง"),
        "冲" to listOf("🚀", "٩(ˊᗜˋ*)و"),
        "冲鸭" to listOf("🚀", "٩(ˊᗜˋ*)و"),
        "起飞" to listOf("🛫", "🚀"),
        "点赞" to listOf("👍", "(๑•̀ㅂ•́)و✧"),
        "赞" to listOf("👍", "✨"),
        "厉害" to listOf("👍", "(•̀ᴗ•́)و"),
        "棒" to listOf("👍", "(๑˃̵ᴗ˂̵)و"),
        "牛" to listOf("🐮", "👍"),
        "牛逼" to listOf("🔥", "👍"),
        "强" to listOf("💪", "👍"),
        "鼓掌" to listOf("👏", "🎉"),
        "握手" to listOf("🤝", "🙌"),
        "好的" to listOf("👌", "(•̀ᴗ•́)و"),
        "好滴" to listOf("👌", "(｡･ω･｡)"),
        "收到" to listOf("🫡", "(￣^￣)ゞ"),
        "安排" to listOf("👌", "(•̀ᴗ•́)و"),
        "没问题" to listOf("✅", "👌"),
        "完成" to listOf("✅", "🎉"),
        "搞定" to listOf("✅", "(๑•̀ㅂ•́)و✧"),
        "正确" to listOf("✅", "💯"),
        "满分" to listOf("💯", "✨"),
        "错误" to listOf("❌", "⚠️"),
        "达咩" to listOf("❌", "(乂｀д´)"),
        "警告" to listOf("⚠️", "🚨"),
        "注意" to listOf("⚠️", "📌"),
        "疑问" to listOf("❓", "(・・?)"),
        "思考" to listOf("🤔", "( ˘•ω•˘ )"),
        "想想" to listOf("🤔", "💭"),
        "谢谢" to listOf("🙏", "(´▽`ʃ♡ƪ)"),
        "感谢" to listOf("🙏", "❤️"),
        "辛苦了" to listOf("☕", "( ´▽` )ﾉ"),
        "庆祝" to listOf("🎉", "🥂"),
        "恭喜" to listOf("🎉", "🧧"),
        "撒花" to listOf("🎉", "ヽ(✿ﾟ▽ﾟ)ノ"),
        "生日" to listOf("🎂", "🎉"),
        "生日快乐" to listOf("🎂", "🥳"),
        "蛋糕" to listOf("🍰", "🎂"),
        "红包" to listOf("🧧", "💰"),
        "发财" to listOf("💰", "🧧"),
        "暴富" to listOf("💰", "💎"),
        "钱" to listOf("💰", "💸"),
        "礼物" to listOf("🎁", "🎀"),
        "干杯" to listOf("🍻", "[]~(￣▽￣)~*"),
        "啤酒" to listOf("🍺", "🍻"),
        "咖啡" to listOf("☕", "🧋"),
        "奶茶" to listOf("🧋", "(๑´ڡ`๑)"),
        "喝茶" to listOf("🍵", "☕"),
        "干饭" to listOf("🍚", "(๑´ڡ`๑)"),
        "吃饭" to listOf("🍚", "🥢"),
        "真香" to listOf("😋", "(๑´ڡ`๑)"),
        "好吃" to listOf("😋", "👍"),
        "火锅" to listOf("🍲", "🌶️"),
        "拉面" to listOf("🍜", "🥢"),
        "烧烤" to listOf("🍢", "🍺"),
        "汉堡" to listOf("🍔", "🍟"),
        "披萨" to listOf("🍕", "🧀"),
        "炸鸡" to listOf("🍗", "🍺"),
        "冰淇淋" to listOf("🍦", "🍧"),
        "苹果" to listOf("🍎", "🍏"),
        "西瓜" to listOf("🍉", "☀️"),
        "草莓" to listOf("🍓", "🍰"),
        "桃子" to listOf("🍑", "🌸"),
        "猫" to listOf("🐱", "(=^･ω･^=)"),
        "猫咪" to listOf("🐱", "(=^･ω･^=)"),
        "猫猫" to listOf("🐱", "(ฅ´ω`ฅ)"),
        "狗" to listOf("🐶", "ฅ^•ﻌ•^ฅ"),
        "狗狗" to listOf("🐶", "ฅ^•ﻌ•^ฅ"),
        "小熊" to listOf("🐻", "ʕ•ᴥ•ʔ"),
        "熊猫" to listOf("🐼", "🎋"),
        "兔子" to listOf("🐰", "૮₍ ˶ᵔ ᵕ ᵔ˶ ₎ა"),
        "独角兽" to listOf("🦄", "✨"),
        "花" to listOf("🌸", "🌹"),
        "樱花" to listOf("🌸", "✨"),
        "玫瑰" to listOf("🌹", "❤️"),
        "月亮" to listOf("🌙", "✨"),
        "太阳" to listOf("☀️", "🌤️"),
        "星星" to listOf("✨", "⭐"),
        "闪耀" to listOf("✨", "🌟"),
        "彩虹" to listOf("🌈", "☀️"),
        "下雨" to listOf("🌧️", "☔"),
        "下雪" to listOf("❄️", "☃️"),
        "闪电" to listOf("⚡", "⛈️"),
        "火" to listOf("🔥", "✨"),
        "火爆" to listOf("🔥", "🚀"),
        "手机" to listOf("📱", "📲"),
        "电脑" to listOf("💻", "🖥️"),
        "键盘" to listOf("⌨️", "💻"),
        "代码" to listOf("💻", "🚀"),
        "写代码" to listOf("💻", "☕"),
        "程序员" to listOf("🧑‍💻", "💻"),
        "bug" to listOf("🐛", "🔧"),
        "测试" to listOf("🧪", "✅"),
        "上线" to listOf("🚀", "🎉"),
        "搜索" to listOf("🔍", "📌"),
        "链接" to listOf("🔗", "📎"),
        "文件夹" to listOf("📁", "📂"),
        "相机" to listOf("📷", "📸"),
        "拍照" to listOf("📸", "✨"),
        "音乐" to listOf("🎵", "🎧"),
        "唱歌" to listOf("🎤", "🎶"),
        "电影" to listOf("🎬", "🍿"),
        "游戏" to listOf("🎮", "🕹️"),
        "读书" to listOf("📚", "📖"),
        "学习" to listOf("📖", "(•̀ᴗ•́)و"),
        "论文" to listOf("📝", "📚"),
        "工作" to listOf("💼", "💻"),
        "加班" to listOf("💻", "_(:з」∠)_"),
        "开会" to listOf("📅", "💬"),
        "飞机" to listOf("✈️", "🛫"),
        "旅行" to listOf("🧳", "✈️"),
        "度假" to listOf("🏖️", "🌴"),
        "汽车" to listOf("🚗", "🛣️"),
        "地铁" to listOf("🚇", "🚉"),
        "医院" to listOf("🏥", "🩺"),
        "吃药" to listOf("💊", "💧"),
        "运动" to listOf("🏃", "💪"),
        "篮球" to listOf("🏀", "🔥"),
        "足球" to listOf("⚽", "🏆"),
        "游泳" to listOf("🏊", "🌊"),
        "钥匙" to listOf("🔑", "🔒"),
        "锁" to listOf("🔒", "🛡️"),
        "安全" to listOf("🛡️", "🔒"),
        "happy" to listOf("😊", "(≧▽≦)"),
        "lol" to listOf("🤣", "😂"),
        "haha" to listOf("😂", "(≧▽≦)"),
        "love" to listOf("❤️", "🥰"),
        "heart" to listOf("❤️", "🫶"),
        "hug" to listOf("🫂", "(づ｡◕‿‿◕｡)づ"),
        "cry" to listOf("😭", "(╥﹏╥)"),
        "sad" to listOf("😢", "(｡•́︿•̀｡)"),
        "shrug" to listOf("🤷", "¯\\_(ツ)_/¯"),
        "fire" to listOf("🔥", "🚀"),
        "rocket" to listOf("🚀", "🔥"),
        "ok" to listOf("👌", "✅"),
        "thanks" to listOf("🙏", "❤️"),
        "party" to listOf("🎉", "🥳"),
        "coffee" to listOf("☕", "🧋"),
        "cat" to listOf("🐱", "(=^･ω･^=)"),
        "dog" to listOf("🐶", "ฅ^•ﻌ•^ฅ"),
        "cool" to listOf("😎", "✨")
    )

    fun lookupInlineDecorations(topWord: String): List<String> {
        val clean = topWord.trim()
        if (clean.isEmpty()) return emptyList()
        return WORD_TO_EXPRESSIONS[clean]
            ?: WORD_TO_EXPRESSIONS[clean.lowercase(Locale.ROOT)]
            ?: emptyList()
    }
}

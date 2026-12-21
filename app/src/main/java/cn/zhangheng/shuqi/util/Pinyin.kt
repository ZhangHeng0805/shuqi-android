package cn.zhangheng.shuqi.util

import android.icu.text.Transliterator
import java.nio.charset.Charset

/**
 * 取名字的首字母，用来做手机通讯录那种 A–Z 分组。
 *
 * 汉字转拼音优先用系统自带的 ICU（android.icu，API 29 起就有），
 * 它认识全部汉字，包括「焖」「崮」这类二级汉字和生僻姓。
 * 万一 ICU 拿不到（个别精简系统），退回 GB2312 一级汉字的编码区间判断：
 * 一级汉字本身按拼音排序，比编码就知道声母，代价是二级汉字会认不出来。
 * 数字、符号、认不出的统一归到 '#'，排在最后。
 */
object Pinyin {

    private val GBK: Charset = Charset.forName("GBK")

    // ICU 的汉字转拼音表，花一次钱，之后复用
    private val hanToLatin: Transliterator? by lazy {
        runCatching { Transliterator.getInstance("Han-Latin") }.getOrNull()
    }

    // 和下面 LETTERS 一一对应：每个声母在 GB2312 里的首个汉字编码（仅一级汉字有效）
    private val bounds = intArrayOf(
        0xB0A1, // A
        0xB0C5, // B
        0xB2C1, // C
        0xB4EE, // D
        0xB6EA, // E
        0xB7A2, // F
        0xB8C1, // G
        0xB9FE, // H
        0xBBF7, // J
        0xBFA6, // K
        0xC0AC, // L
        0xC2E8, // M
        0xC4C3, // N
        0xC5B6, // O
        0xC5BE, // P
        0xC6DA, // Q
        0xC8BB, // R
        0xC8F6, // S
        0xCBFA, // T
        0xCDDA, // W
        0xCEF4, // X
        0xD1B9, // Y
        0xD4D1  // Z
    )

    private const val LETTERS = "ABCDEFGHJKLMNOPQRSTWXYZ"

    /** 不是字母开头的，放最后的兜底分组 */
    const val OTHER: Char = '#'

    /** 首字母；空名字返回 '#' */
    fun initial(name: String): Char {
        val head = name.trim().firstOrNull() ?: return OTHER
        if (head in 'a'..'z') return head.uppercaseChar()
        if (head in 'A'..'Z') return head
        if (head in '0'..'9') return OTHER
        icuInitial(head)?.let { return it }
        return gbInitial(head)
    }

    /** ICU 结果形如「mèn」「cháng」，取第一个字母 */
    private fun icuInitial(c: Char): Char? {
        val py = runCatching { hanToLatin?.transliterate(c.toString()) }.getOrNull()
        if (py.isNullOrBlank()) return null
        val first = py.firstOrNull { it in 'a'..'z' || it in 'A'..'Z' } ?: return null
        return first.uppercaseChar()
    }

    /** 兜底：GB2312 一级汉字按编码区间推声母 */
    private fun gbInitial(c: Char): Char {
        val b = c.toString().toByteArray(GBK)
        if (b.size != 2) return OTHER
        val code = ((b[0].toInt() and 0xFF) shl 8) or (b[1].toInt() and 0xFF)
        if (code < bounds[0] || code > 0xD7F9) return OTHER
        var i = bounds.size - 1
        while (i >= 0 && code < bounds[i]) i--
        return if (i < 0) OTHER else LETTERS[i]
    }

    /** 分组顺序：A–Z 在前，'#' 最后 */
    fun sortKey(name: String): String {
        val c = initial(name)
        return if (c == OTHER) "ZZZ#" else c.toString()
    }
}

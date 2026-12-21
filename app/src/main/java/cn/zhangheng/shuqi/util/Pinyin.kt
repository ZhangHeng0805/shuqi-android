package cn.zhangheng.shuqi.util

import java.nio.charset.Charset

/**
 * 取名字的首字母，用来做手机通讯录那种 A–Z 分组。
 *
 * 思路是 GB2312 一级汉字本身按拼音排序，只要拿字的编码去比每个声母的起始码就知道归属，
 * 所以不用引第三方拼音库。多音字（比如「长」「重」）会按字库默认读音归类，
 * 客户店名这种场景够用；认不出来的数字、符号、生僻字统一归到 '#'。
 */
object Pinyin {

    private val GBK: Charset = Charset.forName("GBK")

    // 和下面 letters 一一对应：每个声母在 GB2312 里的首个汉字编码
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

    /** 普通字母以外，放最后的兜底分组 */
    const val OTHER: Char = '#'

    /** 首字母；空名字返回 '#' */
    fun initial(name: String): Char {
        val c = name.trim().firstOrNull() ?: return OTHER
        if (c in 'a'..'z') return c.uppercaseChar()
        if (c in 'A'..'Z') return c
        if (c in '0'..'9') return OTHER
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

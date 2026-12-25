package com.hymt.offline.speech

/**
 * 乌兹别克语拉丁字母 → 西里尔字母转写。
 *
 * Hy-MT3 输出的是现代标准拉丁乌兹别克语（如 "Assalomu alaykum, O'zbekiston"），
 * 而 Meta MMS 乌兹别克语语音模型基于西里尔乌兹别克语词表训练。
 * 若输入已经是西里尔字母，则原样保留。
 */
object UzbekTransliterator {

    private val APOSTROPHES = setOf('\'', '’', '‘', '`', 'ʼ', 'ʻ', '´')

    fun toCyrillic(input: String): String {
        val text = input.lowercase()
        val sb = StringBuilder(text.length)
        var i = 0
        val n = text.length

        while (i < n) {
            val c = text[i]
            val next = if (i + 1 < n) text[i + 1] else '\u0000'

            // 带撇号的双字符：o' -> ў, g' -> ғ
            if ((c == 'o' || c == 'g') && next in APOSTROPHES) {
                sb.append(if (c == 'o') 'ў' else 'ғ')
                i += 2
                continue
            }

            // 常见双字母组合
            if (i + 1 < n) {
                val two = text.substring(i, i + 2)
                val mapped = when (two) {
                    "sh" -> "ш"
                    "ch" -> "ч"
                    "ng" -> "нг"
                    "yo" -> "ё"
                    "ya" -> "я"
                    "yu" -> "ю"
                    "ye" -> "е"
                    "ts" -> "ц"
                    else -> null
                }
                if (mapped != null) {
                    sb.append(mapped)
                    i += 2
                    continue
                }
            }

            // 单独撇号作为硬音符 ъ
            if (c in APOSTROPHES) {
                sb.append('ъ')
                i++
                continue
            }

            // 词首或元音后的 e -> э，其余 e -> е
            if (c == 'e') {
                val prev = if (i > 0) text[i - 1] else ' '
                val atStart = !prev.isLetter()
                sb.append(if (atStart) 'э' else 'е')
                i++
                continue
            }

            // 单字母映射（已是西里尔字母或标点/空格/数字直接保留）
            val ch = when (c) {
                'a' -> 'а'
                'b' -> 'б'
                'd' -> 'д'
                'f' -> 'ф'
                'g' -> 'г'
                'h' -> 'ҳ'
                'i' -> 'и'
                'j' -> 'ж'
                'k' -> 'к'
                'l' -> 'л'
                'm' -> 'м'
                'n' -> 'н'
                'o' -> 'о'
                'p' -> 'п'
                'q' -> 'қ'
                'r' -> 'р'
                's' -> 'с'
                't' -> 'т'
                'u' -> 'у'
                'v' -> 'в'
                'x' -> 'х'
                'y' -> 'й'
                'z' -> 'з'
                'c' -> 'к'
                'w' -> 'в'
                else -> c
            }
            sb.append(ch)
            i++
        }
        return sb.toString()
    }
}

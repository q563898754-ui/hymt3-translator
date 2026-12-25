package com.hymt.offline.speech

/**
 * 乌兹别克语拉丁字母 → 西里尔字母转写。
 *
 * - 保留原有大小写，既可用于 Meta MMS 离线朗读预处理，也可直接用于界面拉丁/西里尔切换展示。
 * - 处理常见双字符（sh/ch/ng/yo/ya/yu/ye/ts、o'/g'）及词首/元音后的 e -> э 规则。
 * - 若输入已经是西里尔字母，则原样保留。
 */
object UzbekTransliterator {

    private val APOSTROPHES = setOf('\'', '’', '‘', '`', 'ʼ', 'ʻ', '´')
    private val VOWELS = setOf(
        'a', 'e', 'i', 'o', 'u',
        'а', 'е', 'ё', 'и', 'о', 'у', 'ў', 'э', 'ю', 'я'
    )

    fun toCyrillic(input: String): String {
        val sb = StringBuilder(input.length)
        var i = 0
        val n = input.length

        while (i < n) {
            val orig = input[i]
            val c = orig.lowercaseChar()
            val upper = orig.isUpperCase()
            val nextOrig = if (i + 1 < n) input[i + 1] else '\u0000'
            val next = nextOrig.lowercaseChar()

            // 带撇号的双字符：o' -> ў, g' -> ғ
            if ((c == 'o' || c == 'g') && next in APOSTROPHES) {
                val mapped = if (c == 'o') 'ў' else 'ғ'
                sb.append(if (upper) mapped.uppercaseChar() else mapped)
                i += 2
                continue
            }

            // 常见双字母组合
            if (i + 1 < n) {
                val two = "$c$next"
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
                    val allUpper = upper && nextOrig.isUpperCase()
                    sb.append(
                        when {
                            allUpper -> mapped.uppercase()
                            upper -> mapped.replaceFirstChar { it.uppercaseChar() }
                            else -> mapped
                        }
                    )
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
                val prevOut = if (sb.isNotEmpty()) sb[sb.length - 1].lowercaseChar() else ' '
                val useHardE = !prevOut.isLetter() || prevOut in VOWELS
                val mapped = if (useHardE) 'э' else 'е'
                sb.append(if (upper) mapped.uppercaseChar() else mapped)
                i++
                continue
            }

            // 单字母映射（已是西里尔字母或标点/空格/数字直接保留）
            val mapped: Char? = when (c) {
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
                else -> null
            }
            if (mapped != null) {
                sb.append(if (upper) mapped.uppercaseChar() else mapped)
            } else {
                sb.append(orig)
            }
            i++
        }
        return sb.toString()
    }
}

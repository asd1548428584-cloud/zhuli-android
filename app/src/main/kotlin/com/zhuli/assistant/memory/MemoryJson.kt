package com.zhuli.assistant.memory

/**
 * 极简 JSON 解析（仅覆盖记忆抽取输出所需：对象/数组/字符串/数字/布尔/null）。
 *
 * 纯 JVM，不依赖 kotlinx.serialization 与 Android；解析失败一律返回 null，
 * 由调用方 fail-closed（模型输出不可信，绝不把自然语言猜成候选）。
 */
internal object MemoryJson {

    sealed class Node {
        data class Obj(val fields: Map<String, Any?>) : Node()
        data class Arr(val items: List<Any?>) : Node()
        data class Str(val value: String) : Node()
        data class Num(val value: Double) : Node()
        data class Bool(val value: Boolean) : Node()
        object Null : Node()
    }

    fun parse(text: String): Any? = runCatching { Parser(text).parseValue() }.getOrNull()

    private class Parser(val text: String) {
        var pos = 0

        fun parseValue(): Any? {
            skipWhitespace()
            return when (peek()) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> { expectWord("true"); true }
                'f' -> { expectWord("false"); false }
                'n' -> { expectWord("null"); null }
                else -> parseNumber()
            }
        }

        private fun parseObject(): Map<String, Any?> {
            expect('{')
            val out = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek() == '}') { pos++; return out }
            while (true) {
                skipWhitespace()
                val key = parseString()
                skipWhitespace()
                expect(':')
                out[key] = parseValue()
                skipWhitespace()
                when (next()) {
                    ',' -> Unit
                    '}' -> return out
                    else -> error("MALFORMED")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            expect('[')
            val out = ArrayList<Any?>()
            skipWhitespace()
            if (peek() == ']') { pos++; return out }
            while (true) {
                out.add(parseValue())
                skipWhitespace()
                when (next()) {
                    ',' -> Unit
                    ']' -> return out
                    else -> error("MALFORMED")
                }
            }
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (true) {
                val ch = read()
                when {
                    ch == '"' -> return sb.toString()
                    ch == '\\' -> {
                        val escaped = read()
                        when (escaped) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'u' -> {
                                val hex = text.substring(pos, pos + 4)
                                pos += 4
                                sb.append(hex.toInt(16).toChar())
                            }
                            else -> sb.append(escaped)
                        }
                    }
                    else -> sb.append(ch)
                }
            }
        }

        private fun parseNumber(): Double {
            val start = pos
            while (pos < text.length && text[pos] !in ",]} \t\r\n") pos++
            val raw = text.substring(start, pos)
            return raw.toDoubleOrNull() ?: error("MALFORMED_NUMBER")
        }

        private fun expectWord(word: String) {
            if (!text.startsWith(word, pos)) error("MALFORMED")
            pos += word.length
        }

        private fun peek(): Char = if (pos >= text.length) '\u0000' else text[pos]

        private fun read(): Char {
            if (pos >= text.length) error("UNEXPECTED_END")
            return text[pos++]
        }

        private fun next(): Char = read()

        private fun expect(ch: Char) {
            if (read() != ch) error("EXPECTED_$ch")
        }

        private fun skipWhitespace() {
            while (pos < text.length && text[pos].isWhitespace()) pos++
        }
    }
}

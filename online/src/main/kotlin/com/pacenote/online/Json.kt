package com.pacenote.online

/**
 * Just enough JSON for the relay's control frames: one object of strings, numbers, booleans,
 * nulls, and nested objects or arrays of the same. Numbers parse to [Double].
 */
internal object Json {
    private const val MAX_DEPTH = 16

    fun encode(obj: Map<String, Any?>): String = StringBuilder().also { write(it, obj) }.toString()

    /** Null unless [text] is exactly one well-formed object. */
    fun parse(text: String): Map<String, Any?>? = try {
        val p = Parser(text)
        p.space()
        val value = if (p.peek() == '{') p.obj(0) else throw Bad
        p.space()
        if (p.more()) throw Bad
        value
    } catch (_: Bad) {
        null
    }

    private fun write(out: StringBuilder, value: Any?) {
        when (value) {
            null -> out.append("null")
            is String -> quote(out, value)
            is Boolean -> out.append(value)
            is Int, is Long, is Short, is Byte -> out.append(value)
            is Number -> value.toDouble().let { if (it.isNaN() || it.isInfinite()) out.append("null") else out.append(it) }
            is Map<*, *> -> {
                out.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) out.append(',')
                    first = false
                    quote(out, k.toString())
                    out.append(':')
                    write(out, v)
                }
                out.append('}')
            }
            is Iterable<*> -> {
                out.append('[')
                var first = true
                for (v in value) {
                    if (!first) out.append(',')
                    first = false
                    write(out, v)
                }
                out.append(']')
            }
            else -> quote(out, value.toString())
        }
    }

    private fun quote(out: StringBuilder, s: String) {
        out.append('"')
        for (c in s) {
            when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c == '\n' -> out.append("\\n")
                c == '\r' -> out.append("\\r")
                c == '\t' -> out.append("\\t")
                c < ' ' -> out.append("\\u").append(c.code.toString(16).padStart(4, '0'))
                else -> out.append(c)
            }
        }
        out.append('"')
    }

    private object Bad : RuntimeException() {
        private fun readResolve(): Any = Bad
        override fun fillInStackTrace(): Throwable = this
    }

    private class Parser(private val s: String) {
        private var i = 0

        fun more() = i < s.length
        fun peek(): Char = if (i < s.length) s[i] else throw Bad
        private fun next(): Char = if (i < s.length) s[i++] else throw Bad
        private fun expect(c: Char) {
            if (next() != c) throw Bad
        }

        fun space() {
            while (i < s.length && (s[i] == ' ' || s[i] == '\t' || s[i] == '\n' || s[i] == '\r')) i++
        }

        fun obj(depth: Int): Map<String, Any?> {
            if (depth > MAX_DEPTH) throw Bad
            expect('{')
            val map = LinkedHashMap<String, Any?>()
            space()
            if (peek() == '}') {
                i++
                return map
            }
            while (true) {
                space()
                val key = string()
                space()
                expect(':')
                map[key] = value(depth + 1)
                space()
                when (next()) {
                    ',' -> Unit
                    '}' -> return map
                    else -> throw Bad
                }
            }
        }

        private fun array(depth: Int): List<Any?> {
            if (depth > MAX_DEPTH) throw Bad
            expect('[')
            val list = ArrayList<Any?>()
            space()
            if (peek() == ']') {
                i++
                return list
            }
            while (true) {
                list += value(depth + 1)
                space()
                when (next()) {
                    ',' -> Unit
                    ']' -> return list
                    else -> throw Bad
                }
            }
        }

        private fun value(depth: Int): Any? {
            space()
            return when (val c = peek()) {
                '{' -> obj(depth)
                '[' -> array(depth)
                '"' -> string()
                't' -> word("true", true)
                'f' -> word("false", false)
                'n' -> word("null", null)
                else -> if (c == '-' || c in '0'..'9') number() else throw Bad
            }
        }

        private fun word(word: String, value: Any?): Any? {
            if (!s.startsWith(word, i)) throw Bad
            i += word.length
            return value
        }

        private fun digits(): Int {
            val start = i
            while (i < s.length && s[i] in '0'..'9') i++
            return i - start
        }

        private fun number(): Double {
            val start = i
            if (peek() == '-') i++
            val leadingZero = i < s.length && s[i] == '0'
            val whole = digits()
            if (whole == 0 || (leadingZero && whole > 1)) throw Bad
            if (i < s.length && s[i] == '.') {
                i++
                if (digits() == 0) throw Bad
            }
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                i++
                if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
                if (digits() == 0) throw Bad
            }
            return s.substring(start, i).toDoubleOrNull() ?: throw Bad
        }

        private fun string(): String {
            expect('"')
            val out = StringBuilder()
            while (true) {
                val c = next()
                when {
                    c == '"' -> return out.toString()
                    c == '\\' -> when (next()) {
                        '"' -> out.append('"')
                        '\\' -> out.append('\\')
                        '/' -> out.append('/')
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        'u' -> {
                            if (i + 4 > s.length) throw Bad
                            var code = 0
                            repeat(4) {
                                val d = Character.digit(s[i++], 16)
                                if (d < 0) throw Bad
                                code = code * 16 + d
                            }
                            out.append(code.toChar())
                        }
                        else -> throw Bad
                    }
                    c < ' ' -> throw Bad
                    else -> out.append(c)
                }
            }
        }
    }
}

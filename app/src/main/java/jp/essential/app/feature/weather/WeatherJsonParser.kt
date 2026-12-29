package jp.essential.app.feature.weather

/**
 * 外部依存なし・JVM単体テスト対応の軽量 JSON パーサ（RFC 8259 サブセット）。
 * 天気 API レスポンスとローカルキャッシュの両方で同一のパース処理を使用する。
 */
internal object WeatherJsonParser {

    fun parse(input: String): Any? = Reader(input).run {
        skipWhitespace()
        val value = readValue()
        skipWhitespace()
        value
    }

    @Suppress("UNCHECKED_CAST")
    fun parseObject(input: String): Map<String, Any?> =
        parse(input) as? Map<String, Any?> ?: error("JSONオブジェクトではありません")

    private class Reader(private val text: String) {
        private var index = 0

        fun skipWhitespace() {
            while (index < text.length && text[index].isWhitespace()) index++
        }

        fun readValue(): Any? {
            skipWhitespace()
            if (index >= text.length) error("予期しないJSON終端です")
            return when (text[index]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't' -> readLiteral("true", true)
                'f' -> readLiteral("false", false)
                'n' -> readLiteral("null", null)
                else -> readNumber()
            }
        }

        private fun readObject(): Map<String, Any?> {
            index++ // '{'
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (index < text.length && text[index] == '}') {
                index++
                return map
            }
            while (true) {
                skipWhitespace()
                if (index >= text.length || text[index] != '"') error("JSONキー文字列が必要です")
                val key = readString()
                skipWhitespace()
                if (index >= text.length || text[index] != ':') error("':' が必要です")
                index++
                val value = readValue()
                map[key] = value
                skipWhitespace()
                if (index >= text.length) error("'}' が閉じられていません")
                when (text[index]) {
                    ',' -> index++
                    '}' -> {
                        index++
                        return map
                    }
                    else -> error("',' または '}' が必要です")
                }
            }
        }

        private fun readArray(): List<Any?> {
            index++ // '['
            val list = ArrayList<Any?>()
            skipWhitespace()
            if (index < text.length && text[index] == ']') {
                index++
                return list
            }
            while (true) {
                list += readValue()
                skipWhitespace()
                if (index >= text.length) error("']' が閉じられていません")
                when (text[index]) {
                    ',' -> index++
                    ']' -> {
                        index++
                        return list
                    }
                    else -> error("',' または ']' が必要です")
                }
            }
        }

        private fun readString(): String {
            index++ // '"'
            val sb = StringBuilder()
            while (index < text.length) {
                val ch = text[index++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (index >= text.length) error("不正なエスケープシーケンスです")
                        when (val esc = text[index++]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (index + 4 > text.length) error("不正なUnicodeエスケープです")
                                val hex = text.substring(index, index + 4)
                                sb.append(hex.toInt(16).toChar())
                                index += 4
                            }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            error("JSON文字列が閉じられていません")
        }

        private fun readLiteral(token: String, value: Any?): Any? {
            if (!text.startsWith(token, index)) error("不正なJSONリテラルです: $token")
            index += token.length
            return value
        }

        private fun readNumber(): Double {
            val start = index
            if (index < text.length && text[index] == '-') index++
            while (index < text.length && text[index] in "0123456789.eE+-") index++
            val token = text.substring(start, index)
            return token.toDoubleOrNull() ?: error("不正なJSON数値です: $token")
        }
    }
}

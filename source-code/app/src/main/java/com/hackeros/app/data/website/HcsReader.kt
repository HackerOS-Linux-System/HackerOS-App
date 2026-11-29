package com.hackeros.app.data.website

/**
 * A tiny reader for the *data-only* subset of HackerScript (`.hcs`) that the HackerOS website now
 * keeps its content in (`cmd/data/<name>.hcs`) - see [WebsiteSource] for why the app needs it.
 *
 * The website used to ship its data as plain JavaScript files (`translations/<name>.js`, `articles/<name>.js`).
 * Since the site was rewritten in HackerScript those files no longer exist; the same data now lives
 * in functions such as
 *
 *     fun trans_releases() -> Any [
 *         end mkobj(["pl", mkobj(["pageTitle", "...", "releases", [mkobj([...]), ...]]), "en", ...])
 *     ]
 *
 * This reader does NOT run HackerScript. It understands exactly the literal forms those data files
 * use - and nothing more:
 *
 *  - `fun name(...) -> Type [ end <expr> ]` (the body is evaluated lazily, on demand),
 *  - `let NAME: Type = <expr>` (top-level constants),
 *  - strings (`\"`, `\\`, `\n`, `\t`, `\r` escapes), integers/decimals, `true`/`false`/`null`,
 *  - lists `[a, b, ...]`, objects `mkobj([key, value, key, value, ...])`,
 *  - calls of other zero-argument functions of the same file (`article_bit()`),
 *  - string concatenation with `+`,
 *  - `!!` line comments.
 *
 * Anything else makes [evaluate]/[constant] return null instead of throwing, so an unexpected
 * construct in a future website revision degrades to "no data" (and the app's offline cache) rather
 * than a crash.
 *
 * Values are returned as plain Kotlin types: `Map<String, Any?>` (insertion ordered), `List<Any?>`,
 * `String`, `Long`, `Double`, `Boolean` and `null`. [toJson] serialises them as strict JSON.
 */
class HcsReader(private val src: String) {

    private class Range(val start: Int, val end: Int)

    private val functions = HashMap<String, Range>()
    private val constants = HashMap<String, Range>()
    private val cache = HashMap<String, Any?>()

    private class Unsupported(msg: String) : RuntimeException(msg)

    init {
        index()
    }

    /**
     * Evaluates the zero-argument function [name] to a plain value, or null if it can't be read.
     * Synchronized: the app loads the articles in parallel and they all share one reader (JVM
     * monitors are re-entrant, so functions calling other functions is fine).
     */
    @Synchronized
    fun evaluate(name: String): Any? {
        if (cache.containsKey("f:$name")) return cache["f:$name"]
        val r = functions[name] ?: return null
        val value = try {
            val p = Parser(r.start, r.end)
            p.skipBlank()
            if (!p.word("end")) throw Unsupported("function $name has no plain `end <expr>` body")
            p.expr()
        } catch (_: Unsupported) {
            null
        } catch (_: IndexOutOfBoundsException) {
            null
        } catch (_: StackOverflowError) {
            null
        }
        cache["f:$name"] = value
        return value
    }

    /** Evaluates a top-level `let NAME: Type = <expr>` constant, or null. */
    @Synchronized
    fun constant(name: String): Any? {
        if (cache.containsKey("c:$name")) return cache["c:$name"]
        val r = constants[name] ?: return null
        val value = try {
            Parser(r.start, r.end).expr()
        } catch (_: Unsupported) {
            null
        } catch (_: IndexOutOfBoundsException) {
            null
        }
        cache["c:$name"] = value
        return value
    }

    /** First argument of the first `boot_begin("lang", "title")` call (used for page metadata). */
    fun bootBegin(): Pair<String, String>? {
        val i = src.indexOf("boot_begin(")
        if (i < 0) return null
        return try {
            val p = Parser(i + "boot_begin(".length, src.length)
            val lang = p.expr() as? String ?: return null
            p.skipBlank()
            if (!p.eat(',')) return null
            val title = p.expr() as? String ?: return null
            lang to title
        } catch (_: Unsupported) {
            null
        } catch (_: IndexOutOfBoundsException) {
            null
        }
    }

    // ----------------------------------------------------------------------------------------
    // Top-level indexing: find every `fun name(...) -> T [ ... ]` and `let NAME: T = ...`.
    // ----------------------------------------------------------------------------------------

    private fun isIdentStart(c: Char) = c.isLetter() || c == '_'
    private fun isIdentPart(c: Char) = c.isLetterOrDigit() || c == '_'

    /** Index just past the string literal that starts at [from] (which must be a `"`). */
    private fun skipString(from: Int): Int {
        var i = from + 1
        while (i < src.length) {
            when (src[i]) {
                '\\' -> i += 2
                '"' -> return i + 1
                else -> i++
            }
        }
        return src.length
    }

    /** Index of the `]` matching the `[` at [open], ignoring brackets inside strings/comments. */
    private fun matchBracket(open: Int): Int {
        var depth = 0
        var i = open
        while (i < src.length) {
            val c = src[i]
            when {
                c == '"' -> { i = skipString(i); continue }
                c == '!' && i + 1 < src.length && src[i + 1] == '!' -> {
                    while (i < src.length && src[i] != '\n') i++
                    continue
                }
                c == '[' -> depth++
                c == ']' -> { depth--; if (depth == 0) return i }
            }
            i++
        }
        return -1
    }

    private fun startsWithWord(i: Int, w: String): Boolean {
        if (!src.startsWith(w, i)) return false
        val after = i + w.length
        if (after < src.length && isIdentPart(src[after])) return false
        return i == 0 || !isIdentPart(src[i - 1])
    }

    private fun index() {
        var i = 0
        val n = src.length
        while (i < n) {
            val c = src[i]
            when {
                c == '"' -> i = skipString(i)
                c == '!' && i + 1 < n && src[i + 1] == '!' -> while (i < n && src[i] != '\n') i++
                (i == 0 || src[i - 1] == '\n') && startsWithWord(i, "fun") -> {
                    var j = i + 3
                    while (j < n && src[j] == ' ') j++
                    val nameStart = j
                    while (j < n && isIdentPart(src[j])) j++
                    val name = src.substring(nameStart, j)
                    // Skip the parameter list and return type up to the opening `[` of the body.
                    val open = src.indexOf('[', j)
                    if (name.isEmpty() || open < 0) { i = j; continue }
                    val close = matchBracket(open)
                    if (close < 0) break
                    functions[name] = Range(open + 1, close)
                    i = close + 1
                }
                (i == 0 || src[i - 1] == '\n') && startsWithWord(i, "let") -> {
                    var j = i + 3
                    while (j < n && src[j] == ' ') j++
                    val nameStart = j
                    while (j < n && isIdentPart(src[j])) j++
                    val name = src.substring(nameStart, j)
                    val eq = src.indexOf('=', j)
                    val nl = src.indexOf('\n', j).let { if (it < 0) n else it }
                    // `let NAME: Type = expr` - the `=` must be on the same line as the name.
                    if (name.isNotEmpty() && eq in 0 until nl) {
                        constants[name] = Range(eq + 1, n)
                    }
                    i = j
                }
                else -> i++
            }
        }
    }

    // ----------------------------------------------------------------------------------------
    // Expression parser
    // ----------------------------------------------------------------------------------------

    private inner class Parser(var pos: Int, private val limit: Int) {

        fun skipBlank() {
            while (pos < limit) {
                val c = src[pos]
                when {
                    c.isWhitespace() -> pos++
                    c == '!' && pos + 1 < limit && src[pos + 1] == '!' -> while (pos < limit && src[pos] != '\n') pos++
                    else -> return
                }
            }
        }

        fun eat(ch: Char): Boolean {
            skipBlank()
            if (pos < limit && src[pos] == ch) { pos++; return true }
            return false
        }

        fun word(w: String): Boolean {
            skipBlank()
            if (pos + w.length <= limit && src.startsWith(w, pos) &&
                (pos + w.length >= limit || !isIdentPart(src[pos + w.length]))
            ) {
                pos += w.length
                return true
            }
            return false
        }

        /** expr := term ('+' term)* - `+` joins strings (or adds numbers). */
        fun expr(): Any? {
            var left = term()
            while (true) {
                skipBlank()
                if (pos < limit && src[pos] == '+') {
                    pos++
                    val right = term()
                    left = when {
                        left is String && right is String -> left + right
                        left is Long && right is Long -> left + right
                        left is Number && right is Number -> left.toDouble() + right.toDouble()
                        else -> throw Unsupported("cannot add $left and $right")
                    }
                } else break
            }
            return left
        }

        private fun term(): Any? {
            skipBlank()
            if (pos >= limit) throw Unsupported("unexpected end of expression")
            val c = src[pos]
            return when {
                c == '"' -> string()
                c == '[' -> list()
                c == '-' || c.isDigit() -> number()
                c == '(' -> {
                    pos++
                    val v = expr()
                    if (!eat(')')) throw Unsupported("missing )")
                    v
                }
                isIdentStart(c) -> identifier()
                else -> throw Unsupported("unexpected '$c'")
            }
        }

        private fun string(): String {
            val sb = StringBuilder()
            pos++ // opening quote
            while (pos < limit) {
                val c = src[pos]
                when (c) {
                    '"' -> { pos++; return sb.toString() }
                    '\\' -> {
                        if (pos + 1 >= limit) throw Unsupported("dangling backslash")
                        when (val e = src[pos + 1]) {
                            'n' -> sb.append('\n')
                            't' -> sb.append('\t')
                            'r' -> sb.append('\r')
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            // Unknown escape: keep it as written rather than silently eating it.
                            else -> sb.append('\\').append(e)
                        }
                        pos += 2
                    }
                    else -> { sb.append(c); pos++ }
                }
            }
            throw Unsupported("unterminated string")
        }

        private fun number(): Any {
            val start = pos
            if (src[pos] == '-') pos++
            while (pos < limit && (src[pos].isDigit() || src[pos] == '.')) pos++
            val text = src.substring(start, pos)
            return text.toLongOrNull() ?: text.toDoubleOrNull() ?: throw Unsupported("bad number '$text'")
        }

        private fun list(): List<Any?> {
            pos++ // [
            val out = ArrayList<Any?>()
            while (true) {
                skipBlank()
                if (pos >= limit) throw Unsupported("unterminated list")
                if (src[pos] == ']') { pos++; return out }
                out += expr()
                skipBlank()
                if (pos < limit && src[pos] == ',') pos++
            }
        }

        private fun identifier(): Any? {
            val start = pos
            while (pos < limit && isIdentPart(src[pos])) pos++
            val name = src.substring(start, pos)
            when (name) {
                "null" -> return null
                "true" -> return true
                "false" -> return false
            }
            skipBlank()
            if (pos < limit && src[pos] == '(') {
                pos++
                if (name == "mkobj") {
                    val args = ArrayList<Any?>()
                    while (true) {
                        skipBlank()
                        if (pos >= limit) throw Unsupported("unterminated mkobj")
                        if (src[pos] == ')') { pos++; break }
                        args += expr()
                        skipBlank()
                        if (pos < limit && src[pos] == ',') pos++
                    }
                    // mkobj([k, v, k, v, ...])
                    val flat = if (args.size == 1 && args[0] is List<*>) args[0] as List<*> else args
                    if (flat.size % 2 != 0) throw Unsupported("odd number of mkobj entries")
                    val map = LinkedHashMap<String, Any?>()
                    var k = 0
                    while (k < flat.size) {
                        val key = flat[k] as? String ?: throw Unsupported("mkobj key is not a string")
                        map[key] = flat[k + 1]
                        k += 2
                    }
                    return map
                }
                // Zero-argument call of another function in the same file.
                if (!eat(')')) throw Unsupported("function calls with arguments are not supported ($name)")
                if (!functions.containsKey(name)) throw Unsupported("unknown function $name")
                return evaluate(name)
            }
            // Bare identifier: a top-level constant of this file.
            return constant(name) ?: throw Unsupported("unknown identifier $name")
        }
    }

    companion object {

        /** Serialises a value produced by [evaluate] as strict (RFC 8259) JSON. */
        fun toJson(value: Any?): String = StringBuilder().also { writeJson(it, value) }.toString()

        private fun writeJson(sb: StringBuilder, v: Any?) {
            when (v) {
                null -> sb.append("null")
                is String -> writeJsonString(sb, v)
                is Boolean -> sb.append(if (v) "true" else "false")
                is Long, is Int -> sb.append(v.toString())
                is Double -> sb.append(if (v.isNaN() || v.isInfinite()) "null" else v.toString())
                is Map<*, *> -> {
                    sb.append('{')
                    var first = true
                    for ((k, value) in v) {
                        if (!first) sb.append(',')
                        first = false
                        writeJsonString(sb, k.toString())
                        sb.append(':')
                        writeJson(sb, value)
                    }
                    sb.append('}')
                }
                is List<*> -> {
                    sb.append('[')
                    v.forEachIndexed { i, item ->
                        if (i > 0) sb.append(',')
                        writeJson(sb, item)
                    }
                    sb.append(']')
                }
                else -> writeJsonString(sb, v.toString())
            }
        }

        /** JSON string literal; also safe to embed in JavaScript (U+2028/2029 are escaped). */
        fun writeJsonString(sb: StringBuilder, s: String) {
            sb.append('"')
            for (ch in s) {
                when (ch) {
                    '"' -> sb.append("\\\"")
                    '\\' -> sb.append("\\\\")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '\t' -> sb.append("\\t")
                    '\u2028' -> sb.append("\\u2028")
                    '\u2029' -> sb.append("\\u2029")
                    else -> if (ch < ' ') sb.append(String.format("\\u%04x", ch.code)) else sb.append(ch)
                }
            }
            sb.append('"')
        }

        fun jsonString(s: String): String = StringBuilder().also { writeJsonString(it, s) }.toString()
    }
}

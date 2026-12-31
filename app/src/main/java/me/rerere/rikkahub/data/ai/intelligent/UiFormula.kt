package me.rerere.rikkahub.data.ai.intelligent

import java.util.LinkedHashMap
import kotlin.math.*
import kotlinx.serialization.json.*

/** No script engine, reflection, loops, host functions or dereferencing user strings as code. */
internal data class UiVars(val values: JsonObject, val x: Double? = null, val t: Double = 0.0) {
    fun value(raw: JsonElement?): JsonPrimitive {
        val literal = raw as? JsonPrimitive ?: error("scalar")
        if (!literal.isString || !literal.content.startsWith('=')) return literal
        return UiFormula.compile(literal.content)(this)
    }

    fun number(raw: JsonElement?, fallback: Double = 0.0): Double =
        if (raw == null) fallback else value(raw).number()

    fun text(raw: JsonElement?, fallback: String = ""): String =
        if (raw == null) fallback else value(raw).display()

    fun test(raw: JsonElement?) = raw == null || value(raw).truth()
}

internal fun JsonPrimitive.number() = checkNotNull(doubleOrNull).also { require(it.isFinite() && abs(it) <= 1e12) }
internal fun JsonPrimitive.truth() = booleanOrNull ?: (doubleOrNull?.let { it != 0.0 } ?: content.isNotBlank())
internal fun JsonPrimitive.display(): String {
    if (!isString && booleanOrNull == null) {
        val n = number()
        return if (n == n.toLong().toDouble()) n.toLong().toString() else (round(n * 1e6) / 1e6).toString()
    }
    return content
}

private typealias Formula = (UiVars) -> JsonPrimitive

internal object UiFormula {
    private val cache = LinkedHashMap<String, Formula>(256, .75f, true)

    @Synchronized
    fun compile(source: String): Formula {
        cache[source]?.let { return it }
        require(source.length in 2..300 && source.first() == '=')
        val result = Parser(source).parse()
        if (cache.size >= 256) cache.remove(cache.keys.first())
        cache[source] = result
        return result
    }

    private fun scalar(n: Double): JsonPrimitive {
        require(n.isFinite() && abs(n) <= 1e12)
        return JsonPrimitive(n)
    }

    private fun binary(op: String, a: JsonPrimitive, b: JsonPrimitive): JsonPrimitive {
        if (op == "==" || op == "!=") {
            val equal = if (a.isString || b.isString || a.booleanOrNull != null || b.booleanOrNull != null) a == b else a.number() == b.number()
            return JsonPrimitive(if (op == "==") equal else !equal)
        }
        val l = a.number()
        val r = b.number()
        return when (op) {
            "+" -> scalar(l + r)
            "-" -> scalar(l - r)
            "*" -> scalar(l * r)
            "/" -> scalar(l / r)
            "%" -> scalar(l % r)
            "^" -> scalar(l.pow(r))
            ">" -> JsonPrimitive(l > r)
            "<" -> JsonPrimitive(l < r)
            ">=" -> JsonPrimitive(l >= r)
            "<=" -> JsonPrimitive(l <= r)
            else -> error("operator")
        }
    }

    private val precedence = mapOf("||" to 1, "&&" to 2, "==" to 3, "!=" to 3, "<=" to 4, ">=" to 4,
        "<" to 4, ">" to 4, "+" to 5, "-" to 5, "*" to 6, "/" to 6, "%" to 6, "^" to 7)

    private class Parser(private val src: String) {
        private var pos = 1
        private var budget = 80
        private fun skip() { while (src.getOrNull(pos)?.isWhitespace() == true) pos++ }
        private fun take(token: String): Boolean {
            skip()
            if (!src.startsWith(token, pos)) return false
            pos += token.length
            return true
        }

        fun parse(): Formula {
            val value = expression(1, 0)
            skip()
            require(pos == src.length)
            return value
        }

        private fun expression(minimum: Int, depth: Int): Formula {
            require(depth < 18 && --budget >= 0)
            var result = primary(depth)
            while (true) {
                skip()
                val op = precedence.keys.firstOrNull { src.startsWith(it, pos) } ?: break
                val rank = precedence.getValue(op)
                if (rank < minimum) break
                pos += op.length
                val a = result
                val b = expression(if (op == "^") rank else rank + 1, depth + 1)
                result = when (op) {
                    "&&" -> { v -> JsonPrimitive(a(v).truth() && b(v).truth()) }
                    "||" -> { v -> JsonPrimitive(a(v).truth() || b(v).truth()) }
                    else -> { v -> binary(op, a(v), b(v)) }
                }
            }
            return result
        }

        private fun primary(depth: Int): Formula {
            if (take("(")) return expression(1, depth + 1).also { require(take(")")) }
            if (take("-")) {
                val a = expression(7, depth + 1)
                return { scalar(-a(it).number()) }
            }
            if (take("!")) {
                val a = expression(8, depth + 1)
                return { JsonPrimitive(!a(it).truth()) }
            }
            if (take("'")) {
                val end = src.indexOf('\'', pos)
                require(end >= pos)
                val value = JsonPrimitive(src.substring(pos, end))
                pos = end + 1
                return { value }
            }
            val start = pos
            val numeric = src[pos].isDigit() || src[pos] == '.'
            while (pos < src.length && (if (numeric) src[pos].isDigit() || src[pos] == '.'
                    else src[pos].isLetterOrDigit() || src[pos] == '_')) pos++
            require(pos > start)
            val name = src.substring(start, pos)
            if (numeric) {
                val n = scalar(name.toDouble())
                return { n }
            }
            if (!take("(")) return { v ->
                when (name) {
                    "x" -> v.x?.let(::scalar) ?: v.values.getValue("x").jsonPrimitive
                    "t" -> scalar(v.t)
                    "pi" -> scalar(PI)
                    "true", "false" -> JsonPrimitive(name == "true")
                    else -> v.values.getValue(name).jsonPrimitive
                }
            }
            val args = mutableListOf<Formula>()
            do { args += expression(1, depth + 1) } while (take(","))
            require(take(")"))
            val arity = when (name) {
                "sin", "cos", "tan", "sqrt", "abs", "round", "floor", "ceil", "log", "exp" -> 1
                "min", "max", "pow", "concat" -> 2
                "if", "clamp" -> 3
                else -> error("function")
            }
            require(args.size == arity)
            return { v ->
                fun n(i: Int) = args[i](v).number()
                when (name) {
                    "if" -> args[if (args[0](v).truth()) 1 else 2](v)
                    "concat" -> JsonPrimitive((args[0](v).display() + args[1](v).display()).also { require(it.length <= 512) })
                    "sin" -> scalar(sin(n(0)))
                    "cos" -> scalar(cos(n(0)))
                    "tan" -> scalar(tan(n(0)))
                    "sqrt" -> scalar(sqrt(n(0)))
                    "abs" -> scalar(abs(n(0)))
                    "round" -> scalar(round(n(0)))
                    "floor" -> scalar(floor(n(0)))
                    "ceil" -> scalar(ceil(n(0)))
                    "log" -> scalar(ln(n(0)))
                    "exp" -> scalar(exp(n(0)))
                    "min" -> scalar(min(n(0), n(1)))
                    "max" -> scalar(max(n(0), n(1)))
                    "clamp" -> scalar(n(0).coerceIn(n(1), n(2)))
                    else -> scalar(n(0).pow(n(1)))
                }
            }
        }
    }
}

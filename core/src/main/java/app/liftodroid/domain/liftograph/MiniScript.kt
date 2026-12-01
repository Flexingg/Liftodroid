package app.liftodroid.domain.liftograph

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToLong

/** Thrown for anything the on-device evaluator doesn't cover; the caller falls back to the server's numbers. */
class LgUnsupported(message: String) : Exception(message)

/**
 * A small interpreter for the Liftoscript a dashboard series runs per row (`{~ … ~}`): numbers, lists, `var.*` and
 * `state.*`, arithmetic and comparisons, `if / else`, `for (var.i in list)`, indexing, `point(y)` and the dashboard
 * functions. Missing data is a gap (null): arithmetic with a gap is a gap, and `point(gap)` adds nothing, as in the
 * reference. Anything else (numeric-x `point(x, y)`, program state, unknown names) is [LgUnsupported].
 */
class MiniScript(source: String) {
    private val tokens = tokenize(source)
    private var pos = 0
    private val program: List<Stmt> = parseBlockBody(endOnBrace = false)

    fun run(env: Map<String, Any?>, state: MutableMap<String, Any?>, calc1rm: (Double, Double) -> Double?): List<Double> {
        val out = ArrayList<Double>()
        val vars = HashMap<String, Any?>()
        val ctx = Ctx(env, vars, state, out, calc1rm)
        program.forEach { exec(it, ctx) }
        return out
    }

    // ---------------------------------------------------------------- AST
    private sealed interface Expr {
        data class Num(val v: Double) : Expr
        data class Str(val v: String) : Expr
        data class Name(val n: String) : Expr
        data class Index(val target: Expr, val index: Expr) : Expr
        data class Call(val fn: String, val args: List<Expr>) : Expr
        data class Unary(val op: String, val e: Expr) : Expr
        data class Bin(val op: String, val a: Expr, val b: Expr) : Expr
        data class Ternary(val c: Expr, val a: Expr, val b: Expr) : Expr
    }

    private sealed interface Stmt {
        data class Assign(val target: String, val op: String, val e: Expr) : Stmt
        data class ExprStmt(val e: Expr) : Stmt
        data class If(val cond: Expr, val then: List<Stmt>, val otherwise: List<Stmt>) : Stmt
        data class For(val v: String, val list: Expr, val body: List<Stmt>) : Stmt
    }

    private class Ctx(
        val env: Map<String, Any?>,
        val vars: MutableMap<String, Any?>,
        val state: MutableMap<String, Any?>,
        val out: MutableList<Double>,
        val calc1rm: (Double, Double) -> Double?,
    )

    // ---------------------------------------------------------------- tokens
    private data class Tok(val kind: Char, val text: String) // n = number, i = identifier, s = string, o = operator

    private fun tokenize(src: String): List<Tok> {
        val out = ArrayList<Tok>()
        var i = 0
        val ops = listOf("==", "!=", "<=", ">=", "&&", "||", "+=", "-=", "*=", "/=", "+", "-", "*", "/", "%", "<", ">", "=", "!", "(", ")", "{", "}", "[", "]", ",", ";", "?", ":")
        while (i < src.length) {
            val c = src[i]
            when {
                c.isWhitespace() -> i++
                c == '/' && i + 1 < src.length && src[i + 1] == '/' -> { while (i < src.length && src[i] != '\n') i++ }
                c.isDigit() || (c == '.' && i + 1 < src.length && src[i + 1].isDigit()) -> {
                    val s = i
                    while (i < src.length && (src[i].isDigit() || src[i] == '.')) i++
                    // weights like 100kg / 225lb: keep the number, drop the unit
                    while (i < src.length && src[i].isLetter()) i++
                    out += Tok('n', src.substring(s, i).takeWhile { it.isDigit() || it == '.' })
                }
                c.isLetter() || c == '_' -> {
                    val s = i
                    while (i < src.length && (src[i].isLetterOrDigit() || src[i] == '_' || src[i] == '.')) i++
                    out += Tok('i', src.substring(s, i))
                }
                c == '"' -> {
                    val s = ++i
                    while (i < src.length && src[i] != '"') i++
                    out += Tok('s', src.substring(s, i))
                    i++
                }
                else -> {
                    val op = ops.firstOrNull { src.startsWith(it, i) } ?: throw LgUnsupported("character '$c'")
                    out += Tok('o', op)
                    i += op.length
                }
            }
        }
        return out
    }

    private fun peek(): Tok? = tokens.getOrNull(pos)
    private fun isOp(t: String) = peek()?.let { it.kind == 'o' && it.text == t } == true
    private fun expectOp(t: String) { if (!isOp(t)) throw LgUnsupported("expected $t"); pos++ }

    // ---------------------------------------------------------------- statements
    private fun parseBlockBody(endOnBrace: Boolean): List<Stmt> {
        val out = ArrayList<Stmt>()
        while (pos < tokens.size) {
            if (endOnBrace && isOp("}")) { pos++; return out }
            if (isOp(";")) { pos++; continue }
            out += parseStmt()
        }
        if (endOnBrace) throw LgUnsupported("unclosed block")
        return out
    }

    private fun parseBlock(): List<Stmt> =
        if (isOp("{")) { pos++; parseBlockBody(endOnBrace = true) } else listOf(parseStmt())

    private fun parseStmt(): Stmt {
        val t = peek() ?: throw LgUnsupported("end of script")
        if (t.kind == 'i' && t.text == "if") {
            pos++; expectOp("(")
            val c = parseExpr(); expectOp(")")
            val then = parseBlock()
            val other = if (peek()?.let { it.kind == 'i' && it.text == "else" } == true) { pos++; parseBlock() } else emptyList()
            return Stmt.If(c, then, other)
        }
        if (t.kind == 'i' && t.text == "for") {
            pos++; expectOp("(")
            val v = peek()?.takeIf { it.kind == 'i' }?.text ?: throw LgUnsupported("for variable"); pos++
            if (peek()?.text != "in") throw LgUnsupported("for … in"); pos++
            val list = parseExpr(); expectOp(")")
            return Stmt.For(v, list, parseBlock())
        }
        if (t.kind == 'i' && (t.text.startsWith("var.") || t.text.startsWith("state.")) && tokens.getOrNull(pos + 1)?.let { it.kind == 'o' && it.text in setOf("=", "+=", "-=", "*=", "/=") } == true) {
            pos++
            val op = peek()!!.text; pos++
            return Stmt.Assign(t.text, op, parseExpr())
        }
        return Stmt.ExprStmt(parseExpr())
    }

    // ---------------------------------------------------------------- expressions (precedence climbing)
    private fun parseExpr(): Expr {
        val c = parseBin(0)
        if (isOp("?")) { pos++; val a = parseExpr(); expectOp(":"); val b = parseExpr(); return Expr.Ternary(c, a, b) }
        return c
    }

    private fun parseBin(level: Int): Expr {
        if (level == levels.size) return parseUnary()
        var left = parseBin(level + 1)
        while (peek()?.let { it.kind == 'o' && it.text in levels[level] } == true) {
            val op = peek()!!.text; pos++
            left = Expr.Bin(op, left, parseBin(level + 1))
        }
        return left
    }

    private fun parseUnary(): Expr {
        if (isOp("-")) { pos++; return Expr.Unary("-", parseUnary()) }
        if (isOp("!")) { pos++; return Expr.Unary("!", parseUnary()) }
        return parsePostfix(parsePrimary())
    }

    private fun parsePostfix(e0: Expr): Expr {
        var e = e0
        while (isOp("[")) { pos++; val idx = parseExpr(); expectOp("]"); e = Expr.Index(e, idx) }
        return e
    }

    private fun parsePrimary(): Expr {
        val t = peek() ?: throw LgUnsupported("unexpected end")
        pos++
        return when (t.kind) {
            'n' -> Expr.Num(t.text.toDouble())
            's' -> Expr.Str(t.text)
            'i' -> if (isOp("(")) {
                pos++
                val args = ArrayList<Expr>()
                while (!isOp(")")) { args += parseExpr(); if (isOp(",")) pos++ }
                pos++
                Expr.Call(t.text, args)
            } else Expr.Name(t.text)
            else -> if (t.text == "(") parseExpr().also { expectOp(")") } else throw LgUnsupported("unexpected '${t.text}'")
        }
    }

    // ---------------------------------------------------------------- evaluation
    private fun exec(s: Stmt, c: Ctx) {
        when (s) {
            is Stmt.Assign -> {
                val store = if (s.target.startsWith("state.")) c.state else c.vars
                val v = eval(s.e, c)
                store[s.target] = when (s.op) {
                    "=" -> v
                    else -> arith(s.op.dropLast(1), store[s.target] ?: if (s.target.startsWith("state.")) 0.0 else null, v)
                }
            }
            is Stmt.ExprStmt -> eval(s.e, c)
            is Stmt.If -> (if (truthy(eval(s.cond, c))) s.then else s.otherwise).forEach { exec(it, c) }
            is Stmt.For -> {
                val list = eval(s.list, c) as? List<*> ?: return
                for (i in list.indices) {
                    c.vars[s.v] = (i + 1).toDouble() // Liftoscript lists are 1-based
                    s.body.forEach { exec(it, c) }
                }
            }
        }
    }

    private fun eval(e: Expr, c: Ctx): Any? = when (e) {
        is Expr.Num -> e.v
        is Expr.Str -> e.v
        is Expr.Name -> when {
            e.n.startsWith("var.") -> c.vars[e.n]
            e.n.startsWith("state.") -> c.state[e.n] ?: 0.0
            e.n == "true" -> 1.0
            e.n == "false" -> 0.0
            c.env.containsKey(e.n) -> c.env[e.n]
            else -> throw LgUnsupported("name ${e.n}")
        }
        is Expr.Index -> {
            val list = eval(e.target, c) as? List<*>
            val i = (eval(e.index, c) as? Double)?.toInt()
            if (list == null || i == null) null else list.getOrNull(i - 1) as? Double
        }
        is Expr.Unary -> when (e.op) {
            "-" -> (eval(e.e, c) as? Double)?.let { -it }
            else -> if (truthy(eval(e.e, c))) 0.0 else 1.0
        }
        is Expr.Ternary -> if (truthy(eval(e.c, c))) eval(e.a, c) else eval(e.b, c)
        is Expr.Bin -> when (e.op) {
            "&&" -> if (truthy(eval(e.a, c)) && truthy(eval(e.b, c))) 1.0 else 0.0
            "||" -> if (truthy(eval(e.a, c)) || truthy(eval(e.b, c))) 1.0 else 0.0
            else -> {
                val a = eval(e.a, c)
                val b = eval(e.b, c)
                when (e.op) {
                    "==" -> if (a == b) 1.0 else 0.0
                    "!=" -> if (a != b) 1.0 else 0.0
                    "<", ">", "<=", ">=" -> {
                        val x = a as? Double; val y = b as? Double
                        if (x == null || y == null) 0.0 else if (when (e.op) { "<" -> x < y; ">" -> x > y; "<=" -> x <= y; else -> x >= y }) 1.0 else 0.0
                    }
                    else -> arith(e.op, a, b)
                }
            }
        }
        is Expr.Call -> call(e, c)
    }

    private fun call(e: Expr.Call, c: Ctx): Any? {
        val args = e.args.map { eval(it, c) }
        fun nums(): List<Double> = args.flatMap { a -> when (a) { is List<*> -> a.filterIsInstance<Double>(); is Double -> listOf(a); else -> emptyList() } }
        return when (e.fn) {
            "point" -> {
                if (args.size != 1) throw LgUnsupported("point(x, y)")
                (args[0] as? Double)?.let(c.out::add)
                null
            }
            "max" -> nums().maxOrNull()
            "min" -> nums().minOrNull()
            "sum" -> nums().sum()
            "avg" -> nums().takeIf { it.isNotEmpty() }?.average()
            "count" -> args.sumOf { a -> when (a) { is List<*> -> a.count { it != null }; null -> 0; else -> 1 } }.toDouble()
            "floor" -> (args.firstOrNull() as? Double)?.let(::floor)
            "ceil" -> (args.firstOrNull() as? Double)?.let(::ceil)
            "round" -> (args.firstOrNull() as? Double)?.let { it.roundToLong().toDouble() }
            "calculate1RM" -> {
                val w = args.getOrNull(0) as? Double; val r = args.getOrNull(1) as? Double
                if (w == null || r == null) null else c.calc1rm(w, r)
            }
            "isExercise" -> if ((c.env["exercise"] as? String)?.equals(args.firstOrNull() as? String, ignoreCase = true) == true) 1.0 else 0.0
            else -> throw LgUnsupported("function ${e.fn}")
        }
    }

    private fun arith(op: String, a: Any?, b: Any?): Double? {
        val x = a as? Double ?: return null
        val y = b as? Double ?: return null
        return when (op) {
            "+" -> x + y
            "-" -> x - y
            "*" -> x * y
            "/" -> if (y == 0.0) null else x / y
            "%" -> if (y == 0.0) null else x % y
            else -> throw LgUnsupported("operator $op")
        }
    }

    private fun truthy(v: Any?): Boolean = when (v) {
        null -> false
        is Double -> v != 0.0
        is String -> v.isNotEmpty()
        is List<*> -> v.isNotEmpty()
        else -> true
    }

    private companion object {
        /** Binary operator precedence, loosest first. (A companion: the script is parsed during construction.) */
        val levels = listOf(setOf("||"), setOf("&&"), setOf("==", "!="), setOf("<", ">", "<=", ">="), setOf("+", "-"), setOf("*", "/", "%"))
    }
}

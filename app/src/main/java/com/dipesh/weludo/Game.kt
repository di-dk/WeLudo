package com.dipesh.weludo

import kotlin.random.Random

enum class PType { HUMAN, BOT, OFF }

/**
 * Board geometry on a 15x15 grid (col, row), row 0 at the top.
 * Players: 0 Red (top-left), 1 Green (top-right), 2 Yellow (bottom-right), 3 Blue (bottom-left).
 * Play goes clockwise in that order.
 *
 * A token's position is stored relative to its owner:
 *  -1      = in the yard
 *  0..50   = on the shared track (0 = own start square)
 *  51..55  = own home column
 *  56      = finished (home triangle)
 */
object Board {
    const val FINISH = 56
    val START = intArrayOf(0, 13, 26, 39)
    val STARS = intArrayOf(8, 21, 34, 47)
    val TRACK: Array<IntArray> = buildTrack()

    private fun buildTrack(): Array<IntArray> {
        val l = ArrayList<IntArray>()
        for (c in 1..5) l += intArrayOf(c, 6)
        for (r in 5 downTo 0) l += intArrayOf(6, r)
        l += intArrayOf(7, 0); l += intArrayOf(8, 0)
        for (r in 1..5) l += intArrayOf(8, r)
        for (c in 9..14) l += intArrayOf(c, 6)
        l += intArrayOf(14, 7); l += intArrayOf(14, 8)
        for (c in 13 downTo 9) l += intArrayOf(c, 8)
        for (r in 9..14) l += intArrayOf(8, r)
        l += intArrayOf(7, 14); l += intArrayOf(6, 14)
        for (r in 13 downTo 9) l += intArrayOf(6, r)
        for (c in 5 downTo 0) l += intArrayOf(c, 8)
        l += intArrayOf(0, 7); l += intArrayOf(0, 6)
        check(l.size == 52)
        return l.toTypedArray()
    }

    fun trackIndex(p: Int, rel: Int) = (START[p] + rel) % 52

    /** k = 1..5 along the home column */
    fun homeCell(p: Int, k: Int): IntArray = when (p) {
        0 -> intArrayOf(k, 7)
        1 -> intArrayOf(7, k)
        2 -> intArrayOf(14 - k, 7)
        else -> intArrayOf(7, 14 - k)
    }

    fun cell(p: Int, rel: Int): IntArray =
        if (rel <= 50) TRACK[trackIndex(p, rel)] else homeCell(p, rel - 50)
}

class MoveResult(
    val captured: List<IntArray>, // [player, token, relPosBeforeCapture]
    val reachedHome: Boolean,
    val playerFinished: Boolean
)

class Game(val types: Array<PType>, val safeStars: Boolean, val threeSixes: Boolean) {
    val pos = Array(4) { IntArray(4) { -1 } }
    var current = types.indexOfFirst { it != PType.OFF }.coerceAtLeast(0)
    var dice = 0
    var sixRun = 0
    val ranking = ArrayList<Int>()
    var over = false

    fun active(p: Int) = types[p] != PType.OFF
    fun done(p: Int) = pos[p].all { it == Board.FINISH }
    fun remaining() = (0..3).filter { active(it) && !done(it) }

    fun isSafe(trackIdx: Int): Boolean {
        if (!safeStars) return false
        return trackIdx in Board.START || trackIdx in Board.STARS
    }

    fun target(p: Int, t: Int, d: Int): Int = if (pos[p][t] == -1) 0 else pos[p][t] + d

    fun legalMoves(p: Int, d: Int): List<Int> = (0..3).filter { t ->
        val r = pos[p][t]
        if (r == -1) d == 6 else r != Board.FINISH && r + d <= Board.FINISH
    }

    fun apply(p: Int, t: Int, d: Int): MoveResult {
        val to = target(p, t, d)
        pos[p][t] = to
        val caps = ArrayList<IntArray>()
        if (to <= 50) {
            val ti = Board.trackIndex(p, to)
            if (!isSafe(ti)) {
                for (q in 0..3) {
                    if (q == p || !active(q)) continue
                    for (u in 0..3) {
                        val r = pos[q][u]
                        if (r in 0..50 && Board.trackIndex(q, r) == ti) {
                            caps += intArrayOf(q, u, r)
                            pos[q][u] = -1
                        }
                    }
                }
            }
        }
        val home = to == Board.FINISH
        var fin = false
        if (home && done(p) && p !in ranking) {
            ranking += p; fin = true
        }
        return MoveResult(caps, home, fin)
    }

    fun nextPlayer() {
        var n = current
        for (i in 0 until 4) {
            n = (n + 1) % 4
            if (active(n) && !done(n)) break
        }
        current = n
    }

    /** 0..100 */
    fun progress(p: Int) = pos[p].sumOf { it + 1 } * 100 / (57 * 4)

    fun save(): String = listOf(
        types.joinToString(",") { it.name },
        if (safeStars) "1" else "0",
        if (threeSixes) "1" else "0",
        current.toString(),
        sixRun.toString(),
        pos.joinToString(";") { it.joinToString(",") },
        ranking.joinToString(",")
    ).joinToString("|")

    companion object {
        fun load(s: String?): Game? {
            if (s.isNullOrEmpty()) return null
            return try {
                val f = s.split("|")
                val types = f[0].split(",").map { PType.valueOf(it) }.toTypedArray()
                val g = Game(types, f[1] == "1", f[2] == "1")
                g.current = f[3].toInt()
                g.sixRun = f[4].toInt()
                f[5].split(";").forEachIndexed { p, row ->
                    row.split(",").forEachIndexed { t, v -> g.pos[p][t] = v.toInt() }
                }
                if (f.size > 6) f[6].split(",").filter { it.isNotEmpty() }.forEach { g.ranking += it.toInt() }
                if (g.remaining().size < 2) null else g
            } catch (e: Exception) {
                null
            }
        }
    }
}

/** Computer player: weighs captures, safety, danger and progress. Uses the same dice as everyone. */
object Bot {
    private val noise = Random(System.nanoTime())

    fun choose(g: Game, p: Int, d: Int, moves: List<Int>): Int {
        var best = moves[0]
        var bestS = -1e9
        for (t in moves) {
            val s = score(g, p, t, d) + noise.nextDouble() * 4.0
            if (s > bestS) { bestS = s; best = t }
        }
        return best
    }

    private fun score(g: Game, p: Int, t: Int, d: Int): Double {
        val from = g.pos[p][t]
        val to = g.target(p, t, d)
        var s = 0.0
        if (from == -1) s += 45.0
        if (to == Board.FINISH) s += 60.0
        if (from <= 50 && to > 50) s += 30.0
        if (to <= 50) {
            val ti = Board.trackIndex(p, to)
            if (!g.isSafe(ti)) {
                for (q in 0..3) {
                    if (q == p || !g.active(q)) continue
                    for (u in 0..3) {
                        val r = g.pos[q][u]
                        if (r in 0..50 && Board.trackIndex(q, r) == ti) s += 55.0 + r * 0.8
                    }
                }
            } else s += 14.0
            s -= danger(g, p, ti) * 26.0
        }
        if (from in 0..50) {
            val fi = Board.trackIndex(p, from)
            s += danger(g, p, fi) * 22.0 + from * 0.15
        }
        s += to * 0.12
        return s
    }

    /** How many opponent tokens could land on this track square with a single roll. */
    fun danger(g: Game, p: Int, ti: Int): Int {
        if (g.isSafe(ti)) return 0
        var n = 0
        for (q in 0..3) {
            if (q == p || !g.active(q)) continue
            val rt = (ti - Board.START[q] + 52) % 52
            for (u in 0..3) {
                val r = g.pos[q][u]
                if (r in 0..50 && rt <= 50 && rt - r in 1..6) n++
                if (r == -1 && rt == 0) n++
            }
        }
        return n
    }
}

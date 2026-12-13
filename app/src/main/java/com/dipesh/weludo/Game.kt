package com.dipesh.weludo

import java.security.SecureRandom
import kotlin.math.abs
import kotlin.math.min
import kotlin.random.Random

enum class PType { HUMAN, BOT, OFF }

/**
 * Board geometry on a 15x15 grid (col, row), row 0 at the top.
 * Players: 0 Red (top-left), 1 Green (top-right), 2 Yellow (bottom-right), 3 Blue (bottom-left).
 *
 * Token position is relative to its owner:
 *  -1 yard, 0..50 shared track (0 = own start), 51..55 home column, 56 finished.
 */
object Board {
    const val FINISH = 56
    const val DEAD = -2   // Death Match: a cut token is gone for good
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

    fun homeCell(p: Int, k: Int): IntArray = when (p) {
        0 -> intArrayOf(k, 7)
        1 -> intArrayOf(7, k)
        2 -> intArrayOf(14 - k, 7)
        else -> intArrayOf(7, 14 - k)
    }

    fun cell(p: Int, rel: Int): IntArray =
        if (rel <= 50) TRACK[trackIndex(p, rel)] else homeCell(p, rel - 50)
}

/** Power-up tiles used in Power mode. */
object Pw {
    const val ROCKET = 0
    const val SHIELD = 1
    const val MAGIC = 2
    const val FIRE = 3
    const val TNT = 4
    const val MINE = 5
    const val ICE = 6
    const val LAUNCHER = 7
    const val WARP = 8
    const val LIGHTNING = 9
    const val BLIZZARD = 10
    const val HEART = 11
    const val BONUS = 12
    const val SWAP = 13
    const val FLOOD = 14
    const val TRAMPOLINE = 15
    const val PUSH = 16
    const val TORNADO = 17
    const val BANANA = 18
    const val PLANT = 19
    const val BRIDGE = 20
    const val HORSE = 21
    val ICON = arrayOf("🚀", "🛡️", "🎲", "🔥", "🧨", "💣", "🧊", "🎯", "🌟", "⚡", "❄️", "❤️", "🎁", "🔄", "🌊", "🤸", "👊", "🌪️", "🍌", "🌺", "🌿", "🐎")
    val NAME = arrayOf("Rocket", "Shield", "Magic Dice", "Fire", "TNT", "Landmine", "Ice", "Rocket Launcher", "Star Warp", "Lightning", "Blizzard", "Rescue", "Extra Roll", "Swap", "Flood", "Trampoline", "Push", "Tornado", "Banana Peel", "Snap Plant", "Vine Bridge", "Horse")
    val INFO = arrayOf(
        "jumps 6 squares further",
        "can't be cut for 3 turns",
        "pick your next dice number",
        "sets the next 6 squares on fire for 3 rounds; enemies there burn",
        "blasts every token within 2 squares each way, and the token that set it off too",
        "blows up under your token and sends it back home",
        "freezes your token so it misses a turn",
        "fire a rocket at any enemy token you choose, even one on a star or safe square; the recoil pushes your token back 2 squares",
        "jumps ahead to the next star or start square",
        "1 to 3 bolts strike random tokens anywhere on the track, yours included, and send them home",
        "freezes every unshielded enemy token on the track for a turn",
        "brings one of your tokens out of the yard onto your start square",
        "roll the dice again",
        "swaps places with the best-placed enemy token ahead of you",
        "you choose a direction and every token on the track moves 1 square that way (not on stars, not in a yard or home column)",
        "bounces your token 10 squares ahead in one jump",
        "a boxing glove punches the nearest enemy token within 12 squares ahead: on a star it is knocked back by a dice roll, anywhere else it is sent home",
        "sweeps the next 6 squares and tosses every token there up to 6 squares forward or back at random",
        "you slide straight ahead to the next corner: hit an enemy and it is out and you stop there; hit nobody and you crash and go home",
        "a hungry plant chases the nearest enemy token within 6 squares, eats it and sends it home",
        "a vine grows a bridge straight across to the next player's area: 13 squares ahead in one go",
        "your token mounts a horse and rides the same number you rolled again, trampling every enemy on the way"
    )
    /** spawn weights (equal for everyone; only the board position is random) */
    val WEIGHT = intArrayOf(3, 2, 2, 2, 2, 3, 2, 1, 2, 1, 1, 2, 2, 1, 1, 2, 2, 1, 2, 2, 1, 2)
}

class MoveResult {
    var owner = -1; var token = -1; var at = -1   // set on a chained result: whose token set the tile off, and where
    val captured = ArrayList<IntArray>()   // [player, token, rel] cut by landing
    val blasted = ArrayList<IntArray>()    // [player, token, rel] hit by fire / TNT
    var tile = -1
    var selfHit = false                    // own token sent home by a mine
    var selfFrom = -1
    var frozen = false
    var shieldBlocked = false
    var rocketSteps = 0
    var reachedHome = false
    var playerFinished = false
    var burned = false                     // walked into someone's fire trail
    var burnOwner = -1
    val ignited = ArrayList<Int>()         // track squares set ablaze by this move
    var launcher = false                   // picked up a rocket launcher: a target must be chosen
    val frozenList = ArrayList<IntArray>() // [player, token, rel] frozen by a blizzard
    var rescued = -1                       // own token brought out of the yard
    var bonus = false                      // extra roll
    var swapped: IntArray? = null          // [player, token, their old rel, their new rel]
    var swapFrom = -1                      // own rel before the swap
    val pushed = ArrayList<IntArray>()     // [player, token, old rel, new rel] moved back by a flood or push
    var pushRoll = 0                       // the dice rolled by a Push
    val selfStruck = ArrayList<IntArray>() // own tokens hit by one's own lightning
    var flood = false                      // picked up a flood: a direction must be chosen
    val swept = ArrayList<Int>()           // track squares a tornado passed over
    var slideSteps = -1                    // banana peel: squares slid (-1 = no slide)
    var slideFrom = -1
}

object Mode {
    const val CLASSIC = 0
    const val QUICK = 1    // first to bring 2 tokens home
    const val TIMED = 2    // 5 minutes, highest score wins
    const val DEATH = 3    // no safe squares, cut tokens are eliminated
    const val BLITZ = 4    // a clock of 2 minutes per player, highest score wins
    const val RUSH = 5     // any roll brings a token out of the yard
    const val SPRINT = 6   // first to bring 1 token home
    val NAME = arrayOf("Classic", "Quick", "5 Minutes", "Death Match", "2 Min Each", "Rush", "Sprint")
    /** Modes played against the clock, decided on score. */
    fun timed(m: Int) = m == TIMED || m == BLITZ
}

class Game(val types: Array<PType>, val safeStars: Boolean, val threeSixes: Boolean, val powerMode: Boolean = false, val mode: Int = Mode.CLASSIC,
           /** Bit i set = power i may appear on the board. */
           val pwMask: Int = -1,
           /** Team play: 0 = everyone for themselves, otherwise the number of teams (2 or more). */
           val teams: Int = 0) {
    /** Seats on the board (4 on the square board, 5–10 on the star boards). */
    val n = types.size
    /** Track length: 13 squares per seat. */
    val L = 13 * n
    /** Last track square of a token's lap (the entry to its home column); then 5 home squares, then finish. */
    val last = L - 2
    val finish = L + 4
    fun tix(p: Int, rel: Int) = (13 * p + rel) % L

    var timeLeft = if (mode == Mode.BLITZ) 120_000L * types.count { it != PType.OFF } else 300_000L
    private val powerRng = SecureRandom()   // fair dice for the Push power

    fun fresh() = Game(types.copyOf(), safeStars, threeSixes, powerMode, mode, pwMask, teams)

    /** Team of each seat. Players are dealt into teams in seat order (A, B, A, B...), so partners sit apart. Without teams everyone is their own. */
    val teamOf = IntArray(types.size).also { a ->
        var k = 0
        for (i in a.indices) a[i] = if (teams >= 2 && types[i] != PType.OFF) (k++) % teams else 100 + i
    }
    val teamPlay get() = teams >= 2
    fun ally(p: Int, q: Int) = teamOf[p] == teamOf[q]
    fun teamName(p: Int) = "Team " + ('A' + (teamOf[p] % 26))
    /** Team order after finalizeRanking, best first. */
    val teamRank = ArrayList<Int>()

    /** True when the game is decided. With teams: one team has every member finished, or (Death Match) only one team still has tokens. */
    fun isOver(): Boolean {
        val rem = remaining()
        if (!teamPlay) return rem.size <= 1
        val alive = rem.map { teamOf[it] }.toSet()
        val all = (0 until n).filter { active(it) }.map { teamOf[it] }.toSet()
        return alive.size <= 1 || (mode != Mode.DEATH && alive.size < all.size)
    }

    fun label(): String = when {
        mode == Mode.CLASSIC -> if (powerMode) "Classic + Power" else "Classic"
        else -> Mode.NAME[mode] + if (powerMode) " + Power" else ""
    } + if (teamPlay) " · $teams teams" else ""

    fun homeCount(p: Int) = pos[p].count { it == finish }
    fun aliveCount(p: Int) = pos[p].count { it != Board.DEAD && it != finish }

    /** 5 Minutes score: squares travelled plus 15 per cut. */
    fun score(p: Int) = pos[p].sumOf { maxOf(0, it + 1) } + kills[p] * 15

    /** Fill in the final ranking for everyone who has not already finished. */
    fun finalizeRanking() {
        val act = (0 until n).filter { active(it) }
        when (mode) {
            Mode.DEATH -> {
                ranking.clear()
                ranking += act.sortedByDescending { homeCount(it) * 1000 + aliveCount(it) * 100 + kills[it] * 10 - deaths[it] }
            }
            Mode.TIMED, Mode.BLITZ -> ranking += act.filter { it !in ranking }.sortedByDescending { score(it) }
            else -> ranking += act.filter { it !in ranking }.sortedByDescending { progress(it) }
        }
        if (teamPlay) {   // group the list by team, best team first, keeping each team's own order
            val idx = HashMap<Int, Int>(); ranking.forEachIndexed { i, p -> idx[p] = i }
            fun key(tm: Int): Double {
                val mem = act.filter { teamOf[it] == tm }
                if (Mode.timed(mode)) return -mem.sumOf { score(it) }.toDouble()
                val won = mode != Mode.DEATH && mem.all { done(it) }
                return (if (won) -1e6 else 0.0) + mem.sumOf { idx[it] ?: 99 }.toDouble() / mem.size
            }
            val order = act.map { teamOf[it] }.distinct().sortedBy { key(it) }
            val grouped = order.flatMap { tm -> ranking.filter { teamOf[it] == tm } }
            ranking.clear(); ranking += grouped
            teamRank.clear(); teamRank += order
        }
    }

    val pos = Array(n) { IntArray(4) { -1 } }
    var current = types.indexOfFirst { it != PType.OFF }.coerceAtLeast(0)
    var dice = 0
    var sixRun = 0
    val ranking = ArrayList<Int>()
    var over = false

    val kills = IntArray(n)
    val deaths = IntArray(n)
    val tiles = HashMap<Int, Int>()        // track index -> power type
    val shield = Array(n) { IntArray(4) }  // turns of shield left
    val frozen = Array(n) { IntArray(4) }  // turns frozen left
    val magic = IntArray(n)                // stored magic dice
    val fires = HashMap<Int, IntArray>()   // burning track square -> [owner, rounds left]

    fun active(p: Int) = types[p] != PType.OFF
    fun done(p: Int) = when (mode) {
        Mode.QUICK -> homeCount(p) >= 2
        Mode.SPRINT -> homeCount(p) >= 1
        Mode.DEATH -> pos[p].all { it == finish || it == Board.DEAD }
        else -> pos[p].all { it == finish }
    }
    fun remaining() = (0 until n).filter { active(it) && !done(it) }

    fun isSafe(trackIdx: Int): Boolean {
        if (!safeStars) return false
        return trackIdx % 13 == 0 || trackIdx % 13 == 8
    }

    fun target(p: Int, t: Int, d: Int): Int = if (pos[p][t] == -1) 0 else pos[p][t] + d

    fun legalMoves(p: Int, d: Int): List<Int> = (0..3).filter { t ->
        val r = pos[p][t]
        when {
            r == -1 -> d == 6 || mode == Mode.RUSH
            r == Board.DEAD -> false
            r == finish -> false
            frozen[p][t] > 0 -> false
            else -> r + d <= finish
        }
    }

    private fun sendHome(q: Int, u: Int) {
        pos[q][u] = if (mode == Mode.DEATH) Board.DEAD else -1; shield[q][u] = 0; frozen[q][u] = 0
    }

    private fun enemiesOn(p: Int, ti: Int): List<IntArray> {
        val l = ArrayList<IntArray>()
        for (q in 0 until n) {
            if (ally(p, q) || !active(q)) continue
            for (u in 0..3) {
                val r = pos[q][u]
                if (r in 0..last && tix(q, r) == ti && shield[q][u] == 0) l += intArrayOf(q, u, r)
            }
        }
        return l
    }

    /** Move token t of p by [steps] (from the yard, any steps value puts it on its start square). */
    fun apply(p: Int, t: Int, steps: Int): MoveResult {
        val res = MoveResult()
        lastChain.clear()
        val to = target(p, t, steps)
        pos[p][t] = to
        lastSteps = steps
        if (to <= last) {
            val ti = tix(p, to)
            if (!isSafe(ti)) {
                for (v in enemiesOn(p, ti)) { res.captured += v; sendHome(v[0], v[1]) }
            }
            val fire = fires[ti]
            if (fire != null && !ally(fire[0], p) && shield[p][t] == 0) {
                res.burned = true; res.burnOwner = fire[0]
                sendHome(p, t); deaths[p]++; kills[fire[0]]++
            } else if (powerMode) tiles.remove(ti)?.let { ty -> trigger(p, t, ti, ty, res) }
            // tokens this power threw somewhere set off whatever they landed on
            for (v in ArrayList(res.pushed)) chain(v[0], v[1])
            res.swapped?.let { chain(it[0], it[1]); chain(p, t) }
            if (res.tile == Pw.BANANA && !res.selfHit) chain(p, t)
        }
        for (v in res.captured + res.blasted) { kills[p]++; deaths[v[0]]++ }
        if (pos[p][t] == finish) res.reachedHome = true
        if (res.reachedHome && done(p) && p !in ranking && mode != Mode.DEATH) { ranking += p; res.playerFinished = true }
        return res
    }

    /** Results of tiles set off by tokens that a power moved (not by their own roll) during the last apply, flood or launch. */
    val lastChain = ArrayList<MoveResult>()
    /** Bonus rolls a player earned outside their own move; used up when their turn would otherwise end. */
    val bonusNext = IntArray(types.size)
    private val chainable = setOf(Pw.MINE, Pw.ICE, Pw.TNT, Pw.BANANA, Pw.BONUS, Pw.HEART, Pw.SHIELD, Pw.MAGIC, Pw.FIRE, Pw.LIGHTNING, Pw.BLIZZARD, Pw.PLANT)

    /** Token u of q was moved by a power: if it now stands on a trap or pick-up, that goes off for its owner. */
    private fun chain(q: Int, u: Int) {
        if (!powerMode || lastChain.size >= 12) return
        val r = pos[q][u]
        if (r !in 0..last) return
        val ti = tix(q, r)
        val ty = tiles[ti] ?: return
        if (ty !in chainable) return
        tiles.remove(ti)
        val sub = MoveResult(); sub.owner = q; sub.token = u; sub.at = r
        trigger(q, u, ti, ty, sub)
        for (v in sub.blasted) { kills[q]++; deaths[v[0]]++ }
        if (sub.bonus) bonusNext[q]++
        lastChain += sub
    }

    private var lastSteps = 0
    private fun trigger(p: Int, t: Int, ti: Int, ty: Int, res: MoveResult) {
        res.tile = ty
        when (ty) {
            Pw.PLANT -> {   // eats the nearest enemy within 6 squares either way (stars and shields protect)
                var best = 99
                val near = ArrayList<IntArray>()
                for (q in 0 until n) {
                    if (ally(p, q) || !active(q)) continue
                    for (u in 0..3) {
                        val r = pos[q][u]
                        if (r !in 0..last || shield[q][u] != 0) continue
                        val tk = tix(q, r)
                        if (isSafe(tk)) continue
                        val d = minOf((tk - ti + L) % L, (ti - tk + L) % L)
                        if (d > 6) continue
                        if (d < best) { best = d; near.clear() }
                        if (d == best) near += intArrayOf(q, u, r)
                    }
                }
                if (near.isNotEmpty()) { val v = near[powerRng.nextInt(near.size)]; res.blasted += v; sendHome(v[0], v[1]) }
            }
            Pw.BRIDGE -> res.rocketSteps = maxOf(0, minOf(13, last - pos[p][t]))
            Pw.HORSE -> {
                val cur = pos[p][t]
                val d = if (cur + lastSteps > finish) 0 else lastSteps
                for (k in 1..d) {
                    val r = cur + k
                    if (r > last) break
                    val tk = tix(p, r)
                    if (isSafe(tk)) continue
                    for (v in enemiesOn(p, tk)) { res.blasted += v; sendHome(v[0], v[1]) }
                }
                res.rocketSteps = d
            }
            Pw.ROCKET -> res.rocketSteps = min(6, finish - pos[p][t])
            Pw.SHIELD -> shield[p][t] = 3
            Pw.MAGIC -> magic[p] = min(3, magic[p] + 1)
            Pw.FIRE -> for (k in 1..6) {   // the next 6 squares burn for 3 rounds
                val tk = (ti + k) % L
                if (isSafe(tk)) continue
                fires[tk] = intArrayOf(p, 3)
                res.ignited += tk
                for (v in enemiesOn(p, tk)) { res.blasted += v; sendHome(v[0], v[1]) }
            }
            Pw.TNT -> {
                for (k in -2..2) {
                    val tk = (ti + k + L) % L
                    if (isSafe(tk)) continue
                    for (v in enemiesOn(p, tk)) { res.blasted += v; sendHome(v[0], v[1]) }
                }
                // the blast catches the token that set it off as well, unless a shield takes it
                if (shield[p][t] > 0) { shield[p][t] = 0; res.shieldBlocked = true }
                else { res.selfHit = true; res.selfFrom = pos[p][t]; sendHome(p, t); deaths[p]++ }
            }
            Pw.FLOOD -> res.flood = true
            Pw.TORNADO -> {
                val caught = ArrayList<IntArray>()
                for (k in 1..6) {
                    val tk = (ti + k) % L
                    res.swept += tk
                    if (isSafe(tk)) continue
                    for (q in 0 until n) {
                        if (!active(q)) continue
                        for (u in 0..3) {
                            if (q == p && u == t) continue
                            val r = pos[q][u]
                            if (r !in 0..last || tix(q, r) != tk || shield[q][u] != 0) continue
                            var d = powerRng.nextInt(6) + 1
                            if (powerRng.nextBoolean()) d = -d
                            val nr = (r + d).coerceIn(0, last)
                            if (nr != r) caught += intArrayOf(q, u, r, nr)
                        }
                    }
                }
                for (v in caught) { pos[v[0]][v[1]] = v[3]; res.pushed += v }
            }
            Pw.BANANA -> {
                // straight runs of the track end where it turns: after the 5th square of an arm's inward lane,
                // at the outer end of the outward lane, and on the single outer-middle square
                val o = ti % 13
                val maxSteps = when { o == 11 -> 0; o == 12 -> 5; o in 5..10 -> 10 - o; else -> 4 - o }
                var steps = 0
                var hit = false
                res.slideFrom = pos[p][t]
                for (k in 1..maxSteps) {
                    if (pos[p][t] + k > last) break
                    steps = k
                    val tk = (ti + k) % L
                    if (isSafe(tk)) continue
                    val e = enemiesOn(p, tk)
                    if (e.isNotEmpty()) {
                        for (v in e) { res.blasted += v; sendHome(v[0], v[1]) }
                        hit = true
                        break
                    }
                }
                res.slideSteps = steps
                pos[p][t] = pos[p][t] + steps
                if (!hit) {   // nobody to stop the slide: crash at the corner
                    if (shield[p][t] > 0) { shield[p][t] = 0; res.shieldBlocked = true }
                    else { res.selfHit = true; res.selfFrom = pos[p][t]; sendHome(p, t); deaths[p]++ }
                }
            }
            Pw.TRAMPOLINE -> res.rocketSteps = min(10, finish - pos[p][t])
            Pw.PUSH -> for (k in 1..12) {   // punches the nearest enemy ahead: off a star it is only knocked back, anywhere else it is out
                val tk = (ti + k) % L
                val safe = isSafe(tk)
                val e = enemiesOn(p, tk).filter { !safe || it[2] > 0 }
                if (e.isEmpty()) continue
                val v = e.maxByOrNull { it[2] } ?: continue
                if (safe) {
                    val roll = powerRng.nextInt(6) + 1
                    val nr = maxOf(0, v[2] - roll)
                    pos[v[0]][v[1]] = nr
                    res.pushed += intArrayOf(v[0], v[1], v[2], nr); res.pushRoll = roll
                } else { res.blasted += v; sendHome(v[0], v[1]) }
                break
            }
            Pw.LAUNCHER -> res.launcher = true
            Pw.WARP -> {
                var k = 0
                for (j in 1..13) {
                    val r2 = pos[p][t] + j
                    if (r2 > last) break
                    val m = tix(p, r2) % 13
                    if (m == 0 || m == 8) { k = j; break }
                }
                res.rocketSteps = k
            }
            Pw.LIGHTNING -> {
                // 1 to 3 bolts, each on a random token anywhere on the track, the striker's own included (stars and shields protect)
                val cand = ArrayList<IntArray>()
                for (q in 0 until n) {
                    if (!active(q)) continue
                    for (u in 0..3) {
                        val r = pos[q][u]
                        if (r in 0..last && shield[q][u] == 0 && !isSafe(tix(q, r))) cand += intArrayOf(q, u, r)
                    }
                }
                val bolts = minOf(cand.size, powerRng.nextInt(3) + 1)
                for (i in 0 until bolts) {
                    val v = cand.removeAt(powerRng.nextInt(cand.size))
                    if (ally(v[0], p)) { res.selfStruck += v; deaths[v[0]]++ } else res.blasted += v
                    sendHome(v[0], v[1])
                }
            }
            Pw.BLIZZARD -> for (q in 0 until n) {
                if (ally(p, q) || !active(q)) continue
                for (u in 0..3) {
                    val r = pos[q][u]
                    if (r in 0..last && shield[q][u] == 0 && !isSafe(tix(q, r))) { frozen[q][u] = 2; res.frozenList += intArrayOf(q, u, r) }
                }
            }
            Pw.HEART -> {
                val u = (0..3).firstOrNull { pos[p][it] == Board.DEAD } ?: (0..3).firstOrNull { pos[p][it] == -1 }
                if (u != null) { res.rescued = u; pos[p][u] = 0 } else res.bonus = true
            }
            Pw.BONUS -> res.bonus = true
            Pw.SWAP -> {
                var best: IntArray? = null
                var bestMine = pos[p][t]
                for (q in 0 until n) {
                    if (ally(p, q) || !active(q)) continue
                    for (u in 0..3) {
                        val r = pos[q][u]
                        if (r !in 0..last || shield[q][u] != 0 || isSafe(tix(q, r))) continue
                        val mine = (tix(q, r) - 13 * p + L) % L      // where I would be, in my own lap
                        val theirs = (ti - 13 * q + L) % L           // where they would be, in theirs
                        if (mine <= last && theirs <= last && mine > bestMine) { bestMine = mine; best = intArrayOf(q, u, r, theirs) }
                    }
                }
                best?.let {
                    res.swapFrom = pos[p][t]; res.swapped = it
                    pos[it[0]][it[1]] = it[3]; pos[p][t] = bestMine
                }
            }
            Pw.MINE -> {
                if (shield[p][t] > 0) { shield[p][t] = 0; res.shieldBlocked = true }
                else { res.selfHit = true; res.selfFrom = pos[p][t]; sendHome(p, t); deaths[p]++ }
            }
            Pw.ICE -> {
                if (shield[p][t] > 0) { shield[p][t] = 0; res.shieldBlocked = true }
                else { frozen[p][t] = 2; res.frozen = true }
            }
        }
    }

    /**
     * Flood: every token on the shared track, whoever owns it, moves one square forward (dir = 1) or back (dir = -1).
     * Tokens on a star or start square, in a yard or in a home column stay where they are.
     * Returns [player, token, old rel, new rel] for each token that moved.
     */
    fun flood(dir: Int): List<IntArray> {
        val moved = ArrayList<IntArray>()
        for (q in 0 until n) {
            if (!active(q)) continue
            for (u in 0..3) {
                val r = pos[q][u]
                if (r !in 0..last || isSafe(tix(q, r))) continue
                val nr = r + dir
                if (nr < 0 || nr > last) continue      // never pushed off the track into a yard or home column
                pos[q][u] = nr
                moved += intArrayOf(q, u, r, nr)
            }
        }
        lastChain.clear()
        for (m in moved) chain(m[0], m[1])
        return moved
    }

    /** Enemy tokens a rocket launcher can hit: anything out of its yard and not yet finished; only a Shield protects. */
    fun launchTargets(p: Int): List<IntArray> {
        val l = ArrayList<IntArray>()
        for (q in 0 until n) {
            if (ally(p, q) || !active(q)) continue
            for (u in 0..3) { val r = pos[q][u]; if (r in 0 until finish && shield[q][u] == 0) l += intArrayOf(q, u, r) }   // stars and safe squares give no cover
        }
        return l
    }

    /** Fire the launcher: the target goes home and the shooter recoils 2 squares. Returns the shooter's new position. */
    fun launch(p: Int, t: Int, q: Int, u: Int): Int {
        sendHome(q, u); kills[p]++; deaths[q]++
        lastChain.clear()
        if (pos[p][t] >= 0) {
            val before = pos[p][t]
            pos[p][t] = maxOf(0, before - 2)
            if (pos[p][t] != before) { chain(p, t); if (pos[p][t] < 0) return maxOf(0, before - 2) }
        }
        return pos[p][t]
    }

    /** Nearest unshielded enemy 1..6 squares ahead of track square ti. */
    fun fireTarget(p: Int, ti: Int): IntArray? {
        for (k in 1..6) {
            val tk = (ti + k) % L
            if (isSafe(tk)) continue
            val e = enemiesOn(p, tk)
            if (e.isNotEmpty()) return e.maxByOrNull { it[2] }
        }
        return null
    }

    /** Called when a player's new turn begins (not on bonus rolls). */
    fun beginTurn(p: Int) {
        val fi = fires.entries.iterator()
        while (fi.hasNext()) {
            val e = fi.next()
            if (e.value[0] == p) { e.value[1] = e.value[1] - 1; if (e.value[1] <= 0) fi.remove() }
        }
        for (t in 0..3) {
            if (shield[p][t] > 0) shield[p][t]--
            if (frozen[p][t] > 0) frozen[p][t]--
        }
    }

    fun spawnTile(rng: SecureRandom): Boolean {
        val occupied = HashSet<Int>()
        for (q in 0 until n) for (u in 0..3) { val r = pos[q][u]; if (r in 0..last) occupied += tix(q, r) }
        val free = (0 until L).filter { it % 13 != 0 && it % 13 != 8 && it !in occupied && it !in tiles && it !in fires }
        if (free.isEmpty()) return false
        var total = 0
        for (i in Pw.WEIGHT.indices) if ((pwMask and (1 shl i)) != 0) total += Pw.WEIGHT[i]
        if (total == 0) return false
        var w = rng.nextInt(total)
        var ty = -1
        for (i in Pw.WEIGHT.indices) {
            if ((pwMask and (1 shl i)) == 0) continue
            if (w < Pw.WEIGHT[i]) { ty = i; break }
            w -= Pw.WEIGHT[i]
        }
        if (ty < 0) return false
        tiles[free[rng.nextInt(free.size)]] = ty
        return true
    }

    fun nextPlayer() {
        var c = current
        for (i in 0 until n) {
            c = (c + 1) % n
            if (active(c) && !done(c)) break
        }
        current = c
    }

    fun progress(p: Int) = pos[p].sumOf { maxOf(0, it + 1) } * 100 / ((finish + 1) * 4)

    fun save(): String = listOf(
        types.joinToString(",") { it.name },
        if (safeStars) "1" else "0",
        if (threeSixes) "1" else "0",
        current.toString(),
        sixRun.toString(),
        pos.joinToString(";") { it.joinToString(",") },
        ranking.joinToString(","),
        if (powerMode) "1" else "0",
        tiles.entries.joinToString(",") { "${it.key}:${it.value}" },
        shield.joinToString(";") { it.joinToString(",") },
        frozen.joinToString(";") { it.joinToString(",") },
        magic.joinToString(","),
        kills.joinToString(","),
        deaths.joinToString(","),
        mode.toString(),
        timeLeft.toString(),
        fires.entries.joinToString(",") { "${it.key}:${it.value[0]}:${it.value[1]}" },
        pwMask.toString(),
        teams.toString()
    ).joinToString("|")

    companion object {
        private fun grid(s: String, into: Array<IntArray>) =
            s.split(";").forEachIndexed { p, row -> row.split(",").forEachIndexed { t, v -> into[p][t] = v.toInt() } }

        private fun row(s: String, into: IntArray) = s.split(",").forEachIndexed { i, v -> into[i] = v.toInt() }

        fun load(s: String?): Game? {
            if (s.isNullOrEmpty()) return null
            return try {
                val f = s.split("|")
                val types = f[0].split(",").map { PType.valueOf(it) }.toTypedArray()
                if (types.size !in 4..10) return null
                val power = f.size > 7 && f[7] == "1"
                val g = Game(types, f[1] == "1", f[2] == "1", power, if (f.size > 15) f[14].toInt().coerceIn(0, 6) else Mode.CLASSIC,
                    if (f.size > 17) f[17].toInt() else -1, if (f.size > 18) f[18].toInt().coerceIn(0, 5) else 0)
                if (f.size > 15) g.timeLeft = f[15].toLong()
                if (f.size > 16) f[16].split(",").filter { it.isNotEmpty() }.forEach { val q = it.split(":"); g.fires[q[0].toInt()] = intArrayOf(q[1].toInt(), q[2].toInt()) }
                g.current = f[3].toInt()
                g.sixRun = f[4].toInt()
                grid(f[5], g.pos)
                if (f.size > 6) f[6].split(",").filter { it.isNotEmpty() }.forEach { g.ranking += it.toInt() }
                if (f.size > 13) {
                    f[8].split(",").filter { it.isNotEmpty() }.forEach { val kv = it.split(":"); g.tiles[kv[0].toInt()] = kv[1].toInt() }
                    grid(f[9], g.shield); grid(f[10], g.frozen)
                    row(f[11], g.magic); row(f[12], g.kills); row(f[13], g.deaths)
                }
                if (g.isOver()) null else g
            } catch (e: Exception) {
                null
            }
        }
    }
}

/** Computer player. It gets exactly the same random dice as humans. */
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

    /** Which number to pick with a Magic Dice, or -1 to save it. */
    fun magicFace(g: Game, p: Int): Int {
        var bestF = -1
        var bestS = -1e9
        for (f in 1..6) {
            val ms = g.legalMoves(p, f)
            if (ms.isEmpty()) continue
            var s = ms.maxOf { score(g, p, it, f) }
            if (f == 6) s += 12.0
            if (s > bestS) { bestS = s; bestF = f }
        }
        // only spend it on something good: a capture, getting home, or leaving the yard when stuck
        val stuck = g.pos[p].all { it == -1 || it == g.finish || it == Board.DEAD }
        return if (bestS >= 55.0 || stuck) bestF else -1
    }

    fun score(g: Game, p: Int, t: Int, d: Int): Double {
        val from = g.pos[p][t]
        val to = g.target(p, t, d)
        var s = 0.0
        if (from == -1) s += 45.0
        if (to == g.finish) s += 60.0
        if (from <= g.last && to > g.last) s += 30.0
        if (to <= g.last) {
            val ti = g.tix(p, to)
            if (!g.isSafe(ti)) {
                for (q in 0 until g.n) {
                    if (g.ally(p, q) || !g.active(q)) continue
                    for (u in 0..3) {
                        val r = g.pos[q][u]
                        if (r in 0..g.last && g.tix(q, r) == ti && g.shield[q][u] == 0) s += 55.0 + r * 0.8
                    }
                }
            } else s += 14.0
            if (g.powerMode) {
                val shielded = g.shield[p][t] > 0
                when (g.tiles[ti]) {
                    Pw.ROCKET -> s += 22.0
                    Pw.SHIELD -> s += 18.0
                    Pw.MAGIC -> s += 20.0
                    Pw.FIRE -> s += if (g.fireTarget(p, ti) != null) 50.0 else 5.0
                    Pw.TNT -> s -= if (shielded) 0.0 else 30.0 + to * 0.6
                    Pw.FLOOD -> s += 25.0
                    Pw.TRAMPOLINE -> s += 28.0
                    Pw.PUSH -> s += 18.0
                    Pw.TORNADO -> s += 8.0
                    Pw.BANANA -> s -= if (shielded) 5.0 else 22.0 + to * 0.4
                    Pw.WARP -> s += 20.0
                    Pw.LIGHTNING -> s += 40.0
                    Pw.BLIZZARD -> s += 25.0
                    Pw.HEART -> s += 30.0
                    Pw.BONUS -> s += 25.0
                    Pw.PLANT -> s += 20.0
                    Pw.BRIDGE -> s += 35.0
                    Pw.HORSE -> s += 30.0
                    Pw.SWAP -> s += 30.0
                    Pw.LAUNCHER -> s += if (g.launchTargets(p).isNotEmpty()) 45.0 else 3.0
                    Pw.MINE -> s -= if (shielded) 5.0 else 40.0 + to * 0.8
                    Pw.ICE -> s -= if (shielded) 2.0 else 15.0
                }
            }
            if (g.shield[p][t] == 0) s -= danger(g, p, ti) * 26.0
            g.fires[ti]?.let { if (!g.ally(it[0], p) && g.shield[p][t] == 0) s -= 70.0 + to * 0.8 }
        }
        if (from in 0..g.last && g.shield[p][t] == 0) {
            val fi = g.tix(p, from)
            s += danger(g, p, fi) * 22.0 + from * 0.15
        }
        s += to * 0.12
        return s
    }

    /** The bot aims at the enemy token that has travelled furthest. */
    fun launchPick(targets: List<IntArray>): IntArray = targets.maxByOrNull { it[2] } ?: targets[0]

    fun danger(g: Game, p: Int, ti: Int): Int {
        if (g.isSafe(ti)) return 0
        var n = 0
        for (q in 0 until g.n) {
            if (g.ally(p, q) || !g.active(q)) continue
            val rt = (ti - 13 * q + g.L) % g.L
            for (u in 0..3) {
                val r = g.pos[q][u]
                if (r in 0..g.last && rt <= g.last && rt - r in 1..6 && g.frozen[q][u] == 0) n++
                if (r == -1 && rt == 0) n++
            }
        }
        return n
    }

    @Suppress("unused")
    private fun dist(a: Int, b: Int) = abs(a - b)
}

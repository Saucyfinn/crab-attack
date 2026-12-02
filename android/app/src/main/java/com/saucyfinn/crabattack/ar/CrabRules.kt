package com.saucyfinn.crabattack.ar

/*
 * Crab Attack AR: the rules, shared word for word with the iPhone version (ios/CrabAttack/ARCrabRules.swift).
 *
 * Your sandcastle stands on a real floor or table. Crabs come up from the "sea" (the far side of the castle from
 * where you stood when you built it) and scuttle round your real furniture to reach it. Flick the screen to throw
 * jandals, beach balls and water bombs at them. Three crabs reaching the castle ends the game.
 *
 * Every length here is in metres at floor size. On a table the whole game is shrunk by `tableScale`.
 */

enum class CrabKind(val hp: Int, val radius: Float, val speed: Float, val points: Int) {
    NORMAL(1, 0.045f, 0.16f, 10),
    JUMPY(1, 0.040f, 0.20f, 15),     // hops sideways every so often
    SHELL(2, 0.050f, 0.12f, 20),     // needs two hits (or one water bomb)
    KING(5, 0.080f, 0.09f, 60),      // big, slow, wears a crown
}

enum class Ammo(val label: String, val emoji: String, val hitRadius: Float, val damage: Int,
                     val bounces: Int, val pierce: Int, val splash: Float, val recharge: Double, val unlockRound: Int) {
    JANDAL("Jandal", "🩴", 0.06f, 1, 0, 1, 0f, 0.0, 1),
    BEACH_BALL("Beach ball", "🏐", 0.09f, 1, 2, 3, 0f, 0.0, 3),
    WATER_BOMB("Water bomb", "💧", 0.07f, 2, 0, 1, 0.25f, 4.0, 5),
}

/** One round of a lap. `surges` waves of `perSurge` crabs, `gap` seconds apart. Pop-up rounds use `popups` instead. */
data class ArRound(
    val name: String,
    val surges: Int,
    val perSurge: Int,
    val gap: Double,
    val news: String,
    val wet: Boolean = false,
    val arc: Float = 70f,             // half-width in degrees of the sea the crabs come from
    val jumpy: Float = 0f,            // share of crabs that are jumpy
    val shell: Float = 0f,            // share of crabs with shells
    val kings: Int = 0,               // kings per surge (in the last two surges, `lastKings`)
    val lastKings: Int = 0,
    val train: Boolean = false,       // each surge comes in a single file from one spot
    val popups: Int = 0,
)

object CrabRules {
    const val tableScale = 0.35f
    const val hearts = 3
    const val gravity = 9.8f
    /** Crabs within this of the castle's centre have reached it. */
    const val castleRadius = 0.14f
    /** How far from the castle crabs come up, at floor size. */
    const val spawnMin = 1.5f
    const val spawnMax = 2.4f
    /** Seconds between crabs of one surge. */
    const val stagger = 0.4
    /** Kills within this many seconds of each other build a combo (×2, ×3, up to ×4). */
    const val comboWindow = 1.5
    const val popupLife = 2.2
    const val roundBonus = 100
    const val heartBonus = 100

    val rounds = listOf(
        ArRound("Beach day", 3, 4, 5.0, "Flick up to throw a jandal. Crabs walk round your furniture, so watch the sides!"),
        ArRound("Incoming tide", 3, 5, 4.5, "Wet sand: the crabs are quicker.", wet = true),
        ArRound("Both sides", 4, 5, 4.5, "Shell crabs need two hits. New: the beach ball bounces through up to three crabs.", arc = 110f, shell = 0.25f),
        ArRound("Crab parade", 4, 6, 4.0, "Jumpy crabs hop sideways.", arc = 110f, jumpy = 0.3f, shell = 0.2f),
        ArRound("Diving crabs", 5, 6, 4.0, "King crabs! New: water bombs splash every crab nearby.", arc = 110f, jumpy = 0.2f, shell = 0.25f, kings = 1),
        ArRound("Pop-up crabs", 0, 0, 0.0, "Crabs pop up out of the sand. Hit them before they duck!", popups = 16),
        ArRound("Crab train", 6, 7, 3.6, "Crabs come in single file.", arc = 120f, jumpy = 0.3f, shell = 0.3f, kings = 1, train = true),
        ArRound("Last tide", 6, 7, 3.4, "Everything at once, and two kings at the end.", arc = 140f, jumpy = 0.3f, shell = 0.3f, kings = 1, lastKings = 2),
    )

    /** Round 1, 2, 3 ... forever: after round 8 the lap starts again, tougher each time. */
    fun round(n: Int): ArRound = rounds[(n - 1) % rounds.size]
    fun lap(n: Int): Int = (n - 1) / rounds.size

    /** More crabs and faster crabs on each lap after the first. */
    fun countScale(n: Int): Float = 1f + 0.25f * lap(n)
    fun speedScale(n: Int): Float = 1f + 0.08f * lap(n)

    fun unlocked(n: Int): List<Ammo> = Ammo.entries.filter { n >= it.unlockRound || lap(n) > 0 }

    /** Points for a combo of `chain` kills in a row. */
    fun comboMultiplier(chain: Int): Int = chain.coerceIn(1, 4)

    /**
     * A flick's launch speed, in metres a second at floor size: `upSpeed` is how fast the finger was moving up the
     * screen when it let go, in points (dp) a second. Too slow is not a throw.
     */
    fun launchSpeed(upSpeed: Float): Float? {
        if (upSpeed < 250f) return null
        val p = ((upSpeed - 250f) / (2200f - 250f)).coerceIn(0f, 1f)
        return 1.6f + 4.4f * p
    }

    /** Throws leave the hand at this angle above level. */
    const val launchAngleDegrees = 38f

    /**
     * The towel, as in the beach game: swipe across crabs on screen to swat them. A crab is hit when the swipe passes
     * within this many dp of it (or of its edge, for big crabs close up). A swipe that swats something doesn't also throw.
     */
    const val towelReach = 40f
    const val towelDamage = 1
}

/**
 * How hard the beach is, as in the beach game (the same order as its `modes`, so the start screen's choice carries over).
 * `pack`, `gap` and `speed` scale crabs per surge, seconds between surges and crab speed against Beach sports.
 */
enum class ArMode(val id: String, val pack: Float, val gap: Double, val speed: Float) {
    SUNBATHING("sun", 0.75f, 1.4, 0.85f),
    BEACH_SPORTS("sports", 1f, 1.0, 1f),
    LIFEGUARD("lifeguard", 1.1f, 0.85, 1.05f);

    /** Where its records are kept (Beach sports keeps the plain keys). */
    fun key(k: String) = if (this == BEACH_SPORTS) k else "$k-$id"
}

/**
 * Your towel, as in the beach game (the same order as its `towels`): how far from the phone a swat reaches (metres), how
 * wide a swipe hits (dp either side) and how hard.
 */
enum class ArTowel(val reach: Float, val width: Float, val damage: Int) {
    BEACH(2.5f, 40f, 1),
    POOL(3.5f, 28f, 1),
    BATH_SHEET(2.0f, 56f, 1),
    WET(2.2f, 38f, 2),
}

/**
 * Prizes, as in the beach game: you win one for each round you clear (at Christmas it comes in a cracker you pull),
 * and place it on your floor before a round. A crab that walks into it is held up for a moment; after `uses` crabs
 * it's used up. Sizes are metres at floor size. Shared with iPhone (ARCrabRules.swift).
 */
data class ArPrize(val name: String, val emoji: String, val shape: Shape, val radius: Float, val hold: Double, val uses: Int,
                   val colour: Int, val trim: Int) {
    enum class Shape { PAIR, LOUNGER, BOX, UMBRELLA, BOARD, WALL, SACK, SLEIGH, REINDEER, BARBIE, PAVLOVA, CROWN }

    companion object {
        val beach = listOf(
            ArPrize("Jandals", "🩴", Shape.PAIR, 0.12f, 0.45, 3, 0x2f8fe0, 0xffd34d),
            ArPrize("Sun lounger", "🏖️", Shape.LOUNGER, 0.30f, 0.5, 6, 0xf2f2f2, 0x4fb8ad),
            ArPrize("Chilly bin", "🧊", Shape.BOX, 0.16f, 0.8, 5, 0x3b78d8, 0xffffff),
            ArPrize("Beach umbrella", "⛱️", Shape.UMBRELLA, 0.24f, 0.55, 7, 0xff6f61, 0xffffff),
            ArPrize("Boogie board", "🏄", Shape.BOARD, 0.26f, 0.6, 6, 0xffb03b, 0x2e7f95),
            ArPrize("Windbreak", "🏳️", Shape.WALL, 0.40f, 0.6, 9, 0x4fb8ad, 0xfff1ca),
            ArPrize("Picnic hamper", "🧺", Shape.BOX, 0.16f, 1.1, 5, 0xb07a3c, 0xd94f4f),
        )
        val christmas = listOf(
            // What comes out of the cracker: never just another cracker.
            ArPrize("Paper crown", "👑", Shape.CROWN, 0.12f, 0.45, 3, 0xffd84a, 0xef4b4b),
            ArPrize("Santa’s sleigh", "🛷", Shape.SLEIGH, 0.30f, 0.5, 6, 0xc81e2a, 0xf6d36a),
            ArPrize("Pressie sack", "🎁", Shape.SACK, 0.16f, 0.8, 5, 0x9a6a3a, 0xd8282f),
            ArPrize("Inflatable reindeer", "🦌", Shape.REINDEER, 0.22f, 0.55, 7, 0x9a6338, 0xe8282f),
            ArPrize("Barbie", "🍖", Shape.BARBIE, 0.22f, 0.6, 6, 0x2b2b2b, 0xff7a2f),
            ArPrize("Tinsel windbreak", "🎄", Shape.WALL, 0.40f, 0.6, 9, 0x2f9d55, 0xf6d36a),
            ArPrize("Pavlova", "🍰", Shape.PAVLOVA, 0.16f, 1.1, 5, 0xfff8ec, 0xd8282f),
        )

        /** Christmas runs from 1 December to 6 January, by the phone's date, as in the beach game. */
        fun isChristmas(month: Int, day: Int) = month == 12 || (month == 1 && day <= 6)
        fun isChristmas(): Boolean {
            val c = java.util.Calendar.getInstance()
            return isChristmas(c.get(java.util.Calendar.MONTH) + 1, c.get(java.util.Calendar.DAY_OF_MONTH))
        }
        fun list() = if (isChristmas()) christmas else beach
        /** The prize for clearing round `n`. */
        fun forRound(n: Int) = list()[(n - 1) % list().size]
    }
}

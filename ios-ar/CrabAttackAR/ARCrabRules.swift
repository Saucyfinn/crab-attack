import Foundation

/*
 Crab Attack AR (a separate iPhone app from Crab Attack): the rules, shared word for word with the Android version (android/.../ar/CrabRules.kt).

 Your sandcastle stands on a real floor or table. Crabs come up from the "sea" (the far side of the castle from where
 you stood when you built it) and scuttle round your real furniture to reach it: on iPhones with LiDAR the scene mesh
 shows them the way. Flick the screen to throw jandals, beach balls and water bombs at them. Three crabs reaching
 the castle ends the game.

 Every length here is in metres at floor size. On a table the whole game is shrunk by `tableScale`.
 */

enum CrabKind: CaseIterable {
    case normal, jumpy, shell, king

    var hp: Int { switch self { case .normal: 1; case .jumpy: 1; case .shell: 2; case .king: 5 } }
    var radius: Float { switch self { case .normal: 0.045; case .jumpy: 0.040; case .shell: 0.050; case .king: 0.080 } }
    var speed: Float { switch self { case .normal: 0.16; case .jumpy: 0.20; case .shell: 0.12; case .king: 0.09 } }
    var points: Int { switch self { case .normal: 10; case .jumpy: 15; case .shell: 20; case .king: 60 } }
}

enum Ammo: Int, CaseIterable {
    case jandal, beachBall, waterBomb

    var label: String { switch self { case .jandal: "Jandal"; case .beachBall: "Beach ball"; case .waterBomb: "Water bomb" } }
    var emoji: String { switch self { case .jandal: "🩴"; case .beachBall: "🏐"; case .waterBomb: "💧" } }
    var hitRadius: Float { switch self { case .jandal: 0.06; case .beachBall: 0.09; case .waterBomb: 0.07 } }
    var damage: Int { switch self { case .jandal: 1; case .beachBall: 1; case .waterBomb: 2 } }
    var bounces: Int { self == .beachBall ? 2 : 0 }
    var pierce: Int { self == .beachBall ? 3 : 1 }
    var splash: Float { self == .waterBomb ? 0.25 : 0 }
    var recharge: Double { self == .waterBomb ? 4 : 0 }
    var unlockRound: Int { switch self { case .jandal: 1; case .beachBall: 3; case .waterBomb: 5 } }
}

/// One round of a lap. `surges` waves of `perSurge` crabs, `gap` seconds apart. Pop-up rounds use `popups` instead.
struct ARRound: Equatable {
    var name: String
    var surges: Int
    var perSurge: Int
    var gap: Double
    var news: String
    var wet = false
    var arc: Float = 70           // half-width in degrees of the sea the crabs come from
    var jumpy: Float = 0          // share of crabs that are jumpy
    var shell: Float = 0          // share of crabs with shells
    var kings = 0                 // kings per surge (in the last two surges, `lastKings`)
    var lastKings = 0
    var train = false             // each surge comes in a single file from one spot
    var popups = 0
}

enum CrabRules {
    static let tableScale: Float = 0.35
    static let hearts = 3
    static let gravity: Float = 9.8
    /// Crabs within this of the castle's centre have reached it.
    static let castleRadius: Float = 0.14
    /// How far from the castle crabs come up, at floor size.
    static let spawnMin: Float = 1.5
    static let spawnMax: Float = 2.4
    /// Seconds between crabs of one surge.
    static let stagger = 0.4
    /// Kills within this many seconds of each other build a combo (×2, ×3, up to ×4).
    static let comboWindow = 1.5
    static let popupLife = 2.2
    static let roundBonus = 100
    static let heartBonus = 100

    static let rounds: [ARRound] = [
        ARRound(name: "Beach day", surges: 3, perSurge: 4, gap: 5, news: "Flick up to throw a jandal. Crabs walk round your furniture, so watch the sides!"),
        ARRound(name: "Incoming tide", surges: 3, perSurge: 5, gap: 4.5, news: "Wet sand: the crabs are quicker.", wet: true),
        ARRound(name: "Both sides", surges: 4, perSurge: 5, gap: 4.5, news: "Shell crabs need two hits. New: the beach ball bounces through up to three crabs.", arc: 110, shell: 0.25),
        ARRound(name: "Crab parade", surges: 4, perSurge: 6, gap: 4, news: "Jumpy crabs hop sideways.", arc: 110, jumpy: 0.3, shell: 0.2),
        ARRound(name: "Diving crabs", surges: 5, perSurge: 6, gap: 4, news: "King crabs! New: water bombs splash every crab nearby.", arc: 110, jumpy: 0.2, shell: 0.25, kings: 1),
        ARRound(name: "Pop-up crabs", surges: 0, perSurge: 0, gap: 0, news: "Crabs pop up out of the sand. Hit them before they duck!", popups: 16),
        ARRound(name: "Crab train", surges: 6, perSurge: 7, gap: 3.6, news: "Crabs come in single file.", arc: 120, jumpy: 0.3, shell: 0.3, kings: 1, train: true),
        ARRound(name: "Last tide", surges: 6, perSurge: 7, gap: 3.4, news: "Everything at once, and two kings at the end.", arc: 140, jumpy: 0.3, shell: 0.3, kings: 1, lastKings: 2),
    ]

    /// Round 1, 2, 3 ... forever: after round 8 the lap starts again, tougher each time.
    static func round(_ n: Int) -> ARRound { rounds[(n - 1) % rounds.count] }
    static func lap(_ n: Int) -> Int { (n - 1) / rounds.count }

    /// More crabs and faster crabs on each lap after the first.
    static func countScale(_ n: Int) -> Float { 1 + 0.25 * Float(lap(n)) }
    static func speedScale(_ n: Int) -> Float { 1 + 0.08 * Float(lap(n)) }

    static func unlocked(_ n: Int) -> [Ammo] { Ammo.allCases.filter { n >= $0.unlockRound || lap(n) > 0 } }

    /// Points for a combo of `chain` kills in a row.
    static func comboMultiplier(_ chain: Int) -> Int { min(max(chain, 1), 4) }

    /// A flick's launch speed, in metres a second at floor size: `upSpeed` is how fast the finger was moving up the
    /// screen when it let go, in points a second. Too slow is not a throw.
    static func launchSpeed(_ upSpeed: Float) -> Float? {
        guard upSpeed >= 250 else { return nil }
        let p = min(max((upSpeed - 250) / (2200 - 250), 0), 1)
        return 1.6 + 4.4 * p
    }

    /// Throws leave the hand at this angle above level.
    static let launchAngleDegrees: Float = 38

    /// The towel, as in the beach game: swipe across crabs on screen to swat them. A crab is hit when the swipe
    /// passes within this many points of it (or of its edge, for big crabs close up). A swipe that swats something
    /// doesn't also throw.
    static let towelReach: Float = 40
    static let towelDamage = 1
}

/// How hard the beach is, as in the beach game. Each keeps its own best score and best round.
enum ARMode: Int, CaseIterable {
    case sunbathing, beachSports, lifeguard

    var name: String { switch self { case .sunbathing: "Sunbathing"; case .beachSports: "Beach sports"; case .lifeguard: "Lifeguard" } }
    var icon: String { switch self { case .sunbathing: "🏖️"; case .beachSports: "🏐"; case .lifeguard: "🛟" } }
    var trait: String {
        switch self {
        case .sunbathing: "Easy: smaller, slower hordes with more time between them."
        case .beachSports: "Hard: the full beach, as designed."
        case .lifeguard: "Expert: bigger, faster hordes and less time to breathe."
        }
    }
    /// Crabs per surge, seconds between surges, and crab speed, against Beach sports.
    var pack: Float { switch self { case .sunbathing: 0.75; case .beachSports: 1; case .lifeguard: 1.1 } }
    var gap: Double { switch self { case .sunbathing: 1.4; case .beachSports: 1; case .lifeguard: 0.85 } }
    var speed: Float { switch self { case .sunbathing: 0.85; case .beachSports: 1; case .lifeguard: 1.05 } }
    /// Where its records are kept (Beach sports keeps the plain keys).
    func key(_ k: String) -> String { self == .beachSports ? k : k + "-" + ["sun", "sports", "lifeguard"][rawValue] }
}

/// Your towel, as in the beach game: how far away a swat reaches, how wide a swipe hits, and how hard.
enum ARTowel: Int, CaseIterable {
    case beach, pool, bathSheet, wet

    var name: String { switch self { case .beach: "Beach towel"; case .pool: "Pool towel"; case .bathSheet: "Bath sheet"; case .wet: "Wet towel" } }
    var trait: String {
        switch self {
        case .beach: "All-rounder."
        case .pool: "Longest reach, but narrow swipes."
        case .bathSheet: "Widest swipes, but short."
        case .wet: "Short, but one swat clears a shell crab."
        }
    }
    /// Metres from the phone a swat reaches.
    var reach: Float { switch self { case .beach: 2.5; case .pool: 3.5; case .bathSheet: 2.0; case .wet: 2.2 } }
    /// Points either side of the swipe that still hit.
    var width: Float { switch self { case .beach: 40; case .pool: 28; case .bathSheet: 56; case .wet: 38 } }
    var damage: Int { self == .wet ? 2 : 1 }
    /// Colours, as in the beach game.
    var colour: (UInt32, UInt32) {
        switch self {
        case .beach: (0x4fb8ad, 0xfff1ca); case .pool: (0x4f7fd8, 0xeaf1ff)
        case .bathSheet: (0xf08a4b, 0xffe2b8); case .wet: (0x2e7f95, 0xa9dbe6)
        }
    }
}

/// Prizes, as in the beach game: you win one for each round you clear (at Christmas it comes in a cracker you pull),
/// and place it on your floor before a round. A crab that walks into it is held up for a moment; after `uses` crabs
/// it's used up. Sizes are metres at floor size. Shared with Android (CrabRules.kt).
struct ARPrize: Equatable {
    enum Shape { case pair, lounger, box, umbrella, board, wall, sack, sleigh, reindeer, barbie, pavlova, crown }
    let name: String
    let emoji: String
    let shape: Shape
    let radius: Float
    let hold: Double
    let uses: Int
    let colour: UInt32
    let trim: UInt32

    static let beach: [ARPrize] = [
        ARPrize(name: "Jandals", emoji: "🩴", shape: .pair, radius: 0.12, hold: 0.45, uses: 3, colour: 0x2f8fe0, trim: 0xffd34d),
        ARPrize(name: "Sun lounger", emoji: "🏖️", shape: .lounger, radius: 0.30, hold: 0.5, uses: 6, colour: 0xf2f2f2, trim: 0x4fb8ad),
        ARPrize(name: "Chilly bin", emoji: "🧊", shape: .box, radius: 0.16, hold: 0.8, uses: 5, colour: 0x3b78d8, trim: 0xffffff),
        ARPrize(name: "Beach umbrella", emoji: "⛱️", shape: .umbrella, radius: 0.24, hold: 0.55, uses: 7, colour: 0xff6f61, trim: 0xffffff),
        ARPrize(name: "Boogie board", emoji: "🏄", shape: .board, radius: 0.26, hold: 0.6, uses: 6, colour: 0xffb03b, trim: 0x2e7f95),
        ARPrize(name: "Windbreak", emoji: "🏳️", shape: .wall, radius: 0.40, hold: 0.6, uses: 9, colour: 0x4fb8ad, trim: 0xfff1ca),
        ARPrize(name: "Picnic hamper", emoji: "🧺", shape: .box, radius: 0.16, hold: 1.1, uses: 5, colour: 0xb07a3c, trim: 0xd94f4f),
    ]
    static let christmas: [ARPrize] = [
        // What comes out of the cracker: never just another cracker.
        ARPrize(name: "Paper crown", emoji: "👑", shape: .crown, radius: 0.12, hold: 0.45, uses: 3, colour: 0xffd84a, trim: 0xef4b4b),
        ARPrize(name: "Santa’s sleigh", emoji: "🛷", shape: .sleigh, radius: 0.30, hold: 0.5, uses: 6, colour: 0xc81e2a, trim: 0xf6d36a),
        ARPrize(name: "Pressie sack", emoji: "🎁", shape: .sack, radius: 0.16, hold: 0.8, uses: 5, colour: 0x9a6a3a, trim: 0xd8282f),
        ARPrize(name: "Inflatable reindeer", emoji: "🦌", shape: .reindeer, radius: 0.22, hold: 0.55, uses: 7, colour: 0x9a6338, trim: 0xe8282f),
        ARPrize(name: "Barbie", emoji: "🍖", shape: .barbie, radius: 0.22, hold: 0.6, uses: 6, colour: 0x2b2b2b, trim: 0xff7a2f),
        ARPrize(name: "Tinsel windbreak", emoji: "🎄", shape: .wall, radius: 0.40, hold: 0.6, uses: 9, colour: 0x2f9d55, trim: 0xf6d36a),
        ARPrize(name: "Pavlova", emoji: "🍰", shape: .pavlova, radius: 0.16, hold: 1.1, uses: 5, colour: 0xfff8ec, trim: 0xd8282f),
    ]

    /// Christmas runs from 1 December to 6 January, by the phone's date, as in the beach game.
    static func isChristmas(_ date: Date = Date()) -> Bool {
        let c = Calendar.current.dateComponents([.month, .day], from: date)
        return c.month == 12 || (c.month == 1 && (c.day ?? 0) <= 6)
    }
    static var list: [ARPrize] { isChristmas() ? christmas : beach }
    /// The prize for clearing round `n`.
    static func forRound(_ n: Int) -> ARPrize { list[(n - 1) % list.count] }
    static func named(_ name: String) -> ARPrize? { (beach + christmas).first { $0.name == name } }
}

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

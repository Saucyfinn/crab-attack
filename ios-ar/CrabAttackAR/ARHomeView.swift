import SwiftUI

/// The landing page, like the beach game's start screen: pick how hard the beach is and your towel, then play
/// (or continue a game left part-way). The 📳 button turns vibration on and off, and ? opens the guide.
struct ARHomeView: View {
    let onPlay: (ARMode, ARTowel, ARSavedGame?) -> Void

    @AppStorage("crabAR-mode") private var modeIndex = ARMode.beachSports.rawValue
    @AppStorage("crabAR-towel") private var towelIndex = ARTowel.beach.rawValue
    @AppStorage("crabAR-haptics") private var haptics = true
    @State private var showGuide = false
    @State private var refresh = 0

    private var mode: ARMode { ARMode(rawValue: modeIndex) ?? .beachSports }
    private var towel: ARTowel { ARTowel(rawValue: towelIndex) ?? .beach }

    var body: some View {
        let saved = ARSavedGame.load(mode)
        let best = UserDefaults.standard.integer(forKey: mode.key("crabAR-best"))
        let bestRound = UserDefaults.standard.integer(forKey: mode.key("crabAR-bestRound"))
        ZStack {
            LinearGradient(colors: [Color(red: 0.11, green: 0.33, blue: 0.40), sea], startPoint: .top, endPoint: .bottom)
                .ignoresSafeArea()
            VStack(spacing: 0) {
                HStack {
                    Text("CRAB\nATTACK AR").font(.system(size: 13, weight: .black)).foregroundStyle(cream).lineSpacing(-2)
                    Spacer()
                    roundButton(haptics ? "📳" : "📴", label: haptics ? "Turn vibration off" : "Turn vibration on") { haptics.toggle() }
                    roundButton("?", label: "How to play") { showGuide = true }
                }
                .padding(.horizontal, 18).padding(.top, 8)
                ScrollView {
                    VStack(spacing: 18) {
                        Text("🦀").font(.system(size: 64)).padding(.top, 8)
                        Text("Save your\nsandcastle.")
                            .font(.system(size: 44, weight: .heavy)).tracking(-1.5)
                            .multilineTextAlignment(.center).foregroundStyle(coral)
                        Text("Crabs are coming into your room!\nSwat them with your towel, or flick jandals at them.")
                            .font(.title3).multilineTextAlignment(.center).foregroundStyle(cream.opacity(0.95))
                            .padding(.horizontal, 24)
                        picker
                        Button {
                            onPlay(mode, towel, saved)
                        } label: {
                            Text(saved.map { "Continue · Round \($0.round)" } ?? "Let’s play")
                                .font(.title3.bold()).foregroundStyle(sea)
                                .padding(.horizontal, 30).padding(.vertical, 18)
                                .background(LinearGradient(colors: [Color(red: 1, green: 0.77, blue: 0.55), Color(red: 1, green: 0.62, blue: 0.36)],
                                                           startPoint: .top, endPoint: .bottom), in: RoundedRectangle(cornerRadius: 18))
                                .shadow(color: .black.opacity(0.3), radius: 10, y: 6)
                        }
                        if saved != nil {
                            Button("Start over") {
                                ARSavedGame.save(nil, mode)
                                refresh += 1
                                onPlay(mode, towel, nil)
                            }
                            .font(.headline).underline().foregroundStyle(cream)
                        }
                        Text(best > 0 ? "Best score \(best) · best round \(max(bestRound, 1))"
                             : "Point your phone at the floor or a table to start.")
                            .font(.footnote).foregroundStyle(cream.opacity(0.75)).padding(.bottom, 24)
                    }
                    .frame(maxWidth: 420)
                    .frame(maxWidth: .infinity)
                    .id(refresh)
                }
            }
        }
        .sheet(isPresented: $showGuide) { ARGuideView() }
    }

    private var picker: some View {
        VStack(spacing: 12) {
            HStack(spacing: 8) {
                ForEach(ARMode.allCases, id: \.self) { m in
                    choice(selected: m == mode) { modeIndex = m.rawValue } label: {
                        VStack(spacing: 4) { Text(m.icon).font(.title2); Text(m.name).font(.caption.bold()) }
                    }
                    .accessibilityLabel(m.name)
                }
            }
            Text(mode.trait).font(.footnote).foregroundStyle(cream.opacity(0.85)).multilineTextAlignment(.center)
            HStack(spacing: 8) {
                ForEach(ARTowel.allCases, id: \.self) { t in
                    choice(selected: t == towel) { towelIndex = t.rawValue } label: {
                        VStack(spacing: 4) { swatch(t); Text(t.name).font(.caption2.bold()).lineLimit(2).multilineTextAlignment(.center) }
                    }
                    .accessibilityLabel(t.name)
                }
            }
            VStack(spacing: 6) {
                Text(towel.trait).font(.footnote).foregroundStyle(cream.opacity(0.85))
                meter("Reach", (towel.reach - 1.5) / 2.2)
                meter("Width", (towel.width - 20) / 40)
                meter("Power", Float(towel.damage) / 2)
            }
            .padding(.horizontal, 30)
        }
        .padding(.horizontal, 16)
    }

    private func choice<L: View>(selected: Bool, action: @escaping () -> Void, @ViewBuilder label: () -> L) -> some View {
        Button(action: action) {
            label().foregroundStyle(cream)
                .frame(maxWidth: .infinity, minHeight: 64)
                .padding(.vertical, 6)
                .background(selected ? coral.opacity(0.28) : Color.white.opacity(0.07), in: RoundedRectangle(cornerRadius: 14))
                .overlay(RoundedRectangle(cornerRadius: 14).stroke(selected ? coral : Color.white.opacity(0.15), lineWidth: selected ? 2 : 1))
        }
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    private func swatch(_ t: ARTowel) -> some View {
        let (a, b) = t.colour
        return HStack(spacing: 0) {
            ForEach(0..<5) { i in Rectangle().fill(hex(i.isMultiple(of: 2) ? a : b)) }
        }
        .frame(width: 34, height: 22).clipShape(RoundedRectangle(cornerRadius: 4))
    }

    private func meter(_ label: String, _ v: Float) -> some View {
        HStack(spacing: 10) {
            Text(label).font(.caption.bold()).foregroundStyle(cream).frame(width: 56, alignment: .leading)
            GeometryReader { g in
                ZStack(alignment: .leading) {
                    Capsule().fill(Color.white.opacity(0.15))
                    Capsule().fill(coral).frame(width: g.size.width * CGFloat(min(max(v, 0.08), 1)))
                }
            }
            .frame(height: 8)
        }
    }

    private func roundButton(_ text: String, label: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(text).font(.headline).foregroundStyle(cream).frame(width: 44, height: 44)
                .background(Color.white.opacity(0.1), in: RoundedRectangle(cornerRadius: 12))
                .overlay(RoundedRectangle(cornerRadius: 12).stroke(Color.white.opacity(0.22)))
        }
        .accessibilityLabel(label)
    }

    private func hex(_ v: UInt32) -> Color {
        Color(red: Double((v >> 16) & 0xff) / 255, green: Double((v >> 8) & 0xff) / 255, blue: Double(v & 0xff) / 255)
    }
}

/// How to play, like the beach game's "Towel tricks" guide.
struct ARGuideView: View {
    @Environment(\.dismiss) private var dismiss

    private let items: [(String, String)] = [
        ("Build your castle", "Point your phone at the floor or a table and tap where the yellow ring shows. On a table you get a small tabletop beach."),
        ("Look around first", "Before each round, walk round the castle so the crabs can find their way round your furniture."),
        ("Swipe · Towel", "Swipe across crabs to swat them. Your towel only reaches crabs near you; the pool towel reaches farthest."),
        ("Flick · Throw", "Flick up to throw. Harder goes further, and a sideways flick curves it. The white ring shows where it will land."),
        ("🩴 🏐 💧", "Jandals from the start, beach balls from round 3 (they bounce through up to three crabs) and water bombs from round 5 (they splash everything nearby). Tap the button in the corner to switch."),
        ("Crabs you can't see", "A 🦀 marker at the edge of the screen points the way to turn, and you'll be told when crabs are coming from behind you."),
        ("Shell crab", "Two hits, or one swat with the wet towel or one water bomb."),
        ("Jumpy crab", "Hops sideways now and then."),
        ("Crowned king crab", "Big and slow. Five hits."),
        ("Pop-up crabs", "They pop up out of the sand. Hit them before they duck."),
        ("Sunbathing · Beach sports · Lifeguard", "Pick how hard the beach is on the home page. Each keeps its own best score and best round."),
        ("Eight rounds", "Then the tide comes round again, tougher each time. It never stops."),
    ]

    var body: some View {
        ZStack {
            sea.ignoresSafeArea()
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text("How to play").font(.largeTitle.bold()).foregroundStyle(coral)
                    ForEach(items, id: \.0) { item in
                        VStack(alignment: .leading, spacing: 4) {
                            Text(item.0).font(.headline).foregroundStyle(coral)
                            Text(item.1).foregroundStyle(cream)
                        }
                    }
                    Button { dismiss() } label: {
                        Text("Got it").font(.title3.bold()).foregroundStyle(sea).frame(maxWidth: .infinity).padding(.vertical, 16)
                            .background(coral, in: RoundedRectangle(cornerRadius: 18))
                    }
                    .padding(.top, 8)
                }
                .padding(24)
            }
        }
    }
}

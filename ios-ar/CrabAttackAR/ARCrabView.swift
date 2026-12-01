import ARKit
import SceneKit
import SwiftUI

let sea = Color(red: 16 / 255, green: 44 / 255, blue: 56 / 255)
let cream = Color(red: 1, green: 245 / 255, blue: 217 / 255)
let coral = Color(red: 1, green: 189 / 255, blue: 132 / 255)

/// Crab Attack AR: the camera view with the game in it, and the on-screen display. Opened from the landing page
/// (ARHomeView); the Ⅱ button pauses, with a way back there.
struct ARCrabView: View {
    @StateObject private var game: ARCrabGame
    @Environment(\.scenePhase) private var scenePhase
    let onHome: () -> Void

    init(mode: ARMode, towel: ARTowel, from saved: ARSavedGame?, onHome: @escaping () -> Void) {
        _game = StateObject(wrappedValue: ARCrabGame(mode: mode, towel: towel, from: saved))
        self.onHome = onHome
    }

    var body: some View {
        let h = game.hud
        ZStack {
            ARCrabContainer(game: game).ignoresSafeArea()
            // Crabs off the screen: a marker at the edge pointing the way to turn.
            ZStack {
                ForEach(h.arrows) { a in
                    ZStack {
                        Image(systemName: "arrowtriangle.right.fill")
                            .font(.system(size: 16, weight: .bold))
                            .foregroundStyle(coral)
                            .offset(x: 30)
                            .rotationEffect(.radians(a.angle))
                        Circle().fill(sea.opacity(0.85)).frame(width: 46, height: 46)
                            .overlay(Circle().stroke(coral, lineWidth: 2))
                        Text(a.king ? "👑" : "🦀").font(.system(size: 24))
                        if a.count > 1 {
                            Text("\(a.count)").font(.caption.bold()).foregroundStyle(sea)
                                .padding(.horizontal, 6).padding(.vertical, 2)
                                .background(coral, in: Capsule())
                                .offset(x: 16, y: -18)
                        }
                    }
                    .position(x: a.x, y: a.y)
                }
            }
            .ignoresSafeArea()
            .allowsHitTesting(false)
            VStack(spacing: 10) {
                topBar(h)
                if !h.message.isEmpty {
                    Text(h.message)
                        .font(.title2.bold())
                        .multilineTextAlignment(.center)
                        .foregroundStyle(cream)
                        .shadow(color: .black.opacity(0.7), radius: 4, y: 2)
                        .padding(.horizontal, 24)
                        .allowsHitTesting(false)
                }
                Spacer()
                if !h.hint.isEmpty {
                    Text(h.hint)
                        .font(.subheadline)
                        .multilineTextAlignment(.center)
                        .foregroundStyle(cream)
                        .padding(.horizontal, 16).padding(.vertical, 8)
                        .background(sea.opacity(0.75), in: Capsule())
                        .allowsHitTesting(false)
                }
                if h.paused { pauseCard() } else if !h.title.isEmpty { card(h) }
                if h.phase == .placing && h.canPlace {
                    pill("🏰 Build here", primary: true) { game.placePressed() }
                }
                bottomRow(h)
            }
            .padding(.horizontal, 16)
            .padding(.bottom, 12)
        }
        .statusBarHidden()
        .persistentSystemOverlays(.hidden)
        // Flicks often start at the bottom edge: keep them for the game, not the Home gesture.
        .defersSystemGestures(on: .all)
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { game.resume() } else { game.saveProgress(); game.pause() }
        }
    }

    private func topBar(_ h: ARCrabHud) -> some View {
        HStack(spacing: 10) {
            Button { game.pausePressed() } label: {
                Text("Ⅱ").font(.headline).frame(width: 44, height: 44)
                    .background(sea.opacity(0.8), in: RoundedRectangle(cornerRadius: 12))
            }
            .foregroundStyle(cream)
            .accessibilityLabel("Pause")
            if h.phase == .placing {
                Text("Crab Attack AR").font(.headline)
                Spacer()
                if h.best > 0 { Text("Best \(h.best)").font(.headline) }
            } else {
                Text("Round \(h.round) · \(h.roundName)" + (h.phase == .playing ? "  🦀 \(h.crabsLeft)" : ""))
                    .font(.subheadline.bold()).lineLimit(1).minimumScaleFactor(0.7)
                Spacer()
                Text(String(repeating: "❤️", count: max(h.hearts, 0)) + String(repeating: "🤍", count: max(CrabRules.hearts - h.hearts, 0)))
                Text("\(h.score)").font(.title2.bold()).monospacedDigit()
            }
        }
        .foregroundStyle(cream)
        .shadow(color: .black.opacity(0.6), radius: 3, y: 1)
        .padding(.top, 8)
    }

    private func card(_ h: ARCrabHud) -> some View {
        VStack(spacing: 10) {
            Text(h.title).font(.title2.bold()).foregroundStyle(coral).multilineTextAlignment(.center)
            Text(h.detail).font(.callout).foregroundStyle(cream).multilineTextAlignment(.center)
            pill(h.primary, primary: true) { game.primaryPressed() }
            if !h.secondary.isEmpty { pill(h.secondary) { game.secondaryPressed() } }
        }
        .padding(20)
        .frame(maxWidth: .infinity)
        .background(Color(red: 22 / 255, green: 60 / 255, blue: 70 / 255).opacity(0.9), in: RoundedRectangle(cornerRadius: 24))
    }

    /// Buttons sit to the sides, so the middle of the screen, where flicks and swipes start, is free.
    private func pauseCard() -> some View {
        VStack(spacing: 10) {
            Text("Paused").font(.title2.bold()).foregroundStyle(coral)
            pill("Resume", primary: true) { game.resumePressed() }
            pill("🏠 Home page") { game.leave(); onHome() }
            pill("Start over") { game.restartPressed() }
        }
        .padding(20)
        .frame(maxWidth: .infinity)
        .background(Color(red: 22 / 255, green: 60 / 255, blue: 70 / 255).opacity(0.92), in: RoundedRectangle(cornerRadius: 24))
    }

    @ViewBuilder private func bottomRow(_ h: ARCrabHud) -> some View {
        HStack(spacing: 16) {
            if h.phase == .ready { pill("🏰 Move") { game.movePressed() } }
            Spacer()
            if h.phase == .playing && !h.paused {
                Button { game.nextAmmo() } label: {
                    Text(h.ammo.emoji).font(.system(size: 38))
                        .frame(width: 76, height: 76)
                        .background(sea.opacity(0.8), in: Circle())
                        .overlay(Circle().trim(from: 0, to: h.ammoReady).stroke(coral, lineWidth: 4).rotationEffect(.degrees(-90)))
                }
                .disabled(!h.canSwitchAmmo)
                .opacity(0.4 + 0.6 * h.ammoReady)
                .accessibilityLabel("Change what you throw: \(h.ammo.label)")
            }
        }
        .frame(maxWidth: .infinity)
    }

    private func pill(_ text: String, primary: Bool = false, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(text).font(.headline)
                .padding(.horizontal, 20).padding(.vertical, 12)
                .foregroundStyle(primary ? sea : cream)
                .background(primary ? coral : sea.opacity(0.8), in: Capsule())
        }
    }
}

/// The ARSCNView the game draws into.
private struct ARCrabContainer: UIViewRepresentable {
    let game: ARCrabGame

    func makeUIView(context: Context) -> ARSCNView {
        let view = ARSCNView(frame: .zero)
        game.attach(to: view)
        return view
    }

    func updateUIView(_ view: ARSCNView, context: Context) {}

    static func dismantleUIView(_ view: ARSCNView, coordinator: ()) {
        view.session.pause()
    }
}

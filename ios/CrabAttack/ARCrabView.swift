import ARKit
import SceneKit
import SwiftUI

/// Opens Crab Attack AR over the beach game when the page's "Play in AR" button posts to `webkit.messageHandlers.ar`.
final class ARLauncher: ObservableObject {
    static let shared = ARLauncher()
    @Published var showing = false
}

private let sea = Color(red: 16 / 255, green: 44 / 255, blue: 56 / 255)
private let cream = Color(red: 1, green: 245 / 255, blue: 217 / 255)
private let coral = Color(red: 1, green: 189 / 255, blue: 132 / 255)

/// Crab Attack AR: the camera view with the game in it, and the on-screen display.
struct ARCrabView: View {
    @StateObject private var game = ARCrabGame()
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        let h = game.hud
        ZStack {
            ARCrabContainer(game: game).ignoresSafeArea()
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
                if !h.title.isEmpty { card(h) }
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
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { game.resume() } else { game.pause() }
        }
        .onDisappear { game.pause() }
    }

    private func topBar(_ h: ARCrabHud) -> some View {
        HStack(spacing: 10) {
            Button { game.pause(); dismiss() } label: {
                Image(systemName: "xmark").font(.headline).frame(width: 44, height: 44)
                    .background(sea.opacity(0.8), in: Circle())
            }
            .foregroundStyle(cream)
            .accessibilityLabel("Back to the beach")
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

    @ViewBuilder private func bottomRow(_ h: ARCrabHud) -> some View {
        HStack(spacing: 16) {
            if h.phase == .ready || h.phase == .cleared || h.phase == .over {
                pill(h.scanOn ? "🔍 Hide scan" : "🔍 Scan") { game.toggleScan() }
            }
            if h.phase == .playing {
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
            if h.phase == .ready { pill("🏰 Move") { game.movePressed() } }
        }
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

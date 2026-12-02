import ARKit
import SwiftUI

/// Crab Attack AR: a separate iPhone app from Crab Attack. Your sandcastle stands on your real floor or table, crabs
/// scuttle round your furniture (found with LiDAR where the iPhone has it), and you flick to throw at them.
@main
struct CrabAttackARApp: App {
    var body: some Scene {
        WindowGroup {
            if ARCrabGame.supported {
                ARRootView()
            } else {
                // The App Store only offers the app to iPhones with ARKit (UIRequiredDeviceCapabilities), so this is
                // mostly the Simulator.
                VStack(spacing: 16) {
                    Text("🦀").font(.system(size: 80))
                    Text("Crab Attack AR needs an iPhone that can run AR.")
                        .font(.title3.bold()).multilineTextAlignment(.center)
                    Text("It won't run in the Simulator.").font(.callout)
                }
                .foregroundStyle(Color(red: 1, green: 245 / 255, blue: 217 / 255))
                .padding(32)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(Color(red: 16 / 255, green: 44 / 255, blue: 56 / 255))
            }
        }
    }
}

/// The landing page, and the game once you play.
struct ARRootView: View {
    private struct Session: Identifiable { let id = UUID(); let mode: ARMode; let towel: ARTowel; let saved: ARSavedGame? }
    @State private var playing: Session?

    var body: some View {
        if let p = playing {
            ARCrabView(mode: p.mode, towel: p.towel, from: p.saved) { playing = nil }
                .id(p.id)
        } else {
            ARHomeView { mode, towel, saved in playing = Session(mode: mode, towel: towel, saved: saved) }
        }
    }
}

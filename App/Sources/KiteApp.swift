import ActivityKit
import KiteShared
import SwiftUI
import UIKit

/**
 * The iPhone shell. Everything on screen is Kite's shared app (the same code as on Android, in
 * android/shared); this only shows it, tells it when Kite comes and goes, and starts the lock
 * screen's next turn, which only Swift may do.
 */
@main
struct KiteApp: App {
    @Environment(\.scenePhase) private var phase

    init() {
        if #available(iOS 16.2, *) {
            LiveTurns.shared.bridge = LiveTurn()
            // A turn card left on the lock screen by a drive that ended with Kite (a crash, or iOS
            // freeing memory): no trip is going yet at launch, so none should be showing.
            for a in Activity<NavActivityAttributes>.activities {
                Task { await a.end(nil, dismissalPolicy: .immediate) }
            }
        }
        // Smart search's "This phone" choice: Apple's on-device model, where the iPhone has it.
        PhoneAi.shared.bridge = PhoneAI()
        // Google reviews in another language, translated on the iPhone (Apple's Translation).
        PhoneTranslate.shared.bridge = PhoneTranslator()
        // Web pages open in Safari's window on top of Kite.
        InAppBrowser.shared.bridge = SafariSheet()
        // Your own Google key for Smart search is kept in the iPhone's Keychain.
        SecretStore.shared.bridge = KeychainSecrets()
        // Offline maps keep downloading with the iPhone locked or in another app.
        BackgroundDownload.shared.keeper = BackgroundDownloads()
        // Kite swiped away for good: a trip under way ends by itself, and the lock screen's next
        // turn goes with it (waited for briefly, as iOS is about to stop the app).
        NotificationCenter.default.addObserver(forName: UIApplication.willTerminateNotification, object: nil, queue: .main) { _ in
            MainViewControllerKt.kiteClosed()
            if #available(iOS 16.2, *) { LiveTurn.endAllAndWait() }
        }
    }

    var body: some Scene {
        WindowGroup {
            SharedApp()
                .ignoresSafeArea()
                .background { TranslatorBehind() }
                .onOpenURL { url in MainViewControllerKt.kiteOpenLink(text: url.absoluteString) }
        }
        .onChange(of: phase) { p in
            switch p {
            case .active: MainViewControllerKt.kiteForeground()
            case .background: MainViewControllerKt.kiteBackground()
            default: break
            }
        }
    }
}

/** Apple's translator for reviews needs a SwiftUI view to live in: an invisible one, where iOS has it. */
private struct TranslatorBehind: View {
    var body: some View {
        #if canImport(Translation)
        if #available(iOS 18.0, *) { TranslatorHost() }
        #endif
    }
}

/** The shared app's screen. */
private struct SharedApp: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController { MainViewControllerKt.MainViewController() }
    func updateUIViewController(_ vc: UIViewController, context: Context) {}
}

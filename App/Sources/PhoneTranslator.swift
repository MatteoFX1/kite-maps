import Foundation
import KiteShared
import NaturalLanguage
import SwiftUI
#if canImport(Translation)
import Translation
#endif

/**
 * Google reviews written in another language, in Kite's language (0.9.0): Apple's Translation,
 * which runs on the iPhone (the reviews never leave it to be translated). The first time a
 * language is needed, iOS itself asks whether to download it. Apple only hands a translator to a
 * SwiftUI view, so a tiny invisible one ([TranslatorHost]) sits behind Kite's screen and does the
 * work for the shared app.
 */
final class PhoneTranslator: NSObject, TranslateBridge {
    func translate(texts: [String], target: String, done: @escaping ([String]) -> Void) {
        #if canImport(Translation)
        if #available(iOS 18.0, *) {
            TranslateQueue.shared.add(texts: texts, target: target, done: done)
            return
        }
        #endif
        done(texts.map { _ in "" })
    }
}

#if canImport(Translation)
@available(iOS 18.0, *)
final class TranslateQueue: ObservableObject {
    static let shared = TranslateQueue()

    /** One batch of texts written in one language. */
    struct Job {
        let source: Locale.Language
        let target: Locale.Language
        let texts: [(Int, String)]
    }

    /** A request from the shared app: its texts are split by the language each is written in. */
    private final class Ask {
        var answers: [String]
        var left: Int
        let done: ([String]) -> Void
        init(count: Int, done: @escaping ([String]) -> Void) {
            answers = Array(repeating: "", count: count)
            left = 0
            self.done = done
        }
    }

    @Published var config: TranslationSession.Configuration?
    private var jobs: [(Job, Ask)] = []
    private var running = false

    func add(texts: [String], target: String, done: @escaping ([String]) -> Void) {
        let ask = Ask(count: texts.count, done: done)
        let to = Locale.Language(identifier: target)
        var bySource: [String: [(Int, String)]] = [:]
        for (i, t) in texts.enumerated() {
            let r = NLLanguageRecognizer()
            r.processString(t)
            // Too short or unclear to tell, or already in Kite's language: stays as written.
            guard let lang = r.dominantLanguage, lang != .undetermined,
                  (r.languageHypotheses(withMaximum: 1)[lang] ?? 0) >= 0.6 else { continue }
            let code = lang.rawValue
            if Locale.Language(identifier: code).languageCode == to.languageCode { continue }
            bySource[code, default: []].append((i, t))
        }
        if bySource.isEmpty {
            DispatchQueue.main.async { done(ask.answers) }
            return
        }
        ask.left = bySource.count
        for (code, items) in bySource {
            jobs.append((Job(source: Locale.Language(identifier: code), target: to, texts: items), ask))
        }
        next()
    }

    private func next() {
        guard !running, let job = jobs.first?.0 else { return }
        running = true
        let c = TranslationSession.Configuration(source: job.source, target: job.target)
        if config?.source == c.source && config?.target == c.target {
            config?.invalidate()
        } else {
            config = c
        }
    }

    /** Called by [TranslatorHost] with Apple's translator for the first job's languages. */
    @MainActor
    func run(_ session: TranslationSession) async {
        guard let first = jobs.first else { running = false; return }
        jobs.removeFirst()
        let (job, ask) = first
        let requests = job.texts.map { TranslationSession.Request(sourceText: $0.1, clientIdentifier: String($0.0)) }
        do {
            let responses = try await session.translations(from: requests)
            for r in responses {
                if let id = r.clientIdentifier, let i = Int(id), i < ask.answers.count { ask.answers[i] = r.targetText }
            }
        } catch {
            // Not downloaded (and the download was turned down), or a pair Apple can't do: as written.
            NSLog("KiteTrace: phone translation %@ to %@ failed: %@", job.source.minimalIdentifier, job.target.minimalIdentifier, String(describing: error))
        }
        ask.left -= 1
        if ask.left == 0 { ask.done(ask.answers) }
        running = false
        next()
    }
}

/** The invisible view that holds Apple's translator; it sits behind Kite's screen. */
@available(iOS 18.0, *)
struct TranslatorHost: View {
    @ObservedObject private var queue = TranslateQueue.shared

    var body: some View {
        Color.clear
            .frame(width: 1, height: 1)
            .allowsHitTesting(false)
            .accessibilityHidden(true)
            .translationTask(queue.config) { session in
                await queue.run(session)
            }
    }
}
#endif

import Foundation
import KiteShared
#if canImport(FoundationModels)
import FoundationModels
#endif

/**
 * The iPhone's own AI (Apple Intelligence's on-device model) for Smart search's "This phone"
 * choice. The shared app writes the question and reads the answer; this only passes them to
 * Apple's model. Nothing leaves the phone. On iPhones without it, `available` is false and the
 * shared app falls back to simple word matching.
 */
final class PhoneAI: NSObject, PhoneAiBridge {
    func available() -> Bool {
        #if canImport(FoundationModels)
        if #available(iOS 26.0, *) {
            if case .available = SystemLanguageModel.default.availability { return true }
        }
        #endif
        return false
    }

    func ask(instructions: String, prompt: String, done: @escaping (String?) -> Void) {
        #if canImport(FoundationModels)
        if #available(iOS 26.0, *) {
            Task {
                var answer: String? = nil
                do {
                    let session = LanguageModelSession(instructions: instructions)
                    answer = try await session.respond(to: prompt).content
                } catch {
                    answer = nil
                }
                let result = answer
                await MainActor.run { done(result) }
            }
            return
        }
        #endif
        done(nil)
    }
}

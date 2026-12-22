import BackgroundTasks
import Foundation
import KiteShared
import UIKit

/**
 * Lets an offline map keep downloading with the iPhone locked or another app open. On iOS 26 and
 * later it is a "continued task": iOS shows its progress itself (on the lock screen and in the
 * Dynamic Island) and keeps Kite running until it is done or you stop it there. On older iOS it
 * only buys the short time iOS gives any app after you leave it; the rest carries on next time.
 */
final class BackgroundDownloads: NSObject, DownloadKeeper {
    static let prefix = "app.kitemaps.ios.download"
    private var percent: Int32 = 0
    private var detail = ""
    private var active = false
    private var task: AnyObject?
    private var submitted = false
    private var shortTask: UIBackgroundTaskIdentifier = .invalid

    /**
     * Set just before asking iOS for a continued task and cleared just after. Still set at the next
     * launch means that ask brought Kite down last time: from then on only the short extra time is
     * used, so a download that's waiting can never stop Kite from opening.
     */
    private static let askingKey = "kite.bgContinuedAsking"
    private static let offKey = "kite.bgContinuedOff"
    /** Stopped from the lock screen this launch: not asked again until Kite is opened afresh. */
    private var declined = false

    override init() {
        super.init()
        let d = UserDefaults.standard
        if d.bool(forKey: Self.askingKey) {
            d.set(true, forKey: Self.offKey)
            d.set(false, forKey: Self.askingKey)
        }
        NotificationCenter.default.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { [weak self] _ in
            self?.leaving()
        }
        NotificationCenter.default.addObserver(forName: UIApplication.willEnterForegroundNotification, object: nil, queue: .main) { [weak self] _ in
            self?.endShort()
        }
    }

    func update(active: Bool, percent: Int32, title: String, detail: String) {
        DispatchQueue.main.async {
            self.active = active
            self.percent = percent
            self.detail = detail
            if !active {
                // Says it's done (not the last percent) in the moment iOS shows it finishing.
                if #available(iOS 26.0, *), let t = self.task as? BGContinuedProcessingTask { t.updateTitle(title, subtitle: detail) }
                self.finish(success: true)
                self.endShort()
                return
            }
            if #available(iOS 26.0, *) {
                if let t = self.task as? BGContinuedProcessingTask {
                    t.progress.completedUnitCount = Int64(percent)
                    t.updateTitle(title, subtitle: detail)
                } else if !self.submitted, !self.declined, UIApplication.shared.applicationState == .active {
                    self.ask(title: title, detail: detail)
                }
            }
        }
    }

    /**
     * Asks iOS for a continued task, which it starts straight away (it must be asked while Kite is
     * on screen). Each ask has its own name with its own handler, registered just before: iOS
     * refuses a handler for the wildcard name and stops the app when a task has no handler.
     */
    @available(iOS 26.0, *)
    private func ask(title: String, detail: String) {
        let d = UserDefaults.standard
        if d.bool(forKey: Self.offKey) { return }
        let id = Self.prefix + "." + UUID().uuidString
        d.set(true, forKey: Self.askingKey)
        d.synchronize()
        defer { d.set(false, forKey: Self.askingKey) }
        let ok = BGTaskScheduler.shared.register(forTaskWithIdentifier: id, using: .main) { [weak self] t in
            guard let self, let t = t as? BGContinuedProcessingTask else { t.setTaskCompleted(success: false); return }
            self.task = t
            t.progress.totalUnitCount = 100
            t.progress.completedUnitCount = Int64(self.percent)
            t.expirationHandler = { [weak self, weak t] in
                // Stopped from the lock screen, or iOS needed the room: it picks up next time Kite opens.
                // iOS stops an app whose expired task is never marked done.
                t?.setTaskCompleted(success: false)
                self?.task = nil
                self?.submitted = false
                self?.declined = true
            }
            if !self.active { self.finish(success: true) }
        }
        guard ok else { return }
        let request = BGContinuedProcessingTaskRequest(identifier: id, title: title, subtitle: detail)
        request.strategy = .fail
        submitted = (try? BGTaskScheduler.shared.submit(request)) != nil
    }

    private func finish(success: Bool) {
        if #available(iOS 26.0, *), let t = task as? BGContinuedProcessingTask {
            t.progress.completedUnitCount = 100
            t.setTaskCompleted(success: success)
        }
        task = nil
        submitted = false
    }

    /** Older iOS, or the continued task wasn't allowed: the short extra time every app gets. */
    private func leaving() {
        guard active, task == nil, shortTask == .invalid else { return }
        shortTask = UIApplication.shared.beginBackgroundTask(withName: "Offline map") { [weak self] in self?.endShort() }
    }

    private func endShort() {
        guard shortTask != .invalid else { return }
        UIApplication.shared.endBackgroundTask(shortTask)
        shortTask = .invalid
    }
}

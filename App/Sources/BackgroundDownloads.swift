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

    override init() {
        super.init()
        if #available(iOS 26.0, *) {
            BGTaskScheduler.shared.register(forTaskWithIdentifier: Self.prefix + ".*", using: .main) { [weak self] t in
                guard let self, let t = t as? BGContinuedProcessingTask else { t.setTaskCompleted(success: false); return }
                self.task = t
                t.progress.totalUnitCount = 100
                t.progress.completedUnitCount = Int64(self.percent)
                t.expirationHandler = { [weak self] in
                    // Stopped from the lock screen, or iOS needed the room: it picks up next time Kite opens.
                    self?.task = nil
                    self?.submitted = false
                }
                if !self.active { self.finish(success: true) }
            }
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
            if !active { self.finish(success: true); self.endShort(); return }
            if #available(iOS 26.0, *) {
                if let t = self.task as? BGContinuedProcessingTask {
                    t.progress.completedUnitCount = Int64(percent)
                    t.updateTitle(title, subtitle: detail)
                } else if !self.submitted, UIApplication.shared.applicationState == .active {
                    // Asked while Kite is on screen, as iOS requires: it starts straight away.
                    let request = BGContinuedProcessingTaskRequest(identifier: Self.prefix + "." + UUID().uuidString, title: title, subtitle: detail)
                    request.strategy = .fail
                    self.submitted = (try? BGTaskScheduler.shared.submit(request)) != nil
                }
            }
        }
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

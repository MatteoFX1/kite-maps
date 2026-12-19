import Foundation
import KiteShared
import UIKit

/**
 * Safari's window on top of Kite, for web pages (Google's reviews page, a place's website).
 * Safari's part of iOS is loaded only when a page is opened: linked into Kite, it came with over
 * 400 libraries loaded at every launch, which held up the map's first drawing (0.9.0).
 */
final class SafariSheet: NSObject, InAppBrowserBridge {
    func show(url: String, from: UIViewController) -> Bool {
        guard let u = URL(string: url),
              dlopen("/System/Library/Frameworks/SafariServices.framework/SafariServices", RTLD_NOW) != nil,
              let cls: AnyClass = NSClassFromString("SFSafariViewController"),
              let send = dlsym(UnsafeMutableRawPointer(bitPattern: -2), "objc_msgSend") else { return false }
        // [[SFSafariViewController alloc] initWithURL:u], without linking Safari's framework.
        typealias Alloc = @convention(c) (AnyClass, Selector) -> UnsafeMutableRawPointer?
        typealias Make = @convention(c) (UnsafeMutableRawPointer, Selector, NSURL) -> UnsafeMutableRawPointer?
        guard let blank = unsafeBitCast(send, to: Alloc.self)(cls, NSSelectorFromString("alloc")),
              let made = unsafeBitCast(send, to: Make.self)(blank, NSSelectorFromString("initWithURL:"), u as NSURL) else { return false }
        let page = Unmanaged<UIViewController>.fromOpaque(made).takeRetainedValue()
        from.present(page, animated: true)
        return true
    }
}

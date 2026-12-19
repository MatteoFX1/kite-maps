package app.kite

import android.app.Application

/** Starts once per launch: tells the shared app where it lives, then starts it. */
class KiteApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // The map's native bridge (JavaCPP) refuses any allocation once the whole app passes twice the
        // Java heap limit, and the map then quits. That limit counts memory it can't free (the map's own
        // tiles, pictures, the translator's models), so it isn't a real one: Android itself decides
        // when memory runs out. Off, before the map's classes load.
        System.setProperty("org.bytedeco.javacpp.maxPhysicalBytes", "0")
        AndroidHost.app = this
        DriveService.notificationIcon = R.drawable.ic_shortcut_car
        // Reviews in another language, translated on the phone (Firefox's open-source models).
        if (FirefoxTranslate.start(this, BuildConfig.TRANSLATOR)) PhoneTranslate.bridge = FirefoxTranslate
        Kite.start()
    }
}

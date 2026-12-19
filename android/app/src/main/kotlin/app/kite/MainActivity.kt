package app.kite

import android.Manifest
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts

/**
 * The Android shell: everything on screen is the shared app ([KiteScreen]), the same as on the iPhone.
 * This only passes in what only an Android activity can do: permission prompts, the speech window and links.
 */
class MainActivity : ComponentActivity() {
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        LocationService.refreshPermission()
        if (r[Manifest.permission.ACCESS_FINE_LOCATION] == false && r[Manifest.permission.ACCESS_COARSE_LOCATION] == false) LocationService.denied = true
    }
    private val speech = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r -> Dictation.deliver(r.data) }

    private val filePick = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> Phone.deliverFile(uri) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AndroidHost.activity = this
        // Android's per-app language can change while Kite stays in memory: the screen comes back here,
        // so Kite takes the new language for its words and its voice.
        val lang = app.kite.core.I18n.pick(resources.configuration.locales[0]?.language ?: app.kite.core.appLanguage())
        if (lang != app.kite.core.I18n.lang) { app.kite.core.I18n.lang = lang; Speech.languageChanged() }
        Kite.start()
        GpsHardware.asker = { list -> permissions.launch(list) }
        Dictation.launcher = { i -> speech.launch(i) }
        Phone.fileLauncher = { filePick.launch(arrayOf("*/*")) }
        // Only the first time: when the activity is made again (the phone's language changed while Kite was
        // away), the same intent would open the shared link, start the Home shortcut's drive or the demo again.
        if (savedInstanceState == null) handle(intent)
        setContent {
            KiteTheme {
                // The clock and icons at the top follow Kite's own theme, not the phone's, so they stay readable.
                val dark = LocalDark.current
                androidx.compose.runtime.SideEffect {
                    androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = !dark
                        isAppearanceLightNavigationBars = !dark
                    }
                }
                KiteScreen()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        AndroidHost.activity = this
        Kite.foreground()
    }

    override fun onStop() {
        super.onStop()
        Kite.background()
    }

    override fun onDestroy() {
        if (AndroidHost.activity === this) {
            GpsHardware.asker = null
            Dictation.launcher = null
            Phone.fileLauncher = null
        }
        super.onDestroy()
    }

    /** Links shared from other apps, map links opened in Kite, and the Home, Work and Car shortcuts. */
    private fun handle(i: Intent?) {
        i ?: return
        val model = Kite.model
        when (i.action) {
            Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)?.let { model.openLink(it) }
            Intent.ACTION_VIEW -> i.dataString?.let { model.openLink(it) }
            "app.kite.HOME" -> model.perform(LaunchKind.HOME)
            "app.kite.WORK" -> model.perform(LaunchKind.WORK)
            "app.kite.CAR" -> model.perform(LaunchKind.CAR)
        }
        // The screenshot scripts, for the build's emulator only: on a real phone another app could
        // otherwise start Kite in a demo that mutes the voice.
        if (onEmulator) i.getStringExtra("demo")?.let { DemoScript.start(model, it) }
        // The build's emulator only: draws the Android Auto map with no car attached and saves a picture of it.
        if (onEmulator) i.getStringExtra("carcheck")?.let { app.kite.car.CarSelfCheck.run(this, model, it.toIntOrNull() ?: 25) }
    }

    private val onEmulator: Boolean
        get() = android.os.Build.HARDWARE in setOf("ranchu", "goldfish") || android.os.Build.PRODUCT.startsWith("sdk_")
}

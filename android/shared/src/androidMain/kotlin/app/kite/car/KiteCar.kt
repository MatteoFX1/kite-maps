package app.kite.car

import android.app.Presentation
import android.content.Intent
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.validation.HostValidator
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import app.kite.AppModel
import app.kite.Kite
import app.kite.KiteMapEffects
import app.kite.KiteMapView
import app.kite.KiteTheme

/**
 * Kite on a car's screen (Android Auto). The car draws its own turn card, buttons and lists from
 * what Kite tells it ([CarHomeScreen]); the map behind them is Kite's real map, drawn onto the
 * surface the car hands over ([CarMapSurface]). While the car is connected the phone shows a plain
 * card: there is one live map, and it is on the car's screen.
 *
 * Kite isn't in Google Play, so Android Auto lists it only with "Unknown sources" switched on in
 * Android Auto's developer settings.
 */
class KiteCarService : CarAppService() {
    /**
     * Who may show Kite on a car's screen: Android Auto and the car makers' own systems, checked by
     * their signatures (the list that comes with Android's car library). Any other app asking is
     * turned away, so nothing else on the phone can pose as a car to see the map and the trip.
     * A test build on the emulator takes any host, for the desk "car" used to try it.
     */
    override fun createHostValidator(): HostValidator =
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        else HostValidator.Builder(applicationContext).addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample).build()
    override fun onCreateSession(): Session = KiteCarSession()
}

class KiteCarSession : Session() {
    private var surface: CarMapSurface? = null

    override fun onCreateScreen(intent: Intent): Screen {
        Kite.start()
        val model = Kite.model
        val map = CarMapSurface(carContext, model)
        surface = map
        runCatching { carContext.getCarService(AppManager::class.java).setSurfaceCallback(map) }
        Kite.carConnected(true)
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                surface?.release()
                surface = null
                Kite.carConnected(false)
            }
        })
        return CarHomeScreen(carContext, model)
    }
}

/** What a Compose screen needs around it when it isn't in an Activity. */
private class SurfaceOwner : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
    override val viewModelStore = ViewModelStore()

    fun start(view: ComposeView) {
        saved.performRestore(null)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        view.setViewTreeLifecycleOwner(this)
        view.setViewTreeSavedStateRegistryOwner(this)
        view.setViewTreeViewModelStoreOwner(this)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    fun stop() {
        if (registry.currentState == Lifecycle.State.DESTROYED) return
        registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        viewModelStore.clear()
    }
}

/**
 * Kite's map on the surface the car gives: the surface becomes a small private display, and the
 * same map the phone shows (same style, route line, cameras, car arrow and driving camera) is put
 * on it. Used by Android Auto, and by nothing else.
 */
class CarMapSurface(private val context: android.content.Context, private val model: AppModel) : SurfaceCallback {
    private var display: VirtualDisplay? = null
    private var window: Presentation? = null
    private var owner: SurfaceOwner? = null
    private var size = Triple(0, 0, 160)

    override fun onSurfaceAvailable(container: SurfaceContainer) {
        val s = container.surface ?: return
        show(s, container.width, container.height, container.dpi)
    }

    /** Puts the map on [s]. Also what the on-phone check of this code calls, with a surface of its own. */
    fun show(s: android.view.Surface, width: Int, height: Int, dpi: Int) {
        release()
        if (width <= 0 || height <= 0) return
        size = Triple(width, height, dpi.coerceAtLeast(80))
        runCatching {
            val dm = context.getSystemService(DisplayManager::class.java)
            val vd = dm.createVirtualDisplay("Kite car map", width, height, size.third, s,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION or DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY)
            display = vd
            val p = Presentation(context, vd.display)
            val view = ComposeView(p.context)
            val o = SurfaceOwner()
            owner = o
            o.start(view)
            view.setContent { KiteTheme { CarMap(model) } }
            p.setContentView(view)
            p.show()
            window = p
        }.onFailure { release() }
    }

    /** The part of the screen the car's own cards leave clear: the driving camera keeps the car arrow inside it. */
    override fun onVisibleAreaChanged(visibleArea: Rect) {
        val (w, h, dpi) = size
        if (w == 0 || visibleArea.isEmpty) return
        val d = dpi / 160f
        model.glide.carInsets = floatArrayOf(visibleArea.left / d, visibleArea.top / d, (w - visibleArea.right) / d, (h - visibleArea.bottom) / d)
    }

    override fun onStableAreaChanged(stableArea: Rect) {}

    override fun onSurfaceDestroyed(container: SurfaceContainer) = release()

    fun release() {
        runCatching { window?.dismiss() }
        window = null
        runCatching { owner?.stop() }
        owner = null
        runCatching { display?.release() }
        display = null
    }
}

@Composable
private fun CarMap(model: AppModel) {
    val kiteMap = remember { Kite.mapFor(model) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        model.mapWidthDp = maxWidth.value
        model.mapHeightDp = maxHeight.value
        model.glide.heightDp = maxHeight.value
        KiteMapEffects(model, kiteMap)
        KiteMapView(model, kiteMap, Modifier.fillMaxSize())
        app.kite.ui.CarScreenPuck(model, maxWidth.value)
    }
}

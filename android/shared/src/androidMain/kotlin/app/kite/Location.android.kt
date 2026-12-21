package app.kite

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.Surface
import androidx.core.content.ContextCompat

actual object GpsHardware {
    private val app get() = AndroidHost.app
    private val lm by lazy { app.getSystemService(Context.LOCATION_SERVICE) as LocationManager }
    private var onFix: ((Fix, Boolean) -> Unit)? = null
    private val listener = LocationListener { loc -> handle(loc) }
    private var watching = false
    /** Set by the Android shell: asks for permissions with the activity's launcher. */
    var asker: ((Array<String>) -> Unit)? = null

    private fun handle(loc: Location) {
        if (!loc.hasAccuracy() && loc.provider != LocationManager.GPS_PROVIDER) return
        onFix?.invoke(fix(loc), loc.provider == LocationManager.GPS_PROVIDER)
    }

    private fun fix(loc: Location) = Fix(
        loc.latitude, loc.longitude, loc.accuracy.toDouble(),
        if (loc.hasSpeed()) loc.speed.toDouble() else -1.0,
        // A bearing the phone itself rates as rough (45° or worse, e.g. between tall buildings) isn't
        // used, like the iPhone app: it can look like driving the wrong way.
        if (loc.hasBearing() && loc.hasSpeed() && loc.speed > 0.5 &&
            (!loc.hasBearingAccuracy() || loc.bearingAccuracyDegrees < 45)) loc.bearing.toDouble() else -1.0,
        loc.altitude, loc.time, takenAt(loc),
    )

    /** When [loc] was taken, by the phone's running timer; from its clock time only if the timer's is missing. */
    private fun takenAt(loc: Location): Long =
        if (loc.elapsedRealtimeNanos > 0) loc.elapsedRealtimeNanos / 1_000_000
        else SystemClock.elapsedRealtime() - (System.currentTimeMillis() - loc.time)

    actual fun access(onChange: () -> Unit): LocationAccess {
        val fine = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!watching) {
            watching = true
            // The Location switch flipped from the quick settings while Kite stays open: notice it straight away.
            val receiver = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) { onChange() }
            }
            ContextCompat.registerReceiver(app, receiver, android.content.IntentFilter(LocationManager.PROVIDERS_CHANGED_ACTION),
                ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        return LocationAccess(fine || coarse, coarse && !fine, !androidx.core.location.LocationManagerCompat.isLocationEnabled(lm))
    }

    actual fun ask() {
        val list = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) list += Manifest.permission.POST_NOTIFICATIONS
        asker?.invoke(list.toTypedArray())
    }

    @SuppressLint("MissingPermission")
    actual fun request(intervalMs: Long, navigating: Boolean, onFix: (Fix, Boolean) -> Unit) {
        this.onFix = onFix
        runCatching { lm.removeUpdates(listener) }
        // Approximate location only: Android's own fused provider too, which answers coarse-only apps where
        // GPS and the network provider can stay silent.
        val coarseOnly = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER) +
            (if (coarseOnly && Build.VERSION.SDK_INT >= 31) listOf(LocationManager.FUSED_PROVIDER) else emptyList())
        for (p in providers) {
            if (runCatching { lm.isProviderEnabled(p) }.getOrDefault(false) || p == LocationManager.GPS_PROVIDER) {
                runCatching { lm.requestLocationUpdates(p, intervalMs, 0f, listener, Looper.getMainLooper()) }
            }
        }
    }

    actual fun removeUpdates() { runCatching { lm.removeUpdates(listener) } }

    @SuppressLint("MissingPermission")
    actual fun lastKnown(): Fix? {
        val best = (listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER) +
            (if (Build.VERSION.SDK_INT >= 31) listOf(LocationManager.FUSED_PROVIDER) else emptyList()))
            .mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }
            .maxByOrNull { it.elapsedRealtimeNanos } ?: return null
        return Fix(best.latitude, best.longitude, best.accuracy.toDouble(), -1.0, -1.0, best.altitude, best.time, takenAt(best))
    }

    private val sensors by lazy { app.getSystemService(Context.SENSOR_SERVICE) as SensorManager }
    private var onHeading: ((Double, Double) -> Unit)? = null
    private var compassOn = false
    private var sensorAccuracy = -1.0
    private val rot = FloatArray(9)
    private val remapped = FloatArray(9)
    private val angles = FloatArray(3)

    private val compassListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            SensorManager.getRotationMatrixFromVector(rot, e.values)
            // The way the top of the screen points, also with the phone turned sideways.
            val rotation = runCatching {
                (app.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY).rotation
            }.getOrDefault(Surface.ROTATION_0)
            val (x, y) = when (rotation) {
                Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
                Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
                Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
                else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
            }
            SensorManager.remapCoordinateSystem(rot, x, y, remapped)
            SensorManager.getOrientation(remapped, angles)
            var deg = Math.toDegrees(angles[0].toDouble())
            // Magnetic north to true north, where Kite knows roughly where you are.
            LocationService.last?.let { f ->
                deg += GeomagneticField(f.lat.toFloat(), f.lng.toFloat(), f.altitude.toFloat(), System.currentTimeMillis()).declination
            }
            // The rotation vector's own estimate of how far off it may be, where the phone gives one.
            val est = if (e.values.size > 4 && e.values[4] > 0) Math.toDegrees(e.values[4].toDouble()) else -1.0
            onHeading?.invoke(deg, if (est > 0) est else sensorAccuracy)
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {
            sensorAccuracy = when (accuracy) {
                SensorManager.SENSOR_STATUS_ACCURACY_HIGH -> 15.0
                SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> 30.0
                SensorManager.SENSOR_STATUS_ACCURACY_LOW -> 45.0
                else -> 90.0
            }
        }
    }

    actual fun compass(on: Boolean, onHeading: (degrees: Double, accuracy: Double) -> Unit) {
        if (on == compassOn) { if (on) this.onHeading = onHeading; return }
        if (on) {
            val sensor = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
                ?: sensors.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR) ?: return
            this.onHeading = onHeading
            compassOn = true
            sensors.registerListener(compassListener, sensor, SensorManager.SENSOR_DELAY_UI)
        } else {
            compassOn = false
            this.onHeading = null
            sensors.unregisterListener(compassListener)
        }
    }

    actual fun openSettings() {
        app.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", app.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

actual object NetworkWatch {
    actual fun start(onChange: (Boolean) -> Unit) {
        val cm = AndroidHost.app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        fun now() = cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        onChange(now())
        val main = android.os.Handler(Looper.getMainLooper())
        // Follows the phone's default network itself. Reading activeNetwork inside onLost could still
        // name the network just lost, so Kite stayed "online" with Wi-Fi and data off (emulator, 2026-12-21).
        // Internet capability only, not "validated": GrapheneOS can turn the connectivity check off.
        var current: Network? = null
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val has = cm.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
                main.post { current = network; onChange(has) }
            }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val has = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                main.post { if (network == current) onChange(has) }
            }
            // Wi-Fi to mobile data can report the old network lost after the new one is up: only the current one counts.
            override fun onLost(network: Network) { main.post { if (network == current || current == null) { current = null; onChange(false) } } }
        })
    }
}

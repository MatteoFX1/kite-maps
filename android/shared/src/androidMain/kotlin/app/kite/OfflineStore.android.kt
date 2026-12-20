package app.kite

import kotlinx.io.files.Path
import org.maplibre.compose.map.MapRuntimeOptions
import org.maplibre.compose.util.ExperimentalMaplibreComposeApi

@OptIn(ExperimentalMaplibreComposeApi::class)
internal actual fun keepMapStore(options: MapRuntimeOptions.Builder, path: String) {
    options.cacheFile = Path(path)
}

/** Android leaves the map store out through the app's backup rules (res/xml/backup_rules.xml). */
internal actual fun leaveOutOfBackup(path: String) {}

internal actual fun fileBytes(path: String): Long? = runCatching { java.io.File(path).takeIf { it.exists() }?.length() }.getOrNull()

internal actual fun freeBytes(): Long? = runCatching { android.os.StatFs(filesDir()).availableBytes }.getOrNull()

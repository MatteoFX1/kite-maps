package app.kite

import kotlinx.io.files.Path
import org.maplibre.compose.map.MapRuntimeOptions
import org.maplibre.compose.util.ExperimentalMaplibreComposeApi

@OptIn(ExperimentalMaplibreComposeApi::class)
internal actual fun keepMapStore(options: MapRuntimeOptions.Builder, path: String) {
    options.cacheFile = Path(path)
}

internal actual fun leaveOutOfBackup(path: String) {
    if (!platform.Foundation.NSFileManager.defaultManager.fileExistsAtPath(path)) return
    platform.Foundation.NSURL.fileURLWithPath(path)
        .setResourceValue(platform.Foundation.NSNumber(bool = true), forKey = platform.Foundation.NSURLIsExcludedFromBackupKey, error = null)
}

@OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
internal actual fun freeBytes(): Long? {
    val key = platform.Foundation.NSURLVolumeAvailableCapacityForImportantUsageKey
    val values = platform.Foundation.NSURL.fileURLWithPath(filesDir()).resourceValuesForKeys(listOf(key), null)
    return (values?.get(key) as? platform.Foundation.NSNumber)?.longLongValue
}

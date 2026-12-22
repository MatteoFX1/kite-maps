package app.kite

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.allocPointerTo
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.io.files.Path
import platform.sqlite3.*
import org.maplibre.compose.map.MapRuntimeOptions
import org.maplibre.compose.util.ExperimentalMaplibreComposeApi

@OptIn(ExperimentalMaplibreComposeApi::class)
internal actual fun keepMapStore(options: MapRuntimeOptions.Builder, path: String, cacheBytes: Long?) {
    options.cacheFile = Path(path)
    if (cacheBytes != null) options.maximumCacheSizeBytes = cacheBytes
}

internal actual fun leaveOutOfBackup(path: String) {
    if (!platform.Foundation.NSFileManager.defaultManager.fileExistsAtPath(path)) return
    platform.Foundation.NSURL.fileURLWithPath(path)
        .setResourceValue(platform.Foundation.NSNumber(bool = true), forKey = platform.Foundation.NSURLIsExcludedFromBackupKey, error = null)
}

@OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
internal actual fun runOnStore(path: String, check: String, sql: List<String>): Boolean = memScoped {
    val dbp = allocPointerTo<cnames.structs.sqlite3>()
    if (sqlite3_open_v2(path, dbp.ptr, SQLITE_OPEN_READWRITE, null) != SQLITE_OK) {
        sqlite3_close(dbp.value); return@memScoped false
    }
    val db = dbp.value
    try {
        fun hasRow(q: String): Int {
            val st = allocPointerTo<cnames.structs.sqlite3_stmt>()
            if (sqlite3_prepare_v2(db, q, -1, st.ptr, null) != SQLITE_OK) return -1
            var n = 0
            while (sqlite3_step(st.value) == SQLITE_ROW) n++
            sqlite3_finalize(st.value)
            return n
        }
        if (hasRow(check) > 0) return@memScoped true
        // MapLibre's tables must be there (an unexpected file is left alone).
        if (hasRow("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name IN ('tiles', 'resources')") < 2) return@memScoped false
        val all = (listOf("BEGIN") + sql + "COMMIT").joinToString(";")
        if (sqlite3_exec(db, all, null, null, null) != SQLITE_OK) {
            sqlite3_exec(db, "ROLLBACK", null, null, null); return@memScoped false
        }
        true
    } finally { sqlite3_close(db) }
}

@OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
internal actual fun fileBytes(path: String): Long? =
    (platform.Foundation.NSFileManager.defaultManager.attributesOfItemAtPath(path, null)?.get(platform.Foundation.NSFileSize) as? platform.Foundation.NSNumber)?.longLongValue

@OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
internal actual fun freeBytes(): Long? {
    val key = platform.Foundation.NSURLVolumeAvailableCapacityForImportantUsageKey
    val values = platform.Foundation.NSURL.fileURLWithPath(filesDir()).resourceValuesForKeys(listOf(key), null)
    return (values?.get(key) as? platform.Foundation.NSNumber)?.longLongValue
}

/** The iPhone side that asks iOS to let a download carry on in the background (Swift: BackgroundDownloads). */
interface DownloadKeeper {
    fun update(active: Boolean, percent: Int, title: String, detail: String)
}

object BackgroundDownload {
    var keeper: DownloadKeeper? = null
}

internal actual fun keepDownloading(active: Boolean, percent: Int, title: String, detail: String) {
    runCatching { BackgroundDownload.keeper?.update(active, percent, title, detail) }
}

@OptIn(ExperimentalForeignApi::class)
internal actual fun queryStore(path: String, sql: String): List<String>? = memScoped {
    val dbp = allocPointerTo<cnames.structs.sqlite3>()
    // Read-write though it only reads: a write cut short by Kite closing leaves a journal that only a
    // read-write connection can roll back, and read-only the query would fail.
    if (sqlite3_open_v2(path, dbp.ptr, SQLITE_OPEN_READWRITE, null) != SQLITE_OK) {
        sqlite3_close(dbp.value); return@memScoped null
    }
    val db = dbp.value
    try {
        sqlite3_busy_timeout(db, 2000)
        val st = allocPointerTo<cnames.structs.sqlite3_stmt>()
        if (sqlite3_prepare_v2(db, sql, -1, st.ptr, null) != SQLITE_OK) return@memScoped null
        val out = ArrayList<String>()
        var rc: Int
        while (true) {
            rc = sqlite3_step(st.value)
            if (rc != SQLITE_ROW) break
            out.add(sqlite3_column_text(st.value, 0)?.reinterpret<kotlinx.cinterop.ByteVar>()?.toKString() ?: "")
        }
        sqlite3_finalize(st.value)
        if (rc == SQLITE_DONE) out else null
    } finally { sqlite3_close(db) }
}

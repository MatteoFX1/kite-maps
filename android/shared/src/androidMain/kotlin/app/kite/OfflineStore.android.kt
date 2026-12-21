package app.kite

import kotlinx.io.files.Path
import org.maplibre.compose.map.MapRuntimeOptions
import org.maplibre.compose.util.ExperimentalMaplibreComposeApi

@OptIn(ExperimentalMaplibreComposeApi::class)
internal actual fun keepMapStore(options: MapRuntimeOptions.Builder, path: String, cacheBytes: Long?) {
    options.cacheFile = Path(path)
    if (cacheBytes != null) options.maximumCacheSizeBytes = cacheBytes
}

/** Android leaves the map store out through the app's backup rules (res/xml/backup_rules.xml). */
internal actual fun leaveOutOfBackup(path: String) {}

internal actual fun fileBytes(path: String): Long? = runCatching { java.io.File(path).takeIf { it.exists() }?.length() }.getOrNull()

internal actual fun runOnStore(path: String, check: String, sql: List<String>): Boolean {
    // NO_LOCALIZED_COLLATORS: Android would otherwise add its own table to MapLibre's file.
    val db = android.database.sqlite.SQLiteDatabase.openDatabase(path, null,
        android.database.sqlite.SQLiteDatabase.OPEN_READWRITE or android.database.sqlite.SQLiteDatabase.NO_LOCALIZED_COLLATORS)
    try {
        db.rawQuery(check, null).use { if (it.moveToFirst()) return true }
        // MapLibre's tables must be there (an unexpected file is left alone).
        db.rawQuery("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name IN ('tiles', 'resources')", null).use { if (it.count < 2) return false }
        db.beginTransaction()
        try { for (s in sql) db.execSQL(s); db.setTransactionSuccessful() } finally { db.endTransaction() }
        return true
    } finally { db.close() }
}

internal actual fun queryStore(path: String, sql: String): List<String>? = runCatching {
    android.database.sqlite.SQLiteDatabase.openDatabase(path, null,
        // Read-write though it only reads: a journal left by a write cut short needs that to roll back.
        android.database.sqlite.SQLiteDatabase.OPEN_READWRITE or android.database.sqlite.SQLiteDatabase.NO_LOCALIZED_COLLATORS).use { db ->
        db.rawQuery(sql, null).use { c -> buildList { while (c.moveToNext()) add(c.getString(0) ?: "") } }
    }
}.getOrNull()

internal actual fun freeBytes(): Long? = runCatching { android.os.StatFs(filesDir()).availableBytes }.getOrNull()

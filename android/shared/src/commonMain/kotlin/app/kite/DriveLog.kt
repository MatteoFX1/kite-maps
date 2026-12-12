package app.kite

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.kite.core.*

/** "My drives": finished trips, newest first, in a small file on the phone. Never sent anywhere. */
object DriveLog {
    private const val keep = 300
    private val file by lazy { filesDir() + "/drives.json" }
    private var loaded = false
    private var list by mutableStateOf<List<Drive>>(emptyList())

    val all: List<Drive>
        get() {
            if (!loaded) {
                loaded = true
                list = runCatching { Json.parse(Disk.read(file)!!.decodeToString()).asMaps()?.mapNotNull { Drive.fromMap(it) } }.getOrNull() ?: emptyList()
            }
            return list
        }

    private fun save(l: List<Drive>) {
        list = l.sortedByDescending { it.startMillis }.take(keep)
        runCatching { Disk.write(file, Json.write(list.map { it.toMap() }).encodeToByteArray()) }
    }

    fun add(d: Drive) { if (AppSettings.driveLog) save(all + d) }
    fun remove(d: Drive) = save(all - d)
    fun clear() = save(emptyList())
    /** Drives from a backup, without doubling any already here. */
    fun merge(more: List<Drive>) { if (more.isNotEmpty()) save((all + more).distinctBy { it.startMillis }) }
}

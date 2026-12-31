package app.kite.core

/**
 * Folders for saved places (0.9.4): ones the person makes, with a name, a colour and a picture.
 * A place can sit in more than one folder, or in none. Folders and which places are in them are
 * kept apart from the saved places themselves, so an older Kite reading a backup still gets
 * every place.
 */
data class SavedFolder(val id: String, val name: String, val color: Int, val icon: String)

object SavedFolders {
    /** The six colours offered, as 0xRRGGBB: amber, sky, red, green, violet, pink. */
    val colors = listOf(0xF59E0B, 0x0EA5E9, 0xEF4444, 0x22C55E, 0x8B5CF6, 0xEC4899)
    /** The pictures offered, by name (the screens draw them). */
    val icons = listOf("sun", "food", "drink", "tree", "bed", "fuel", "star", "heart", "car", "folder")

    const val MAX_NAME = 30

    fun cleanName(s: String): String = cut(s.trim().replace(Regex("\\s+"), " "))

    /** [s] cut to [MAX_NAME], never through the middle of an emoji (half of one shows as a box, and as "?" after a backup). */
    fun cut(s: String, max: Int = MAX_NAME): String {
        if (s.length <= max) return s
        var n = max
        if (s[n - 1].isHighSurrogate()) n--
        var out = s.substring(0, n)
        // A joined emoji (family, flag, skin tone) left with a dangling joiner or modifier start: drop the joiner.
        while (out.isNotEmpty() && (out.last() == '\u200D' || out.last() == '\uFE0F')) out = out.dropLast(1)
        // A flag is two letters of its own ("🇬" + "🇧"): half of one is dropped too.
        var flags = 0
        var i = out.length
        while (i >= 2 && out[i - 2] == '\uD83C' && out[i - 1] in '\uDDE6'..'\uDDFF') { flags++; i -= 2 }
        if (flags % 2 == 1) out = out.dropLast(2)
        return out
    }

    fun decode(text: String?): List<SavedFolder> {
        val list = (text?.let { Json.parse(it) } as? List<*>) ?: return emptyList()
        val out = mutableListOf<SavedFolder>()
        for (e in list) {
            val m = e as? Map<*, *> ?: continue
            val id = m["id"] as? String ?: continue
            val name = cleanName(m["name"] as? String ?: "")
            if (id.isEmpty() || name.isEmpty() || out.any { it.id == id }) continue
            val color = ((m["color"] as? Number)?.toInt() ?: 0).coerceIn(0, colors.size - 1)
            val icon = (m["icon"] as? String)?.takeIf { it in icons } ?: "folder"
            out += SavedFolder(id, name, color, icon)
        }
        return out
    }

    fun encode(list: List<SavedFolder>): String =
        Json.write(list.map { mapOf("id" to it.id, "name" to it.name, "color" to it.color, "icon" to it.icon) })

    /** Which folders each saved place is in: place id to folder ids. */
    fun decodeMembers(text: String?): Map<String, List<String>> {
        val m = (text?.let { Json.parse(it) } as? Map<*, *>) ?: return emptyMap()
        val out = linkedMapOf<String, List<String>>()
        for ((k, v) in m) {
            val ids = (v as? List<*>)?.filterIsInstance<String>()?.distinct() ?: continue
            if (k is String && ids.isNotEmpty()) out[k] = ids
        }
        return out
    }

    fun encodeMembers(m: Map<String, List<String>>): String = Json.write(m.filterValues { it.isNotEmpty() })

    /** A fresh id that none of [existing] has. */
    fun newId(existing: List<SavedFolder>, seed: Long): String {
        var n = seed
        while (true) {
            val id = "f" + n.toString(36)
            if (existing.none { it.id == id }) return id
            n++
        }
    }

    /** Only links to folders that exist and places that are saved. */
    fun tidy(members: Map<String, List<String>>, folders: List<SavedFolder>, saved: List<Place>): Map<String, List<String>> {
        val fids = folders.map { it.id }.toSet()
        val pids = saved.map { it.id }.toSet()
        return members.filterKeys { it in pids }.mapValues { (_, v) -> v.filter { it in fids }.distinct() }.filterValues { it.isNotEmpty() }
    }

    /**
     * After a backup is put back: the folders of both, theirs first, a folder of mine with the same
     * name as one of theirs taken as that one. A place of mine that the backup also has (by
     * [Place.matchesNearby]) keeps its folders on the backup's copy.
     */
    fun merge(
        mineFolders: List<SavedFolder>, mineMembers: Map<String, List<String>>, minePlaces: List<Place>,
        theirFolders: List<SavedFolder>, theirMembers: Map<String, List<String>>, saved: List<Place>,
    ): Pair<List<SavedFolder>, Map<String, List<String>>> {
        val folders = theirFolders.toMutableList()
        val sameAs = mutableMapOf<String, String>()
        for (f in mineFolders) {
            // Same id = the same folder, even if one side renamed it since; else the same name.
            val match = folders.firstOrNull { it.id == f.id }
                ?: folders.firstOrNull { it.name.equals(f.name, ignoreCase = true) }
            if (match != null) sameAs[f.id] = match.id
            else {
                folders += f; sameAs[f.id] = f.id
            }
        }
        val members = theirMembers.mapValues { it.value.toMutableList() }.toMutableMap()
        for ((pid, fids) in mineMembers) {
            val mine = minePlaces.firstOrNull { it.id == pid } ?: continue
            val now = saved.firstOrNull { it.id == pid } ?: saved.firstOrNull { it.matchesNearby(mine) } ?: continue
            val list = members.getOrPut(now.id) { mutableListOf() }
            for (f in fids) sameAs[f]?.let { if (it !in list) list += it }
        }
        return folders to tidy(members, folders, saved)
    }

    /** A place's picture from its kind, for a saved row: "food", "drink", "bed", "fuel", "tree", "shop", "car" or null. */
    fun kindIcon(category: String?): String? {
        val c = category?.lowercase() ?: return null
        return when {
            "parking" in c || "car park" in c || "park and ride" in c || "park & ride" in c -> "car"
            "theme park" in c || "business park" in c || "retail park" in c || "charging" in c -> null
            "beer garden" in c -> "drink"
            "garden centre" in c || "garden center" in c -> "shop"
            listOf("cafe", "café", "coffee", "restaurant", "food", "takeaway", "bakery", "tea room", "tearoom", "pizza", "burger", "brasserie", "diner", "bistro").any { it in c } -> "food"
            listOf("pub", "bar", "inn", "brewery", "tavern").any { Regex("\\b$it\\b").containsMatchIn(c) } -> "drink"
            listOf("hotel", "hostel", "motel", "guest", "b&b", "lodging", "campsite", "camping").any { it in c } -> "bed"
            listOf("petrol", "fuel", "gas station").any { it in c } -> "fuel"
            listOf("park", "garden", "beach", "nature", "forest", "trail", "viewpoint").any { it in c } -> "tree"
            listOf("shop", "store", "supermarket", "market", "mall", "retail").any { it in c } -> "shop"
            else -> null
        }
    }
}

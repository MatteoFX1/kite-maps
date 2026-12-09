package app.kite

import app.kite.map.*

/**
 * Paints OpenFreeMap Liberty in Kite's colors: a flat, minimal map with fat streets, by night and
 * by day. While driving, [drive] strips the map down to roads and names. The same as the iPhone app.
 */
object MapStyler {
    class Palette(
        val land: Int, val water: Int, val park: Int, val pitch: Int, val landuse: Int, val landuseOpacity: Float,
        val building: Int, val buildingOutline: Int, val building3d: Int,
        val minor: Int, val secondary: Int, val major: Int, val motorway: Int, val service: Int, val path: Int,
        val casing: Int, val motorwayCasing: Int, val majorCasing: Int, val rail: Int, val airport: Int, val runway: Int,
        val label: Int?, val halo: Int?, val roadLabel: Int, val roadHalo: Int, val border: Int,
    )

    private fun c(hex: Long) = (0xFF000000 or hex).toInt()

    // Night: one flat, quiet dark ground with fat streets on it, so the map reads as a few bold
    // shapes. Side streets slate, B roads a step lighter, A roads green and motorways blue like
    // British signs. No dark edges: roads sit straight on the ground. The teal route still wins.
    val dark = Palette(
        land = c(0x1A1F2E), water = c(0x1E3A5F), park = c(0x223E33), pitch = c(0x284A3C), landuse = c(0x1A1F2E), landuseOpacity = 1f,
        building = c(0x20273A), buildingOutline = c(0x20273A), building3d = c(0x2A334B),
        minor = c(0x3A4560), secondary = c(0x4A5672), major = c(0x457A5E), motorway = c(0x3F6FC4), service = c(0x262E42), path = c(0x222A3C),
        casing = c(0x1A1F2E), motorwayCasing = c(0x1A1F2E), majorCasing = c(0x1A1F2E), rail = c(0x2A3246), airport = c(0x1A1F2E), runway = c(0x3A4560),
        label = c(0x8A93A8), halo = c(0x1A1F2E), roadLabel = c(0xFFFFFF), roadHalo = c(0x1A1F2E), border = c(0x6B778A),
    )

    // Day: the same look on a cool pale ground. Fat white streets, A roads soft green and motorways
    // soft blue, each with an edge of its own colour.
    val light = Palette(
        land = c(0xEEF0F4), water = c(0xA7D3F5), park = c(0xC5E6C6), pitch = c(0xB4DDB8), landuse = c(0xEEF0F4), landuseOpacity = 1f,
        building = c(0xE3E6EC), buildingOutline = c(0xE3E6EC), building3d = c(0xD9DEE7),
        minor = c(0xFFFFFF), secondary = c(0xFFFFFF), major = c(0xA9DDBF), motorway = c(0x9DBDF2), service = c(0xF8F9FB), path = c(0xE3E6EC),
        casing = c(0xD5D9E1), motorwayCasing = c(0x7FA4E6), majorCasing = c(0x7CC39C), rail = c(0xC9CED8), airport = c(0xE6E8EC), runway = c(0xD0D4DA),
        label = c(0x7A8496), halo = c(0xFFFFFF), roadLabel = c(0x1F2635), roadHalo = c(0xFFFFFF), border = c(0x9AA0A6),
    )

    private fun isRoad(id: String) = id.startsWith("road_") || id.startsWith("bridge_") || id.startsWith("tunnel_")

    /** How much fatter each kind of road is drawn when zoomed in to street level. */
    private fun fatter(id: String) = when {
        id.contains("motorway") -> 1.7
        id.contains("trunk_primary") -> 2.1
        id.contains("secondary_tertiary") -> 2.6
        id.contains("service_track") -> 1.2
        id.contains("path_pedestrian") || id.contains("rail") -> 1.0
        else -> 3.3
    }

    private val savedWidths = mutableMapOf<String, Any?>()

    /**
     * A road's width from the base map, made [k] times fatter at street level. The extra eases in
     * between zoom 13 and 16, so a whole town seen from above keeps its normal thin roads. [add] is
     * a little extra for an edge layer, so the edge still shows round a fatter road.
     */
    internal fun fatWidth(orig: Any?, k: Double, add: Double): Any? {
        if (orig is Number) return orig.toDouble() * k + add
        val e = orig as? List<*> ?: return orig
        if (e.size < 7 || e[0] != "interpolate" || (e[2] as? List<*>)?.firstOrNull() != "zoom") return orig
        val kind = e[1] as? List<*> ?: return orig
        val base = if (kind.firstOrNull() == "exponential") (kind.getOrNull(1) as? Number)?.toDouble() ?: 1.0 else 1.0
        val zs = ArrayList<Double>(); val vs = ArrayList<Double>()
        var i = 3
        while (i + 1 < e.size) {
            zs.add((e[i] as? Number)?.toDouble() ?: return orig); vs.add((e[i + 1] as? Number)?.toDouble() ?: return orig); i += 2
        }
        fun at(z: Double): Double {
            if (z <= zs.first()) return vs.first()
            if (z >= zs.last()) return vs.last()
            val j = zs.indexOfLast { it <= z }
            val span = zs[j + 1] - zs[j]
            val t = if (base == 1.0) (z - zs[j]) / span else (Math_pow(base, z - zs[j]) - 1) / (Math_pow(base, span) - 1)
            return vs[j] + (vs[j + 1] - vs[j]) * t
        }
        val all = (zs + listOf(13.0, 14.0, 15.0, 16.0).filter { it > zs.first() && it < zs.last() }).distinct().sorted()
        val out = ArrayList<Any?>(listOf(e[0], e[1], e[2]))
        for (z in all) {
            val v = at(z)
            val f = 1 + (k - 1) * ((z - 13) / 3).coerceIn(0.0, 1.0)
            out.add(z); out.add(if (v > 0) v * f + add else v)
        }
        return out
    }

    private fun Math_pow(a: Double, b: Double) = kotlin.math.exp(b * kotlin.math.ln(a))

    fun apply(style: Style, isDark: Boolean) {
        val p = if (isDark) dark else light
        // A soft, even light on the low 3D buildings.
        style.setLight(mapOf("anchor" to "viewport", "color" to "#ffffff", "intensity" to 0.25, "position" to listOf(1.3, 210, 40)))
        for (layer in style.layers) {
            val id = layer.id
            if (id.startsWith("vela") || id.startsWith("hr-heat")) continue
            if (id == "natural_earth" || id == "road_area_pattern") { layer.setProperties(visibility(Property.NONE)); continue }
            when {
                layer.isBackground -> layer.setProperties(backgroundColor(p.land))
                layer.isFill -> when (id) {
                    "water" -> layer.setProperties(fillColor(p.water))
                    "park" -> layer.setProperties(fillColor(p.park), fillOutlineColor(p.park), fillOpacity(1f))
                    "landcover_grass", "landcover_wood", "landcover_wetland" -> {
                        runCatching { layer.setProperties(PropertyValue<String?>("fill-pattern", null)) }
                        layer.setProperties(fillColor(p.park), fillOutlineColor(p.park), fillOpacity(0.9f))
                    }
                    "landuse_pitch", "landuse_track" -> layer.setProperties(fillColor(p.pitch))
                    "building" -> layer.setProperties(fillColor(p.building), fillOutlineColor(p.buildingOutline))
                    "aeroway_fill" -> layer.setProperties(fillColor(p.airport))
                    else -> if (id.startsWith("landuse") || id.startsWith("landcover")) layer.setProperties(fillColor(p.landuse), fillOpacity(p.landuseOpacity))
                }
                // Buildings: soft low blocks a shade off the ground, a third of their real height and
                // never taller than a couple of floors, so they give depth without hiding the road.
                layer.isFillExtrusion -> if (id == "building-3d") layer.setProperties(fillExtrusionColor(p.building3d),
                    PropertyValue<Any?>("fill-extrusion-height", Expression.raw("""["*",0.3,["min",["coalesce",["get","render_height"],6],36]]""").json),
                    PropertyValue<Any?>("fill-extrusion-base", 0), PropertyValue<Any?>("fill-extrusion-opacity", 0.92))
                layer.isLine -> {
                    when {
                        id.startsWith("waterway") -> layer.setProperties(lineColor(p.water))
                        id == "park_outline" || id.startsWith("landcover") || id.startsWith("park") -> layer.setProperties(visibility(Property.NONE))
                        id.startsWith("aeroway") -> layer.setProperties(lineColor(p.runway))
                        id.startsWith("boundary") -> layer.setProperties(lineColor(p.border))
                        id.contains("rail") -> layer.setProperties(lineColor(p.rail))
                        !isRoad(id) -> {}
                        id.contains("casing") -> layer.setProperties(lineColor(when {
                            id.contains("motorway") -> p.motorwayCasing
                            id.contains("trunk_primary") -> p.majorCasing
                            else -> p.casing
                        }))
                        id.contains("motorway") -> layer.setProperties(lineColor(p.motorway))
                        id.contains("trunk_primary") -> layer.setProperties(lineColor(p.major))
                        id.contains("secondary_tertiary") -> layer.setProperties(lineColor(p.secondary))
                        id.contains("service_track") -> layer.setProperties(lineColor(p.service))
                        id.contains("path_pedestrian") -> layer.setProperties(lineColor(p.path))
                        else -> layer.setProperties(lineColor(p.minor))
                    }
                    // Fat streets with round ends; the smallest service roads only show right up close.
                    if (isRoad(id) && !id.contains("rail") && !id.endsWith("_hatching")) {
                        if (!savedWidths.containsKey(id)) savedWidths[id] = layer.property("line-width").value
                        val casing = id.contains("casing")
                        layer.setProperties(PropertyValue<Any?>("line-width", fatWidth(savedWidths[id], fatter(id), if (casing && !isDark) 1.0 else 0.0)),
                            lineCap("round"), lineJoin("round"))
                        if (id.contains("service_track")) layer.minZoom = 16.5f
                    }
                }
                layer.isSymbol -> {
                    if (id.startsWith("highway-name")) {
                        layer.setProperties(textColor(p.roadLabel), textHaloColor(p.roadHalo), textHaloWidth(2.2f), textFont(arrayOf("Noto Sans Bold")))
                    } else if (p.label != null && p.halo != null) {
                        layer.setProperties(textColor(p.label), textHaloColor(p.halo), textHaloWidth(1.2f))
                        // Town and area names: quiet spaced capitals.
                        if (id.startsWith("label_")) layer.setProperties(textTransform(Property.TEXT_TRANSFORM_UPPERCASE), textLetterSpacing(0.18f))
                    }
                }
            }
        }
    }

    private fun clutter(id: String) =
        id.startsWith("poi_") || id == "building" || id.contains("path_pedestrian") ||
            id == "highway-name-path" || id.startsWith("road_one_way_arrow") || id.endsWith("_hatching") ||
            id in setOf("landuse_pitch", "landuse_track", "landuse_cemetery", "landuse_hospital", "landuse_school",
                "aeroway_fill", "aeroway_runway", "aeroway_taxiway", "airport")

    private val savedLabelSizes = mutableMapOf<String, PropertyValue<*>>()
    private val savedShieldSpacing = mutableMapOf<String, PropertyValue<*>>()
    private val savedShieldPadding = mutableMapOf<String, PropertyValue<*>>()
    private val savedNameSpacing = mutableMapOf<String, PropertyValue<*>>()

    /** Forget saved values after a new style loads. */
    fun reset() { savedLabelSizes.clear(); savedShieldSpacing.clear(); savedShieldPadding.clear(); savedNameSpacing.clear(); savedWidths.clear() }

    /** Strips the map to roads, water, parks and big road names while navigating, and puts it back after. */
    fun drive(style: Style, on: Boolean) {
        for (layer in style.layers) {
            val id = layer.id
            if (id.startsWith("vela") || id.startsWith("hr-heat")) continue
            if (clutter(id)) { layer.setProperties(visibility(if (on) Property.NONE else Property.VISIBLE)); continue }
            if (layer.isSymbol && id.contains("shield")) {
                if (savedShieldSpacing[id] == null) {
                    savedShieldSpacing[id] = layer.symbolSpacing
                    savedShieldPadding[id] = layer.iconPadding
                }
                if (on) layer.setProperties(symbolSpacing(900f), iconPadding(30f))
                else { restore(layer, savedShieldSpacing[id]!!); restore(layer, savedShieldPadding[id]!!) }
                continue
            }
            if (layer.isSymbol && (id == "highway-name-major" || id == "highway-name-minor")) {
                if (savedLabelSizes[id] == null) savedLabelSizes[id] = layer.textSize
                if (savedNameSpacing[id] == null) savedNameSpacing[id] = layer.symbolSpacing
                // Big bold names while driving, each written less often along its road.
                if (on) layer.setProperties(textSize(if (id == "highway-name-major") 20f else 18f), symbolSpacing(420f))
                else { restore(layer, savedLabelSizes[id]!!); restore(layer, savedNameSpacing[id]!!) }
            }
        }
    }

    /** Puts back a value saved from the style (null: the style had none, so back to the default). */
    private fun restore(layer: Layer, v: PropertyValue<*>) { layer.setProperties(v) }
}

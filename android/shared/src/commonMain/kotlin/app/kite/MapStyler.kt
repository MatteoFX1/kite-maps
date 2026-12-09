package app.kite

import app.kite.map.*

/**
 * Paints OpenFreeMap Liberty in Kite's colors: a calm Waze-like night palette and the classic day
 * look. While driving, [drive] strips the map down to roads and names. The same as the iPhone app.
 */
object MapStyler {
    class Palette(
        val land: Int, val water: Int, val park: Int, val pitch: Int, val landuse: Int, val landuseOpacity: Float,
        val building: Int, val buildingOutline: Int,
        val minor: Int, val secondary: Int, val major: Int, val motorway: Int, val service: Int, val path: Int,
        val casing: Int, val motorwayCasing: Int, val rail: Int, val airport: Int, val runway: Int,
        val label: Int?, val halo: Int?, val roadLabel: Int, val roadHalo: Int, val border: Int,
    )

    private fun c(hex: Long) = (0xFF000000 or hex).toInt()

    // Night ("Midnight"): deep blue-slate land, so water, parks and roads each read as their own
    // thing and the map never looks like an empty black screen. Roads in three clear steps: side
    // streets, B roads a lighter grey, then A roads green and motorways blue like British signs.
    // A darker edge under every road gives the map depth. The teal route still wins.
    val dark = Palette(
        land = c(0x161E2C), water = c(0x0F3B63), park = c(0x16402F), pitch = c(0x1B4A36), landuse = c(0x1A2333), landuseOpacity = 0.6f,
        building = c(0x1E2838), buildingOutline = c(0x263247),
        minor = c(0x303D53), secondary = c(0x4B5A74), major = c(0x2C6B52), motorway = c(0x2F66C4), service = c(0x232D3F), path = c(0x202A3B),
        casing = c(0x0F1622), motorwayCasing = c(0x0F1622), rail = c(0x2B3649), airport = c(0x1A2333), runway = c(0x303D53),
        label = c(0xC9D3E2), halo = c(0x0F1622), roadLabel = c(0xE3EAF5), roadHalo = c(0x0F1622), border = c(0x6B778A),
    )

    // Day: white streets on a cool pale grey (the same family as the night map), with motorways and
    // A roads tinted blue and green like the road signs.
    val light = Palette(
        land = c(0xF0F2F5), water = c(0x9DCDF2), park = c(0xC9E8C6), pitch = c(0xD3F8E2), landuse = c(0xF0F2F5), landuseOpacity = 1f,
        building = c(0xDDE2EA), buildingOutline = c(0xC4CAD4),
        minor = c(0xFFFFFF), secondary = c(0xFFFFFF), major = c(0xD3EDCF), motorway = c(0xA9C5EE), service = c(0xFFFFFF), path = c(0xDCDFE4),
        casing = c(0xDADDE2), motorwayCasing = c(0x86A9DD), rail = c(0xC4C9D1), airport = c(0xE6E8EC), runway = c(0xD0D4DA),
        label = null, halo = null, roadLabel = c(0x5F6368), roadHalo = c(0xFFFFFF), border = c(0x9AA0A6),
    )

    fun apply(style: Style, isDark: Boolean) {
        val p = if (isDark) dark else light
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
                layer.isFillExtrusion -> if (id == "building-3d") layer.setProperties(fillExtrusionColor(p.building))
                layer.isLine -> {
                    when {
                        id.startsWith("waterway") -> layer.setProperties(lineColor(p.water))
                        id == "park_outline" || id.startsWith("landcover") || id.startsWith("park") -> layer.setProperties(visibility(Property.NONE))
                        id.startsWith("aeroway") -> layer.setProperties(lineColor(p.runway))
                        id.startsWith("boundary") -> layer.setProperties(lineColor(p.border))
                        id.contains("rail") -> layer.setProperties(lineColor(p.rail))
                        !(id.startsWith("road_") || id.startsWith("bridge_") || id.startsWith("tunnel_")) -> {}
                        id.contains("casing") -> layer.setProperties(lineColor(if (id.contains("motorway")) p.motorwayCasing else p.casing))
                        id.contains("motorway") -> layer.setProperties(lineColor(p.motorway))
                        id.contains("trunk_primary") -> layer.setProperties(lineColor(p.major))
                        id.contains("secondary_tertiary") -> layer.setProperties(lineColor(p.secondary))
                        id.contains("service_track") -> layer.setProperties(lineColor(p.service))
                        id.contains("path_pedestrian") -> layer.setProperties(lineColor(p.path))
                        else -> layer.setProperties(lineColor(p.minor))
                    }
                }
                layer.isSymbol -> {
                    if (id.startsWith("highway-name")) {
                        layer.setProperties(textColor(p.roadLabel), textHaloColor(p.roadHalo), textHaloWidth(1.6f))
                    } else if (p.label != null && p.halo != null) {
                        layer.setProperties(textColor(p.label), textHaloColor(p.halo), textHaloWidth(1.1f))
                    }
                }
            }
        }
    }

    private fun clutter(id: String) =
        id.startsWith("poi_") || id == "building" || id == "building-3d" || id.contains("path_pedestrian") ||
            id == "highway-name-path" || id.startsWith("road_one_way_arrow") || id.endsWith("_hatching") ||
            id in setOf("landuse_pitch", "landuse_track", "landuse_cemetery", "landuse_hospital", "landuse_school",
                "aeroway_fill", "aeroway_runway", "aeroway_taxiway", "airport")

    private val savedLabelSizes = mutableMapOf<String, PropertyValue<*>>()
    private val savedShieldSpacing = mutableMapOf<String, PropertyValue<*>>()
    private val savedShieldPadding = mutableMapOf<String, PropertyValue<*>>()
    private val savedLineOpacity = mutableMapOf<String, PropertyValue<*>>()

    /** Side streets and service roads: a little quieter while driving, so the roads that matter stand out. */
    private fun sideRoad(id: String) =
        (id.startsWith("road_") || id.startsWith("bridge_") || id.startsWith("tunnel_")) && (id.contains("minor") || id.contains("service_track"))

    /** Forget saved values after a new style loads. */
    fun reset() { savedLabelSizes.clear(); savedShieldSpacing.clear(); savedShieldPadding.clear(); savedLineOpacity.clear() }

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
            if (layer.isLine && sideRoad(id)) {
                if (savedLineOpacity[id] == null) savedLineOpacity[id] = layer.lineOpacity
                if (on) layer.setProperties(lineOpacity(0.6f)) else restore(layer, savedLineOpacity[id]!!)
                continue
            }
            if (layer.isSymbol && (id == "highway-name-major" || id == "highway-name-minor")) {
                if (savedLabelSizes[id] == null) savedLabelSizes[id] = layer.textSize
                if (on) layer.setProperties(textSize(if (id == "highway-name-major") 17f else 15f))
                else restore(layer, savedLabelSizes[id]!!)
            }
        }
    }

    /** Puts back a value saved from the style (null: the style had none, so back to the default). */
    private fun restore(layer: Layer, v: PropertyValue<*>) { layer.setProperties(v) }
}

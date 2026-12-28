package app.kite.probe

import app.kite.core.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Scratch: odd searches and odd drives that a real person could type or pick, to see that Kite's
 * engine answers each one sensibly, in time, and never throws. `./gradlew :core:probe --args="break"`.
 * Every line that needs a look starts with BREAK.
 */
suspend fun breakCheck() {
    val soton = LatLng(50.9097, -1.4044)
    val searches = listOf(
        "", "   ", "a", "tesco", "Tesco Extra", "SO16 7NP", "so167np", "SW1A 1AA", "EC1A1BB", "M27 J5",
        "Southampton General Hospital", "costa near me", "petrol", "🍕", "café", "Café Nero", "Zürich", "Köln",
        "München Hbf", "東京駅", "Москва", "شارع", "50.9097, -1.4044", "50.9097,-1.4044", "51°30'N 0°7'W",
        "what3words.index.home", "'; DROP TABLE places;--", "<script>alert(1)</script>", "%%%%", "\\", "\"",
        "a".repeat(400), "McDonald's", "B&Q", "St. Mary's", "1 Ocean Way", "IKEA Southampton", "Isle of Wight ferry",
        "Heathrow Terminal 5", "Calais", "paris", "New York", "Lands End", "John o' Groats",
    )
    for (q in searches) {
        val t0 = System.currentTimeMillis()
        val r = withTimeoutOrNull(45_000) { runCatching { PlaceSearch.search(q, soton, 20_000.0) } }
        val ms = System.currentTimeMillis() - t0
        val label = if (q.length > 40) q.take(20) + "…(${q.length})" else q
        when {
            r == null -> println("BREAK search '$label': no answer in 45 s")
            r.isFailure -> println("BREAK search '$label': threw ${r.exceptionOrNull()}")
            else -> {
                val res = r.getOrThrow()
                val top = res.places.firstOrNull()
                val far = top?.let { (it.location.distanceTo(soton) / 1000).toInt() }
                println("search '$label' ${ms} ms: ${res.places.size} places, top ${top?.name ?: "-"} (${far ?: "-"} km, ${top?.source ?: "-"})${res.googleError?.let { " googleError=$it" } ?: ""}")
                if (ms > 12_000) println("BREAK search '$label': slow, $ms ms")
                if (q.trim().length >= 3 && q.any { it.isLetterOrDigit() } && res.places.isEmpty() && q.length < 100) println("BREAK search '$label': nothing found")
            }
        }
        delay(600)
    }
    val drives = listOf(
        Triple("same spot", soton, soton),
        Triple("20 m apart", soton, LatLng(50.9099, -1.4044)),
        Triple("to the Isle of Wight (ferry)", soton, LatLng(50.6930, -1.3000)),
        Triple("to Belfast (sea)", soton, LatLng(54.5970, -5.9300)),
        Triple("to Dublin (sea)", soton, LatLng(53.3500, -6.2600)),
        Triple("to Paris (tunnel)", soton, LatLng(48.8566, 2.3522)),
        Triple("Lands End to John o' Groats", LatLng(50.0660, -5.7140), LatLng(58.6440, -3.0700)),
        Triple("from the sea (Solent)", LatLng(50.7800, -1.2000), soton),
        Triple("to the middle of the Atlantic", soton, LatLng(45.0, -30.0)),
        Triple("to a field off-road (Dartmoor)", soton, LatLng(50.5700, -3.9200)),
        Triple("to Shetland (ferry)", LatLng(57.1500, -2.1000), LatLng(60.1530, -1.1490)),
        Triple("to Scilly (no car ferry)", LatLng(50.1180, -5.5370), LatLng(49.9140, -6.3150)),
        Triple("through London centre", LatLng(51.5500, -0.2000), LatLng(51.4600, -0.0100)),
        Triple("Madrid to Lisbon", LatLng(40.4168, -3.7038), LatLng(38.7223, -9.1393)),
        Triple("Berlin to Rome", LatLng(52.5200, 13.4050), LatLng(41.9028, 12.4964)),
        Triple("New York to Boston", LatLng(40.7128, -74.0060), LatLng(42.3601, -71.0589)),
        Triple("Istanbul across the Bosphorus", LatLng(41.0370, 28.9850), LatLng(41.0250, 29.0900)),
        Triple("Antalya old town", LatLng(36.8840, 30.7040), LatLng(36.8570, 30.7900)),
        Triple("North Pole", LatLng(89.9, 0.0), LatLng(89.9, 10.0)),
        Triple("Across the date line (Fiji)", LatLng(-16.80, 179.95), LatLng(-16.75, -179.95)),
    )
    for ((name, a, b) in drives) {
        val t0 = System.currentTimeMillis()
        val r = withTimeoutOrNull(90_000) { runCatching { Directions.routes(a, b, TravelMode.DRIVE) } }
        val ms = System.currentTimeMillis() - t0
        when {
            r == null -> println("BREAK drive '$name': no answer in 90 s")
            r.isFailure -> println("BREAK drive '$name': threw ${r.exceptionOrNull()}")
            else -> {
                val res = r.getOrThrow()
                val rt = res.routes.firstOrNull()
                println("drive '$name' ${ms} ms: ${res.routes.size} routes" + (rt?.let { " ${(it.distanceMeters / 1000).toInt()} km ${(it.durationSeconds / 60).toInt()} min ${it.maneuvers.size} steps src=${it.source}" } ?: "") +
                    (res.error?.let { " error=$it" } ?: "") + (res.reason?.let { " reason='$it'" } ?: ""))
                if (ms > 30_000) println("BREAK drive '$name': slow, $ms ms")
                rt?.let { route ->
                    if (route.polyline.size < 2) println("BREAK drive '$name': route with no line")
                    if (route.maneuvers.any { it.instruction.isBlank() }) println("BREAK drive '$name': blank instruction")
                    if (route.maneuvers.zipWithNext().any { (x, y) -> y.alongMeters + 1 < x.alongMeters }) println("BREAK drive '$name': steps out of order")
                    if (route.distanceMeters <= 0 && a.distanceTo(b) > 100) println("BREAK drive '$name': zero length")
                    route.maneuvers.firstOrNull { it.instruction.contains("null") || it.instruction.contains("NaN") }?.let { println("BREAK drive '$name': bad text '${it.instruction}'") }
                }
                if (rt == null && res.reason == null && name !in setOf("same spot")) println("BREAK drive '$name': no route and no reason given")
            }
        }
        delay(1500)
    }
    println("BREAK CHECK DONE")
}

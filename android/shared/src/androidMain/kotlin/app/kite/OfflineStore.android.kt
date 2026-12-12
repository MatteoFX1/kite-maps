package app.kite

import kotlinx.io.files.Path
import org.maplibre.compose.map.MapRuntimeOptions
import org.maplibre.compose.util.ExperimentalMaplibreComposeApi

@OptIn(ExperimentalMaplibreComposeApi::class)
internal actual fun keepMapStore(options: MapRuntimeOptions.Builder, path: String) {
    options.cacheFile = Path(path)
}

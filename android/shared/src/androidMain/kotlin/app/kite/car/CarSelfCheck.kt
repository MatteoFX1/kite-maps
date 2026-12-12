package app.kite.car

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.ImageReader
import android.util.Log
import app.kite.AppModel
import app.kite.Kite
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/**
 * A check of the car map with no car: the same [CarMapSurface] draws into a picture-sized
 * surface for a while, and what it drew is saved as cache/car-map.png. Run from the build's
 * emulator only (see MainActivity), to see that Kite's map really appears on a surface like the
 * one Android Auto hands over.
 */
object CarSelfCheck {
    fun run(context: Context, model: AppModel, seconds: Int) {
        val w = 1280; val h = 720; val dpi = 160
        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        val surface = CarMapSurface(context.applicationContext, model)
        Kite.carConnected(true)
        surface.show(reader.surface, w, h, dpi)
        // Like the car's turn card on the left.
        surface.onVisibleAreaChanged(android.graphics.Rect(420, 0, w, h))
        model.scope.launch {
            delay(seconds * 1000L)
            val out = File(context.cacheDir, "car-map.png")
            val ok = runCatching {
                val img = reader.acquireLatestImage() ?: error("nothing was drawn")
                val plane = img.planes[0]
                val rowPx = plane.rowStride / plane.pixelStride
                val full = Bitmap.createBitmap(rowPx, h, Bitmap.Config.ARGB_8888)
                full.copyPixelsFromBuffer(plane.buffer)
                img.close()
                val bmp = Bitmap.createBitmap(full, 0, 0, w, h)
                out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                // How much of the picture isn't one flat colour: a real map has thousands of different pixels.
                val px = IntArray(w * h).also { bmp.getPixels(it, 0, w, 0, 0, w, h) }
                px.toSet().size
            }
            Log.i("KiteCarCheck", ok.fold({ "saved ${out.path}, $it different colours" }, { "failed: ${it.message}" }))
            surface.release()
            reader.close()
            Kite.carConnected(false)
        }
    }
}

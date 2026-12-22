package app.kite

import app.kite.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A place's top Google reviews and its star breakdown, read off Google Maps' own place page (the
 * way Vela does it): Google retired the addresses apps used to ask for reviews, and since 2026 its
 * page shows only the first few reviews to someone who isn't signed in. So Kite opens that page out
 * of sight, desktop-sized, reads the reviews and the "5 stars, 612 reviews" rows, and closes it.
 *
 * Best effort: anything Google changes just means fewer reviews (Kite then shows the one review that
 * comes with the place), never an error. One place at a time; answers are kept for the session.
 */
object ReviewsWeb {
    /** What came off the page: [stars] is the count of 5, 4, 3, 2 and 1-star reviews, when shown. */
    data class Result(val reviews: List<GoogleReview>, val stars: List<Int>?)

    private val cache = LinkedHashMap<String, Result>()
    private val one = Mutex()

    /** Google's "cid" for a place: the second half of its "0x…:0x…" number, as a plain number. */
    fun cid(featureId: String): String? = GoogleReviews.ids(featureId)?.second

    fun cached(featureId: String): Result? = cache[featureId]

    /** Null when the page couldn't be read at all. */
    suspend fun fetch(place: Place): Result? {
        val fid = place.featureId ?: return null
        cache[fid]?.let { return it }
        val cid = cid(fid) ?: return null
        return one.withLock {
            cache[fid]?.let { return@withLock it }
            val got = withContext(Dispatchers.Main) { read(cid, GoogleClient.gl(place.location)) }
            if (got != null && (got.reviews.isNotEmpty() || got.stars != null)) {
                cache[fid] = got
                if (cache.size > 60) cache.remove(cache.keys.first())
            }
            got
        }
    }

    private suspend fun read(cid: String, gl: String): Result? {
        var page: HiddenWebPage? = null
        return try {
            page = HiddenWebPage("https://www.google.com/maps?cid=$cid&hl=en-GB&gl=$gl", "", onLoaded = {}, onFailed = {}, desktop = true)
            var last: Result? = null
            // Each step reads what's on the page now; about 20 seconds at most.
            repeat(40) {
                delay(500)
                val answer = page.run(STEP, emptyMap(), 4000) ?: return@repeat
                val m = Json.obj(answer.encodeToByteArray()) ?: return@repeat
                val reviews = (m["r"].asMaps() ?: emptyList()).mapNotNull { r ->
                    val author = (r["a"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    val text = (r["t"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    GoogleReview(author, r["s"].int()?.takeIf { it in 1..5 }, (r["d"] as? String)?.takeIf { it.isNotBlank() }, text)
                }
                val stars = (m["h"] as? List<*>)?.mapNotNull { (it as? Number)?.toInt() }?.takeIf { it.size == 5 && it.sum() > 0 }
                last = Result(reviews, stars ?: last?.stars)
                if (m["done"] == true) return last
            }
            last
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } finally {
            page?.close()
        }
    }

    /**
     * One look at the page (it keeps its state in window.__kr between looks): on Google's consent
     * page, say no to everything; on the place page, read the star rows and the review cards,
     * expand cut-off reviews, and once, open the Reviews tab for any more it shows. Done when ten
     * are in, or nothing new has come for a few looks.
     */
    private const val STEP = """
var k = window.__kr || (window.__kr = { n: 0, acc: {}, order: [], still: 0, tab: false, h: null });
k.n++;
if (/^consent\./.test(location.host)) {
  var bs = [].slice.call(document.querySelectorAll('button, input[type=submit]'));
  for (var i = 0; i < bs.length; i++) {
    var l = ((bs[i].getAttribute('aria-label') || bs[i].value || bs[i].textContent) || '').trim();
    if (/^reject all/i.test(l)) { bs[i].click(); break; }
  }
  return JSON.stringify({ r: [], done: false });
}
if (!k.h) {
  var c = {};
  [].slice.call(document.querySelectorAll('[aria-label]')).forEach(function (e) {
    var m = (e.getAttribute('aria-label') || '').match(/^\s*([1-5]) stars?, ([\d,.\s]+) reviews?$/i);
    if (m) c[m[1]] = parseInt(m[2].replace(/\D/g, ''), 10);
  });
  if (c['5'] !== undefined && c['1'] !== undefined) k.h = [c['5'] || 0, c['4'] || 0, c['3'] || 0, c['2'] || 0, c['1'] || 0];
}
[].slice.call(document.querySelectorAll('button')).forEach(function (b) {
  var l = ((b.getAttribute('aria-label') || b.textContent) || '').trim();
  if (/^(see more|more)$/i.test(l) && b.closest('[data-review-id]')) { try { b.click(); } catch (e) {} }
});
var before = k.order.length;
[].slice.call(document.querySelectorAll('[data-review-id]')).forEach(function (c) {
  if (c.parentElement && c.parentElement.closest('[data-review-id]')) return;
  var id = c.getAttribute('data-review-id');
  var author = (c.getAttribute('aria-label') || '').trim();
  if (!author) { var nb = c.querySelector('button[aria-label]'); if (nb) author = (nb.textContent || '').trim().split('\n')[0]; }
  var star = 0;
  [].slice.call(c.querySelectorAll('[role="img"][aria-label]')).some(function (e) {
    var m = (e.getAttribute('aria-label') || '').match(/^\s*([1-5]) stars?$/i); if (m) { star = parseInt(m[1], 10); return true; } return false;
  });
  var date = '', text = '';
  [].slice.call(c.querySelectorAll('span, div')).forEach(function (s) {
    if (s.childElementCount > 0) return;
    var t = (s.textContent || '').trim();
    if (!date && t.length < 30 && /^(edited\s+)?(an?|\d+)\s+(second|minute|hour|day|week|month|year)s?\s+ago$/i.test(t)) date = t;
  });
  // The review's own text box first (Google's class for it). Only without one, the longest span: there,
  // short lines with "stars" or "... ago" are the rating and date. Leaving out every span that said
  // "stars" dropped reviews like "Only 3 stars for the service..." and showed the dining notes under them
  // ("Recommendation for vegetarians", "1 person, 2 people, 3-4 people...") as the review.
  var own = c.querySelector('.wiI7pd');
  if (own) text = (own.textContent || '').trim();
  else [].slice.call(c.querySelectorAll('span')).forEach(function (s) {
    if (s.childElementCount > 1) return;
    var t = (s.textContent || '').trim();
    var short = t.length < 40;
    if (t.length > text.length && t.length > 12 && t !== author && !/^(local guide|see more|more|like|share|response from)/i.test(t) &&
        !(short && /\bstars?\b/i.test(t)) && !(short && /\bago$/.test(t)) && !/\b\d\+? (person|people)\b.*,/i.test(t) &&
        !/^(recommendation for|meal type|price per person|group size|wait time|parking|dietary|recommended dishes|vegetarian)/i.test(t)) text = t;
  });
  text = text.replace(/\s*(…|\.\.\.)?\s*More$/, '');
  if (!id || !author || !text) return;
  var had = k.acc[id];
  if (!had) { k.order.push(id); k.acc[id] = { a: author, s: star, d: date, t: text }; }
  else if (text.length > had.t.length) had.t = text;
});
k.still = (k.order.length === before) ? k.still + 1 : 0;
if (!k.tab && k.n >= 4) {
  var tabs = [].slice.call(document.querySelectorAll('[role="tab"]'));
  for (var j = 0; j < tabs.length; j++) {
    var tl = ((tabs[j].getAttribute('aria-label') || tabs[j].textContent) || '').trim();
    if (/^reviews\b/i.test(tl)) { k.tab = true; try { tabs[j].click(); } catch (e) {} k.still = 0; break; }
  }
  if (k.n >= 10) k.tab = true;
}
var list = k.order.slice(0, 10).map(function (id) { return k.acc[id]; });
var done = list.length >= 10 || (k.tab && k.still >= 8) || (k.n >= 14 && k.order.length === 0 && k.h !== null && k.still >= 10);
return JSON.stringify({ r: list, h: k.h, done: done });
"""
}

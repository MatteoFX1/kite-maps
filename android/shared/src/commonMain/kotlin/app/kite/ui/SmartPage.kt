package app.kite.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.kite.*
import app.kite.core.*
import kotlinx.coroutines.launch

/**
 * Settings › Smart search: the switch for the whole thing, who answers a wish (Google's AI with
 * the person's own key, or this phone), the key itself, and how to get one for free.
 */
@Composable
fun SmartSettings(model: AppModel) {
    val s = AppSettings
    val dark = LocalDark.current
    /** null = not checked, else what Google said about the key. */
    var keyState by remember { mutableStateOf<String?>(null) }
    var keyBad by remember { mutableStateOf(false) }

    fun check(key: String) {
        keyState = "Checking the key"; keyBad = false
        model.scope.launch {
            when (GeminiMaps.keyWorks(key)) {
                true -> { keyState = "The key works"; keyBad = false }
                false -> { keyState = "Google didn't accept this key. Copy it again and paste."; keyBad = true }
                null -> { keyState = "Couldn't check the key just now (no signal?)"; keyBad = false }
            }
        }
    }

    SettingsGroup(footer = "Type what you're after in your own words, like \"quiet cafe with parking, open now\", then tap Ask at the top of the list.") {
        ToggleRow("Smart search", Icons.Filled.AutoAwesome, 0x7C3AED, s.smartFind) { s.smartFind = it }
    }
    if (!s.smartFind) return

    @Composable
    fun choice(title: String, detail: String, on: Boolean, pick: () -> Unit) {
        Row(Modifier.fillMaxWidth().heightIn(min = 68.dp).tap(pick).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontSize = KType.body, fontWeight = FontWeight.Bold, color = primaryText)
                Text(detail, fontSize = KType.footnote, color = secondaryText)
            }
            RadioButton(on, pick, colors = RadioButtonDefaults.colors(selectedColor = Vela.accent(dark)))
        }
    }

    SettingsGroup("Who answers") {
        choice("Google's AI", if (s.geminiKey.isBlank()) "The best answers, picked from Google Maps. Needs your own free key (below)."
            else "The best answers, picked from Google Maps.", s.smartGoogle) { s.smartGoogle = true }
        HorizontalDivider(Modifier.padding(start = 14.dp))
        choice("This phone", when {
            PhoneAi.available -> "Apple Intelligence on this iPhone. Nothing you type leaves the phone. Simpler answers."
            isIos -> "Simple word matching on the phone. Private. (Apple Intelligence isn't switched on here.)"
            else -> "Simple word matching on the phone. Private, simpler answers."
        }, !s.smartGoogle) { s.smartGoogle = false }
    }
    if (!s.smartGoogle) return

    SettingsGroup("Your Google key", footer = "The key is yours alone. It stays on this phone and is never put in a backup. " +
        "With Google's AI, what you ask and roughly where the map is go to Google. A free key allows about 500 asks a day.") {
        Row(Modifier.fillMaxWidth().heightIn(min = 68.dp).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val key = s.geminiKey
                Text(if (key.isBlank()) "No key yet" else "Key ending ${key.takeLast(4)}", fontSize = KType.body, fontWeight = FontWeight.Bold, color = primaryText)
                Text(keyState ?: if (key.isBlank()) "Until there is one, this phone answers." else "Saved on this phone", fontSize = KType.footnote,
                    color = if (keyBad) (if (dark) Vela.closedDark else Vela.closed) else secondaryText)
            }
            if (s.geminiKey.isNotBlank()) Box(Modifier.size(52.dp).clip(CircleShape).tap { s.geminiKey = ""; keyState = null; keyBad = false }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Delete, "Remove the key", tint = secondaryText)
            }
            PillButton("Paste", Icons.Filled.ContentPaste, filled = s.geminiKey.isBlank()) {
                val text = Phone.paste()?.trim().orEmpty()
                if (text.length !in 20..200 || text.any { it.isWhitespace() }) {
                    keyState = "Copy the key first, then tap Paste."; keyBad = true
                } else {
                    s.geminiKey = text
                    check(text)
                }
            }
        }
    }

    SettingsGroup("How to get a free key") {
        val steps = listOf(
            "Tap \"Open Google AI Studio\" below and sign in with any Google account.",
            "Tap \"Create API key\". Say yes to the terms if it asks.",
            "Tap the copy button beside your new key.",
            "Come back to Kite and tap Paste, just above.",
        )
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            steps.forEachIndexed { i, step ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("${i + 1}", fontSize = KType.body, fontWeight = FontWeight.ExtraBold, color = Vela.accentText(dark), modifier = Modifier.width(18.dp))
                    Text(step, fontSize = KType.body, color = primaryText)
                }
            }
            PillButton("Open Google AI Studio", Icons.Filled.Public, filled = s.geminiKey.isBlank(), modifier = Modifier.fillMaxWidth()) { Phone.open(GeminiMaps.keyPage) }
        }
    }
}

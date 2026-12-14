package app.kite.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.kite.*
import app.kite.core.*

/** Settings › Smart search: the switch for the whole thing, and who answers a wish (this phone). */
@Composable
fun SmartSettings(model: AppModel) {
    val s = AppSettings
    SettingsGroup(footer = "Type what you're after in your own words, like \"quiet cafe with parking, open now\", then tap Ask at the top of the list.") {
        ToggleRow("Smart search", Icons.Filled.AutoAwesome, 0x7C3AED, s.smartFind) { s.smartFind = it }
    }
    if (!s.smartFind) return

    SettingsGroup("Who answers", footer = "Nothing you type is sent to an AI company.") {
        Column(Modifier.fillMaxWidth().heightIn(min = 68.dp).padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("This phone", fontSize = KType.body, fontWeight = FontWeight.Bold, color = primaryText)
            Text(when {
                PhoneAi.available -> "Apple Intelligence on this iPhone turns your words into a search with the right filters."
                isIos -> "Simple word matching on the phone. (Apple Intelligence isn't switched on here.)"
                else -> "Simple word matching on the phone turns your words into a search with the right filters."
            }, fontSize = KType.footnote, color = secondaryText)
        }
    }
}

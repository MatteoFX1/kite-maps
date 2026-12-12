package app.kite.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kite.*

/** The phone while Kite is on the car's screen (Android Auto): the map is over there, so here is just a card. */
@Composable
fun OnCarScreen(model: AppModel) {
    val dark = LocalDark.current
    Column(Modifier.fillMaxSize().background(Vela.ground(dark)).systemBarsPadding().padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Filled.DirectionsCar, null, Modifier.size(72.dp), tint = Vela.accent(dark))
        Text("Kite is on your car's screen", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = primaryText, textAlign = TextAlign.Center)
        val nav = model.nav
        Text(if (nav != null && !nav.arrived) "Driving to ${nav.destination.name}" else "Pick where to go on the car's screen. Unplug to use Kite here again.",
            fontSize = KType.body, color = secondaryText, textAlign = TextAlign.Center)
        if (nav != null) PillButton("End trip", Icons.Filled.Close, modifier = Modifier.padding(top = 10.dp)) { model.endNavigation() }
    }
}

package fr.sentinelle.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import fr.sentinelle.donnees.dateLongue
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private val MOIS = DateTimeFormatter.ofPattern("LLLL yyyy", Locale.FRENCH)

/** Un mois à la fois. Les jours qui ont un journal (`jours`) se touchent, les autres sont grisés. */
@Composable
fun Calendrier(jours: List<String>, choisi: String, onJour: (String) -> Unit, onFermer: () -> Unit) = Dialog(onFermer) {
    var affiche by rememberSaveable { mutableStateOf(choisi.take(7)) } // « 2026-12 »
    val mois = YearMonth.parse(affiche)
    Column(Modifier.fillMaxWidth().panneau().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                mois.format(MOIS).replaceFirstChar { it.titlecase(Locale.FRENCH) }, Modifier.weight(1f).padding(start = 8.dp).semantics { heading() },
                fontSize = 19.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
            )
            val autre = { ecart: Long -> { affiche = mois.plusMonths(ecart).toString() } }
            BoutonIcone(Icones.Precedent, "Mois précédent", autre(-1).takeIf { jours.any { it.take(7) < affiche } })
            BoutonIcone(Icones.Suivant, "Mois suivant", autre(1).takeIf { jours.any { it.take(7) > affiche } })
        }
        Row(Modifier.clearAndSetSemantics {}) {
            for (lettre in "LMMJVSD") Text(
                lettre.toString(), Modifier.weight(1f), fontSize = 13.sp, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val vides = mois.atDay(1).dayOfWeek.value - 1
        for (semaine in (1 - vides..mois.lengthOfMonth()).chunked(7)) Row {
            for (numero in semaine) {
                if (numero < 1) Box(Modifier.weight(1f)) else {
                    val jour = mois.atDay(numero).toString()
                    Jour(numero, jour, jour in jours, jour == choisi, Modifier.weight(1f)) { onJour(jour) }
                }
            }
            repeat(7 - semaine.size) { Box(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun Jour(numero: Int, jour: String, actif: Boolean, choisi: Boolean, modifier: Modifier, onClic: () -> Unit) = Box(
    modifier.height(48.dp).clip(CircleShape).clickable(enabled = actif, role = Role.Button, onClick = onClic)
        .semantics { contentDescription = dateLongue(jour); selected = choisi }
        .padding(2.dp).background(if (choisi) MaterialTheme.colorScheme.primary else Color.Transparent, CircleShape),
    contentAlignment = Alignment.Center,
) {
    Text(
        numero.toString(), Modifier.clearAndSetSemantics {}, fontSize = 16.sp, fontWeight = if (actif) FontWeight.Bold else FontWeight.Normal,
        color = when {
            choisi -> MaterialTheme.colorScheme.onPrimary
            actif -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
        },
    )
}

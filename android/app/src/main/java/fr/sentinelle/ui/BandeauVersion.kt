package fr.sentinelle.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import fr.sentinelle.donnees.LIEN_APK

private val ORANGE = Color(0xFFFF9A3D)
private val SUR_ORANGE = Color(0xFF241200)

/** Propose la version plus récente publiée sur GitHub : le navigateur la télécharge, Android l'installe. */
@Composable
fun BandeauVersion(version: String) {
    val navigateur = LocalUriHandler.current
    Row(
        Modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth()
            .background(ORANGE, RoundedCornerShape(16.dp)).padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "Nouvelle version $version disponible", Modifier.weight(1f),
            color = SUR_ORANGE, style = MaterialTheme.typography.titleSmall,
        )
        Button(
            { runCatching { navigateur.openUri(LIEN_APK) } }, // sans navigateur, rien ne s'ouvre
            colors = ButtonDefaults.buttonColors(containerColor = SUR_ORANGE, contentColor = ORANGE),
        ) { Text("Télécharger") }
    }
}

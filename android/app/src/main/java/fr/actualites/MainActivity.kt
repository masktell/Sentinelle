package fr.actualites

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.content.edit
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import fr.actualites.donnees.FORMAT
import fr.actualites.donnees.Kiosque
import fr.actualites.ui.Application
import fr.actualites.ui.JournalViewModel
import fr.actualites.ui.Reglages
import fr.actualites.ui.ThemeActualites
import java.io.File

class MainActivity : ComponentActivity() {
    private val modele: JournalViewModel by viewModels {
        viewModelFactory {
            initializer {
                val appli = applicationContext
                val preferences = appli.getSharedPreferences("reglages", MODE_PRIVATE)
                val reglages = object : Reglages {
                    override var lien: String?
                        get() = preferences.getString("lien", null)
                        set(valeur) = preferences.edit { putString("lien", valeur) }
                }
                JournalViewModel(Kiosque(File(appli.filesDir, "journaux")), reglages, {
                    FORMAT.decodeFromString(appli.assets.open("exemple.json").bufferedReader().use { it.readText() })
                })
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val barre = SystemBarStyle.dark(Color.TRANSPARENT) // le thème est toujours sombre
        enableEdgeToEdge(barre, barre)
        super.onCreate(savedInstanceState)
        setContent { ThemeActualites { Application(modele) } }
    }

    override fun onRestart() {
        super.onRestart()
        modele.actualiser()
    }
}

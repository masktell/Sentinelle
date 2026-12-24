package fr.sentinelle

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
import fr.sentinelle.donnees.FORMAT
import fr.sentinelle.donnees.Kiosque
import fr.sentinelle.ui.Application
import fr.sentinelle.ui.JournalViewModel
import fr.sentinelle.ui.Reglages
import fr.sentinelle.ui.ThemeSentinelle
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
        setContent { ThemeSentinelle { Application(modele) } }
    }

    override fun onRestart() {
        super.onRestart()
        modele.actualiser()
    }
}

package fr.sentinelle

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import coil3.SingletonImageLoader
import fr.sentinelle.donnees.FORMAT
import fr.sentinelle.donnees.Favoris
import fr.sentinelle.donnees.Kiosque
import fr.sentinelle.donnees.Memoire
import fr.sentinelle.donnees.NouvelleVersion
import fr.sentinelle.ui.Application
import fr.sentinelle.ui.JournalViewModel
import fr.sentinelle.ui.Reglages
import fr.sentinelle.ui.ThemeSentinelle
import fr.sentinelle.ui.chargeurPhotos
import java.io.File
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val nouvelleVersion by lazy {
        val preferences = getSharedPreferences("version", MODE_PRIVATE)
        val memoire = object : Memoire {
            override var texte: String?
                get() = preferences.getString("publiee", null)
                set(valeur) = preferences.edit { putString("publiee", valeur) }
        }
        NouvelleVersion(packageManager.getPackageInfo(packageName, 0).versionName.orEmpty(), memoire)
    }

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
                JournalViewModel(Kiosque(File(appli.filesDir, "journaux")), Favoris(File(appli.filesDir, "favoris.json")), reglages, {
                    FORMAT.decodeFromString(appli.assets.open("exemple.json").bufferedReader().use { it.readText() })
                }, memoire = createSavedStateHandle())
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val barre = SystemBarStyle.dark(Color.TRANSPARENT) // le thème est toujours sombre
        enableEdgeToEdge(barre, barre)
        super.onCreate(savedInstanceState)
        SingletonImageLoader.setSafe(::chargeurPhotos)
        setContent {
            val version by nouvelleVersion.nom.collectAsStateWithLifecycle()
            ThemeSentinelle { Application(modele, version) }
        }
    }

    override fun onStart() {
        super.onStart()
        lifecycleScope.launch { nouvelleVersion.chercher() }
    }

    override fun onRestart() {
        super.onRestart()
        modele.actualiser()
    }
}

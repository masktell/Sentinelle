package fr.sentinelle

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import coil3.SingletonImageLoader
import fr.sentinelle.donnees.FORMAT
import fr.sentinelle.donnees.Favoris
import fr.sentinelle.donnees.Kiosque
import fr.sentinelle.donnees.Lectures
import fr.sentinelle.donnees.Memoire
import fr.sentinelle.donnees.NouvelleVersion
import fr.sentinelle.donnees.Releves
import fr.sentinelle.ui.Apparence
import fr.sentinelle.ui.Application
import fr.sentinelle.ui.JournalViewModel
import fr.sentinelle.ui.Reglages
import fr.sentinelle.ui.Satellite
import fr.sentinelle.ui.TailleTexte
import fr.sentinelle.ui.ThemeSentinelle
import fr.sentinelle.ui.chargeurPhotos
import fr.sentinelle.ui.estSombre
import java.io.File
import kotlinx.coroutines.delay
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
                    override var apparence: Apparence
                        get() = Apparence.entries.find { it.name == preferences.getString("apparence", null) } ?: Apparence.SOMBRE
                        set(valeur) = preferences.edit { putString("apparence", valeur.name) }
                    override var taille: TailleTexte
                        get() = TailleTexte.entries.find { it.name == preferences.getString("taille", null) } ?: TailleTexte.NORMAL
                        set(valeur) = preferences.edit { putString("taille", valeur.name) }
                }
                JournalViewModel(Kiosque(File(appli.filesDir, "journaux")), Favoris(File(appli.filesDir, "favoris.json")), Lectures(File(appli.filesDir, "lus.json")), reglages, {
                    FORMAT.decodeFromString(appli.assets.open("exemple.json").bufferedReader().use { it.readText() })
                }, memoire = createSavedStateHandle())
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        SingletonImageLoader.setSafe(::chargeurPhotos)
        lifecycleScope.launch {
            // Les relevés trop anciens sont repris à l'ouverture, puis tant que l'application reste à l'écran.
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    Satellite.actualiser(Releves(File(filesDir, "orbites")).lire(Satellite.entries.map { it.numero }))
                    delay(15 * 60_000L)
                }
            }
        }
        setContent {
            val version by nouvelleVersion.nom.collectAsStateWithLifecycle()
            val etat by modele.etat.collectAsStateWithLifecycle()
            val sombre = etat.apparence.estSombre()
            LaunchedEffect(sombre) {
                val barre = if (sombre) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(barre, barre)
            }
            ThemeSentinelle(sombre, etat.taille) { Application(modele, version) }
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

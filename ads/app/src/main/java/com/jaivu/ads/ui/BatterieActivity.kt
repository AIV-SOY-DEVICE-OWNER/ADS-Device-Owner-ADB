package com.jaivu.ads.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.TextView
import com.jaivu.ads.R

/**
 * « Exemption de batterie » (section 9, point 7) : un écran type, avec une carte qui dit l'état et
 * un bouton pour la demander. Même action qu'avant : on ouvre la fenêtre SYSTÈME, on ne force rien.
 */
class BatterieActivity : JvActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_batterie)
        val racine = findViewById<View>(R.id.racine)
        Jv.marges(racine, racine)
        Jv.barreRetour(this, R.string.jv_menu_batterie)
        findViewById<Button>(R.id.bouton_batterie).setOnClickListener { demander() }
    }

    override fun onResume() {
        super.onResume()
        val accordee = accordee()
        findViewById<TextView>(R.id.phrase_etat).setText(
            if (accordee) R.string.jv_batterie_phrase_ok else R.string.jv_batterie_phrase_non
        )
        findViewById<TextView>(R.id.valeur_batterie).setText(
            if (accordee) R.string.jv_val_accordee else R.string.jv_val_non_accordee
        )
        // Déjà accordée : il n'y a rien à demander, le bouton passe à 45 % d'opacité.
        Jv.actif(findViewById(R.id.bouton_batterie), !accordee)
        findViewById<View>(R.id.aide_batterie).visibility = if (accordee) View.GONE else View.VISIBLE
    }

    private fun accordee(): Boolean = try {
        getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(packageName) == true
    } catch (_: Exception) {
        false
    }

    private fun demander() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
                findViewById<TextView>(R.id.aide_batterie).setText(R.string.jv_batterie_indisponible)
            }
        }
    }
}

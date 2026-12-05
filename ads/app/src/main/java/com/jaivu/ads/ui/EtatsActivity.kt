// EtatsActivity.kt — fenêtre des états d'ADS (1.7.0, 26 nov. 2026). Ouverte par le toucher d'un
// voyant, partout. Lecture seule ; se relit seule tant qu'elle est visible (sans rien écrire).
package com.jaivu.ads.ui

import android.os.Bundle
import android.view.View
import com.jaivu.ads.R
import com.jaivu.ads.config.AdsConfigProvider

class EtatsActivity : JvActivity() {

    private lateinit var fenetre: FenetreEtats

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_etats)
        val racine = findViewById<View>(R.id.racine_etats)
        Jv.marges(racine, racine)
        fenetre = FenetreEtats(this, racine)
    }

    private val tour = object : Runnable {
        override fun run() {
            fenetre.remplir(fermer = true)
        }
    }

    override fun onResume() {
        super.onResume()
        // Ouverture de l'écran = un événement : une évaluation hors du fil, puis une lecture. Aucune relecture seule.
        Thread { com.jaivu.ads.etat.EtatsAds.evaluerMaintenant(applicationContext); runOnUiThread { tour.run() } }.start()
        tour.run()
    }

    override fun onPause() {
        window.decorView.removeCallbacks(tour)
        super.onPause()
    }
}

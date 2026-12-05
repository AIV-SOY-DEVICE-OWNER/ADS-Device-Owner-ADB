package com.jaivu.ads.ui

import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.jaivu.ads.R

/**
 * Base des écrans JAIVU : applique les deux choix de « Personnaliser » (Réglages, 7.4) avant que
 * l'écran ne se dessine — la taille du texte et la couleur d'action. Affichage seulement.
 */
abstract class JvActivity : AppCompatActivity() {

    private var tailleAppliquee: String? = null
    private var actionAppliquee: String? = null

    override fun attachBaseContext(newBase: Context) {
        val echelle = ThemeJaivu.echelle(newBase)
        if (echelle == 1f) {
            super.attachBaseContext(newBase)
            return
        }
        // La taille choisie multiplie celle du système : tous les styles de texte suivent.
        val config = Configuration(newBase.resources.configuration)
        config.fontScale = config.fontScale * echelle
        super.attachBaseContext(newBase.createConfigurationContext(config))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        actionAppliquee = ThemeJaivu.couleurAction(this)
        tailleAppliquee = ThemeJaivu.taille(this)
        theme.applyStyle(
            when (actionAppliquee) {
                ThemeJaivu.LAVANDE -> R.style.jv_Action_Lavande
                ThemeJaivu.NEUTRE -> R.style.jv_Action_Neutre
                else -> R.style.jv_Action_Orange
            },
            true
        )
        super.onCreate(savedInstanceState)
    }

    override fun onResume() {
        super.onResume()
        // Un choix fait dans Réglages s'applique aux écrans déjà ouverts dès qu'on y revient.
        // (La taille du texte est surveillée par le cadre commun, CadreJaivu, pour les 4 apps.)
        if (actionAppliquee != ThemeJaivu.couleurAction(this)) {
            recreate()
        }
    }
}

package com.jaivu.ads.ui

import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import com.jaivu.ads.R
import com.jaivu.ads.core.lecture.LecturesTerminal
import com.jaivu.ads.shell.AccesTerminal

/**
 * « Accès du Terminal » (go d'Erick, 2 déc. 2026) : chaque règle du catalogue, éteinte au départ.
 * ALLUMER demande l'empreinte d'Erick (capteur, Android 9+) ; éteindre est libre. Rien d'autre ne
 * change ces réglages : ni le Terminal, ni un message, ni un fichier.
 */
class AccesTerminalActivity : JvActivity() {
    private lateinit var liste: LinearLayout

    override fun onResume() { super.onResume(); if (::liste.isInitialized) remplir() }   // une écriture expirée réapparaît éteinte

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_protegees)
        val racine = findViewById<View>(R.id.racine)
        Jv.marges(racine, racine)
        Jv.barreRetour(this, R.string.jv_menu_acces_terminal)
        findViewById<Button>(R.id.protegees_ajouter).visibility = View.GONE
        liste = findViewById(R.id.protegees_liste)
        remplir()
    }

    private fun remplir() {
        liste.removeAllViews()
        val k = AccesTerminal.catalogue(this)
        if (k == null) { liste.addView(texte(getString(R.string.jv_acces_erreur, AccesTerminal.erreurCatalogue ?: "?"), false)); return }
        liste.addView(texte(getString(R.string.jv_acces_explication), false))
        val on = AccesTerminal.allumees(this)
        val fr = resources.configuration.locales[0].language == "fr"
        for (r in k.regles.values) {
            val ligne = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 16, 0, 16) }
            val bloc = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            bloc.addView(texte(if (fr) r.fr else r.en, true))
            bloc.addView(texte((if (r.sorte == LecturesTerminal.Sorte.ECRITURE) getString(R.string.jv_acces_ecriture, k.ecritureMinutes) + " · " else "") + r.modele, false))
            ligne.addView(bloc, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            ligne.addView(Switch(this).apply {
                isChecked = r.id in on
                setOnCheckedChangeListener { _, voulu ->
                    if (!voulu) { AccesTerminal.regler(this@AccesTerminalActivity, r.id, false); return@setOnCheckedChangeListener }
                    isChecked = false
                    empreinte(if (fr) r.fr else r.en) { AccesTerminal.regler(this@AccesTerminalActivity, r.id, true); remplir() }
                }
            })
            liste.addView(ligne)
        }
    }

    /** Capteur seulement (pas de code de l'écran) : c'est le doigt d'Erick qui allume. */
    private fun empreinte(quoi: String, siOk: () -> Unit) {
        if (Build.VERSION.SDK_INT < 30) { liste.addView(texte(getString(R.string.jv_acces_sans_capteur), false), 0); return }
        val b = BiometricPrompt.Builder(this)
            .setTitle(getString(R.string.jv_acces_empreinte_titre))
            .setSubtitle(quoi)
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .setNegativeButton(getString(android.R.string.cancel), mainExecutor) { _, _ -> }
            .build()
        b.authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) { siOk() }
        })
    }

    private fun texte(t: String, fort: Boolean) = TextView(this).apply {
        text = t
        textSize = if (fort) 15f else 12f
        if (fort) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setTextColor(getColor(if (fort) com.jaivu.design.R.color.jv_texte else com.jaivu.design.R.color.jv_texte_secondaire))
    }
}

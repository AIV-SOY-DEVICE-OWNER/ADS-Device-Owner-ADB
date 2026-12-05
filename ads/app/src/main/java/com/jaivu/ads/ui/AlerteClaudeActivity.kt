package com.jaivu.ads.ui

import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.jaivu.ads.R
import com.jaivu.ads.guardian.AlerteClaudeAi

/**
 * « Alerte de claude-ai » (2 déc. 2026) : Erick colle le jeton de l'API de la tâche « Visite horaire des projets
 * Jarvis » (claude.ai/code/routines → la tâche → Modifier → déclencheur API → Générer). POSER le jeton demande son
 * empreinte ; effacer est libre. Le jeton n'est jamais réaffiché.
 */
class AlerteClaudeActivity : JvActivity() {
    private lateinit var liste: LinearLayout

    override fun onResume() { super.onResume(); if (::liste.isInitialized) remplir() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_protegees)
        val racine = findViewById<View>(R.id.racine)
        Jv.marges(racine, racine)
        Jv.barreRetour(this, R.string.jv_menu_alerte_claude)
        findViewById<Button>(R.id.protegees_ajouter).visibility = View.GONE
        liste = findViewById(R.id.protegees_liste)
        remplir()
    }

    private fun remplir() {
        liste.removeAllViews()
        val k = AlerteClaudeAi.conf(this)
        if (k == null) { liste.addView(texte(getString(R.string.jv_alerte_indisponible), false)); return }
        liste.addView(texte(getString(R.string.jv_alerte_explication), false))
        val etat = when {
            !AlerteClaudeAi.jetonPose(this) -> getString(R.string.jv_alerte_etat_sans_jeton)
            AlerteClaudeAi.arretee(this) -> getString(R.string.jv_alerte_etat_arretee)
            else -> getString(R.string.jv_alerte_etat_active)
        }
        liste.addView(texte(etat, true))
        liste.addView(texte(getString(R.string.jv_alerte_dernier, AlerteClaudeAi.dernier(this).ifEmpty { "—" }) + "\n" + k.trigger, false))

        val champ = EditText(this).apply {
            hint = getString(R.string.jv_alerte_champ)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSingleLine = true
        }
        liste.addView(champ)
        liste.addView(bouton(R.string.jv_alerte_poser, true) {
            val j = champ.text.toString()
            empreinte {
                val ok = AlerteClaudeAi.poserJeton(this, j)
                champ.setText("")
                if (!ok) liste.addView(texte(getString(R.string.jv_alerte_forme), false), 0) else remplir()
            }
        })
        if (AlerteClaudeAi.jetonPose(this)) {
            liste.addView(bouton(R.string.jv_alerte_essai, false) {
                AlerteClaudeAi.essai(this, PROJET_CONVERSATION)
                liste.addView(texte(getString(R.string.jv_alerte_essai_parti), false), 0)
            })
            liste.addView(bouton(R.string.jv_alerte_effacer, false) { AlerteClaudeAi.effacerJeton(this); remplir() })
        }
    }

    /** Capteur seulement (pas de code de l'écran), comme « Accès du Terminal ». */
    private fun empreinte(siOk: () -> Unit) {
        if (Build.VERSION.SDK_INT < 30) { liste.addView(texte(getString(R.string.jv_acces_sans_capteur), false), 0); return }
        BiometricPrompt.Builder(this)
            .setTitle(getString(R.string.jv_acces_empreinte_titre))
            .setSubtitle(getString(R.string.jv_menu_alerte_claude))
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .setNegativeButton(getString(android.R.string.cancel), mainExecutor) { _, _ -> }
            .build()
            .authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) { siOk() }
            })
    }

    private fun bouton(t: Int, fort: Boolean, quoi: () -> Unit) = Button(this).apply {
        setText(t); Jv.bouton(this, fort); setOnClickListener { quoi() }
    }

    private fun texte(t: String, fort: Boolean) = TextView(this).apply {
        text = t
        textSize = if (fort) 15f else 12f
        setPadding(0, 12, 0, 12)
        if (fort) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setTextColor(getColor(if (fort) com.jaivu.design.R.color.jv_texte else com.jaivu.design.R.color.jv_texte_secondaire))
    }

    companion object {
        /** Conversation Jarvis : l'essai pointe là (projet, n° 1, auteur erick). */
        const val PROJET_CONVERSATION = "2a34866526de0ccc194efe28d3c41360"
    }
}

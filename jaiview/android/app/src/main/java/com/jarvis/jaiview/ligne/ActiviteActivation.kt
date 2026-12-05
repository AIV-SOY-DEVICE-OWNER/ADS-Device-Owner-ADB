package com.jarvis.jaiview.ligne

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.TextView
import com.jarvis.jaiview.R

/**
 * Le lien d'activation https://aiv.soy/activer#code=XXXX-XXXX (annexe, §3) : un lien https VÉRIFIÉ (App Links), le code
 * dans le FRAGMENT (jamais envoyé à un serveur). Jarvis inscrit ce téléphone avec ce code, puis ouvre sa ligne.
 * Aucun champ à remplir : le code ne sert qu'une fois.
 */
class ActiviteActivation : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val vue = TextView(this).apply { gravity = Gravity.CENTER; textSize = 18f; setPadding(48, 48, 48, 48) }
        setContentView(vue)
        // PA56 : forme et alphabet du code lus dans apigateway.json (sans 0, O, 1, I, L) ; le fragment ne va jamais à un serveur.
        val regle = ReglagesLigne.lire(applicationContext)?.codeRegle ?: com.jarvis.jaiview.porte.CodeActivation.GENERIQUE
        val code = com.jarvis.jaiview.porte.CodeActivation.lireFragment(intent?.data?.fragment, regle)
        if (code == null) { vue.text = getString(R.string.jv_ligne_activation_code_absent); return }
        if (EtatLigne.inscrite(applicationContext)) { vue.text = getString(R.string.jv_ligne_activation_deja); com.jarvis.jaiview.Saveur.demarrerLigne(applicationContext); return }
        vue.text = getString(R.string.jv_ligne_activation_en_cours)
        Thread {
            val texte = try {
                Inscription.inscrire(applicationContext, code)
                com.jarvis.jaiview.Saveur.demarrerLigne(applicationContext)
                getString(R.string.jv_ligne_activation_reussie)
            } catch (e: Exception) {
                getString(R.string.jv_ligne_activation_refusee, (e as? Inscription.Refus)?.motif ?: (e as? com.jarvis.jaiview.porte.LigneApiGateway.Erreur)?.motif ?: e.javaClass.simpleName)
            }
            runOnUiThread { vue.text = texte }
        }.start()
    }
}

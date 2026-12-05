package com.jarvis.jaiview

import android.app.Application

/**
 * Point d'entree de l'app. Le socle ne fait rien au demarrage, sauf fixer
 * l'aspect sombre par defaut (le design JAIVU est sombre d'abord).
 * Aucun reseau, aucun service, aucune cle.
 */
class JaiviewApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        com.jarvis.jaiview.coeur.EtatLien.init(this)
        com.jarvis.jaiview.coeur.JournalTerminal.init(this)
        // Porte dans l'app : construite en arrière-plan (jamais sur le fil principal), aucun réseau.
        com.jarvis.jaiview.coeur.PorteJarvis.demarrer(this)
        // 0.18.0 : pastille d'état (catalogue, mesures, accusé de vie vers ADS, signaux au changement).
        com.jarvis.jaiview.etat.EtatsJarvis.init(this)
        // 0.17.2 : l'entrée locale se rouvre si Erick l'avait laissée ouverte (sans plantage si Android refuse en arrière-plan).
        com.jarvis.jaiview.coeur.ServiceEntree.reprendre(this, "lancement de l'app")
        // 3.1 (54) : série jarvis : la ligne vers apigateway se rouvre quand l'app passe au premier plan.
        Saveur.auLancement(this)
        // Cadre commun (apparence partagée, langue, texte adaptatif). L'ancien choix d'apparence est repris une fois.
        val ancien = if (com.jarvis.jaiview.donnees.Reglages(this).apparence == com.jarvis.jaiview.donnees.Reglages.Apparence.CLAIR)
            com.jaivu.design.commun.Apparence.CLAIR else com.jaivu.design.commun.Apparence.SOMBRE
        com.jaivu.design.commun.CadreJaivu.installer(this, BuildConfig.PERMISSION_FAMILLE, ancien, com.jarvis.jaiview.donnees.Reglages(this).ancienneTaille())
    }
}

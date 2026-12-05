package com.jarvis.jaiview

import android.app.Application
import android.content.Context
import com.jarvis.jaiview.ligne.LancementLigne

/** 3.1 (54) : ce que seule la série jarvis fait (la ligne vers apigateway). La série jaivu a le même objet, vide. */
object Saveur {
    fun auLancement(app: Application) {
        LancementLigne.installer(app)
        // Règles de réveil dans API Gateway (2 déc.) : le déclencheur part sur la ligne, la passerelle dit qui réveiller.
        com.jarvis.jaiview.coeur.Suivi.passerelle = { trame, id, attenteS -> com.jarvis.jaiview.ligne.ReveilLigne.demander(trame, id, attenteS) }
        Thread { exporterClesExternes(app) }.start()
    }

    /**
     * 3.1 (57) : les clés PUBLIQUES des membres externes (nées dans le Keystore, non exportables), écrites dans le dossier
     * de remise (lisible par le shell) pour préparer la table : porte/cles-externes.json. Rien de secret.
     */
    private fun exporterClesExternes(c: Context) {
        try {
            val conf = com.jarvis.jaiview.coeur.PorteJarvis.conf(c) ?: return
            val cles = com.jarvis.jaiview.coeur.PorteJarvis.clesExternes(conf)
            val o = org.json.JSONObject().put("v", 1).put("utc", System.currentTimeMillis() / 1000)
                .put("cles", org.json.JSONObject().also { j -> cles.toSortedMap().forEach { (m, k) -> j.put(m, k) } })
            java.io.File(com.jarvis.jaiview.coeur.CleProprietaire.dossierRemise(c), "cles-externes.json").writeText(o.toString(2) + "\n")
            com.jarvis.jaiview.coeur.JournalTerminal.ecrire("porte", "$ clés publiques des membres externes écrites : " + cles.keys.sorted().joinToString(", "))
        } catch (e: Exception) {
            try { com.jarvis.jaiview.coeur.JournalTerminal.ecrire("porte", "$ clés des membres externes : écriture impossible (${e.javaClass.simpleName})") } catch (_: Exception) { }
        }
    }
    fun motifLigne(c: Context): String = LancementLigne.motif(c)
    /** JV15 : la ligne vers apigateway (série jarvis). */
    fun demarrerLigne(c: Context) = com.jarvis.jaiview.ligne.ServiceLigne.demarrer(c)
}

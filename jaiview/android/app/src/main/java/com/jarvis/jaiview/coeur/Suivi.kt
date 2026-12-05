package com.jarvis.jaiview.coeur

import android.content.Context
import com.jarvis.jaiview.porte.AvisProjet
import com.jarvis.jaiview.porte.SuiviExterne

/**
 * JV5 (lot 0, manifeste Jarvis/Jaivu v1.2, 2 déc. 2026) : quand un projet bouge, quel que soit l'auteur (Erick dans l'app,
 * un Claude par un connecteur), Jarvis pose une notification discrète « suivi » qui dit SEULEMENT le projet, le n° du
 * message, l'auteur et les membres à avertir (jamais le texte). ADS la voit et réveille ces membres (AD7).
 * Plus aucun projet n'est créé pour les notifications : l'ancien « Suivi · membres externes » reste tel quel (Erick
 * peut l'archiver, JV4) et reste caché aux outils MCP des membres. Jamais bloquant.
 */
object Suivi {
    private const val ASSET = "suivi.json"
    private const val PREFS = "suivi_externes"
    private const val CLE_PROJET = "projet"

    /** AG04 : l'ancien projet de suivi, interdit aux outils MCP des membres (n° 2239). */
    fun projetConnu(c: Context): String? = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(CLE_PROJET, null)

    @Volatile private var reglages: SuiviExterne.Reglages? = null
    /** 3 déc. : notifier_membres = ceux d'origine non retirés + les membres ajoutés « suivi » (MembresExternes, relu à chaque fois). */
    fun reglages(c: Context): SuiviExterne.Reglages? = (reglages ?: try {
        SuiviExterne.lireReglages(c.assets.open(ASSET).use { it.readBytes() }).also { reglages = it }
    } catch (_: Exception) { null })?.let { r ->
        SuiviExterne.Reglages(r.titreProjet, r.lecteurs, r.membresSuivis, r.marqueur, r.attentePour, r.fichierAttente, r.titresExclus,
            com.jarvis.jaiview.porte.MembresAjoutes.notifier(MembresExternes.etat(c), r.notifierMembres), r.reglesPasserelle)
    }

    /**
     * Posé par la série jarvis (ligne vers API Gateway) : envoie la trame « declencheur », rend la réponse « reveil » brute
     * ou null. Null (série jaivu, ligne coupée) = repli.
     */
    @Volatile var passerelle: ((trame: String, id: String, attenteS: Long) -> String?)? = null
    private const val ATTENTE_S = 5L
    private val fil = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val rnd = java.security.SecureRandom()

    /** Après CHAQUE réponse de la porte : si un projet a bougé, la décision est prise HORS du chemin de la porte. */
    fun avis(ctx: Context, reponse: ByteArray) {
        try {
            val r = reglages(ctx) ?: return
            val a = AvisProjet.de(reponse, r.titresExclus + r.titreProjet) ?: return
            fil.execute { decider(ctx, r, a) }
        } catch (_: Exception) {}
    }

    /** Qui réveiller : API Gateway selon ses règles ; sans réponse à temps, tous les membres permis sauf l'auteur. */
    private fun decider(ctx: Context, r: SuiviExterne.Reglages, a: AvisProjet.Avis) {
        try {
            val id = ByteArray(8).also { rnd.nextBytes(it) }.joinToString("") { "%02x".format(it) }
            val decision = passerelle?.takeIf { r.reglesPasserelle }?.let { p -> p(AvisProjet.trameDeclencheur(id, a), id, ATTENTE_S)?.let { AvisProjet.lireReveil(it, id, a) } }
            val source = if (decision != null) "passerelle" else "repli"
            val pour = decision?.filter { it in r.notifierMembres } ?: AvisProjet.aAvertir(a, r.notifierMembres)
            JournalTerminal.ecrire("suivi", "$ avis ($source) : projet ${JournalTerminal.court(a.projet)}, n° ${a.n}, par ${a.auteur}, pour ${pour.joinToString(", ").ifEmpty { "personne" }}")
            if (pour.isNotEmpty()) Notifs.suivi(ctx, a, pour)
            com.jarvis.jaiview.etat.EtatsJarvis.mesurer("suivi", "ok")
        } catch (e: Exception) {
            JournalTerminal.ecrire("suivi", "$ avis non posé : " + e.javaClass.simpleName)
            com.jarvis.jaiview.etat.EtatsJarvis.mesurer("suivi", "non_depose")
        }
    }
}

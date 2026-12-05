// EtatsVersAiv.kt — lot 1, AD8 (2 déc. 2026). Code neuf.
//
// ADS donne à AIV l'état de chaque app de la famille, pour LA pastille (AV1 : une seule pastille, AIV assemble).
// Une ligne par app : rôle, paquet (pour « Ouvrir »), couleur, et la phrase de ce qui ne va pas (fr/en), tirée du
// catalogue d'ADS (jamais un texte reçu d'ailleurs). Couleur "" = rien de mesuré : AIV dit « pas mesuré », jamais vert.
//
// QUAND : à chaque changement (répartiteur d'EtatsAds, signal reçu d'une app), au démarrage d'ADS, et quand AIV
// signale sa vie (au plus une fois par renvoi_min_secondes). Un relevé identique n'est pas renvoyé avant ce délai.
// Canal : diffusion explicite vers AIV, permission FAMILLE + identité partagée (AIV vérifie que c'est ADS),
// boot_count et elapsed_ms ajoutés par FamilleContrat.envoyer. Désactivé si le catalogue n'a pas « vers_aiv ».
// Contrat côté AIV : aiv-neuf …/coeur/ContratEtatsFamille.kt (mêmes noms, écrits en dur des deux côtés).
package com.jaivu.ads.etat

import android.content.Context
import android.content.Intent
import com.jaivu.ads.BuildConfig
import com.jaivu.ads.core.BootClock
import com.jaivu.ads.core.etat.Couleur
import com.jaivu.ads.guardian.FamilleContrat
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

object EtatsVersAiv {
    const val ACTION = "com.jaivu.ads.action.ETATS_FAMILLE"
    const val EXTRA_ETATS = "etats"
    const val V = 1
    const val TEXTE_MAX = 300

    /** Rôles qu'ADS mesure ou reçoit au sujet d'une AUTRE app ; le reste (ads, termux, outils) compte pour ADS. */
    private val AUTRES = listOf("aiv", "jarvis", "nav", "terminal")

    private val fil = Executors.newSingleThreadExecutor()
    private var dernier: String? = null
    private var dernierMs = 0L

    /** Après un changement : envoie si le relevé a changé. */
    fun apresChangement(c: Context) = planifier(c, force = false)

    /** Démarrage d'ADS, vie d'AIV : renvoie même identique (au plus une fois par renvoi_min_secondes). */
    fun renvoyer(c: Context) = planifier(c, force = true)

    private fun planifier(c: Context, force: Boolean) {
        val app = c.applicationContext
        try { fil.execute { try { envoyer(app, force) } catch (_: Throwable) { } } } catch (_: Exception) { }
    }

    private fun envoyer(c: Context, force: Boolean) {
        val cat = EtatsAds.catalogue(c) ?: return
        val regle = cat.versAiv ?: return
        // Pas de minuterie dans ADS : sans évaluation récente, ses propres mesures paraîtraient « pas mesuré
        // depuis N min » dans la pastille d'AIV (vu le 2 déc. après l'installation d'ADS 3.7, orange à tort).
        // Avant chaque relevé, on mesure donc à nouveau si la dernière évaluation date de plus d'evaluation_secondes.
        val derniere = EtatsAds.derniereEvaluationMs
        if (derniere == 0L || BootClock.elapsedMs() - derniere > cat.evaluationS * 1000L) EtatsAds.evaluerMaintenant(c)
        val texte = releve(c, regle.valideS)
        val t = BootClock.elapsedMs()
        val recent = dernierMs != 0L && t >= dernierMs && t - dernierMs < regle.renvoiMinS * 1000L
        if (texte == dernier && (!force || recent)) return
        dernier = texte; dernierMs = t
        FamilleContrat.envoyer(c, Intent(ACTION).putExtra(EXTRA_ETATS, texte))
    }

    /** JV13 : le relevé pour la porte de lecture, après la même remesure qu'[envoyer] si la dernière évaluation est vieille. */
    fun releveFrais(c: Context): String {
        val cat = EtatsAds.catalogue(c) ?: return ""
        val derniere = EtatsAds.derniereEvaluationMs
        if (derniere == 0L || BootClock.elapsedMs() - derniere > cat.evaluationS * 1000L) EtatsAds.evaluerMaintenant(c)
        return releve(c, cat.versAiv?.valideS ?: 0L)
    }

    /** Le relevé : {"v":1,"valide_s":…,"apps":[{"role","paquet","couleur","fr","en"}…]}. */
    fun releve(c: Context, valideS: Long): String {
        val cat = EtatsAds.catalogue(c) ?: return ""
        val vues = EtatsAds.vues(c)
        val apps = JSONArray()
        fun ligne(role: String, paquet: String, couleur: Couleur?, fr: String, en: String) {
            apps.put(JSONObject().put("role", role).put("paquet", paquet).put("couleur", couleur?.code ?: "")
                .put("fr", fr.take(TEXTE_MAX)).put("en", en.take(TEXTE_MAX)))
        }
        // La phrase : le pire état en défaut (vue d'ADS ou code reçu de l'app) ; vert = pas de phrase.
        fun phrase(role: String?, couleur: Couleur?): Pair<String, String> {
            if (couleur == null) return cat.nonMesure.fr to cat.nonMesure.en
            if (couleur == Couleur.VERT) return "" to ""
            val v = vues.filter { if (role == null) it.def.sujet !in AUTRES else it.def.sujet == role }
                .filter { it.couleur != Couleur.VERT }.maxByOrNull { it.couleur.rang }
            var recu: com.jaivu.ads.core.etat.Texte? = null
            var rangRecu = -1
            if (role != null) for ((code, x) in EtatsAds.recusDe(role)) {
                val t = cat.recus[role]?.get(code)?.nom
                if (x.couleur != Couleur.VERT && t != null && x.couleur.rang > rangRecu) { recu = t; rangRecu = x.couleur.rang }
            }
            val r = recu
            return when {
                r != null && (v == null || rangRecu > v.couleur.rang) -> r.fr to r.en
                v != null -> (v.def.nom.fr + " : " + v.message(cat, "fr")) to (v.def.nom.en + ": " + v.message(cat, "en"))
                else -> cat.nonMesure.fr to cat.nonMesure.en
            }
        }
        val cAds = Couleur.pire(vues.filter { it.def.sujet !in AUTRES }.map { it.couleur })
        phrase(null, cAds).let { (fr, en) -> ligne("ads", c.packageName, cAds, fr, en) }
        val autres = listOf("aiv" to BuildConfig.PAQUET_AIV, "jarvis" to BuildConfig.PAQUET_JARVIS, "nav" to BuildConfig.LIEN_NAVIGATEUR) +
            (if (BuildConfig.PAQUET_TERMINAL.isNotEmpty()) listOf("terminal" to BuildConfig.PAQUET_TERMINAL) else emptyList())
        for ((role, paquet) in autres) {
            val couleur = EtatsAds.couleurAutre(c, role)
            phrase(role, couleur).let { (fr, en) -> ligne(role, paquet, couleur, fr, en) }
        }
        return JSONObject().put("v", V).put("valide_s", valideS).put("apps", apps).toString()
    }
}

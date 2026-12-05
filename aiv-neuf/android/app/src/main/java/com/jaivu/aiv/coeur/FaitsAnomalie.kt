package com.jaivu.aiv.coeur

/**
 * PA03 (P1 v0.6, 4.17) : les FAITS qu'une fenêtre d'anomalie doit dire, tirés d'un groupe du moteur.
 * Données seulement : les mots (fr, en) sont à l'écran (AP35, PA01). Un fait absent vaut null ET son nom
 * est dans [inconnus], pour que l'écran écrive « inconnu » au lieu de se taire.
 * Jamais de texte d'écran d'une autre app, jamais de chemin d'URL : le sujet du groupe n'en contient pas.
 *
 * Exemple réel (anomalie 128 du 27 nov., rejouée) : Firefox, RECORD_AUDIO, accès à 20:08:01 (heure locale),
 * 0,135 s AVANT l'ouverture d'un échange TCP vers 34.54.185.247:443, accès de 10,091 s, app à l'écran.
 */
data class FaitsAnomalie(
    val regle: String,
    val paquet: String,
    /** Opération AppOps (« RECORD_AUDIO »…) ; l'écran la dit en mots (« le micro »). */
    val acces: String?,
    /** Heure de l'accès (ou, à défaut, de l'événement qui a fait sonner), en ms UTC. */
    val heureUtcMs: Long?,
    /** Vrai si [heureUtcMs] est l'heure de l'accès lui-même ; faux si c'est celle du relevé. */
    val heureEstCelleDeLAcces: Boolean,
    /** Écart exact en ms, toujours positif ; le sens est dans [sens]. */
    val ecartMs: Long?,
    val sens: Sens?,
    /** Nom de domaine si connu (SNI ou DNS), sinon null : l'écran montre alors [adresse]. */
    val nomDomaine: String?,
    /** Adresse IP de la destination si le nom n'est pas connu. */
    val adresse: String?,
    val port: Int?,
    val protocole: String?,
    val fois: Int,
    val premierUtcMs: Long,
    val dernierUtcMs: Long,
    val dureeAccesMs: Long?,
    /** État AppOps de l'app à l'accès (« top » = à l'écran ; « fg » = premier plan sans écran ; « bg » = arrière-plan…). */
    val etatApp: String?,
    /** Ce qui a changé dans l'identité de l'app depuis le groupe précédent de la même app et de la même règle ; vide = rien. */
    val changements: List<Changement>,
    val preuves: List<Long>,
    /** Noms des faits manquants, dans l'ordre de [NOMS_FAITS]. */
    val inconnus: List<String>
) {
    enum class Sens { AVANT, APRES, MEME_INSTANT }

    sealed class Changement {
        data class Version(val avant: Long, val apres: Long) : Changement()
        data class Signataire(val avant: String?, val apres: String?) : Changement()
        data class Reinstallation(val avantMs: Long, val apresMs: Long) : Changement()
        /** Le groupe précédent n'avait pas d'identité relevée, ou celui-ci n'en a pas : on ne peut pas comparer. */
        object NonComparable : Changement()
    }

    companion object {
        const val F_ACCES = "acces"
        const val F_HEURE = "heure"
        const val F_ECART = "ecart"
        const val F_DESTINATION = "destination"
        const val F_PROTOCOLE = "protocole"
        const val F_DUREE = "duree"
        const val F_ETAT_APP = "etat_app"
        const val F_IDENTITE = "identite"
        val NOMS_FAITS = listOf(F_ACCES, F_HEURE, F_ECART, F_DESTINATION, F_PROTOCOLE, F_DUREE, F_ETAT_APP, F_IDENTITE)

        private val IPV4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")
        private val OP = Regex("^[A-Z][A-Z0-9_]{1,59}$")

        /** Sujet « OP hôte:port PROTO » (règle accès + réseau) → (op, hôte, port, proto). Hôte « ? » = inconnu. */
        internal fun lireSujet(sujet: String, avecOp: Boolean): Quadruple {
            val morceaux = sujet.split(' ')
            var i = 0
            val op = if (avecOp && morceaux.isNotEmpty() && OP.matches(morceaux[0])) morceaux[i++] else null
            val dest = morceaux.getOrNull(i++)
            val proto = morceaux.getOrNull(i)?.takeIf { it != "?" && it.isNotEmpty() }
            var hote: String? = dest
            var port: Int? = null
            if (dest != null) {
                val k = dest.lastIndexOf(':')
                val p = if (k > 0) dest.substring(k + 1).toIntOrNull() else null
                if (p != null && p in 0..65535) { hote = dest.substring(0, k); port = p }
            }
            if (hote == "?" || hote.isNullOrEmpty()) hote = null
            return Quadruple(op, hote, port, proto)
        }

        internal data class Quadruple(val op: String?, val hote: String?, val port: Int?, val proto: String?)

        private fun estAdresse(h: String) = IPV4.matches(h) || h.contains(':')

        /**
         * Les faits d'un groupe. [tous] = les groupes de l'état (pour trouver le groupe PRÉCÉDENT de la même
         * app et de la même règle, et dire ce qui a changé dans son identité).
         */
        fun de(g: GroupeAnomalie, tous: List<GroupeAnomalie>): FaitsAnomalie {
            val accesRegle = g.regle == RAISON_ACCES_SENSIBLE_RESEAU
            val s = if (accesRegle || g.regle == RAISON_ECHECS_RESEAU) lireSujet(g.sujet, accesRegle) else Quadruple(null, null, null, null)
            val p = g.precisions
            val ecart = p?.ecartMs
            val sens = ecart?.let { if (it < 0) Sens.AVANT else if (it > 0) Sens.APRES else Sens.MEME_INSTANT }
            val heureAcces = p?.accesUtcMs
            val heure = heureAcces ?: g.premierUtcMs.takeIf { it > 0L }
            val nom = s.hote?.takeIf { !estAdresse(it) }
            val adresse = s.hote?.takeIf { estAdresse(it) }

            // Groupe précédent : même app, même règle, terminé avant que celui-ci commence.
            val precedent = tous.filter { it !== g && it.regle == g.regle && it.paquet == g.paquet && it.dernierSeq < g.premierSeq }
                .maxByOrNull { it.dernierSeq }
            val changements = ArrayList<Changement>()
            if (precedent != null) {
                val a = precedent.identite; val b = g.identite
                if (a == null || b == null) {
                    if (a != b) changements += Changement.NonComparable
                } else {
                    if (a.versionCode != b.versionCode) changements += Changement.Version(a.versionCode, b.versionCode)
                    if (a.signataire != b.signataire) changements += Changement.Signataire(a.signataire, b.signataire)
                    if (a.premiereInstallMs != b.premiereInstallMs) changements += Changement.Reinstallation(a.premiereInstallMs, b.premiereInstallMs)
                }
            }

            val inconnus = ArrayList<String>()
            if (accesRegle) {
                if (s.op == null) inconnus += F_ACCES
                if (heure == null) inconnus += F_HEURE
                if (ecart == null) inconnus += F_ECART
                if (s.hote == null) inconnus += F_DESTINATION
                if (s.proto == null) inconnus += F_PROTOCOLE
                if (p?.dureeAccesMs == null) inconnus += F_DUREE
                if (p?.etatApp == null) inconnus += F_ETAT_APP
            } else {
                if (heure == null) inconnus += F_HEURE
                if (g.regle == RAISON_ECHECS_RESEAU) {
                    if (s.hote == null) inconnus += F_DESTINATION
                    if (s.proto == null) inconnus += F_PROTOCOLE
                }
            }
            if (g.identite == null) inconnus += F_IDENTITE

            return FaitsAnomalie(
                regle = g.regle, paquet = g.paquet, acces = s.op,
                heureUtcMs = heure, heureEstCelleDeLAcces = heureAcces != null,
                ecartMs = ecart?.let { kotlin.math.abs(it) }, sens = sens,
                nomDomaine = nom, adresse = adresse, port = s.port, protocole = s.proto,
                fois = g.occurrences, premierUtcMs = g.premierUtcMs, dernierUtcMs = g.dernierUtcMs,
                dureeAccesMs = p?.dureeAccesMs, etatApp = p?.etatApp,
                changements = changements, preuves = g.preuves,
                inconnus = NOMS_FAITS.filter { it in inconnus }
            )
        }
    }
}

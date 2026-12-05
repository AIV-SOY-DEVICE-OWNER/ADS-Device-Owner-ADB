package com.jarvis.jaiview.porte

/**
 * Lot 1 du manifeste P1 v0.7 (PA41, PA56 ; proposition 4.21) — logique PURE (JVM, sans Android ni réseau).
 *
 * 1. Le PERMIS DE SÉANCE du chat d'activation de Jaivu. Le site le signe avec SA clé Ed25519 à l'inscription (annexe §4),
 *    dans le champ « seance_guide » de la réponse « inscrit ». Même machinerie que l'annexe §2 :
 *    préfixe ‖ canonique({ v:1, sorte:"seance_guide", inst, emis_utc, expire_utc, plafond }) ‖ "\n" ‖ base64(signature).
 *    Jaivu le VÉRIFIE (clé du site épinglée) avant de le garder, puis l'envoie tel quel au Worker dans « jeton ».
 *    Il ne l'affiche jamais et ne l'écrit dans aucun journal : c'est un billet au porteur (limite écrite en 4.21).
 *    L'heure du téléphone n'est PAS un critère ici (règle d'Erick) : c'est le Worker qui juge l'expiration.
 * 2. Le CODE D'ACHAT lu dans le fragment du lien https://aiv.soy/activer#code=XXXX-XXXX, accepté seulement dans la
 *    forme et l'alphabet du site (sans 0, O, 1, I, L), lus dans la config : rien en dur.
 */
object SeanceGuide {
    const val SORTE = "seance_guide"
    /** Taille maximale du jeton : la même que celle qu'exige lireSeance du Worker (n° 2486, point 3 a). */
    const val TEXTE_MAX = 2000
    const val PLAFOND_MIN = 1L
    const val PLAFOND_MAX = 200L
    private val CLES = setOf("v", "sorte", "inst", "emis_utc", "expire_utc", "plafond")
    private val HEX32 = Regex("^[0-9a-f]{32}$")

    /** Ce que dit un permis vérifié. [texte] est le message signé ENTIER, à renvoyer tel quel ; toString ne le montre pas. */
    class Permis(val inst: String, val emisUtc: Long, val expireUtc: Long, val plafond: Long, val texte: String) {
        override fun toString() = "Permis(inst=$inst, emis_utc=$emisUtc, expire_utc=$expireUtc, plafond=$plafond)"
    }

    /**
     * Vérifie un permis signé par le site : préfixe, signature Ed25519 avec [cleSite], forme canonique unique,
     * clés exactes, inst = [instAttendu] (celui de CETTE inscription), entiers, plafond de 1 à 200, emis < expire.
     * Lève LigneApiGateway.Erreur avec un motif court ; jamais le contenu.
     */
    fun lire(prefixe: String, texte: String, cleSite: ByteArray, instAttendu: String): Permis {
        if (texte.length > TEXTE_MAX) throw LigneApiGateway.Erreur("seance_trop_long")
        val o = LigneApiGateway.lireSigneParSite(prefixe, texte, cleSite, SORTE)
        if (o.keys != CLES) throw LigneApiGateway.Erreur("seance_cles")
        val inst = o["inst"] as? String ?: throw LigneApiGateway.Erreur("seance_inst")
        if (!HEX32.matches(inst) || inst != instAttendu) throw LigneApiGateway.Erreur("seance_inst")
        val emis = o["emis_utc"] as? Long ?: throw LigneApiGateway.Erreur("seance_entier")
        val expire = o["expire_utc"] as? Long ?: throw LigneApiGateway.Erreur("seance_entier")
        val plafond = o["plafond"] as? Long ?: throw LigneApiGateway.Erreur("seance_entier")
        if (emis < 0 || expire <= emis) throw LigneApiGateway.Erreur("seance_duree")
        if (plafond !in PLAFOND_MIN..PLAFOND_MAX) throw LigneApiGateway.Erreur("seance_plafond")
        return Permis(inst, emis, expire, plafond, texte)
    }
}

/**
 * Canal des testeurs (n° 9055, 9096) : le permis « support_testeur », signé par le site à l'inscription d'un téléphone
 * de testeur (champ « support_testeur » de « inscrit »), envoyé tel quel dans « jeton » de POST /support/repondre.
 * Forme (référence JS : site/seance-guide/support-testeur.mjs) :
 *   préfixe ‖ canonique({ v:1, sorte:"support_testeur", inst, emis_utc, expire_utc }) ‖ "\n" ‖ base64(signature).
 * Pas de plafond (ceux du Worker). Billet au porteur de longue durée : jamais montré, jamais journalisé.
 */
object PermisSupport {
    const val SORTE = "support_testeur"
    const val TEXTE_MAX = 2000
    private val CLES = setOf("v", "sorte", "inst", "emis_utc", "expire_utc")
    private val HEX32 = Regex("^[0-9a-f]{32}$")

    class Permis(val inst: String, val emisUtc: Long, val expireUtc: Long, val texte: String) {
        override fun toString() = "PermisSupport(inst=$inst, emis_utc=$emisUtc, expire_utc=$expireUtc)"
    }

    fun lire(prefixe: String, texte: String, cleSite: ByteArray, instAttendu: String): Permis {
        if (texte.length > TEXTE_MAX) throw LigneApiGateway.Erreur("support_trop_long")
        val o = LigneApiGateway.lireSigneParSite(prefixe, texte, cleSite, SORTE)
        if (o.keys != CLES) throw LigneApiGateway.Erreur("support_cles")
        val inst = o["inst"] as? String ?: throw LigneApiGateway.Erreur("support_inst")
        if (!HEX32.matches(inst) || inst != instAttendu) throw LigneApiGateway.Erreur("support_inst")
        val emis = o["emis_utc"] as? Long ?: throw LigneApiGateway.Erreur("support_entier")
        val expire = o["expire_utc"] as? Long ?: throw LigneApiGateway.Erreur("support_entier")
        if (emis < 0 || expire <= emis) throw LigneApiGateway.Erreur("support_duree")
        return Permis(inst, emis, expire, texte)
    }
}

object CodeActivation {
    /** Forme générique, tant que la config ne donne pas l'alphabet du site (comportement d'avant le lot 1). */
    val GENERIQUE = Regex("^[A-Z0-9]{4}-[A-Z0-9]{4}$")
    private val ALPHABET_PERMIS = Regex("^[A-Z0-9]{10,36}$")
    private val FORME_PERMISE = Regex("^[X-]{3,40}$")

    /**
     * La règle du code : [forme] (ex. « XXXX-XXXX », X = un caractère de l'alphabet) et [alphabet] (ex. lettres et chiffres
     * sans 0, O, 1, I, L), lus dans apigateway.json. Si l'une manque ou est mal formée : la forme générique d'avant.
     */
    fun regle(forme: String?, alphabet: String?): Regex {
        if (forme == null || alphabet == null || !FORME_PERMISE.matches(forme) || !forme.contains('X')) return GENERIQUE
        if (!ALPHABET_PERMIS.matches(alphabet) || alphabet.toSet().size != alphabet.length) return GENERIQUE
        val classe = "[" + alphabet + "]"
        return Regex("^" + forme.map { if (it == 'X') classe else "-" }.joinToString("") + "$")
    }

    /** Le code tiré du fragment « code=XXXX-XXXX » (majuscules, espaces retirés), ou null s'il ne suit pas la règle. */
    fun lireFragment(fragment: String?, regle: Regex): String? {
        val f = fragment ?: return null
        if (f.length > 64 || !f.startsWith("code=")) return null
        val code = f.removePrefix("code=").trim().uppercase()
        return code.takeIf { regle.matches(it) }
    }
}

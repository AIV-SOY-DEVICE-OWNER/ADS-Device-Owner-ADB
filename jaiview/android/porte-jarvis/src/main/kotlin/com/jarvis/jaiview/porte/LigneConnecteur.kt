package com.jarvis.jaiview.porte

import com.jaivu.porte.Json
import java.security.MessageDigest
import java.util.Base64

/**
 * Connecteurs claude.ai « adresse signée » (0.17.2, conception d'Erick du 25 nov.) — logique PURE (JVM, sans Android),
 * éprouvée octet pour octet contre le connecteur Python (porte-jarvis/donnees-epreuves/vecteur-connecteur.json).
 *  - identifiant : `idOctets` aléatoires en base64url sans remplissage ; il n'est JAMAIS mis dans une ligne ;
 *  - ligne : JSON canonique {empreinte, etat, genre, nom, portee, utc, v} (empreinte = SHA-256 hex de l'identifiant) ;
 *  - signé : préfixe + octets UTF-8 de la ligne, par la clé de propriétaire d'Erick (Keystore, après son pouce) ;
 *  - message déposé par la porte : marqueur \n ligne \n signature(base64).
 * Révoquer = une NOUVELLE ligne (état révoqué) ; rien n'est jamais effacé.
 * AG04 (manifeste v0.5b, AG.8) : la ligne peut porter en plus « membre » = le membre au nom duquel la porte agit.
 * Une ligne sans « membre » (signée avant AG04) vaut pour le membre de la config ([Reglages.membre]) : rien à re-signer.
 * AG16 (annexe apigateway v0.3 §10) : la ligne peut porter « github » = [{depot, droit}], choisi par Erick à la création.
 * Absent ou vide = AUCUN accès GitHub. Jamais écrit vide : sans accès, les octets restent ceux d'avant AG16.
 * Un accès peut porter « compte » (absent = compte principal de la config) et « branches » (préfixes permis en écriture).
 * La ligne peut porter « persona » : le texte donné à l'agent par son connecteur. Absent = aucun persona.
 */
object LigneConnecteur {
    class Reglages(
        val titreProjet: String, val membre: String, val marqueur: String, val prefixeSignature: String, val genre: String,
        val etatActif: String, val etatRevoque: String, val portee: String, val idOctets: Int, val nomMax: Int, val baseUrl: String,
        val pressePapiersS: Int, val empreinteAffichee: Int,
        /** Compte GitHub d'un dépôt nommé sans compte, et d'un accès sans « compte ». */
        val githubComptePrincipal: String = "",
        /** Dépôts GitHub qu'une ligne peut nommer, sous la forme « compte/dépôt » ; vide = aucun accès possible. */
        val githubDepots: List<String> = emptyList(),
        /** Longueur maximale du persona ; 0 = aucun persona possible. */
        val personaMax: Int = 0,
    )

    /**
     * AG16 : un accès GitHub d'un connecteur. [droit] ∈ [DROITS] :
     * « lecture » (lire, jeton de clone) ; « branches » (lecture + github_deposer, sur les branches que le SITE permet) ;
     * « ecriture » (tout, y compris github_ecrire).
     * [branches] : préfixes de branche permis en écriture ; vide = la règle du site.
     */
    data class Acces(val compte: String, val depot: String, val droit: String, val branches: List<String> = emptyList()) {
        val qualifie get() = "$compte/$depot"
    }

    const val LECTURE = "lecture"
    const val BRANCHES = "branches"
    const val ECRITURE = "ecriture"
    val DROITS = setOf(LECTURE, BRANCHES, ECRITURE)
    private val DEPOT = Regex("^[A-Za-z0-9._-]{1,100}$")
    private val COMPTE = Regex("^[A-Za-z0-9-]{1,39}$")
    private val PREFIXE = Regex("^[A-Za-z0-9._/-]{1,100}$")
    /** Séparateurs de ligne et de paragraphe Unicode : refusés dans un nom et dans un persona. */
    private val SEPARATEURS = setOf(Char(0x2028), Char(0x2029))

    class Erreur(val motif: String) : Exception(motif)

    /** « compte/dépôt » (comme dans [Reglages.githubDepots]) → le compte. */
    fun compteDe(qualifie: String): String = qualifie.substringBefore('/')

    /** « compte/dépôt » → le dépôt. */
    fun depotDe(qualifie: String): String = qualifie.substringAfter('/')

    private fun qualifier(principal: String, nom: String): String? {
        val compte = if ('/' in nom) nom.substringBefore('/') else principal
        val depot = nom.substringAfter('/')
        return if (COMPTE.matches(compte) && DEPOT.matches(depot)) "$compte/$depot" else null
    }

    @Suppress("UNCHECKED_CAST")
    /** 0.18.0 : [baseUrl] vient de la config d'hébergement (hors asset) ; null = lue dans le fichier (ancien format). */
    fun lireReglages(octets: ByteArray, baseUrl: String? = null): Reglages {
        val o = Json.lire(Json.utf8(octets), true, 8) as? Map<String, Any?> ?: throw Erreur("forme")
        fun s(k: String) = (o[k] as? String)?.takeIf { it.isNotEmpty() } ?: throw Erreur(k)
        fun n(k: String, mini: Long, maxi: Long) = ((o[k] as? Long)?.takeIf { it in mini..maxi } ?: throw Erreur(k)).toInt()
        if (o["schema"] != "jarvis-connecteurs/1") throw Erreur("schema")
        if (baseUrl != null && o.containsKey("base_url")) throw Erreur("base_url_en_double")
        val base = baseUrl?.takeIf { it.isNotEmpty() } ?: s("base_url")
        if (!base.startsWith("https://") || !base.endsWith("/")) throw Erreur("base_url")
        val m = s("marqueur"); if (m.contains('\n')) throw Erreur("marqueur")
        val principal = if (o.containsKey("github_compte_principal")) s("github_compte_principal").also { if (!COMPTE.matches(it)) throw Erreur("github_compte_principal") } else ""
        val depots = if (o.containsKey("github_depots")) (o["github_depots"] as? List<*>)?.map { d -> (d as? String)?.let { qualifier(principal, it) } ?: throw Erreur("github_depots") }
            ?.takeIf { it.toSet().size == it.size } ?: throw Erreur("github_depots") else emptyList()
        val personaMax = if (o.containsKey("persona_max")) n("persona_max", 0, 4000) else 0
        return Reglages(s("titre_projet"), s("membre"), m, s("prefixe_signature"), s("genre"), s("etat_actif"), s("etat_revoque"),
            s("portee"), n("id_octets", 16, 64), n("nom_max", 1, 80), base, n("presse_papiers_s", 5, 600), n("empreinte_affichee", 4, 64),
            principal, depots, personaMax)
    }

    /** Identifiant neuf (≥ 128 bits) : `remplir` reçoit le tableau à remplir (SecureRandom dans l'app). */
    fun nouvelId(r: Reglages, remplir: (ByteArray) -> Unit): String {
        val b = ByteArray(r.idOctets); remplir(b)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b).also { b.fill(0) }
    }

    fun empreinte(id: String): String =
        MessageDigest.getInstance("SHA-256").digest(id.toByteArray(Charsets.US_ASCII)).joinToString("") { "%02x".format(it) }

    /** Nom affichable : une ligne, sans caractère de contrôle, bords nets, borné. */
    fun nomValide(r: Reglages, nom: String): Boolean =
        nom.isNotEmpty() && nom.length <= r.nomMax && nom == nom.trim() && nom.none { Character.isISOControl(it) || it in SEPARATEURS } &&
            nom.codePoints().allMatch { Character.isDefined(it) && Character.getType(it) != Character.SURROGATE.toInt() }

    /** Persona : vide permis ; au plus [Reglages.personaMax] caractères ; aucun caractère de contrôle sauf le retour à la ligne. */
    fun personaValide(r: Reglages, texte: String): Boolean =
        texte.length <= r.personaMax && texte.none { (Character.isISOControl(it) && it != '\n') || it in SEPARATEURS } &&
            texte.codePoints().allMatch { Character.isDefined(it) && Character.getType(it) != Character.SURROGATE.toInt() }

    private val MEMBRE = Regex("^[a-z][a-z0-9-]{1,39}$")

    fun membreValide(m: String): Boolean = MEMBRE.matches(m)

    private fun prefixeValide(p: String) = PREFIXE.matches(p) && p.split('/').none { it == "." || it == ".." } && !p.startsWith("/")

    /**
     * Accès valides : dépôts de la config, droits connus, préfixes de branche bien formés et sans doublon, un seul accès par dépôt.
     * Rend la liste triée : compte principal d'abord, puis par compte et par dépôt.
     */
    fun accesValides(r: Reglages, github: List<Acces>): List<Acces> {
        for (a in github) {
            if (a.qualifie !in r.githubDepots) throw Erreur("github_depot")
            if (a.droit !in DROITS) throw Erreur("github_droit")
            if (!a.branches.all(::prefixeValide) || a.branches.toSet().size != a.branches.size) throw Erreur("github_branches")
        }
        if (github.map { it.qualifie }.toSet().size != github.size) throw Erreur("github_doublon")
        return github.sortedWith(compareBy({ if (it.compte == r.githubComptePrincipal) "" else it.compte }, { it.depot }))
    }

    /**
     * [membre] null = ligne d'avant AG04 (sans le champ) ; sinon le champ « membre » est signé avec le reste.
     * [github] null ou vide = aucun accès : le champ n'est PAS écrit (mêmes octets qu'avant AG16).
     * [persona] null ou vide = le champ n'est PAS écrit.
     */
    fun ligne(r: Reglages, nom: String, empreinte: String, actif: Boolean, utc: Long, membre: String? = null, github: List<Acces>? = null,
              persona: String? = null): String {
        if (!nomValide(r, nom)) throw Erreur("nom_invalide")
        if (!Regex("^[0-9a-f]{64}$").matches(empreinte)) throw Erreur("empreinte_invalide")
        if (membre != null && !membreValide(membre)) throw Erreur("membre_invalide")
        if (persona != null && !personaValide(r, persona)) throw Erreur("persona_invalide")
        val acces = accesValides(r, github.orEmpty())
        val d = linkedMapOf<String, Any?>("empreinte" to empreinte, "etat" to (if (actif) r.etatActif else r.etatRevoque),
            "genre" to r.genre, "nom" to nom, "portee" to r.portee, "utc" to utc, "v" to 1L)
        if (membre != null) d["membre"] = membre
        if (acces.isNotEmpty()) d["github"] = acces.map { a ->
            linkedMapOf<String, Any?>("depot" to a.depot, "droit" to a.droit).apply {
                if (a.compte != r.githubComptePrincipal) put("compte", a.compte)
                if (a.branches.isNotEmpty()) put("branches", a.branches)
            }
        }
        if (!persona.isNullOrEmpty()) d["persona"] = persona
        return Json.canonique(d)
    }

    fun octetsASigner(r: Reglages, ligne: String): ByteArray = Json.versUtf8(r.prefixeSignature) + Json.versUtf8(ligne)

    fun message(r: Reglages, ligne: String, signature: ByteArray): String =
        r.marqueur + "\n" + ligne + "\n" + Base64.getEncoder().encodeToString(signature)

    fun url(r: Reglages, id: String): String = r.baseUrl + id

    /** Une ligne lue dans le projet (sans vérifier la signature : c'est le connecteur qui fait foi). Null si ce n'en est pas une. */
    class Lue(val nom: String, val empreinte: String, val actif: Boolean, val utc: Long, val membre: String,
              /** AG16 : vide si le champ est absent ou vide (aucun accès). */
              val github: List<Acces> = emptyList(),
              /** Vide si le champ est absent. */
              val persona: String = "")

    @Suppress("UNCHECKED_CAST")
    fun lire(r: Reglages, texte: String): Lue? = try {
        require(texte.startsWith(r.marqueur + "\n"))
        val p = texte.substring(r.marqueur.length + 1).split('\n'); require(p.size == 2)
        val o = Json.lire(p[0], true, 4) as Map<String, Any?>
        require(o["genre"] == r.genre && o["v"] == 1L)
        require((o.keys - "membre" - "github" - "persona") == setOf("empreinte", "etat", "genre", "nom", "portee", "utc", "v"))
        val membre = if (o.containsKey("membre")) (o["membre"] as String).also { require(membreValide(it)) } else r.membre
        val github = if (o.containsKey("github")) (o["github"] as List<*>).map { e ->
            val x = e as Map<String, Any?>; require((x.keys - "compte" - "branches") == setOf("depot", "droit"))
            val compte = if (x.containsKey("compte")) (x["compte"] as String).also { require(it != r.githubComptePrincipal) } else r.githubComptePrincipal
            val branches = if (x.containsKey("branches")) (x["branches"] as List<*>).map { it as String }.also { require(it.isNotEmpty()) } else emptyList()
            Acces(compte, x["depot"] as String, x["droit"] as String, branches)
        }.let { l -> accesValides(r, l).also { require(it == l) } } else emptyList()
        val persona = if (o.containsKey("persona")) (o["persona"] as String).also { require(it.isNotEmpty() && personaValide(r, it)) } else ""
        Lue(o["nom"] as String, (o["empreinte"] as String).also { require(Regex("^[0-9a-f]{64}$").matches(it)) },
            when (o["etat"]) { r.etatActif -> true; r.etatRevoque -> false; else -> throw Erreur("etat") }, o["utc"] as Long, membre, github, persona)
    } catch (_: Exception) { null }
}

// ChaineJournal.kt — l'intégrité du journal local : empreintes en chaîne + sceaux.
//
// LA DÉCISION (Erick, 22 nov. 2026, « option 2 »)
// Le journal n'est plus chiffré ligne par ligne. Chaque ligne chiffrée coûtait une
// opération dans la puce StrongBox (~0,2 s) : 4 min 39 s pour relire 1356 lignes, et
// une collecte saturée dès que Firefox naviguait. Les applis et les adresses réseau ne
// sont pas de la vie privée (décision du 22 nov.), et Android chiffre déjà le stockage.
// Ce qui reste indispensable, c'est la PREUVE : une ligne retouchée, retirée ou
// déplacée doit se voir.
//
// LE FORMAT D'UN SEGMENT (texte, une entrée par ligne, '\n' final)
//     C1 <ligne JSONL du journal>
//     K1 <n> <empreinte hex64> <hmac base64>
// * `C1` : une ligne du journal, EN CLAIR.
// * L'empreinte en chaîne : h0 = SHA-256("aiv-chaine/1|" + nom du segment), puis
//   h(i) = SHA-256(h(i-1) || octets UTF-8 de la ligne i). Calcul logiciel, quelques µs.
// * `K1` : un SCEAU. `n` = nombre de lignes C1 depuis le début du segment ; l'empreinte
//   = h(n) ; le HMAC porte sur "aiv-sceau/1|<segment>|<n>|<hex>", par une clé du
//   Keystore NON EXPORTABLE (TEE). Sans la clé, on ne peut pas forger de sceau.
// * Un sceau tous les `journal_sceau_lignes` lignes, ou après `journal_sceau_ms`.
//
// CE QUE ÇA DÉTECTE : une ligne modifiée, retirée, insérée ou déplacée AVANT le
// dernier sceau ; un sceau forgé ; un sceau copié d'un autre segment.
// CE QUE ÇA NE DÉTECTE PAS (dit franchement) : la suppression d'un segment entier, et
// la retouche des lignes écrites après le dernier sceau (au plus quelques dizaines,
// au plus une minute). Elles sont comptées « non scellées », jamais cachées.
//
// RIEN ICI N'IMPORTE ANDROID : le calcul du HMAC est passé en paramètre.
package com.jaivu.aiv.coeur

import java.security.MessageDigest

/** Nature d'une ligne d'un segment, après analyse. */
enum class GenreLigne {
    /** Ligne C1 couverte par un sceau valide. */
    VALIDE,

    /** Ligne C1 après le dernier sceau : pas encore prouvable. */
    NON_SCELLEE,

    /** Ligne C1 dont la fenêtre de sceau ne correspond pas : retouche, retrait ou ajout. */
    ALTEREE,

    /** Ancien format (bloc chiffré AES-GCM, base64), à migrer. */
    ANCIENNE,

    /** Sceau K1 (lu, quelle que soit sa validité). */
    SCEAU,

    /** Ni C1, ni K1, ni ancien format : illisible. */
    INCONNUE
}

/** Une ligne analysée : sa position exacte, ses octets bruts, sa nature, son JSON. */
class LigneAnalysee(
    val decalage: Long,
    val longueur: Int,
    val brut: ByteArray,
    var genre: GenreLigne,
    /** Contenu JSONL pour C1, texte base64 pour ANCIENNE, sinon null. */
    val contenu: String?
)

/** Bilan d'un segment : les lignes, les compteurs, et l'état de chaîne à la fin. */
class AnalyseSegment(
    val lignes: List<LigneAnalysee>,
    val empreinteFinale: ByteArray,
    val nombreC1: Long,
    val depuisSceau: Int,
    val sceauxFaux: Int
) {
    fun compte(genre: GenreLigne): Int = lignes.count { it.genre == genre }

    /** Vrai si le segment doit être réécrit (migration, quarantaine, ou rien à prouver). */
    fun aReparer(): Boolean = lignes.any {
        it.genre == GenreLigne.ALTEREE || it.genre == GenreLigne.ANCIENNE || it.genre == GenreLigne.INCONNUE
    } || sceauxFaux > 0
}

object ChaineJournal {
    const val PREFIXE_LIGNE = "C1 "
    const val PREFIXE_SCEAU = "K1 "
    private const val DOMAINE_CHAINE = "aiv-chaine/1|"
    private const val DOMAINE_SCEAU = "aiv-sceau/1|"
    private val HEX64 = Regex("^[0-9a-f]{64}$")
    private val BASE64 = Regex("^[A-Za-z0-9+/]+={0,2}$")

    fun origine(segment: String): ByteArray = sha256((DOMAINE_CHAINE + segment).toByteArray(Charsets.UTF_8))

    fun suivant(precedente: ByteArray, json: String): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(precedente)
        md.update(json.toByteArray(Charsets.UTF_8))
        return md.digest()
    }

    fun messageSceau(segment: String, n: Long, empreinteHex: String): ByteArray =
        (DOMAINE_SCEAU + segment + "|" + n + "|" + empreinteHex).toByteArray(Charsets.UTF_8)

    /** Une ligne C1 prête à écrire. Refuse une ligne vide ou multi-lignes. */
    fun ligne(json: String): String {
        require(json.isNotEmpty() && json.indexOf('\n') < 0 && json.indexOf('\r') < 0) { "ligne invalide" }
        return PREFIXE_LIGNE + json + "\n"
    }

    /** Un sceau prêt à écrire. `mac` calcule le HMAC (Keystore sur l'appareil). */
    fun sceau(segment: String, n: Long, empreinte: ByteArray, mac: (ByteArray) -> ByteArray): String {
        val hexa = hex(empreinte)
        val tag = java.util.Base64.getEncoder().encodeToString(mac(messageSceau(segment, n, hexa)))
        return PREFIXE_SCEAU + n + " " + hexa + " " + tag + "\n"
    }

    /**
     * Analyse un segment. `verifier(message, tag)` rend vrai si le tag est le bon HMAC.
     * Ne lève jamais : une ligne qu'on ne comprend pas est INCONNUE.
     */
    fun analyser(segment: String, bruts: List<ByteArray>, verifier: (ByteArray, ByteArray) -> Boolean): AnalyseSegment {
        val sortie = ArrayList<LigneAnalysee>(bruts.size)
        var h = origine(segment)
        var n = 0L
        var sceauxFaux = 0
        val fenetre = ArrayList<LigneAnalysee>()
        var decalage = 0L
        for (brut in bruts) {
            val texte = String(brut, Charsets.UTF_8).removeSuffix("\n").removeSuffix("\r")
            val pos = decalage
            decalage += brut.size
            if (texte.isBlank()) continue
            when {
                texte.startsWith(PREFIXE_LIGNE) -> {
                    val json = texte.substring(PREFIXE_LIGNE.length)
                    if (json.isEmpty()) {
                        sortie.add(LigneAnalysee(pos, brut.size, brut, GenreLigne.INCONNUE, null))
                    } else {
                        h = suivant(h, json)
                        n += 1
                        val l = LigneAnalysee(pos, brut.size, brut, GenreLigne.NON_SCELLEE, json)
                        sortie.add(l)
                        fenetre.add(l)
                    }
                }
                texte.startsWith(PREFIXE_SCEAU) -> {
                    sortie.add(LigneAnalysee(pos, brut.size, brut, GenreLigne.SCEAU, null))
                    val parties = texte.substring(PREFIXE_SCEAU.length).split(' ')
                    val nSceau = parties.getOrNull(0)?.toLongOrNull()
                    val hexSceau = parties.getOrNull(1)
                    val tag = try {
                        parties.getOrNull(2)?.let { java.util.Base64.getDecoder().decode(it) }
                    } catch (_: IllegalArgumentException) {
                        null
                    }
                    val authentique = parties.size == 3 && nSceau != null && nSceau >= 0 &&
                        hexSceau != null && HEX64.matches(hexSceau) && tag != null &&
                        try { verifier(messageSceau(segment, nSceau, hexSceau), tag) } catch (_: Exception) { false }
                    if (!authentique) {
                        // Sceau forgé ou abîmé : la fenêtre n'est pas prouvée.
                        sceauxFaux += 1
                        for (l in fenetre) l.genre = GenreLigne.ALTEREE
                        fenetre.clear()
                    } else if (nSceau == n && hexSceau == hex(h)) {
                        for (l in fenetre) l.genre = GenreLigne.VALIDE
                        fenetre.clear()
                    } else {
                        // Sceau authentique mais la chaîne ne colle pas : la fenêtre a été
                        // retouchée. On se recale sur le sceau, qui, lui, est prouvé.
                        for (l in fenetre) l.genre = GenreLigne.ALTEREE
                        fenetre.clear()
                        h = deHex(hexSceau!!)
                        n = nSceau!!
                    }
                }
                BASE64.matches(texte) ->
                    sortie.add(LigneAnalysee(pos, brut.size, brut, GenreLigne.ANCIENNE, texte))
                else ->
                    sortie.add(LigneAnalysee(pos, brut.size, brut, GenreLigne.INCONNUE, null))
            }
        }
        return AnalyseSegment(sortie, h, n, fenetre.size, sceauxFaux)
    }

    /**
     * Contenu complet d'un segment reconstruit : les lignes données, chaînées depuis
     * l'origine, un sceau tous les `sceauLignes` et un sceau final.
     */
    fun reconstruire(segment: String, jsons: List<String>, sceauLignes: Int, mac: (ByteArray) -> ByteArray): String {
        val sb = StringBuilder()
        var h = origine(segment)
        var n = 0L
        var depuis = 0
        for (json in jsons) {
            sb.append(ligne(json))
            h = suivant(h, json)
            n += 1
            depuis += 1
            if (depuis >= sceauLignes) {
                sb.append(sceau(segment, n, h, mac))
                depuis = 0
            }
        }
        if (depuis > 0) sb.append(sceau(segment, n, h, mac))
        return sb.toString()
    }

    fun hex(octets: ByteArray): String {
        val sb = StringBuilder(octets.size * 2)
        for (b in octets) {
            val v = b.toInt() and 0xff
            sb.append("0123456789abcdef"[v ushr 4]).append("0123456789abcdef"[v and 0xf])
        }
        return sb.toString()
    }

    private fun deHex(s: String): ByteArray = ByteArray(s.length / 2) { i ->
        ((Character.digit(s[2 * i], 16) shl 4) or Character.digit(s[2 * i + 1], 16)).toByte()
    }

    private fun sha256(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)
}

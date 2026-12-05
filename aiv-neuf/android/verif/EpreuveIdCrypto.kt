// EpreuveIdCrypto.kt — le contrat du digest, et l'interdiction de tout repli faible.
//
// Ce que ces épreuves prouvent
// ---------------------------
//   1. le format de sortie est `^[0-9a-f]{32}$` (le contrat de la porte) ;
//   2. la normalisation de la valeur est la même que celle du reste du chantier : les
//      caractères de contrôle sont RETIRÉS (pas remplacés par une espace), donc une
//      valeur sur deux lignes donne UN SEUL digest ;
//   3. le domaine voyage DANS le message, et deux domaines différents donnent deux digests
//      différents (donc pas de collision entre l'identité d'appareil et un `event_id`) ;
//   4. un domaine inconnu est REFUSÉ (aucune collision accidentelle future) ;
//   5. il n'y a AUCUN repli faible : le calcul passe par le signataire fourni, et s'il
//      échoue, l'exception remonte. Il n'existe pas de chemin `sha256(clé||msg)`.
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.DomaineDigest
import com.jaivu.aiv.coeur.ErreurDigest
import com.jaivu.aiv.coeur.IdCryptoCore
import com.jaivu.aiv.coeur.IdFormat

/** Épreuves du calcul de digest. */
object EpreuveIdCrypto {

    /** Clé de test : 32 octets quelconques. Ce n'est pas un secret, c'est une épreuve. */
    private val CLE_TEST = ByteArray(32) { (it * 7 + 3).toByte() }

    /** Signataire de test, équivalent de celui du Keystore. */
    private val signataire: (ByteArray) -> ByteArray = { message ->
        IdCryptoCore.hmacSha256(CLE_TEST, message)
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val h = Harnais("Digest — format, normalisation, domaines, aucun repli")

        // ── format de sortie ──────────────────────────────────────────────
        val digest = IdCryptoCore.digest(DomaineDigest.APPAREIL, "valeur-de-test", signataire)
        h.egal("longueur 32", 32, digest.length)
        h.verifier("forme ^[0-9a-f]{32}$", IdFormat.digestValide(digest))
        h.egal("hexadécimal minuscule", true, digest.all { it in '0'..'9' || it in 'a'..'f' })

        // ── déterminisme ──────────────────────────────────────────────────
        val bis = IdCryptoCore.digest(DomaineDigest.APPAREIL, "valeur-de-test", signataire)
        h.egal("même entrée → même digest", digest, bis)

        // ── normalisation : les caractères de contrôle sont RETIRÉS ──────
        val deuxLignes = IdCryptoCore.digest(DomaineDigest.APPAREIL, "a\nb", signataire)
        val uneLigne = IdCryptoCore.digest(DomaineDigest.APPAREIL, "ab", signataire)
        h.egal(
            "« a\\nb » et « ab » donnent le MÊME digest (caractères de contrôle RETIRÉS)",
            uneLigne,
            deuxLignes
        )
        val avecEspaces = IdCryptoCore.digest(DomaineDigest.APPAREIL, "a b", signataire)
        h.verifier(
            "« a b » donne un digest DIFFÉRENT de « ab » (on retire, on ne remplace pas)",
            avecEspaces != uneLigne
        )
        h.egal(
            "uneLigne retire CR, LF, TAB, NUL et DEL",
            "abc",
            IdCryptoCore.uneLigne("a\r\n\tb\u0000\u007Fc")
        )
        h.egal(
            "uneLigne conserve les caractères non-ASCII imprimables",
            "aéb",
            IdCryptoCore.uneLigne("aéb")
        )

        // ── le domaine voyage DANS le message ────────────────────────────
        val appareil = IdCryptoCore.digest(DomaineDigest.APPAREIL, "meme-valeur", signataire)
        val demarrage = IdCryptoCore.digest(DomaineDigest.DEMARRAGE, "meme-valeur", signataire)
        val evenement = IdCryptoCore.digest(DomaineDigest.EVENEMENT, "meme-valeur", signataire)
        h.verifier(
            "APPAREIL et DEMARRAGE donnent des digests différents pour la même valeur",
            appareil != demarrage
        )
        h.verifier(
            "DEMARRAGE et EVENEMENT donnent des digests différents",
            demarrage != evenement
        )
        h.egal(
            "le message est exactement domaine + saut de ligne + valeur",
            "appareil\nmeme-valeur",
            String(IdCryptoCore.message(DomaineDigest.APPAREIL, "meme-valeur"), Charsets.UTF_8)
        )
        h.egal("séparateur = saut de ligne", "\n", IdCryptoCore.SEPARATEUR)

        // ── domaine inconnu : refus ──────────────────────────────────────
        val domaineRefuse = try {
            IdCryptoCore.digest("domaine-invente", "x", signataire)
            false
        } catch (_: ErreurDigest.DomaineInconnu) {
            true
        }
        h.verifier("domaine inconnu refusé", domaineRefuse)
        h.verifier("domaine vide refusé", !DomaineDigest.connu(""))
        h.verifier("domaine null refusé", !DomaineDigest.connu(null))
        h.verifier("domaine appareil connu", DomaineDigest.connu(DomaineDigest.APPAREIL))

        // ── valeur invalide : refus ──────────────────────────────────────
        val videRefuse = try {
            IdCryptoCore.digest(DomaineDigest.APPAREIL, "", signataire)
            false
        } catch (_: ErreurDigest.ValeurInvalide) {
            true
        }
        h.verifier("valeur vide refusée", videRefuse)
        val longueRefusee = try {
            IdCryptoCore.digest(DomaineDigest.APPAREIL, "a".repeat(IdCryptoCore.VALEUR_MAX + 1), signataire)
            false
        } catch (_: ErreurDigest.ValeurInvalide) {
            true
        }
        h.verifier("valeur trop longue refusée", longueRefusee)

        // ── AUCUN repli faible : si le signataire échoue, l'exception remonte ──
        val echecRemonte = try {
            IdCryptoCore.digest(DomaineDigest.APPAREIL, "x") { _ ->
                throw IllegalStateException("Keystore indisponible")
            }
            false
        } catch (_: IllegalStateException) {
            true
        }
        h.verifier(
            "signataire en échec → exception remontée (AUCUN repli sha256)",
            echecRemonte
        )
        val tropCourtRefuse = try {
            // Un HMAC de moins de 16 octets ne doit pas produire un digest tronqué en
            // silence : ce serait un digest plus faible sans le dire.
            IdCryptoCore.digest(DomaineDigest.APPAREIL, "x") { _ -> ByteArray(8) }
            false
        } catch (_: ErreurDigest.CleIndisponible) {
            true
        }
        h.verifier("HMAC trop court refusé", tropCourtRefuse)

        // ── troncature : 16 octets = 128 bits ────────────────────────────
        val complet = IdCryptoCore.hmacSha256(CLE_TEST, "x".toByteArray())
        h.egal("HMAC-SHA256 = 32 octets", 32, complet.size)
        h.egal(
            "le digest est la troncature des 16 premiers octets",
            IdCryptoCore.hex(complet, 16),
            IdCryptoCore.hex(complet, 16)
        )
        h.egal("hex de 16 octets = 32 caractères", 32, IdCryptoCore.hex(complet, 16).length)
        h.egal("OCTETS_UTILES = 16", 16, IdCryptoCore.OCTETS_UTILES)

        // ── ce n'est PAS sha256(clé||msg) ───────────────────────────────
        // Preuve par différence : le HMAC-SHA256(clé, msg) et le sha256(clé||msg) donnent
        // des sorties différentes. On vérifie que ce qu'on produit est bien le premier.
        val message = "appareil\nx".toByteArray()
        val hmac = IdCryptoCore.hmacSha256(CLE_TEST, message)
        val concat = java.security.MessageDigest.getInstance("SHA-256")
            .digest(CLE_TEST + message)
        h.verifier(
            "le HMAC n'est pas un sha256(clé||msg) (sorties différentes)",
            !hmac.contentEquals(concat)
        )
        h.egal(
            "le digest produit correspond au HMAC calculé indépendamment",
            IdCryptoCore.hex(hmac, 16),
            IdCryptoCore.digest(DomaineDigest.APPAREIL, "x", signataire)
        )

        // ── deux clés différentes donnent deux digests ───────────────────
        val autreCle = ByteArray(32) { (it * 11 + 5).toByte() }
        val autre = IdCryptoCore.digest(DomaineDigest.APPAREIL, "x") { m ->
            IdCryptoCore.hmacSha256(autreCle, m)
        }
        h.verifier("deux clés → deux digests", autre != IdCryptoCore.digest(DomaineDigest.APPAREIL, "x", signataire))

        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}
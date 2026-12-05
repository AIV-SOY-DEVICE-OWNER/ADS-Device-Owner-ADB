// EpreuveViePrivee.kt — la douane : ce qui n'a pas le droit d'exister.
//
// CES ÉPREUVES SONT LA PREUVE DE LA PROMESSE. La mémoire commune dit : « une vraie valeur
// perso (numéro, nom, courriel, IMEI, texte tapé, contenu d'écran) ne quitte jamais le
// téléphone ». Ces épreuves vérifient que les FORMES de ces valeurs sont REFUSÉES, une par
// une, et que ce qui doit passer passe (un nom de paquet, un état, un digest).
//
// Elles vérifient aussi les FAUX POSITIFS, qui sont un vrai risque : un digest de 32
// hexadécimaux contient parfois 15 chiffres consécutifs par hasard (probabilité ≈ 0,1 % par
// digest). Si la douane refusait ce digest, la file d'envoi se bloquerait sur un
// identifiant parfaitement légitime. C'est pourquoi les digests sont validés par leur
// FORME et ne passent pas par les heuristiques numériques.
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.GardeViePrivee
import com.jaivu.aiv.coeur.IdFormat
import com.jaivu.aiv.coeur.RefusViePrivee

/** Épreuves de la douane de vie privée. */
object EpreuveViePrivee {

    @JvmStatic
    fun main(args: Array<String>) {
        val h = Harnais("Vie privée — noms, valeurs, faux positifs")

        // ── noms de champs interdits (contrat de la porte) ──────────────────
        for (nom in listOf(
            "phone", "phone_number", "phoneNumber", "PHONE-NUMBER",
            "email", "contact_value", "imei", "password", "name_real", "address"
        )) {
            h.verifier("nom interdit (contrat) : `$nom`", GardeViePrivee.nomInterdit(nom))
        }

        // ── noms de champs interdits (fragments) ──────────────────────────
        for (nom in listOf(
            "telephone", "courriel", "prenom", "nom_de_famille", "surname",
            "android_id", "serial", "device_id", "advertising_id",
            "text", "message", "clipboard", "saisie", "typed_text",
            "screenshot", "latitude", "longitude", "gps", "token", "secret",
            "sms", "call_log", "historique_recherche"
        )) {
            h.verifier("nom interdit (fragment) : `$nom`", GardeViePrivee.nomInterdit(nom))
        }

        // ── le défaut corrigé : un nom ACCENTUÉ doit rester interdit ──────
        // Avant correction, `Téléphone` devenait `tlphone` (le `é` était retiré), qui ne
        // contient plus `telephone` : le nom passait la douane.
        h.egal(
            "translittération : `Téléphone` → `telephone`",
            "telephone",
            GardeViePrivee.normaliserNom("Téléphone")
        )
        h.verifier(
            "`Téléphone` interdit malgré l'accent",
            GardeViePrivee.nomInterdit("Téléphone")
        )
        h.verifier(
            "`Adréssé` interdit malgré les accents",
            GardeViePrivee.nomInterdit("Adréssé")
        )
        h.verifier(
            "`I-MÉI` interdit malgré accent et tiret",
            GardeViePrivee.nomInterdit("I-MÉI")
        )
        h.egal(
            "normalisation : casse et séparateurs retirés",
            GardeViePrivee.normaliserNom("phone_number"),
            GardeViePrivee.normaliserNom("PHONE-NUMBER")
        )

        // ── noms de champs autorisés (identités techniques) ───────────────
        for (nom in listOf(
            "paquet", "package", "category", "categorie", "event", "evenement",
            "severity", "gravite", "source", "schema", "etat", "n", "duree_ms",
            "boot_id", "event_id", "device", "seq", "elapsed_ms", "utc"
        )) {
            h.verifier("nom autorisé : `$nom`", !GardeViePrivee.nomInterdit(nom))
        }
        h.verifier("nom vide refusé", GardeViePrivee.nomInterdit(""))
        h.verifier("nom null refusé", GardeViePrivee.nomInterdit(null))

        // ── valeurs : courriel ────────────────────────────────────────────
        for (valeur in listOf(
            "erick@exemple.fr",
            "a.b+c@d.e.com",
            "contact@jaivu.com"
        )) {
            h.egal(
                "courriel refusé : `$valeur`",
                RefusViePrivee.VALEUR_COURRIEL,
                GardeViePrivee.motifDeRefusDeValeur(valeur)
            )
        }

        // ── valeurs : numéro de téléphone ─────────────────────────────────
        for (valeur in listOf(
            "+33612345678",
            "06 12 34 56 78",
            "0612345678",
            "(555) 123-4567",
            "+33 6 12 34 56 78"
        )) {
            h.egal(
                "numéro refusé : `$valeur`",
                RefusViePrivee.VALEUR_NUMERO,
                GardeViePrivee.motifDeRefusDeValeur(valeur)
            )
        }

        // ── valeurs : identifiant matériel (15 chiffres) ──────────────────
        h.egal(
            "IMEI 15 chiffres refusé",
            RefusViePrivee.VALEUR_IDENTIFIANT_MATERIEL,
            GardeViePrivee.motifDeRefusDeValeur("356938035643809")
        )
        h.egal(
            "IMEI avec tirets refusé",
            RefusViePrivee.VALEUR_IDENTIFIANT_MATERIEL,
            GardeViePrivee.motifDeRefusDeValeur("35-693803-564380-9")
        )

        // ── valeurs : caractères de contrôle ──────────────────────────────
        h.egal(
            "saut de ligne refusé",
            RefusViePrivee.VALEUR_CONTROLE,
            GardeViePrivee.motifDeRefusDeValeur("a\nb")
        )
        h.egal(
            "NUL refusé",
            RefusViePrivee.VALEUR_CONTROLE,
            GardeViePrivee.motifDeRefusDeValeur("a\u0000b")
        )
        h.egal(
            "DEL refusé",
            RefusViePrivee.VALEUR_CONTROLE,
            GardeViePrivee.motifDeRefusDeValeur("a\u007Fb")
        )

        // ── valeurs : trop longues ────────────────────────────────────────
        h.egal(
            "valeur trop longue refusée",
            RefusViePrivee.VALEUR_TROP_LONGUE,
            GardeViePrivee.motifDeRefusDeValeur("a".repeat(300))
        )

        // ── valeurs : ce qui DOIT passer ──────────────────────────────────
        for (valeur in listOf(
            "com.jaivu.aiv",
            "com.jaivu.ads",
            "in.sunilpaulmathew.ashell",
            "moe.shizuku.privileged.api",
            "allume",
            "verrouille",
            "accuse_different",
            "",
            "aiv"
        )) {
            h.nul("valeur acceptée : `$valeur`", GardeViePrivee.motifDeRefusDeValeur(valeur))
        }

        // ── FAUX POSITIFS : un digest légitime ────────────────────────────
        // Digest fabriqué pour contenir 15 chiffres consécutifs : c'est exactement le cas
        // qui bloquerait la file d'envoi si la douane appliquait ses heuristiques aux
        // identifiants déclarés.
        val digestAvecChiffres = "123456789012345" + "abcdef01234567890"
        h.egal("digest de 32 caractères", 32, digestAvecChiffres.length)
        h.egal(
            "la douane GÉNÉRIQUE refuse un digest contenant 15 chiffres " +
                "(c'est un faux positif assumé)",
            RefusViePrivee.VALEUR_IDENTIFIANT_MATERIEL,
            GardeViePrivee.motifDeRefusDeValeur(digestAvecChiffres)
        )
        h.verifier(
            "mais la validation de FORME l'accepte : les champs d'identifiant " +
                "n'utilisent pas les heuristiques",
            IdFormat.identifiantValide(digestAvecChiffres)
        )
        h.verifier(
            "un digest réel (32 hex) est accepté par la forme",
            IdFormat.digestValide("0123456789abcdef0123456789abcdef")
        )

        // ── contrôle complet (nom + valeur) ───────────────────────────────
        h.egal(
            "refus() : nom personnel",
            RefusViePrivee.CHAMP_PERSONNEL,
            GardeViePrivee.refus("telephone", "x")
        )
        h.egal(
            "refus() : valeur personnelle malgré un nom anodin",
            RefusViePrivee.VALEUR_COURRIEL,
            GardeViePrivee.refus("paquet", "a@b.fr")
        )
        h.nul(
            "refus() : paire acceptable",
            GardeViePrivee.refus("paquet", "com.exemple.sonde")
        )

        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}
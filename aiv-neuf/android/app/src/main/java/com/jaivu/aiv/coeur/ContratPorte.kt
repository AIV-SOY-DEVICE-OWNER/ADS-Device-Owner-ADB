// ContratPorte.kt — le corps exact de `POST /v1/events`, et la lecture de l'accusé.
//
// LA SOURCE DE VÉRITÉ
// `_brouillon-v1/api/app.py`, classe `Event` (Pydantic) :
//
//   event_id: str   SAFE_ID  ^[A-Za-z0-9._:-]{1,128}$   (sert à l'accusé)
//   device:   str   IDCRYPTO ^[A-Za-z0-9_-]{16,128}$
//   boot_id:  str   SAFE_ID
//   elapsed_ms: int >= 0                                 (LE temps de référence)
//   ts:       datetime | None                            (heure murale, INDICATIVE)
//   source:   Literal["aiv","logcat","dumpsys","ads","security_log","network_log"]
//   kind:     str   SAFE_ID
//   data:     dict  (refusé si contient une clé de FORBIDDEN_KEYS, <= 64 Kio)
//
// et la réponse :
//
//   {"ack": event_id, "duplicate": bool}
//
// RÈGLE D'EFFACEMENT, ÉCRITE ICI ET NULLE PART AILLEURS
// On n'efface un événement local QUE si l'accusé reçu est EXACTEMENT l'`event_id`
// envoyé. Pas « un accusé » : CET accusé. Un accusé illisible, vide, ou désignant
// un autre identifiant laisse la file intacte. C'est la seule façon d'avoir à la
// fois « rien ne se perd » et « l'espace est libéré » : les deux promesses
// d'Erick du 14/11.
//
// CE QUE CE FICHIER REFUSE D'ENVOYER
// Un corps qui contiendrait une clé interdite par la porte, une valeur qui
// ressemble à une donnée personnelle, ou une taille supérieure à 64 Kio. Refuser
// AVANT l'envoi évite un aller-retour réseau inutile et, surtout, évite qu'une
// telle donnée existe un jour en local : elle serait déjà partie.
package com.jaivu.aiv.coeur

/** Verdict d'un accusé de réception. Catalogue fermé. */
sealed class Accuse {

    /** Accusé exact : `ack` désigne l'`event_id` envoyé. Effacement autorisé. */
    data class Exact(val eventId: String, val doublon: Boolean) : Accuse()

    /** Accusé illisible (JSON cassé, champ `ack` absent). AUCUN effacement. */
    object Illisible : Accuse()

    /** Accusé qui désigne un AUTRE identifiant. AUCUN effacement : c'est un signal. */
    data class Different(val eventIdAttendu: String, val eventIdRecu: String) : Accuse() {
        /** Résumé publiable, sans recopier les identifiants en entier. */
        fun resume(): String =
            "attendu ${eventIdAttendu.take(8)}… reçu ${eventIdRecu.take(8)}…"
    }
}

/**
 * Construction du corps de `POST /v1/events` et lecture de l'accusé.
 * Aucune E/S réseau : ce fichier produit une chaîne et lit une chaîne.
 */
object ContratPorte {

    /** Chemin de la route d'ingestion (le contrat le fixe). */
    const val CHEMIN_EVENEMENTS = "/v1/events"

    /** En-tête que l'ingress mTLS pose (ou que le client pose en essai local). */
    const val ENTETE_CERTIFICAT = "X-Client-Cert-Subject"

    /** Taille maximale du corps d'un événement (bytes), d'après la porte. */
    const val TAILLE_MAX_CORPS = 64 * 1024

    /**
     * Champs dont la valeur est un IDENTIFIANT déclaré (digest ou identifiant du
     * contrat) : ils sont validés par leur FORME, et jamais par les heuristiques
     * de « ressemble à un numéro ». Sans cette exception, un digest de 32
     * hexadécimaux qui contient par hasard 15 chiffres consécutifs (probabilité
     * réelle ≈ 0,1 % par digest) serait refusé à tort. C'est le genre de faux
     * positif qui, sur un journal de plusieurs milliers d'événements, finit par
     * arriver — et par bloquer la file d'envoi.
     */
    private val CHAMPS_DIGEST: Set<String> = setOf("event_id", "device", "boot_id", "ack")

    /** Champs dont la valeur appartient à un ensemble FERMÉ de libellés. */
    private val CHAMPS_FERMES: Set<String> = setOf(
        "source", "kind", "severity", "category", "event", "schema", "etat"
    )

    /**
     * Construit le corps JSON d'un événement.
     *
     * @param evenement événement VALIDÉ (par [CodecJournal.valider])
     * @param appareil digest du téléphone (32 hexadécimaux) : c'est le `device` du
     *        contrat. Aucune valeur matérielle brute ne sort jamais du téléphone.
     * @return le corps, ou null si l'événement ou l'appareil n'a pas la forme
     *         attendue (mieux vaut ne rien envoyer qu'envoyer un corps refusé).
     */
    /** Format de l'objet envoyé à OSS. Change à chaque changement de forme. */
    const val FORMAT_VERSION = "aiv-oss-evenement/1"

    /** Rodage : aucun chiffrement par enveloppe (KMS pas encore en place). Téléphone d'Erick seulement. */
    const val ENVELOPPE_AUCUNE = "aucune"

    fun corps(evenement: EvenementJournal, appareil: String): String? {
        if (!IdFormat.appareilValide(appareil)) return null
        if (!IdFormat.digestValide(evenement.eventId)) return null
        if (!IdFormat.identifiantValide(evenement.evenement)) return null
        if (!IdFormat.identifiantValide(evenement.bootId)) return null
        if (evenement.elapsedMs < 0L) return null

        val champs = LinkedHashMap<String, ValeurJson>()
        // Version de format sur CHAQUE objet envoyé (demande d'Erick, 21 nov.) : sans elle,
        // impossible de rechiffrer plus tard ce qui est parti sans enveloppe.
        champs["format_version"] = ValeurJson.Texte(FORMAT_VERSION)
        champs["enveloppe"] = ValeurJson.Texte(ENVELOPPE_AUCUNE)
        champs["event_id"] = ValeurJson.Texte(evenement.eventId)
        champs["device"] = ValeurJson.Texte(appareil)
        champs["boot_id"] = ValeurJson.Texte(evenement.bootId)
        champs["elapsed_ms"] = ValeurJson.Nombre(evenement.elapsedMs.toDouble())
        // Heure murale : présente parce que le contrat l'accepte, mais INDICATIVE.
        champs["ts"] = ValeurJson.Texte(HeureUtc.formatte(evenement.utcMillis))
        champs["source"] = ValeurJson.Texte(evenement.source)
        champs["kind"] = ValeurJson.Texte(evenement.evenement)

        val donnees = LinkedHashMap<String, ValeurJson>()
        for ((cle, valeur) in evenement.donnees) {
            if (Donnee.CHAMPS.contains(cle)) donnees[cle] = valeur
        }
        // Deux libellés FERMÉS en plus, utiles à la corrélation côté cloud : la
        // catégorie du catalogue et le nom technique du paquet concerné. Aucun des
        // deux n'est une valeur personnelle (ensemble fermé / nom de paquet validé).
        donnees["categorie"] = ValeurJson.Texte(evenement.categorie)
        if (!evenement.paquet.isNullOrEmpty()) {
            donnees["paquet"] = ValeurJson.Texte(evenement.paquet)
        }
        champs["data"] = ValeurJson.Objet(donnees)

        val corps = Json.ecrire(ValeurJson.Objet(champs))
        if (corps.toByteArray(Charsets.UTF_8).size > TAILLE_MAX_CORPS) return null
        if (!corpsAcceptable(corps)) return null
        return corps
    }

    /**
     * Contrôle du corps AVANT envoi : aucune clé interdite par la porte, aucune
     * valeur qui ressemble à une donnée personnelle.
     *
     * Le contrôle reprend `_check_no_personal` d'`api/app.py` et y ajoute la douane
     * du produit. Il porte sur le JSON complet, pas seulement sur `data` : c'est ce
     * qui attrape un champ ajouté par mégarde à la racine.
     */
    fun corpsAcceptable(corps: String): Boolean {
        val racine = Json.analyserObjet(corps) ?: return false
        if (racine.texte("device")?.let { !IdFormat.appareilValide(it) } != false) return false
        return verifierObjet(racine, 0)
    }

    private fun verifierObjet(objet: ObjetJson, profondeur: Int): Boolean {
        if (profondeur > Json.PROFONDEUR_MAX) return false
        for ((cle, valeur) in objet.champs) {
            val minuscule = cle.lowercase()
            if (GardeViePrivee.nomInterdit(cle)) return false
            when (valeur) {
                is ValeurJson.Texte -> {
                    val texte = valeur.valeur
                    when {
                        // Identifiant déclaré : la FORME décide, pas les heuristiques.
                        CHAMPS_DIGEST.contains(minuscule) -> {
                            if (!IdFormat.identifiantValide(texte)) return false
                        }
                        // Libellé d'un ensemble fermé : aucun contenu possible.
                        CHAMPS_FERMES.contains(minuscule) -> {
                            if (texte.length > 64) return false
                        }
                        // Tout le reste passe la douane de forme.
                        GardeViePrivee.valeurSuspecte(texte) -> return false
                    }
                }
                is ValeurJson.Objet -> {
                    // L'objet `flux` (observation réseau) a sa propre forme stricte : les adresses
                    // IP n'y passent pas la douane de forme (elle les prend pour des numéros),
                    // mais chaque champ y est typé et borné par ValidateurFlux.
                    if (minuscule == Donnee.FLUX) {
                        if (!ValidateurFlux.valide(valeur)) return false
                    } else if (minuscule == Donnee.TROU) {
                        if (!TrouCapture.valide(valeur)) return false
                    } else if (minuscule == Donnee.APPOPS) {
                        if (!ContratAppOps.valide(valeur)) return false
                    } else if (!verifierObjet(ObjetJson(valeur.champs), profondeur + 1)) return false
                }
                else -> Unit
            }
        }
        return true
    }

    /**
     * Lit la réponse de la porte : `{"ack": "<event_id>", "duplicate": bool}`.
     *
     * @param corpsReponse corps de la réponse HTTP (peut être vide ou illisible)
     * @param eventIdEnvoye l'identifiant réellement envoyé
     */
    fun lireAccuse(corpsReponse: String?, eventIdEnvoye: String): Accuse {
        if (corpsReponse.isNullOrBlank()) return Accuse.Illisible
        val objet = Json.analyserObjet(corpsReponse) ?: return Accuse.Illisible
        val ack = objet.texte("ack")
        if (ack == null || !IdFormat.identifiantValide(ack)) return Accuse.Illisible
        val doublon = objet.booleen("duplicate") ?: false
        if (ack != eventIdEnvoye) return Accuse.Different(eventIdEnvoye, ack)
        return Accuse.Exact(ack, doublon)
    }

    /** L'« en-tête badge » que le contrat attend : `CN=<device>`. */
    fun enteteBadge(appareil: String): String? =
        if (IdFormat.digestValide(appareil)) "CN=$appareil" else null
}
// GardeViePrivee.kt — la douane du produit : ce qui n'a pas le droit d'exister.
//
// POURQUOI CE FICHIER EST LE PLUS IMPORTANT DU NOYAU
// AIV « voit tout » au sens des événements système. La seule chose qui empêche cette
// promesse de devenir une fuite, c'est que rien de personnel ne puisse ENTRER dans un
// événement. Ce n'est pas un filtre appliqué à la sortie : c'est un refus appliqué à
// l'entrée, avant l'écriture sur disque et avant l'envoi.
//
// Deux contrôles, tous deux nécessaires
// -------------------------------------
//  1. **Par le NOM du champ** : un champ `telephone`, `email`, `imei`, `texte`,
//     `latitude`… est refusé, même vide. Refuser par nom est sûr : on n'a pas besoin de
//     lire la valeur pour savoir qu'elle n'a rien à faire ici.
//  2. **Par la FORME de la valeur** : même dans un champ au nom anodin, une valeur qui
//     RESSEMBLE à un courriel, à un numéro, à un identifiant matériel de 15 chiffres ou à
//     un texte de 300 caractères est refusée. C'est le filet contre une erreur de
//     programmation future.
//
// Le catalogue du contrat de la porte (`api/app.py`, `FORBIDDEN_KEYS`) est inclus tel
// quel : si la porte refuserait un champ, AIV ne doit pas le produire.
//
// DÉFAUT TROUVÉ ET CORRIGÉ PENDANT CETTE PASSE
// `normaliserNom` retirait les caractères non ASCII au lieu de les translittérer :
// `Téléphone` devenait `tlphone`, qui ne contient plus le fragment `telephone` — donc un
// nom de champ ACCENTUÉ échappait à la douane. La correction translittère d'abord
// (`java.text.Normalizer` en NFKD, accents retirés), puis filtre. Le test le vérifie.
//
// CE QUE CE FICHIER N'EST PAS
// Ce n'est pas un anonymiseur. Il ne transforme pas une valeur personnelle en
// identifiant : il REFUSE. Masquer suppose de savoir où commence et où finit une donnée
// personnelle dans un texte libre, ce qui n'est pas fiable. La seule politique tenable
// est le refus.
package com.jaivu.aiv.coeur

/** Motif de refus de la douane. Catalogue fermé : jamais un message libre. */
enum class RefusViePrivee {
    /** Le nom du champ annonce un contenu personnel (téléphone, courriel, IMEI…). */
    CHAMP_PERSONNEL,

    /** La valeur ressemble à une adresse de courriel. */
    VALEUR_COURRIEL,

    /** La valeur ressemble à un numéro de téléphone. */
    VALEUR_NUMERO,

    /** La valeur ressemble à un identifiant matériel (15 chiffres, IMEI/MEID). */
    VALEUR_IDENTIFIANT_MATERIEL,

    /** La valeur contient un caractère de contrôle (saut de ligne, NUL, DEL). */
    VALEUR_CONTROLE,

    /** La valeur est trop longue pour être un libellé. */
    VALEUR_TROP_LONGUE
}

/** Garde de vie privée. Aucune E/S, aucun Android : testable partout. */
object GardeViePrivee {

    /**
     * Clés interdites par le CONTRAT de la porte (`api/app.py`, `FORBIDDEN_KEYS`).
     * Recopiées telles quelles : c'est un accord, pas une préférence.
     */
    val CLES_CONTRAT: Set<String> = setOf(
        "phone", "phone_number", "email", "name_real", "address", "contact_value", "imei",
        "password"
    )

    /**
     * Fragments de noms de champs qui annoncent un contenu personnel. Comparaison sur le
     * nom normalisé (minuscules, sans accent, sans séparateur).
     *
     * La liste est volontairement large : un faux positif coûte un événement refusé
     * (visible, corrigeable) ; un faux négatif coûte une fuite.
     */
    val FRAGMENTS_INTERDITS: List<String> = listOf(
        // identifiants d'appareil
        "imei", "meid", "imsi", "iccid", "msisdn", "androidid", "serial", "deviceid",
        "advertisingid", "gaid", "macaddress", "bssid", "ssid",
        // personnes
        "email", "courriel", "phone", "telephone", "contact", "prenom", "surname",
        "lastname", "firstname", "fullname", "displayname", "birth", "naissance",
        "nom_de_famille", "nomdefamille", "call_log", "calllog", "text",
        "adresse", "address", "street", "postal", "ville", "city", "pays", "country",
        // contenu
        "texte", "message", "body", "clipboard", "pressepapier", "saisie", "typed",
        "keystroke", "screenshot", "captureecran", "photo", "video", "audio", "voice",
        "transcript", "transcription", "ocr", "sms", "mms", "appel", "historique",
        "recherche", "search", "url", "uri", "chemin", "filename", "fichier",
        // secrets
        "token", "password", "passwd", "secret", "apikey", "credential", "cookie",
        "jwt", "bearer", "privatekey", "keystore", "certificate",
        // localisation
        "latitude", "longitude", "gps", "location", "position", "geohash", "altitude"
    )

    /**
     * Exceptions explicites : un nom qui CONTIENT un fragment interdit mais qui désigne
     * une identité technique légitime. `packagename` contient `name` ; `paquet` et
     * `domaine` sont des noms techniques, pas des personnes. Ces exceptions sont écrites
     * ici pour rester vérifiables.
     */
    val EXCEPTIONS: Set<String> = setOf(
        "paquet", "package", "packagename", "appname", "processname", "evenement",
        "eventname", "categorie", "domaine", "source", "schema", "etat", "n", "dureems",
        "duree", "compteur", "bootid", "eventid", "device", "gravite", "seq", "elapsedms",
        "utc", "schema_journal", "event_version"
    )

    /**
     * Normalise un nom de champ : translittération des accents, minuscules, séparateurs
     * retirés. `Elapsed_Ms` → `elapsedms`, `Téléphone` → `telephone`, `PHONE-NUMBER` →
     * `phonenumber`.
     *
     * La translittération est indispensable : sans elle, un nom de champ accentué
     * échapperait à la liste des fragments (défaut corrigé pendant cette passe).
     */
    fun normaliserNom(nom: String): String {
        val sansAccent = try {
            val decompose = java.text.Normalizer.normalize(nom, java.text.Normalizer.Form.NFKD)
            val sortie = StringBuilder(decompose.length)
            for (c in decompose) {
                if (Character.getType(c) != Character.NON_SPACING_MARK.toInt()) sortie.append(c)
            }
            sortie.toString()
        } catch (_: Exception) {
            nom
        }
        val sortie = StringBuilder(sansAccent.length)
        for (c in sansAccent.lowercase()) {
            when {
                c in 'a'..'z' -> sortie.append(c)
                c in '0'..'9' -> sortie.append(c)
                else -> Unit // séparateurs retirés : c'est la règle de comparaison
            }
        }
        return sortie.toString()
    }

    /**
     * Vrai si ce NOM de champ annonce une donnée personnelle.
     *
     * L'ordre compte : on vérifie d'abord les exceptions exactes (un nom explicitement
     * autorisé passe), puis le contrat de la porte, puis les fragments.
     */
    fun nomInterdit(nom: String?): Boolean {
        if (nom.isNullOrEmpty()) return true // un nom vide n'est pas un nom
        val normalise = normaliserNom(nom)
        if (EXCEPTIONS.contains(normalise)) return false
        for (cle in CLES_CONTRAT) {
            if (normaliserNom(cle) == normalise) return true
        }
        for (fragment in FRAGMENTS_INTERDITS) {
            val f = normaliserNom(fragment)
            if (f.isEmpty()) continue
            if (f == normalise) return true
            if (f.length >= 4 && normalise.contains(f)) return true
        }
        return false
    }

    /**
     * Vrai si cette VALEUR ressemble à une donnée personnelle. Contrôle de forme,
     * indépendant du nom du champ : c'est le filet contre une erreur de programmation.
     */
    fun valeurSuspecte(valeur: String?): Boolean = motifDeRefusDeValeur(valeur) != null

    /**
     * Rend le motif de refus d'une valeur, ou null si elle est acceptable. Les contrôles
     * sont ordonnés du plus spécifique au plus général.
     */
    fun motifDeRefusDeValeur(valeur: String?): RefusViePrivee? {
        if (valeur.isNullOrEmpty()) return null

        // Caractères de contrôle : un saut de ligne dans une valeur casse une ligne JSONL
        // (le journal devient illisible) et signale un collage accidentel.
        for (c in valeur) {
            if (c.code < 0x20 || c.code == 0x7F) return RefusViePrivee.VALEUR_CONTROLE
        }
        if (valeur.length > 256) return RefusViePrivee.VALEUR_TROP_LONGUE

        if (ressembleCourriel(valeur)) return RefusViePrivee.VALEUR_COURRIEL
        if (ressembleIdentifiantMateriel(valeur)) return RefusViePrivee.VALEUR_IDENTIFIANT_MATERIEL
        if (ressembleNumero(valeur)) return RefusViePrivee.VALEUR_NUMERO

        return null
    }

    /** Contrôle complet d'une paire (nom, valeur). Rend le motif, ou null. */
    fun refus(nom: String?, valeur: String?): RefusViePrivee? {
        if (nomInterdit(nom)) return RefusViePrivee.CHAMP_PERSONNEL
        return motifDeRefusDeValeur(valeur)
    }

    // ------------------------------------------------------------------ formes

    private fun ressembleCourriel(valeur: String): Boolean {
        val arobase = valeur.indexOf('@')
        if (arobase <= 0 || arobase >= valeur.length - 1) return false
        val domaine = valeur.substring(arobase + 1)
        if (!domaine.contains('.')) return false
        val apresPoint = domaine.substringAfterLast('.')
        if (apresPoint.length < 2) return false
        for (c in apresPoint) {
            if (c !in 'a'..'z' && c !in 'A'..'Z') return false
        }
        return !valeur.contains(' ') && !valeur.contains('\t')
    }

    private fun ressembleIdentifiantMateriel(valeur: String): Boolean {
        var suite = 0
        for (c in valeur.filter { it != '-' && it != ' ' && it != '.' }) {
            if (c in '0'..'9') {
                suite++
                if (suite >= 15) return true
            } else {
                suite = 0
            }
        }
        return false
    }

    private fun ressembleNumero(valeur: String): Boolean {
        // Un nom de paquet ou un domaine n'est pas un numéro, même s'il contient des
        // chiffres : il contient des points ET des lettres. On exige donc une valeur
        // composée UNIQUEMENT de chiffres, espaces, parenthèses, points, tirets et `+`.
        var chiffres = 0
        for (c in valeur) {
            when {
                c in '0'..'9' -> chiffres++
                c == ' ' || c == '(' || c == ')' || c == '.' || c == '-' || c == '+' -> Unit
                else -> return false
            }
        }
        return chiffres >= 9
    }
}
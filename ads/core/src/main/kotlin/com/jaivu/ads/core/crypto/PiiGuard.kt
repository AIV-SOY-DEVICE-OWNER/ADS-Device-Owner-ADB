package com.jaivu.ads.core.crypto

/**
 * Garde-fou anti-fuite — PUR Kotlin, testable sans Android.
 *
 * Deux usages :
 *  1. AVANT d'écrire dans logcat : `AdsLog` refuse tout message qui contiendrait une valeur
 *     personnelle reconnaissable (numéro, courriel, IMEI). Un journal ne sert pas à ça.
 *  2. AVANT d'envoyer au cloud : `CloudContracts.auditBeforeSend` vérifie qu'aucune chaîne du
 *     document ne ressemble à une valeur personnelle. Seuls des digests (32 hex) passent.
 *
 * Ce n'est pas une garantie absolue (un numéro sans séparateur est indiscernable d'un
 * identifiant) : c'est une ceinture de sécurité contre l'erreur humaine. Le rappel est
 * explicite, et les tests le vérifient.
 *
 * CONVENTION DES VECTEURS (jeu-de-test) : les exemples de forme qui suivent sont FICTIFS et
 * marqués comme tels. Sans ce marqueur, un relecteur ne pourrait plus distinguer six mois plus
 * tard une fixture d'une capture réelle — et le balayage de vie privée
 * (`verif/verifier-coherence.py`, règle E) les signalerait comme une fuite.
 */
object PiiGuard {

    /** Courriel. Volontairement strict : mieux vaut manquer que bloquer à tort. */
    private val EMAIL = Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}""")

    /**
     * Numéro écrit avec séparateurs. Formes couvertes en jeu-de-test : indicatif international
     * suivi de groupes de 3-4 chiffres, séparés par espace, point, tiret ou parenthèses.
     * Un numéro collé (10 chiffres d'affilée) n'est PAS détecté ici : il serait indiscernable
     * d'un identifiant technique, et le contrat du cloud refuse déjà tout `device` non-hex.
     */
    private val PHONE_SEPARATED =
        Regex("""(?<!\d)(\+?\d{1,3}[\s.\-]?)?(\(?\d{2,4}\)?[\s.\-])?\d{3}[\s.\-]\d{4}(?!\d)""")

    /** Suite de 15 chiffres = forme d'un IMEI (vecteur de jeu-de-test). */
    private val FIFTEEN_DIGITS = Regex("""(?<!\d)\d{15}(?!\d)""")

    /** Chaîne qui EST un digest (32 hex) : autorisée, ce n'est pas une valeur perso. */
    private val DIGEST = Regex("""^[0-9a-f]{32}$""")

    /** Vrai si le texte contient quelque chose qui ressemble à une valeur personnelle. */
    fun looksLikePii(text: String): Boolean {
        if (text.isEmpty()) return false
        if (DIGEST.matches(text)) return false
        if (EMAIL.containsMatchIn(text)) return true
        if (FIFTEEN_DIGITS.containsMatchIn(text)) return true
        return PHONE_SEPARATED.containsMatchIn(text)
    }

    /**
     * Remplace les valeurs personnelles par un marqueur neutre. Utilisé en dernier recours
     * (par exemple un message d'exception d'une bibliothèque tierce).
     */
    fun scrub(text: String): String {
        if (text.isEmpty()) return text
        var out = text
        out = EMAIL.replace(out, "[courriel]")
        out = FIFTEEN_DIGITS.replace(out, "[numero]")
        out = PHONE_SEPARATED.replace(out, "[numero]")
        return out
    }

    /** Lève une exception si une valeur personnelle a été détectée (avant envoi). */
    fun requireClean(context: String, text: String) {
        if (looksLikePii(text)) {
            // Le message ne reprend PAS la valeur : il nomme seulement le contexte.
            throw IllegalArgumentException("valeur personnelle détectée dans $context")
        }
    }

    /**
     * Contrôle d'un document déjà rendu en JSON : chaque VALEUR (pas les clés) doit être soit
     * un digest, soit une valeur non personnelle. Les valeurs techniques connues (permissions,
     * URL) sont écartées : elles contiennent parfois un point qui ressemble à une séparation.
     */
    fun collectSuspiciousValues(jsonText: String): List<String> {
        val suspicious = ArrayList<String>()
        if (jsonText.isEmpty()) return suspicious
        // Sans analyseur JSON ici : on cherche les littéraux entre guillemets.
        val literal = Regex(""""((?:[^"\\]|\\.)*)"""")
        for (match in literal.findAll(jsonText)) {
            val value = match.groupValues[1]
            if (value.isEmpty()) continue
            if (value.startsWith("android.permission.")) continue
            if (value.startsWith("android.app.")) continue
            if (value.startsWith("http://") || value.startsWith("https://")) continue
            if (looksLikePii(value)) suspicious.add(scrub(value))
        }
        return suspicious
    }
}
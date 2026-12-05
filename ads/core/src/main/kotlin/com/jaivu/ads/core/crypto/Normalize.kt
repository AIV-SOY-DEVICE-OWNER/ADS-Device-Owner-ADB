package com.jaivu.ads.core.crypto

/**
 * Normalisation canonique AVANT hachage. Sans elle, deux écritures du même fait
 * (par exemple un même numéro écrit deux fois différemment — jeu-de-test) donneraient deux
 * digests différents et le cloud ne pourrait rien corréler.
 *
 * Règle : la normalisation est TOTALE et DÉTERMINISTE. Une valeur non normalisable rend
 * `null` — on préfère ne rien identifier plutôt que d'identifier faux.
 *
 * Règle complémentaire (séparateur `"\n"` de DECISION-IDCRYPTO décision 3) : AUCUNE valeur
 * rendue par ce module ne contient de saut de ligne. C'est ce qui rend le séparateur non
 * ambigu. Chaque fonction termine donc par [oneLine].
 */
object Normalize {

    /** Longueurs E.164 plausibles (le plus court national, le plus long international). */
    private const val MIN_PHONE_DIGITS = 7
    private const val MAX_PHONE_DIGITS = 15

    private val EMAIL = Regex("^[a-z0-9._%+\\-]+@[a-z0-9.\\-]+\\.[a-z]{2,}$")

    private val HEX_ONLY = Regex("^[0-9a-f]+$")

    private val CONTROL_OR_LINE_BREAK = Regex("[\\u0000-\\u001F\\u007F]")

    /**
     * Ramène une valeur sur UNE ligne : tout caractère de contrôle (dont `\n`, `\r`, NUL)
     * devient une espace, les blancs multiples sont compactés. Utilisée par toutes les autres
     * fonctions, et exportée pour que les appelants qui construisent une valeur à la main ne
     * puissent pas casser le contrat du séparateur.
     */
    fun oneLine(raw: String): String =
        CONTROL_OR_LINE_BREAK.replace(raw, " ").replace(Regex("\\s+"), " ").trim()

    /**
     * Téléphone : on ne garde QUE les chiffres (le `+` saute : le pays reste dans les
     * chiffres). 7 à 15 chiffres, sinon `null`. Les formes avec séparateurs sont donc
     * ramenées à la même valeur — c'est tout l'intérêt de cette fonction (jeu-de-test : les
     * deux écritures d'un même numéro donnent le même digest).
     */
    fun phone(raw: String?): String? {
        if (raw == null) return null
        val digits = StringBuilder(raw.length)
        for (c in raw) {
            if (c in '0'..'9') digits.append(c)
        }
        val out = digits.toString()
        if (out.length < MIN_PHONE_DIGITS || out.length > MAX_PHONE_DIGITS) return null
        // Un numéro entièrement identique (jeu-de-test : sept zéros) n'est pas un numéro.
        if (out.all { it == out[0] }) return null
        return out
    }

    /** Courriel : espaces retirés, minuscules, forme vérifiée (jeu-de-test : domaine fictif). */
    fun email(raw: String?): String? {
        if (raw == null) return null
        val out = oneLine(raw).lowercase()
        if (out.isEmpty() || out.length > 254) return null
        return if (EMAIL.matches(out)) out else null
    }

    /**
     * Empreinte de signature : hexadécimal minuscule sans séparateurs. Les deux-points de
     * `keytool` sont retirés (jeu-de-test : l'entrée séparée par deux-points).
     */
    fun fingerprint(raw: String?): String? {
        if (raw == null) return null
        val hex = raw.lowercase().filter { it in '0'..'9' || it in 'a'..'f' }
        if (hex.length < 16 || hex.length > 128) return null
        return if (HEX_ONLY.matches(hex)) hex else null
    }

    /** Nom de paquet : espaces retirés, minuscules, une seule ligne. */
    fun packageName(raw: String): String = oneLine(raw).lowercase()

    /** Nom d'hôte : minuscules, sans point final (sinon `a.com.` ≠ `a.com`). */
    fun host(raw: String?): String? {
        if (raw == null) return null
        var out = oneLine(raw).lowercase()
        while (out.endsWith('.')) out = out.dropLast(1)
        if (out.isEmpty() || out.length > 253) return null
        return out
    }

    /**
     * Texte libre (nom d'une valeur du carnet, par exemple). Volontairement TRÈS prudent :
     * espaces compactés, minuscules, longueur bornée, une seule ligne. L'appelant qui veut une
     * vraie normalisation NFC doit la faire AVANT (le module reste pur, sans `java.text`).
     */
    fun freeText(raw: String?): String? {
        if (raw == null) return null
        val collapsed = oneLine(raw)
        if (collapsed.isEmpty() || collapsed.length > 512) return null
        return collapsed.lowercase()
    }
}
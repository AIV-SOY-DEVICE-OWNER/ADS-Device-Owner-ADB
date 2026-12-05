// TrouCapture.kt — marqueur « tunnel coupé de X à Y » (demande d'Erick du 22 nov. 2026).
//
// Quand le tunnel d'AIV est coupé, plus rien n'est capturé : le journal a une plage vide qui
// ressemblerait à un moment calme. Ce noyau garde le début de la coupure et, au retour du
// tunnel, fabrique l'objet `trou` de l'événement `capture_trou`. Noyau pur : aucun Android.
//
// Repère de temps : BOOT_COUNT + elapsedRealtime (référence), heure murale en plus pour la
// lecture humaine. Si le téléphone a redémarré pendant la coupure, la durée vient de l'heure
// murale et `meme_demarrage` vaut false.
package com.jaivu.aiv.coeur

/** Un instant du trou : démarrage (BOOT_COUNT), temps monotone, heure murale. */
data class PointTrou(val boot: Long, val elapsedMs: Long, val utcMs: Long) {
    fun valide(): Boolean = boot >= 1L && elapsedMs >= 0L && utcMs > 0L

    /** Forme stockée : `boot|elapsed|utc`. */
    fun enTexte(): String = "$boot|$elapsedMs|$utcMs"

    companion object {
        fun lire(texte: String?): PointTrou? {
            val p = texte?.split('|') ?: return null
            if (p.size != 3) return null
            val r = PointTrou(p[0].toLongOrNull() ?: return null, p[1].toLongOrNull() ?: return null, p[2].toLongOrNull() ?: return null)
            return if (r.valide()) r else null
        }
    }
}

/** Début de coupure mémorisé. `certain` = false si AIV a été relancée sans savoir quand la capture s'est arrêtée. */
data class DebutTrou(val point: PointTrou, val cause: String, val certain: Boolean) {
    fun enTexte(): String = "${point.enTexte()}|$cause|${if (certain) 1 else 0}"

    companion object {
        fun lire(texte: String?): DebutTrou? {
            val p = texte?.split('|') ?: return null
            if (p.size != 5) return null
            val point = PointTrou.lire("${p[0]}|${p[1]}|${p[2]}") ?: return null
            if (p[3] !in TrouCapture.CAUSES) return null
            val certain = when (p[4]) { "1" -> true; "0" -> false; else -> return null }
            return DebutTrou(point, p[3], certain)
        }
    }
}

object TrouCapture {
    /** Le tunnel a été arrêté (VPN coupé, révoqué, pris par une autre appli). */
    const val CAUSE_TUNNEL_ARRETE = "tunnel_arrete"
    /** AIV a été relancée alors que le tunnel était marqué actif : début réel inconnu, plus tôt. */
    const val CAUSE_PROCESSUS_RELANCE = "processus_relance"
    /** Android a retiré le tunnel (utilisateur dans les réglages, ou autre appli VPN). */
    const val CAUSE_TUNNEL_REVOQUE = "tunnel_revoque"
    val CAUSES: Set<String> = setOf(CAUSE_TUNNEL_ARRETE, CAUSE_PROCESSUS_RELANCE, CAUSE_TUNNEL_REVOQUE)

    /** Champs de l'objet `trou`, dans cet ordre. */
    val CHAMPS: List<String> = listOf(
        "debut_boot", "debut_elapsed_ms", "debut_utc_ms", "fin_boot", "fin_elapsed_ms", "fin_utc_ms",
        "meme_demarrage", "debut_certain", "cause"
    )

    /** Durée du trou en ms : monotone si même démarrage, sinon heure murale (jamais négative). */
    fun duree(debut: PointTrou, fin: PointTrou): Long =
        if (debut.boot == fin.boot) (fin.elapsedMs - debut.elapsedMs).coerceAtLeast(0L)
        else (fin.utcMs - debut.utcMs).coerceAtLeast(0L)

    /** Données de l'événement `capture_trou`, ou null si les points sont incohérents. */
    fun donnees(debut: DebutTrou, fin: PointTrou): Map<String, ValeurJson>? {
        if (!debut.point.valide() || !fin.valide()) return null
        if (fin.boot < debut.point.boot) return null
        if (fin.boot == debut.point.boot && fin.elapsedMs < debut.point.elapsedMs) return null
        val o = LinkedHashMap<String, ValeurJson>()
        o["debut_boot"] = ValeurJson.Nombre(debut.point.boot.toDouble())
        o["debut_elapsed_ms"] = ValeurJson.Nombre(debut.point.elapsedMs.toDouble())
        o["debut_utc_ms"] = ValeurJson.Nombre(debut.point.utcMs.toDouble())
        o["fin_boot"] = ValeurJson.Nombre(fin.boot.toDouble())
        o["fin_elapsed_ms"] = ValeurJson.Nombre(fin.elapsedMs.toDouble())
        o["fin_utc_ms"] = ValeurJson.Nombre(fin.utcMs.toDouble())
        o["meme_demarrage"] = ValeurJson.Booleen(debut.point.boot == fin.boot)
        o["debut_certain"] = ValeurJson.Booleen(debut.certain)
        o["cause"] = ValeurJson.Texte(debut.cause)
        return mapOf(
            Donnee.DUREE_MS to ValeurJson.Nombre(duree(debut.point, fin).toDouble()),
            Donnee.TROU to ValeurJson.Objet(o)
        )
    }

    /** Validation stricte de l'objet `trou` (forme exacte, types, bornes, cause fermée). */
    fun valide(valeur: ValeurJson): Boolean {
        val c = valeur.enObjet() ?: return false
        if (c.keys != CHAMPS.toSet()) return false
        fun entier(nom: String, min: Long): Long? = c[nom]?.enEntier()?.takeIf { it >= min }
        val db = entier("debut_boot", 1L) ?: return false
        val de = entier("debut_elapsed_ms", 0L) ?: return false
        entier("debut_utc_ms", 1L) ?: return false
        val fb = entier("fin_boot", 1L) ?: return false
        val fe = entier("fin_elapsed_ms", 0L) ?: return false
        entier("fin_utc_ms", 1L) ?: return false
        if (fb < db || (fb == db && fe < de)) return false
        val meme = (c["meme_demarrage"] as? ValeurJson.Booleen)?.valeur ?: return false
        if (meme != (db == fb)) return false
        if (c["debut_certain"] !is ValeurJson.Booleen) return false
        return c["cause"]?.enTexte() in CAUSES
    }
}

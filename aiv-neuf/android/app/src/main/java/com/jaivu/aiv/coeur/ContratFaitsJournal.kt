package com.jaivu.aiv.coeur

import java.security.MessageDigest

/**
 * AV7 (2 déc. 2026) : l'enveloppe des faits remis par ADS (AD9). PUR, validation stricte ; chaque fait est
 * ensuite validé par [FaitJournal.valide] (AV5, claude-ai) : un seul écart = toute l'enveloppe refusée.
 * Format (Conversation Jarvis n° 8693, sortes alignées sur AV5) :
 *   {"v":1,"faits":[{"app","boot_id","elapsed_ms","sorte","code","valeurs"}]}, au plus 50 faits.
 * sorte → codes : permission (permission_retiree, permission_remise, permission_changee), crash (app_plantee),
 * anr (app_bloquee), demarrage (app_demarree), arret (app_arretee). Valeurs : chaînes ou entiers (rendus en texte).
 */
object ContratFaitsJournal {
    const val ACTION = "com.jaivu.ads.action.FAITS_JOURNAL"
    const val EXTRA_FAITS = "faits"
    const val V = 1L
    const val MAX_FAITS = 50
    const val TEXTE_MAX = 32_768
    val SORTES: Map<String, Set<String>> = mapOf(
        "permission" to setOf("permission_retiree", "permission_remise", "permission_changee"),
        "crash" to setOf("app_plantee"),
        "anr" to setOf("app_bloquee"),
        "demarrage" to setOf("app_demarree"),
        "arret" to setOf("app_arretee"),
    )

    fun valider(texte: String?): List<FaitJournal>? {
        if (texte == null || texte.length > TEXTE_MAX) return null
        val o = Json.analyserObjet(texte) ?: return null
        if (o.champs.keys != setOf("v", "faits") || o.entier("v") != V) return null
        val l = o.liste("faits")?.takeIf { it.size in 1..MAX_FAITS } ?: return null
        val r = ArrayList<FaitJournal>()
        for (x in l) {
            val f = x.enObjet()?.let { ObjetJson(it) } ?: return null
            if (f.champs.keys != setOf("app", "boot_id", "elapsed_ms", "sorte", "code", "valeurs")) return null
            val sorte = f.texte("sorte") ?: return null
            val code = f.texte("code") ?: return null
            if (code !in (SORTES[sorte] ?: return null)) return null
            val vo = f.champs["valeurs"]?.enObjet() ?: return null
            val valeurs = LinkedHashMap<String, String?>()
            for ((k, v) in vo) valeurs[k] = v.enEntier()?.toString() ?: v.enTexte() ?: return null
            r += FaitJournal.valide(f.texte("app"), f.texte("boot_id"), f.entier("elapsed_ms"), sorte, code, valeurs) ?: return null
        }
        return r
    }

    /**
     * Le boot_id commun de la famille, calculé comme ADS (SignalFamille.bootId, jaivu-design) : « k » + 32 hexa de
     * SHA-256(« jaivu-demarrage/1| » + boot_id du noyau), sinon « c » + 32 hexa de SHA-256(domaine + « compte| » + n),
     * sinon "". PUR : [noyau] = /proc/sys/kernel/random/boot_id, [compte] = Settings.Global.BOOT_COUNT.
     */
    fun bootFamille(noyau: String?, compte: Int): String {
        val d = "jaivu-demarrage/1|"
        val n = noyau?.trim()?.lowercase() ?: ""
        if (Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$").matches(n)) return "k" + empreinte(d + n)
        if (compte >= 1) return "c" + empreinte(d + "compte|" + compte)
        return ""
    }

    private fun empreinte(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).take(16).joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

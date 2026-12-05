package com.jarvis.jaiview.coeur

import android.content.Context
import androidx.fragment.app.Fragment
import org.json.JSONObject
import java.security.MessageDigest

/**
 * LA CASE « J'APPROUVE » (27 nov. 2026, décision d'Erick) : le manifeste coché EST la vérité du projet.
 *  - Un seul manifeste coché par projet : cocher un nouveau remplace l'ancien (décochage automatique).
 *  - Ce qui n'est pas dans le manifeste coché n'est pas la vérité : ce ne sont que des idées.
 *  - Seul Erick coche, avec SA clé (le pouce), jamais une session ni un Claude : le message est signé par la
 *    clé du propriétaire, comme « supprimer un projet ».
 *
 * Forme : un message du projet « [approbation/1] {json} » ; le dernier de ces messages écrits par Erick, signés
 * par sa clé (pas par une session), fait foi. Il vise le fichier par son EMPREINTE (SHA-256 du texte complet) :
 * un caractère changé = plus approuvé. Rien n'est jamais effacé : décocher écrit un message « retire ».
 * Un lecteur (l'app, un Claude) refait le SHA-256 du texte qu'il a sous les yeux et revérifie la signature.
 */
object Approbation {
    const val PREFIXE = "[approbation/1]"
    private val HEX32 = Regex("^[0-9a-f]{32}$")
    private val HEX64 = Regex("^[0-9a-f]{64}$")
    private const val PREFS = "projets_manifeste"

    /** Le manifeste coché d'un projet. `remplace` = l'id du fichier qui était coché avant (vide = première version). */
    data class Coche(val fichier: String, val nom: String, val empreinte: String, val remplace: String, val ts: Long, val n: Int)

    /** Un fichier est « le manifeste » si son nom le dit. Les autres fichiers sont des idées, jamais la vérité. */
    fun estManifeste(nom: String) = nom.contains("MANIFESTE", ignoreCase = true)

    fun empreinte(texte: String): String =
        MessageDigest.getInstance("SHA-256").digest(texte.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    /** Ce que dit un message d'approbation (forme vérifiée), ou null si ce n'en est pas un. `approuve` faux = « retire ». */
    data class Lu(val fichier: String, val nom: String, val empreinte: String, val remplace: String, val approuve: Boolean, val utc: Long)

    fun lire(texte: String): Lu? {
        if (!texte.startsWith(PREFIXE)) return null
        return try {
            val o = JSONObject(texte.removePrefix(PREFIXE).trim())
            val f = o.getString("fichier"); val e = o.getString("empreinte"); val etat = o.getString("etat")
            require(o.optInt("v") == 1 && HEX32.matches(f) && HEX64.matches(e) && (etat == "approuve" || etat == "retire"))
            val r = o.optString("remplace").takeIf { HEX32.matches(it) } ?: ""
            Lu(f, o.optString("nom").take(120), e, r, etat == "approuve", o.optLong("utc"))
        } catch (_: Exception) { null }
    }

    /**
     * Rejoue les nouveaux messages d'un projet sur l'état courant. Ne compte que les messages d'Erick,
     * à signature valide ET signés par sa clé (parSession faux) : une session, claude-termux ou claude.ai ne cochent jamais.
     */
    fun rejouer(ctx: Context, nouveaux: List<ProjetsPorte.Msg>, courante: Coche?): Coche? {
        val erick = ProjetsPorte.proprietaire(ctx)
        var c = courante
        for (m in nouveaux.sortedBy { it.n }) {
            if (m.action != "ecrire" || m.de != erick || !m.signatureOk || m.parSession) continue
            val l = lire(m.texte) ?: continue
            if (l.approuve) c = Coche(l.fichier, l.nom, l.empreinte, l.remplace, m.ts, m.n)
            else if (c?.fichier == l.fichier) c = null
        }
        return c
    }

    // ---- gardé pour l'affichage hors de l'écran du projet (la vérité reste dans les messages signés) ----
    fun noter(ctx: Context, projet: String, c: Coche?) {
        if (!HEX32.matches(projet)) return
        val e = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (c == null) e.remove(projet)
        else e.putString(projet, JSONObject().put("f", c.fichier).put("nom", c.nom).put("e", c.empreinte).put("r", c.remplace).put("ts", c.ts).put("n", c.n).toString())
        e.apply()
    }

    fun gardee(ctx: Context, projet: String): Coche? = try {
        val o = JSONObject(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(projet, null) ?: return null)
        Coche(o.getString("f"), o.optString("nom"), o.optString("e"), o.optString("r"), o.optLong("ts"), o.optInt("n"))
    } catch (_: Exception) { null }

    /**
     * Écrit l'approbation (ou le retrait) : message signé par la CLÉ d'Erick, après son pouce.
     * `remplace` = le fichier coché jusqu'ici (décoché d'office par ce message).
     */
    fun envoyer(
        f: Fragment, projet: String, fichier: String, nom: String, empreinte: String, remplace: String, approuve: Boolean,
        titre: String, texte: String, ok: () -> Unit, echec: (String) -> Unit,
    ) {
        val j = JSONObject().put("v", 1).put("fichier", fichier).put("nom", nom).put("empreinte", empreinte)
            .put("etat", if (approuve) "approuve" else "retire").put("remplace", remplace).put("utc", System.currentTimeMillis() / 1000)
        val corps = JSONObject().put("action", "ecrire").put("projet", projet).put("texte", "$PREFIXE $j")
        ProjetsPorte.envoyerParCle(f, corps, titre, texte, ok = { ok() }, echec = echec, suivre = true)
    }

    /** Premier manifeste d'un projet (modèle court, en français) : un manifeste par projet. */
    fun modele(titre: String, but: String, date: String): String = buildString {
        append("# MANIFESTE — ").append(titre).append(" — v1.0 (").append(date).append(")\n\n")
        append("Ce manifeste est LA vérité du projet. Ce qui est ici, une fois coché par Erick, vaut. ")
        append("Ce qui n'y est pas n'est qu'une idée ou une suggestion.\n\n")
        append("## 0. QUI APPROUVE\n\n")
        append("approbation.moyen = la case « J'approuve » de Jarvis, à côté de ce fichier ; seul Erick la coche, avec sa clé\n")
        append("approbation.une_seule_case = une seule version cochée par projet ; cocher la nouvelle décoche l'ancienne\n")
        append("version_approuvee_actuelle = AUCUNE\n\n")
        append("## 1. BUT\n\n")
        append("but = ").append(if (but.isBlank()) "à écrire" else but.trim()).append("\n\n")
        append("## 2. DÉCIDÉ (par Erick)\n\n(rien encore)\n\n")
        append("## 3. PROPOSÉ (pas encore tranché)\n\n(rien encore)\n\n")
        append("## 4. À TRANCHER\n\n(rien encore)\n\n")
        append("## JOURNAL DES CHANGEMENTS\n\n")
        append("v1.0 — ").append(date).append(" — création du manifeste\n")
    }

    /** Nom de fichier du premier manifeste : « MANIFESTE-<TITRE>-v1.0.md » (lettres, chiffres, tirets). */
    fun nomModele(titre: String): String {
        val sans = java.text.Normalizer.normalize(titre, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        val slug = sans.uppercase().replace(Regex("[^A-Z0-9]+"), "-").trim('-').take(40).ifEmpty { "PROJET" }
        return "MANIFESTE-$slug-v1.0.md"
    }
}

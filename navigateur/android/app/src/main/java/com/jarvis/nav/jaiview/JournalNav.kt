package com.jarvis.nav.jaiview

import android.content.Context
import android.os.SystemClock
import android.util.Log
import org.json.JSONObject
import java.io.File

/**
 * Le journal de JaiView, au format prévu pour le cloud (une ligne JSON par entrée,
 * fichier journal-cloud.jsonl ; l'envoi viendra par le relais) :
 *   - le site = identifiant anonyme (IdSite), JAMAIS son nom ; toutes ses pages = « content » ;
 *   - mode, niveau, verdict, scripts par classe (même domaine, tiers connu, traqueur, inconnu) ;
 *   - les traqueurs par leur nom de catalogue, les tiers connus par leur domaine, les inconnus
 *     par leur identifiant anonyme ;
 *   - l'horloge du téléphone (boot_id + elapsed_ms, puis utc) et le modèle actif au moment de l'action.
 * Jamais : contenu de page, champ de formulaire, cookie, jeton, chemin d'adresse.
 * Logcat (étiquette JAIVIEW_ETAT) reçoit la même ligne, donc lui aussi sans nom de site.
 */
object JournalNav {
    /** Le modèle qui pilote JaiView ; « aucun » tant que le réglage du cloud n'est pas relié. */
    @Volatile var modeleActif = "aucun"

    private val bootId: String by lazy {
        try { File("/proc/sys/kernel/random/boot_id").readText().trim().replace("-", "").take(32) } catch (_: Exception) { "" }
    }

    @Synchronized fun entree(ctx: Context, quoi: String, champs: JSONObject) {
        champs.put("v", 1).put("quoi", quoi).put("boot_id", bootId).put("elapsed_ms", SystemClock.elapsedRealtime())
            .put("utc", System.currentTimeMillis()).put("modele", modeleActif)
        val ligne = champs.toString()
        Log.i("JAIVIEW_ETAT", ligne)
        try {
            val f = File(ctx.filesDir, "journal-cloud.jsonl")
            f.appendText(ligne + "\n")
            if (f.length() > 4_000_000) f.writeText(f.readLines().takeLast(10_000).joinToString("\n", postfix = "\n"))
            EtatNav.mesure(ctx, EtatNav.JOURNAL_ECRITURE, true)
        } catch (_: Exception) { EtatNav.mesure(ctx, EtatNav.JOURNAL_ECRITURE, false) }
    }
}

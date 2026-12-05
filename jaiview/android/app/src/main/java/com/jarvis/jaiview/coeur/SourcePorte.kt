package com.jarvis.jaiview.coeur

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.fragment.app.Fragment
import org.json.JSONObject
import java.util.Base64

/**
 * La vraie source : la question part comme un ORDRE signé par la clé de session (une empreinte
 * l'ouvre pour 12 h) vers le poste, par le guichet et la porte. Le poste répond par la porte ;
 * on relève la boîte d'Erick avec des relèves signées par la même session. On ne croit que :
 *   - une réponse de la porte signée par la clé de la porte (table signée par Erick) ;
 *   - une réponse du poste signée par la clé du poste inscrite dans cette même table.
 * Un refus (modèle non réglé, non permis, refusé par le fournisseur du modèle) est affiché tel quel.
 */
class SourcePorte(private val fragment: Fragment) : SourceReponse {
    private val principal = Handler(Looper.getMainLooper())
    @Volatile private var arrete = false
    @Volatile private var detache = false
    @Volatile private var garde: ((String) -> Unit)? = null

    override fun demander(poste: String, question: String, rappels: SourceReponse.Rappels): Boolean {
        val ctx = fragment.requireContext().applicationContext
        val r = Guichet.reglages(ctx) ?: return false
        val (table, octets) = CleProprietaire.derniereTable(ctx) ?: return false
        val pubPoste = try {
            val c = JSONObject(String(octets, Charsets.UTF_8)).getJSONObject("identites").getJSONObject(poste).getString("cle")
            Base64.getDecoder().decode(c).also { require(it.size == 32) }
        } catch (_: Exception) { return false }
        arrete = false
        detache = false
        val gardeIci = garde
        garde = null
        val debut = System.currentTimeMillis()
        fun ui(f: () -> Unit) = principal.post { if (!arrete && !detache && fragment.isAdded) f() }
        fun t(l: String) = JournalTerminal.ecrire(poste, l)
        fun finir(texte: String) {
            // Gardée d'abord, depuis ce fil : la réponse ne dépend pas de l'écran.
            if (!arrete) try { gardeIci?.invoke(texte) } catch (_: Exception) {}
            JournalTerminal.finAttente(poste)
            DecoupeReponse.decouper(ctx, texte).gestes.forEach { g ->
                t(ctx.getString(if (g.etat == DecoupeReponse.Etat.KO) com.jarvis.jaiview.R.string.jv_terminal_geste_ko
                                else com.jarvis.jaiview.R.string.jv_terminal_geste_ok, g.texte))
            }
            if (!arrete) try { Notifs.reponse(ctx, poste, DecoupeReponse.decouper(ctx, texte).corps) } catch (_: Exception) {}
            ui { rappels.morceau(texte); rappels.fin(((System.currentTimeMillis() - debut) / 1000).toInt()) }
        }

        Session.obtenir(fragment, ok = { sg ->
            val prefs = ctx.getSharedPreferences("porte", Context.MODE_PRIVATE)
            Thread {
                try {
                    fun signe(e: LinkedHashMap<String, Any>) = Guichet.signer(e, sg)
                    val ordre = signe(Guichet.enveloppe(r.nom, poste, "ordre", question))
                    t("$ ordre ${JournalTerminal.court(ordre["id"])} erick → $poste (${question.length} car.), signé par la session")
                    ui { rappels.etape("Envoyé à la porte", "Signé par ta session (sans empreinte).") }
                    val d = Guichet.envoyer(r, ordre, listOf(signe(Guichet.releve(r.nom, ordre["id"] as String, 0))), table.porte, sg.entete)
                    if (!d.optBoolean("acceptee")) { t("  porte : REFUSÉ ${d.optString("raison")}"); finir("Refusé par la porte : " + d.optString("raison")); return@Thread }
                    t("  porte : accepté, journal n° ${d.optInt("n")} (réponse signée par la porte ✓)")
                    ui { rappels.etape("Accepté par la porte", "$poste a reçu l'ordre (journal n° ${d.optInt("n")}).") }
                    var maxN = prefs.getInt("acquitte_" + r.nom, 0)
                    val limite = System.currentTimeMillis() + ATTENTE_MAX_MS
                    var premier = true
                    val debutAttente = System.currentTimeMillis()
                    JournalTerminal.attente(poste, debutAttente)
                    ui { rappels.attente(debutAttente) }
                    while (System.currentTimeMillis() < limite) {
                        if (arrete) { JournalTerminal.finAttente(poste); return@Thread }
                        Thread.sleep(if (premier) 3000L else 4000L)
                        premier = false
                        val rel = signe(Guichet.enveloppe(r.nom, "porte", "releve", maxN.toString()))
                        val rep = Guichet.envoyer(r, rel, listOf(signe(Guichet.releve(r.nom, rel["id"] as String, 0))), table.porte, sg.entete)
                        if (!rep.optBoolean("acceptee")) { t("  relève : REFUSÉE ${rep.optString("raison")}"); finir("Relève refusée : " + rep.optString("raison")); return@Thread }
                        val nb = rep.optJSONArray("envois")?.length() ?: 0
                        if (nb > 0) t("$ relève boîte erick après n° $maxN → $nb envoi(s)")
                        val envois = rep.optJSONArray("envois") ?: continue
                        var trouve: JSONObject? = null
                        for (k in 0 until envois.length()) {
                            val e = envois.getJSONObject(k)
                            maxN = maxOf(maxN, e.optInt("n"))
                            val o = e.getJSONObject("enveloppe")
                            if (o.optString("genre") == "reponse" && o.optString("ref") == ordre["id"] && o.optString("de") == poste) trouve = o
                        }
                        prefs.edit().putInt("acquitte_" + r.nom, maxN).apply()
                        if (trouve != null) {
                            if (!Guichet.envoiSigne(trouve, pubPoste)) { com.jarvis.jaiview.etat.EtatsJarvis.mesurer("signatures", "reponse"); t("  réponse ${JournalTerminal.court(trouve.optString("id"))} : IGNORÉE, pas signée par $poste"); finir("Réponse ignorée : pas signée par $poste."); return@Thread }
                            t("  réponse ${JournalTerminal.court(trouve.optString("id"))} de $poste : signature ✓ (${trouve.optString("corps").length} car., ${(System.currentTimeMillis() - debut) / 1000} s)")
                            ui { rappels.etape("Réponse signée par $poste", "Vérifiée avec sa clé de la table signée.") }
                            finir(trouve.optString("corps"))
                            return@Thread
                        }
                        JournalTerminal.attente(poste, debutAttente)
                        ui { rappels.attente(debutAttente) }
                    }
                    t("  pas de réponse de $poste dans le délai")
                    finir("Pas de réponse de $poste dans le délai. Elle arrivera peut-être : repose la question plus tard.")
                } catch (e: Guichet.Echec) {
                    t("  échec : ${e.raison}"); finir("Pas fait : " + e.raison)
                } catch (e: Exception) {
                    t("  échec : ${e.javaClass.simpleName}"); finir("Pas fait : " + e.javaClass.simpleName)
                }
            }.start()
        }, echec = { t("$ session : pas ouverte ($it)"); finir("Pas fait : $it") })
        return true
    }

    override fun arreter() { arrete = true }
    override fun detacher() { detache = true }
    override fun garder(f: (String) -> Unit) { garde = f }

    companion object { const val ATTENTE_MAX_MS = 120_000L }
}

package com.jarvis.jaiview.coeur

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.fragment.app.Fragment
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

/**
 * Serveurs MCP externes (24 nov. 2026, modèle d'Erick) : Réglages › Ajouter un serveur → un nom →
 * une empreinte → une adresse à coller dans claude.ai ou chatgpt.com. Rien d'autre à configurer.
 *
 * Sous le capot : le connecteur donne la clé publique du nom (dérivée chez lui) ; JARVIS signe avec
 * la CLÉ d'Erick (empreinte) une délégation {nom, clé} et un accès de 12 h ; la porte les garde au
 * journal. L'adresse contient la délégation (signature comprise) : le connecteur la revérifie à
 * chaque appel, et la porte refuse tout hors d'un accès ouvert. « Ouvrir l'accès » = une empreinte.
 */
object ServeursMcp {
    private const val PREFS = "serveurs_mcp"
    private const val CLE = "liste"
    private val NOM = Regex("^[a-z][a-z0-9-]{1,39}$")
    private val principal = Handler(Looper.getMainLooper())

    data class Serveur(val nom: String, val cle: String, val url: String, val accesFin: Long)

    fun connecteur(ctx: Context): String? = try {
        JSONObject(ctx.assets.open("porte.json").bufferedReader().use { it.readText() }).getString("connecteur")
            .takeIf { it.startsWith("https://") && !it.endsWith("/") }
    } catch (_: Exception) { null }

    fun nomValide(n: String) = NOM.matches(n)

    fun liste(ctx: Context): List<Serveur> = try {
        val a = JSONArray(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(CLE, "[]"))
        (0 until minOf(a.length(), 50)).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val n = o.optString("nom"); val u = o.optString("url")
            if (!NOM.matches(n) || !u.startsWith("https://")) null else Serveur(n, o.optString("cle"), u, o.optLong("acces_fin"))
        }
    } catch (_: Exception) { emptyList() }

    private fun garder(ctx: Context, l: List<Serveur>) {
        val a = JSONArray()
        l.forEach { a.put(JSONObject().put("nom", it.nom).put("cle", it.cle).put("url", it.url).put("acces_fin", it.accesFin)) }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(CLE, a.toString()).apply()
    }

    private fun maj(ctx: Context, s: Serveur) = garder(ctx, listOf(s) + liste(ctx).filter { it.nom != s.nom })

    private fun b64u(b: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(b)

    /** Génération de l'adresse (16 hex) : une nouvelle à chaque création ou régénération = une nouvelle clé. */
    private fun nouvelleGeneration(): String = ByteArray(8).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    private fun cleDuNom(base: String, nom: String, gen: String): String {
        val c = URL("$base/cle?nom=$nom&gen=$gen").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000; c.readTimeout = 40_000; c.instanceFollowRedirects = false
            if (c.responseCode != 200) throw Guichet.Echec("connecteur_${c.responseCode}")
            val o = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val cle = o.getString("cle")
            require(o.getString("nom") == nom && Base64.getDecoder().decode(cle).size == 32)
            return cle
        } finally { c.disconnect() }
    }

    private fun acces(r: Guichet.Reglages, nom: String, fin: Long) =
        Guichet.enveloppe(r.nom, "porte", "projet", Guichet.canonique(linkedMapOf("action" to "acces", "expire" to fin, "nom" to nom, "projet" to "")))

    /**
     * Crée le serveur `nom` (ou RÉGÉNÈRE son adresse s'il existe : nouvelle clé, mêmes projets,
     * l'ancienne adresse ne marche plus) et ouvre son accès pour 12 h. Une seule empreinte.
     */
    fun creer(f: Fragment, nom: String, ok: (Serveur) -> Unit, echec: (String) -> Unit, regenerer: Boolean = false) {
        val ctx = f.requireContext().applicationContext
        val r = Guichet.reglages(ctx) ?: return echec("guichet_absent")
        val base = connecteur(ctx) ?: return echec("connecteur_absent")
        val table = CleProprietaire.derniereTable(ctx)?.first ?: return echec("aucune_table_signee")
        if (!NOM.matches(nom)) return echec("nom_invalide")
        val gen = nouvelleGeneration()
        Thread {
            val cle = try { cleDuNom(base, nom, gen) } catch (e: Guichet.Echec) { principal.post { echec(e.raison) }; return@Thread }
                      catch (e: Exception) { principal.post { echec(e.javaClass.simpleName) }; return@Thread }
            principal.post {
                Empreinte.confirmer(f, if (regenerer) "Régénérer l'adresse de « $nom »" else "Créer le serveur MCP « $nom »",
                    if (regenerer) "Nouvelle adresse : l'ancienne ne marchera plus. Les projets sont gardés." else "Ta clé signe la délégation et ouvre l'accès 12 h.", ok = {
                    val fin = System.currentTimeMillis() / 1000 + r.sessionS
                    val sg = SigneurProprietaire
                    val prep = try {
                        val d = Guichet.signer(Guichet.enveloppe(r.nom, "porte", "projet",
                            Guichet.canonique(linkedMapOf("action" to "externe", "cle" to cle, "nom" to nom, "projet" to ""))), sg)
                        val rd = Guichet.signer(Guichet.releve(r.nom, d["id"] as String, 0), sg)
                        val a = Guichet.signer(acces(r, nom, fin), sg)
                        val ra = Guichet.signer(Guichet.releve(r.nom, a["id"] as String, 0), sg)
                        listOf(d, rd, a, ra)
                    } catch (e: Exception) { null }
                    if (prep == null) { echec("signature_impossible"); return@confirmer }
                    val (d, rd, a, ra) = prep
                    Thread {
                        val res: Any = try {
                            val r1 = Guichet.envoyer(r, d, listOf(rd), table.porte, null)
                            if (!r1.optBoolean("acceptee")) "refus_" + r1.optString("raison")
                            else {
                                val r2 = Guichet.envoyer(r, a, listOf(ra), table.porte, null)
                                val sig = Base64.getDecoder().decode(d["sig"] as String)
                                val url = "$base/s/$nom.${d["id"]}.${d["ts"]}.${b64u(sig)}.$gen/mcp"
                                Serveur(nom, cle, url, if (r2.optBoolean("acceptee")) fin else 0L).also {
                                    maj(ctx, it)
                                    Notifs.alerte(ctx, "mcp-" + nom, if (regenerer) "Adresse régénérée : « $nom »" else "Serveur MCP créé : « $nom »",
                                        "Signé par ta clé de propriétaire. Accès ouvert 12 h.")
                                }
                            }
                        } catch (e: Guichet.Echec) { e.raison } catch (e: Exception) { e.javaClass.simpleName }
                        principal.post { if (res is Serveur) ok(res) else echec(res as String) }
                    }.start()
                }, echec = echec)
            }
        }.start()
    }

    /** Ouvre (12 h) ou ferme l'accès d'un serveur. Une empreinte. */
    fun regler(f: Fragment, s: Serveur, ouvrir: Boolean, ok: (Serveur) -> Unit, echec: (String) -> Unit) {
        val ctx = f.requireContext().applicationContext
        val r = Guichet.reglages(ctx) ?: return echec("guichet_absent")
        val table = CleProprietaire.derniereTable(ctx)?.first ?: return echec("aucune_table_signee")
        Empreinte.confirmer(f, if (ouvrir) "Ouvrir l'accès de « ${s.nom} »" else "Fermer l'accès de « ${s.nom} »",
            if (ouvrir) "Pour 12 h au plus. Tu peux le fermer avant." else "Il ne pourra plus rien lire ni écrire.", ok = {
            val fin = if (ouvrir) System.currentTimeMillis() / 1000 + r.sessionS else 0L
            val prep = try {
                val a = Guichet.signer(acces(r, s.nom, fin), SigneurProprietaire)
                a to Guichet.signer(Guichet.releve(r.nom, a["id"] as String, 0), SigneurProprietaire)
            } catch (e: Exception) { null }
            if (prep == null) { echec("signature_impossible"); return@confirmer }
            Thread {
                val res: Any = try {
                    val rep = Guichet.envoyer(r, prep.first, listOf(prep.second), table.porte, null)
                    if (rep.optBoolean("acceptee")) s.copy(accesFin = fin).also { maj(ctx, it) } else "refus_" + rep.optString("raison")
                } catch (e: Guichet.Echec) { e.raison } catch (e: Exception) { e.javaClass.simpleName }
                principal.post { if (res is Serveur) ok(res) else echec(res as String) }
            }.start()
        }, echec = echec)
    }

    /** Retire le serveur : la porte ne le connaît plus ; son adresse ne sert plus à rien. Une empreinte. */
    fun retirer(f: Fragment, s: Serveur, ok: () -> Unit, echec: (String) -> Unit) {
        val ctx = f.requireContext().applicationContext
        val r = Guichet.reglages(ctx) ?: return echec("guichet_absent")
        val table = CleProprietaire.derniereTable(ctx)?.first ?: return echec("aucune_table_signee")
        Empreinte.confirmer(f, "Retirer « ${s.nom} »", "Son adresse ne marchera plus. Pour revenir, il faudra le recréer.", ok = {
            val prep = try {
                val a = Guichet.signer(Guichet.enveloppe(r.nom, "porte", "projet",
                    Guichet.canonique(linkedMapOf("action" to "retirer", "nom" to s.nom, "projet" to ""))), SigneurProprietaire)
                a to Guichet.signer(Guichet.releve(r.nom, a["id"] as String, 0), SigneurProprietaire)
            } catch (e: Exception) { null }
            if (prep == null) { echec("signature_impossible"); return@confirmer }
            Thread {
                val res: String? = try {
                    val rep = Guichet.envoyer(r, prep.first, listOf(prep.second), table.porte, null)
                    if (rep.optBoolean("acceptee") || rep.optString("raison") == "externe_invalide") {
                        garder(ctx, liste(ctx).filter { it.nom != s.nom }); null
                    } else "refus_" + rep.optString("raison")
                } catch (e: Guichet.Echec) { e.raison } catch (e: Exception) { e.javaClass.simpleName }
                principal.post { if (res == null) ok() else echec(res) }
            }.start()
        }, echec = echec)
    }
}

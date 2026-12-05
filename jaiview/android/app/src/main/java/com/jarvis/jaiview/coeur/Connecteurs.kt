package com.jarvis.jaiview.coeur

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.fragment.app.Fragment
import com.jarvis.jaiview.porte.ConversationExterne
import com.jarvis.jaiview.porte.LigneConnecteur
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

/**
 * Connecteurs claude.ai « adresse signée » (0.17.2, conception d'Erick du 25 nov.).
 * Un NOM + le pouce d'Erick → un identifiant aléatoire (≥ 128 bits) montré UNE fois (adresse à coller dans claude.ai) ;
 * la clé de propriétaire (Keystore, comme les séries) signe une LIGNE qui ne porte que l'EMPREINTE de l'identifiant.
 * La ligne part par la porte (envoi signé par la même clé, même pouce) dans le projet « Connecteurs · claude.ai »
 * (Erick + claude-termux), d'où le connecteur Termux la lit et la revérifie. Révoquer = nouvelle ligne signée.
 * L'identifiant n'est JAMAIS gardé, journalisé, notifié ni écrit dans un projet : il ne vit qu'en mémoire jusqu'à l'écran.
 */
object Connecteurs {
    const val ASSET = "connecteurs.json"
    private const val PREFS = "connecteurs_claude_ai"
    private const val CLE_LISTE = "liste"
    private const val CLE_PROJET = "projet"
    private val principal = Handler(Looper.getMainLooper())

    /**
     * Ce que Jarvis garde : nom, empreinte, état (jamais l'identifiant). AG16 : le membre, les accès GitHub et le persona,
     * pour l'affichage seulement (ce qui compte est la ligne signée, relue par la porte).
     */
    data class Fiche(val nom: String, val empreinte: String, val actif: Boolean, val utc: Long,
                     val membre: String = "", val github: List<LigneConnecteur.Acces> = emptyList(), val persona: String = "")

    fun reglages(c: Context): LigneConnecteur.Reglages? =
        try { LigneConnecteur.lireReglages(c.assets.open(ASSET).use { it.readBytes() }, baseUrl(c) ?: com.jarvis.jaiview.BuildConfig.CONNECTEUR_BASE_URL.ifEmpty { return null }) } catch (_: Exception) { null }

    /**
     * AG05 (manifeste apigateway v0.6) : l'adresse de base des connecteurs est https://<hôte>/mcp/<inst>/, prise dans l'asset
     * apigateway.json (série jarvis) et l'inst gardé à l'inscription de la ligne. Plus d'IP de box. null tant que la ligne
     * n'est pas inscrite (l'ancienne adresse de build, hebergement.properties, ne sert alors qu'aux APK faites sur le téléphone).
     */
    fun baseUrl(c: Context): String? {
        val inst = c.getSharedPreferences("ligne_apigateway", Context.MODE_PRIVATE).getString("inst", null) ?: return null
        if (!Regex("^[0-9a-f]{32}$").matches(inst)) return null
        return try {
            val o = JSONObject(c.assets.open("apigateway.json").use { it.readBytes() }.toString(Charsets.UTF_8))
            "https://" + o.getString("hote") + o.getString("chemin_mcp") + inst + "/"
        } catch (_: Exception) { null }
    }

    fun disponible(c: Context): Boolean = reglages(c) != null && PorteJarvis.disponible(c)

    fun liste(c: Context): List<Fiche> = try {
        val comptePrincipal = reglages(c)?.githubComptePrincipal.orEmpty()
        val a = JSONArray(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(CLE_LISTE, "[]"))
        (0 until minOf(a.length(), 100)).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val e = o.optString("empreinte"); if (!Regex("^[0-9a-f]{64}$").matches(e)) return@mapNotNull null
            val gh = o.optJSONArray("github")?.let { g -> (0 until minOf(g.length(), 10)).mapNotNull { j ->
                g.optJSONObject(j)?.let { x ->
                    val br = x.optJSONArray("branches")?.let { b -> (0 until minOf(b.length(), 20)).map { k -> b.optString(k).take(100) } } ?: emptyList()
                    LigneConnecteur.Acces(x.optString("compte").take(39).ifEmpty { comptePrincipal }, x.optString("depot").take(100), x.optString("droit").take(20), br)
                } } } ?: emptyList()
            Fiche(o.optString("nom").take(80), e, o.optBoolean("actif"), o.optLong("utc"), o.optString("membre").take(40), gh, o.optString("persona").take(4000))
        }
    } catch (_: Exception) { emptyList() }

    private fun garder(c: Context, f: Fiche) {
        val l = listOf(f) + liste(c).filter { it.empreinte != f.empreinte }
        val a = JSONArray()
        l.forEach { x ->
            val gh = JSONArray().also { g -> x.github.forEach { acces ->
                g.put(JSONObject().put("compte", acces.compte).put("depot", acces.depot).put("droit", acces.droit).put("branches", JSONArray(acces.branches))) } }
            a.put(JSONObject().put("nom", x.nom).put("empreinte", x.empreinte).put("actif", x.actif).put("utc", x.utc).put("membre", x.membre)
                .put("github", gh).put("persona", x.persona))
        }
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(CLE_LISTE, a.toString()).apply()
    }

    /** Résultat d'une création : la fiche et l'adresse (à montrer une fois, jamais gardée). */
    class Cree(val fiche: Fiche, val adresse: CharArray)

    /**
     * AG16 : Erick choisit le membre au nom duquel agit le connecteur (un membre externe dont la clé est dans le Keystore
     * de l'app), pour chaque dépôt de la config (sur l'un des comptes GitHub) son accès et ses branches, et écrit le persona.
     * Tout est signé dans la ligne avec le reste ; sans accès ni persona, la ligne a les mêmes octets qu'avant AG16.
     */
    fun creer(f: Fragment, nom: String, membre: String, github: List<LigneConnecteur.Acces>, persona: String, titre: String, sous: String,
              ok: (Cree) -> Unit, echec: (String) -> Unit) {
        val ctx = f.requireContext().applicationContext
        val r = reglages(ctx) ?: return echec("connecteurs_absent")
        if (!LigneConnecteur.nomValide(r, nom)) return echec("nom_invalide")
        if (membre !in membresExternes(ctx)) return echec("membre_sans_cle")
        val acces = try { LigneConnecteur.accesValides(r, github) } catch (_: LigneConnecteur.Erreur) { return echec("github_acces") }
        if (!LigneConnecteur.personaValide(r, persona)) return echec("persona_invalide")
        Empreinte.confirmer(f, titre, sous, ok = {
            Thread {
                val res: Any = try {
                    val id = LigneConnecteur.nouvelId(r) { SecureRandom().nextBytes(it) }
                    val emp = LigneConnecteur.empreinte(id)
                    val utc = System.currentTimeMillis() / 1000
                    deposer(ctx, r, LigneConnecteur.ligne(r, nom, emp, true, utc, membre, acces.takeIf { it.isNotEmpty() }, persona.takeIf { it.isNotEmpty() }))
                    val fiche = Fiche(nom, emp, true, utc, membre, acces, persona).also { garder(ctx, it) }
                    Cree(fiche, LigneConnecteur.url(r, id).toCharArray())
                } catch (e: Guichet.Echec) { e.raison } catch (e: LigneConnecteur.Erreur) { e.motif } catch (e: Exception) { e.javaClass.simpleName }
                principal.post { if (res is Cree) ok(res) else echec(res as String) }
            }.start()
        }, echec = echec)
    }

    /**
     * Change les accès GitHub et le persona d'un connecteur ACTIF sans le recréer : même empreinte, donc même adresse,
     * même membre et même mémoire. Une nouvelle ligne active signée remplace l'ancienne (la porte garde la dernière).
     */
    fun modifier(f: Fragment, fiche: Fiche, github: List<LigneConnecteur.Acces>, persona: String, titre: String, sous: String,
                 ok: (Fiche) -> Unit, echec: (String) -> Unit) {
        val ctx = f.requireContext().applicationContext
        val r = reglages(ctx) ?: return echec("connecteurs_absent")
        // L'état du moment, pas la copie de l'écran : un connecteur révoqué entre-temps ne revient jamais.
        val fiche = liste(ctx).firstOrNull { it.empreinte == fiche.empreinte } ?: return echec("connecteur_revoque")
        if (!fiche.actif) return echec("connecteur_revoque")
        if (fiche.membre !in membresExternes(ctx)) return echec("membre_sans_cle")
        val acces = try { LigneConnecteur.accesValides(r, github) } catch (_: LigneConnecteur.Erreur) { return echec("github_acces") }
        if (!LigneConnecteur.personaValide(r, persona)) return echec("persona_invalide")
        Empreinte.confirmer(f, titre, sous, ok = {
            Thread {
                val res: Any = try {
                    val utc = System.currentTimeMillis() / 1000
                    deposer(ctx, r, LigneConnecteur.ligne(r, fiche.nom, fiche.empreinte, true, utc, fiche.membre, acces.takeIf { it.isNotEmpty() }, persona.takeIf { it.isNotEmpty() }))
                    fiche.copy(utc = utc, github = acces, persona = persona).also { garder(ctx, it) }
                } catch (e: Guichet.Echec) { e.raison } catch (e: LigneConnecteur.Erreur) { e.motif } catch (e: Exception) { e.javaClass.simpleName }
                principal.post { if (res is Fiche) ok(res) else echec(res as String) }
            }.start()
        }, echec = echec)
    }

    fun revoquer(f: Fragment, fiche: Fiche, titre: String, sous: String, ok: (Fiche) -> Unit, echec: (String) -> Unit) {
        val ctx = f.requireContext().applicationContext
        val r = reglages(ctx) ?: return echec("connecteurs_absent")
        Empreinte.confirmer(f, titre, sous, ok = {
            Thread {
                val res: Any = try {
                    deposer(ctx, r, LigneConnecteur.ligne(r, fiche.nom, fiche.empreinte, false, System.currentTimeMillis() / 1000))
                    fiche.copy(actif = false).also { garder(ctx, it) }
                } catch (e: Guichet.Echec) { e.raison } catch (e: LigneConnecteur.Erreur) { e.motif } catch (e: Exception) { e.javaClass.simpleName }
                // 0.18.0 : une révocation non déposée reste visible (orange) jusqu'à ce qu'elle soit refaite.
                com.jarvis.jaiview.etat.EtatsJarvis.revocation(ctx, fiche.empreinte, res is Fiche)
                principal.post { if (res is Fiche) ok(res) else echec(res as String) }
            }.start()
        }, echec = echec)
    }

    /**
     * Dans les 30 s du pouce : la ligne est signée par la clé de propriétaire, puis déposée par la porte (envoi signé
     * par la même clé, jamais une session) dans le projet des connecteurs, trouvé ou créé (Erick + membre). Hors du fil principal.
     */
    /**
     * AG16 : les membres qu'Erick peut choisir pour un NOUVEAU connecteur : les membres externes dont la clé est dans le
     * Keystore de l'app (porte-locale.json, cles_externes). Un autre membre serait refusé à chaque appel (« membre_sans_cle »).
     */
    fun membresExternes(c: Context): List<String> = PorteJarvis.conf(c)?.clesExternes?.keys?.sorted() ?: emptyList()

    /**
     * 3 déc. 2026 (Erick : « quand je choisis un nom et que j'ajoute un connecteur, il est dedans ») : le Terminal de
     * chaque membre. Un connecteur créé pour l'un d'eux part tout de suite vers CE Terminal (envoi au paquet exact,
     * permission de la famille : seule une app signée par la clé d'Erick le reçoit) ; il s'y branche au prochain lancement.
     */
    val TERMINAUX: Map<String, String> = mapOf(
        // Noms lus dans serie.properties (série maître seulement ; vide chez les clients).
        "claude-terminal" to com.jarvis.jaiview.BuildConfig.PAQUET_TERMINAL,
        "claude-backend" to com.jarvis.jaiview.BuildConfig.PAQUETS_TERMINAUX_LECTURE.split(',').getOrElse(0) { "" },
        "claude-frontend" to com.jarvis.jaiview.BuildConfig.PAQUETS_TERMINAUX_LECTURE.split(',').getOrElse(1) { "" },
    ).filterValues { it.isNotEmpty() }

    /** Résultat de l'envoi : 1 reçu, 2 adresse refusée, 3 Debian pas prête, 4 erreur d'écriture, 0 pas de réponse (app absente). */
    fun envoyerAuTerminal(c: Context, membre: String, adresse: CharArray, fin: (Int) -> Unit) {
        val paquet = TERMINAUX[membre] ?: return fin(-1)
        val i = android.content.Intent("$paquet.CONNECTEUR").setPackage(paquet).putExtra("adresse", String(adresse))
        c.sendOrderedBroadcast(i, com.jarvis.jaiview.BuildConfig.PERMISSION_FAMILLE, object : android.content.BroadcastReceiver() {
            override fun onReceive(x: Context, r: android.content.Intent) { fin(resultCode) }
        }, principal, 0, null, null)
    }

    /** AG04 : le projet des connecteurs, interdit aux outils MCP des membres (n° 2239). */
    fun projetConnu(c: Context): String? = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(CLE_PROJET, null)

    private fun deposer(ctx: Context, r: LigneConnecteur.Reglages, ligne: String) {
        val g = Guichet.reglages(ctx) ?: throw Guichet.Echec("guichet_absent")
        val (table, _) = CleProprietaire.derniereTable(ctx) ?: throw Guichet.Echec("aucune_table_signee")
        val sig = java.util.Base64.getDecoder().decode(CleProprietaire.signerOctets(LigneConnecteur.octetsASigner(r, ligne)))
        fun envoi(corps: String): JSONObject {
            val e = Guichet.signer(Guichet.enveloppe(g.nom, "porte", "projet", corps), SigneurProprietaire)
            return Guichet.envoyer(g, e, listOf(Guichet.signer(Guichet.releve(g.nom, e["id"] as String, 0), SigneurProprietaire)), table.porte, null)
        }
        val pid = projet(ctx, r, g.nom, ::envoi)
        val corps = ConversationExterne.corpsEcrire(pid, LigneConnecteur.message(r, ligne, sig))
        val rep = envoi(corps)
        if (!rep.optBoolean("acceptee")) {
            if (rep.optString("raison") in setOf("projet_inconnu", "projet_ferme")) ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(CLE_PROJET).apply()
            throw Guichet.Echec(rep.optString("raison"))
        }
        // AG04 (n° 2239) : la copie locale que relit le registre de la ligne apigateway ; chaque ligne y est revérifiée.
        LignesConnecteurs.ajouter(ctx, pid, rep.optLong("n"), g.nom, corps)
        JournalTerminal.ecrire(r.membre, "$ ligne connecteur déposée (n° ${rep.optInt("n")}), signée par la clé de propriétaire")
    }

    /** Le projet des connecteurs : gardé, sinon retrouvé (titre + créateur + seul membre), sinon créé. */
    private fun projet(ctx: Context, r: LigneConnecteur.Reglages, proprio: String, envoi: (String) -> JSONObject): String {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(CLE_PROJET, null)?.takeIf { Regex("^[0-9a-f]{32}$").matches(it) }?.let { return it }
        val a = envoi(ConversationExterne.corpsLire("", 0)).optJSONObject("etat")?.optJSONArray("projets")
        for (i in 0 until (a?.length() ?: 0)) {
            val f = a!!.getJSONObject(i)
            val m = f.optJSONArray("membres")
            if (f.optString("titre") == r.titreProjet && f.optString("createur") == proprio && m?.length() == 1 && m.optString(0) == r.membre && f.optLong("ferme") == 0L)
                return f.getString("projet").also { prefs.edit().putString(CLE_PROJET, it).apply() }
        }
        val pid = ProjetsPorte.nouvelId()
        val cr = envoi(ConversationExterne.corpsCreer(pid, r.titreProjet, r.membre))
        if (!cr.optBoolean("acceptee")) throw Guichet.Echec(cr.optString("raison"))
        prefs.edit().putString(CLE_PROJET, pid).apply()
        return pid
    }
}

/**
 * AG04 (proposition de claude-termux, n° 2239) : la copie locale, en ajout seul, des lignes de connecteur que la porte a
 * ACCEPTÉES (filesDir/connecteurs/lignes.jsonl). Le registre de la ligne apigateway la relit et repasse CHAQUE ligne par
 * RegistreConnecteurs.appliquer, qui revérifie la signature d'Erick : un fichier trafiqué ne donne rien. Le projet de la
 * porte reste la trace publique.
 */
object LignesConnecteurs {
    private fun fichier(c: Context) = java.io.File(java.io.File(c.filesDir, "connecteurs").apply { mkdirs() }, "lignes.jsonl")

    @Synchronized fun ajouter(c: Context, pid: String, n: Long, de: String, corps: String) {
        val o = JSONObject().put("pid", pid).put("n", n).put("envoi", JSONObject().put("de", de).put("corps", corps))
        fichier(c).appendText(o.toString() + "\n")
    }

    @Synchronized fun toutes(c: Context): List<String> = fichier(c).takeIf { it.exists() }?.readLines()?.filter { it.isNotBlank() } ?: emptyList()
}

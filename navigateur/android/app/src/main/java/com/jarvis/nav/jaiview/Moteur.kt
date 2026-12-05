package com.jarvis.nav.jaiview

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.WebExtension

/**
 * Ce qui doit survivre à l'écran : le moteur Gecko, LA session (la page ouverte), la laisse
 * (extension intégrée) et ses deux prises, et l'état de navigation. Un écran recréé (thème
 * changé, rotation, retour puis réouverture) se rebranche ici au lieu de tout perdre : la page
 * reste, le mode continue d'arriver à la laisse, les comptes continuent.
 */
object Moteur {
    /** L'écran branché en ce moment (null entre deux écrans). */
    interface Ecouteur {
        fun connexionVue()
        fun laisseEnPanne(raison: String)
    }

    @Volatile var ecouteur: Ecouteur? = null
    /** Pour EtatNav (NV1) depuis les délégués de la session. */
    @Volatile var appEtat: Context? = null

    lateinit var runtime: GeckoRuntime; private set
    private var pret = false

    /**
     * ONGLETS (demande d'Erick, 3 déc.) : chaque onglet a SA session Gecko et SON état de navigation (page, historique,
     * mode, ce que la laisse a vu). Toutes les sessions sont privées et partagent le même contexte privé : une connexion
     * (ex. claude.ai) faite dans un onglet reste valable dans les autres. Un seul onglet est actif (montré) ; les autres
     * sont mis en veille par Gecko (setActive(false)). Un lien reçu d'une autre app s'ouvre dans un NOUVEL onglet.
     */
    class Onglet(val session: GeckoSession) {
        var courante: String? = null
        var titre: String = ""
        var brut: String = ""
        var mode = NavigateurActivity.Mode.LECTURE
        /** Mode choisi à la main dans CET onglet : il le garde d'un site à l'autre (ex. connexion Google qui passe
         *  par 127.0.0.1 puis accounts.google.com puis revient), jusqu'au prochain choix ou à la fermeture. */
        var modeFixe: NavigateurActivity.Mode? = null
        var siteEnCours = ""
        val historique = ArrayDeque<String>()
        @Volatile var pageAutorisee: String? = null
        @Volatile var chargementAttendu = false
        var niveau = Nettoyeur.Niveau.PAS_MESURE
        var bandeau: CharSequence = ""
        var coupee = false
        var donneeCoupee: String? = null
        // Ce que la laisse a vu pour la page de cet onglet : (hôte, type, bloqué)
        val vus = mutableListOf<Triple<String, String, Boolean>>()
    }

    val onglets = mutableListOf<Onglet>()
    lateinit var actif: Onglet; private set
    val session: GeckoSession get() = actif.session
    fun ongletDe(s: GeckoSession): Onglet? = onglets.firstOrNull { it.session === s }

    // État de navigation de l'onglet ACTIF (fil principal) : mêmes noms qu'avant, pour l'écran.
    /** Vrai dès que le premier onglet existe (après preparer). Avant : pas de page, mode Lecture. */
    val pret1: Boolean get() = ::actif.isInitialized
    var courante: String? get() = if (pret1) actif.courante else null; set(v) { actif.courante = v }
    var titre: String get() = actif.titre; set(v) { actif.titre = v }
    var brut: String get() = actif.brut; set(v) { actif.brut = v }
    var mode: NavigateurActivity.Mode get() = if (pret1) actif.mode else NavigateurActivity.Mode.LECTURE; set(v) { actif.mode = v }
    var modeFixe: NavigateurActivity.Mode? get() = if (pret1) actif.modeFixe else null; set(v) { actif.modeFixe = v }
    var siteEnCours: String get() = actif.siteEnCours; set(v) { actif.siteEnCours = v }
    val historique: ArrayDeque<String> get() = actif.historique
    var pageAutorisee: String? get() = actif.pageAutorisee; set(v) { actif.pageAutorisee = v }
    var chargementAttendu: Boolean get() = actif.chargementAttendu; set(v) { actif.chargementAttendu = v }
    var niveau: Nettoyeur.Niveau get() = actif.niveau; set(v) { actif.niveau = v }
    var bandeau: CharSequence get() = actif.bandeau; set(v) { actif.bandeau = v }
    var coupee: Boolean get() = actif.coupee; set(v) { actif.coupee = v }
    var donneeCoupee: String? get() = actif.donneeCoupee; set(v) { actif.donneeCoupee = v }
    val vus: MutableList<Triple<String, String, Boolean>> get() = actif.vus

    /** L'écran est rappelé quand l'onglet actif change (pour se remettre à jour et brancher ses délégués). */
    @Volatile var surOnglet: ((Onglet, nouveau: Boolean) -> Unit)? = null

    private var laisseExt: WebExtension? = null
    private var contenuDelegue: WebExtension.MessageDelegate? = null

    private fun nouvelleSession(): GeckoSession {
        val s = GeckoSession(GeckoSessionSettings.Builder().usePrivateMode(true).useTrackingProtection(true).allowJavascript(false).build())
        s.open(runtime)
        val e = laisseExt; val d = contenuDelegue
        if (e != null && d != null) s.webExtensionController.setMessageDelegate(e, d, "jaiview")
        return s
    }

    /** Ouvre un onglet vide et le rend actif. Rend null au-delà de [max] onglets. */
    fun nouvelOnglet(max: Int): Onglet? {
        if (onglets.size >= max) return null
        val o = Onglet(nouvelleSession())
        onglets += o
        choisir(o, nouveau = true)
        return o
    }

    /** Montre [o] : l'ancien onglet passe en veille, la vue prend la session de [o]. */
    fun choisir(o: Onglet, nouveau: Boolean = false) {
        if (o !in onglets) return
        if (::actif.isInitialized && actif !== o) try { actif.session.setActive(false) } catch (_: Exception) {}
        actif = o
        hoteConnexion = null
        try { o.session.setActive(true) } catch (_: Exception) {}
        vue?.let { v -> try { v.releaseSession() } catch (_: Exception) {}; v.setSession(o.session) }
        envoyerMode()
        surOnglet?.invoke(o, nouveau)
    }

    /** Ferme [o] (sa session est fermée, sa page oubliée). Le dernier onglet est remplacé par un onglet vide. */
    fun fermer(o: Onglet, max: Int) {
        val i = onglets.indexOf(o)
        if (i < 0) return
        if (onglets.size == 1) nouvelOnglet(max + 1)
        onglets.remove(o)
        if (actif === o) choisir(onglets[minOf(i, onglets.size - 1)])
        try { o.session.close() } catch (_: Exception) {}
    }

    /** La vue qui montre la session (une seule à la fois : l'ancienne est libérée d'abord). */
    private var vue: org.mozilla.geckoview.GeckoView? = null

    fun attacher(v: org.mozilla.geckoview.GeckoView) {
        if (vue === v) return
        vue?.let { try { it.releaseSession() } catch (_: Exception) {} }
        vue = v
        v.setSession(session)
    }

    fun detacher(v: org.mozilla.geckoview.GeckoView) {
        if (vue !== v) return     // un écran plus récent tient déjà la session
        try { v.releaseSession() } catch (_: Exception) {}
        vue = null
    }

    @Volatile var laissePort: WebExtension.Port? = null
    @Volatile var pagePort: WebExtension.Port? = null
    /** Hôte de la page qui a signalé un champ mot de passe (pris de l'expéditeur, pas du message). */
    @Volatile var hoteConnexion: String? = null

    fun preparer(ctx: Context) {
        if (pret) return
        pret = true
        val app = ctx.applicationContext
        appEtat = app
        runtime = try { GeckoRuntime.create(
            app,
            GeckoRuntimeSettings.Builder()
                .javaScriptEnabled(true)            // réglé PAR MODE sur la session (coupé en Lecture)
                .remoteDebuggingEnabled(false)
                .webFontsEnabled(true)              // polices du site copiées dans la page (data:) ; la CSP n'en laisse entrer aucune autre
                .consoleOutput(false)
                .aboutConfigEnabled(false)
                .contentBlocking(
                    ContentBlocking.Settings.Builder()
                        .antiTracking(ContentBlocking.AntiTracking.STRICT)
                        .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY)
                        .build()
                )
                .build()
        ) } catch (e: Exception) { EtatNav.mesure(app, EtatNav.MOTEUR_ABSENT, false); pret = false; throw e }
        EtatNav.mesure(app, EtatNav.MOTEUR_ABSENT, true)
        val premier = Onglet(nouvelleSession())
        onglets += premier
        actif = premier
        brancherLaisse(app)
    }

    /** Le site ne reçoit qu'un SIGNAL de préférence (prefers-color-scheme) ; ses couleurs ne sont jamais réécrites. */
    fun signalerTheme(sombre: Boolean) {
        if (!pret) return
        runtime.settings.preferredColorScheme =
            if (sombre) GeckoRuntimeSettings.COLOR_SCHEME_DARK else GeckoRuntimeSettings.COLOR_SCHEME_LIGHT
    }

    fun envoyerMode() {
        laissePort?.postMessage(JSONObject().put("mode", mode.code))
    }

    private fun brancherLaisse(app: Context) {
        val fond = object : WebExtension.MessageDelegate {
            override fun onConnect(port: WebExtension.Port) {
                laissePort = port
                EtatNav.mesure(app, EtatNav.LAISSE_ABSENTE, true)
                port.setDelegate(object : WebExtension.PortDelegate {
                    override fun onPortMessage(message: Any, port: WebExtension.Port) {
                        val o = message as? JSONObject ?: return
                        val h = o.optString("r").take(253); val t = o.optString("t").take(30)
                        // La laisse ne dit pas l'onglet : on range dans l'onglet ACTIF (les autres sont en veille).
                        val v = vus
                        if (h.isNotEmpty()) synchronized(v) { if (v.size < 5000) v += Triple(h.lowercase(), t, o.optBoolean("b")) }
                    }
                    override fun onDisconnect(port: WebExtension.Port) { if (laissePort == port) laissePort = null }
                })
                port.postMessage(JSONObject().put("mode", mode.code).put("traqueurs", JSONArray(Analyse.de(app).signatures)))
            }
        }
        val contenu = object : WebExtension.MessageDelegate {
            override fun onConnect(port: WebExtension.Port) {
                pagePort = port
                port.setDelegate(object : WebExtension.PortDelegate {
                    override fun onPortMessage(message: Any, port: WebExtension.Port) {
                        val o = message as? JSONObject ?: return
                        if (!o.optBoolean("connexion")) return
                        // L'hôte vient de l'EXPÉDITEUR (Gecko), pas de ce que la page prétend.
                        val h = hoteSur(port) ?: return
                        hoteConnexion = h
                        ecouteur?.connexionVue()
                    }
                    override fun onDisconnect(port: WebExtension.Port) { if (pagePort == port) { pagePort = null; hoteConnexion = null } }
                })
            }
        }
        runtime.webExtensionController.ensureBuiltIn("resource://android/assets/laisse/", "laisse@jaiview.jaivu")
            .accept({ ext ->
                ext ?: return@accept
                ext.setMessageDelegate(fond, "jaiview")
                laisseExt = ext; contenuDelegue = contenu
                for (o in onglets) o.session.webExtensionController.setMessageDelegate(ext, contenu, "jaiview")
            }, { e -> EtatNav.mesure(app, EtatNav.LAISSE_ABSENTE, false); ecouteur?.laisseEnPanne("laisse_" + (e?.javaClass?.simpleName ?: "?")) })
    }

    /** L'hôte https du cadre PRINCIPAL d'où parle la prise, ou null (cadre intérieur, http, illisible). */
    fun hoteSur(port: WebExtension.Port): String? {
        val s = port.sender
        if (!s.isTopLevel) return null
        val u = try { android.net.Uri.parse(s.url) } catch (_: Exception) { return null }
        if (u.scheme != "https") return null
        return u.host?.lowercase()?.take(253)
    }
}

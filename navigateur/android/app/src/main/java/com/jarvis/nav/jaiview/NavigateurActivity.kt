package com.jarvis.nav.jaiview

import android.app.AlertDialog
import android.app.admin.DevicePolicyManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.drawerlayout.widget.DrawerLayout
import com.jaivu.design.commun.Apparence
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.StorageController
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors
import com.jaivu.design.R as D

/**
 * JaiView (maquette Navigateur du design JAIVU), trois modes ; tout se fait DANS le téléphone :
 *   LECTURE    : page cherchée et nettoyée ici, montrée sans réseau ni JavaScript, champs désactivés.
 *   INTERACTIF : la VRAIE page ; la laisse bloque scripts, cadres et requêtes des autres domaines + traqueurs.
 *   BRUT       : la page telle quelle, rien de bloqué, tout est compté.
 * Mode retenu par site ; un domaine de confiance s'ouvre en Interactif ; sinon Lecture.
 * La session et la laisse vivent dans [Moteur] : cet écran peut être recréé sans rien perdre.
 */
class NavigateurActivity : AppCompatActivity(), Moteur.Ecouteur {
    // Taille du texte commune (choisie dans AIV, ADS ou JARVIS ; « Appliquer partout »).
    override fun attachBaseContext(base: android.content.Context) { super.attachBaseContext(com.jaivu.design.commun.Apparence.contexte(base)) }


    enum class Mode(val code: String) { LECTURE("lecture"), INTERACTIF("interactif"), BRUT("brut") }

    private lateinit var cadre: android.widget.FrameLayout
    private lateinit var fenetre: View
    private lateinit var voile: View
    private lateinit var defile: ScrollView
    private lateinit var barreBloc: View
    private lateinit var pastilleRoue: View
    private lateinit var cadenas: android.widget.ImageButton
    private var fenetreOuverte = false
    private var etendue = false
    private lateinit var adresse: EditText
    private lateinit var niveauVue: TextView
    private lateinit var verdict: LinearLayout
    private lateinit var verdictSigne: ImageView
    private lateinit var boutonMode: TextView
    private lateinit var pastilleAds: TextView
    private lateinit var bandeau: TextView
    private lateinit var boutonLogin: TextView
    private lateinit var vuePage: GeckoView
    private lateinit var sourceDefile: ScrollView
    private lateinit var source: TextView
    private lateinit var coupee: View
    private lateinit var panneau: LinearLayout

    private val m = Moteur
    private val session get() = m.session
    private val travail = Executors.newSingleThreadExecutor()
    private val principal = Handler(Looper.getMainLooper())
    @Volatile private var demande = 0
    private val coffre by lazy { Coffre.de(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Notifications : permission demandée une fois (Android 13+), pour les alertes de JaiView.
        if (savedInstanceState == null && android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7302)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_navigateur)
        cadre = findViewById(R.id.cadre)
        fenetre = findViewById(R.id.fenetre)
        voile = findViewById(R.id.voile)
        defile = findViewById(R.id.fenetre_defile)
        barreBloc = findViewById(R.id.barre_bloc)
        pastilleRoue = findViewById(R.id.roue_pastille)
        cadenas = findViewById(R.id.cadenas)
        // Rien ne doit passer sous la barre d'état, la barre de navigation ou le clavier : on pose le
        // rembourrage sur la page et sur la fenêtre qui monte du bas.
        val racine = findViewById<View>(R.id.racine)
        ViewCompat.setOnApplyWindowInsetsListener(cadre) { _, i ->
            val sys = i.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val clavier = i.getInsets(WindowInsetsCompat.Type.ime())
            racine.setPadding(sys.left, sys.top, sys.right, maxOf(sys.bottom, clavier.bottom))
            fenetre.setPadding(sys.left, 0, sys.right, sys.bottom)
            i
        }
        ViewCompat.requestApplyInsets(cadre)
        adresse = findViewById(R.id.adresse)
        niveauVue = findViewById(R.id.niveau)
        verdict = findViewById(R.id.verdict)
        verdictSigne = findViewById(R.id.verdict_signe)
        boutonMode = findViewById(R.id.mode)
        pastilleAds = findViewById(R.id.ads)
        bandeau = findViewById(R.id.bandeau)
        boutonLogin = findViewById(R.id.login)
        vuePage = findViewById(R.id.page)
        sourceDefile = findViewById(R.id.source_defile)
        source = findViewById(R.id.source)
        coupee = findViewById(R.id.coupee)
        panneau = findViewById(R.id.panneau_liste)
        // Le moteur (et son premier onglet) AVANT tout ce qui lit l'état de l'onglet actif (plantage de la 149).
        m.preparer(this)
        appliquerBarre()
        montrerCadenas()

        m.signalerTheme(Apparence.sombre(this))
        for (o in m.onglets) brancher(o.session)
        m.attacher(vuePage)
        m.ecouteur = this
        m.surOnglet = { o, nouveau -> principal.post { if (!isDestroyed) apresChangementOnglet(o, nouveau) } }

        // Rebranchement : l'écran recréé montre l'état gardé par le moteur.
        adresse.setText(m.courante ?: "")
        montrerNiveau(m.niveau)
        montrerMode()
        bandeau.text = m.bandeau.ifEmpty { getString(R.string.jv_nav_accueil) }
        coupee.visibility = if (m.coupee) View.VISIBLE else View.GONE
        if (m.hoteConnexion != null) connexionVue()

        adresse.setOnEditorActionListener { _, action, ev ->
            if (action == EditorInfo.IME_ACTION_GO || ev?.keyCode == KeyEvent.KEYCODE_ENTER) { ouvrir(adresse.text.toString().trim(), true); true } else false
        }
        findViewById<View>(R.id.roue).setOnClickListener { ouvrirFenetre() }
        findViewById<View>(R.id.partager).setOnClickListener { partager() }
        cadenas.setOnClickListener { infoCadenas() }
        voile.setOnClickListener { fermerFenetre() }
        findViewById<View>(R.id.details).setOnClickListener { bandeau.visibility = if (bandeau.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
        boutonMode.setOnClickListener { choisirMode(it) }
        findViewById<View>(R.id.action_mode).setOnClickListener { choisirMode(it) }
        findViewById<View>(R.id.action_tuer).setOnClickListener { tuerPage() }
        findViewById<View>(R.id.action_purger).setOnClickListener { confirmer(R.string.jv_purger_question) { purger() } }
        findViewById<View>(R.id.coupee_retour).setOnClickListener { montrerCoupee(false); revenir() }
        findViewById<View>(R.id.coupee_voir).setOnClickListener {
            val d = m.donneeCoupee ?: return@setOnClickListener
            montrerCoupee(false)
            m.pageAutorisee = d; m.chargementAttendu = true
            session.loadUri(d)
        }
        boutonLogin.setOnClickListener { loginJaiView() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    fenetreOuverte -> fermerFenetre()
                    sourceDefile.visibility == View.VISIBLE -> basculerSource(false)
                    m.historique.isNotEmpty() -> revenir()
                    com.jaivu.design.commun.RetourApp.retourner(this@NavigateurActivity) -> Unit   // ouverte par une app JAIVU : on y revient
                    else -> finish()
                }
            }
        })
        if (savedInstanceState == null) {
            // NV2 + onglets : une adresse reçue d'abord (dans un onglet, rien n'est remplacé) ; sinon, au premier lancement
            // de la session, la page d'accueil (aiv.soy par défaut).
            val recue = adresseRecue(intent)
            if (recue != null) ouvrirDansOnglet(recue)
            else if (m.courante == null) Accueil.adresse(this)?.let { ouvrir(it, true) }
        }
    }

    // ------------------------------------------------------------------ onglets (demande d'Erick, 3 déc.)

    private fun ongletsMax() = resources.getInteger(R.integer.jv_onglets_max)

    /** Les délégués de l'écran, posés sur CHAQUE session (un onglet en veille garde les siens). */
    private fun brancher(s: GeckoSession) {
        s.navigationDelegate = Laisse()
        s.progressDelegate = Progres()
        s.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(s: GeckoSession, titre: String?) {
                m.ongletDe(s)?.titre = (titre ?: "").take(200)
                EtatNav.mesure(this@NavigateurActivity, EtatNav.MOTEUR_TOMBE, true)   // NV1 : une page vit, le moteur aussi
            }
            override fun onCrash(s: GeckoSession) { EtatNav.mesure(this@NavigateurActivity, EtatNav.MOTEUR_TOMBE, false) }
            override fun onKill(s: GeckoSession) { EtatNav.mesure(this@NavigateurActivity, EtatNav.MOTEUR_TOMBE, false) }
        }
    }

    /** Un lien venu d'ailleurs : dans l'onglet actif s'il est vide, sinon dans un NOUVEL onglet (rien n'est remplacé). */
    private fun ouvrirDansOnglet(a: String) {
        if (m.courante != null) {
            if (m.nouvelOnglet(ongletsMax()) == null) { Toast.makeText(this, getString(R.string.jv_onglets_plein, ongletsMax()), Toast.LENGTH_LONG).show(); return }
            brancher(m.session)   // tout de suite : la laisse doit garder la porte dès le premier chargement
        }
        ouvrir(a, true)
    }

    private fun nouvelOngletVide() {
        if (m.nouvelOnglet(ongletsMax()) == null) Toast.makeText(this, getString(R.string.jv_onglets_plein, ongletsMax()), Toast.LENGTH_LONG).show()
        else brancher(m.session)
    }

    /** L'onglet actif a changé : l'écran montre son état. */
    private fun apresChangementOnglet(o: Moteur.Onglet, nouveau: Boolean) {
        if (nouveau) brancher(o.session)
        adresse.setText(m.courante ?: "")
        montrerNiveau(m.niveau)
        montrerMode()
        bandeau.text = m.bandeau.ifEmpty { getString(R.string.jv_nav_accueil) }
        coupee.visibility = if (m.coupee) View.VISIBLE else View.GONE
        boutonLogin.visibility = View.GONE
        if (fenetreOuverte) remplirPanneau()
    }

    override fun onResume() {
        super.onResume()
        montrerAds()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        adresseRecue(intent)?.let { ouvrirDansOnglet(it) }
    }

    override fun onDestroy() {
        if (m.ecouteur === this) m.ecouteur = null
        m.surOnglet = null
        m.detacher(vuePage)   // la session reste ouverte dans le moteur
        travail.shutdownNow()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ Moteur.Ecouteur

    override fun connexionVue() = principal.post {
        val h = m.hoteConnexion ?: return@post
        val d = Nettoyeur.domaineDe("https://$h/")
        boutonLogin.visibility = if (m.mode != Mode.LECTURE && d == m.siteEnCours && deConfiance(d)) View.VISIBLE else View.GONE
    }.let { }

    override fun laisseEnPanne(raison: String) = principal.post {
        poserBandeau(getString(R.string.jv_laisse_absente) + " (" + raison + ")"); bandeau.visibility = View.VISIBLE
        montrerNiveau(Nettoyeur.Niveau.PAS_MESURE)
    }.let { }

    // ------------------------------------------------------------------ entrée et modes

    private fun adresseRecue(i: Intent?): String? {
        val a = i?.getStringExtra(EXTRA_ADRESSE) ?: i?.dataString ?: return null
        return a.takeIf { it.length <= 4096 && (it.startsWith("https://") || it.startsWith("http://")) }
    }

    private fun normaliser(s: String): String? {
        if (s.isEmpty() || s.length > 4096 || s.any { it.isWhitespace() }) return null
        val a = if (s.startsWith("https://") || s.startsWith("http://")) s else "https://$s"
        return try { Uri.parse(a).host?.takeIf { it.contains('.') }?.let { a } } catch (_: Exception) { null }
    }

    private fun prefs() = getSharedPreferences("jaiview", Context.MODE_PRIVATE)
    private fun deConfiance(domaine: String) = try { coffre.contient(this, Coffre.CONFIANCE, domaine) } catch (_: Exception) { false }
    private fun modeRetenu(idSite: String, domaine: String): Mode =
        Mode.entries.firstOrNull { it.code == prefs().getString("mode_$idSite", null) }
            ?: if (deConfiance(domaine)) Mode.INTERACTIF else Mode.LECTURE

    private fun montrerMode() {
        boutonMode.setText(when (m.mode) { Mode.LECTURE -> R.string.jv_mode_lecture; Mode.INTERACTIF -> R.string.jv_mode_interactif; Mode.BRUT -> R.string.jv_mode_brut })
    }

    private fun poserBandeau(t: CharSequence) { m.bandeau = t; bandeau.text = t }

    private fun choisirMode(ancre: View) {
        val pm = PopupMenu(this, ancre)
        pm.menu.add(0, 0, 0, R.string.jv_mode_lecture_long)
        pm.menu.add(0, 1, 1, R.string.jv_mode_interactif_long)
        pm.menu.add(0, 2, 2, R.string.jv_mode_brut_long)
        pm.setOnMenuItemClickListener { item ->
            val nouveau = Mode.entries[item.itemId]
            val a = m.courante
            if (a != null) prefs().edit().putString("mode_" + IdSite.de(this, Nettoyeur.domaineDe(a)), nouveau.code).apply()
            m.mode = nouveau
            m.modeFixe = nouveau
            montrerMode()
            a?.let { ouvrir(it, false) }
            true
        }
        pm.show()
    }

    /** « Protégée par ADS » seulement si c'est VRAI : ADS installé ET propriétaire de l'appareil. */
    private fun montrerAds() {
        val dpm = getSystemService(DevicePolicyManager::class.java)
        val actif = try { dpm?.isDeviceOwnerApp(BuildConfig.PAQUET_ADS) == true } catch (_: Exception) { false }
        pastilleAds.visibility = if (actif) View.VISIBLE else View.GONE
        pastilleAds.setText(R.string.jv_protegee_ads)
    }

    // ------------------------------------------------------------------ ouvrir une page

    private fun ouvrir(saisie: String, garderHistorique: Boolean) {
        val a = normaliser(saisie) ?: run { poserBandeau(getString(R.string.jv_nav_echec, "adresse_illisible")); bandeau.visibility = View.VISIBLE; return }
        if (garderHistorique) m.courante?.let { if (it != a) m.historique.addLast(it) }
        while (m.historique.size > 50) m.historique.removeFirst()
        m.courante = a
        m.titre = ""
        adresse.setText(a)
        adresse.clearFocus()
        basculerSource(false)
        montrerCoupee(false)
        boutonLogin.visibility = View.GONE
        m.hoteConnexion = null
        val domaine = Nettoyeur.domaineDe(a)
        val idSite = IdSite.de(this, domaine)
        m.mode = m.modeFixe ?: modeRetenu(idSite, domaine)
        montrerMode()
        montrerNiveau(Nettoyeur.Niveau.PAS_MESURE)
        val n = ++demande
        if (m.mode == Mode.LECTURE) ouvrirLecture(a, domaine, idSite, n) else ouvrirVraie(a, domaine)
    }

    private fun revenir() {
        if (m.historique.isEmpty()) return
        ouvrir(m.historique.removeLast(), false)
    }

    private fun ouvrirVraie(a: String, domaine: String) {
        synchronized(m.vus) { m.vus.clear() }
        m.siteEnCours = domaine
        m.envoyerMode()
        session.settings.allowJavascript = true
        poserBandeau(getString(if (m.mode == Mode.INTERACTIF) R.string.jv_bandeau_interactif else R.string.jv_bandeau_brut))
        m.brut = ""
        session.loadUri(a)
    }

    private fun ouvrirLecture(a: String, domaine: String, idSite: String, n: Int) {
        session.settings.allowJavascript = false
        m.siteEnCours = domaine
        m.envoyerMode()
        poserBandeau(getString(R.string.jv_nav_chargement, domaine))
        travail.execute {
            val res = try {
                val p = Chercheur.page(a)
                if (!(p.type.startsWith("text/html") || p.type.startsWith("application/xhtml"))) {
                    Triple(null, getString(R.string.jv_nav_pas_html, p.type.substringBefore(';')), p)
                } else {
                    Triple(Nettoyeur({ u, max -> Chercheur.ressource(u, max) }, { h ->
                        Analyse.de(this).classer(h, Nettoyeur.domaineDe(p.adresse)).first == Analyse.Classe.TRAQUEUR
                    }).nettoyer(p.octets, p.jeu, p.adresse), null, p)
                }
            } catch (e: Chercheur.Echec) { Triple(null, getString(R.string.jv_nav_echec, e.raison), null)
            } catch (e: Exception) { Triple(null, getString(R.string.jv_nav_echec, e.javaClass.simpleName), null) }
            principal.post {
                if (n != demande || isFinishing || isDestroyed) return@post
                val (r, erreur, p) = res
                m.brut = p?.let { String(it.octets.copyOf(minOf(it.octets.size, 512 * 1024)), Charsets.UTF_8) } ?: ""
                if (r == null || p == null) {
                    poserBandeau(erreur ?: ""); bandeau.visibility = View.VISIBLE
                    JournalNav.entree(this, "echec", JSONObject().put("site", idSite).put("section", "content").put("mode", m.mode.code)
                        .put("raison", (erreur ?: "").substringAfter(": ").take(40)))
                    return@post
                }
                if (p.adresse != a) { m.courante = p.adresse; adresse.setText(p.adresse) }
                m.titre = r.titre
                garderHistorique(p.adresse, r.titre)
                val b = r.bilan
                montrerNiveau(b.niveau())
                poserBandeau(getString(R.string.jv_nav_bilan, b.traqueursRetires, b.scripts, b.copiesDansLaPage, b.exterieursRetires) +
                    if (b.connexion) "\n" + getString(R.string.jv_nav_connexion) else "")
                bandeau.visibility = if (b.connexion) View.VISIBLE else bandeau.visibility
                JournalNav.entree(this, "page", JSONObject().put("site", IdSite.de(this, Nettoyeur.domaineDe(p.adresse)))
                    .put("section", "content").put("mode", m.mode.code).put("niveau", b.niveau().name).put("verdict", verdict(b.niveau()))
                    .put("scripts", JSONObject().put("total", b.scripts).put("autre_domaine", b.scriptsAutreDomaine).put("obscurs", b.scriptsObscurs))
                    .put("cadres", b.cadres).put("cadres_caches", b.cadresCaches).put("redirections", b.redirections)
                    .put("exterieurs_retires", b.exterieursRetires).put("copies", b.copiesDansLaPage).put("connexion", b.connexion)
                    .put("traqueurs_retires", b.traqueursRetires).put("liens_javascript", b.liensJavascript).put("pieges_css", b.piegesCss)
                    .put("formulaires_autre_domaine", b.formulairesAutreDomaine))
                val donnee = "data:text/html;charset=utf-8;base64," + android.util.Base64.encodeToString(r.html.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
                if (b.niveau() == Nettoyeur.Niveau.HOSTILE) {
                    // Page hostile : coupée (maquette Alerte-Navigateur). La version nettoyée (sans réseau,
                    // sans scripts, champs bloqués) reste visible sur demande.
                    m.donneeCoupee = donnee
                    session.loadUri("about:blank")
                    montrerCoupee(true)
                    return@post
                }
                m.pageAutorisee = donnee
                m.chargementAttendu = true
                session.loadUri(donnee)
            }
        }
    }

    private fun montrerCoupee(oui: Boolean) { m.coupee = oui; coupee.visibility = if (oui) View.VISIBLE else View.GONE }

    private fun garderHistorique(a: String, titre: String) {
        try { coffre.mettre(this, Coffre.HISTORIQUE, a, JSONObject().put("adresse", a).put("titre", titre)) } catch (_: Exception) {}
    }

    /** Tuer la page : arrêt immédiat, page vide. */
    private fun tuerPage() {
        demande++
        session.stop()
        session.loadUri("about:blank")
        m.hoteConnexion = null
        boutonLogin.visibility = View.GONE
        montrerNiveau(Nettoyeur.Niveau.PAS_MESURE)
        poserBandeau(getString(R.string.jv_page_tuee))
        m.courante?.let { JournalNav.entree(this, "page_tuee", JSONObject().put("site", IdSite.de(this, Nettoyeur.domaineDe(it))).put("section", "content").put("mode", m.mode.code)) }
    }

    /** Purger la session : cookies, caches et stockages du moteur effacés ; page vide. Le coffre (favoris, mots de passe) reste. */
    private fun purger() {
        tuerPage()
        m.runtime.storageController.clearData(StorageController.ClearFlags.ALL).accept({
            principal.post { poserBandeau(getString(R.string.jv_session_purgee)); bandeau.visibility = View.VISIBLE }
        }, { e -> principal.post { poserBandeau(getString(R.string.jv_nav_echec, e?.javaClass?.simpleName ?: "?")) } })
        JournalNav.entree(this, "session_purgee", JSONObject())
    }

    /** Fin d'une page Interactif/Brut : classement de tout ce que la laisse a vu, puis journal. */
    private fun bilanVraie() {
        val liste = synchronized(m.vus) { m.vus.toList() }
        // Sans la laisse (prise absente) ou si elle n'a pas vu la page elle-même, on ne sait RIEN :
        // jamais de « Rien à signaler » dans ce cas.
        if (m.laissePort == null || liste.none { it.second == "main_frame" }) {
            montrerNiveau(Nettoyeur.Niveau.PAS_MESURE)
            poserBandeau(getString(R.string.jv_laisse_absente)); bandeau.visibility = View.VISIBLE
            JournalNav.entree(this, "page", JSONObject().put("site", IdSite.de(this, m.siteEnCours)).put("section", "content")
                .put("mode", m.mode.code).put("niveau", Nettoyeur.Niveau.PAS_MESURE.name).put("verdict", "pas_mesure").put("raison", "laisse_absente"))
            return
        }
        val an = Analyse.de(this)
        val compte = mutableMapOf<Analyse.Classe, Int>()
        val bloques = mutableMapOf<Analyse.Classe, Int>()
        val traqueurs = linkedSetOf<String>(); val tiers = linkedSetOf<String>(); val inconnus = linkedSetOf<String>()
        for ((h, t, b) in liste) {
            if (t == "main_frame") continue
            val (c, nom) = an.classer(h, m.siteEnCours)
            if (t == "script") compte[c] = (compte[c] ?: 0) + 1
            if (b) bloques[c] = (bloques[c] ?: 0) + 1
            when (c) {
                Analyse.Classe.TRAQUEUR -> nom?.let { traqueurs += it }
                Analyse.Classe.TIERS_CONNU -> nom?.let { tiers += it }
                Analyse.Classe.INCONNU -> inconnus += IdSite.de(this, Nettoyeur.domaineDe("https://$h/"))
                else -> {}
            }
        }
        val niv = when {
            traqueurs.size > 3 || inconnus.size > 10 -> Nettoyeur.Niveau.DOUTEUSE
            traqueurs.isNotEmpty() || inconnus.isNotEmpty() -> Nettoyeur.Niveau.A_SURVEILLER
            else -> Nettoyeur.Niveau.RIEN
        }
        montrerNiveau(niv)
        m.courante?.let { garderHistorique(it, m.titre) }
        poserBandeau(getString(if (m.mode == Mode.INTERACTIF) R.string.jv_bilan_interactif else R.string.jv_bilan_brut,
            compte[Analyse.Classe.MEME_DOMAINE] ?: 0, traqueurs.size, inconnus.size, bloques.values.sum()))
        fun obj(x: Map<Analyse.Classe, Int>) = JSONObject().put("meme_domaine", x[Analyse.Classe.MEME_DOMAINE] ?: 0)
            .put("tiers_connu", x[Analyse.Classe.TIERS_CONNU] ?: 0).put("traqueur", x[Analyse.Classe.TRAQUEUR] ?: 0).put("inconnu", x[Analyse.Classe.INCONNU] ?: 0)
        JournalNav.entree(this, "page", JSONObject().put("site", IdSite.de(this, m.siteEnCours)).put("section", "content")
            .put("mode", m.mode.code).put("niveau", niv.name).put("verdict", verdict(niv))
            .put("scripts", obj(compte)).put("bloques", obj(bloques))
            .put("traqueurs", JSONArray(traqueurs.toList())).put("tiers_connus", JSONArray(tiers.toList())).put("inconnus", JSONArray(inconnus.toList())))
    }

    private fun verdict(n: Nettoyeur.Niveau) = when (n) {
        Nettoyeur.Niveau.PAS_MESURE -> "pas_mesure"; Nettoyeur.Niveau.RIEN -> "rien"; Nettoyeur.Niveau.A_SURVEILLER -> "surveiller"
        Nettoyeur.Niveau.DOUTEUSE -> "douteuse"; Nettoyeur.Niveau.HOSTILE -> "hostile"
    }

    /** Bandeau de verdict (5.2 du design) : fond, contour, signe et couleur selon le niveau. */
    private fun montrerNiveau(n: Nettoyeur.Niveau) {
        m.niveau = n
        niveauVue.setText(when (n) {
            Nettoyeur.Niveau.PAS_MESURE -> R.string.jv_niv_pas_mesure
            Nettoyeur.Niveau.RIEN -> R.string.jv_niv_rien
            Nettoyeur.Niveau.A_SURVEILLER -> R.string.jv_niv_surveiller
            Nettoyeur.Niveau.DOUTEUSE -> R.string.jv_niv_douteuse
            Nettoyeur.Niveau.HOSTILE -> R.string.jv_niv_hostile
        })
        val (fond, signe, encre) = when (n) {
            Nettoyeur.Niveau.PAS_MESURE -> Triple(D.drawable.jv_verdict_neutre, D.drawable.jv_signe_neutre, D.color.jv_texte)
            Nettoyeur.Niveau.RIEN -> Triple(D.drawable.jv_verdict_ok, D.drawable.jv_signe_ok, D.color.jv_ok)
            Nettoyeur.Niveau.A_SURVEILLER -> Triple(D.drawable.jv_verdict_attention, D.drawable.jv_signe_attention, D.color.jv_attention)
            Nettoyeur.Niveau.DOUTEUSE -> Triple(D.drawable.jv_verdict_grave, D.drawable.jv_signe_grave, D.color.jv_grave)
            Nettoyeur.Niveau.HOSTILE -> Triple(D.drawable.jv_verdict_hostile, D.drawable.jv_signe_grave, D.color.jv_sur_hostile)
        }
        verdict.setBackgroundResource(fond)
        verdictSigne.setImageResource(signe)
        val c = getColor(encre)
        niveauVue.setTextColor(c)
        findViewById<TextView>(R.id.details).setTextColor(c)
        // La pastille collée à la roue : la version compacte de la boîte d'état (vert, jaune, rouge).
        val point = when (n) {
            Nettoyeur.Niveau.PAS_MESURE -> D.color.jv_texte_secondaire
            Nettoyeur.Niveau.RIEN -> D.color.jv_ok
            Nettoyeur.Niveau.A_SURVEILLER -> D.color.jv_attention
            Nettoyeur.Niveau.DOUTEUSE, Nettoyeur.Niveau.HOSTILE -> D.color.jv_grave
        }
        pastilleRoue.background?.mutate()?.setTint(getColor(point))
        montrerCadenas()
    }

    // ------------------------------------------------------------------ la barre, le cadenas, partager

    /** La barre est en haut ou en bas selon le réglage (comme les autres navigateurs). */
    private fun appliquerBarre() {
        val bas = prefs().getBoolean("barre_bas", false)
        val racine = findViewById<LinearLayout>(R.id.racine)
        racine.removeView(barreBloc)
        racine.addView(barreBloc, if (bas) racine.childCount else 0)
        findViewById<View>(R.id.trait_haut).visibility = if (bas) View.VISIBLE else View.GONE
        findViewById<View>(R.id.trait_bas).visibility = if (bas) View.GONE else View.VISIBLE
    }

    /** Le cadenas dit seulement ce qui est établi : la page est en https ou non (le certificat viendra après vérification). */
    private fun montrerCadenas() {
        val a = m.courante
        val encre = when {
            a == null -> D.color.jv_texte_secondaire
            a.startsWith("https://") -> D.color.jv_ok
            else -> D.color.jv_grave
        }
        cadenas.imageTintList = android.content.res.ColorStateList.valueOf(getColor(encre))
    }

    private fun infoCadenas() {
        val a = m.courante
        val texte = when {
            a == null -> getString(R.string.jv_cadenas_aucune)
            a.startsWith("https://") -> getString(R.string.jv_cadenas_https, Nettoyeur.domaineDe(a))
            else -> getString(R.string.jv_cadenas_http, Nettoyeur.domaineDe(a))
        }
        AlertDialog.Builder(this).setTitle(R.string.jv_cadenas_titre).setMessage(texte).setPositiveButton(android.R.string.ok, null).show()
    }

    private fun partager() {
        val a = m.courante ?: return
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, a), getString(R.string.jv_partager)))
    }

    // ------------------------------------------------------------------ la fenêtre qui monte du bas

    private fun ouvrirFenetre() {
        etendue = false
        remplirPanneau()
        fenetreOuverte = true
        voile.visibility = View.VISIBLE; fenetre.visibility = View.VISIBLE
        voile.alpha = 0f; voile.animate().alpha(1f).setDuration(180).start()
        fenetre.translationY = cadre.height.toFloat()
        fenetre.animate().translationY(0f).setDuration(180).start()
    }

    private fun fermerFenetre() {
        if (!fenetreOuverte) return
        fenetreOuverte = false
        voile.animate().alpha(0f).setDuration(160).start()
        fenetre.animate().translationY(cadre.height.toFloat()).setDuration(160).withEndAction {
            if (!fenetreOuverte) { fenetre.visibility = View.GONE; voile.visibility = View.GONE }
        }.start()
    }

    /** Deux hauteurs : courte (le minimum), ou complète après « Afficher plus » ; le contenu défile au-delà. */
    private fun ajusterFenetre() {
        cadre.post {
            val plafond = (cadre.height * (if (etendue) 0.92f else 0.6f)).toInt() - dp(24)
            val contenu = defile.getChildAt(0)
            contenu.measure(View.MeasureSpec.makeMeasureSpec(cadre.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
            defile.layoutParams = defile.layoutParams.apply { height = minOf(contenu.measuredHeight, plafond) }
        }
    }

    private fun basculerSource(montrer: Boolean) {
        sourceDefile.visibility = if (montrer) View.VISIBLE else View.GONE
        if (montrer) source.text = m.brut.ifEmpty { getString(R.string.jv_nav_source_vide) }
    }

    /** Ouvrir ailleurs : source brute, et les navigateurs installés. */
    private fun menuOuvrir(ancre: View) {
        val pm = PopupMenu(this, ancre)
        pm.menu.add(0, 1, 0, if (sourceDefile.visibility == View.VISIBLE) getString(R.string.jv_nav_page) else getString(R.string.jv_nav_source))
        val vue = Intent(Intent.ACTION_VIEW, Uri.parse(m.courante ?: "https://example.org")).addCategory(Intent.CATEGORY_BROWSABLE)
        val navigateurs = packageManager.queryIntentActivities(vue, android.content.pm.PackageManager.MATCH_ALL)
            .filter { it.activityInfo.packageName != packageName }.distinctBy { it.activityInfo.packageName }
        navigateurs.forEachIndexed { i, ri -> pm.menu.add(0, 100 + i, i + 1, getString(R.string.jv_nav_avec, ri.loadLabel(packageManager))) }
        if (navigateurs.isEmpty()) pm.menu.add(0, 0, 1, getString(R.string.jv_nav_aucun)).isEnabled = false
        pm.setOnMenuItemClickListener { item ->
            when {
                item.itemId == 1 -> basculerSource(sourceDefile.visibility != View.VISIBLE)
                item.itemId >= 100 -> m.courante?.let { a ->
                    val ri = navigateurs[item.itemId - 100]
                    JournalNav.entree(this, "ouvert_ailleurs", JSONObject().put("site", IdSite.de(this, Nettoyeur.domaineDe(a)))
                        .put("section", "content").put("navigateur", ri.activityInfo.packageName))
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(a)).setPackage(ri.activityInfo.packageName).addCategory(Intent.CATEGORY_BROWSABLE))
                }
            }
            true
        }
        pm.show()
    }

    // ------------------------------------------------------------------ panneau latéral (maquette Panneau-Navigateur)

    private fun dp(x: Int) = (x * resources.displayMetrics.density).toInt()

    // Gabarit du panneau des apps JAIVU (le même qu'AIV, ADS et JARVIS) : en-tête icône + nom,
    // pastille ADS, lignes de menu jv_LigneMenu avec pictogramme, titres de section, apps JAIVU
    // avec leur icône en couleur, Réglages en bas après un trait.

    private fun titreSection(t: Int) = TextView(this).apply {
        setText(t); setTextAppearance(D.style.jv_titre_section)
        setPaddingRelative(dp(12), dp(20), 0, dp(4))
    }

    private fun ligneMenu(texte: CharSequence, icone: Int, clic: () -> Unit, long: (() -> Unit)? = null) =
        TextView(this, null, 0, D.style.jv_LigneMenu).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(4) }
            text = texte
            if (icone != 0) setCompoundDrawablesRelativeWithIntrinsicBounds(icone, 0, 0, 0)
            setOnClickListener { clic() }
            long?.let { l -> setOnLongClickListener { l(); true } }
        }

    /** Élément d'une liste (favori, site de confiance, page vue) : en retrait, deux lignes au plus. */
    private fun ligne(texte: String, sous: String? = null, clic: () -> Unit, long: (() -> Unit)? = null) =
        ligneMenu(if (sous != null) "$texte\n$sous" else texte, 0, clic, long).apply {
            setPaddingRelative(dp(48), dp(6), dp(12), dp(6))
            textSize = 14f; maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(getColor(D.color.jv_texte_secondaire))
        }

    private fun action(t: Int, icone: Int, clic: () -> Unit) = ligneMenu(getString(t), icone, clic)

    private fun appJaivu(nom: Int, icone: Int, paquet: String) = ligneMenu(getString(nom), 0, {
        fermerFenetre()
        // Avis RETOUR : le bouton retour de l'app ouverte ramène dans JaiView, à cette page.
        if (!com.jaivu.design.commun.RetourApp.ouvrir(this, paquet)) Toast.makeText(this, R.string.jv_nav_absent_app, Toast.LENGTH_SHORT).show()
    }).apply {
        val t = dp(28)
        val d = getDrawable(icone)!!.mutate().apply { setBounds(0, 0, t, t) }
        compoundDrawableTintList = null
        setCompoundDrawablesRelative(d, null, null, null)
    }

    private val prefsPanneau by lazy { getSharedPreferences("panneau_nav", MODE_PRIVATE) }

    /** Un menu déroulant du panneau : en-tête (pictogramme, titre, chevron) ; la liste n'est construite que si ouvert. */
    private fun section(cle: String, titre: Int, icone: Int, contenu: LinearLayout.() -> Unit) {
        val ouvert = prefsPanneau.getBoolean(cle, false)
        panneau.addView(ligneMenu(getString(titre), icone, {
            prefsPanneau.edit().putBoolean(cle, !ouvert).apply(); remplirPanneau()
        }).apply {
            setCompoundDrawablesRelativeWithIntrinsicBounds(icone, 0, if (ouvert) D.drawable.jv_ic_chevron_haut else D.drawable.jv_ic_chevron_bas, 0)
        })
        if (ouvert) panneau.addView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; contenu() })
    }

    private fun remplirPanneau() {
        panneau.removeAllViews()
        val a = m.courante
        val dom = a?.let { Nettoyeur.domaineDe(it) }

        // ---- Niveau court : le minimum (état et gestes courants sont déjà en haut de la fenêtre)
        if (a != null) panneau.addView(action(R.string.jv_pan_ajouter_favori, D.drawable.jv_ic_projets) {
            coffre.mettre(this, Coffre.FAVORI, a, JSONObject().put("adresse", a).put("titre", m.titre.ifEmpty { dom ?: a }))
            remplirPanneau()
        })
        panneau.addView(action(R.string.jv_pan_source, D.drawable.jv_ic_codes) { fermerFenetre(); basculerSource(true) })

        // Onglets : nouveau, la liste (appui = montrer, appui long = fermer).
        panneau.addView(action(R.string.jv_onglet_nouveau, D.drawable.jv_ic_partager) { fermerFenetre(); nouvelOngletVide() })
        section("onglets", R.string.jv_onglets, D.drawable.jv_ic_document) {
            for (o in m.onglets.toList()) {
                val t = o.titre.ifEmpty { o.courante?.let { Nettoyeur.domaineDe(it) } ?: getString(R.string.jv_onglet_vide) }
                addView(ligne((if (o === m.actif) "● " else "") + t, o.courante?.let { Nettoyeur.domaineDe(it) },
                    { fermerFenetre(); m.choisir(o) }, { confirmer(R.string.jv_onglet_fermer) { m.fermer(o, ongletsMax()); remplirPanneau() } }))
            }
        }

        // Tout en menus déroulants (comme dans Jarvis) : un en-tête avec chevron, la liste dessous.
        // L'état ouvert/fermé de chaque menu est gardé (fermé au départ).
        section("favoris", R.string.jv_pan_favoris, D.drawable.jv_ic_projets) {
            for (e in coffre.lister(Coffre.FAVORI, 100)) {
                val adr = e.donnee.optString("adresse")
                addView(ligne(e.donnee.optString("titre").ifEmpty { adr }, Nettoyeur.domaineDe(adr), { fermerFenetre(); ouvrir(adr, true) },
                    { confirmer(R.string.jv_pan_retirer) { coffre.retirer(e.id); remplirPanneau() } }))
            }
        }
        section("historique", R.string.jv_pan_historique, D.drawable.jv_ic_document) {
            val h = coffre.lister(Coffre.HISTORIQUE, 60)
            if (h.isNotEmpty()) addView(action(R.string.jv_pan_vider_historique, R.drawable.jv_nav_ic_purger) {
                confirmer(R.string.jv_pan_vider_historique) { coffre.vider(Coffre.HISTORIQUE); remplirPanneau() }
            })
            val f = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
            for (e in h) {
                val adr = e.donnee.optString("adresse")
                addView(ligne(e.donnee.optString("titre").ifEmpty { Nettoyeur.domaineDe(adr) }, f.format(Date(e.quand)) + " · " + Nettoyeur.domaineDe(adr),
                    { fermerFenetre(); ouvrir(adr, true) }, { confirmer(R.string.jv_pan_retirer) { coffre.retirer(e.id); remplirPanneau() } }))
            }
        }

        // ---- « Afficher plus » ouvre la fenêtre complète, déroulante
        panneau.addView(ligneMenu(getString(if (etendue) R.string.jv_moins else R.string.jv_plus), 0, {
            etendue = !etendue; remplirPanneau()
        }).apply {
            gravity = android.view.Gravity.CENTER
            setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, if (etendue) D.drawable.jv_ic_chevron_haut else D.drawable.jv_ic_chevron_bas, 0)
        })

        if (etendue) {
            // Navigation
            section("navigation", R.string.jv_pan_navigation, D.drawable.jv_ic_partager) {
                addView(action(R.string.jv_pan_ouvrir_ailleurs, D.drawable.jv_ic_partager) { fermerFenetre(); menuOuvrir(adresse) })
                addView(action(R.string.jv_pan_etat_profond, D.drawable.jv_ic_codes) { bandeau.visibility = View.VISIBLE; ajusterFenetre(); defile.post { defile.fullScroll(View.FOCUS_UP) } })
                addView(action(R.string.jv_pan_journal_voir, D.drawable.jv_ic_document) { fermerFenetre(); montrerJournal() })
            }

            // Domaines de confiance (liste blanche)
            section("confiance", R.string.jv_pan_confiance, D.drawable.jv_ic_coche_cercle) {
                if (dom != null && !deConfiance(dom)) addView(action(R.string.jv_pan_ajouter_confiance, D.drawable.jv_ic_coche_cercle) {
                    coffre.mettre(this@NavigateurActivity, Coffre.CONFIANCE, dom, JSONObject().put("domaine", dom)); remplirPanneau()
                })
                for (e in coffre.lister(Coffre.CONFIANCE, 200)) {
                    val d = e.donnee.optString("domaine")
                    addView(ligne(d, null, { fermerFenetre(); ouvrir(d, true) }, { confirmer(R.string.jv_pan_retirer) { coffre.retirer(e.id); remplirPanneau() } }))
                }
            }

            // Mots de passe (empreinte pour voir ou ajouter)
            section("mdp", R.string.jv_pan_mdp, R.drawable.jv_nav_ic_cadenas) {
                addView(action(R.string.jv_pan_ajouter_mdp, R.drawable.jv_nav_ic_cadenas) { ajouterMdp(dom) })
                addView(action(R.string.jv_pan_voir_mdp, D.drawable.jv_ic_compte) { empreinte(R.string.jv_pan_mdp) { montrerMdp() } })
            }

            // Les apps JAIVU (icônes en couleur, comme dans AIV)
            section("apps", R.string.jv_pan_apps, D.drawable.jv_ic_conversations) {
                addView(appJaivu(R.string.jv_app_aiv, D.drawable.jv_icone_aiv, BuildConfig.PAQUET_AIV))
                addView(appJaivu(R.string.jv_app_ads, D.drawable.jv_icone_ads, BuildConfig.PAQUET_ADS))
                addView(appJaivu(R.string.jv_app_jarvis, D.drawable.jv_icone_jaivu, BuildConfig.PAQUET_JARVIS))
            }

            // Réglages : barre en haut ou en bas, puis l'écran des réglages
            panneau.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply { topMargin = dp(16); bottomMargin = dp(8) }
                setBackgroundColor(getColor(D.color.jv_bordure))
            })
            val bas = prefs().getBoolean("barre_bas", false)
            panneau.addView(action(if (bas) R.string.jv_barre_bas else R.string.jv_barre_haut, D.drawable.jv_ic_reglages) {
                prefs().edit().putBoolean("barre_bas", !bas).apply(); appliquerBarre(); remplirPanneau()
            })
            panneau.addView(action(R.string.jv_pan_reglages_ouvrir, D.drawable.jv_ic_reglages) { fermerFenetre(); startActivity(Intent(this, ReglagesActivity::class.java)) })
        }
        ajusterFenetre()
    }

    private fun montrerJournal() {
        val f = java.io.File(filesDir, "journal-cloud.jsonl")
        val lignes = try { f.readLines().takeLast(40).reversed() } catch (_: Exception) { emptyList() }
        val tv = TextView(this).apply {
            setTextAppearance(D.style.jv_journal); setTextIsSelectable(true); setPadding(dp(16), dp(8), dp(16), dp(8))
            text = if (lignes.isEmpty()) getString(R.string.jv_journal_vide) else lignes.joinToString("\n\n")
        }
        AlertDialog.Builder(this).setTitle(R.string.jv_pan_journal).setView(ScrollView(this).apply { addView(tv) })
            .setPositiveButton(android.R.string.ok, null).show()
    }

    private fun confirmer(t: Int, ok: () -> Unit) {
        AlertDialog.Builder(this).setMessage(t).setPositiveButton(android.R.string.ok) { _, _ -> ok() }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun ajouterMdp(domaine: String?) {
        val boite = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0) }
        val site = EditText(this).apply { hint = getString(R.string.jv_mdp_site); setText(domaine ?: ""); inputType = InputType.TYPE_TEXT_VARIATION_URI }
        val ident = EditText(this).apply { hint = getString(R.string.jv_mdp_identifiant); inputType = InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS }
        val mdp = EditText(this).apply { hint = getString(R.string.jv_mdp_mdp); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
        boite.addView(site); boite.addView(ident); boite.addView(mdp)
        AlertDialog.Builder(this).setTitle(R.string.jv_pan_ajouter_mdp).setView(boite)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val d = Nettoyeur.domaineDe("https://" + site.text.toString().trim().removePrefix("https://").removePrefix("http://"))
                val i = ident.text.toString().trim(); val pw = mdp.text.toString()
                if (d.isEmpty() || i.isEmpty() || pw.isEmpty() || i.length > 300 || pw.length > 300) { Toast.makeText(this, R.string.jv_mdp_invalide, Toast.LENGTH_LONG).show(); return@setPositiveButton }
                empreinte(R.string.jv_pan_ajouter_mdp) {
                    try { coffre.mettre(this, Coffre.MDP, "$d\n$i", JSONObject().put("domaine", d).put("identifiant", i).put("mdp", pw)); Toast.makeText(this, R.string.jv_mdp_garde, Toast.LENGTH_SHORT).show() }
                    catch (e: Exception) { Toast.makeText(this, getString(R.string.jv_nav_echec, e.javaClass.simpleName), Toast.LENGTH_LONG).show() }
                }
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun montrerMdp() {
        val l = try { coffre.lister(Coffre.MDP, 300) } catch (_: Exception) { emptyList() }
        val noms = l.map { it.donnee.optString("domaine") + " — " + it.donnee.optString("identifiant") }.toTypedArray()
        AlertDialog.Builder(this).setTitle(R.string.jv_pan_mdp)
            .setItems(if (noms.isEmpty()) arrayOf(getString(R.string.jv_mdp_aucun)) else noms) { _, i ->
                val e = l.getOrNull(i) ?: return@setItems
                (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(
                    ClipData.newPlainText("mdp", e.donnee.optString("mdp")).apply {
                        if (Build.VERSION.SDK_INT >= 33) description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
                    })
                Toast.makeText(this, R.string.jv_mdp_copie, Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton(R.string.jv_pan_retirer_mdp) { _, _ ->
                if (noms.isNotEmpty()) AlertDialog.Builder(this).setItems(noms) { _, i -> l.getOrNull(i)?.let { coffre.retirer(it.id) } }.show()
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    /** Empreinte (ou code du téléphone) ; la clé des mots de passe est valable 30 s ensuite. */
    private fun empreinte(titre: Int, ok: () -> Unit) {
        if (Build.VERSION.SDK_INT < 30) { Toast.makeText(this, R.string.jv_mdp_android_ancien, Toast.LENGTH_LONG).show(); return }
        BiometricPrompt.Builder(this).setTitle(getString(titre))
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            .build().authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { ok() }
            })
    }

    // ------------------------------------------------------------------ login JaiView

    private fun loginJaiView() {
        val d = m.hoteConnexion?.let { Nettoyeur.domaineDe("https://$it/") } ?: return
        empreinte(R.string.jv_login_jaiview) {
            val l = try { coffre.lister(Coffre.MDP, 300).filter { it.donnee.optString("domaine") == d } } catch (_: Exception) { emptyList() }
            when (l.size) {
                0 -> Toast.makeText(this, R.string.jv_mdp_aucun_site, Toast.LENGTH_LONG).show()
                1 -> remplir(l[0].donnee)
                else -> AlertDialog.Builder(this).setItems(l.map { it.donnee.optString("identifiant") }.toTypedArray()) { _, i -> remplir(l[i].donnee) }.show()
            }
        }
    }

    /**
     * Remplit la VRAIE page, au moment même du remplissage, seulement si la prise parle encore depuis
     * le cadre principal, en https, sur le domaine du mot de passe, et que ce domaine est de confiance.
     * Une redirection pendant l'empreinte (autre page, autre domaine) annule tout.
     */
    private fun remplir(o: JSONObject) {
        val p = m.pagePort
        val h = p?.let { Moteur.hoteSur(it) }
        val d = o.optString("domaine")
        if (p == null || h == null || Nettoyeur.domaineDe("https://$h/") != d || !deConfiance(d) || m.mode == Mode.LECTURE) {
            Toast.makeText(this, R.string.jv_login_page_partie, Toast.LENGTH_LONG).show(); boutonLogin.visibility = View.GONE; return
        }
        p.postMessage(JSONObject().put("identifiant", o.optString("identifiant")).put("mdp", o.optString("mdp")))
        JournalNav.entree(this, "login_jaiview", JSONObject().put("site", IdSite.de(this, d)).put("section", "content").put("mode", m.mode.code))
        boutonLogin.visibility = View.GONE
    }

    // ------------------------------------------------------------------ la laisse (navigation)

    private inner class Progres : GeckoSession.ProgressDelegate {
        override fun onPageStop(s: GeckoSession, succes: Boolean) {
            if (s !== m.session) return
            if (m.mode != Mode.LECTURE && !m.coupee) principal.post { if (!isDestroyed) bilanVraie() }
        }
    }

    /**
     * Lecture : le moteur ne charge QUE la page nettoyée qu'on vient de lui donner ; un lien
     * cliqué revient à JaiView. Interactif/Brut : la vraie page et ses liens se chargent
     * (la laisse filtre les sous-ressources) ; l'adresse suit.
     */
    private inner class Laisse : GeckoSession.NavigationDelegate {
        override fun onLoadRequest(s: GeckoSession, r: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> {
            val uri = r.uri
            // Un onglet en veille ne navigue pas (sa page reste telle quelle jusqu'à ce qu'on le montre).
            if (s !== m.session) return GeckoResult.fromValue(if (uri == "about:blank") AllowOrDeny.ALLOW else AllowOrDeny.DENY)
            if (m.chargementAttendu && (uri == m.pageAutorisee || uri.startsWith("data:text/html"))) {
                m.chargementAttendu = false
                return GeckoResult.fromValue(AllowOrDeny.ALLOW)
            }
            if (uri == "about:blank") return GeckoResult.fromValue(AllowOrDeny.ALLOW)
            val web = uri.startsWith("https://") || uri.startsWith("http://")
            if (m.mode != Mode.LECTURE && web) {
                principal.post {
                    if (uri != m.courante) { m.courante?.let { m.historique.addLast(it) }; m.courante = uri; adresse.setText(uri) }
                    val d = Nettoyeur.domaineDe(uri)
                    if (d != m.siteEnCours) { m.siteEnCours = d; synchronized(m.vus) { m.vus.clear() }; m.hoteConnexion = null; boutonLogin.visibility = View.GONE }
                }
                return GeckoResult.fromValue(AllowOrDeny.ALLOW)
            }
            if (web) principal.post { ouvrir(uri, true) }
            else if (uri.startsWith("data:")) principal.post { poserBandeau(getString(R.string.jv_nav_formulaire)); bandeau.visibility = View.VISIBLE }
            return GeckoResult.fromValue(AllowOrDeny.DENY)
        }

        override fun onSubframeLoadRequest(s: GeckoSession, r: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> =
            GeckoResult.fromValue(if (m.mode == Mode.LECTURE) AllowOrDeny.DENY else AllowOrDeny.ALLOW)

        override fun onNewSession(s: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
            // Un lien « nouvelle fenêtre » s'ouvre dans un NOUVEL onglet.
            if (s === m.session && (uri.startsWith("https://") || uri.startsWith("http://"))) principal.post { ouvrirDansOnglet(uri) }
            return null
        }
    }

    companion object {
        const val EXTRA_ADRESSE = "adresse"
    }
}

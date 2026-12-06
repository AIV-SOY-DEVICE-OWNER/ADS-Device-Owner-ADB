// EcranPrincipal.kt — AIV au design JAIVU (gabarit ADS) : barre du haut, écrans, panneau latéral.
//
// PRINCIPE : L'ÉCRAN NE PROMET QUE CE QU'IL PEUT PROUVER
// Chaque valeur vient d'un compteur ou d'un état réellement lu. Ce qui n'est pas mesuré est
// dit « pas encore mesuré », jamais comblé par une phrase rassurante.
//
// LES ACTIONS RESTENT RÉVERSIBLES : établir / arrêter le tunnel, démarrer / arrêter la collecte.
// Aucun bouton n'efface de donnée : l'effacement n'a lieu qu'après la confirmation d'OSS et la
// période de grâce, tout seul.
package com.jaivu.aiv.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.drawerlayout.widget.DrawerLayout
import com.jaivu.aiv.AivApplication
import com.jaivu.aiv.R
import com.jaivu.aiv.coeur.ContratPorte
import com.jaivu.aiv.coeur.ErreurConfig
import com.jaivu.aiv.coeur.Interrupteurs
import com.jaivu.aiv.coeur.TrioContrat
import com.jaivu.aiv.reseau.ClientPorte
import com.jaivu.aiv.service.ServiceCollecte
import com.jaivu.aiv.vpn.ServiceVpn
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.jaivu.design.R as D

class EcranPrincipal : AppCompatActivity() {

    private enum class Ecran { ACCUEIL, JOURNAL, FLUX, ANOMALIES, APPLICATIONS, OBSERVE, REGLAGES }

    private lateinit var app: AivApplication
    private lateinit var tiroir: DrawerLayout
    private lateinit var zone: FrameLayout
    private val reglages by lazy { ReglagesAiv(this) }
    private var ecran = Ecran.ACCUEIL
    private var page = 0
    private val principal = Handler(Looper.getMainLooper())
    private val rafraichissement = object : Runnable {
        override fun run() {
            if (ecran == Ecran.ACCUEIL) remplirAccueil()
            // Applications : réaffiché seul dès que le premier inventaire est prêt.
            if (ecran == Ecran.APPLICATIONS && appsEnAttente && app.inventaire.dernier != null) afficher(Ecran.APPLICATIONS)
            principal.postDelayed(this, PERIODE_MS)
        }
    }

    // Journal en flux : la page est lue hors du fil de l'écran, puis seules les lignes arrivées depuis
    // les curseurs sont ajoutées en haut. Rien n'est gardé quand on quitte l'écran.
    private val lecteurJournal = java.util.concurrent.Executors.newSingleThreadExecutor()
    /** Change à chaque nouvel affichage : une lecture lancée pour un affichage périmé est ignorée. */
    private var generationJournal = 0
    private var curseurJournal = -1L
    private var curseurAds = -1L
    private var choisiesJournal: Set<String>? = null
    private var totalAivJournal = 0
    private var totalAdsJournal = 0
    private var horlogeJournal: HorlogeJournal? = null
    private var comptesAds: Map<String, Long>? = null
    private val nomsApps = HashMap<String, String>()
    private val uidsApps = HashMap<String, String>()
    private val fluxJournal = object : Runnable {
        override fun run() {
            if (ecran == Ecran.JOURNAL && page == 0) ajouterNouveaux()
            principal.postDelayed(this, JOURNAL_PERIODE_MS)
        }
    }

    private val requeteVpn = 4201
    private val requeteNotifications = 4202

    override fun attachBaseContext(base: Context) {
        val echelle = com.jaivu.design.commun.Apparence.echelle(base)
        val conf = android.content.res.Configuration(base.resources.configuration).apply { fontScale *= echelle }
        super.attachBaseContext(base.createConfigurationContext(conf))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        theme.applyStyle(when (reglages.couleur) {
            ReglagesAiv.Couleur.ORANGE -> D.style.jv_Action_Orange
            ReglagesAiv.Couleur.LAVANDE -> D.style.jv_Action_Lavande
            ReglagesAiv.Couleur.NEUTRE -> D.style.jv_Action_Neutre
        }, true)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.ecran_principal)
        app = applicationContext as? AivApplication ?: throw IllegalStateException("application inattendue")
        tiroir = findViewById(R.id.tiroir)
        zone = findViewById(R.id.zone)
        poserMarges()
        brancherPanneau()
        savedInstanceState?.getString(CLE_ECRAN)?.let { n -> Ecran.values().firstOrNull { it.name == n }?.let { ecran = it } }
        page = savedInstanceState?.getInt(CLE_PAGE) ?: 0
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    tiroir.isDrawerOpen(GravityCompat.START) -> tiroir.closeDrawer(GravityCompat.START)
                    ecran != Ecran.ACCUEIL -> afficher(Ecran.ACCUEIL)
                    com.jaivu.design.commun.RetourApp.retourner(this@EcranPrincipal) -> Unit   // ouverte par une app JAIVU : on y revient
                    else -> finish()
                }
            }
        })
        demanderNotifications()
        ecranDemande(intent)?.let { ecran = it }
        if (savedInstanceState == null) numeroAOuvrir = numeroDemande(intent)
        afficher(ecran)
    }

    /** Ouverture depuis la pastille : aller droit à l'écran demandé. */
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        numeroAOuvrir = numeroDemande(intent)
        ecranDemande(intent)?.let { afficher(it) }
    }

    /** PA01 : numéro d'anomalie à ouvrir, venu de la fenêtre de la pastille ; lu une seule fois. */
    private var numeroAOuvrir: Long? = null

    private fun numeroDemande(i: android.content.Intent?): Long? =
        i?.getLongExtra(com.jaivu.aiv.pastille.ServicePastille.EXTRA_NUMERO, 0L)?.takeIf { it > 0L }

    private fun ecranDemande(i: android.content.Intent?): Ecran? =
        if (i?.getStringExtra(com.jaivu.aiv.pastille.ServicePastille.EXTRA_ECRAN) ==
            com.jaivu.aiv.pastille.ServicePastille.ECRAN_ANOMALIES) Ecran.ANOMALIES else null

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(CLE_ECRAN, ecran.name)
        outState.putInt(CLE_PAGE, page)
    }

    override fun onResume() {
        super.onResume()
        principal.post(rafraichissement)
        principal.postDelayed(fluxJournal, JOURNAL_PERIODE_MS)
    }

    override fun onPause() {
        principal.removeCallbacks(rafraichissement)
        principal.removeCallbacks(fluxJournal)
        super.onPause()
    }

    override fun onDestroy() {
        lecteurJournal.shutdownNow()
        super.onDestroy()
    }

    @Deprecated("Activity Result API non utilisée : une seule demande, celle du VPN.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == requeteVpn) {
            if (resultCode == RESULT_OK) demarrerVpn() else message(R.string.aiv_tunnel_refuse)
            remplirAccueil()
        }
    }

    // ---- Marges : rien sous les barres d'Android ------------------------------------------

    private fun poserMarges() {
        val contenu = findViewById<View>(R.id.contenu)
        val panneau = findViewById<View>(R.id.panneau)
        ViewCompat.setOnApplyWindowInsetsListener(tiroir) { _, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            contenu.setPadding(b.left, b.top, b.right, b.bottom)
            panneau.setPadding(b.left, b.top, 0, b.bottom)
            WindowInsetsCompat.CONSUMED
        }
    }

    // ---- Panneau latéral (Panneau-AIV) ----------------------------------------------------

    private fun brancherPanneau() {
        findViewById<View>(R.id.bouton_menu).setOnClickListener { tiroir.openDrawer(GravityCompat.START) }
        val lignes = mapOf(
            R.id.menu_accueil to Ecran.ACCUEIL, R.id.menu_journal to Ecran.JOURNAL, R.id.menu_flux to Ecran.FLUX,
            R.id.menu_anomalies to Ecran.ANOMALIES, R.id.menu_applications to Ecran.APPLICATIONS,
            R.id.menu_observe to Ecran.OBSERVE, R.id.menu_reglages to Ecran.REGLAGES
        )
        for ((id, e) in lignes) findViewById<View>(id).setOnClickListener {
            tiroir.closeDrawer(GravityCompat.START)
            if (e == Ecran.JOURNAL) page = 0
            afficher(e)
        }
        // Les apps JAIVU de la série com.jarvis.* (l'ADS du trio d'AIV pour ADS).
        lancerSur(R.id.menu_ads, TrioContrat.ADS_PAQUET, R.string.aiv_app_ads)
        lancerSur(R.id.menu_jaivu, TrioContrat.JARVIS_PAQUET, R.string.aiv_app_jaivu)
        lancerSur(R.id.menu_navigateur, TrioContrat.NAVIGATEUR_PAQUET, R.string.aiv_app_navigateur)
        // Les icônes des apps gardent leurs couleurs : pas de teinte.
        for (id in listOf(R.id.menu_ads, R.id.menu_jaivu, R.id.menu_navigateur)) {
            val t = findViewById<TextView>(id)
            val d = t.compoundDrawablesRelative[0]?.mutate() ?: continue
            val px = (28 * resources.displayMetrics.density).toInt()
            d.setBounds(0, 0, px, px)
            t.compoundDrawableTintList = null
            t.setCompoundDrawablesRelative(d, null, null, null)
        }
    }

    private fun lancerSur(id: Int, paquet: String, nom: Int) {
        findViewById<View>(id).setOnClickListener {
            // Ouverte avec l'avis RETOUR : le bouton retour de l'autre app ramène ici.
            if (com.jaivu.design.commun.RetourApp.ouvrir(this, paquet)) tiroir.closeDrawer(GravityCompat.START)
            else { tiroir.closeDrawer(GravityCompat.START); message(getString(R.string.aiv_app_absente, getString(nom))) }
        }
    }

    // ---- Navigation entre écrans -----------------------------------------------------------

    private fun afficher(e: Ecran) {
        if (ecran == Ecran.JOURNAL) oublierJournal()
        ecran = e
        zone.removeAllViews()
        val couche = when (e) {
            Ecran.ACCUEIL -> R.layout.vue_accueil
            Ecran.JOURNAL -> R.layout.vue_journal
            Ecran.ANOMALIES -> R.layout.vue_anomalies
            Ecran.OBSERVE -> R.layout.vue_observe
            Ecran.REGLAGES -> R.layout.vue_reglages
            Ecran.FLUX -> 0
            Ecran.APPLICATIONS -> 0
        }
        if (couche != 0) layoutInflater.inflate(couche, zone, true)
        val menus = mapOf(
            Ecran.ACCUEIL to R.id.menu_accueil, Ecran.JOURNAL to R.id.menu_journal, Ecran.FLUX to R.id.menu_flux,
            Ecran.ANOMALIES to R.id.menu_anomalies, Ecran.APPLICATIONS to R.id.menu_applications,
            Ecran.OBSERVE to R.id.menu_observe, Ecran.REGLAGES to R.id.menu_reglages
        )
        for ((x, id) in menus) {
            val v = findViewById<View>(id)
            if (x == e) v.setBackgroundResource(D.drawable.jv_ligne_courante) else v.setBackgroundResource(D.drawable.jv_ligne_menu)
        }
        findViewById<TextView>(R.id.barre_titre).setText(if (e == Ecran.ACCUEIL) R.string.nom_application else titre(e))
        findViewById<TextView>(R.id.barre_sous_titre).setText(if (e == Ecran.ACCUEIL) R.string.aiv_sous_titre else R.string.nom_application)
        when (e) {
            Ecran.ACCUEIL -> brancherAccueil()
            Ecran.JOURNAL -> remplirJournal()
            Ecran.ANOMALIES -> remplirAnomalies()
            Ecran.OBSERVE -> remplirObserve()
            Ecran.REGLAGES -> brancherReglages()
            Ecran.FLUX -> remplirFlux()
            Ecran.APPLICATIONS -> remplirApplications()
        }
        remplirLien()
    }

    private fun titre(e: Ecran) = when (e) {
        Ecran.JOURNAL -> R.string.aiv_menu_journal
        Ecran.FLUX -> R.string.aiv_menu_flux
        Ecran.ANOMALIES -> R.string.aiv_menu_anomalies
        Ecran.APPLICATIONS -> R.string.aiv_menu_applications
        Ecran.OBSERVE -> R.string.aiv_menu_observe
        Ecran.REGLAGES -> R.string.aiv_menu_reglages
        Ecran.ACCUEIL -> R.string.nom_application
    }

    /** Onglet Applications (niveaux A1–A5, blocs, dossier complet) : voir [EcranApplications]. */
    private var appsEnAttente = false

    private fun remplirApplications() {
        appsEnAttente = app.inventaire.dernier == null
        val p = (16 * resources.displayMetrics.density).toInt()
        val liste = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(p, p, p, p * 2) }
        zone.addView(android.widget.ScrollView(this).apply {
            setBackgroundColor(getColor(D.color.jv_fond)); isFillViewport = true; addView(liste)
        })
        EcranApplications(this, app).remplir(liste)
    }

    /** Onglet Flux : regroupement par app, destination et protocole (voir [EcranFlux]). */
    private fun remplirFlux() {
        val p = (16 * resources.displayMetrics.density).toInt()
        val liste = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(p, p, p, p * 2) }
        zone.addView(android.widget.ScrollView(this).apply {
            setBackgroundColor(getColor(D.color.jv_fond)); isFillViewport = true; addView(liste)
        })
        EcranFlux(this, app, ::nomApp, reglages.vue == ReglagesAiv.Vue.TI).remplir(liste)
    }

    /** « Ce qu'AIV observe » : la liste fixe, puis l'état mesuré du relevé AppOps reçu d'ADS. */
    private fun remplirObserve() {
        zone.findViewById<TextView>(R.id.observe_titre).setText(R.string.aiv_observe_titre)
        val bloc = zone.findViewById<LinearLayout>(R.id.observe_appops) ?: return
        bloc.removeAllViews()
        val c = app.config
        val delai = c.appopsPeriodeMs * c.appopsPeriodesInactif
        val v = app.etatAppOps.vue(android.os.SystemClock.elapsedRealtime(), delai)
        val heure = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        fun l(lib: Int, valeur: String) = bloc.addView(ligneValeur(getString(lib), valeur))
        l(R.string.aiv_appops_lbl_source, getString(R.string.aiv_appops_source))
        l(R.string.aiv_appops_lbl_etat, when {
            !v.dejaRecu -> getString(R.string.aiv_appops_jamais)
            !v.ceDemarrage -> getString(R.string.aiv_appops_pas_ce_demarrage)
            v.actif -> getString(R.string.aiv_appops_actif)
            else -> getString(R.string.aiv_appops_inactif, (v.depuisMs / 60_000L).toInt())
        })
        l(R.string.aiv_appops_lbl_periode, getString(R.string.aiv_appops_periode, (c.appopsPeriodeMs / 1000L).toInt(), c.appopsPeriodesInactif))
        if (v.dejaRecu) {
            l(R.string.aiv_appops_lbl_dernier, getString(R.string.aiv_appops_dernier, v.dernierNumero, heure.format(Date(v.dernierUtcMs))))
            l(R.string.aiv_appops_lbl_ops, if (v.opsSuivies.isEmpty()) getString(R.string.aiv_appops_ops_aucune)
                else getString(R.string.aiv_appops_ops, v.opsSuivies.size, v.opsSuivies.joinToString(", ")))
            l(R.string.aiv_appops_lbl_releve, getString(R.string.aiv_appops_releve, v.accesDernierReleve, v.paquetsDernierReleve, v.erreursDernierReleve))
            l(R.string.aiv_appops_lbl_acces, getString(R.string.aiv_appops_acces, v.accesDemarrage, v.releves, v.accesTotal))
        }
        l(R.string.aiv_appops_lbl_refus, getString(R.string.aiv_appops_refus, app.etatAppOps.refus.get(),
            app.etatAppOps.dernierRefus ?: getString(R.string.aiv_journal_aucun), v.doublons, v.nonCroissants, app.etatAppOps.pertes.get()))
    }

    private fun ligneValeur(libelle: String, valeur: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val p = (6 * resources.displayMetrics.density).toInt()
        setPadding(0, p, 0, p)
        addView(TextView(this@EcranPrincipal).apply { text = libelle; textSize = 13f; setTextColor(getColor(D.color.jv_texte_secondaire)) })
        addView(TextView(this@EcranPrincipal).apply { text = valeur; textSize = 14f; setTextColor(getColor(D.color.jv_texte)) })
    }

    /**
     * UNE seule pastille (en haut) : le pire de ce que AIV voit. VPN tombé = rouge (le couloir est
     * coupé, les données sont à moitié perdues) ; ADS absent ou pas encore mesuré = attention ;
     * sinon opérationnel. Plus de pastille dans le panneau ni sur l'accueil.
     */
    private fun remplirLien() {
        val vpn = EtatPublie.vpnEtabli(this)
        val boot = sur { app.horloge.instant().bootId }
        val adsVu = EtatPublie.adsVuCeDemarrage(this, boot)
        when {
            !vpn -> pastille(findViewById(R.id.pastille_lien), R.string.aiv_lien_hors_ligne, D.drawable.jv_etat_grave)
            com.jaivu.aiv.AlerteEnvoi.bloque(app) -> pastille(findViewById(R.id.pastille_lien), R.string.aiv_pastille_envoi_bloque, D.drawable.jv_etat_attention)
            !adsVu -> pastille(findViewById(R.id.pastille_lien), R.string.aiv_pastille_attention, D.drawable.jv_etat_attention)
            else -> pastille(findViewById(R.id.pastille_lien), R.string.aiv_pastille_ok, D.drawable.jv_etat_ok)
        }
        findViewById<View>(R.id.pastille_panneau).visibility = View.GONE
    }

    private fun pastille(t: TextView, texte: Int, point: Int) {
        t.setText(texte)
        t.setCompoundDrawablesRelativeWithIntrinsicBounds(point, 0, 0, 0)
    }

    private fun estInstalle(paquet: String): Boolean = try {
        packageManager.getPackageInfo(paquet, 0); true
    } catch (_: PackageManager.NameNotFoundException) { false }

    // ---- Accueil ------------------------------------------------------------------------------

    private fun brancherAccueil() {
        zone.findViewById<Button>(R.id.bouton_tunnel).setOnClickListener { basculerVpn() }
        zone.findViewById<Button>(R.id.bouton_portee).setOnClickListener { basculerPortee() }
        zone.findViewById<Button>(R.id.bouton_collecte).setOnClickListener { basculerCollecte() }
        remplirAccueil()
    }

    private fun remplirAccueil() {
        val v = zone.findViewById<View>(R.id.verdict) ?: return
        remplirLien()
        val vpn = EtatPublie.vpnEtabli(this)
        val collecte = EtatPublie.collecteActive(this)
        val configOk = app.configErreurs.isEmpty() && app.config.actif
        data class Verdict(val fond: Int, val signe: Int, val mots: Int, val phrase: Int, val couleur: Int)
        val verdict = when {
            !configOk -> Verdict(D.drawable.jv_verdict_grave, D.drawable.jv_signe_grave, R.string.aiv_verdict_config, R.string.aiv_phrase_config, D.color.jv_grave)
            vpn && collecte -> Verdict(D.drawable.jv_verdict_ok, D.drawable.jv_signe_ok, R.string.aiv_verdict_connecte, R.string.aiv_phrase_complet, D.color.jv_ok)
            collecte -> Verdict(D.drawable.jv_verdict_attention, D.drawable.jv_signe_attention, R.string.aiv_verdict_tunnel_absent, R.string.aiv_phrase_sans_vpn, D.color.jv_attention)
            else -> Verdict(D.drawable.jv_verdict_neutre, D.drawable.jv_signe_neutre, R.string.aiv_verdict_arrete, R.string.aiv_phrase_arrete, D.color.jv_texte)
        }
        v.setBackgroundResource(verdict.fond)
        zone.findViewById<ImageView>(R.id.verdict_forme).setImageResource(verdict.signe)
        zone.findViewById<TextView>(R.id.verdict_mots).apply { setText(verdict.mots); setTextColor(getColor(verdict.couleur)) }
        zone.findViewById<TextView>(R.id.phrase_etat).setText(verdict.phrase)
        zone.findViewById<View>(R.id.pastille_ads).visibility = View.GONE

        val ti = reglages.vue == ReglagesAiv.Vue.TI
        valeur(R.id.valeur_horloge, horloge(ti))
        valeur(R.id.valeur_config, getString(if (configOk) R.string.aiv_val_acceptee else R.string.aiv_val_refusee) +
            if (ti && !configOk) " · " + app.configChamps.joinToString(",") else "")
        valeur(R.id.valeur_coffre, getString(if (app.chiffrementDisponible()) R.string.aiv_val_verrouille else R.string.aiv_val_indisponible))
        app.mesurerWebView()
        valeur(R.id.valeur_webview, when (val w = app.mesureWebView) {
            null -> getString(R.string.aiv_val_webview_calcul)
            else -> when (w.statut) {
                com.jaivu.aiv.coeur.StatutWebView.ABSENT -> getString(R.string.aiv_val_webview_absent, w.dexLus, w.tolerees.size)
                com.jaivu.aiv.coeur.StatutWebView.PRESENT -> getString(R.string.aiv_val_webview_present, w.interdits.take(3).joinToString())
                com.jaivu.aiv.coeur.StatutWebView.ERREUR -> getString(R.string.aiv_val_webview_erreur, w.motif ?: "?")
            }
        })
        val attente = sur { app.fileLocale.taille() } ?: 0
        valeur(R.id.valeur_file, getString(R.string.aiv_val_en_attente, attente))
        val etatCorr = sur { app.etatCorrelation() }
        valeur(R.id.valeur_correlation, if (etatCorr == null) getString(R.string.aiv_val_indisponible)
            else getString(R.string.aiv_val_correlation, etatCorr.compteParActeur.values.sum() + etatCorr.inconnus, etatCorr.alertes.size))

        val id = app.identiteRelais.identifiant()
        valeur(R.id.valeur_dossier, if (id == null) getString(R.string.aiv_val_indisponible) else "aiv/" + (if (ti) id else id.take(8) + "…") + "/")
        valeur(R.id.valeur_attente, attente.toString())
        valeur(R.id.valeur_grace, (sur { app.fileLocale.enGrace() } ?: 0).toString())
        valeur(R.id.valeur_confirmes, EtatPublie.envoiConfirmesTotal(this).toString())
        valeur(R.id.valeur_dernier_envoi, dernierEnvoi(ti))
        zone.findViewById<TextView>(R.id.valeur_dernier_envoi)?.let { aide ->
            (aide.parent.parent as? LinearLayout)?.let { carte ->
                (carte.getChildAt(carte.childCount - 1) as? TextView)?.text = getString(R.string.aiv_oss_aide, dureeGrace())
            }
        }
        zone.findViewById<Button>(R.id.bouton_tunnel).setText(if (vpn) R.string.aiv_tunnel_arreter else R.string.aiv_tunnel_etablir)
        zone.findViewById<Button>(R.id.bouton_portee).setText(
            if (EtatPublie.vpnToutLeTelephone(this)) R.string.aiv_portee_tout else R.string.aiv_portee_test)
        zone.findViewById<Button>(R.id.bouton_collecte).setText(if (collecte) R.string.aiv_collecte_arreter else R.string.aiv_collecte_demarrer)
    }

    private fun dureeGrace(): String = getString(R.string.aiv_heures, (app.config.effacementGraceMs / 3_600_000L).toInt())

    private fun dernierEnvoi(ti: Boolean): String {
        if (!app.interrupteurs.actif(Interrupteurs.ENVOI_CLOUD)) return getString(R.string.aiv_envoi_coupe)
        val code = EtatPublie.envoiCode(this) ?: return getString(R.string.aiv_envoi_jamais)
        return when {
            code.isEmpty() -> getString(R.string.aiv_envoi_reussi)
            code.contains("_403") -> getString(R.string.aiv_envoi_non_autorise) + if (ti) " · $code" else ""
            code.contains(ClientPorte.CODE_SANS_PROTECTION) || code.contains("sans_vpn") -> getString(R.string.aiv_envoi_sans_tunnel)
            else -> getString(R.string.aiv_envoi_echec, code)
        }
    }

    private fun horloge(ti: Boolean): String {
        val instant = sur { app.horloge.instant() } ?: return getString(R.string.aiv_val_indisponible)
        val heure = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()).format(Date(app.horloge.heureMuraleMs()))
        return if (ti) "boot ${instant.bootId.take(8)} · ${instant.elapsedMs} ms" else heure
    }

    private fun valeur(id: Int, texte: String) { zone.findViewById<TextView>(id)?.text = texte }

    private inline fun <T> sur(bloc: () -> T): T? = try { bloc() } catch (_: Exception) { null }

    private fun message(texte: Int) = message(getString(texte))

    private fun message(texte: String) {
        val m = zone.findViewById<TextView>(R.id.message_action)
        if (m == null) { android.widget.Toast.makeText(this, texte, android.widget.Toast.LENGTH_SHORT).show(); return }
        m.text = texte
        m.visibility = View.VISIBLE
    }

    // ---- Actions (réversibles) ----------------------------------------------------------------

    private fun basculerVpn() {
        if (EtatPublie.vpnEtabli(this)) {
            EtatPublie.publierVpnVoulu(this, false)
            startService(Intent(this, ServiceVpn::class.java).apply { action = ServiceVpn.ACTION_ARRETER })
            remplirAccueil()
            return
        }
        val preparation = ServiceVpn.preparer(this)
        @Suppress("DEPRECATION")
        if (preparation != null) startActivityForResult(preparation, requeteVpn) else demarrerVpn()
    }

    private fun demarrerVpn() {
        val intention = Intent(this, ServiceVpn::class.java).apply { action = ServiceVpn.ACTION_ETABLIR }
        EtatPublie.publierVpnVoulu(this, true)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intention) else startService(intention)
        } catch (_: Exception) {
            message(R.string.aiv_tunnel_refuse)
        }
        principal.postDelayed({ remplirAccueil() }, 800)
    }

    /**
     * Portée du tunnel : applis de test seulement (défaut) ou tout le téléphone. Si le tunnel
     * tourne, il est rétabli tout de suite avec la nouvelle portée.
     */
    private fun basculerPortee() {
        EtatPublie.publierVpnToutLeTelephone(this, !EtatPublie.vpnToutLeTelephone(this))
        if (EtatPublie.vpnEtabli(this)) {
            val intention = Intent(this, ServiceVpn::class.java).apply { action = ServiceVpn.ACTION_RETABLIR }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intention) else startService(intention)
            } catch (_: Exception) {
                message(R.string.aiv_tunnel_refuse)
            }
        }
        remplirAccueil()
        principal.postDelayed({ remplirAccueil() }, 1200)
    }

    private fun basculerCollecte() {
        if (EtatPublie.collecteActive(this)) ServiceCollecte.arreter(this)
        else ServiceCollecte.demarrer(this, declencheur = "ecran")
        principal.postDelayed({ remplirAccueil() }, 500)
    }

    private fun demanderNotifications() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), requeteNotifications)
        }
    }

    // ---- Journal : pages de 100, les plus récents en haut ---------------------------------------

    /** Les colonnes du journal (libellé, largeur en dp), dans l'ordre de la 2.3.16. */
    private val colonnesJournal = listOf(
        R.string.aiv_col_niv to 44, R.string.aiv_col_heure to 104, R.string.aiv_col_application to 130,
        R.string.aiv_col_uid to 64, R.string.aiv_col_action to 170, R.string.aiv_col_service to 110,
        R.string.aiv_col_destination to 170, R.string.aiv_col_sens to 64, R.string.aiv_col_montant to 76,
        R.string.aiv_col_descendant to 76, R.string.aiv_col_flux to 96, R.string.aiv_col_detail to 240,
        R.string.aiv_col_ouvrir to 76
    )

    // ---- Largeur des colonnes : glisser le bord droit d'un titre ; double appui = largeur d'origine.
    // Gardée dans les préférences de l'appareil (simple confort d'affichage, aucune donnée).

    private fun prefsColonnes() = createDeviceProtectedStorageContext().getSharedPreferences(PREFS_COLONNES, Context.MODE_PRIVATE)

    private fun largeurColonne(n: Int): Int =
        prefsColonnes().getInt("col_$n", colonnesJournal[n].second).coerceIn(LARGEUR_MIN_DP, LARGEUR_MAX_DP)

    private fun appliquerLargeur(n: Int, largeurDp: Int, aussiLignes: Boolean) {
        val px = (largeurDp * resources.displayMetrics.density).toInt()
        val entete = zone.findViewById<LinearLayout>(R.id.journal_entete)
        entete.getChildAt(n)?.let { it.layoutParams = it.layoutParams.apply { width = px } }
        if (!aussiLignes) return
        val liste = zone.findViewById<LinearLayout>(R.id.journal_liste)
        for (i in 0 until liste.childCount) {
            val ligne = liste.getChildAt(i) as? LinearLayout ?: continue
            ligne.getChildAt(n)?.let { it.layoutParams = it.layoutParams.apply { width = px } }
        }
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun rendreAjustable(titre: TextView, n: Int) {
        val d = resources.displayMetrics.density
        val bord = BORD_POIGNEE_DP * d
        var depart = -1f
        var largeurDepart = 0
        val doubleAppui = android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: android.view.MotionEvent) = true
            override fun onDoubleTap(e: android.view.MotionEvent): Boolean {
                prefsColonnes().edit().remove("col_$n").apply()
                appliquerLargeur(n, colonnesJournal[n].second, true)
                return true
            }
        })
        titre.setOnTouchListener { v, ev ->
            doubleAppui.onTouchEvent(ev)
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    if (ev.x >= v.width - bord) {
                        depart = ev.rawX
                        largeurDepart = largeurColonne(n)
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    } else depart = -1f
                }
                android.view.MotionEvent.ACTION_MOVE -> if (depart >= 0f) {
                    val l = (largeurDepart + (ev.rawX - depart) / d).toInt().coerceIn(LARGEUR_MIN_DP, LARGEUR_MAX_DP)
                    appliquerLargeur(n, l, false)
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> if (depart >= 0f) {
                    val l = (largeurDepart + (ev.rawX - depart) / d).toInt().coerceIn(LARGEUR_MIN_DP, LARGEUR_MAX_DP)
                    prefsColonnes().edit().putInt("col_$n", l).apply()
                    appliquerLargeur(n, l, true)
                    depart = -1f
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                }
            }
            true
        }
    }

    private fun cellule(texte: CharSequence, largeurDp: Int, entete: Boolean): TextView = TextView(this).apply {
        val d = resources.displayMetrics.density
        layoutParams = LinearLayout.LayoutParams((largeurDp * d).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT)
        val p = (6 * d).toInt()
        setPadding(p, 0, p, 0)
        text = texte
        maxLines = if (entete) 1 else 3
        ellipsize = android.text.TextUtils.TruncateAt.END
        textSize = if (entete) 12f else 13f
        setTextColor(getColor(if (entete) D.color.jv_texte_secondaire else D.color.jv_texte))
    }

    /** Valeur d'une donnée de l'événement (ou de son objet `flux`), ou « — » si absente. */
    private fun donnee(ev: com.jaivu.aiv.coeur.EvenementJournal, vararg cles: String): String {
        val flux = ev.donnees[com.jaivu.aiv.coeur.Donnee.FLUX]?.enObjet()
        for (c in cles) {
            when (val v = ev.donnees[c] ?: flux?.get(c)) {
                is com.jaivu.aiv.coeur.ValeurJson.Texte -> return v.valeur
                is com.jaivu.aiv.coeur.ValeurJson.Nombre -> return if (v.valeur % 1.0 == 0.0) v.valeur.toLong().toString() else v.valeur.toString()
                is com.jaivu.aiv.coeur.ValeurJson.Booleen -> return v.valeur.toString()
                else -> Unit
            }
        }
        return TIRET
    }

    // ---- Les données d'ADS dans le Journal ----------------------------------------------------------

    private fun sourcesChoisies(): Set<String> {
        val toutes = listOf("aiv") + com.jaivu.aiv.coeur.ContratAds.SOURCES
        return prefsColonnes().getStringSet(CLE_SOURCES, null)?.filter { it in toutes }?.toSet() ?: toutes.toSet()
    }

    /** Une pastille par source ; toucher = voir ou cacher ; la liste repart de la page 1. */
    private fun afficherMenuSources(choisies: Set<String>, nb: Map<String, Long>) {
        val l = zone.findViewById<LinearLayout>(R.id.journal_sources_liste) ?: return
        l.removeAllViews()
        val d = resources.displayMetrics.density
        for (src in listOf("aiv") + com.jaivu.aiv.coeur.ContratAds.SOURCES) {
            val oui = src in choisies
            l.addView(TextView(this).apply {
                text = (if (oui) "✓ " else "") + libelleSource(src) + (nb[src]?.let { " · $it" } ?: "")
                textSize = 13f
                val p = (10 * d).toInt(); setPadding(p, (6 * d).toInt(), p, (6 * d).toInt())
                setTextColor(getColor(if (oui) D.color.jv_texte else D.color.jv_texte_secondaire))
                background = GradientDrawable().apply {
                    cornerRadius = 16 * d
                    setStroke((1 * d).toInt(), getColor(if (oui) D.color.jv_action_texte else D.color.jv_bordure))
                }
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = (8 * d).toInt() }
                setOnClickListener {
                    val n = if (oui) choisies - src else choisies + src
                    prefsColonnes().edit().putStringSet(CLE_SOURCES, n).apply()
                    page = 0; remplirJournal()
                }
            })
        }
    }

    private fun libelleSource(src: String): String = when (src) {
        "aiv" -> "AIV"; "ads" -> "ADS"; "security_log" -> getString(R.string.aiv_source_securite); "network_log" -> getString(R.string.aiv_source_reseau)
        "appops" -> "AppOps"; "logcat" -> "logcat"; "dumpsys" -> "dumpsys"; else -> src
    }

    private fun mots(etat: String): String = when (etat) {
        "ok" -> getString(R.string.aiv_ads_import_ok); "pas_encore" -> getString(R.string.aiv_ads_import_pas_encore)
        "ads_absent", "ads_colonnes" -> getString(R.string.aiv_ads_import_absent); "ads_refus" -> getString(R.string.aiv_ads_import_refus)
        "ads_mort" -> getString(R.string.aiv_ads_import_mort)
        else -> getString(R.string.aiv_ads_import_erreur)
    }

    /** Une ligne d'ADS, dans les mêmes colonnes que celles d'AIV. Toucher = le détail entier. */
    private fun ligneAds(l: com.jaivu.aiv.coeur.LigneAds, format: SimpleDateFormat, debut: (String) -> Long?, ti: Boolean): LinearLayout {
        val d = resources.displayMetrics.density
        val heure = format.format(Date(com.jaivu.aiv.coeur.OrdreJournal.cle(l.bootFamille, l.elapsedMs, l.wallMs, debut)))
        val app0 = l.paquet.takeIf { it.isNotEmpty() }?.let { if (ti) it else nomsApps.getOrPut(it) { nomApp(it) } } ?: libelleSource(l.source)
        val detail = (if (l.elapsedMs >= 0) "T+" + "%.3f".format(Locale.ROOT, l.elapsedMs / 1000.0) + " s · " else "") + l.donnees.take(300)
        val valeurs = listOf(TIRET, heure, app0, TIRET, if (ti) l.kind else l.kind.replace('_', ' '), libelleSource(l.source),
            TIRET, TIRET, TIRET, TIRET, TIRET, detail)
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            minimumHeight = (44 * d).toInt()
            val v = (6 * d).toInt(); setPadding(0, v, 0, v)
            valeurs.forEachIndexed { n, valeur -> addView(cellule(valeur, largeurColonne(n), false)) }
            addView(cellule(getString(R.string.aiv_journal_ouvrir), largeurColonne(colonnesJournal.lastIndex), false).apply { setTextColor(getColor(D.color.jv_action_texte)) })
            setOnClickListener {
                android.app.AlertDialog.Builder(this@EcranPrincipal)
                    .setTitle(libelleSource(l.source) + " · " + l.kind)
                    .setMessage("seq ${l.seq}\n${l.paquet}\n$heure · ${if (l.elapsedMs >= 0) "T+${l.elapsedMs} ms · ${l.bootFamille.take(9)}" else "—"}\n\n${l.donnees}")
                    .setPositiveButton(android.R.string.ok, null).show()
            }
        }
    }

    // ---- Journal en flux : lu hors du fil de l'écran, une page à la fois ----------------------------

    /** L'horloge commune aux lignes d'AIV et d'ADS (démarrage + temps monotone), lue une fois par ouverture. */
    private class HorlogeJournal(val bootIci: String, val bootAiv: String, val debutIci: Long) {
        val debut: (String) -> Long? = { b -> if (b == bootIci) debutIci else null }
        fun cle(x: Any): Long = when (x) {
            is com.jaivu.aiv.coeur.LigneAds -> com.jaivu.aiv.coeur.OrdreJournal.cle(x.bootFamille, x.elapsedMs, x.wallMs, debut)
            is com.jaivu.aiv.journal.LigneTampon -> x.evenement.let { e ->
                com.jaivu.aiv.coeur.OrdreJournal.cle(if (e.bootId == bootAiv) bootIci else "", e.elapsedMs, e.utcMillis, debut)
            }
            else -> Long.MIN_VALUE
        }
    }

    /** Une page lue hors du fil de l'écran : ses lignes (la plus récente en tête) et de quoi suivre le flux. */
    private class LectureJournal(
        val lignes: List<Any>, val totalAiv: Int, val curseurAiv: Long, val curseurAds: Long,
        val horloge: HorlogeJournal, val comptes: Map<String, Long>?, val totalBase: Long, val constats: Long
    )

    /** Ce qui sert à mettre une ligne en forme, préparé une fois par affichage. */
    private inner class FormeJournal {
        val ti = reglages.vue == ReglagesAiv.Vue.TI
        val format = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault())
        val envoye = getString(R.string.aiv_journal_envoye)
        val attente = getString(R.string.aiv_journal_attente)
        val d = resources.displayMetrics.density
    }

    /** Quitter le Journal : les lectures en cours sont ignorées et ce qui avait été retenu est jeté. */
    private fun oublierJournal() {
        generationJournal += 1
        curseurJournal = -1L
        curseurAds = -1L
        horlogeJournal = null
        comptesAds = null
        choisiesJournal = null
        totalAdsJournal = 0
        nomsApps.clear()
        uidsApps.clear()
    }

    /** Affiche la page courante : l'en-tête et les sources tout de suite, les lignes dès que la lecture est faite. */
    private fun remplirJournal() {
        val generation = ++generationJournal
        curseurJournal = -1L
        val choisies = sourcesChoisies()
        afficherMenuSources(choisies, comptesAds.orEmpty())
        // Plus de pavé de texte en haut du journal : l'état de la collecte se lit sur l'accueil (pas de répétition).
        zone.findViewById<View>(R.id.journal_aide).visibility = View.GONE
        val entete = zone.findViewById<LinearLayout>(R.id.journal_entete)
        entete.removeAllViews()
        colonnesJournal.forEachIndexed { n, (libelle, _) ->
            val titre = cellule(getString(libelle) + " ⋮", largeurColonne(n), true)
            titre.gravity = android.view.Gravity.CENTER_VERTICAL
            titre.minHeight = (36 * resources.displayMetrics.density).toInt()
            rendreAjustable(titre, n)
            entete.addView(titre)
        }
        val p = page
        val avecComptes = comptesAds == null
        lecteurJournal.execute {
            val l = sur { lireJournal(p, choisies, avecComptes) }
            runOnUiThread { if (generation == generationJournal && ecran == Ecran.JOURNAL) afficherPageJournal(l, choisies) }
        }
    }

    /**
     * Hors du fil de l'écran. Seules les lignes nécessaires sont lues : les (page + 1) × 100 plus récentes
     * de chaque source suffisent pour trouver la page dans le mélange. Les comptes par source (lourds sur
     * une grosse base) ne sont lus qu'à l'ouverture.
     */
    private fun lireJournal(p: Int, choisies: Set<String>, avecComptes: Boolean): LectureJournal {
        val besoin = (p + 1) * PAR_PAGE
        val horloge = HorlogeJournal(
            sur { app.importAds.bootFamille() }.orEmpty(), sur { app.horloge.demarrage() }.orEmpty(), app.importAds.debutBootCourant()
        )
        val aiv = if ("aiv" in choisies) sur { app.fileLocale.page(0, besoin) } else null
        val sourcesAds = choisies - "aiv"
        val ads = sur { app.importAds.stockage.recentes(sourcesAds, minOf(besoin, LIGNES_ADS_MAX)) }.orEmpty()
        // Comptes plafonnés lus dans l'index : GROUP BY sur toute la table prenait plus de 30 s et bloquait le journal.
        val comptes = if (avecComptes) sur { app.importAds.stockage.compteParSource(com.jaivu.aiv.coeur.ContratAds.SOURCES, LIGNES_ADS_MAX) } else null
        val constats = if (avecComptes) sur { app.importAds.stockage.groupes().sumOf { it.n } } ?: 0L else 0L
        val tous: List<Any> = aiv?.lignes.orEmpty() + ads
        val lignes = tous.sortedByDescending { horloge.cle(it) }.drop(p * PAR_PAGE).take(PAR_PAGE)
        return LectureJournal(lignes, aiv?.total ?: 0, aiv?.curseur ?: 0L, ads.maxOfOrNull { it.seq } ?: 0L,
            horloge, comptes, comptes?.values?.sum() ?: 0L, constats)
    }

    private fun afficherPageJournal(l: LectureJournal?, choisies: Set<String>) {
        if (l?.comptes != null) {
            comptesAds = l.comptes
            afficherMenuSources(choisies, l.comptes)
            zone.findViewById<TextView>(R.id.journal_ads_etat)?.text =
                getString(R.string.aiv_ads_etat, l.totalBase, mots(app.importAds.dernierEtat), l.constats)
        }
        // Les lignes d'ADS comptées pour les pages : depuis les comptes lus à l'ouverture, puis tenues par le flux.
        if (l?.comptes != null || choisies != choisiesJournal) {
            totalAdsJournal = comptesAds?.let { c -> minOf((choisies - "aiv").sumOf { c[it] ?: 0L }, LIGNES_ADS_MAX.toLong()).toInt() } ?: 0
            choisiesJournal = choisies
        }
        val total = (l?.totalAiv ?: 0) + totalAdsJournal
        val pages = maxOf(1, (total + PAR_PAGE - 1) / PAR_PAGE)
        if (page > pages - 1) { page = pages - 1; remplirJournal(); return }
        horlogeJournal = l?.horloge
        totalAivJournal = l?.totalAiv ?: 0
        curseurJournal = l?.curseurAiv ?: -1L
        curseurAds = l?.curseurAds ?: -1L
        val liste = zone.findViewById<LinearLayout>(R.id.journal_liste)
        liste.removeAllViews()
        val forme = FormeJournal()
        var erreurs = 0
        l?.let { r -> for (x in r.lignes) if (!ajouterLigneJournal(liste, x, forme, r.horloge, -1)) erreurs += 1 }
        if (erreurs > 0) message(getString(R.string.aiv_journal_erreurs, erreurs))
        majPagesJournal(total)
    }

    /** Où poser une ligne de cette clé : avant la première ligne plus ancienne, ou -1 (à la fin). */
    private fun positionJournal(liste: LinearLayout, cle: Long): Int {
        for (i in 0 until liste.childCount) {
            val k = liste.getChildAt(i).tag as? Long ?: continue
            if (k < cle) return i
        }
        return -1
    }

    /**
     * Toutes les 5 s, sur la première page : seulement les lignes arrivées depuis les curseurs (AIV et ADS).
     * Chacune est posée à sa place dans l'ordre du temps ; une ligne plus vieille que toute la page (arrivée
     * en retard) appartient aux pages suivantes et n'est pas posée.
     */
    private fun ajouterNouveaux() {
        val curseur = curseurJournal
        val curseurA = curseurAds
        val horloge = horlogeJournal ?: return
        if (curseur < 0) return
        val generation = generationJournal
        val choisies = sourcesChoisies()
        lecteurJournal.execute {
            val aiv = if ("aiv" in choisies) sur { app.fileLocale.nouvelles(curseur, PAR_PAGE) } else null
            val sourcesAds = choisies - "aiv"
            val ads = if (sourcesAds.isEmpty()) emptyList()
                else sur { app.importAds.stockage.recentes(sourcesAds, PAR_PAGE) }.orEmpty().filter { it.seq > curseurA }
            if ((aiv == null || aiv.curseur == curseur) && ads.isEmpty()) return@execute
            val tous: List<Any> = aiv?.lignes.orEmpty() + ads
            val nouvelles = tous.map { horloge.cle(it) to it }.sortedByDescending { it.first }
            runOnUiThread {
                if (generation != generationJournal || ecran != Ecran.JOURNAL || page != 0 ||
                    curseurJournal != curseur || curseurAds != curseurA) return@runOnUiThread
                curseurJournal = aiv?.curseur ?: curseur
                curseurAds = maxOf(curseurA, ads.maxOfOrNull { it.seq } ?: curseurA)
                if (aiv != null) totalAivJournal = aiv.total
                totalAdsJournal = minOf(totalAdsJournal + ads.size, LIGNES_ADS_MAX)
                val liste = zone.findViewById<LinearLayout>(R.id.journal_liste)
                val forme = FormeJournal()
                var erreurs = 0
                for ((cle, x) in nouvelles) {
                    val position = positionJournal(liste, cle)
                    if (position < 0 && liste.childCount >= PAR_PAGE * 2) continue
                    if (!ajouterLigneJournal(liste, x, forme, horloge, position)) erreurs += 1
                }
                // Une ligne et son trait de séparation par événement : la page garde ses 100 événements.
                while (liste.childCount > PAR_PAGE * 2) liste.removeViewAt(liste.childCount - 1)
                if (erreurs > 0) message(getString(R.string.aiv_journal_erreurs, erreurs))
                majPagesJournal(totalAivJournal + totalAdsJournal)
            }
        }
    }

    private fun majPagesJournal(total: Int) {
        val pages = maxOf(1, (total + PAR_PAGE - 1) / PAR_PAGE)
        zone.findViewById<View>(R.id.journal_vide).visibility = if (total == 0) View.VISIBLE else View.GONE
        zone.findViewById<View>(R.id.journal_tableau).visibility = if (total == 0) View.GONE else View.VISIBLE
        zone.findViewById<TextView>(R.id.journal_page).text = getString(R.string.aiv_journal_page, page + 1, pages)
        zone.findViewById<Button>(R.id.journal_precedent).apply {
            isEnabled = page > 0; alpha = if (isEnabled) 1f else 0.45f
            setOnClickListener { page--; remplirJournal() }
        }
        zone.findViewById<Button>(R.id.journal_suivant).apply {
            isEnabled = page < pages - 1; alpha = if (isEnabled) 1f else 0.45f
            setOnClickListener { page++; remplirJournal() }
        }
    }

    /**
     * Construit la ligne d'un événement (AIV ou ADS) et son trait de séparation, puis les pose à `position`
     * dans la liste (-1 = à la fin). La ligne porte sa clé de temps, pour placer les suivantes. Rend faux si
     * la ligne n'a pas pu être construite : une ligne qui ne s'affiche pas ne doit pas vider tout le
     * Journal, elle est seulement comptée.
     */
    private fun ajouterLigneJournal(liste: LinearLayout, x: Any, forme: FormeJournal, horloge: HorlogeJournal, position: Int): Boolean {
        val d = forme.d
        val ligne = try {
            if (x is com.jaivu.aiv.coeur.LigneAds) ligneAds(x, forme.format, horloge.debut, forme.ti) else {
            val lt = x as com.jaivu.aiv.journal.LigneTampon
            val ev = lt.evenement
            val p = ev.paquet
            val detail = buildList {
                add(ev.gravite)
                for ((k, v) in ev.donnees) if (k !in COLONNES_RESEAU) add("$k=${donnee(ev, k)}")
                ev.donnees[com.jaivu.aiv.coeur.Donnee.FLUX]?.enObjet()?.let { f ->
                    f["protocol"]?.enTexte()?.let { add(it) }
                    f["tls_name_source"]?.enTexte()?.takeIf { it == "QUIC" }?.let { add("QUIC") }
                    f["tracker_matches"]?.enListe()?.mapNotNull { t ->
                        val o = t.enObjet() ?: return@mapNotNull null
                        val id = o["tracker_id"]?.enEntier()?.toInt() ?: return@mapNotNull null
                        val nom = app.catalogueTraqueurs?.nom(id) ?: "#$id"
                        if (o["status"]?.enTexte() == "SIGNATURE_MATCH") "⚑ $nom" else "⚐ $nom ?"
                    }?.takeIf { it.isNotEmpty() }?.let { add(it.joinToString(", ")) }
                    f["result"]?.enTexte()?.let { add(it) }
                    f["attribution_status"]?.enTexte()?.let { add(it) }
                    f["transport"]?.enTexte()?.let { add(it) }
                }
                // Accès AppOps relevé par ADS : opération, accès ou refus, état de l'app, durée.
                ev.donnees[com.jaivu.aiv.coeur.Donnee.APPOPS]?.enObjet()?.let { o ->
                    o["op"]?.enTexte()?.let { add(it) }
                    o["type"]?.enTexte()?.let { add(it) }
                    o["etat_app"]?.enTexte()?.let { add(it) }
                    o["duree_ms"]?.enEntier()?.let { add("$it ms") }
                }
                add(if (lt.envoye) forme.envoye else forme.attente)
            }.joinToString(" · ")
            val valeurs = listOf(
                donnee(ev, "niveau"),
                forme.format.format(Date(ev.utcMillis)),
                p?.let { if (forme.ti) it else nomsApps.getOrPut(it) { nomApp(it) } } ?: getString(R.string.aiv_systeme),
                donnee(ev, "uid").takeIf { it != TIRET } ?: p?.let { uidsApps.getOrPut(it) { uidDe(it) } } ?: TIRET,
                if (forme.ti) ev.evenement else ev.evenement.replace('_', ' '),
                ev.categorie,
                destination(ev),
                donnee(ev, "direction"),
                donnee(ev, "tx_bytes"),
                donnee(ev, "rx_bytes"),
                donnee(ev, "native_flow_id"),
                detail
            )
            val l = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                minimumHeight = (44 * d).toInt()
                val v = (6 * d).toInt()
                setPadding(0, v, 0, v)
            }
            valeurs.forEachIndexed { n, valeur -> l.addView(cellule(valeur, largeurColonne(n), false)) }
            l.addView(cellule(getString(R.string.aiv_journal_ouvrir), largeurColonne(colonnesJournal.lastIndex), false).apply {
                setTextColor(getColor(D.color.jv_action_texte))
            })
            l.setOnClickListener { ouvrirEvenement(ev, lt.envoye) }
            l
            }
        } catch (e: Exception) {
            android.util.Log.i("AIV_ETAT", "journal_ligne_erreur=" + e.javaClass.simpleName)
            return false
        }
        val trait = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
            setBackgroundColor(getColor(D.color.jv_bordure))
        }
        ligne.tag = horloge.cle(x)
        if (position >= 0) { liste.addView(trait, position); liste.addView(ligne, position) }
        else { liste.addView(ligne); liste.addView(trait) }
        return true
    }

    /** « Ouvrir » : le JSON de l'événement, puis un accès aux Réglages Android de l'appli. */
    private fun ouvrirEvenement(ev: com.jaivu.aiv.coeur.EvenementJournal, envoye: Boolean) {
        val json = sur { com.jaivu.aiv.coeur.CodecJournal.encoder(ev) } ?: getString(R.string.aiv_val_indisponible)
        val texte = TextView(this).apply {
            text = json + "\n\n" + getString(if (envoye) R.string.aiv_journal_envoye else R.string.aiv_journal_attente)
            setTextIsSelectable(true)
            typeface = android.graphics.Typeface.MONOSPACE
            textSize = 12f
            val p = (16 * resources.displayMetrics.density).toInt()
            setPadding(p, p, p, p)
        }
        val b = android.app.AlertDialog.Builder(this)
            .setTitle(getString(R.string.aiv_journal_evenement, ev.seq))
            .setView(android.widget.ScrollView(this).apply { addView(texte) })
            .setNegativeButton(R.string.fen_fermer, null)
        ev.paquet?.let { p ->
            b.setPositiveButton(R.string.aiv_reglages_android) { _, _ ->
                try {
                    startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", p, null)))
                } catch (_: Exception) { }
            }
        }
        b.show()
    }

    /** Destination : nom TLS, sinon question DNS, sinon adresse IP ; toujours avec le port. */
    private fun destination(ev: com.jaivu.aiv.coeur.EvenementJournal): String {
        val f = ev.donnees[com.jaivu.aiv.coeur.Donnee.FLUX]?.enObjet() ?: return TIRET
        val hote = f["tls_sni"]?.enTexte() ?: f["dns_question"]?.enTexte() ?: f["remote_ip"]?.enTexte() ?: return TIRET
        val port = f["port"]?.enEntier()
        return if (port != null) "$hote:$port" else hote
    }

    private fun uidDe(paquet: String): String = try {
        packageManager.getApplicationInfo(paquet, 0).uid.toString()
    } catch (_: Exception) { TIRET }

    private fun nomApp(paquet: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(paquet, 0)).toString()
    } catch (_: Exception) { paquet }

    // ---- Anomalies : le moteur de corrélation ---------------------------------------------------

    private fun remplirAnomalies() {
        zone.findViewById<TextView>(R.id.anomalies_titre).setText(R.string.aiv_anomalies_titre)
        val e = sur { app.etatCorrelation() }
        valeur(R.id.valeur_point, e?.pointControle?.toString() ?: getString(R.string.aiv_val_indisponible))
        valeur(R.id.valeur_correles, (e?.compteParActeur?.size ?: 0).toString())
        valeur(R.id.valeur_inconnus, (e?.inconnus ?: 0).toString())
        valeur(R.id.valeur_seuil, getString(R.string.aiv_val_seuils, app.config.anomalieVolumeMib,
            (app.config.anomalieFenetreMs / 1000L).toInt(), app.config.anomalieEchecsSeuil))
        val alertes = zone.findViewById<LinearLayout>(R.id.liste_alertes)
        alertes.removeAllViews()
        val liste = e?.alertes.orEmpty().asReversed()
        // Vues : la pastille enlève son point orange.
        liste.maxOfOrNull { it.seqDeclencheur }?.let { plusRecente ->
            val prefs = com.jaivu.aiv.pastille.ServicePastille.prefsPastille(this)
            val cle = com.jaivu.aiv.pastille.ServicePastille.CLE_ALERTE_VUE
            if (plusRecente > prefs.getLong(cle, 0L)) prefs.edit().putLong(cle, plusRecente).apply()
        }
        zone.findViewById<View>(R.id.liste_alertes_vide).visibility = if (liste.isEmpty()) View.VISIBLE else View.GONE
        for (a in liste.take(50)) alertes.addView(ligneTexte(getString(R.string.aiv_alerte_ligne, nomApp(a.acteur),
            when (a.raison) {
                com.jaivu.aiv.coeur.RAISON_SEUIL_FLUX -> getString(R.string.aiv_regle_seuil)
                com.jaivu.aiv.coeur.RAISON_ACCES_SENSIBLE_RESEAU -> getString(R.string.aiv_regle_acces_sensible)
                com.jaivu.aiv.coeur.RAISON_VOLUME_ENVOYE -> getString(R.string.aiv_regle_volume)
                com.jaivu.aiv.coeur.RAISON_ECHECS_RESEAU -> getString(R.string.aiv_regle_echecs)
                else -> a.raison
            }, a.numero)).apply { tag = a })
        val acteurs = zone.findViewById<LinearLayout>(R.id.liste_acteurs)
        acteurs.removeAllViews()
        for ((p, n) in e?.compteParActeur.orEmpty().entries.sortedByDescending { it.value }.take(10)) {
            acteurs.addView(ligneTexte(getString(R.string.aiv_acteur_ligne, nomApp(p), n)))
        }
        // Groupes d'anomalies, détail, remise à zéro (voir [EcranAnomalies]).
        try {
            val n = numeroAOuvrir
            numeroAOuvrir = null
            EcranAnomalies(this, app, ::nomApp).remplir(zone, liste, e?.groupes.orEmpty(), {
                message(R.string.fen_zero_fait)
            }, n)
        } catch (x: Exception) {
            android.util.Log.i("AIV_ETAT", "anomalies_erreur=" + x.javaClass.simpleName)
        }
    }

    private fun ligneTexte(texte: String) = TextView(this).apply {
        text = texte
        setTextColor(getColor(D.color.jv_texte))
        textSize = 14f
        val p = (8 * resources.displayMetrics.density).toInt()
        setPadding(0, p, 0, p)
    }

    // ---- Réglages (Reglages-AIV) -------------------------------------------------------------------

    private fun brancherReglages() {
        zone.findViewById<TextView>(R.id.reglages_titre).setText(R.string.aiv_reglages_titre)
        com.jaivu.design.commun.Apparence.brancher(zone.findViewById(D.id.jv_apparence_bloc))
        groupe(listOf(R.id.vue_utilisateur, R.id.vue_ti), ReglagesAiv.Vue.values().toList(), reglages.vue) {
            reglages.vue = it; afficher(Ecran.REGLAGES)
        }
        groupe(listOf(R.id.taille_petit, R.id.taille_normal, R.id.taille_grand), ReglagesAiv.Taille.values().toList(), reglages.taille) {
            reglages.taille = it; recreate()
        }
        couleurs()
        valeur(R.id.reg_app, getString(R.string.nom_application))
        valeur(R.id.reg_version, try {
            val i = packageManager.getPackageInfo(packageName, 0)
            "${i.versionName} (${androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(i)})"
        } catch (_: Exception) { "?" })
        brancherCaptures()
        // AV10 : la sauvegarde et la phrase de secours.
        zone.findViewById<TextView>(R.id.sauvegarde_resume).setText(
            if (com.jaivu.aiv.sauvegarde.SauvegardeGoogle.actif(this)) R.string.aiv_sauv_resume_actif else R.string.aiv_sauv_resume_inactif)
        zone.findViewById<android.widget.Button>(R.id.sauvegarde_ouvrir).setOnClickListener {
            startActivity(android.content.Intent(this, EcranSauvegarde::class.java))
        }
        val ti = reglages.vue == ReglagesAiv.Vue.TI
        zone.findViewById<View>(R.id.carte_technique).visibility = if (ti) View.VISIBLE else View.GONE
        valeur(R.id.reg_installation, app.identiteRelais.identifiant() ?: getString(R.string.aiv_val_indisponible))
        valeur(R.id.reg_format, ContratPorte.FORMAT_VERSION + " · " + ContratPorte.ENVELOPPE_AUCUNE)
        valeur(R.id.reg_grace, dureeGrace())
        val resultat = zone.findViewById<TextView>(R.id.resultat_mesure_signature)
        val bouton = zone.findViewById<android.widget.Button>(R.id.bouton_mesure_signature)
        bouton.setOnClickListener {
            bouton.isEnabled = false
            resultat.setText(R.string.aiv_mesure_en_cours)
            val essais = app.config.mesureSignatureEssais
            Thread {
                val lignes = com.jaivu.aiv.crypto.MesureSignature.mesurer(essais).joinToString("\n") { it.ligne() }
                runOnUiThread { resultat.text = lignes; bouton.isEnabled = true }
            }.start()
        }
    }

    /** c) du n° 8833 : l'accord pour les captures (désactivé par défaut) ; le retirer efface toutes les captures. */
    private fun brancherCaptures() {
        val etat = zone.findViewById<TextView>(R.id.captures_etat)
        val bouton = zone.findViewById<android.widget.Button>(R.id.captures_bouton)
        fun maj() {
            val oui = com.jaivu.aiv.capture.CapturesAnomalie.accord(this)
            etat.setText(if (oui) R.string.aiv_captures_etat_oui else R.string.aiv_captures_etat_non)
            bouton.setText(if (oui) R.string.aiv_captures_retirer else R.string.aiv_captures_donner)
        }
        maj()
        bouton.setOnClickListener {
            val oui = com.jaivu.aiv.capture.CapturesAnomalie.accord(this)
            android.app.AlertDialog.Builder(this)
                .setTitle(if (oui) R.string.aiv_captures_retirer_titre else R.string.aiv_captures_donner_titre)
                .setMessage(if (oui) R.string.aiv_captures_retirer_texte else R.string.aiv_captures_donner_texte)
                .setPositiveButton(if (oui) R.string.aiv_captures_retirer else R.string.aiv_captures_jaccepte) { _, _ ->
                    try { com.jaivu.aiv.capture.CapturesAnomalie.donnerAccord(this, !oui) } catch (_: Exception) { }
                    maj()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun <E> groupe(ids: List<Int>, valeurs: List<E>, actuel: E, quandChoisi: (E) -> Unit) {
        val segments = ids.map { zone.findViewById<TextView>(it) }
        fun marquer(choisi: Int) = segments.forEachIndexed { i, s ->
            val oui = i == choisi
            if (oui) s.setBackgroundResource(D.drawable.jv_segment_choisi) else s.background = null
            s.setTextColor(getColor(if (oui) D.color.jv_fond else D.color.jv_texte_secondaire))
            s.isSelected = oui
        }
        marquer(valeurs.indexOf(actuel))
        segments.forEachIndexed { i, s ->
            s.setOnClickListener {
                if (s.isSelected) return@setOnClickListener
                marquer(i)
                quandChoisi(valeurs[i])
            }
        }
    }

    private fun couleurs() {
        val ronds = listOf(
            Triple(R.id.couleur_orange, ReglagesAiv.Couleur.ORANGE, D.color.jv_action),
            Triple(R.id.couleur_lavande, ReglagesAiv.Couleur.LAVANDE, D.color.jv_action_lavande),
            Triple(R.id.couleur_neutre, ReglagesAiv.Couleur.NEUTRE, D.color.jv_texte)
        )
        for ((id, c, teinte) in ronds) {
            val b = zone.findViewById<ImageButton>(id)
            b.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(getColor(teinte)) }
            if (c == reglages.couleur) {
                b.setImageResource(D.drawable.jv_ic_coche)
                b.imageTintList = ColorStateList.valueOf(getColor(D.color.jv_fond))
            } else b.setImageDrawable(null)
            b.setOnClickListener {
                if (reglages.couleur == c) return@setOnClickListener
                reglages.couleur = c
                recreate()
            }
        }
    }

    private companion object {
        const val CLE_ECRAN = "ecran"
        const val CLE_PAGE = "page"
        const val PAR_PAGE = 100
        private const val TIRET = "—"
        private const val PREFS_COLONNES = "journal_colonnes"
        private const val CLE_SOURCES = "sources_journal"
        /** Au plus tant de lignes d'ADS dans le Journal (les plus récentes des sources choisies). */
        private const val LIGNES_ADS_MAX = 5000
        private const val LARGEUR_MIN_DP = 36
        private const val LARGEUR_MAX_DP = 600
        private const val BORD_POIGNEE_DP = 28
        /** Données affichées dans leur propre colonne (pas répétées dans « Détail »). */
        private val COLONNES_RESEAU = setOf("niveau", com.jaivu.aiv.coeur.Donnee.FLUX, com.jaivu.aiv.coeur.Donnee.APPOPS)
        const val PERIODE_MS = 3_000L
        /** Le Journal ajoute ses nouvelles lignes toutes les 5 s. */
        const val JOURNAL_PERIODE_MS = 5_000L
    }
}


/**
 * Libellés lisibles des codes d'erreur de configuration. Séparé de l'écran pour que la
 * correspondance soit vérifiable sans Android.
 */
object LibellesConfig {

    /** Libellé lisible d'une erreur de configuration. */
    fun de(erreur: ErreurConfig): String = when (erreur) {
        ErreurConfig.TEXTE_VIDE -> "fichier absent ou vide"
        ErreurConfig.JSON_INVALIDE -> "JSON invalide"
        ErreurConfig.SCHEMA_ABSENT -> "schéma absent"
        ErreurConfig.SCHEMA_INCONNU -> "schéma inconnu"
        ErreurConfig.CHAMP_ABSENT -> "champ obligatoire absent"
        ErreurConfig.CHAMP_MAUVAIS_TYPE -> "champ du mauvais type"
        ErreurConfig.FORME_INVALIDE -> "forme invalide"
        ErreurConfig.NOMBRE_HORS_BORNES -> "nombre hors bornes"
        ErreurConfig.HOTE_NON_AUTORISE -> "hôte non autorisé"
        ErreurConfig.LISTE_VIDE -> "liste vide"
        ErreurConfig.LISTE_DOUBLON -> "doublon dans une liste"
        ErreurConfig.LISTE_IDENTITE_DOUTEUSE -> "identité douteuse dans une liste"
        ErreurConfig.VERSION_INCONNUE -> "version de schéma inconnue"
        ErreurConfig.TRIO_SANS_AIV -> "AIV absent du trio"
        ErreurConfig.RESEAU_INCOHERENT -> "réseau du tunnel incohérent"
    }

    /** Toutes les erreurs connues (catalogue fermé). */
    fun toutes(): List<ErreurConfig> = ErreurConfig.entries.toList()
}

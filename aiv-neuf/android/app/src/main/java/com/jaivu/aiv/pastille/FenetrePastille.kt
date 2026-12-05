package com.jaivu.aiv.pastille

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.jaivu.aiv.AivApplication
import com.jaivu.aiv.R
import com.jaivu.aiv.coeur.AlerteCorrelation
import com.jaivu.aiv.coeur.TrioContrat
import com.jaivu.aiv.ui.EcranPrincipal
import com.jaivu.aiv.ui.EtatPublie
import com.jaivu.design.R as D

/**
 * Fenêtre de la pastille (demande d'Erick, 22 nov. 2026), même design que les écrans d'AIV :
 *  - appui sur « ● AIV » (vert ou gris) : l'état en mots simples, détails à déplier ;
 *  - appui sur « ● #N » (orange) : la même fenêtre explique l'anomalie en mots simples ;
 *  - « Remettre la pastille à zéro » : les alertes sont marquées vues, la pastille redevient « AIV » ;
 *  - « Tester l'encadrement · sans anomalie » : la pastille encadre un élément de l'écran en
 *    dessous, pour vérifier que le canal d'encadrement fonctionne. Rien n'est écrit comme anomalie.
 */
class FenetrePastille : AppCompatActivity() {

    private lateinit var app: AivApplication
    /** Ouverte depuis le point orange (ou le compte ⚠) : les détails sont ceux de l'anomalie ; sinon ceux de l'état d'AIV. */
    private var modeAnomalie = false
    /** Numéro de l'anomalie montrée (mode anomalie) : « Ouvrir AIV » ouvre son détail (PA01). */
    private var numeroCible: Long? = null
    /** Hors du mode anomalie : l'app de la famille qui colore le point (la pire), que « Ouvrir » lance (demande d'Erick n° 8534). */
    private var paquetCible: String? = null

    // Taille du texte commune JAIVU (le mode sombre/clair suit déjà le cadre commun).
    override fun attachBaseContext(base: android.content.Context) { super.attachBaseContext(com.jaivu.design.commun.Apparence.contexte(base)) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.fenetre_pastille)
        app = applicationContext as AivApplication
        // Fenêtre bord à bord : la carte reste entre la barre d'état et la barre de navigation.
        val fondVue = findViewById<View>(R.id.fenetre_fond)
        val p0 = fondVue.paddingTop
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(fondVue) { v, ins ->
            val b = ins.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout())
            v.setPadding(p0 + b.left, p0 + b.top, p0 + b.right, p0 + b.bottom); ins
        }
        findViewById<View>(R.id.fenetre_fond).setOnClickListener { finish() }
        findViewById<Button>(R.id.fen_fermer).setOnClickListener { finish() }
        findViewById<Button>(R.id.fen_details_bouton).setOnClickListener {
            val d = findViewById<View>(R.id.fen_details)
            d.visibility = if (d.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        findViewById<Button>(R.id.fen_ouvrir).setOnClickListener {
            // n° 8534 : « Ouvrir » va vers l'app qui pose problème (revérifiée au toucher : même signature, lançable).
            paquetCible?.let { p -> lancement(p)?.let { startActivity(it); finish(); return@setOnClickListener } }
            val i = Intent(this, EcranPrincipal::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            // PA01 : depuis une anomalie, AIV s'ouvre sur la page Anomalies, au détail de CETTE anomalie.
            numeroCible?.let { n ->
                i.putExtra(ServicePastille.EXTRA_ECRAN, ServicePastille.ECRAN_ANOMALIES).putExtra(ServicePastille.EXTRA_NUMERO, n)
            }
            startActivity(i)
            finish()
        }
        findViewById<Button>(R.id.fen_zero).setOnClickListener { remettreAZero() }
        findViewById<Button>(R.id.fen_test).setOnClickListener { testerEncadrement() }
        remplir(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        remplir(intent)
    }

    private fun remplir(i: Intent?) {
        val vpn = EtatPublie.vpnEtabli(this)
        val collecte = EtatPublie.collecteActive(this)
        val etat = runCatching { app.etatCorrelation() }.getOrNull()
        val alertes = etat?.alertes.orEmpty()
        val vue = ServicePastille.prefsPastille(this).getLong(ServicePastille.CLE_ALERTE_VUE, 0L)
        val zero = ServicePastille.prefsPastille(this).getLong(ServicePastille.CLE_ALERTE_ZERO, 0L)
        val nonVues = alertes.filter { it.seqDeclencheur > vue }
        val depuisZero = alertes.filter { it.seqDeclencheur > zero }

        // Demande d'Erick (2 déc.) : la fenêtre dit D'OÙ vient la couleur du point (apps de la famille, relevé d'ADS).
        val horsVert = horsVert()
        val phrase = when {
            vpn && collecte && horsVert.isNotEmpty() -> getString(R.string.fen_resume_famille, NOMS[horsVert[0].role] ?: horsVert[0].role,
                horsVert[0].texte(langue())) + if (horsVert.size > 1) "\n" + getString(R.string.fen_resume_famille_autres, horsVert.size - 1) else ""
            else -> getString(when {
                vpn && collecte -> R.string.fen_resume_ok
                !vpn && !collecte -> R.string.fen_resume_arret
                !vpn -> R.string.fen_resume_vpn
                else -> R.string.fen_resume_collecte
            })
        }
        findViewById<TextView>(R.id.fen_resume).apply {
            text = getString(R.string.fen_resume_alertes, phrase, nonVues.size)
            setCompoundDrawablesRelativeWithIntrinsicBounds(
                if (vpn && collecte && horsVert.isEmpty()) D.drawable.jv_etat_ok else D.drawable.jv_etat_pas_mesure, 0, 0, 0)
        }

        // Bloc anomalie : ouvert depuis le point orange (ou le compte ⚠) de la pastille.
        val bloc = findViewById<View>(R.id.fen_bloc_anomalie)
        if (i != null) modeAnomalie = i.getStringExtra(EXTRA_MODE) == MODE_ANOMALIE
        numeroCible = null
        if (modeAnomalie) {
            bloc.visibility = View.VISIBLE
            val cible = nonVues.maxByOrNull { it.seqDeclencheur } ?: depuisZero.maxByOrNull { it.seqDeclencheur }
            numeroCible = cible?.numero?.takeIf { it > 0L }
            if (cible == null) {
                findViewById<TextView>(R.id.fen_anomalie_titre).text = getString(R.string.fen_titre)
                findViewById<TextView>(R.id.fen_anomalie_texte).setText(R.string.fen_anomalie_aucune)
            } else {
                findViewById<TextView>(R.id.fen_anomalie_titre).text = getString(R.string.fen_anomalie_titre, cible.numero)
                var texte = expliquer(cible, etat?.groupes.orEmpty())
                if (nonVues.size > 1) texte += "\n\n" + getString(R.string.fen_anomalie_autres, nonVues.size - 1)
                findViewById<TextView>(R.id.fen_anomalie_texte).text = texte
            }
        } else {
            bloc.visibility = View.GONE
        }
        // n° 8534 : hors anomalie, « Ouvrir » vise la pire app hors du vert ; si c'est AIV (ou rien), AIV comme avant.
        val pire = if (modeAnomalie) null else horsVert.firstOrNull()?.takeIf { it.paquet != packageName && lancement(it.paquet) != null }
        paquetCible = pire?.paquet
        findViewById<Button>(R.id.fen_ouvrir).text =
            if (pire != null) getString(R.string.fen_ouvrir_app, NOMS[pire.role] ?: pire.role) else getString(R.string.fen_ouvrir)
        if (modeAnomalie) detailsAnomalies(depuisZero.ifEmpty { alertes }, vue)
        else remplirDetails(vpn, collecte, etat?.pointControle ?: -1L, nonVues.size, alertes.size)
    }

    /**
     * L'anomalie en mots simples. PA01 : si son groupe est connu, ses FAITS (PA03), comme dans la page Anomalies ;
     * sinon (alerte d'avant 1.7.0), la phrase de la règle. Une raison inconnue est dite telle quelle, jamais cachée.
     */
    private fun expliquer(a: AlerteCorrelation, groupes: List<com.jaivu.aiv.coeur.GroupeAnomalie>): String {
        val g = com.jaivu.aiv.ui.PhrasesAnomalie.groupeDe(a.acteur, a.raison, a.seqDeclencheur, groupes)
            ?: return expliquerRegle(a)
        return runCatching { com.jaivu.aiv.ui.PhrasesAnomalie(this, ::nomApp).texte(com.jaivu.aiv.coeur.FaitsAnomalie.de(g, groupes)) }
            .getOrElse { expliquerRegle(a) }
    }

    private fun expliquerRegle(a: AlerteCorrelation): String = when (a.raison) {
        com.jaivu.aiv.coeur.RAISON_SEUIL_FLUX -> getString(R.string.fen_raison_seuil, nomApp(a.acteur), app.config.correlationSeuilAlerte)
        com.jaivu.aiv.coeur.RAISON_ACCES_SENSIBLE_RESEAU -> getString(R.string.fen_raison_acces_sensible, nomApp(a.acteur), app.config.appopsRapprocheMs / 1000.0)
        com.jaivu.aiv.coeur.RAISON_VOLUME_ENVOYE -> getString(R.string.fen_raison_volume, nomApp(a.acteur), app.config.anomalieVolumeMib, (app.config.anomalieFenetreMs / 1000L).toInt())
        com.jaivu.aiv.coeur.RAISON_ECHECS_RESEAU -> getString(R.string.fen_raison_echecs, nomApp(a.acteur), app.config.anomalieEchecsSeuil, (app.config.anomalieFenetreMs / 1000L).toInt())
        else -> getString(R.string.fen_raison_inconnue, nomApp(a.acteur), a.raison)
    }

    private fun remplirDetails(vpn: Boolean, collecte: Boolean, point: Long, nonVues: Int, total: Int) {
        val d = findViewById<LinearLayout>(R.id.fen_details)
        d.removeAllViews()
        val boot = runCatching { app.horloge.instant().bootId }.getOrNull()
        val ads = when {
            EtatPublie.adsVuCeDemarrage(this, boot) -> R.string.fen_val_ads_ok
            installe(TrioContrat.ADS_PAQUET) -> R.string.fen_val_ads_pas_vu
            else -> R.string.fen_val_ads_absent
        }
        val lignes = listOf(
            R.string.fen_lbl_collecte to getString(if (collecte) R.string.fen_val_actif else R.string.fen_val_arrete),
            R.string.fen_lbl_vpn to getString(if (vpn) R.string.fen_val_vpn_ok else R.string.fen_val_vpn_non),
            R.string.fen_lbl_reseau to getString(if (vpn) R.string.fen_val_oui else R.string.fen_val_non),
            R.string.fen_lbl_ads to getString(ads),
            R.string.fen_lbl_moteur to if (point >= 0) getString(R.string.fen_val_moteur, point) else getString(R.string.fen_val_moteur_neuf),
            R.string.fen_lbl_non_vues to nonVues.toString(),
            R.string.fen_lbl_alertes to total.toString(),
            R.string.fen_lbl_envois to EtatPublie.envoiConfirmesTotal(this).toString(),
            R.string.fen_lbl_pastille to getString(if (ServicePastille.active()) R.string.fen_val_actif else R.string.fen_val_arrete),
            R.string.fen_lbl_heure to java.text.DateFormat.getTimeInstance(java.text.DateFormat.MEDIUM).format(java.util.Date())
        )
        // Les apps hors du vert d'abord : app + couleur, puis la phrase d'ADS en entier.
        for (a in horsVert()) {
            d.addView(ligne(NOMS[a.role] ?: a.role, getString(when (a.couleur) {
                "rouge" -> R.string.fen_couleur_rouge; "orange" -> R.string.fen_couleur_orange
                "jaune" -> R.string.fen_couleur_jaune; else -> R.string.fen_couleur_pas_mesure
            })))
            d.addView(TextView(this).apply {
                setTextAppearance(D.style.jv_libelle); text = a.texte(langue())
                setPadding(0, 0, 0, (12 * resources.displayMetrics.density).toInt())
            })
        }
        for ((lib, val_) in lignes) d.addView(ligne(getString(lib), val_))
    }

    /** Apps de la famille hors du vert (relevé d'ADS encore valide), la pire d'abord. */
    private fun horsVert(): List<com.jaivu.aiv.coeur.ContratEtatsFamille.EtatApp> = runCatching {
        app.famille.etats()?.apps.orEmpty().filter { it.couleur != "vert" }
            .sortedByDescending { com.jaivu.aiv.coeur.ContratEtatsFamille.rang(it.couleur) }
    }.getOrDefault(emptyList())

    private fun langue(): String = if (resources.configuration.locales[0].language == "en") "en" else "fr"

    /** Détails de l'anomalie : chaque alerte (la plus récente d'abord), son app, son numéro, vue ou non, et l'explication. */
    private fun detailsAnomalies(liste: List<AlerteCorrelation>, vue: Long) {
        val d = findViewById<LinearLayout>(R.id.fen_details)
        d.removeAllViews()
        if (liste.isEmpty()) {
            d.addView(TextView(this).apply { setTextAppearance(D.style.jv_texte_carte); setText(R.string.fen_anomalie_aucune) })
            return
        }
        // PA01 : les groupes, lus une fois, pour dire les faits de chaque anomalie.
        val groupes = runCatching { app.etatCorrelation().groupes }.getOrDefault(emptyList())
        for (a in liste.sortedByDescending { it.seqDeclencheur }.take(DETAILS_MAX)) {
            d.addView(ligne(getString(R.string.fen_lbl_anomalie, a.numero),
                getString(if (a.seqDeclencheur > vue) R.string.fen_val_non_vue else R.string.fen_val_vue)))
            d.addView(ligne(getString(R.string.fen_lbl_app), nomApp(a.acteur)))
            d.addView(ligne(getString(R.string.fen_lbl_paquet), a.acteur))
            d.addView(ligne(getString(R.string.fen_lbl_regle), a.raison))
            d.addView(TextView(this).apply {
                setTextAppearance(D.style.jv_libelle); text = expliquer(a, groupes)
                setPadding(0, 0, 0, (12 * resources.displayMetrics.density).toInt())
            })
        }
        if (liste.size > DETAILS_MAX) d.addView(TextView(this).apply {
            setTextAppearance(D.style.jv_libelle); text = getString(R.string.fen_anomalie_autres_liste, liste.size - DETAILS_MAX)
        })
    }

    private fun ligne(libelle: String, valeur: String): View {
        val l = layoutInflater.inflate(R.layout.fenetre_ligne, null, false)
        l.findViewById<TextView>(R.id.ligne_libelle).text = libelle
        l.findViewById<TextView>(R.id.ligne_valeur).text = valeur
        return l
    }

    private fun remettreAZero() {
        val plusRecente = runCatching { app.etatCorrelation().alertes.maxOfOrNull { it.seqDeclencheur } }.getOrNull()
        if (plusRecente != null) {
            // Vues ET retirées du compte : la pastille redevient courte (« ● AIV ») jusqu'à la prochaine anomalie.
            ServicePastille.prefsPastille(this).edit()
                .putLong(ServicePastille.CLE_ALERTE_VUE, plusRecente)
                .putLong(ServicePastille.CLE_ALERTE_ZERO, plusRecente).commit()
        }
        ServicePastille.rafraichirMaintenant()
        message(getString(R.string.fen_zero_fait))
        remplir(null)
    }

    private fun testerEncadrement() {
        if (!ServicePastille.active()) { message(getString(R.string.fen_test_impossible)); return }
        // On ferme d'abord : l'encadrement se pose sur l'écran de l'app en dessous.
        ServicePastille.testerEncadrement()
        finish()
    }

    private fun message(t: String) {
        findViewById<TextView>(R.id.fen_message).apply { text = t; visibility = View.VISIBLE }
    }

    private fun nomApp(paquet: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(paquet, 0)).toString()
    } catch (_: Exception) { paquet }

    /**
     * Intention de lancement d'une app de la FAMILLE seulement : le paquet vient du relevé d'ADS, il doit être signé
     * par la même clé qu'AIV (sinon rien : jamais d'ouverture d'une app étrangère depuis la pastille).
     */
    private fun lancement(paquet: String): Intent? = try {
        if (packageManager.checkSignatures(packageName, paquet) != android.content.pm.PackageManager.SIGNATURE_MATCH) null
        else packageManager.getLaunchIntentForPackage(paquet)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    } catch (_: Exception) { null }

    private fun installe(paquet: String): Boolean = try {
        packageManager.getPackageInfo(paquet, 0); true
    } catch (_: Exception) { false }

    companion object {
        /** Noms des apps de la famille (noms de produits, les mêmes dans les deux langues). */
        private val NOMS = mapOf("ads" to "ADS", "aiv" to "AIV", "jarvis" to "Jarvis", "nav" to "JaiView", "terminal" to "Terminal")
        const val EXTRA_MODE = "com.jaivu.aiv.extra.MODE_FENETRE"
        const val MODE_ETAT = "ETAT"
        const val MODE_ANOMALIE = "ANOMALIE"
        private const val DETAILS_MAX = 10
    }
}

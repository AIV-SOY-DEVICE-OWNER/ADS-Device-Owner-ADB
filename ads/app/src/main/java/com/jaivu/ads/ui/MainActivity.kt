package com.jaivu.ads.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.lifecycle.lifecycleScope
import com.jaivu.ads.AdsApplication
import com.jaivu.ads.R
import com.jaivu.ads.etat.EtatsAds
import com.jaivu.ads.config.AdsConfigProvider
import com.jaivu.ads.core.AdsLog
import com.jaivu.ads.core.BootClock
import com.jaivu.ads.core.crypto.AdsConfigSchema
import com.jaivu.ads.guardian.AdsAdminReceiver
import com.jaivu.ads.guardian.Guardian
import com.jaivu.ads.guardian.GuardianService
import com.jaivu.ads.guardian.TrioKeeper
import com.jaivu.ads.guardian.TrioRegistry
import com.jaivu.ads.provision.ProvisioningActivity
import com.jaivu.ads.shell.ShellActivity
import com.jaivu.ads.work.GuardWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Accueil d'ADS — français simple, sobre, RIEN de personnel.
 *
 * 1.7.0 (26 nov. 2026) : sans Device Owner, l'accueil est la page d'ACTIVATION (un bouton
 * « Mise en service ») ; dès qu'ADS est propriétaire, il s'ouvre sur la fenêtre des états
 * (ui/FenetreEtats : une ligne par état, voyant et message en mots). Le voyant du haut est celui
 * d'ADS (la pire couleur de ses états). Le bloc « Les apps protégées », la carte « Rapports »,
 * « Envoyer maintenant » et « Rafraîchir » ne sont plus ici ; « Arrêter le gardien » est dans Réglages.
 * Texte d'origine (avant 1.7.0) :
 *
 * Ce que l'écran montre (et rien de plus) :
 *  - Device Owner : oui / non ;
 *  - configuration : valide (avec l'empreinte 16 hex et le schéma) ou invalide (avec les NOMS
 *    de champs fautifs) — jamais une valeur du fichier ;
 *  - (`boot_id`, `elapsed_ms`) : la référence de temps, lisible telle quelle, et l'heure murale
 *    ENTRE PARENTHÈSES ;
 *  - l'état de l'envoi : combien d'événements attendent, quel a été le dernier accusé exact ;
 *  - l'état du trio, avec une action explicite « vérifier » (jamais une relance automatique
 *    depuis un affichage) ;
 *  - les derniers codes du journal ([AdsLog.recent]), qui ne peuvent contenir que des noms de
 *    codes et des entiers (même discipline que logcat : aucun texte libre ne peut y entrer).
 *
 * Ce que l'écran ne montre JAMAIS : un numéro, un nom, un courriel, un contenu d'écran, un
 * identifiant matériel. Le digest du téléphone lui-même n'est pas affiché : Erick n'en a pas
 * besoin pour décider, et un digest affiché est un digest photographiable.
 *
 * Toutes les actions sont EXPLICITES (règle « pas d'action sans go ») : rien ne se déclenche
 * parce que l'écran s'ouvre. Le travail lourd passe par [GuardWorker] ou par une coroutine, hors
 * du thread d'interface.
 */
class MainActivity : JvActivity() {

    private val app: AdsApplication by lazy { AdsApplication.from(this) }
    private lateinit var tiroir: DrawerLayout
    private lateinit var fenetre: FenetreEtats

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tiroir = findViewById(R.id.tiroir)
        Jv.marges(tiroir, findViewById(R.id.contenu), findViewById(R.id.panneau))
        tiroir.setScrimColor(getColor(com.jaivu.design.R.color.jv_voile))
        tiroir.setDrawerElevation(0f)
        Jv.chasseFixePartout(tiroir)
        fenetre = FenetreEtats(this, findViewById(R.id.bloc_etats))
        installerPanneau()
        findViewById<Button>(R.id.bouton_activer).setOnClickListener {
            startActivity(Intent(this, ProvisioningActivity::class.java))
        }
        rafraichir()
    }

    // L'accueil se tient à jour seul tant qu'il est visible (lecture seule, aucun événement écrit).
    private val tour = object : Runnable {
        override fun run() {
            rafraichir()
            // Le rythme vient de la configuration ; sans configuration, pas de relecture seule.
        }
    }

    override fun onResume() {
        super.onResume()
        // Ouverture de l'écran = un événement : une évaluation hors du fil, puis une lecture. Aucune relecture seule.
        Thread { com.jaivu.ads.etat.EtatsAds.evaluerMaintenant(applicationContext); runOnUiThread { tour.run() } }.start()
        tour.run()
    }

    override fun onPause() {
        window.decorView.removeCallbacks(tour)
        super.onPause()
    }

    // ───────────────────────────────────────────────────────────────── affichage

    private fun rafraichir() {
        val isOwner = AdsAdminReceiver.isDeviceOwner(this)
        val couleur = EtatsAds.couleurApp(this)
        Jv.pastilleApp(findViewById(R.id.voyant_haut), couleur)
        findViewById<View>(R.id.bloc_activation).visibility = if (isOwner) View.GONE else View.VISIBLE
        findViewById<View>(R.id.bloc_etats).visibility = if (isOwner) View.VISIBLE else View.GONE
        if (isOwner) fenetre.remplir(fermer = false)
    }

    // ────────────────────────────────────────────────────────────────── panneau

    /** Panneau latéral (5.9, 7.3) : mêmes actions qu'avant, rangées au même endroit pour les 4 apps. */
    private fun installerPanneau() {
        findViewById<ImageButton>(R.id.bouton_menu).setOnClickListener {
            tiroir.openDrawer(GravityCompat.START)
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (tiroir.isDrawerOpen(GravityCompat.START)) {
                    tiroir.closeDrawer(GravityCompat.START)
                } else if (!com.jaivu.design.commun.RetourApp.retourner(this@MainActivity)) {   // ouverte par une app JAIVU : on y revient
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        })
        val accueil = findViewById<TextView>(R.id.menu_accueil)
        Jv.ligneCourante(accueil)
        accueil.setOnClickListener { fermerPanneau() }
        ligne(R.id.menu_codes) { startActivity(Intent(this, CodesActivity::class.java)) }
        ligne(R.id.menu_mise_en_service) {
            startActivity(Intent(this, ProvisioningActivity::class.java))
        }
        ligne(R.id.menu_batterie) { startActivity(Intent(this, BatterieActivity::class.java)) }
        ligne(R.id.menu_protegees) { startActivity(Intent(this, ProtegeesActivity::class.java)) }
        ligne(R.id.menu_outils) { startActivity(Intent(this, ShellActivity::class.java)) }
        ligne(R.id.menu_reglages) { startActivity(Intent(this, ReglagesActivity::class.java)) }
        ligneApp(R.id.menu_aiv, listOf(TrioRegistry.AIV_PACKAGE))
        ligneApp(R.id.menu_jaivu, listOf(PAQUET_JAIVU, TrioRegistry.JARVIS_PACKAGE))
        ligneApp(R.id.menu_navigateur, listOf(LIEN_NAVIGATEUR))

        // Panneau latéral : aucun voyant (décision d'Erick, 26 nov. 2026). L'état se lit dans la
        // pastille unique, en haut de chaque page.
    }

    private fun ligne(id: Int, action: () -> Unit) {
        findViewById<TextView>(id).setOnClickListener {
            fermerPanneau()
            action()
        }
    }

    /**
     * Ligne d'une app JAIVU : elle ouvre l'app si elle est installée ; sinon la ligne reste, à
     * 45 % d'opacité, et ne se touche pas (section 9, point 3).
     */
    private fun ligneApp(id: Int, paquets: List<String>) {
        val vue = findViewById<TextView>(id)
        val lancement = paquets.firstNotNullOfOrNull { packageManager.getLaunchIntentForPackage(it) }
        val paquet = lancement?.`package`
        if (lancement == null || paquet == null) {
            vue.compoundDrawableTintList =
                android.content.res.ColorStateList.valueOf(getColor(com.jaivu.design.R.color.jv_texte_secondaire))
            Jv.actif(vue, false)
            vue.isClickable = false
            return
        }
        try {
            val taille = (ICONE_LIGNE_DP * resources.displayMetrics.density).toInt()
            val icone = packageManager.getApplicationIcon(paquet)
            icone.setBounds(0, 0, taille, taille)
            vue.compoundDrawableTintList = null
            vue.setCompoundDrawablesRelative(icone, null, null, null)
        } catch (_: Exception) {
            // L'icône n'a pas pu être lue : la ligne garde son pictogramme.
        }
        vue.setOnClickListener {
            fermerPanneau()
            try {
                // Avis RETOUR : le bouton retour de l'app ouverte ramène dans ADS.
                if (!com.jaivu.design.commun.RetourApp.ouvrir(this, paquet)) toast(R.string.jv_app_ne_s_ouvre_pas)
            } catch (_: Exception) {
                toast(R.string.jv_app_ne_s_ouvre_pas)
            }
        }
    }

    private fun fermerPanneau() {
        tiroir.closeDrawer(GravityCompat.START)
    }

    /** Réponse à une action, écrite dans l'écran sous les boutons (9.7 : pas de bulle d'Android). */
    private fun toast(resId: Int) {
        findViewById<TextView>(R.id.message_action).apply {
            setText(resId)
            visibility = View.VISIBLE
        }
    }

    private companion object {
        /** Taille de l'icône d'une app dans une ligne du panneau (design 6 : 28 dp). */
        const val ICONE_LIGNE_DP = 28

        /** Noms de paquets du quatuor qui ne sont pas (encore) dans TrioRegistry. */
        val PAQUET_JAIVU: String = com.jaivu.ads.BuildConfig.PAQUET_JAIVU
        val LIEN_NAVIGATEUR: String = com.jaivu.ads.BuildConfig.LIEN_NAVIGATEUR
    }

    /** Aide au diagnostic : masque un bloc quand l'information n'a pas de sens. */
    internal fun setVisible(view: View, visible: Boolean) {
        view.visibility = if (visible) View.VISIBLE else View.GONE
    }
}

package com.jarvis.jaiview

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Typeface
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.fragment.app.Fragment
import com.jarvis.jaiview.donnees.Config
import com.jarvis.jaiview.donnees.Depot
import com.jarvis.jaiview.donnees.Reglages
import com.jaivu.design.R as D

/**
 * L'unique activité, au gabarit d'ADS et des maquettes Jaivu :
 *   - BarreHaut : menu (ou retour), icône, titre de l'écran + poste, pastille ;
 *   - panneau latéral (maquette Panneau-Jaivu adaptée pour JARVIS) ;
 *   - un cadre qui reçoit l'écran choisi.
 *
 * Marges système : l'app dessine bord à bord et pose elle-même la marge du haut (barre
 * d'état, encoche) et celle du bas (barre de navigation ou clavier, la plus grande).
 * Réglages appliqués : apparence (JaiviewApplication), taille du texte (attachBaseContext),
 * couleur d'action (style posé avant l'affichage).
 */
class MainActivity : AppCompatActivity(), ConversationFragment.Hote, ReglagesFragment.Hote, com.jarvis.jaiview.etat.FenetreEtats.Hote {

    private lateinit var tiroir: DrawerLayout
    private lateinit var titre: TextView
    private lateinit var sousTitre: TextView
    private lateinit var boutonBarre: ImageButton
    private val config by lazy { Config.de(this) }
    private val depot by lazy { Depot.de(this) }
    private val reglages by lazy { Reglages(this) }

    /** Écran courant, pour marquer la ligne du panneau et garder le titre au redessin. */
    private var courant: String = ""
    private var retour = false
    private val agentsOuverts = HashSet<String>()
    private val canauxOuverts = HashSet<String>()

    override fun attachBaseContext(base: Context) {
        val cfg = Configuration(base.resources.configuration)
        cfg.fontScale = base.resources.configuration.fontScale * com.jaivu.design.commun.Apparence.echelle(base)
        super.attachBaseContext(base.createConfigurationContext(cfg))
    }

    override fun onResume() {
        super.onResume(); com.jarvis.jaiview.coeur.Notifs.visible = true
        // 0.18.0 : retour à l'écran = nouvelle mesure (permission rendue, canal rouvert…) ; rien n'est écrit si rien ne change.
        com.jarvis.jaiview.etat.EtatsJarvis.mesurerTout()
    }

    /** Fenêtre d'état → bouton qui répare : ouvre la page de l'app concernée (liste fermée). */
    override fun ouvrirPage(page: String) {
        when (page) {
            "compte" -> ouvrirEcran(CompteFragment(), "compte", R.string.jv_menu_compte, getString(R.string.jv_nom_assistant))
            "reglages" -> ouvrirEcran(ReglagesFragment(), "reglages", R.string.jv_reglages_titre, getString(R.string.jv_nom_assistant))
        }
    }
    override fun onPause() { com.jarvis.jaiview.coeur.Notifs.visible = false; super.onPause() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) com.jarvis.jaiview.coeur.Notifs.demander(this)
        theme.applyStyle(
            when (reglages.couleur) {
                Reglages.Couleur.ORANGE -> D.style.jv_Action_Orange
                Reglages.Couleur.LAVANDE -> D.style.jv_Action_Lavande
                Reglages.Couleur.NEUTRE -> D.style.jv_Action_Neutre
            }, true
        )
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)
        // JV12 : Jaivu (clients) n'a ni projets ni porte : pas de veille des projets, pas d'ouverture par notification.
        if (BuildConfig.OPTION_PROJETS) {
            com.jarvis.jaiview.coeur.VeilleProjets.demarrer(this)
            window.decorView.post { ouvrirDepuisNotif(intent) }
        }

        tiroir = findViewById(R.id.tiroir)
        titre = findViewById(R.id.barre_titre)
        sousTitre = findViewById(R.id.barre_sous_titre)
        boutonBarre = findViewById(R.id.barre_menu)
        poserMarges()

        boutonBarre.setOnClickListener {
            if (retour) ouvrirConversation(config.posteDefaut, null) else tiroir.openDrawer(GravityCompat.START)
        }
        majPastille()
        brancherPanneau()

        if (savedInstanceState == null) {
            ouvrirConversation(config.posteDefaut, depot.conversationsDuPoste(config.posteDefaut).firstOrNull()?.id)
        } else {
            courant = savedInstanceState.getString(CLE_COURANT, "")
            titre.text = savedInstanceState.getString(CLE_TITRE, "")
            sousTitre.text = savedInstanceState.getString(CLE_SOUS_TITRE, "")
            modeRetour(savedInstanceState.getBoolean(CLE_RETOUR, false))
            savedInstanceState.getStringArrayList(CLE_AGENTS)?.let { agentsOuverts.addAll(it) }
            savedInstanceState.getStringArrayList(CLE_CANAUX)?.let { canauxOuverts.addAll(it) }
            if (savedInstanceState.getBoolean(CLE_AGENT_OUVERT)) basculerAgents(true)
            remplirPanneau()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    tiroir.isDrawerOpen(GravityCompat.START) -> tiroir.closeDrawer(GravityCompat.START)
                    retour -> ouvrirConversation(config.posteDefaut, null)
                    com.jaivu.design.commun.RetourApp.retourner(this@MainActivity) -> Unit   // ouverte par une app JAIVU : on y revient
                    else -> { isEnabled = false; onBackPressedDispatcher.onBackPressed(); isEnabled = true }
                }
            }
        })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(CLE_COURANT, courant)
        outState.putString(CLE_TITRE, titre.text.toString())
        outState.putString(CLE_SOUS_TITRE, sousTitre.text.toString())
        outState.putBoolean(CLE_RETOUR, retour)
        outState.putStringArrayList(CLE_AGENTS, ArrayList(agentsOuverts))
        outState.putStringArrayList(CLE_CANAUX, ArrayList(canauxOuverts))
        outState.putBoolean(CLE_AGENT_OUVERT, findViewById<View>(R.id.liste_agents).visibility == View.VISIBLE)
    }

    // ---- Marges ------------------------------------------------------------------------

    private fun poserMarges() {
        val barre = findViewById<View>(R.id.barre_haut)
        val cadre = findViewById<View>(R.id.cadre)
        val panneau = findViewById<View>(R.id.panneau)
        val barreGauche = barre.paddingStart
        val barreDroite = barre.paddingEnd
        ViewCompat.setOnApplyWindowInsetsListener(tiroir) { _, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val clavier = insets.getInsets(WindowInsetsCompat.Type.ime())
            barre.setPaddingRelative(barreGauche + sys.left, sys.top, barreDroite + sys.right, 0)
            cadre.setPadding(sys.left, 0, sys.right, maxOf(sys.bottom, clavier.bottom))
            panneau.setPadding(sys.left, sys.top, 0, sys.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(tiroir)
    }

    // ---- Navigation --------------------------------------------------------------------

    private fun afficher(fragment: Fragment, cle: String) {
        courant = cle
        supportFragmentManager.beginTransaction().replace(R.id.cadre, fragment).commit()
        fermerPanneau()
        remplirPanneau()
    }

    private fun ouvrirConversation(poste: String, conversation: String?, canal: String? = null) {
        modeRetour(false)
        afficher(ConversationFragment.pour(poste, conversation, canal = canal),
            if (conversation == null && canal != null) "canal:$canal:nouvelle" else cleConversation(poste, conversation))
    }

    private fun ouvrirEcran(fragment: Fragment, cle: String, titreRes: Int, sous: String) {
        modeRetour(true)
        titre.setText(titreRes)
        sousTitre.text = sous
        afficher(fragment, cle)
    }

    private fun cleConversation(poste: String, conversation: String?) = "conv:$poste:${conversation ?: "nouvelle"}"

    private fun modeRetour(oui: Boolean) {
        retour = oui
        boutonBarre.setImageResource(if (oui) D.drawable.jv_ic_retour else D.drawable.jv_ic_menu)
        boutonBarre.contentDescription = getString(if (oui) R.string.jv_retour else R.string.jv_ouvrir_menu)
    }

    private fun fermerPanneau() {
        if (tiroir.isDrawerOpen(GravityCompat.START)) tiroir.closeDrawer(GravityCompat.START)
    }

    // ---- Hôtes des écrans --------------------------------------------------------------

    /** Projet supprimé (définitif) : on quitte l'écran et on redessine le panneau sans lui. */
    fun projetSupprime() {
        ouvrirConversation(config.posteDefaut, null)
        remplirPanneau()
    }

    override fun titreEcran(titre: String, sousTitre: String) {
        this.titre.text = titre
        this.sousTitre.text = sousTitre
    }

    override fun conversationsChangees() {
        // La nouvelle conversation a maintenant un identifiant : on le garde comme écran courant.
        (supportFragmentManager.findFragmentById(R.id.cadre) as? ConversationFragment)?.let { f ->
            val args = f.arguments
            val poste = args?.getString(ConversationFragment.ARG_POSTE) ?: config.posteDefaut
            courant = cleConversation(poste, f.conversation())
        }
        remplirPanneau()
    }

    override fun redessiner() = recreate()

    override fun ouvrirExemple() {
        modeRetour(true)
        afficher(ConversationFragment.pour(config.posteDefaut, null, exemple = true), "exemple")
    }

    // ---- Panneau -----------------------------------------------------------------------

    private fun brancherPanneau() {
        findViewById<Button>(R.id.nouvelle_conversation).setOnClickListener {
            ouvrirConversation(config.posteDefaut, null)
        }
        findViewById<SwitchCompat>(R.id.interrupteur_anomalies).apply {
            isChecked = reglages.anomalies
            setOnCheckedChangeListener { _, oui -> reglages.anomalies = oui }
        }
        findViewById<SwitchCompat>(R.id.interrupteur_bugs).apply {
            isChecked = reglages.bugs
            setOnCheckedChangeListener { _, oui -> reglages.bugs = oui }
        }
        for ((ligne, canal) in listOf(R.id.ligne_anomalies to Depot.CANAL_ANOMALIES, R.id.ligne_bugs to Depot.CANAL_BUGS)) {
            findViewById<View>(ligne).setOnClickListener {
                if (!canauxOuverts.remove(canal)) canauxOuverts.add(canal)
                remplirPanneau()
            }
        }
        // Agent (les 7 postes) et terminal : version d'Erick seulement, retirés de Jaivu.
        // JV12 : les projets aussi (Jaivu garde l'assistant, l'activation, le support et le connecteur simplifié).
        // 3 déc. : chaque option se décide dans serie.properties (série maître | série jaivu).
        if (!BuildConfig.OPTION_POSTES) {
            findViewById<View>(R.id.ligne_agent).visibility = View.GONE
            findViewById<View>(R.id.liste_agents).visibility = View.GONE
        }
        if (!BuildConfig.OPTION_PROJETS) {
            findViewById<View>(R.id.ligne_projets).visibility = View.GONE
            findViewById<View>(R.id.liste_projets).visibility = View.GONE
        }
        findViewById<TextView>(R.id.ligne_assistant_android).apply {
            text = getString(R.string.jv_assistant_android, getString(R.string.jv_nom_assistant))
            setOnClickListener { ouvrirChoixAssistant() }
        }
        // 27 nov. 2026 (demande d'Erick) : tout est menu déroulant ; un appui ouvre, un deuxième referme.
        findViewById<View>(R.id.ligne_projets).setOnClickListener { projetsOuverts = !projetsOuverts; remplirPanneau() }
        findViewById<View>(R.id.ligne_conversations).setOnClickListener { conversationsOuvertes = !conversationsOuvertes; remplirPanneau() }
        findViewById<View>(R.id.ligne_agent).setOnClickListener {
            basculerAgents(findViewById<View>(R.id.liste_agents).visibility != View.VISIBLE)
        }
        findViewById<View>(R.id.ligne_compte).setOnClickListener {
            ouvrirEcran(CompteFragment(), "compte", R.string.jv_menu_compte, getString(R.string.jv_nom_assistant))
        }
        findViewById<View>(R.id.ligne_reglages).setOnClickListener {
            ouvrirEcran(ReglagesFragment(), "reglages", R.string.jv_reglages_titre, getString(R.string.jv_nom_assistant))
        }
        iconeApp(R.id.menu_aiv, D.drawable.jv_icone_aiv)
        iconeApp(R.id.menu_ads, D.drawable.jv_icone_ads)
        iconeApp(R.id.menu_navigateur, D.drawable.jv_icone_navigateur)
        findViewById<View>(R.id.menu_aiv).setOnClickListener { lancer(config.paquetsAiv) }
        findViewById<View>(R.id.menu_ads).setOnClickListener { lancer(config.paquetsAds) }
        findViewById<View>(R.id.menu_navigateur).setOnClickListener { ouvrirNavigateur(null) }
        // JV9 : ouvrir le Terminal depuis Jarvis (série d'Erick seulement : config.json n'en nomme pas chez les clients).
        findViewById<TextView>(R.id.menu_terminal).apply {
            visibility = if (BuildConfig.OPTION_TERMINAL && config.paquetsTerminal.isNotEmpty()) View.VISIBLE else View.GONE
            setOnClickListener { ouvrirTerminal() }
        }
        // JV2 : le terminal de Claude Code en direct, dans Jarvis (lecture seulement).
        findViewById<TextView>(R.id.menu_terminal_direct).apply {
            visibility = if (BuildConfig.OPTION_TERMINAL && config.paquetsTerminal.isNotEmpty()) View.VISIBLE else View.GONE
            setOnClickListener {
                ouvrirEcran(TerminalDirectFragment(), "terminal-direct", R.string.jv_direct_menu, getString(R.string.jv_app_terminal))
            }
        }
    }

    /**
     * JaiView n'a pas d'icône : on l'ouvre par son action, dans le paquet de NOTRE série seulement
     * (config). Une adresse peut être donnée (extra « adresse », http/https seulement).
     */
    fun ouvrirNavigateur(adresse: String?) {
        for (p in config.paquetsNavigateur) {
            val i = android.content.Intent("com.jaivu.nav.OUVRIR").setPackage(p)
            if (adresse != null && (adresse.startsWith("https://") || adresse.startsWith("http://"))) i.putExtra("adresse", adresse)
            if (packageManager.resolveActivity(i, 0) == null) continue
            com.jaivu.design.commun.RetourApp.prevenir(this, p)   // le retour de JaiView ramène ici
            try { startActivity(i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); return } catch (_: Exception) {}
        }
        android.widget.Toast.makeText(this, R.string.jv_nav_absent, android.widget.Toast.LENGTH_LONG).show()
    }

    /** JV9 : le Terminal, seulement s'il est signé par la même clé que Jarvis (jamais une app qui en prendrait le nom). */
    private fun ouvrirTerminal() {
        for (p in config.paquetsTerminal) {
            val memeCle = try { packageManager.checkSignatures(packageName, p) == android.content.pm.PackageManager.SIGNATURE_MATCH } catch (_: Exception) { false }
            if (memeCle && com.jaivu.design.commun.RetourApp.ouvrir(this, p)) return
        }
        android.widget.Toast.makeText(this, R.string.jv_terminal_absent, android.widget.Toast.LENGTH_LONG).show()
    }

    /** Icône d'app entière, 28 dp, sans teinte (design 6). */
    private fun iconeApp(id: Int, dessin: Int) {
        val t = (28 * resources.displayMetrics.density).toInt()
        val d = getDrawable(dessin)!!.mutate().apply { setBounds(0, 0, t, t) }
        findViewById<TextView>(id).apply {
            compoundDrawableTintList = null
            setCompoundDrawablesRelative(d, null, null, null)
        }
    }

    /** Ouvre la première app installée parmi les paquets de la config. */
    private fun lancer(paquets: List<String>) {
        for (p in paquets) {
            if (com.jaivu.design.commun.RetourApp.ouvrir(this, p)) return
        }
    }

    private fun basculerAgents(ouvrir: Boolean) {
        if (!BuildConfig.OPTION_POSTES) return
        findViewById<View>(R.id.liste_agents).visibility = if (ouvrir) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.ligne_agent).setCompoundDrawablesRelativeWithIntrinsicBounds(
            D.drawable.jv_ic_agent, 0, if (ouvrir) D.drawable.jv_ic_chevron_haut else D.drawable.jv_ic_chevron_bas, 0
        )
    }

    /** Remplit les listes : projets, postes et leurs conversations, conversations avec Jarvis. */
    private var termines = false
    private val prefsPanneau by lazy { getSharedPreferences("panneau", MODE_PRIVATE) }
    private var projetsOuverts: Boolean
        get() = prefsPanneau.getBoolean("projets", false)
        set(v) { prefsPanneau.edit().putBoolean("projets", v).apply() }
    private var conversationsOuvertes: Boolean
        get() = prefsPanneau.getBoolean("conversations", false)
        set(v) { prefsPanneau.edit().putBoolean("conversations", v).apply() }

    /** Entête d'un menu déroulant : la liste suit l'état, le chevron indique le sens. */
    private fun basculerEntete(ligneId: Int, liste: View, ouvert: Boolean, icone: Int) {
        liste.visibility = if (ouvert) View.VISIBLE else View.GONE
        findViewById<TextView>(ligneId).setCompoundDrawablesRelativeWithIntrinsicBounds(
            icone, 0, if (ouvert) D.drawable.jv_ic_chevron_haut else D.drawable.jv_ic_chevron_bas, 0)
    }

    private fun remplirPanneau() {
        val projets = findViewById<LinearLayout>(R.id.liste_projets)
        projets.removeAllViews()
        if (BuildConfig.OPTION_PROJETS) basculerEntete(R.id.ligne_projets, projets, projetsOuverts, D.drawable.jv_ic_projets)
        if (BuildConfig.OPTION_PROJETS && projetsOuverts) {
            projets.addView(ligneMenu(getString(R.string.jv_projet_nouveau), D.drawable.jv_ic_nouvelle_conversation, null).apply {
                setPaddingRelative(dp(36), paddingTop, paddingEnd, paddingBottom)
                setOnClickListener { fenetreProjet() }
            })
            // Anciens projets (depot.json) : montrés tant qu'ils ne sont pas importés dans la porte (même id, sans tirets).
            val surLaPorte = com.jarvis.jaiview.coeur.ProjetsPorte.listeGardee(this).map { it.id }.toSet()
            for (p in depot.projets()) {
                if (p.id.replace("-", "") in surLaPorte) continue
                val c = depot.conversationDuProjet(p.id)
                projets.addView(ligneSecondaire(p.nom, c?.let { cleConversation(it.poste, it.id) }) {
                    c?.let { ouvrirConversation(it.poste, it.id) }
                }.apply { setOnLongClickListener { confirmerRetirerAncien(p.id, p.nom); true } })   // appui long : retirer
            }

            // Projets à plusieurs, sur la porte (dernière liste reçue ; relue à l'ouverture d'un projet).
            val (fermes, ouverts) = com.jarvis.jaiview.coeur.ProjetsPorte.listeGardee(this).partition { it.ferme > 0 }
            for (f in ouverts) {
                projets.addView(ligneProjet(ligneSecondaire(getString(if (f.pause > 0) R.string.jv_projet_ligne_pause else R.string.jv_projet_ligne_porte, f.titre), "projet:${f.id}") {
                    ouvrirProjet(f.id, f.titre, f.membres, false)
                }, f.id, vert = f.pause == 0))
            }
            // Projets terminés : rangés dans un menu déroulant (fermés, trace gardée).
            if (fermes.isNotEmpty()) {
                val sous = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = if (termines) View.VISIBLE else View.GONE }
                for (f in fermes) sous.addView(ligneProjet(ligneSecondaire(getString(R.string.jv_projet_ligne_ferme, f.titre), "projet:${f.id}") {
                    ouvrirProjet(f.id, f.titre, f.membres, false)
                }, f.id))
                projets.addView(ligneSecondaire(getString(if (termines) R.string.jv_projets_termines_ouvert else R.string.jv_projets_termines, fermes.size), null) {
                    termines = !termines; remplirPanneau()
                })
                projets.addView(sous)
            }

        }

        remplirCanal(R.id.ligne_anomalies, R.id.liste_anomalies, D.drawable.jv_ic_anomalie, Depot.CANAL_ANOMALIES)
        remplirCanal(R.id.ligne_bugs, R.id.liste_bugs, D.drawable.jv_ic_bug, Depot.CANAL_BUGS)

        val agents = findViewById<LinearLayout>(R.id.liste_agents)
        agents.removeAllViews()
        for (poste in if (BuildConfig.OPTION_POSTES) config.postes else emptyList()) {
            val ouvert = poste.id in agentsOuverts
            val entete = ligneMenu(poste.nom, 0, null).apply {
                setPaddingRelative(dp(24), paddingTop, paddingEnd, paddingBottom)
                setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, if (ouvert) D.drawable.jv_ic_chevron_haut else D.drawable.jv_ic_chevron_bas, 0)
                setOnClickListener {
                    if (!agentsOuverts.remove(poste.id)) agentsOuverts.add(poste.id)
                    remplirPanneau()
                }
            }
            agents.addView(entete)
            if (!ouvert) continue
            agents.addView(ligneMenu(getString(R.string.jv_nouvelle_conversation), D.drawable.jv_ic_nouvelle_conversation, cleConversation(poste.id, null)).apply {
                setPaddingRelative(dp(36), paddingTop, paddingEnd, paddingBottom)
                setOnClickListener { ouvrirConversation(poste.id, null) }
            })
            agents.addView(ligneMenu(getString(R.string.jv_menu_terminal), D.drawable.jv_ic_terminal, "terminal:${poste.id}").apply {
                setPaddingRelative(dp(36), paddingTop, paddingEnd, paddingBottom)
                setOnClickListener {
                    ouvrirEcran(TerminalFragment.pour(poste.id), "terminal:${poste.id}", R.string.jv_menu_terminal, poste.nom)
                }
            })
            for (c in depot.conversationsDuPoste(poste.id)) {
                agents.addView(ligneSecondaire(c.titre, cleConversation(poste.id, c.id)) { ouvrirConversation(poste.id, c.id) }.apply {
                    setPaddingRelative(dp(48), paddingTop, paddingEnd, paddingBottom)
                })
            }
        }

        val convs = findViewById<LinearLayout>(R.id.liste_conversations)
        convs.removeAllViews()
        basculerEntete(R.id.ligne_conversations, convs, conversationsOuvertes, D.drawable.jv_ic_conversations)
        if (conversationsOuvertes) {
            val liste = depot.conversationsDuPoste(config.posteDefaut)
            if (liste.isEmpty()) {
                convs.addView(TextView(this).apply {
                    setText(R.string.jv_conversations_vide)
                    setTextColor(getColor(D.color.jv_texte_secondaire)); textSize = 13f
                    setPaddingRelative(dp(12), dp(4), dp(12), dp(4))
                })
            }
            for (c in liste) convs.addView(ligneSecondaire(c.titre, cleConversation(c.poste, c.id)) { ouvrirConversation(c.poste, c.id) })
        }

        marquer(findViewById(R.id.ligne_reglages), courant == "reglages")
        marquer(findViewById(R.id.ligne_compte), courant == "compte")
    }

    /** Un canal du panneau, déplié : « Nouvelle conversation » puis ses conversations. */
    private fun remplirCanal(ligneId: Int, listeId: Int, icone: Int, canal: String) {
        val ouvert = canal in canauxOuverts
        findViewById<TextView>(ligneId).setCompoundDrawablesRelativeWithIntrinsicBounds(
            icone, 0, if (ouvert) D.drawable.jv_ic_chevron_haut else D.drawable.jv_ic_chevron_bas, 0
        )
        val liste = findViewById<LinearLayout>(listeId)
        liste.removeAllViews()
        liste.visibility = if (ouvert) View.VISIBLE else View.GONE
        if (!ouvert) return
        liste.addView(ligneMenu(getString(R.string.jv_nouvelle_conversation), D.drawable.jv_ic_nouvelle_conversation, "canal:$canal:nouvelle").apply {
            setPaddingRelative(dp(36), paddingTop, paddingEnd, paddingBottom)
            setOnClickListener { ouvrirConversation(config.posteDefaut, null, canal) }
        })
        for (c in depot.conversationsDuCanal(canal)) {
            liste.addView(ligneSecondaire(c.titre, cleConversation(c.poste, c.id)) { ouvrirConversation(c.poste, c.id) }.apply {
                setPaddingRelative(dp(48), paddingTop, paddingEnd, paddingBottom)
            })
        }
    }

    /** Ligne de menu (5.9) : 44 dp, pictogramme 24 + mot. */
    private fun ligneMenu(texte: String, dessin: Int, cle: String?): TextView =
        TextView(this, null, 0, D.style.jv_LigneMenu).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(4) }
            text = texte
            if (dessin != 0) setCompoundDrawablesRelativeWithIntrinsicBounds(dessin, 0, 0, 0)
            marquer(this, cle != null && cle == courant)
        }

    /** Ligne d'une conversation ou d'un projet (maquette « Récentes ») : 14 sp, texte secondaire. */
    private fun ligneSecondaire(texte: String, cle: String?, action: () -> Unit): TextView =
        ligneMenu(texte, 0, cle).apply {
            textSize = 14f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            if (cle == null || cle != courant) setTextColor(getColor(D.color.jv_texte_secondaire))
            setOnClickListener { action() }
        }

    /**
     * 0.18.0 (demande d'Erick, projet n° 513) : une ligne de projet + son avancement à droite (« 60 % » ou
     * « aucune étape »), dans une colonne qui ne pousse jamais le titre hors de l'écran. Inconnu = rien.
     */
    private fun ligneProjet(ligne: TextView, id: String, vert: Boolean = false): View {
        val av = com.jarvis.jaiview.coeur.ProjetsPorte.avancement(this, id) ?: return ligne
        // 27 nov. (Erick) : la dernière étape cochée = le texte du projet devient VERT dans le menu, jusqu'à ce qu'il le mette en pause
        // (l'appelant dit « vert » seulement pour un projet actif, non en pause).
        val fini = vert && av.second > 0 && av.first == av.second
        if (fini) ligne.setTextColor(getColor(D.color.jv_ok))
        val pc = com.jarvis.jaiview.etat.Avancement.pourcent(av.first, av.second)
        val mot = if (pc == null) (com.jarvis.jaiview.etat.EtatsJarvis.cat?.aucuneEtape?.en(com.jarvis.jaiview.etat.EtatsJarvis.langue(this))
            ?: getString(R.string.jv_projet_aucune_etape)) else getString(R.string.jv_projet_pourcent, pc)
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            addView(ligne, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { topMargin = dp(4) })
            addView(TextView(this@MainActivity).apply {
                text = mot; textSize = 13f; setTextColor(getColor(if (fini) D.color.jv_ok else D.color.jv_texte_secondaire))
                setPaddingRelative(dp(8), 0, dp(12), 0); isSingleLine = true
                contentDescription = getString(R.string.jv_projet_avancement_lu, mot)
            })
        }
    }

    /** Ligne courante (5.9) : fond sélection, mot en graisse moyenne, pictogramme info. */
    private fun marquer(l: TextView, oui: Boolean) {
        if (oui) {
            l.setBackgroundResource(D.drawable.jv_ligne_courante)
            l.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            l.setTextColor(getColor(D.color.jv_texte))
            l.compoundDrawableTintList = ColorStateList.valueOf(getColor(D.color.jv_info))
        } else {
            l.setBackgroundResource(D.drawable.jv_ligne_menu)
            l.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            l.compoundDrawableTintList = ColorStateList.valueOf(getColor(D.color.jv_texte))
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    /**
     * Page Android « Application d'assistant numérique ». Si le téléphone ne la propose pas,
     * la liste des applications par défaut ; sinon les paramètres. Jamais d'appui simulé.
     */
    private fun ouvrirChoixAssistant() {
        for (action in listOf(Settings.ACTION_VOICE_INPUT_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, Settings.ACTION_SETTINGS)) {
            try { startActivity(Intent(action)); return } catch (_: android.content.ActivityNotFoundException) { }
        }
    }

    // ---- Retirer un ancien projet local (27 nov. 2026 : il n'existait aucun moyen de le supprimer) ----

    private fun confirmerRetirerAncien(id: String, nom: String) {
        val d = FenetreJv(this)
        d.setContentView(R.layout.jv_confirmation)
        d.findViewById<TextView>(R.id.confirmation_titre).setText(R.string.jv_projet_ancien_retirer)
        d.findViewById<TextView>(R.id.confirmation_texte).text = getString(R.string.jv_projet_ancien_retirer_q, nom)
        d.findViewById<View>(R.id.confirmation_annuler).setOnClickListener { d.dismiss() }
        d.findViewById<Button>(R.id.confirmation_action).apply {
            setText(R.string.jv_projet_ancien_retirer_action); setBackgroundResource(D.drawable.jv_bouton_grave)
            setOnClickListener {
                d.dismiss()
                val c = depot.conversationDuProjet(id)
                val etaitCourant = c != null && courant == cleConversation(c.poste, c.id)
                if (!depot.supprimerProjet(id)) { remplirPanneau(); return@setOnClickListener }
                if (etaitCourant) ouvrirConversation(config.posteDefaut, null) else remplirPanneau()
            }
        }
        d.show()
    }

    // ---- Créer un projet ---------------------------------------------------------------

    private fun fenetreProjet() {
        val d = FenetreJv(this)
        d.setContentView(R.layout.fenetre_projet)
        val nom = d.findViewById<EditText>(R.id.projet_nom)
        val erreur = d.findViewById<View>(R.id.projet_erreur)
        d.findViewById<Button>(R.id.projet_annuler).setOnClickListener { d.dismiss() }
        // Table signée présente : le projet est créé sur la porte, avec ses membres (conversation à plusieurs).
        val invitables = com.jarvis.jaiview.coeur.ProjetsPorte.invitables(this)
        val cases = ArrayList<Pair<String, android.widget.CheckBox>>()
        if (invitables.isNotEmpty()) {
            val boite = d.findViewById<LinearLayout>(R.id.projet_membres)
            boite.visibility = View.VISIBLE
            boite.addView(TextView(this).apply { setTextAppearance(D.style.jv_libelle); setText(R.string.jv_projet_membres) })
            for ((nom, type) in invitables) {
                val cb = android.widget.CheckBox(this).apply {
                    text = getString(if (type == "externe") R.string.jv_projet_membre_externe else R.string.jv_projet_membre_poste, nom)
                    setTextColor(getColor(D.color.jv_texte))
                }
                boite.addView(cb); cases += nom to cb
            }
            d.findViewById<TextView>(R.id.projet_note).setText(R.string.jv_projet_note_porte)
            d.findViewById<View>(R.id.projet_but_libelle).visibility = View.VISIBLE
            d.findViewById<View>(R.id.projet_but).visibility = View.VISIBLE
            // Liste longue : tout le corps défile, le pied (boutons) reste en bas (FenetreJv).
        }
        d.findViewById<Button>(R.id.projet_creer).setOnClickListener {
            if (invitables.isNotEmpty()) {
                val titre = Depot.nettoyer(nom.text.toString().replace('\n', ' '), 120)
                if (titre == null) { erreur.visibility = View.VISIBLE; return@setOnClickListener }
                d.dismiss()
                // Le but (facultatif) devient le premier message du projet, signé comme les autres.
                val but = Depot.nettoyer(d.findViewById<EditText>(R.id.projet_but).text.toString(), ProjetFragment.TEXTE_MAX) ?: ""
                ouvrirProjet(com.jarvis.jaiview.coeur.ProjetsPorte.nouvelId(), titre, cases.filter { it.second.isChecked }.map { it.first }, true, but)
                return@setOnClickListener
            }
            val p = depot.creerProjet(nom.text.toString(), config.posteDefaut, System.currentTimeMillis())
            if (p == null) { erreur.visibility = View.VISIBLE; return@setOnClickListener }
            d.dismiss()
            val c = depot.conversationDuProjet(p.id)
            if (c != null) ouvrirConversation(c.poste, c.id) else remplirPanneau()
        }
        d.show()
        nom.requestFocus()
    }

    override fun onNewIntent(i: android.content.Intent) { super.onNewIntent(i); setIntent(i); ouvrirDepuisNotif(i) }

    /** Toucher la notification d'un projet ouvre ce projet (id validé, membres pris de la liste gardée). */
    private fun ouvrirDepuisNotif(i: android.content.Intent?) {
        if (!BuildConfig.OPTION_PROJETS) return   // JV12 : pas de projets chez les clients
        val id = i?.getStringExtra(com.jarvis.jaiview.coeur.Notifs.EXTRA_PROJET) ?: return
        i.removeExtra(com.jarvis.jaiview.coeur.Notifs.EXTRA_PROJET)
        if (!Regex("^[0-9a-f]{32}$").matches(id)) return
        val f = com.jarvis.jaiview.coeur.ProjetsPorte.listeGardee(this).firstOrNull { it.id == id }
        ouvrirProjet(id, f?.titre ?: (i.getStringExtra(com.jarvis.jaiview.coeur.Notifs.EXTRA_TITRE)?.take(120) ?: ""), f?.membres ?: emptyList(), false)
    }

    private fun ouvrirProjet(id: String, titre: String, membres: List<String>, creer: Boolean, but: String = "") =
        ouvrirEcran(ProjetFragment.pour(id, titre, membres, creer, but), "projet:$id", R.string.jv_menu_projets, getString(R.string.jv_menu_projets))
            .also { this.titre.text = titre }   // une ligne : le titre du projet (coupé « … »), « Projets » dessous

    private companion object {
        const val CLE_COURANT = "courant"
        const val CLE_TITRE = "titre"
        const val CLE_SOUS_TITRE = "sous_titre"
        const val CLE_RETOUR = "retour"
        const val CLE_AGENTS = "agents_ouverts"
        const val CLE_AGENT_OUVERT = "agent_ouvert"
        const val CLE_CANAUX = "canaux_ouverts"
    }

    // ---- Pastille du lien : l'état MESURÉ au dernier échange avec la porte ----------------
    // ---- 0.18.0 : le voyant d'état (cadre commun) : la pire couleur des états MESURÉS de JARVIS ----------
    private val ecouteLien: () -> Unit = { majPastille() }

    override fun onStart() {
        super.onStart()
        com.jarvis.jaiview.coeur.EtatLien.abonner(ecouteLien)
        com.jarvis.jaiview.etat.EtatsJarvis.abonner(ecouteLien)
        majPastille()
        sonderLien()
    }

    override fun onStop() {
        com.jarvis.jaiview.coeur.EtatLien.desabonner(ecouteLien)
        com.jarvis.jaiview.etat.EtatsJarvis.desabonner(ecouteLien)
        super.onStop()
    }

    private fun majPastille() {
        val V = com.jarvis.jaiview.etat.Voyant
        val E = com.jarvis.jaiview.etat.EtatsJarvis
        for (id in listOf(R.id.pastille_lien, R.id.pastille_panneau)) findViewById<TextView>(id)?.let { V.poser(it, E.couleurApp(), "m") }
    }

    /**
     * À l'ouverture : si la session est ouverte et que le dernier échange date de plus de 5 min,
     * une demande d'état signée par la session (sans empreinte) vérifie le lien pour de vrai.
     * Sans session, rien n'est envoyé : la pastille dit « non vérifié », jamais « en ligne » inventé.
     */
    private fun sonderLien() {
        val G = com.jarvis.jaiview.coeur.Guichet
        val S = com.jarvis.jaiview.coeur.Session
        if (!S.active(this) || com.jarvis.jaiview.coeur.EtatLien.ageMs() < 5 * 60 * 1000L) return
        val r = G.reglages(this) ?: return
        val table = com.jarvis.jaiview.coeur.CleProprietaire.derniereTable(this) ?: return
        val reglages = com.jarvis.jaiview.donnees.Reglages(applicationContext)
        Thread {
            try {
                val e = G.signer(G.enveloppe(r.nom, "porte", "etat", ""), S)
                val rels = (1..r.relevesMax).map { G.signer(G.releve(r.nom, e["id"] as String, 0), S) }
                val rep = G.envoyer(r, e, rels, table.first.porte, S.entete)
                rep.optJSONObject("etat")?.let { reglages.etatPorte = it.toString() }
            } catch (_: Exception) { /* EtatLien a déjà noté l'échec */ }
        }.start()
    }
}

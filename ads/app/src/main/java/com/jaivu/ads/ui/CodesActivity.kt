package com.jaivu.ads.ui

import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.jaivu.ads.R
import com.jaivu.ads.config.AdsConfigProvider
import com.jaivu.ads.core.AdsLog
import com.jaivu.ads.shell.ShellConfig
import com.jaivu.ads.shell.ShellTerminal

/**
 * « Activité d'ADS » : une page, deux Onglets.
 *
 *  - « Commandes » : le Terminal en lecture seule. Les commandes shell qu'ADS a lancées par son
 *    lien de collecte, chacune avec sa description en clair (lue dans la configuration) et son
 *    résultat. On ne peut rien y taper ; la sortie des commandes n'y paraît jamais. Le terminal
 *    montre, il n'ajoute rien : ce qu'ADS exécute ne change pas.
 *  - « Événements » : les codes d'ADS qui ne sont pas des commandes ([AdsLog.recentEntries]),
 *    en liste : l'heure et le mot clair d'abord, le code en petit dessous.
 */
class CodesActivity : JvActivity() {

    private var onglet = 0
    private var vueEvenements = -1L
    private var vueCommandes = -1L
    private var shell: ShellConfig? = null

    private val tour = object : Runnable {
        override fun run() {
            charger()
            // Le rythme vient de la configuration ; sans configuration, pas de relecture seule.
            val secondes = AdsConfigProvider.config()?.codesRefreshSeconds ?: return
            window.decorView.postDelayed(this, secondes * 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_codes)
        val racine = findViewById<View>(R.id.racine)
        Jv.marges(racine, racine)
        Jv.barreRetour(this, R.string.jv_menu_codes)
        shell = runCatching { ShellConfig.load(this) }.getOrNull()
        findViewById<View>(R.id.onglet_commandes).setOnClickListener { choisirOnglet(0) }
        findViewById<View>(R.id.onglet_evenements).setOnClickListener { choisirOnglet(1) }
        onglet = savedInstanceState?.getInt(CLE_ONGLET) ?: 0
        choisirOnglet(onglet)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(CLE_ONGLET, onglet)
    }

    override fun onResume() {
        super.onResume()
        vueEvenements = -1L
        vueCommandes = -1L
        tour.run()
    }

    override fun onPause() {
        window.decorView.removeCallbacks(tour)
        super.onPause()
    }

    /** Onglets (5.14) : le choisi prend le fond `selection` et le texte en graisse 600. */
    private fun choisirOnglet(choix: Int) {
        onglet = choix
        val vues = listOf(
            findViewById<TextView>(R.id.onglet_commandes),
            findViewById<TextView>(R.id.onglet_evenements)
        )
        vues.forEachIndexed { i, v ->
            if (i == choix) {
                v.setBackgroundResource(R.drawable.jv_onglet_choisi)
                v.setTextColor(getColor(com.jaivu.design.R.color.jv_texte))
                v.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            } else {
                v.background = null
                v.setTextColor(getColor(com.jaivu.design.R.color.jv_texte_secondaire))
                v.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            }
            v.isSelected = i == choix
        }
        findViewById<View>(R.id.page_commandes).visibility = if (choix == 0) View.VISIBLE else View.GONE
        findViewById<View>(R.id.page_evenements).visibility = if (choix == 1) View.VISIBLE else View.GONE
        charger()
    }

    private fun charger() {
        if (onglet == 0) chargerCommandes() else chargerEvenements()
    }

    // ───────────────────────────────────────────────────────────── Commandes

    private fun chargerCommandes() {
        val version = ShellTerminal.version
        if (version == vueCommandes) return
        vueCommandes = version
        val lignes = ShellTerminal.lire()
        findViewById<View>(R.id.terminal_vide).visibility = if (lignes.isEmpty()) View.VISIBLE else View.GONE
        val liste = findViewById<ViewGroup>(R.id.terminal_lignes)
        liste.removeAllViews()
        val ti = ThemeJaivu.vueTI(this)
        val langue = resources.configuration.locales[0].language
        for (e in lignes) {
            val vue = layoutInflater.inflate(R.layout.jv_ligne_terminal, liste, false)
            val description = shell?.description(e.cle, langue) ?: getString(R.string.jv_term_inconnue)
            val premier = vue.findViewById<TextView>(R.id.term_premier)
            val second = vue.findViewById<TextView>(R.id.term_second)
            vue.findViewById<TextView>(R.id.term_heure).apply {
                text = Jv.heure(e.wallMs)
                Jv.chasseFixe(this)
            }
            if (ti) {
                // Vue TI : la commande d'abord, la description dessous, comme un commentaire.
                enCommande(premier, getString(R.string.jv_term_commande, e.commande), principal = true)
                enCommande(second, getString(R.string.jv_term_description, description), principal = false)
                second.setTextColor(getColor(com.jaivu.design.R.color.jv_info))
            } else {
                // Vue Utilisateur : la description d'abord, la commande en petit dessous.
                premier.setTextAppearance(R.style.jv_texte_carte)
                premier.text = description
                enCommande(second, e.commande, principal = false)
                second.setTextColor(getColor(com.jaivu.design.R.color.jv_texte_secondaire))
            }
            vue.findViewById<TextView>(R.id.term_etat).apply {
                val resultat = when {
                    e.enCours -> getString(R.string.jv_term_en_cours)
                    e.erreur == null -> getString(R.string.jv_term_reussie)
                    else -> getString(R.string.jv_term_echec, e.erreur)
                }
                text = if (e.fois > 1) getString(R.string.jv_term_etat_fois, resultat, e.fois) else resultat
                Jv.chasseFixe(this)
            }
            liste.addView(vue)
        }
    }

    private fun enCommande(vue: TextView, texte: String, principal: Boolean) {
        vue.setTextAppearance(R.style.jv_journal)
        if (principal) vue.textSize = 13f
        vue.text = texte
        vue.setTextIsSelectable(true)
        Jv.chasseFixe(vue)
    }

    // ───────────────────────────────────────────────────────────── Événements

    private fun chargerEvenements() {
        // Une liste qui défile, sans pied de page : tout ce que la mémoire garde (codes_buffer_lines).
        // Vue Utilisateur : les codes de pur détail (liste dans la configuration) sont cachés. Vue TI : tout.
        val caches = if (ThemeJaivu.vueTI(this)) emptyList()
            else AdsConfigProvider.config()?.codesHiddenUserView ?: emptyList()
        val brutes = AdsLog.recentEntries()
        val toutes = if (caches.isEmpty()) brutes else brutes.filter { it.code !in caches }
        val marque = ((brutes.firstOrNull()?.elapsedMs ?: 0L) * 10_000L + brutes.size) * 10L + caches.size
        if (marque == vueEvenements) return
        vueEvenements = marque
        val lignes = toutes
        findViewById<View>(R.id.codes_vide).visibility = if (toutes.isEmpty()) View.VISIBLE else View.GONE
        val liste = findViewById<ViewGroup>(R.id.codes_lignes)
        liste.removeAllViews()
        for (ligne in lignes) {
            val vue = layoutInflater.inflate(R.layout.jv_ligne_journal, liste, false)
            val mot = Jv.motClair(this, PREFIXE, ligne.code) ?: getString(R.string.jv_code_inconnu)
            val sens = Jv.detailValeur(this, PREFIXE_VALEUR, ligne.code, ligne.value)
            // Le mot clair d'abord, le code en petit dessous (section 9, point 8).
            vue.findViewById<TextView>(R.id.journal_mot).text =
                getString(R.string.jv_journal_ligne, Jv.heure(ligne.wallMs), mot)
            vue.findViewById<TextView>(R.id.journal_code).apply {
                text = if (sens.isEmpty()) ligne.code else getString(R.string.jv_evenement_detail, ligne.code, sens)
                Jv.chasseFixe(this)
            }
            vue.isClickable = true
            vue.setOnClickListener {
                val paires = ArrayList<Pair<Int, String>>()
                paires.add(R.string.jv_detail_heure to Jv.heure(ligne.wallMs))
                paires.add(R.string.jv_detail_depuis to getString(R.string.jv_detail_ms, ligne.elapsedMs))
                paires.add(R.string.jv_detail_evenement to mot)
                paires.add(R.string.jv_detail_code to ligne.code)
                ligne.value?.let {
                    if (sens.isNotEmpty()) paires.add(R.string.jv_detail_sens to sens)
                    paires.add(R.string.jv_detail_valeur to it.toString())
                }
                ligne.error?.let { paires.add(R.string.jv_detail_erreur to it) }
                Jv.feuille(this, R.string.jv_detail_titre, paires)
            }
            liste.addView(vue)
        }
    }

    private companion object {
        const val CLE_ONGLET = "onglet"

        /** Préfixe des mots clairs des codes dans le fichier de textes. */
        const val PREFIXE = "jv_code_"

        /** Préfixe des phrases qui disent ce que veut dire le nombre d'un code. */
        const val PREFIXE_VALEUR = "jv_valeur_code_"
    }
}

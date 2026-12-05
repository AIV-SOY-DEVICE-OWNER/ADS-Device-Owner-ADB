// EcranFlux.kt — page Flux (1.7.0) : les flux réseau mesurés par le tunnel d'AIV, regroupés par
// app, destination et protocole. Code neuf. Calcul : coeur/RegroupementFlux.kt (noyau pur).
//
// Ce que la page dit d'elle-même : la plage couverte (la mémoire tampon du téléphone, pas tout
// l'historique d'OSS), le nombre de flux sans propriétaire, et « pas encore mesuré » pour un
// flux dont les octets n'ont jamais été relevés. Un flux = un identifiant de corrélation local
// de 128 bits, qui reste dans AIV et n'est jamais ajouté aux paquets.
package com.jaivu.aiv.ui

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.jaivu.aiv.AivApplication
import com.jaivu.aiv.R
import com.jaivu.aiv.coeur.RegroupementFlux
import com.jaivu.aiv.coeur.RegroupementSites
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.jaivu.design.R as D

private const val SITES_PAR_APP = 50

class EcranFlux(
    private val a: Activity,
    private val app: AivApplication,
    private val nomApp: (String) -> String,
    private val ti: Boolean
) {
    private val d = a.resources.displayMetrics.density
    private fun px(v: Int) = (v * d).toInt()
    private val dateHeure = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
    private val heure = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private var page = 0
    private var bilan: RegroupementFlux.Bilan? = null

    private val colonnes = listOf(
        R.string.aiv_fcol_application to 150, R.string.aiv_fcol_destination to 210, R.string.aiv_fcol_protocole to 72,
        R.string.aiv_fcol_flux to 56, R.string.aiv_fcol_montant to 92, R.string.aiv_fcol_descendant to 92,
        R.string.aiv_fcol_ouverts to 64, R.string.aiv_fcol_dernier to 86, R.string.aiv_fcol_detail to 76
    )

    /** Remplit l'écran. [conteneur] est un LinearLayout vertical déjà dans un ScrollView. */
    fun remplir(conteneur: LinearLayout) {
        val b = bilan ?: try {
            RegroupementFlux.regrouper(app.fileLocale.memoireTampon().map { it.evenement })
        } catch (_: Exception) { null }.also { bilan = it }
        conteneur.removeAllViews()
        conteneur.addView(texte(a.getString(R.string.aiv_flux_titre), 22f, true))
        val resume = carte()
        conteneur.addView(resume)
        resume.addView(texte(a.getString(R.string.aiv_flux_section_resume), 16f, true))
        if (b == null) {
            resume.addView(texte(a.getString(R.string.aiv_flux_illisible)))
            return
        }
        if (b.flux == 0) {
            resume.addView(texte(a.getString(if (b.evenementsReseau == 0) R.string.aiv_flux_aucun else R.string.aiv_flux_sans_identifiant, b.evenementsReseau)))
            resume.addView(texte(a.getString(R.string.aiv_flux_portee), 12f, couleur = a.getColor(D.color.jv_texte_secondaire)))
            return
        }
        val part = if (b.flux > 0) b.sansProprietaire * 100 / b.flux else 0
        resume.addView(texte(a.getString(R.string.aiv_flux_resume, b.flux, b.groupes.size, b.sansProprietaire, part, b.evenementsReseau)))
        val debut = b.premierUtcMs?.let { dateHeure.format(Date(it)) } ?: "—"
        val fin = b.dernierUtcMs?.let { dateHeure.format(Date(it)) } ?: "—"
        resume.addView(texte(a.getString(R.string.aiv_flux_plage, debut, fin)))
        if (b.sansIdentifiant > 0) resume.addView(texte(a.getString(R.string.aiv_flux_sans_id_part, b.sansIdentifiant)))
        resume.addView(texte(a.getString(R.string.aiv_flux_portee), 12f, couleur = a.getColor(D.color.jv_texte_secondaire)))

        // AV8 : par app, puis par site, en mots ; le tableau technique (app, destination, protocole) reste pour la vue TI.
        parAppEtSite(conteneur, b)
        if (!ti) {
            conteneur.addView(Button(a).apply {
                setText(R.string.aiv_flux_actualiser)
                setOnClickListener { bilan = null; pageSites = 0; remplir(conteneur) }
            })
            return
        }

        val parPage = app.config.fluxGroupesParPage
        val pages = maxOf(1, (b.groupes.size + parPage - 1) / parPage)
        page = page.coerceIn(0, pages - 1)
        val tableauCarte = carte()
        conteneur.addView(tableauCarte)
        tableauCarte.addView(texte(a.getString(R.string.aiv_flux_section_groupes), 16f, true))
        val tableau = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        tableauCarte.addView(HorizontalScrollView(a).apply { addView(tableau) })
        tableau.addView(LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(a.getColor(D.color.jv_fond_profond)); setPadding(0, px(6), 0, px(6))
            for ((lib, l) in colonnes) addView(cellule(a.getString(lib), l, true))
        })
        for (g in b.groupes.drop(page * parPage).take(parPage)) {
            val ligne = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                minimumHeight = px(44); setPadding(0, px(6), 0, px(6))
            }
            val valeurs = listOf(
                application(g.paquet), g.destination, g.protocole, g.nombre.toString(),
                octets(g.mesures, g.tx), octets(g.mesures, g.rx), g.ouverts.toString(),
                heure.format(Date(g.dernierUtcMs)), a.getString(R.string.aiv_journal_ouvrir)
            )
            valeurs.forEachIndexed { n, v ->
                ligne.addView(cellule(v, colonnes[n].second, false).apply { if (n == valeurs.lastIndex) setTextColor(a.getColor(D.color.jv_action_texte)) })
            }
            ligne.setOnClickListener { detail(g) }
            tableau.addView(ligne)
            tableau.addView(View(a).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
                setBackgroundColor(a.getColor(D.color.jv_bordure))
            })
        }
        if (pages > 1) tableauCarte.addView(LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, px(8), 0, 0)
            addView(Button(a).apply {
                setText(R.string.aiv_precedent); isEnabled = page > 0; alpha = if (isEnabled) 1f else 0.45f
                setOnClickListener { page--; remplir(conteneur) }
            })
            addView(texte(a.getString(R.string.aiv_journal_page, page + 1, pages), 13f).apply { setPadding(px(12), 0, px(12), 0) })
            addView(Button(a).apply {
                setText(R.string.aiv_suivant); isEnabled = page < pages - 1; alpha = if (isEnabled) 1f else 0.45f
                setOnClickListener { page++; remplir(conteneur) }
            })
        })
        conteneur.addView(Button(a).apply {
            setText(R.string.aiv_flux_actualiser)
            setOnClickListener { bilan = null; page = 0; pageSites = 0; remplir(conteneur) }
        })
    }

    private var pageSites = 0

    /** AV8 : une carte par app (la plus active d'abord), une ligne par site ; toucher un site ouvre son détail. */
    private fun parAppEtSite(conteneur: LinearLayout, b: RegroupementFlux.Bilan) {
        val apps = RegroupementSites.depuis(b)
        val parPage = app.config.fluxGroupesParPage.coerceIn(1, 200)
        val pages = maxOf(1, (apps.size + parPage - 1) / parPage)
        pageSites = pageSites.coerceIn(0, pages - 1)
        conteneur.addView(texte(a.getString(R.string.aiv_sites_titre), 16f, true).apply { setPadding(0, px(14), 0, px(2)) })
        conteneur.addView(texte(a.getString(R.string.aiv_sites_aide), 12f, couleur = a.getColor(D.color.jv_texte_secondaire)))
        for (ap in apps.drop(pageSites * parPage).take(parPage)) {
            val c = carte()
            conteneur.addView(c)
            c.addView(texte(application(ap.paquet), 16f, true))
            c.addView(texte(a.resources.getQuantityString(R.plurals.aiv_sites_app_resume, ap.nombre, ap.nombre, ap.sites.size,
                taille(ap.tx), taille(ap.rx), heure.format(Date(ap.dernierUtcMs))), 13f, couleur = a.getColor(D.color.jv_texte_secondaire)))
            if (ap.paquet == null) c.addView(texte(a.getString(R.string.aiv_flux_det_non_identifiee), 12f, couleur = a.getColor(D.color.jv_texte_secondaire)))
            for (site in ap.sites.take(SITES_PAR_APP)) {
                val nom = if (site.estAdresse) a.getString(R.string.aiv_sites_adresse, site.nom) else site.nom
                val octets = if (site.mesures == 0) a.getString(R.string.aiv_flux_pas_mesure_court) else a.getString(R.string.aiv_sites_octets, taille(site.tx), taille(site.rx))
                val ligne = LinearLayout(a).apply {
                    orientation = LinearLayout.VERTICAL; minimumHeight = px(44); setPadding(0, px(8), 0, px(8))
                    isClickable = true; isFocusable = true
                    setOnClickListener { detail(RegroupementFlux.Groupe(ap.paquet, site.nom, site.protocoles.joinToString("/"), site.flux)) }
                }
                ligne.addView(texte(nom, 15f).apply { setTextColor(a.getColor(D.color.jv_action_texte)) })
                ligne.addView(texte(a.resources.getQuantityString(R.plurals.aiv_sites_site_resume, site.nombre, site.nombre, octets,
                    heure.format(Date(site.dernierUtcMs))) + if (site.ouverts > 0) a.getString(R.string.aiv_sites_ouverts, site.ouverts) else "",
                    13f, couleur = a.getColor(D.color.jv_texte_secondaire)))
                c.addView(ligne)
            }
            if (ap.sites.size > SITES_PAR_APP) c.addView(texte(a.getString(R.string.aiv_sites_autres, ap.sites.size - SITES_PAR_APP), 12f,
                couleur = a.getColor(D.color.jv_texte_secondaire)))
        }
        if (pages > 1) conteneur.addView(LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, px(8), 0, 0)
            addView(Button(a).apply {
                setText(R.string.aiv_precedent); isEnabled = pageSites > 0; alpha = if (isEnabled) 1f else 0.45f
                setOnClickListener { pageSites--; remplir(conteneur) }
            })
            addView(texte(a.getString(R.string.aiv_sites_page, pageSites + 1, pages), 13f).apply { setPadding(px(12), 0, px(12), 0) })
            addView(Button(a).apply {
                setText(R.string.aiv_suivant); isEnabled = pageSites < pages - 1; alpha = if (isEnabled) 1f else 0.45f
                setOnClickListener { pageSites++; remplir(conteneur) }
            })
        })
    }

    /** Taille lisible (o, Ko, Mo, Go selon la langue). */
    private fun taille(octets: Long): String {
        val t = RegroupementSites.taille(octets)
        val u = a.getString(when (t.unite) { 0 -> R.string.aiv_unite_o; 1 -> R.string.aiv_unite_ko; 2 -> R.string.aiv_unite_mo; else -> R.string.aiv_unite_go })
        return t.valeur + "\u00a0" + u
    }

    private fun application(paquet: String?) = if (paquet == null) a.getString(R.string.aiv_app_non_identifiee) else if (ti) paquet else nomApp(paquet)

    /** Somme des derniers cumuls des flux mesurés ; aucun flux mesuré = « pas encore mesuré ». */
    private fun octets(mesures: Int, total: Long): String = if (mesures == 0) a.getString(R.string.aiv_flux_pas_mesure_court) else total.toString()

    private fun detail(g: RegroupementFlux.Groupe) {
        val c = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(px(18), px(12), px(18), px(12)) }
        c.addView(texte(a.getString(R.string.aiv_flux_det_entete, application(g.paquet), g.paquet ?: "—", g.destination, g.protocole)))
        c.addView(texte(a.getString(R.string.aiv_flux_det_compte, g.nombre, g.mesures, g.ouverts)))
        if (g.paquet == null) c.addView(texte(a.getString(R.string.aiv_flux_det_non_identifiee)))
        for (f in g.flux.take(app.config.fluxGroupesParPage)) {
            c.addView(texte(a.getString(R.string.aiv_flux_det_ligne,
                if (ti) f.correlation else f.correlation.take(8) + "…",
                dateHeure.format(Date(f.premierUtcMs)),
                if (f.uid >= 0) f.uid.toString() else "—",
                f.tx?.toString() ?: a.getString(R.string.aiv_flux_pas_mesure_court),
                f.rx?.toString() ?: a.getString(R.string.aiv_flux_pas_mesure_court),
                if (f.ferme) (f.resultat ?: "ferme") else a.getString(R.string.aiv_flux_ouvert),
                f.evenements), 13f).apply { setPadding(0, px(6), 0, px(6)) })
        }
        if (g.flux.size > app.config.fluxGroupesParPage) c.addView(texte(a.getString(R.string.aiv_flux_det_autres, g.flux.size - app.config.fluxGroupesParPage), 12f))
        c.addView(texte(a.getString(R.string.aiv_flux_det_correlation), 12f, couleur = a.getColor(D.color.jv_texte_secondaire)))
        val b = AlertDialog.Builder(a).setTitle(R.string.aiv_flux_titre).setView(ScrollView(a).apply { addView(c) })
            .setNegativeButton(R.string.fen_fermer, null)
        g.paquet?.let { p ->
            b.setPositiveButton(R.string.aiv_reglages_android) { _, _ ->
                try {
                    a.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", p, null)))
                } catch (_: Exception) { }
            }
        }
        b.show()
    }

    private fun carte() = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(px(14), px(12), px(14), px(12))
        background = GradientDrawable().apply {
            setColor(a.getColor(D.color.jv_surface)); cornerRadius = px(12).toFloat(); setStroke(px(2), a.getColor(D.color.jv_bordure))
        }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(10) }
    }

    private fun texte(t: CharSequence, taille: Float = 14f, gras: Boolean = false, couleur: Int = a.getColor(D.color.jv_texte)) =
        TextView(a).apply {
            text = t; textSize = taille; setTextColor(couleur)
            if (gras) setTypeface(typeface, Typeface.BOLD)
            setPadding(0, px(2), 0, px(2))
        }

    private fun cellule(t: CharSequence, largeurDp: Int, entete: Boolean) = TextView(a).apply {
        layoutParams = LinearLayout.LayoutParams(px(largeurDp), LinearLayout.LayoutParams.WRAP_CONTENT)
        setPadding(px(6), 0, px(6), 0)
        text = t
        maxLines = if (entete) 1 else 3
        ellipsize = android.text.TextUtils.TruncateAt.END
        textSize = if (entete) 12f else 13f
        setTextColor(a.getColor(if (entete) D.color.jv_texte_secondaire else D.color.jv_texte))
    }
}

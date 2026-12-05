// EcranAnomalies.kt — page Anomalies (1.7.0) : tableau des groupes, détail d'une anomalie,
// remise à zéro de l'indicateur. Code neuf. Spec : AIV-PAGES-A-FINALISER-20261123.md §2 et
// AIV-MECANIQUES-2.3.15.md §6 bis (ce que montrait l'ancienne AIV).
//
// PRINCIPE : rien n'est inventé. Les événements reliés sont cherchés dans la mémoire tampon du
// téléphone ; ceux qui n'y sont plus (confirmés par OSS puis effacés après la grâce) sont dits
// tels quels. L'identité d'une alerte d'avant 1.7.0 n'a pas été relevée : on l'écrit.
// La remise à zéro retire seulement l'indicateur de la pastille : aucun dossier n'est supprimé.
package com.jaivu.aiv.ui

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.jaivu.aiv.AivApplication
import com.jaivu.aiv.R
import com.jaivu.aiv.coeur.AlerteCorrelation
import com.jaivu.aiv.coeur.ContratAppOps
import com.jaivu.aiv.coeur.Donnee
import com.jaivu.aiv.coeur.EvenementJournal
import com.jaivu.aiv.coeur.GroupeAnomalie
import com.jaivu.aiv.coeur.Gravite
import com.jaivu.aiv.coeur.MoteurCorrelation
import com.jaivu.aiv.coeur.RAISON_ACCES_SENSIBLE_RESEAU
import com.jaivu.aiv.coeur.RAISON_SEUIL_FLUX
import com.jaivu.aiv.coeur.RAISON_VOLUME_ENVOYE
import com.jaivu.aiv.coeur.RAISON_ECHECS_RESEAU
import com.jaivu.aiv.coeur.SujetFlux
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.jaivu.design.R as D

class EcranAnomalies(private val a: Activity, private val app: AivApplication, private val nomApp: (String) -> String) {

    /** Une ligne du tableau : un groupe, ou une alerte d'avant 1.7.0 (identité non relevée). */
    private class Ligne(val groupe: GroupeAnomalie, val historique: Boolean, val numeros: List<Long> = emptyList())

    private val d = a.resources.displayMetrics.density
    /** PA01 : les faits de PA03 dits en mots (même texte que la fenêtre de la pastille). */
    private val phrases = PhrasesAnomalie(a, nomApp)
    /** Tous les groupes de l'état : FaitsAnomalie.de en a besoin pour trouver le groupe précédent (identité). */
    private var tousGroupes: List<GroupeAnomalie> = emptyList()
    private fun px(v: Int) = (v * d).toInt()
    private val heure = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val dateHeure = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())

    /** Mémoire tampon indexée une seule fois par affichage (jamais dans le rafraîchissement). */
    private val tampon: List<EvenementJournal> by lazy {
        try { app.fileLocale.memoireTampon().map { it.evenement } } catch (_: Exception) { emptyList() }
    }
    private val parSeq: Map<Long, EvenementJournal> by lazy { tampon.associateBy { it.seq } }
    private val accesParPaquet: Map<String, List<Pair<EvenementJournal, com.jaivu.aiv.coeur.AccesAppOps>>> by lazy {
        tampon.mapNotNull { e -> ContratAppOps.lire(e.paquet, e.donnees[Donnee.APPOPS])?.let { e to it } }.groupBy { it.second.paquet }
    }

    private val colonnes = listOf(
        R.string.aiv_gcol_numero to 56, R.string.aiv_gcol_occ to 56, R.string.aiv_gcol_gravite to 96, R.string.aiv_gcol_detail to 76,
        R.string.aiv_gcol_sujet to 200, R.string.aiv_gcol_acces to 170, R.string.aiv_gcol_regle to 160,
        R.string.aiv_gcol_niveau to 48, R.string.aiv_gcol_heure to 86, R.string.aiv_gcol_application to 150
    )

    /**
     * Remplit la carte des groupes et rend les alertes cliquables. [zone] = la vue de l'écran.
     * [ouvrirNumero] : numéro d'anomalie à ouvrir tout de suite (venue de la fenêtre de la pastille, PA01).
     */
    fun remplir(zone: View, alertes: List<AlerteCorrelation>, groupes: List<GroupeAnomalie>, quandZero: () -> Unit, ouvrirNumero: Long? = null) {
        tousGroupes = groupes
        val lignes = lignes(alertes, groupes)
        zone.findViewById<TextView>(R.id.anomalies_groupes_resume).text = if (lignes.isEmpty())
            a.getString(R.string.aiv_groupes_aucun) else a.getString(R.string.aiv_groupes_resume, lignes.size)
        zone.findViewById<TextView>(R.id.anomalies_regles)?.text = a.getString(R.string.aiv_regles_actives,
            app.config.anomalieVolumeMib, (app.config.anomalieFenetreMs / 1000L).toInt(), app.config.anomalieEchecsSeuil,
            app.config.appopsRapprocheMs / 1000.0, app.config.appopsOpsSensibles.joinToString(", "))
        val tableau = zone.findViewById<LinearLayout>(R.id.anomalies_groupes)
        tableau.removeAllViews()
        if (lignes.isNotEmpty()) {
            tableau.addView(LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                setBackgroundColor(a.getColor(D.color.jv_fond_profond))
                setPadding(0, px(6), 0, px(6))
                for ((lib, l) in colonnes) addView(cellule(a.getString(lib), l, true))
            })
        }
        for (ligne in lignes) {
            val g = ligne.groupe
            val r = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                minimumHeight = px(44); setPadding(0, px(6), 0, px(6))
            }
            val valeurs = listOf(
                ligne.numeros.lastOrNull()?.toString() ?: TIRET, g.occurrences.toString(), gravite(g.gravite), a.getString(R.string.aiv_journal_ouvrir), sujet(g),
                accesRapproches(g), regle(g.regle), g.niveau ?: TIRET,
                if (g.dernierUtcMs > 0) heure.format(Date(g.dernierUtcMs)) else utcDe(g.dernierSeq)?.let { heure.format(Date(it)) } ?: TIRET,
                nomApp(g.paquet)
            )
            valeurs.forEachIndexed { n, v ->
                r.addView(cellule(v, colonnes[n].second, false).apply { if (n == 3) setTextColor(a.getColor(D.color.jv_action_texte)) })
            }
            r.setOnClickListener { ouvrir(ligne, quandZero) }
            tableau.addView(r)
            tableau.addView(View(a).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
                setBackgroundColor(a.getColor(D.color.jv_bordure))
            })
        }
        // 3 déc. : les constats du moteur croisés avec ADS (même horloge), sous le tableau d'AIV.
        val croises = try { app.importAds.stockage.groupes() } catch (_: Exception) { emptyList() }
        if (croises.isNotEmpty()) {
            tableau.addView(TextView(a).apply {
                text = a.getString(R.string.aiv_ads_constats_titre, croises.size); textSize = 15f
                setTypeface(typeface, android.graphics.Typeface.BOLD); setTextColor(a.getColor(D.color.jv_texte)); setPadding(px(6), px(16), px(6), px(6))
            })
            for (k in croises) tableau.addView(TextView(a).apply {
                text = a.getString(if (k.regle == com.jaivu.aiv.coeur.CorrelationAds.TRAFIC_HORS_AIV) R.string.aiv_ads_trafic_hors_aiv else R.string.aiv_ads_arret_app,
                    nomApp(k.paquet), k.n, heure.format(Date(k.dernierWall)))
                textSize = 13f; setTextColor(a.getColor(D.color.jv_texte)); setPadding(px(6), px(4), px(6), px(4))
            })
        }
        zone.findViewById<Button>(R.id.bouton_zero_anomalies).setOnClickListener { remettreAZero(); quandZero() }
        // Les alertes de la liste ouvrent le détail de leur groupe.
        val liste = zone.findViewById<LinearLayout>(R.id.liste_alertes)
        for (i in 0 until liste.childCount) {
            val v = liste.getChildAt(i)
            val alerte = v.tag as? AlerteCorrelation ?: continue
            val ligne = groupeDe(alerte, lignes) { it.groupe } ?: continue
            v.setOnClickListener { ouvrir(ligne, quandZero) }
            (v as? TextView)?.setTextColor(a.getColor(D.color.jv_action_texte))
        }
        // Ouverte depuis la pastille sur une anomalie précise : son détail s'ouvre tout de suite.
        if (ouvrirNumero != null && ouvrirNumero > 0L) lignes.firstOrNull { ouvrirNumero in it.numeros }?.let { ouvrir(it, quandZero) }
    }

    private fun lignes(alertes: List<AlerteCorrelation>, groupes: List<GroupeAnomalie>): List<Ligne> {
        val sortie = groupes.map { Ligne(it, false) }.toMutableList()
        // Alertes d'avant 1.7.0 : aucun groupe n'a été enregistré, l'identité n'a pas été relevée.
        for (al in alertes) {
            if (groupeDe(al, groupes) { it } != null) continue
            val utc = utcDe(al.seqDeclencheur) ?: 0L
            sortie += Ligne(GroupeAnomalie(al.raison, if (al.raison == RAISON_SEUIL_FLUX) Gravite.INFO else Gravite.AVERTISSEMENT,
                al.acteur, null, MoteurCorrelation.SUJET_SEUIL, 1, al.seqDeclencheur, al.seqDeclencheur, utc, utc, null,
                listOf(al.seqDeclencheur)), true)
        }
        // Numéros d'anomalie (1.7.2) : chaque alerte rattachée à son groupe.
        // Une alerte va à UN seul groupe (le même choix que pour l'ouvrir depuis la liste).
        val parLigne = HashMap<Ligne, MutableList<Long>>()
        for (al in alertes) {
            if (al.numero <= 0L) continue
            val l = groupeDe(al, sortie) { it.groupe } ?: continue
            parLigne.getOrPut(l) { ArrayList() } += al.numero
        }
        return sortie.map { l -> Ligne(l.groupe, l.historique, parLigne[l].orEmpty().sorted()) }
            .sortedByDescending { it.groupe.dernierSeq }
    }

    private fun utcDe(seq: Long): Long? = parSeq[seq]?.utcMillis

    /**
     * Le groupe de l'alerte : même app, même règle ; d'abord celui qui nomme le déclencheur
     * (premier numéro ou preuve), sinon celui dont la période le contient (volume et échecs
     * sonnent à chaque passage du seuil : un groupe porte alors plusieurs alertes).
     */
    private fun <T> groupeDe(al: AlerteCorrelation, liste: List<T>, g: (T) -> GroupeAnomalie): T? {
        val memes = liste.filter { g(it).paquet == al.acteur && g(it).regle == al.raison }
        return memes.firstOrNull { al.seqDeclencheur == g(it).premierSeq || al.seqDeclencheur in g(it).preuves }
            ?: memes.firstOrNull { al.seqDeclencheur in g(it).premierSeq..g(it).dernierSeq }
    }

    private fun gravite(g: String) = a.getString(when (g) {
        Gravite.INFO -> R.string.aiv_gravite_info
        Gravite.AVERTISSEMENT -> R.string.aiv_gravite_attention
        Gravite.ELEVEE -> R.string.aiv_gravite_elevee
        else -> R.string.aiv_gravite_critique
    })

    private fun regle(r: String) = when (r) {
        RAISON_SEUIL_FLUX -> a.getString(R.string.aiv_regle_seuil)
        RAISON_ACCES_SENSIBLE_RESEAU -> a.getString(R.string.aiv_regle_acces_sensible)
        RAISON_VOLUME_ENVOYE -> a.getString(R.string.aiv_regle_volume)
        RAISON_ECHECS_RESEAU -> a.getString(R.string.aiv_regle_echecs)
        else -> r
    }

    private fun sujet(g: GroupeAnomalie) = when {
        g.sujet == MoteurCorrelation.SUJET_SEUIL -> a.getString(R.string.aiv_sujet_evenements)
        g.regle == RAISON_VOLUME_ENVOYE && g.sujet == MoteurCorrelation.SUJET_VOLUME -> a.getString(R.string.aiv_sujet_envoi)
        else -> g.sujet
    }

    /** Instants d'un événement sur l'axe monotone : instants mesurés d'un flux, instant d'un accès, sinon l'écriture. */
    private fun instants(e: EvenementJournal): List<Long> {
        e.donnees[Donnee.FLUX]?.enObjet()?.let { f -> MoteurCorrelation.instantsMesures(f).takeIf { it.isNotEmpty() }?.let { return it } }
        ContratAppOps.lire(e.paquet, e.donnees[Donnee.APPOPS])?.let { return listOf(it.accesElapsedMs) }
        return listOf(e.elapsedMs)
    }

    /** Accès AppOps du même acteur à ± rapprochement des événements conservés du groupe. */
    private fun accesProches(g: GroupeAnomalie): List<com.jaivu.aiv.coeur.AccesAppOps>? {
        val preuves = g.preuves.mapNotNull { parSeq[it] }
        if (preuves.isEmpty()) return null
        val ecart = app.config.appopsRapprocheMs
        return accesParPaquet[g.paquet].orEmpty().filter { (ev, acc) ->
            acc.type == ContratAppOps.TYPE_ACCES && preuves.any { p -> p.bootId == ev.bootId && instants(p).any { kotlin.math.abs(it - acc.accesElapsedMs) <= ecart } }
        }.map { it.second }.distinctBy { it.cle() }
    }

    private fun accesRapproches(g: GroupeAnomalie): String {
        val vue = app.etatAppOps.vue(android.os.SystemClock.elapsedRealtime(), app.config.appopsPeriodeMs * app.config.appopsPeriodesInactif)
        if (!vue.dejaRecu) return a.getString(R.string.aiv_acces_non_releve)
        val l = accesProches(g) ?: return a.getString(R.string.aiv_acces_non_verifiable)
        if (l.isEmpty()) return a.getString(R.string.aiv_acces_aucun)
        return l.map { it.operation }.distinct().joinToString(", ") + " (" + l.size + ")"
    }

    // ---- Détail d'une anomalie ----------------------------------------------------------------

    /** La capture de l'anomalie : déchiffrée en mémoire seulement, montrée en petit, en grand au toucher. */
    private fun capture(c: LinearLayout, ligne: Ligne) {
        val captures = com.jaivu.aiv.capture.CapturesAnomalie
        if (!captures.accord(a)) { c.addView(texte(a.getString(R.string.aiv_captures_det_sans_accord), 13f, couleur = a.getColor(D.color.jv_texte_secondaire))); return }
        val numero = ligne.numeros.lastOrNull { n -> try { captures.existe(a, n) } catch (_: Exception) { false } }
        if (numero == null) { c.addView(texte(a.getString(R.string.aiv_captures_det_aucune), 13f, couleur = a.getColor(D.color.jv_texte_secondaire))); return }
        val image = android.widget.ImageView(a).apply {
            adjustViewBounds = true; scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(220))
            contentDescription = a.getString(R.string.aiv_captures_det_titre)
        }
        c.addView(image)
        val effacer = Button(a).apply { setText(R.string.aiv_captures_effacer) }
        c.addView(effacer)
        Thread {
            val bmp = try { captures.lire(a, numero) } catch (_: Exception) { null }
            a.runOnUiThread {
                if (bmp == null) { image.visibility = View.GONE; effacer.visibility = View.GONE; c.addView(texte(a.getString(R.string.aiv_captures_det_illisible), 13f)); return@runOnUiThread }
                image.setImageBitmap(bmp)
                image.setOnClickListener {
                    AlertDialog.Builder(a).setView(android.widget.ImageView(a).apply { setImageBitmap(bmp); adjustViewBounds = true })
                        .setNegativeButton(R.string.fen_fermer, null).show()
                }
                effacer.setOnClickListener {
                    try { captures.effacer(a, numero) } catch (_: Exception) { }
                    image.setImageDrawable(null); image.visibility = View.GONE; effacer.visibility = View.GONE
                    c.addView(texte(a.getString(R.string.aiv_captures_det_effacee), 13f))
                }
            }
        }.start()
    }

    private fun ouvrir(ligne: Ligne, quandZero: () -> Unit) {
        val contenu = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(px(18), px(12), px(18), px(12)) }
        val dialogue = AlertDialog.Builder(a)
            .setTitle(ligne.numeros.lastOrNull()?.let { a.getString(R.string.aiv_anomalie_titre_numero, it, regle(ligne.groupe.regle)) }
                ?: regle(ligne.groupe.regle))
            .setView(ScrollView(a).apply { addView(contenu) })
            .setNegativeButton(R.string.fen_fermer, null)
            .setPositiveButton(R.string.aiv_anomalie_zero_fermer) { _, _ -> remettreAZero(); quandZero() }
            .setNeutralButton(R.string.aiv_anomalie_technique) { _, _ -> technique(ligne.groupe) }
            .create()
        remplirDetail(contenu, ligne, 0)
        dialogue.show()
    }

    private fun remplirDetail(c: LinearLayout, ligne: Ligne, page: Int) {
        c.removeAllViews()
        val g = ligne.groupe
        fun titre(t: Int) = c.addView(texte(a.getString(t), 15f, true).apply { setPadding(0, px(12), 0, px(4)) })
        fun para(t: CharSequence) = c.addView(texte(t, 14f))

        para(a.getString(R.string.aiv_det_application, nomApp(g.paquet), g.paquet))
        val i = g.identite
        para(if (i == null) a.getString(if (ligne.historique) R.string.aiv_det_identite_ancienne else R.string.aiv_det_identite_absente)
            else a.getString(R.string.aiv_det_identite, i.uid, i.signataire?.take(16)?.plus("…") ?: a.getString(R.string.aiv_val_indisponible),
                i.versionCode, if (i.premiereInstallMs > 0) dateHeure.format(Date(i.premiereInstallMs)) else TIRET))
        para(a.getString(R.string.aiv_det_resume, gravite(g.gravite), g.occurrences, g.niveau ?: TIRET, sujet(g)))
        if (ligne.numeros.size > 1) para(a.getString(R.string.aiv_det_numeros, ligne.numeros.joinToString(", ")))

        // PA01 : ce qui s'est passé, en mots, tiré des faits du moteur (PA03) ; un fait manquant est dit « inconnu ».
        titre(R.string.aiv_faits_titre)
        for (ph in phrases.phrases(com.jaivu.aiv.coeur.FaitsAnomalie.de(g, tousGroupes))) para(ph)

        // c) du n° 8833 : la capture d'écran prise à la naissance de l'anomalie (chiffrée, sur le téléphone, 30 jours).
        titre(R.string.aiv_captures_det_titre)
        capture(c, ligne)

        titre(R.string.aiv_det_periode)
        val debut = if (g.premierUtcMs > 0) dateHeure.format(Date(g.premierUtcMs)) else TIRET
        val fin = if (g.dernierUtcMs > 0) dateHeure.format(Date(g.dernierUtcMs)) else TIRET
        para(a.getString(R.string.aiv_det_periode_valeur, debut, fin, g.premierSeq, g.dernierSeq))

        titre(R.string.aiv_det_pourquoi)
        para(when (g.regle) {
            RAISON_SEUIL_FLUX -> a.getString(R.string.aiv_pourquoi_seuil, nomApp(g.paquet), app.config.correlationSeuilAlerte)
            RAISON_ACCES_SENSIBLE_RESEAU -> a.getString(R.string.aiv_pourquoi_acces, nomApp(g.paquet), app.config.appopsRapprocheMs / 1000.0)
            RAISON_VOLUME_ENVOYE -> a.getString(R.string.aiv_pourquoi_volume, nomApp(g.paquet), app.config.anomalieVolumeMib, (app.config.anomalieFenetreMs / 1000L).toInt())
            RAISON_ECHECS_RESEAU -> a.getString(R.string.aiv_pourquoi_echecs, nomApp(g.paquet), app.config.anomalieEchecsSeuil, (app.config.anomalieFenetreMs / 1000L).toInt())
            else -> a.getString(R.string.aiv_pourquoi_inconnue, g.regle)
        })

        // 3 déc. : ce qu'ADS a vu à ± 60 s du dernier moment de l'anomalie (même démarrage, même horloge monotone).
        titre(R.string.aiv_ads_autour_titre)
        para(try {
            val e = parSeq[g.dernierSeq]
            val ici = app.importAds
            if (e == null || e.bootId != app.horloge.demarrage()) a.getString(R.string.aiv_ads_autour_inconnu)
            else ici.stockage.autour(ici.bootFamille(), e.elapsedMs, 60_000L).let { m ->
                if (m.isEmpty()) a.getString(R.string.aiv_ads_autour_rien) else m.entries.joinToString(" · ") { "${it.key} : ${it.value}" }
            }
        } catch (_: Exception) { a.getString(R.string.aiv_ads_autour_inconnu) })

        titre(R.string.aiv_det_moments)
        for (s in g.preuves) para(resumeEvenement(s, parSeq[s]))

        // Trois colonnes : ÉTABLI / CORRÉLÉ / INCONNU.
        val (etabli, correle, inconnu) = when (g.regle) {
            RAISON_SEUIL_FLUX -> Triple(R.string.aiv_etabli_seuil, R.string.aiv_correle_seuil, R.string.aiv_inconnu_seuil)
            RAISON_ACCES_SENSIBLE_RESEAU -> Triple(R.string.aiv_etabli_acces, R.string.aiv_correle_acces, R.string.aiv_inconnu_acces)
            RAISON_VOLUME_ENVOYE -> Triple(R.string.aiv_etabli_volume, R.string.aiv_correle_volume, R.string.aiv_inconnu_volume)
            RAISON_ECHECS_RESEAU -> Triple(R.string.aiv_etabli_echecs, R.string.aiv_correle_echecs, R.string.aiv_inconnu_echecs)
            else -> Triple(R.string.aiv_etabli_autre, R.string.aiv_correle_autre, R.string.aiv_inconnu_autre)
        }
        c.addView(LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, px(12), 0, 0)
            for ((t, x) in listOf(R.string.aiv_col_etabli to etabli, R.string.aiv_col_correle to correle, R.string.aiv_col_inconnu to inconnu)) {
                addView(LinearLayout(a).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = px(6) }
                    addView(texte(a.getString(t), 13f, true))
                    addView(texte(a.getString(x), 13f))
                })
            }
        })

        titre(R.string.aiv_det_acces)
        para(accesRapproches(g))

        // Événements reliés, paginés.
        val relies = relies(g)
        val parPage = app.config.anomaliesEvenementsParPage
        val pages = maxOf(1, (relies.size + parPage - 1) / parPage)
        val p = page.coerceIn(0, pages - 1)
        val tranche = relies.drop(p * parPage).take(parPage)
        c.addView(texte(if (relies.isEmpty()) a.getString(R.string.aiv_det_relies_aucun)
            else a.getString(R.string.aiv_det_relies, p * parPage + 1, p * parPage + tranche.size, relies.size), 15f, true).apply { setPadding(0, px(12), 0, px(4)) })
        para(a.getString(R.string.aiv_det_relies_portee, app.config.appopsPeriodeMs / 1000))
        for (e in tranche) {
            para(resumeEvenement(e.seq, e))
            if (dejaObserve(e)) c.addView(texte(a.getString(R.string.aiv_det_deja_observe), 12f, couleur = a.getColor(D.color.jv_texte_secondaire)))
        }
        if (pages > 1) c.addView(LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(Button(a).apply {
                setText(R.string.aiv_precedent); isEnabled = p > 0; alpha = if (isEnabled) 1f else 0.45f
                setOnClickListener { remplirDetail(c, ligne, p - 1) }
            })
            addView(texte(a.getString(R.string.aiv_journal_page, p + 1, pages), 13f).apply { setPadding(px(12), 0, px(12), 0) })
            addView(Button(a).apply {
                setText(R.string.aiv_suivant); isEnabled = p < pages - 1; alpha = if (isEnabled) 1f else 0.45f
                setOnClickListener { remplirDetail(c, ligne, p + 1) }
            })
        })

        titre(R.string.aiv_det_image)
        para(a.getString(R.string.aiv_det_image_aucune))
        c.addView(texte(a.getString(R.string.aiv_anomalie_zero_aide), 12f, couleur = a.getColor(D.color.jv_texte_secondaire)).apply { setPadding(0, px(12), 0, 0) })
    }

    /** Événements reliés : même app, pendant la période du groupe, ou à ± une période de relevé du constat (même démarrage). */
    private fun relies(g: GroupeAnomalie): List<EvenementJournal> {
        val ancres = g.preuves.mapNotNull { parSeq[it] }
        val fenetre = app.config.appopsPeriodeMs
        return tampon.filter { e ->
            e.paquet == g.paquet && (e.seq in g.premierSeq..g.dernierSeq || e.seq in g.preuves ||
                ancres.any { it.bootId == e.bootId && kotlin.math.abs(it.elapsedMs - e.elapsedMs) <= fenetre })
        }.sortedBy { it.seq }
    }

    /** « Déjà observé pour cette version » : même app, même version, même destination, plus tôt dans la mémoire tampon. */
    private fun dejaObserve(e: EvenementJournal): Boolean {
        val f = e.donnees[Donnee.FLUX]?.enObjet() ?: return false
        val version = f["app_identity"]?.enObjet()?.get("version_code")?.enEntier() ?: return false
        val dest = SujetFlux.destination(f)
        return tampon.any { x ->
            x.seq < e.seq && x.paquet == e.paquet && x.donnees[Donnee.FLUX]?.enObjet()?.let { fx ->
                fx["app_identity"]?.enObjet()?.get("version_code")?.enEntier() == version && SujetFlux.destination(fx) == dest &&
                    fx["flow_correlation_id"]?.enTexte() != f["flow_correlation_id"]?.enTexte()
            } == true
        }
    }

    private fun resumeEvenement(seq: Long, e: EvenementJournal?): String {
        if (e == null) return a.getString(R.string.aiv_det_evenement_absent, seq)
        val quoi = StringBuilder(e.evenement.replace('_', ' '))
        e.donnees[Donnee.FLUX]?.enObjet()?.let { f ->
            quoi.append(" · ").append(SujetFlux.destination(f))
            val tx = f["tx_bytes"]?.enEntier(); val rx = f["rx_bytes"]?.enEntier()
            if (tx != null || rx != null) quoi.append(" · ↑ ").append(tx ?: TIRET).append(" / ↓ ").append(rx ?: TIRET)
        }
        ContratAppOps.lire(e.paquet, e.donnees[Donnee.APPOPS])?.let { acc ->
            quoi.append(" · ").append(acc.operation).append(' ').append(acc.type).append(" · ").append(acc.etatApp)
        }
        return a.getString(R.string.aiv_det_evenement, seq, dateHeure.format(Date(e.utcMillis)), quoi.toString())
    }

    /** « Détails techniques » : le groupe tel qu'il est gardé par le moteur. */
    private fun technique(g: GroupeAnomalie) {
        val t = TextView(a).apply {
            text = g.toString()
            setTextIsSelectable(true); typeface = Typeface.MONOSPACE; textSize = 12f
            setPadding(px(16), px(16), px(16), px(16))
        }
        AlertDialog.Builder(a).setTitle(R.string.aiv_anomalie_technique).setView(ScrollView(a).apply { addView(t) })
            .setNegativeButton(R.string.fen_fermer, null).show()
    }

    /**
     * Remise à zéro de l'indicateur : les alertes présentes deviennent vues et sortent du compte
     * de la pastille. Toute nouvelle alerte restera visible. Aucun dossier n'est supprimé.
     */
    private fun remettreAZero() {
        val plusRecente = try { app.etatCorrelation().alertes.maxOfOrNull { it.seqDeclencheur } } catch (_: Exception) { null } ?: return
        com.jaivu.aiv.pastille.ServicePastille.prefsPastille(a).edit()
            .putLong(com.jaivu.aiv.pastille.ServicePastille.CLE_ALERTE_VUE, plusRecente)
            .putLong(com.jaivu.aiv.pastille.ServicePastille.CLE_ALERTE_ZERO, plusRecente).commit()
        com.jaivu.aiv.pastille.ServicePastille.rafraichirMaintenant()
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

    private companion object {
        const val TIRET = "—"
    }
}

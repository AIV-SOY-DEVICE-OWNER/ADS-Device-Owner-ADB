package com.jaivu.ads.ui

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.content.Context
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.TextView
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.jaivu.ads.AdsApplication
import com.jaivu.ads.R
import com.jaivu.ads.core.etat.Couleur
import com.jaivu.ads.etat.EtatsAds

/**
 * Petits outils d'interface JAIVU, communs aux écrans d'ADS (et, plus tard, aux quatre apps).
 * Uniquement de l'affichage : aucune décision de sécurité ne vit ici.
 */
object Jv {

    /** Opacité d'un contrôle désactivé (design 5.5) : 45 %, jamais une autre couleur. */
    private const val OPACITE_DESACTIVE = 0.45f

    enum class Signe(val dessin: Int) {
        OK(R.drawable.jv_signe_ok),
        ATTENTION(R.drawable.jv_signe_attention),
        GRAVE(R.drawable.jv_signe_grave),
        NEUTRE(R.drawable.jv_signe_neutre)
    }

    /**
     * Marges système (horloge en haut, barre de navigation en bas) : l'app dessine sous les
     * barres depuis Android 15, donc chaque écran pose ces marges lui-même.
     */
    fun marges(racine: View, vararg cibles: View) {
        ViewCompat.setOnApplyWindowInsetsListener(racine) { _, insets ->
            val b: Insets = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            for (cible in cibles) cible.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(racine)
    }

    /** Une Pastille (5.6) : deux ou trois mots, et un signe qui seul porte la couleur de l'état. */
    fun pastille(vue: TextView, texte: CharSequence, signe: Signe?) {
        vue.text = texte
        vue.setCompoundDrawablesRelativeWithIntrinsicBounds(signe?.dessin ?: 0, 0, 0, 0)
    }

    // ── 1.7.0 : le voyant d'état (cadre claude.ai du 26 nov.), le même partout ─────────────

    /** Couleur du point : jv_ok, jv_attention, jv_action, jv_grave (jetons du module). */
    fun couleurPoint(context: Context, couleur: Couleur): Int = context.getColor(when (couleur) {
        Couleur.VERT -> com.jaivu.design.R.color.jv_ok
        Couleur.JAUNE -> com.jaivu.design.R.color.jv_attention
        Couleur.ORANGE -> com.jaivu.design.R.color.jv_action
        Couleur.ROUGE -> com.jaivu.design.R.color.jv_grave
    })

    /** Fond teinté d'une ligne en défaut (fenêtre des états). */
    fun couleurFond(context: Context, couleur: Couleur): Int = context.getColor(when (couleur) {
        Couleur.VERT -> com.jaivu.design.R.color.jv_ok_fond
        Couleur.JAUNE, Couleur.ORANGE -> com.jaivu.design.R.color.jv_attention_fond
        Couleur.ROUGE -> com.jaivu.design.R.color.jv_grave_fond
    })

    private var largeurVoyant = 0
    private var largeurLangue = ""

    /**
     * Largeur UNIQUE de tous les voyants : la plus longue des valeurs « Actif »/« Inactif »
     * accordées (catalogue), + point, écart et marges. Ainsi les points tombent les uns sous les
     * autres dans une même colonne, quel que soit le mot (règle d'Erick du 26 nov.).
     */
    private fun largeur(vue: TextView): Int {
        val langue = EtatsAds.langue(vue.context)
        if (largeurVoyant > 0 && largeurLangue == langue) return largeurVoyant
        val cat = EtatsAds.catalogue(vue.context)
        val mots = if (cat == null) listOf("Inactives") else
            (cat.motsActif.values + cat.motsInactif.values).map { it.en(langue) }
        val p = android.graphics.Paint().apply { textSize = vue.textSize; typeface = vue.typeface }
        val texte = mots.maxOf { p.measureText(it) }
        val d = vue.resources.displayMetrics.density
        largeurVoyant = kotlin.math.ceil(texte + (14 + 14 + 12 + 8 + 2) * d).toInt()
        largeurLangue = langue
        return largeurVoyant
    }

    /**
     * Pose un voyant : point de couleur + un mot (« Actif » si vert, « Inactif » sinon, accordé au
     * [genre] de la ligne). Couleur inconnue = jaune (jamais un vert sans preuve). Un toucher ouvre
     * la fenêtre des états, sauf [ouvrir] = false (la fenêtre elle-même).
     */
    fun voyant(vue: TextView, couleur: Couleur?, genre: String = "m", ouvrir: Boolean = true) {
        val c = couleur ?: Couleur.JAUNE
        val cat = EtatsAds.catalogue(vue.context)
        val langue = EtatsAds.langue(vue.context)
        vue.text = cat?.mot(c, genre)?.en(langue) ?: vue.context.getString(R.string.ads_voyant_inactif)
        val point = vue.context.getDrawable(R.drawable.ads_voyant_point)?.mutate()
        point?.setTint(couleurPoint(vue.context, c))
        vue.setCompoundDrawablesRelativeWithIntrinsicBounds(point, null, null, null)
        val l = largeur(vue)
        vue.minWidth = l; vue.maxWidth = l; vue.width = l
        vue.contentDescription = vue.text
        if (ouvrir) vue.setOnClickListener {
            it.context.startActivity(android.content.Intent(it.context, EtatsActivity::class.java))
        }
    }

    /**
     * Pastille d'une app (décision d'Erick, 26 nov. 2026) : un point et un seul mot. « Opérationnel »
     * seulement si tout est vert ; sinon « Attention », avec la couleur de la pire cause. Rien de
     * mesuré ([couleur] null) = « Attention » : jamais un vert sans preuve. Un toucher ouvre la
     * fenêtre qui dit ce qui cloche.
     */
    fun pastilleApp(vue: TextView, couleur: Couleur?) {
        val c = couleur ?: Couleur.JAUNE
        vue.setText(if (c == Couleur.VERT) R.string.ads_pastille_ok else R.string.ads_pastille_attention)
        val point = vue.context.getDrawable(R.drawable.ads_voyant_point)?.mutate()
        point?.setTint(couleurPoint(vue.context, c))
        vue.setCompoundDrawablesRelativeWithIntrinsicBounds(point, null, null, null)
        vue.contentDescription = vue.text
        vue.setOnClickListener {
            it.context.startActivity(android.content.Intent(it.context, EtatsActivity::class.java))
        }
    }

    /** Crée un voyant (pour les lignes construites par le code). */
    fun nouveauVoyant(context: Context): TextView =
        TextView(context).apply {
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = (8 * context.resources.displayMetrics.density).toInt() }
            setBackgroundResource(R.drawable.ads_voyant)
            minHeight = (36 * context.resources.displayMetrics.density).toInt()
            gravity = android.view.Gravity.CENTER_VERTICAL
            val p = (14 * context.resources.displayMetrics.density).toInt()
            setPaddingRelative(p, 0, p, 0)
            compoundDrawablePadding = (8 * context.resources.displayMetrics.density).toInt()
            textSize = 16f
            setTextColor(context.getColor(com.jaivu.design.R.color.jv_texte))
            isSingleLine = true
        }

    /**
     * Ligne du panneau avec voyant : enveloppe la ligne [ligne] (texte à gauche, place restante,
     * 2 lignes au plus puis « … ») et ajoute le voyant à droite, dans la colonne commune.
     * Rend le voyant. Appelé une fois par ligne.
     */
    fun envelopperLigne(ligne: TextView): TextView {
        val parent = ligne.parent as android.view.ViewGroup
        val index = parent.indexOfChild(ligne)
        val lp = ligne.layoutParams
        parent.removeViewAt(index)
        val rangee = android.widget.LinearLayout(ligne.context).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            minimumHeight = (52 * ligne.resources.displayMetrics.density).toInt()
        }
        parent.addView(rangee, index, android.view.ViewGroup.MarginLayoutParams(lp.width.takeIf { it != 0 } ?: android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            if (lp is android.view.ViewGroup.MarginLayoutParams) setMargins(lp.leftMargin, lp.topMargin, lp.rightMargin, lp.bottomMargin)
        })
        ligne.maxLines = 2
        ligne.ellipsize = android.text.TextUtils.TruncateAt.END
        ligne.isSingleLine = false
        ligne.maxLines = 2
        rangee.addView(ligne, android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val v = nouveauVoyant(ligne.context)
        rangee.addView(v)
        return v
    }

    /** Bouton principal ou secondaire (5.5) : un seul bouton orange par écran. */
    fun bouton(b: Button, principal: Boolean) {
        b.setBackgroundResource(
            if (principal) R.drawable.jv_bouton_principal else R.drawable.jv_bouton_secondaire
        )
        b.setTextColor(
            if (principal) couleurTheme(b.context, R.attr.jvSurAction)
            else b.context.getColor(com.jaivu.design.R.color.jv_info)
        )
    }

    /** Couleur portée par le thème de l'écran (la couleur d'action choisie dans Réglages). */
    fun couleurTheme(context: Context, attribut: Int): Int {
        val v = TypedValue()
        context.theme.resolveAttribute(attribut, v, true)
        return if (v.resourceId != 0) context.getColor(v.resourceId) else v.data
    }

    /** Marque posée par les styles `jv_valeur` et `jv_journal`. */
    private const val MARQUE_CHASSE_FIXE = "jv_chasse_fixe"

    /**
     * Police à chasse fixe DU SYSTÈME (aucune police embarquée). Certains téléphones remplacent la
     * famille « monospace » par la police choisie dans leurs réglages : on prend donc le fichier
     * de police du système dont le nom dit « Mono », et à défaut la famille standard.
     */
    private val chasseFixe: Typeface by lazy {
        try {
            val fichier = android.graphics.fonts.SystemFonts.getAvailableFonts()
                .mapNotNull { it.file }
                .filter { it.name.contains("Mono", ignoreCase = true) }
                // De préférence une police sans empattements (plus nette pour des codes).
                .minWithOrNull(compareBy({ !it.name.contains("Sans", ignoreCase = true) }, { it.name }))
            if (fichier != null) Typeface.createFromFile(fichier) else Typeface.MONOSPACE
        } catch (_: Exception) {
            Typeface.MONOSPACE
        }
    }

    fun chasseFixe(vue: TextView) {
        vue.typeface = chasseFixe
    }

    /** Applique la chasse fixe à toutes les valeurs d'un écran (vues marquées par leur style). */
    fun chasseFixePartout(racine: View) {
        if (racine is TextView && racine.tag == MARQUE_CHASSE_FIXE) racine.typeface = chasseFixe
        if (racine is ViewGroup) {
            for (i in 0 until racine.childCount) chasseFixePartout(racine.getChildAt(i))
        }
    }

    enum class Reseau(val mot: Int) {
        WIFI(R.string.jv_reseau_wifi),
        CELLULAIRE(R.string.jv_reseau_cellulaire),
        AUTRE(R.string.jv_reseau_autre),
        AUCUN(R.string.jv_reseau_aucun)
    }

    /** Type du réseau actif (7.1) : « Wi-Fi », « Cellulaire », « Aucun ». Lecture seule. */
    fun reseau(context: Context): Reseau = try {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        when {
            caps == null -> Reseau.AUCUN
            // Un tunnel local (VPN) roule sur un vrai réseau : on dit lequel.
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Reseau.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Reseau.CELLULAIRE
            else -> Reseau.AUTRE
        }
    } catch (_: Exception) {
        Reseau.AUCUN
    }

    /** Active ou désactive un contrôle : 45 % d'opacité quand il ne peut pas servir. */
    fun actif(vue: View, actif: Boolean) {
        vue.isEnabled = actif
        vue.alpha = if (actif) 1f else OPACITE_DESACTIVE
    }

    /** Sélecteur (5.7) : le segment choisi est inversé, les autres sans fond. */
    fun selecteur(segments: List<TextView>, choisi: Int) {
        segments.forEachIndexed { i, s ->
            if (i == choisi) {
                s.setBackgroundResource(R.drawable.jv_segment_choisi)
                s.setTextColor(s.context.getColor(com.jaivu.design.R.color.jv_fond))
            } else {
                s.background = null
                s.setTextColor(s.context.getColor(com.jaivu.design.R.color.jv_texte_secondaire))
            }
            s.isSelected = i == choisi
        }
    }

    /** Ligne de menu courante du panneau (5.9) : fond sélection, mot en gras, pictogramme info. */
    fun ligneCourante(ligne: TextView) {
        ligne.setBackgroundResource(R.drawable.jv_ligne_courante)
        ligne.typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        ligne.compoundDrawableTintList = ColorStateList.valueOf(ligne.context.getColor(com.jaivu.design.R.color.jv_info))
    }

    /** BarreHaut d'un écran secondaire : retour, titre, voyant d'état d'ADS (1.7.0 : plus « Hors ligne »). */
    fun barreRetour(activity: Activity, titre: Int) {
        chasseFixePartout(activity.findViewById(android.R.id.content))
        activity.findViewById<TextView>(R.id.barre_titre).setText(titre)
        activity.findViewById<ImageButton>(R.id.barre_retour).setOnClickListener { activity.finish() }
        pastilleApp(activity.findViewById(R.id.barre_pastille), EtatsAds.couleurApp(activity))
    }

    /**
     * Feuille du bas (5.11) : le détail d'une ligne, chaque valeur au complet, sans coupe.
     */
    fun feuille(activity: Activity, titre: Int, paires: List<Pair<Int, String>>) {
        val d = Dialog(activity, R.style.jv_FeuilleBas)
        d.setContentView(R.layout.jv_feuille)
        d.window?.setGravity(android.view.Gravity.BOTTOM)
        d.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        d.findViewById<TextView>(R.id.feuille_titre).setText(titre)
        val liste = d.findViewById<ViewGroup>(R.id.feuille_paires)
        for ((libelle, valeur) in paires) {
            val vue = activity.layoutInflater.inflate(R.layout.jv_paire, liste, false)
            vue.findViewById<TextView>(R.id.paire_libelle).setText(libelle)
            vue.findViewById<TextView>(R.id.paire_valeur).apply {
                text = valeur
                chasseFixe(this)
            }
            liste.addView(vue)
        }
        d.findViewById<Button>(R.id.feuille_fermer).setOnClickListener { d.dismiss() }
        d.show()
    }

    /** Heure au millième, dans la langue du téléphone (affichage seulement, heure indicative). */
    fun heure(wallMs: Long): String = try {
        java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
            .withZone(java.time.ZoneId.systemDefault())
            .format(java.time.Instant.ofEpochMilli(wallMs))
    } catch (_: Exception) {
        ""
    }

    /** Mot clair d'un code (`prefixe` + code en minuscules), ou null s'il n'en a pas encore. */
    fun motClair(context: Context, prefixe: String, code: String): String? {
        val id = context.resources.getIdentifier(
            prefixe + code.lowercase(java.util.Locale.ROOT), "string", context.packageName
        )
        return if (id != 0) context.getString(id) else null
    }

    /**
     * Fenêtre de confirmation (5.10) : toute action qui coupe ou efface passe par elle.
     * « Annuler » d'abord, puis le bouton grave qui reprend le nom de l'action.
     */
    fun confirmer(activity: Activity, titre: Int, texte: Int, action: Int, siOui: () -> Unit) {
        val d = Dialog(activity, R.style.jv_Fenetre)
        d.setContentView(R.layout.jv_confirmation)
        d.findViewById<TextView>(R.id.confirmation_titre).setText(titre)
        d.findViewById<TextView>(R.id.confirmation_texte).setText(texte)
        d.findViewById<Button>(R.id.confirmation_annuler).setOnClickListener { d.dismiss() }
        d.findViewById<Button>(R.id.confirmation_action).apply {
            setText(action)
            setOnClickListener {
                d.dismiss()
                siOui()
            }
        }
        d.show()
    }

    /**
     * Colonnes à largeur réglable d'un Tableau (5.13). Pose les en-têtes dans [rangee], chacun avec
     * sa poignée : on la glisse pour élargir ou rétrécir, deux touchers rapides rendent la largeur
     * d'origine. [surLargeur] est appelé à chaque changement (colonne, largeur en pixels).
     */
    fun entetesReglables(
        activity: android.app.Activity,
        rangee: android.view.ViewGroup,
        titres: IntArray,
        largeurs: IntArray,
        surLargeur: (Int, Int) -> Unit
    ) {
        rangee.removeAllViews()
        val origine = largeurs.copyOf()
        val mini = activity.resources.getDimensionPixelSize(com.jaivu.design.R.dimen.jv_col_min)
        for (col in titres.indices) {
            val entete = activity.layoutInflater.inflate(com.jaivu.ads.R.layout.jv_entete_tableau, rangee, false)
            entete.layoutParams.width = largeurs[col]
            entete.findViewById<TextView>(com.jaivu.ads.R.id.entete_texte).setText(titres[col])
            val poignee = entete.findViewById<View>(com.jaivu.ads.R.id.entete_poignee)
            val trait = entete.findViewById<View>(com.jaivu.ads.R.id.entete_trait)
            var departX = 0f
            var departLargeur = 0
            var bouge = false
            var dernierToucher = 0L
            fun poser(largeur: Int) {
                largeurs[col] = largeur
                entete.layoutParams.width = largeur
                entete.requestLayout()
                surLargeur(col, largeur)
            }
            entete.findViewById<View>(com.jaivu.ads.R.id.entete_zone).setOnTouchListener { zone, e ->
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        // Le tableau ne doit pas glisser pendant qu'on règle une colonne.
                        zone.parent.requestDisallowInterceptTouchEvent(true)
                        departX = e.rawX
                        departLargeur = largeurs[col]
                        bouge = false
                        poignee.isActivated = true
                        trait.visibility = View.VISIBLE
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        val ecart = (e.rawX - departX).toInt()
                        if (kotlin.math.abs(ecart) > android.view.ViewConfiguration.get(activity).scaledTouchSlop) bouge = true
                        if (bouge) poser(maxOf(mini, departLargeur + ecart))
                    }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                        poignee.isActivated = false
                        trait.visibility = View.GONE
                        if (!bouge && e.actionMasked == android.view.MotionEvent.ACTION_UP) {
                            val maintenant = android.os.SystemClock.uptimeMillis()
                            if (maintenant - dernierToucher <= android.view.ViewConfiguration.getDoubleTapTimeout()) {
                                poser(origine[col])
                                dernierToucher = 0L
                            } else {
                                dernierToucher = maintenant
                            }
                        }
                    }
                }
                true
            }
            rangee.addView(entete)
        }
    }

    /** Une durée en mots courts, dans la langue d'Android. */
    fun duree(context: Context, ms: Long): String {
        val total = kotlin.math.abs(ms) / 1000L
        val j = total / 86_400L
        val h = (total % 86_400L) / 3_600L
        val m = (total % 3_600L) / 60L
        return when {
            j > 0L -> context.getString(R.string.jv_duree_jours, j, h, m)
            h > 0L -> context.getString(R.string.jv_duree_heures, h, m)
            m > 0L -> context.getString(R.string.jv_duree_minutes, m)
            else -> context.getString(R.string.jv_duree_secondes, total)
        }
    }

    /** Codes dont le nombre est un temps en millisecondes. */
    private val CODES_DUREE = setOf("TRIO_PROTECTED", "PEDIGREE_UPLOADED", "CLOCK_JUMP")

    /**
     * Ce que veut dire le nombre porté par un code, en mots (colonne « Détail » du Tableau).
     * Chaque code a sa phrase dans le fichier de textes ; sans phrase, on montre le nombre.
     */
    fun detailValeur(context: Context, prefixe: String, code: String, valeur: Long?): String {
        if (valeur == null) return ""
        val id = context.resources.getIdentifier(prefixe + code.lowercase(), "string", context.packageName)
        if (id == 0) return valeur.toString()
        return if (code in CODES_DUREE) context.getString(id, duree(context, valeur)) else context.getString(id, valeur)
    }
}

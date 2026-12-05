package com.jaivu.aiv.pastille

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.widget.TextView
import com.jaivu.aiv.AivApplication
import com.jaivu.aiv.ui.EtatPublie
import com.jaivu.aiv.ui.EcranPrincipal
import com.jaivu.aiv.coeur.EtatGestePastille
import com.jaivu.aiv.coeur.GestePastille
import com.jaivu.aiv.coeur.PointPastille
import com.jaivu.aiv.coeur.PositionPastille

/**
 * La pastille d'AIV, posée par-dessus les autres apps (fenêtre d'accessibilité).
 *
 * Déplacement (voulu par Erick, 21 nov.) :
 *   - appui long de 2 secondes : la pastille devient déplaçable ;
 *   - on la glisse n'importe où à l'écran, elle reste entière à l'écran ;
 *   - au lever du doigt, la place est enregistrée et devient la place par défaut.
 *     Elle est rangée dans le stockage protégé de l'appareil : elle est relue dès le
 *     redémarrage, avant même le premier déverrouillage.
 *
 * Par défaut (rien d'enregistré) : bord gauche, loin du coin haut-droit où les apps ont
 * leurs trois petits points et leurs boutons.
 *
 * Affichage (comme l'ancienne AIV, demande d'Erick du 22 nov.) : « ● AIV », point vert si le
 * VPN est établi (gris sinon) ; un second point orange « #N » s'ajoute quand une alerte de
 * corrélation n'a pas encore été vue (N = numéro de l'événement déclencheur de la plus
 * récente). Un appui court ouvre l'écran Anomalies, ce qui marque les alertes comme vues.
 *
 * Collecte : PAS ENCORE BRANCHÉE ici. Les événements iront au RepartiteurPastille quand son
 * secours SQLite existera ; d'ici là on n'en prend aucun, pour n'en perdre aucun.
 * Aucun texte d'écran n'est lu.
 */
class ServicePastille : AccessibilityService() {

    private var vue: TextView? = null
    private val fond = android.os.HandlerThread("aiv-pastille").apply { start() }
    private val lecteur = Handler(fond.looper)
    private var dernierTexte: String? = null
    /** Index du point orange dans le texte de la pastille (-1 : pas d'alerte affichée). */
    private var debutOrange = -1
    private var cadre: View? = null
    private var params: WindowManager.LayoutParams? = null
    private val principal = Handler(Looper.getMainLooper())
    /** Contexte de la bulle : mode sombre/clair et taille du texte communs JAIVU (Apparence). */
    private var bulle: Context = this
    private var echelleBulle = 1f
    private var apparenceBulle = ""

    /** Apparence commune lue sans risque (avant le premier déverrouillage, elle n'est pas lisible : sombre, normal). */
    private fun signatureApparence(): String = runCatching {
        "${com.jaivu.design.commun.Apparence.sombre(this)}/${com.jaivu.design.commun.Apparence.echelle(this)}"
    }.getOrDefault("true/1.0")

    private fun preparerBulle() {
        apparenceBulle = signatureApparence()
        bulle = runCatching { com.jaivu.design.commun.Apparence.contexteBulle(this) }.getOrDefault(this)
        echelleBulle = runCatching { com.jaivu.design.commun.Apparence.echelle(this) }.getOrDefault(1f)
    }

    /** Apparence ou taille changée (dans AIV, ADS, ou une autre app avec « Appliquer partout ») : la bulle est refaite. */
    private fun reposerPastille() {
        vue?.let { runCatching { gestionnaire().removeView(it) } }
        vue = null
        poserPastille()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = java.lang.ref.WeakReference(this)
        poserPastille()
        lecteur.post(rafraichir)
    }

    /** Relit l'état (hors fil principal) et ne touche la vue que si l'affichage change. */
    private val rafraichir: Runnable = object : Runnable {
        override fun run() {
            val app = application as? AivApplication
            val vpn = runCatching { EtatPublie.vpnEtabli(this@ServicePastille) }.getOrDefault(false)
            val alertes = runCatching { app?.etatCorrelation()?.alertes }.getOrNull().orEmpty()
            // c) du n° 8833 : capture chiffrée à la naissance d'une anomalie (seulement avec l'accord).
            runCatching { com.jaivu.aiv.capture.CapturesAnomalie.nouvellesAnomalies(this@ServicePastille, alertes.map { it.numero }) }
            val vue = prefs().getLong(CLE_ALERTE_VUE, 0L)
            val zero = prefs().getLong(CLE_ALERTE_ZERO, 0L)
            // « Vue / non vue » se juge au numéro d'ÉVÉNEMENT ; on AFFICHE le numéro de l'ANOMALIE (1.7.2).
            val nonVue = alertes.filter { it.seqDeclencheur > vue }.maxByOrNull { it.seqDeclencheur }?.numero
            // Remise à zéro : les alertes d'avant ne sont plus comptées, la pastille redevient courte.
            val total = alertes.count { it.seqDeclencheur > zero }
            // Lot 1 (AV1) : la pire couleur des apps de la famille (relevé d'ADS valide), null = aucun relevé.
            val familleAds = runCatching { app?.famille?.etats()?.let { com.jaivu.aiv.coeur.ContratEtatsFamille.pire(it.apps) } }.getOrNull()
            // 3 déc. : envois bloqués (jeton Google expiré, relais en panne…) = au moins orange.
            val famille = if (com.jaivu.aiv.AlerteEnvoi.bloque(app) && familleAds != "rouge") "orange" else familleAds
            val apparence = signatureApparence()
            val cle = "$vpn/$nonVue/$total/$apparence/$famille"
            if (cle != dernierTexte) {
                dernierTexte = cle
                principal.post {
                    if (apparence != apparenceBulle) reposerPastille()
                    afficherEtat(vpn, nonVue, total, famille)
                }
            }
            lecteur.postDelayed(this, PERIODE_LECTURE_MS)
        }
    }

    private fun afficherEtat(vpn: Boolean, nonVue: Long?, total: Int, famille: String? = null) {
        val t = vue ?: return
        val b = SpannableStringBuilder()
        fun point(couleur: Int) {
            val d = b.length; b.append("● ")
            b.setSpan(ForegroundColorSpan(couleur), d, d + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        // Lot 1 (AV1) : une app de la famille hors du vert colore le point (même teintes que la pastille d'ADS).
        point(bulle.getColor(when (famille) {
            "rouge" -> com.jaivu.design.R.color.jv_grave
            "orange" -> com.jaivu.design.R.color.jv_action
            "jaune" -> com.jaivu.design.R.color.jv_attention
            else -> if (vpn) com.jaivu.design.R.color.jv_ok else com.jaivu.design.R.color.jv_bordure_controle
        }))
        b.append(getString(com.jaivu.aiv.R.string.pastille_etiquette))
        debutOrange = -1
        if (nonVue != null) {
            b.append("   ")
            debutOrange = b.length
            point(bulle.getColor(com.jaivu.design.R.color.jv_attention))
            val d = b.length; b.append("#").append(nonVue.toString())
            b.setSpan(ForegroundColorSpan(bulle.getColor(com.jaivu.design.R.color.jv_attention)), d, b.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        } else if (total > 0) {
            // Alertes déjà vues : toujours affichées (en gris), pour qu'elles ne disparaissent pas (23 nov.).
            b.append("   ")
            debutOrange = b.length
            val d = b.length; b.append("⚠ ").append(total.toString())
            b.setSpan(ForegroundColorSpan(bulle.getColor(com.jaivu.design.R.color.jv_texte_secondaire)), d, b.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        t.text = b
        (t.background as? GradientDrawable)?.setStroke(
            (2 * resources.displayMetrics.density).toInt(),
            bulle.getColor(if (nonVue != null) com.jaivu.design.R.color.jv_attention else com.jaivu.design.R.color.jv_bordure)
        )
        t.contentDescription = getString(
            if (nonVue != null) com.jaivu.aiv.R.string.pastille_nom_alerte else com.jaivu.aiv.R.string.pastille_nom
        )
    }

    /**
     * Appui court : ouvre la fenêtre de la pastille. Sur le point orange « #N » : l'anomalie
     * expliquée ; sur « ● AIV » : l'état.
     */
    private fun ouvrirFenetre(xDansVue: Float) {
        val t = vue
        val surOrange = debutOrange >= 0 && t?.layout != null &&
            t.layout.getOffsetForHorizontal(0, xDansVue - t.totalPaddingLeft) >= debutOrange
        runCatching {
            startActivity(
                Intent(this, FenetrePastille::class.java)
                    .putExtra(FenetrePastille.EXTRA_MODE, if (surOrange) FenetrePastille.MODE_ANOMALIE else FenetrePastille.MODE_ETAT)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    /**
     * Test de l'encadrement, sans anomalie : un cadre « TEST AIV » se pose 4 secondes sur un
     * élément touchable de l'app affichée (seules ses limites sont lues, jamais son texte).
     */
    private fun encadrerPourTest() {
        if (!com.jaivu.aiv.BuildConfig.OPTION_ECRANS_TEST) return   // serie.properties : pas d'écran de test chez les clients
        principal.postDelayed({
            val zone = android.graphics.Rect()
            val racine = runCatching { rootInActiveWindow }.getOrNull()
            if (racine != null && racine.packageName?.toString() != packageName) {
                val (l, _) = ecran()
                val pile = ArrayDeque<android.view.accessibility.AccessibilityNodeInfo>().apply { add(racine) }
                var vus = 0
                while (pile.isNotEmpty() && vus < NOEUDS_MAX && zone.isEmpty) {
                    val n = pile.removeFirst(); vus += 1
                    if (n.isVisibleToUser && n.isClickable) {
                        val r = android.graphics.Rect(); n.getBoundsInScreen(r)
                        if (!r.isEmpty && r.width() < l * 9 / 10) zone.set(r)
                    }
                    for (k in 0 until n.childCount) n.getChild(k)?.let { pile.add(it) }
                }
            }
            if (zone.isEmpty) {
                val (l, h) = ecran(); val c = taillePx() * 3
                zone.set(l / 2 - c, h / 2 - c, l / 2 + c, h / 2 + c)
            }
            poserCadre(zone)
        }, DELAI_TEST_MS)
    }

    private fun poserCadre(zone: android.graphics.Rect) {
        cadre?.let { runCatching { gestionnaire().removeView(it) } }
        val d = resources.displayMetrics.density
        val couleur = getColor(com.jaivu.design.R.color.jv_ok)
        val boite = android.widget.FrameLayout(this).apply {
            background = GradientDrawable().apply { setColor(android.graphics.Color.TRANSPARENT); setStroke((3 * d).toInt(), couleur) }
            addView(TextView(this@ServicePastille).apply {
                text = getString(com.jaivu.aiv.R.string.fen_encadrement_test)
                setTextColor(couleur); textSize = 12f
                setPadding((4 * d).toInt(), (2 * d).toInt(), (4 * d).toInt(), 0)
            })
        }
        val p = WindowManager.LayoutParams(
            zone.width(), zone.height(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = zone.left; y = zone.top }
        runCatching { gestionnaire().addView(boite, p) }.onSuccess {
            cadre = boite
            principal.postDelayed({
                if (cadre === boite) { runCatching { gestionnaire().removeView(boite) }; cadre = null }
            }, DUREE_CADRE_MS)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Collecte non branchée (voir plus haut).
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance?.get() === this) instance = null
        cadre?.let { runCatching { gestionnaire().removeView(it) } }
        principal.removeCallbacksAndMessages(null)
        lecteur.removeCallbacksAndMessages(null)
        fond.quitSafely()
        vue?.let { runCatching { gestionnaire().removeView(it) } }
        vue = null
        super.onDestroy()
    }

    private fun gestionnaire() = getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private fun taillePx(): Int = (TAILLE_DP * resources.displayMetrics.density * echelleBulle).toInt()

    private fun ecran(): Pair<Int, Int> {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val b = gestionnaire().currentWindowMetrics.bounds
            return b.width() to b.height()
        }
        val m = android.util.DisplayMetrics()
        @Suppress("DEPRECATION") gestionnaire().defaultDisplay.getRealMetrics(m)
        return m.widthPixels to m.heightPixels
    }

    /**
     * Bande du haut réservée : barre d'état + barre de titre des écrans JAIVU (où se trouve le
     * badge « Connecté / Hors ligne »). La pastille va partout ailleurs, jamais dessus.
     */
    private fun bandeHaut(): Int {
        val barreEtat = if (android.os.Build.VERSION.SDK_INT >= 30) {
            gestionnaire().currentWindowMetrics.windowInsets
                .getInsetsIgnoringVisibility(android.view.WindowInsets.Type.statusBars() or android.view.WindowInsets.Type.displayCutout()).top
        } else {
            val id = resources.getIdentifier("status_bar_height", "dimen", "android")
            if (id > 0) resources.getDimensionPixelSize(id) else 0
        }
        return barreEtat + (BANDE_TITRE_DP * resources.displayMetrics.density).toInt()
    }

    /** Position enregistrée → pixels, dans la zone sous la bande du haut (la pastille peut aller sur la barre de navigation : choix d'Erick, 23 nov.). */
    private fun placer(pos: PositionPastille, l: Int, h: Int, taille: Int): PointPastille {
        val haut = bandeHaut()
        val pt = pos.versPixels(l, maxOf(taille, h - haut), taille)
        return PointPastille(pt.x, pt.y + haut)
    }

    /** Pixels → position enregistrée (un point dans la bande du haut est ramené juste dessous). */
    private fun relever(pt: PointPastille, l: Int, h: Int, taille: Int): PositionPastille {
        val haut = bandeHaut()
        return PositionPastille.depuisPixels(PointPastille(pt.x, pt.y - haut), l, maxOf(taille, h - haut), taille)
    }

    /** Écran tourné : on replace la pastille à la même place relative (celle enregistrée). */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val image = vue ?: return
        val p = params ?: return
        val (l, h) = ecran()
        val place = placer(PositionPastille.depuisTexte(prefs().getString(CLE_POSITION, null)), l, h, taillePx())
        p.x = place.x
        p.y = place.y
        runCatching { gestionnaire().updateViewLayout(image, p) }
    }

    private fun prefs() = prefsPastille(this)

    @SuppressLint("ClickableViewAccessibility")
    private fun poserPastille() {
        if (vue != null) return
        preparerBulle()
        val taille = taillePx()
        val (l, h) = ecran()
        val depart = placer(PositionPastille.depuisTexte(prefs().getString(CLE_POSITION, null)), l, h, taille)

        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, taille,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = depart.x
            y = depart.y
        }

        val image = TextView(bulle).apply {
            val d = resources.displayMetrics.density
            gravity = Gravity.CENTER_VERTICAL
            setPadding((14 * d).toInt(), 0, (14 * d).toInt(), 0)
            textSize = 16f   // en sp : suit la taille du texte commune (contexte de la bulle)
            setTextColor(bulle.getColor(com.jaivu.design.R.color.jv_texte))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                cornerRadius = taille / 2f
                setColor(bulle.getColor(com.jaivu.design.R.color.jv_fond_profond))
                setStroke((2 * d).toInt(), bulle.getColor(com.jaivu.design.R.color.jv_bordure))
            }
            text = getString(com.jaivu.aiv.R.string.pastille_etiquette)
            contentDescription = getString(com.jaivu.aiv.R.string.pastille_nom)
        }

        val geste = GestePastille(tolerancePx = (TOLERANCE_DP * resources.displayMetrics.density).toInt())
        val verifierAppui = Runnable {
            val atteint = geste.temps(SystemClock.uptimeMillis())
            if (atteint) {
                image.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                image.alpha = OPACITE_DEPLACEMENT
            }
        }

        image.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    geste.poser(e.eventTime, e.rawX.toInt(), e.rawY.toInt(), PointPastille(p.x, p.y))
                    principal.postDelayed(verifierAppui, GestePastille.DUREE_APPUI_MS)
                }
                MotionEvent.ACTION_MOVE -> {
                    geste.bouger(e.eventTime, e.rawX.toInt(), e.rawY.toInt())?.let { place ->
                        val (lc, hc) = ecran()
                        val bornee = placer(relever(place, lc, hc, taille), lc, hc, taille)
                        p.x = bornee.x
                        p.y = bornee.y
                        runCatching { gestionnaire().updateViewLayout(image, p) }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    principal.removeCallbacks(verifierAppui)
                    // Appui court (ni déplacé, ni glissé) : ouvrir les anomalies.
                    if (e.actionMasked == MotionEvent.ACTION_UP && geste.etat == EtatGestePastille.APPUI) {
                        ouvrirFenetre(e.x)
                    }
                    image.alpha = 1f
                    geste.lever()?.let { place ->
                        val (lc, hc) = ecran()
                        val pos = relever(place, lc, hc, taille)
                        // commit() : écrit tout de suite sur disque, pour tenir à un redémarrage brusque.
                        prefs().edit().putString(CLE_POSITION, pos.versTexte()).commit()
                    }
                }
            }
            true
        }

        runCatching { gestionnaire().addView(image, p) }.onSuccess {
            vue = image
            params = p
            dernierTexte = null
        }
    }

    companion object {
        /** Extra d'ouverture d'EcranPrincipal et sa valeur (lus aussi par l'écran). */
        const val EXTRA_ECRAN = "com.jaivu.aiv.extra.ECRAN"
        const val ECRAN_ANOMALIES = "ANOMALIES"
        /** Numéro d'anomalie à ouvrir dans la page Anomalies (PA01). */
        const val EXTRA_NUMERO = "com.jaivu.aiv.extra.NUMERO"
        /** Numéro de la plus récente alerte vue (écrit par l'écran Anomalies). */
        const val CLE_ALERTE_VUE = "alerte_vue_seq"
        /** Numéro de la plus récente alerte au moment de « Remettre la pastille à zéro » (le compte repart de là). */
        const val CLE_ALERTE_ZERO = "alerte_zero_seq"
        private const val PERIODE_LECTURE_MS = 3_000L
        private const val DELAI_TEST_MS = 700L
        private const val DUREE_CADRE_MS = 4_000L
        private const val NOEUDS_MAX = 400

        @Volatile private var instance: java.lang.ref.WeakReference<ServicePastille>? = null

        /** Vrai si le service d'accessibilité (la pastille) tourne. */
        fun active(): Boolean = instance?.get() != null

        /** Relit l'état tout de suite (après une remise à zéro). */
        fun rafraichirMaintenant() {
            instance?.get()?.let { s -> s.lecteur.removeCallbacks(s.rafraichir); s.lecteur.post(s.rafraichir) }
        }

        /** Lance le test d'encadrement (sans anomalie). */
        fun testerEncadrement() {
            instance?.get()?.let { s -> s.principal.post { s.encadrerPourTest() } }
        }

        /** Le stockage de la pastille (protégé, lisible avant déverrouillage). */
        fun prefsPastille(context: Context) =
            context.createDeviceProtectedStorageContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        private const val TAILLE_DP = 40
        /** Hauteur de la barre de titre JAIVU (jv_hauteur_barre) + marge. */
        private const val BANDE_TITRE_DP = 64
        // 12 dp annulait le déplacement : le doigt glisse un peu pendant les 2 s d'appui (22 nov.).
        private const val TOLERANCE_DP = 32
        private const val OPACITE_DEPLACEMENT = 0.6f
        private const val PREFS = "pastille"
        private const val CLE_POSITION = "position"
    }
}

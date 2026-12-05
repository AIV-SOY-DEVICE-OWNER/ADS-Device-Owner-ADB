package com.jaivu.ads.ui

import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import com.jaivu.ads.R
import com.jaivu.ads.installation.ProgrammeInstallation
import com.jaivu.ads.permissions.TourneePermissions
import com.jaivu.ads.permissions.TourneePermissions.AppPermissions
import com.jaivu.ads.permissions.TourneePermissions.PermissionApp

/**
 * AD2 — « Tournée des permissions » (manifeste ADS v1.1 + précisions d'Erick 1 à 7, 2 déc. 2026). Données et actions
 * d'AD1 (TourneePermissions, claude-termux) ; l'écran montre et transmet le toucher, il ne décide rien.
 * - « Réduire » par CATÉGORIE : retire toutes les permissions accordées de cette catégorie (apps ordinaires, plus les
 *   apps protégées dont la case est cochée ; la famille jamais), par lots vérifiés ; l'avancement est affiché.
 * - Apps NOUVELLES (apparues depuis le premier relevé) en premier, avec « Vu » pour les ranger parmi les connues.
 * - Apps PROTÉGÉES : une case « inclure » ; sans elle, ni Retirer ni Réduire ne les touchent.
 * - FAMILLE : montrée, jamais de bouton.
 * - Retirer / Remettre d'un toucher par permission ; toutes les actions hors du fil principal ; refus dits en mots.
 */
class TourneePermissionsActivity : JvActivity() {
    private lateinit var liste: LinearLayout
    private var dernier: Any? = null
    private var apps: List<AppPermissions> = emptyList()
    private var message: String? = null
    /** Apps protégées que l'utilisateur a cochées (pour cette visite de l'écran seulement). */
    private val protegeesCochees = LinkedHashSet<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_liste_jv)
        val racine = findViewById<View>(R.id.racine)
        Jv.marges(racine, racine)
        Jv.barreRetour(this, R.string.jv_menu_tournee)
        liste = findViewById(R.id.liste)
        liste.addView(texte(getString(R.string.jv_tournee_releve), false))
        // AD3 : l'étape « tournee_permissions » de l'installation est faite quand cette page a été vue.
        try { ProgrammeInstallation.marquerTourneeVue(this) } catch (_: Exception) { }
        TourneePermissions.observer(this, this) { inv ->
            val cle = listOf(inv.apps, TourneePermissions.reduction, protegeesCochees.toSet(), message)
            if (cle != dernier) { dernier = cle; apps = inv.apps; remplir() }
        }
    }

    private fun redessiner() { dernier = null; remplir() }

    private fun remplir() {
        liste.removeAllViews()
        liste.addView(texte(getString(R.string.jv_tournee_explication), false))
        message?.let { liste.addView(texte(it, true)) }
        (reductionEnCours() ?: reductionFinie())?.let { liste.addView(texte(it, true)) }

        // ---- Réduire par catégorie
        val compte = LinkedHashMap<String, Int>()
        for (a in apps) {
            if (a.famille || (a.protegee && a.paquet !in protegeesCochees)) continue
            for (p in a.permissions) if (p.etat == TourneePermissions.ACCORDEE && p.retirable)
                compte[p.categorie] = (compte[p.categorie] ?: 0) + 1
        }
        liste.addView(texte(getString(R.string.jv_tournee_reduire_titre), true).apply { setPadding(0, 24, 0, 4) })
        if (compte.isEmpty()) liste.addView(texte(getString(R.string.jv_tournee_reduire_rien), false))
        // Une catégorie déjà réduite reste montrée (même sans permission accordée) : c'est là qu'on dit « Ne plus réduire ».
        val reduites = try { TourneePermissions.categoriesReduites(this) } catch (_: Exception) { emptySet() }
        for (cat in TourneePermissions.CATEGORIES.filter { (compte[it] ?: 0) > 0 || it in reduites }) {
            val l = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 4, 0, 4) }
            val etat = getString(R.string.jv_tournee_accordees_n, compte[cat] ?: 0) +
                if (cat in reduites) "  ·  " + getString(R.string.jv_tournee_reduite_auto) else ""
            l.addView(texte(categorie(cat) + "  ·  " + etat, false).apply {
                textSize = 14f; setTextColor(getColor(com.jaivu.design.R.color.jv_texte))
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if ((compte[cat] ?: 0) > 0) l.addView(Button(this).apply {
                setText(R.string.jv_tournee_reduire); Jv.bouton(this, false)
                isEnabled = reductionEnCours() == null
                setOnClickListener { reduire(cat) }
            })
            liste.addView(l)
            // Décision d'Erick (n° 9104) : les nouvelles apps ne sont plus réduites d'avance pour cette catégorie.
            if (cat in reduites) liste.addView(Button(this).apply {
                setText(R.string.jv_tournee_ne_plus_reduire); Jv.bouton(this, false)
                setOnClickListener {
                    Jv.confirmer(this@TourneePermissionsActivity, R.string.jv_tournee_ne_plus_reduire, R.string.jv_tournee_ne_plus_reduire_texte,
                        R.string.jv_tournee_ne_plus_reduire) {
                        try { TourneePermissions.oublierCategorie(applicationContext, cat) } catch (_: Exception) { }
                        message = getString(R.string.jv_tournee_ne_plus_reduite, categorie(cat)); redessiner()
                    }
                }
            })
        }

        // ---- Les apps : nouvelles d'abord, puis ordinaires, protégées, famille
        val montrees = apps.map { a -> a to a.permissions.filter { it.etat != TourneePermissions.REFUSEE } }
            .filter { it.second.isNotEmpty() || it.first.nouvelle }
            .sortedWith(compareBy({ !it.first.nouvelle }, { it.first.famille }, { it.first.protegee }, { it.first.nom.lowercase() }))
        if (montrees.isEmpty()) { liste.addView(texte(getString(R.string.jv_tournee_vide), false)); return }
        for ((a, perms) in montrees) {
            val marques = listOfNotNull(
                getString(R.string.jv_tournee_nouvelle).takeIf { a.nouvelle },
                getString(R.string.jv_tournee_famille).takeIf { a.famille },
                getString(R.string.jv_tournee_protegee).takeIf { a.protegee && !a.famille })
            liste.addView(texte(a.nom + marques.joinToString("") { "  ·  $it" }, true).apply { setPadding(0, 28, 0, 4) })
            if (a.nouvelle) liste.addView(Button(this).apply {
                setText(R.string.jv_tournee_vu); Jv.bouton(this, false)
                setOnClickListener { val c = applicationContext; Thread { try { TourneePermissions.examinee(c, a.paquet) } catch (_: Exception) {} }.start() }
            })
            if (a.protegee && !a.famille) liste.addView(CheckBox(this).apply {
                setText(R.string.jv_tournee_inclure_protegee)
                setTextColor(getColor(com.jaivu.design.R.color.jv_texte_secondaire))
                isChecked = a.paquet in protegeesCochees
                setOnCheckedChangeListener { _, oui -> if (oui) protegeesCochees += a.paquet else protegeesCochees -= a.paquet; redessiner() }
            })
            for ((cat, ps) in perms.groupBy { it.categorie }.toSortedMap(compareBy { TourneePermissions.CATEGORIES.indexOf(it).let { i -> if (i < 0) 99 else i } })) {
                liste.addView(texte(categorie(cat), false).apply { setPadding(0, 10, 0, 0); setTypeface(typeface, android.graphics.Typeface.ITALIC) })
                for (p in ps.sortedBy { it.groupe }) liste.addView(ligne(a, p))
            }
            val refusees = a.permissions.count { it.etat == TourneePermissions.REFUSEE }
            if (refusees > 0) liste.addView(texte(getString(R.string.jv_tournee_refusees, refusees), false))
        }
    }

    /** Texte d'avancement si une réduction tourne, sinon null (les boutons « Réduire » sont alors actifs). */
    private fun reductionEnCours(): String? {
        val r = TourneePermissions.reduction ?: return null
        if (r.faits + r.echecs >= r.total) return null
        return getString(R.string.jv_tournee_reduction_en_cours, r.faits + r.echecs, r.total)
    }

    /** Bilan de la dernière réduction terminée (gardé à l'écran), sinon null. */
    private fun reductionFinie(): String? {
        val r = TourneePermissions.reduction ?: return null
        if (r.total == 0 || r.faits + r.echecs < r.total) return null
        return getString(R.string.jv_tournee_reduction_finie, r.faits, r.total, r.echecs)
    }

    private fun reduire(cat: String) {
        val nom = categorie(cat)
        Jv.confirmer(this, R.string.jv_tournee_reduire_conf_titre, R.string.jv_tournee_reduire_conf_texte, R.string.jv_tournee_reduire) {
            val c = applicationContext; val cochees = protegeesCochees.toSet()
            Thread {
                val parti = try { TourneePermissions.reduire(c, setOf(cat), cochees) } catch (_: Exception) { false }
                runOnUiThread { message = if (parti) getString(R.string.jv_tournee_reduction_partie, nom) else getString(R.string.jv_tournee_reduction_occupee); redessiner() }
            }.start()
        }
    }

    private fun ligne(a: AppPermissions, p: PermissionApp): View {
        val l = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 6, 0, 6) }
        val bloc = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        bloc.addView(texte(groupe(p.groupe), false).apply { textSize = 14f; setTextColor(getColor(com.jaivu.design.R.color.jv_texte)) })
        // Le sens de la permission en mots (décision d'Erick, n° 8739 : nos textes, d'après la documentation d'Android).
        val nom = p.cle.substringAfterLast('.').substringAfter(':')
        sens(nom)?.let { bloc.addView(texte(it, false).apply { textSize = 13f; setTextColor(getColor(com.jaivu.design.R.color.jv_texte)) }) }
        val etat = if (p.etat == TourneePermissions.RETIREE) getString(R.string.jv_tournee_etat_retiree) else getString(R.string.jv_tournee_etat_accordee)
        bloc.addView(texte("$etat  ·  $nom", false))
        l.addView(bloc, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val retiree = p.etat == TourneePermissions.RETIREE
        val coche = a.paquet in protegeesCochees
        val permis = !a.famille && (!a.protegee || coche)
        if (retiree || (permis && p.retirable)) {
            l.addView(Button(this).apply {
                setText(if (retiree) R.string.jv_tournee_remettre else R.string.jv_tournee_retirer)
                Jv.bouton(this, false)
                setOnClickListener { b ->
                    b.isEnabled = false
                    val c = applicationContext
                    Thread {
                        val r = try {
                            if (retiree) TourneePermissions.remettre(c, a.paquet, p.cle)
                            else TourneePermissions.retirer(c, a.paquet, p.cle, protegeeCochee = coche)
                        } catch (_: Exception) { TourneePermissions.Resultat(false, TourneePermissions.INCONNUE) }
                        runOnUiThread {
                            message = if (r.ok) null else getString(R.string.jv_tournee_refus, a.nom, motif(r.motif))
                            redessiner()
                        }
                    }.start()
                }
            })
        }
        return l
    }

    private fun chaine(nom: String, defaut: String): String {
        val id = resources.getIdentifier(nom, "string", packageName)
        return if (id != 0) getString(id) else defaut
    }
    private fun groupe(g: String) = chaine("jv_perm_groupe_$g", getString(R.string.jv_perm_groupe_autre))
    private fun categorie(k: String) = chaine("jv_perm_categorie_$k", k)
    /** Texte jv_perm_sens_<nom> (ex. « camera » pour android.permission.CAMERA), ou null si l'écran ne la connaît pas encore. */
    private fun sens(nom: String): String? =
        nom.lowercase(java.util.Locale.ROOT).takeIf { Regex("^[a-z0-9_]{1,80}$").matches(it) }?.let { chaine("jv_perm_sens_$it", "") }?.ifEmpty { null }
    private fun motif(m: String) = chaine("jv_tournee_motif_$m", m)

    private fun texte(t: String, fort: Boolean) = TextView(this).apply {
        text = t
        textSize = if (fort) 15f else 12f
        setPadding(0, 6, 0, 6)
        if (fort) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setTextColor(getColor(if (fort) com.jaivu.design.R.color.jv_texte else com.jaivu.design.R.color.jv_texte_secondaire))
    }
}

package com.jarvis.jaiview

import android.Manifest
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateFormat
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.jarvis.jaiview.coeur.Approbation
import com.jarvis.jaiview.coeur.DicteeLocale
import com.jarvis.jaiview.coeur.DiffLignes
import com.jarvis.jaiview.coeur.LectureLocale
import com.jarvis.jaiview.coeur.ProjetsPorte
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Date
import com.jaivu.design.R as D

/**
 * Un projet à plusieurs, sur la porte (refait le 24 nov.) : un vrai chat comme celui de Jarvis
 * (texte, fichier par +, dictée, mode voix), et deux onglets :
 *  - Étapes : chacune attitrée à un membre ; cochée « terminée » avec QUI l'a cochée et quand ;
 *  - Fichiers : documents texte déposés dans le projet (signés par leur auteur), lisibles ici.
 * Chaque message montre son auteur, l'heure et si sa signature est vérifiée (clé de la table signée).
 * Le projet se relit seul toutes les 15 s tant que l'écran est ouvert.
 */
class ProjetFragment : Fragment() {
    private lateinit var fil: LinearLayout
    private lateinit var defile: ScrollView
    private lateinit var listeEtapes: LinearLayout
    private lateinit var listeFichiers: LinearLayout
    private lateinit var vues: List<View>
    private lateinit var onglets: List<TextView>
    private lateinit var entete: TextView
    private lateinit var etat: TextView
    private lateinit var bandeauPause: TextView
    private lateinit var champ: EditText
    private lateinit var envoyer: ImageButton
    private lateinit var micro: ImageButton
    private lateinit var voix: ImageButton
    private lateinit var barreVoix: LinearLayout
    private lateinit var etatVoix: TextView
    private lateinit var pied: LinearLayout
    private lateinit var rangeeDictee: LinearLayout
    private lateinit var onde: com.jarvis.jaiview.ui.OndeSonore
    private lateinit var chrono: TextView
    private lateinit var boutonJoindre: View
    /** Voix à voix : après l'envoi, les réponses des autres sont lues à voix haute, puis l'écoute reprend. */
    private var voixAVoix = false
    private var debutDictee = 0L
    private val tic = object : Runnable {
        override fun run() {
            if (!modeVoix || !isAdded) return
            val s = ((System.currentTimeMillis() - debutDictee) / 1000).toInt()
            chrono.text = "%d:%02d".format(s / 60, s % 60)
            principal.postDelayed(this, 1000)
        }
    }
    /** Projet fermé (n° du journal) : lecture seule, plus rien ne s'y écrit. */
    private var ferme = 0
    /** Projet en pause (n° du journal, 0 = actif) : les membres lisent, seul le propriétaire agit. */
    private var pause = 0
    private lateinit var anneauVoix: com.jarvis.jaiview.ui.AnneauReflexion
    /** Mode voix : le texte déjà entendu (les phrases finies), la phrase en cours s'y ajoute en direct. */
    private var voixBase = ""

    private var dernier = 0
    private var occupe = false
    private var membres: List<String> = emptyList()
    private var etapes: List<ProjetsPorte.Etape> = emptyList()
    private var fichiers: List<ProjetsPorte.Fichier> = emptyList()
    /** Le manifeste coché de ce projet (la vérité), rejoué depuis les messages signés d'Erick. */
    private var coche: Approbation.Coche? = null
    /** 27 nov. (Erick) : le manifeste coché crée les étapes. Une lecture du manifeste à la fois ; une création à la fois ; chaque étape tentée une fois. */
    private var lectureManifesteEnCours = false
    private var creationEtapesEnCours = false
    private val etapesTentees = HashSet<String>()
    private val titresEtapes = HashMap<String, String>()
    private val projet get() = requireArguments().getString(ARG_PROJET)!!
    /** Le propriétaire (Erick) : son nom vient de la table signée. */
    private val MOI by lazy { ProjetsPorte.proprietaire(requireContext()) }

    private val principal = Handler(Looper.getMainLooper())
    private val dictee by lazy { DicteeLocale(requireContext()) }
    private val lecture by lazy { LectureLocale(requireContext()) }
    private var modeVoix = false
    private var ecoute = false
    private var attenteVoix = 0L

    private val relecture = object : Runnable {
        override fun run() {
            if (!isAdded) return
            if (!occupe && !dictee.enEcoute()) lire(silencieux = true)
            principal.postDelayed(this, if (voixAVoix) VOIX_RELECTURE_MS else RELECTURE_MS)
        }
    }

    private val demandeMicro = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) { dire(getString(R.string.jv_dictee_micro_refuse)); finirVoix() } else ecouterVoix()
    }
    private val choisirFichier = registerForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(::deposer) }
    // 3 déc. : plusieurs images d'un coup, déposées l'une après l'autre.
    private val choisirImage = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        val l = uris.take(com.jarvis.jaiview.coeur.ImagesChat.MAX_PAR_ENVOI)
        if (uris.size > l.size) dire(getString(R.string.jv_chat_images_trop, com.jarvis.jaiview.coeur.ImagesChat.MAX_PAR_ENVOI))
        fun une(i: Int) {
            if (i >= l.size || !isAdded) return
            val u = l[i]; val ctx = requireContext().applicationContext
            Thread {
                val bmp = com.jarvis.jaiview.coeur.ImagesChat.lire(ctx, u)
                principal.post {
                    if (!isAdded) return@post
                    if (bmp == null) { dire(getString(R.string.jv_projet_fichier_illisible)); une(i + 1) }
                    else deposerImage(bmp, nomDe(u, "photo") + ".jpg") { une(i + 1) }
                }
            }.start()
        }
        une(0)
    }
    private val prendrePhoto = registerForActivityResult(ActivityResultContracts.TakePicturePreview()) { bmp ->
        if (bmp != null) deposerImage(bmp, "photo-" + java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.ROOT).format(Date()) + ".jpg")
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, s: Bundle?): View {
        val c = requireContext()
        val racine = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(c.getColor(D.color.jv_fond)) }

        // En-tête compact (retouches du 23 nov.) : le titre est déjà dans la barre du haut ; ici une
        // seule ligne de membres (« erick, chief-code +4 »), un toucher ouvre la liste complète.
        entete = TextView(c).apply {
            setTextAppearance(D.style.jv_texte_carte); setTextColor(c.getColor(D.color.jv_texte_secondaire))
            setPadding(dp(16), dp(4), dp(8), dp(4)); isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END
            setOnClickListener { fenetreMembres() }
        }
        val btnMenu = ImageButton(c).apply {
            setImageResource(R.drawable.jv_ic_options); setBackgroundColor(0); imageTintList = teinte(D.color.jv_texte)
            contentDescription = getString(R.string.jv_projet_menu); setOnClickListener { menuProjet(it) }
        }
        val btnMembres = ImageButton(c).apply {
            setImageResource(D.drawable.jv_ic_compte); setBackgroundColor(0); imageTintList = teinte(D.color.jv_texte)
            contentDescription = getString(R.string.jv_projet_membres_titre); setOnClickListener { fenetreMembres() }
        }
        val btnRelire = ImageButton(c).apply {
            setImageResource(D.drawable.jv_ic_reessayer); setBackgroundColor(0); imageTintList = teinte(D.color.jv_texte)
            contentDescription = getString(R.string.jv_projet_relire); setOnClickListener { lire() }
        }
        racine.addView(LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(entete, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(btnMembres, LinearLayout.LayoutParams(dp(44), dp(44)))
            addView(btnRelire, LinearLayout.LayoutParams(dp(44), dp(44)))
            addView(btnMenu, LinearLayout.LayoutParams(dp(44), dp(44)))
            setPadding(0, 0, dp(2), 0)
        })

        // Onglets : Conversation · Étapes · Fichiers
        val barreOnglets = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; setBackgroundResource(D.drawable.jv_selecteur_cadre)
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        onglets = listOf(R.string.jv_projet_onglet_conv, R.string.jv_projet_onglet_etapes, R.string.jv_projet_onglet_fichiers).mapIndexed { i, t ->
            TextView(c, null, 0, D.style.jv_Segment).apply {
                setText(t); isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END
                setOnClickListener { montrer(i) }
            }
                .also { barreOnglets.addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)) }
        }
        racine.addView(barreOnglets, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(12); marginEnd = dp(12); bottomMargin = dp(4)
        })

        etat = TextView(c).apply {
            setTextAppearance(D.style.jv_texte_carte); setTextColor(c.getColor(D.color.jv_texte_secondaire))
            setPadding(dp(16), 0, dp(16), dp(4)); visibility = View.GONE
        }
        racine.addView(etat)
        bandeauPause = TextView(c).apply {
            setTextAppearance(D.style.jv_texte_carte); setTextColor(c.getColor(D.color.jv_attention))
            setPadding(dp(16), dp(2), dp(16), dp(4)); setText(R.string.jv_projet_pause_bandeau); visibility = View.GONE
        }
        racine.addView(bandeauPause)

        // 1. conversation
        fil = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(4), dp(12), dp(8)) }
        defile = ScrollView(c).apply { addView(fil) }
        // 2. étapes
        listeEtapes = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(4), dp(16), dp(8)) }
        // Aucun bouton « Ajouter une étape » : les étapes viennent seulement du manifeste coché (décision d'Erick, 27 nov.).
        val vueEtapes = colonne(listeEtapes, null) { }
        // 3. fichiers
        listeFichiers = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(4), dp(16), dp(8)) }
        val vueFichiers = colonne(listeFichiers, R.string.jv_projet_fichier_deposer) { feuilleJoindre() }
        vues = listOf(defile, vueEtapes, vueFichiers)
        for (v in vues) racine.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Mode voix : une ligne d'état au-dessus du pied (écoute, attente des réponses, lecture)
        etatVoix = TextView(c).apply { setTextAppearance(D.style.jv_texte_carte); setTextColor(c.getColor(D.color.jv_info)); setPadding(dp(10), 0, 0, 0) }
        anneauVoix = com.jarvis.jaiview.ui.AnneauReflexion(c)
        barreVoix = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE
            setPadding(dp(16), dp(6), dp(8), dp(2))
            addView(anneauVoix, LinearLayout.LayoutParams(dp(24), dp(24)))
            addView(etatVoix, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        racine.addView(barreVoix)

        // Pied comme le chat de Jarvis : + · champ · micro · voix  (ou envoyer quand il y a du texte)
        val joindre = ImageButton(c).apply {
            setImageResource(D.drawable.jv_ic_nouvelle_conversation); setBackgroundResource(D.drawable.jv_bouton_rond)
            imageTintList = teinte(D.color.jv_texte); contentDescription = getString(R.string.jv_chat_joindre)
            setOnClickListener { feuilleJoindre() }
        }
        champ = EditText(c).apply {
            setBackgroundResource(D.drawable.jv_champ_chat); setTextColor(c.getColor(D.color.jv_texte))
            hint = getString(R.string.jv_projet_ecrire); minHeight = dp(48); maxLines = 6
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, TAILLE_BULLE_SP)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            filters = arrayOf(android.text.InputFilter.LengthFilter(TEXTE_MAX))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) = Unit
                override fun afterTextChanged(s: Editable?) = majBoutons()
            })
        }
        micro = ImageButton(c).apply {
            setImageResource(D.drawable.jv_ic_micro); setBackgroundColor(0); imageTintList = teinte(D.color.jv_info)
            contentDescription = getString(R.string.jv_chat_dicter); setOnClickListener { commencerVoix(false) }
        }
        voix = ImageButton(c).apply {
            setImageResource(D.drawable.jv_ic_voix); setBackgroundColor(0); imageTintList = teinte(D.color.jv_texte)
            contentDescription = getString(R.string.jv_projet_voix); setOnClickListener { commencerVoix(true) }
        }
        envoyer = ImageButton(c).apply {
            setImageResource(D.drawable.jv_ic_envoyer); setBackgroundColor(0)
            contentDescription = getString(R.string.jv_projet_envoyer); setOnClickListener { ecrire() }
        }
        boutonJoindre = joindre
        pied = LinearLayout(c)
        racine.addView(pied.apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), dp(6), dp(6), dp(6))
            addView(joindre, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(6) })
            addView(champ, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            for (b in listOf(micro, voix, envoyer)) addView(b, LinearLayout.LayoutParams(dp(46), dp(46)))
        })
        // Dictée en cours (maquette) : [X] [onde sonore + chrono, bordure cyan] [↑ orange = arrêter et envoyer].
        // Les mots s'écrivent en direct dans la zone de texte au-dessus.
        onde = com.jarvis.jaiview.ui.OndeSonore(c).apply { couleur = c.getColor(D.color.jv_info) }
        chrono = TextView(c).apply { typeface = android.graphics.Typeface.MONOSPACE; textSize = 14f; setTextColor(c.getColor(D.color.jv_texte)); setPadding(dp(8), 0, 0, 0) }
        val pastille = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), 0, dp(14), 0)
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(999).toFloat(); setColor(c.getColor(D.color.jv_surface)); setStroke(dp(1), c.getColor(D.color.jv_info))
            }
            addView(onde, LinearLayout.LayoutParams(0, dp(36), 1f)); addView(chrono)
        }
        val annuler = ImageButton(c).apply {
            setImageResource(D.drawable.jv_ic_fermer); setBackgroundResource(D.drawable.jv_bouton_contour)
            imageTintList = teinte(D.color.jv_texte); contentDescription = getString(R.string.jv_projet_dictee_annuler)
            setOnClickListener { finirVoix() }
        }
        val fleche = ImageButton(c).apply {
            setImageResource(D.drawable.jv_ic_envoyer); setBackgroundResource(D.drawable.jv_bouton_principal)
            imageTintList = teinte(D.color.jv_sur_action); contentDescription = getString(R.string.jv_projet_dictee_envoyer)
            setOnClickListener { envoyerVoix() }
        }
        rangeeDictee = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE
            setPadding(dp(10), 0, dp(10), dp(10))
            addView(annuler, LinearLayout.LayoutParams(dp(48), dp(48)))
            pastille.minimumHeight = dp(48)
            addView(pastille, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8); marginEnd = dp(8) })
            addView(fleche, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        racine.addView(rangeeDictee)
        return racine
    }

    private fun teinte(couleur: Int) = ColorStateList.valueOf(requireContext().getColor(couleur))

    /** Une liste qui défile, avec son bouton d'ajout en bas. */
    private fun colonne(liste: LinearLayout, bouton: Int?, action: () -> Unit): View {
        val c = requireContext()
        return LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            addView(ScrollView(c).apply { addView(liste) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            if (bouton != null) addView(Button(c, null, 0, D.style.jv_BoutonSecondaire).apply { setText(bouton); setOnClickListener { action() } },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(16); marginEnd = dp(16); bottomMargin = dp(4)
                })
        }
    }

    override fun onViewCreated(view: View, s: Bundle?) {
        val a = requireArguments()
        membres = a.getStringArrayList(ARG_MEMBRES).orEmpty()
        afficherEntete(a.getString(ARG_TITRE).orEmpty())
        montrer(0)
        majBoutons()
        if (a.getBoolean(ARG_CREER) && s == null) creer() else lire()
    }

    override fun onResume() {
        super.onResume(); principal.postDelayed(relecture, RELECTURE_MS)
        com.jarvis.jaiview.coeur.VeilleProjets.projetOuvert = projet
    }
    override fun onPause() {
        principal.removeCallbacks(relecture)
        if (com.jarvis.jaiview.coeur.VeilleProjets.projetOuvert == projet) com.jarvis.jaiview.coeur.VeilleProjets.projetOuvert = null
        super.onPause()
    }
    override fun onDestroyView() { principal.removeCallbacksAndMessages(null); dictee.arreter(); lecture.fermer(); super.onDestroyView() }

    private fun montrer(i: Int) {
        vues.forEachIndexed { k, v -> v.visibility = if (k == i) View.VISIBLE else View.GONE }
        JvSelecteur.marquer(onglets, i)
    }

    private fun afficherEntete(@Suppress("UNUSED_PARAMETER") titre: String) {
        val tous = listOf(MOI) + membres
        val qui = if (tous.size <= 2) tous.joinToString(", ") else tous.take(2).joinToString(", ") + " +" + (tous.size - 2)
        // 0.18.0 (demande d'Erick, projet n° 513) : l'avancement en tête du projet. Inconnu = rien ; 0 étape = « aucune étape ».
        val av = com.jarvis.jaiview.coeur.ProjetsPorte.texteAvancement(requireContext(), projet)
        entete.text = if (av == null) qui else getString(R.string.jv_projet_entete_avancement, qui, av)
    }

    /** Menu ⋮ : Archiver (réversible, par défaut) ou Désarchiver ; Supprimer (définitif, ta clé). */
    private fun menuProjet(ancre: View) {
        val m = android.widget.PopupMenu(requireContext(), ancre)
        m.menu.add(0, 4, 0, R.string.jv_projet_menu_membres)
        if (ferme == 0) m.menu.add(0, 3, 1, if (pause > 0) R.string.jv_projet_reprendre else R.string.jv_projet_pause)
        m.menu.add(0, 1, 2, if (ferme > 0) R.string.jv_projet_desarchiver else R.string.jv_projet_archiver)
        m.menu.add(0, 2, 3, R.string.jv_projet_supprimer)
        m.setOnMenuItemClickListener { i ->
            when (i.itemId) {
                1 -> confirmerArchiver(ferme == 0)
                2 -> confirmerSupprimer()
                3 -> confirmerPause(pause == 0)
                4 -> fenetreMembres()
            }
            true
        }
        m.show()
    }

    private fun confirmerArchiver(archiver: Boolean) {
        val d = FenetreJv(requireContext())
        d.setContentView(R.layout.jv_confirmation)
        d.findViewById<TextView>(R.id.confirmation_titre).setText(if (archiver) R.string.jv_projet_archiver else R.string.jv_projet_desarchiver)
        d.findViewById<TextView>(R.id.confirmation_texte).text =
            if (archiver) getString(R.string.jv_projet_archiver_q, membres.joinToString(", ").ifEmpty { "—" }) else getString(R.string.jv_projet_desarchiver_q)
        d.findViewById<View>(R.id.confirmation_annuler).setOnClickListener { d.dismiss() }
        d.findViewById<Button>(R.id.confirmation_action).apply {
            setText(if (archiver) R.string.jv_projet_archiver else R.string.jv_projet_desarchiver)
            setOnClickListener {
                d.dismiss()
                agir(JSONObject().put("action", "archiver").put("archive", archiver), R.string.jv_projet_envoi) {
                    if (!archiver) { ferme = 0; pied.visibility = View.VISIBLE; dire(null) }
                }
            }
        }
        d.show()
    }

    /** Pause (0.15.0) : les membres lisent tout mais n'agissent plus ; le propriétaire seul agit ; réversible. */
    private fun confirmerPause(mettre: Boolean) {
        val d = FenetreJv(requireContext())
        d.setContentView(R.layout.jv_confirmation)
        d.findViewById<TextView>(R.id.confirmation_titre).setText(if (mettre) R.string.jv_projet_pause else R.string.jv_projet_reprendre)
        d.findViewById<TextView>(R.id.confirmation_texte).text =
            if (mettre) getString(R.string.jv_projet_pause_q, membres.joinToString(", ").ifEmpty { "—" }) else getString(R.string.jv_projet_reprendre_q)
        d.findViewById<View>(R.id.confirmation_annuler).setOnClickListener { d.dismiss() }
        d.findViewById<Button>(R.id.confirmation_action).apply {
            setText(if (mettre) R.string.jv_projet_pause else R.string.jv_projet_reprendre)
            setOnClickListener {
                d.dismiss()
                agir(JSONObject().put("action", "pause").put("pause", mettre), R.string.jv_projet_envoi)
            }
        }
        d.show()
    }

    /** Deux touches : la confirmation, puis l'empreinte (la clé, pas la session). */
    private fun confirmerSupprimer() {
        val d = FenetreJv(requireContext())
        d.setContentView(R.layout.jv_confirmation)
        d.findViewById<TextView>(R.id.confirmation_titre).setText(R.string.jv_projet_supprimer)
        d.findViewById<TextView>(R.id.confirmation_texte).text = getString(R.string.jv_projet_supprimer_q)
        d.findViewById<View>(R.id.confirmation_annuler).setOnClickListener { d.dismiss() }
        d.findViewById<Button>(R.id.confirmation_action).apply {
            setText(R.string.jv_projet_supprimer); setBackgroundResource(D.drawable.jv_bouton_grave)
            setOnClickListener {
                d.dismiss()
                if (occupe) return@setOnClickListener
                occuper(true); dire(getString(R.string.jv_projet_envoi))
                ProjetsPorte.envoyerParCle(this@ProjetFragment, JSONObject().put("action", "supprimer").put("projet", projet),
                    getString(R.string.jv_projet_supprimer), getString(R.string.jv_projet_supprimer_empreinte), ok = {
                        if (!isAdded) return@envoyerParCle
                        occuper(false)
                        (activity as? MainActivity)?.projetSupprime()
                    }, echec = ::refus)
            }
        }
        d.show()
    }

    private fun majOnglets() {
        // 27 nov. : avec un manifeste coché qui a des étapes, l'onglet compte celles du manifeste (comme le menu).
        val av = ProjetsPorte.avancement(requireContext(), projet)
        onglets[1].text = if (av != null) getString(R.string.jv_projet_onglet_etapes_n, av.first, av.second)
            else getString(R.string.jv_projet_onglet_etapes_n, etapes.count { it.fait }, etapes.size)
        onglets[2].text = getString(R.string.jv_projet_onglet_fichiers_n, fichiers.size)
    }

    private fun dire(t: String?) { etat.text = t; etat.visibility = if (t == null) View.GONE else View.VISIBLE }

    private fun majBoutons() {
        val texte = champ.text.isNotBlank()
        // En mode voix : micro et voix disparaissent, la flèche reste — elle termine le message et l'envoie.
        envoyer.visibility = if (texte && !modeVoix) View.VISIBLE else View.GONE
        boutonJoindre.visibility = if (modeVoix) View.GONE else View.VISIBLE
        micro.visibility = if (texte || modeVoix) View.GONE else View.VISIBLE
        voix.visibility = if (texte || modeVoix) View.GONE else View.VISIBLE
        envoyer.isEnabled = !occupe; envoyer.alpha = if (occupe) 0.4f else 1f
    }

    private fun occuper(oui: Boolean) { occupe = oui; majBoutons() }

    private fun refus(r: String) {
        if (!isAdded) return
        occuper(false)
        com.jarvis.jaiview.etat.EtatsJarvis.raison(r)
        dire(if (r == RAISON_PAUSE) getString(R.string.jv_projet_refus_pause) else getString(R.string.jv_projet_refus, com.jarvis.jaiview.etat.EtatsJarvis.mots(requireContext(), r)))
    }

    /** Envoie un corps « projet » pour CE projet (signé par la session), puis relit. */
    private fun agir(corps: JSONObject, enCours: Int, apres: (() -> Unit)? = null) {
        if (occupe) return
        occuper(true); dire(getString(enCours))
        ProjetsPorte.envoyer(this, corps.put("projet", projet), ok = {
            if (!isAdded) return@envoyer
            occuper(false); apres?.invoke(); lire()
        }, echec = ::refus)
    }

    private fun creer() {
        val a = requireArguments()
        val corps = JSONObject().put("action", "creer").put("titre", a.getString(ARG_TITRE)).put("membres", JSONArray(membres))
        agir(corps, R.string.jv_projet_creation) {
            a.putBoolean(ARG_CREER, false)
            val but = a.getString(ARG_BUT).orEmpty()
            // Un manifeste par projet : le premier est déposé d'office (modèle court), à cocher par Erick quand il est prêt.
            // 27 nov. (Erick) : le but vit dans le manifeste ; plus de message « But : … » en double dans le fil.
            a.putString(ARG_BUT, "")
            deposerManifesteInitial(but)
        }
    }

    private fun lire(silencieux: Boolean = false) {
        if (occupe) return
        occuper(true); if (!silencieux) dire(getString(R.string.jv_projet_lecture))
        val corps = JSONObject().put("action", "lire").put("projet", projet).put("apres", dernier)
        ProjetsPorte.envoyer(this, corps, ok = { e ->
            if (!isAdded) return@envoyer
            occuper(false); dire(null)
            e.optJSONObject("projet")?.let { f ->
                val m = f.optJSONArray("membres") ?: JSONArray()
                membres = (0 until minOf(m.length(), 30)).map { m.optString(it).take(40) }
                afficherEntete(f.optString("titre").take(120))
                ferme = f.optInt("ferme")
                pause = f.optInt("pause").coerceAtLeast(0)
                if (ferme > 0) { pied.visibility = View.GONE; if (modeVoix) finirVoix(); dire(getString(R.string.jv_projet_archive_bandeau)) }
                bandeauPause.visibility = if (pause > 0 && ferme == 0) View.VISIBLE else View.GONE
            }
            etapes = ProjetsPorte.etapes(e); fichiers = ProjetsPorte.fichiers(e)
            ProjetsPorte.noterEtapes(requireContext(), projet, e)
            afficherEntete("")
            etapes.forEach { titresEtapes[it.id] = it.titre }
            remplirEtapes(); remplirFichiers(); majOnglets()
            val neufs = ProjetsPorte.messages(requireContext(), e).filter { it.n > dernier }
            val cochePrecedente = coche
            coche = Approbation.rejouer(requireContext(), neufs, coche)
            if (coche != cochePrecedente) { Approbation.noter(requireContext(), projet, coche); remplirFichiers() }
            synchroniserEtapesManifeste()
            // 0.17.3 (Erick : « plus de paragraphe quand on coche une étape ») : ces actions restent au journal de la porte et
            // dans l'onglet Étapes (qui, quand), mais ne font plus de bulle dans le fil. Le n° avance quand même.
            val sansBulle = resources.getStringArray(R.array.jv_projet_fil_sans_bulle)
            for (m in neufs) { if (m.action !in sansBulle) ajouter(m); dernier = maxOf(dernier, m.n) }
            // 0.17.2 : la porte rend des pages bornées (taille signable par le Keystore) : on lit la suite tant qu'il en reste.
            val finPorte = e.optJSONObject("projet")?.optInt("dernier") ?: dernier
            val reste = neufs.isNotEmpty() && dernier < finPorte
            com.jarvis.jaiview.coeur.VeilleProjets.vu(requireContext(), projet, if (reste) dernier else maxOf(finPorte, dernier))
            if (reste) defile.post { if (isAdded) lire(true) }
            if (neufs.isNotEmpty()) defile.post { defile.fullScroll(View.FOCUS_DOWN) }
            if (dernier == 0 && fil.childCount == 0) dire(getString(R.string.jv_projet_vide))
            if (voixAVoix) direAVoixHaute(neufs.filter { it.de != MOI && it.action == "ecrire" })
        }, echec = { r -> if (silencieux) { if (isAdded) occuper(false) } else refus(r) })
    }

    private fun ecrire() {
        val t = champ.text.toString().trim()
        if (t.isEmpty() || occupe) return
        agir(JSONObject().put("action", "ecrire").put("texte", t), R.string.jv_projet_envoi) { champ.setText("") }
    }

    // ---- Messages ----------------------------------------------------------------------

    private val relais by lazy { com.jarvis.jaiview.coeur.SourceExterne.reglages(requireContext())?.relais }

    private fun etiquette(de: String, texte: String): Pair<String, String> {
        val r = relais ?: return de to texte
        val modeles = try { org.json.JSONObject(com.jarvis.jaiview.donnees.Reglages(requireContext()).etatPorte).optJSONObject("modeles") } catch (_: Exception) { null }
        return com.jarvis.jaiview.porte.RelaisPoste.etiquette(r, de, texte, { p -> modeles?.optJSONObject(p)?.optString("modele")?.ifEmpty { null } },
            getString(R.string.jv_projet_par_modele))
    }

    private fun ajouter(m: ProjetsPorte.Msg) {
        val c = requireContext()
        val moi = m.de == MOI
        val heure = DateFormat.getTimeFormat(c).format(Date(m.ts * 1000))
        val signe = getString(when { !m.signatureOk -> R.string.jv_projet_non_signe
            m.parSession -> R.string.jv_projet_signe_session; else -> R.string.jv_projet_signe })
        val quoi = when (m.action) {
            "creer" -> getString(R.string.jv_projet_a_cree, m.texte)
            "fermer" -> getString(R.string.jv_projet_a_ferme)
            "archiver" -> getString(if (m.texte == "true") R.string.jv_projet_a_archive else R.string.jv_projet_a_desarchive)
            "pause" -> getString(if (m.texte == "true") R.string.jv_projet_a_pause else R.string.jv_projet_a_repris)
            "retirer_fichier" -> getString(R.string.jv_projet_a_retire_fichier)
            "membres" -> getString(R.string.jv_projet_a_change_membres, m.texte)
            "etape" -> m.texte.split('\u0000').let { p ->
                if (p.size > 1) getString(R.string.jv_projet_msg_etape_attitree, p[0], p[1]) else getString(R.string.jv_projet_msg_etape, p[0]) }
            "cocher" -> m.texte.split('\u0000').let { p ->
                getString(if (p.getOrNull(1) == "true") R.string.jv_projet_msg_cochee else R.string.jv_projet_msg_decochee, titresEtapes[p[0]] ?: p[0].take(8)) }
            else -> Approbation.lire(m.texte)?.takeIf { m.de == MOI && m.signatureOk && !m.parSession }
                ?.let { a -> getString(if (a.approuve) R.string.jv_manif_a_coche else R.string.jv_manif_a_decoche, a.nom) } ?: m.texte
        }
        // 0.17.1 : réponse d'un membre externe pour un poste dont il est le MODÈLE (état signé de la porte) :
        // « jarvis (par claude-termux) ». Jamais signé comme le poste : la signature reste celle de l'auteur.
        val (nomAffiche, quoiAffiche) = if (m.action == "ecrire" && m.signatureOk) etiquette(m.de, quoi) else m.de to quoi
        val auteur = TextView(c).apply {
            setTextAppearance(D.style.jv_texte_carte)
            // Erick d'un côté ; les IA et postes de l'autre, leur nom en couleur
            setTextColor(c.getColor(when { !m.signatureOk -> D.color.jv_grave; moi -> D.color.jv_texte_secondaire; else -> D.color.jv_info }))
            text = "$nomAffiche · $heure · $signe"
        }
        val texte = TextView(c).apply {
            setTextAppearance(D.style.jv_corps); setTextColor(c.getColor(D.color.jv_texte)); setTextIsSelectable(true)
            // une seule taille pour toutes les bulles (jamais réduite pour faire entrer un message)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, TAILLE_BULLE_SP)
            setLineSpacing(0f, 1.25f); setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE)
            text = if (m.action == "ecrire") com.jarvis.jaiview.coeur.RenduTexte.rendre(c, quoiAffiche) else quoiAffiche
        }
        val bulle = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(if (moi) D.drawable.jv_bulle_toi else D.drawable.jv_bulle_ia)
            setPadding(dp(14), dp(8), dp(14), dp(10))
            addView(auteur); addView(texte)
            if (m.action == "ecrire" && !moi) addView(actions(m.de, m.texte))
        }
        fil.addView(bulle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8); gravity = if (moi) Gravity.END else Gravity.START
            if (moi) marginStart = dp(40) else marginEnd = dp(24)
        })
    }

    /** Sous un message d'un autre : copier, écouter. */
    private fun actions(de: String, texte: String): View {
        val c = requireContext()
        fun bouton(icone: Int, desc: Int, f: () -> Unit) = ImageButton(c).apply {
            setImageResource(icone); setBackgroundColor(0); imageTintList = teinte(D.color.jv_texte_secondaire)
            contentDescription = getString(desc); setOnClickListener { f() }
        }
        return LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(bouton(D.drawable.jv_ic_copier, R.string.jv_action_copier) {
                (c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(de, texte))
            }, LinearLayout.LayoutParams(dp(36), dp(36)))
            addView(bouton(D.drawable.jv_ic_ecouter, R.string.jv_action_ecouter) {
                if (lecture.parle()) lecture.taire() else if (!lecture.lire(texte)) dire(getString(R.string.jv_lecture_pas_prete))
            }, LinearLayout.LayoutParams(dp(36), dp(36)))
        }
    }

    // ---- Étapes ------------------------------------------------------------------------

    private fun remplirEtapes() {
        val c = requireContext()
        listeEtapes.removeAllViews()
        if (etapes.isEmpty()) {
            listeEtapes.addView(TextView(c).apply { setTextAppearance(D.style.jv_texte_carte); setTextColor(c.getColor(D.color.jv_texte_secondaire)); setText(R.string.jv_projet_etapes_vide) })
            return
        }
        // 27 nov. : avec un manifeste coché qui a des étapes, on dit celles qui sont retirées ou hors manifeste (elles ne comptent pas).
        val lignesManifeste = ProjetsPorte.manifesteEtapes(c, projet)?.second.orEmpty()
        for (e in etapes) {
            val place = if (lignesManifeste.isEmpty()) null else com.jarvis.jaiview.etat.EtapesManifeste.place(lignesManifeste, e.titre)
            val coche = CheckBox(c).apply {
                isChecked = e.fait
                setOnClickListener { isChecked = e.fait; confirmerCocher(e) }   // l'état vient de la porte, pas du doigt
            }
            val textes = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            textes.addView(TextView(c).apply {
                setTextAppearance(D.style.jv_corps)
                setTextColor(c.getColor(if (e.fait || place == com.jarvis.jaiview.etat.EtapesManifeste.Place.RETIREE) D.color.jv_texte_secondaire else D.color.jv_texte))
                text = e.titre
                if (e.fait) paintFlags = paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG
            })
            val detail = buildList {
                add(if (e.attitre.isEmpty()) getString(R.string.jv_projet_etape_personne) else getString(R.string.jv_projet_etape_attitre, e.attitre))
                if (e.fait) add(getString(R.string.jv_projet_etape_faite_par, e.cochePar, DateFormat.getMediumDateFormat(c).format(Date(e.cocheTs * 1000)) +
                        " " + DateFormat.getTimeFormat(c).format(Date(e.cocheTs * 1000))))
                else if (e.cochePar.isNotEmpty()) add(getString(R.string.jv_projet_etape_decochee_par, e.cochePar))
                when (place) {
                    com.jarvis.jaiview.etat.EtapesManifeste.Place.RETIREE -> add(getString(R.string.jv_projet_etape_retiree))
                    com.jarvis.jaiview.etat.EtapesManifeste.Place.HORS -> add(getString(R.string.jv_projet_etape_hors_manifeste))
                    else -> Unit
                }
            }.joinToString(" · ")
            textes.addView(TextView(c).apply {
                setTextAppearance(D.style.jv_texte_carte)
                setTextColor(c.getColor(if (e.fait) D.color.jv_ok else D.color.jv_texte_secondaire)); text = detail
            })
            listeEtapes.addView(LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, dp(6))
                addView(coche); addView(textes, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            })
        }
    }

    private fun confirmerCocher(e: ProjetsPorte.Etape) {
        val d = FenetreJv(requireContext())
        d.setContentView(R.layout.jv_confirmation)
        d.findViewById<TextView>(R.id.confirmation_titre).text = e.titre
        d.findViewById<TextView>(R.id.confirmation_texte).setText(if (e.fait) R.string.jv_projet_etape_decocher_q else R.string.jv_projet_etape_cocher_q)
        d.findViewById<View>(R.id.confirmation_annuler).setOnClickListener { d.dismiss() }
        d.findViewById<Button>(R.id.confirmation_action).apply {
            setText(if (e.fait) R.string.jv_projet_etape_decocher else R.string.jv_projet_etape_cocher)
            setOnClickListener { d.dismiss(); agir(JSONObject().put("action", "cocher").put("etape", e.id).put("fait", !e.fait), R.string.jv_projet_envoi) }
        }
        d.show()
    }

    // ---- Fichiers ----------------------------------------------------------------------

    private fun remplirFichiers() {
        val c = requireContext()
        listeFichiers.removeAllViews()
        // La vérité du projet : le manifeste coché (un seul). Ce qui n'y est pas n'est qu'une idée.
        val ck = coche
        listeFichiers.addView(TextView(c).apply {
            setTextAppearance(D.style.jv_corps)
            setTextColor(c.getColor(if (ck != null) D.color.jv_ok else D.color.jv_attention))
            text = if (ck != null) getString(R.string.jv_manif_verite, ck.nom) else getString(R.string.jv_manif_aucun)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })
        if (ferme == 0 && fichiers.none { Approbation.estManifeste(it.nom) }) {
            listeFichiers.addView(Button(c, null, 0, D.style.jv_BoutonSecondaire).apply {
                setText(R.string.jv_manif_creer); setOnClickListener { creerManifeste() }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })
        }
        if (fichiers.isEmpty()) {
            listeFichiers.addView(TextView(c).apply { setTextAppearance(D.style.jv_texte_carte); setTextColor(c.getColor(D.color.jv_texte_secondaire)); setText(R.string.jv_projet_fichiers_vide) })
            return
        }
        for (f in fichiers.reversed()) {
            listeFichiers.addView(LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL; setBackgroundResource(D.drawable.jv_carte); setPadding(dp(14), dp(10), dp(14), dp(10))
                isClickable = true; setOnClickListener { ouvrirFichier(f) }
                addView(TextView(c).apply {
                    setTextAppearance(D.style.jv_corps); setTextColor(c.getColor(D.color.jv_texte)); text = f.nom
                    setCompoundDrawablesRelativeWithIntrinsicBounds(D.drawable.jv_ic_document, 0, 0, 0); compoundDrawablePadding = dp(8)
                    compoundDrawableTintList = teinte(D.color.jv_info)
                })
                addView(TextView(c).apply {
                    setTextAppearance(D.style.jv_texte_carte); setTextColor(c.getColor(if (f.complet) D.color.jv_texte_secondaire else D.color.jv_grave))
                    text = getString(R.string.jv_projet_fichier_detail, f.de, DateFormat.getMediumDateFormat(c).format(Date(f.ts * 1000)), f.taille) +
                        if (f.complet) "" else " · " + getString(R.string.jv_projet_fichier_incomplet)
                })
                // La case « J'approuve » : seulement à côté d'un manifeste. Les autres fichiers sont des idées.
                if (Approbation.estManifeste(f.nom) && ferme == 0) {
                    val estCoche = ck?.fichier == f.id
                    addView(TextView(c).apply {
                        setTextAppearance(D.style.jv_corps)
                        setTextColor(c.getColor(if (estCoche) D.color.jv_ok else D.color.jv_info))
                        text = getString(if (estCoche) R.string.jv_manif_case_coche else R.string.jv_manif_case_vide)
                        setPadding(0, dp(10), 0, dp(4)); minHeight = dp(44); gravity = Gravity.CENTER_VERTICAL
                        setOnClickListener { cocherManifeste(f) }
                    })
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        }
    }

    /**
     * 27 nov. 2026 (Erick) : le manifeste COCHÉ crée les étapes du projet. On lit le texte du manifeste coché (une fois par
     * version : même empreinte = déjà lu), on garde ses étapes (pour le pourcentage), puis on crée celles qui manquent.
     * Jamais sans manifeste coché, jamais sur un projet fermé ou en pause.
     */
    private fun synchroniserEtapesManifeste() {
        val ctx = requireContext()
        val ck = coche
        if (ck == null) { ProjetsPorte.oublierManifesteEtapes(ctx, projet); ProjetsPorte.noterListe(ctx, projet, etapes); return }
        val gardees = ProjetsPorte.manifesteEtapes(ctx, projet)
        if (gardees != null && gardees.first == ck.empreinte) { creerEtapesManquantes(gardees.second); return }
        if (lectureManifesteEnCours) return
        val f = fichiers.firstOrNull { it.id == ck.fichier && it.complet } ?: return
        lectureManifesteEnCours = true
        lireTexteFichier(f) { texte, signe ->
            lectureManifesteEnCours = false
            if (texte == null || !signe || Approbation.empreinte(texte) != ck.empreinte) return@lireTexteFichier   // pas la vérité signée : on ne s'en sert pas
            val lignes = com.jarvis.jaiview.etat.EtapesManifeste.lire(texte)
            ProjetsPorte.noterManifesteEtapes(ctx, projet, ck.empreinte, lignes)
            ProjetsPorte.noterListe(ctx, projet, etapes)
            afficherEntete(""); remplirEtapes(); majOnglets()
            creerEtapesManquantes(lignes)
        }
    }

    private val sansAttitre = mutableListOf<String>()

    private fun creerEtapesManquantes(lignes: List<com.jarvis.jaiview.etat.EtapesManifeste.Ligne>) {
        if (ferme > 0 || pause > 0 || creationEtapesEnCours) return
        val aCreer = com.jarvis.jaiview.etat.EtapesManifeste.manquantes(lignes, etapes.map { it.titre })
            .filter { etapesTentees.add(it.id.uppercase()) }.take(60)
        if (aCreer.isEmpty()) return
        creationEtapesEnCours = true
        creerEtapeSuivante(aCreer, 0)
    }

    private fun creerEtapeSuivante(l: List<com.jarvis.jaiview.etat.EtapesManifeste.Ligne>, i: Int) {
        if (!isAdded) { creationEtapesEnCours = false; return }
        if (i >= l.size) {
            creationEtapesEnCours = false
            if (sansAttitre.isNotEmpty()) dire(getString(R.string.jv_projet_etapes_sans_attitre, sansAttitre.joinToString(", ")))
            sansAttitre.clear(); lire(true); return
        }
        val g = l[i]
        val qui = if (g.attitre == MOI || g.attitre in membres) g.attitre else ""
        // JV10 : la porte refuse une étape sans attitré ; on ne l'envoie pas, on la nomme à Erick.
        if (qui.isEmpty()) { sansAttitre.add(g.id); creerEtapeSuivante(l, i + 1); return }
        val corps = JSONObject().put("action", "etape").put("etape", ProjetsPorte.nouvelId())
            .put("titre", g.titreComplet.take(com.jarvis.jaiview.etat.EtapesManifeste.TITRE_MAX)).put("attitre", qui).put("projet", projet)
        ProjetsPorte.envoyer(this, corps, false, ok = { creerEtapeSuivante(l, i + 1) }, echec = { r -> creationEtapesEnCours = false; refus(r) })
    }

    /** Lit le texte complet d'un fichier du projet (chaque partie revérifiée avec la clé de son auteur). */
    private fun lireTexteFichier(f: ProjetsPorte.Fichier, fin: (texte: String?, signe: Boolean) -> Unit) {
        ProjetsPorte.envoyer(this, JSONObject().put("action", "lire_fichier").put("projet", projet).put("fichier", f.id), ok = { e ->
            if (!isAdded) return@envoyer
            val r = ProjetsPorte.texteFichier(requireContext(), e)
            fin(r?.first, r?.second ?: false)
        }, echec = ::refus)
    }

    /**
     * Cocher un manifeste : on montre d'abord ce qui change (rouge = retiré, vert = ajouté, gris = inchangé) par rapport
     * au manifeste coché, puis le pouce signe avec la clé d'Erick. Cocher remplace l'ancien : jamais deux vérités.
     */
    private fun cocherManifeste(f: ProjetsPorte.Fichier) {
        if (occupe) return
        val actuelle = coche
        if (actuelle?.fichier == f.id) { confirmerDecocher(f, actuelle); return }
        if (!f.complet) { dire(getString(R.string.jv_manif_refus_incomplet)); return }
        occuper(true); dire(getString(R.string.jv_manif_lecture))
        lireTexteFichier(f) { nouveau, signe ->
            if (nouveau == null || !signe) { occuper(false); dire(getString(R.string.jv_manif_refus_signature)); return@lireTexteFichier }
            val ancienFichier = actuelle?.let { a -> fichiers.firstOrNull { it.id == a.fichier } }
            if (ancienFichier == null) { occuper(false); dire(null); montrerDiff(f, null, nouveau, actuelle) }
            else lireTexteFichier(ancienFichier) { ancien, _ -> occuper(false); dire(null); montrerDiff(f, ancien, nouveau, actuelle) }
        }
    }

    private fun montrerDiff(f: ProjetsPorte.Fichier, ancien: String?, nouveau: String, actuelle: Approbation.Coche?) {
        val c = requireContext()
        val lignes = DiffLignes.comparer(ancien ?: "", nouveau)
        val (plus, moins) = DiffLignes.compte(lignes)
        val vues = if (ancien == null) lignes else DiffLignes.resume(lignes)
        val sb = android.text.SpannableStringBuilder()
        for (l in vues) {
            val debut = sb.length
            sb.append(when (l.signe) { '+' -> "+ "; '-' -> "− "; '.' -> ""; else -> "  " }).append(l.texte).append('\n')
            val (avant, fond) = when (l.signe) {
                '+' -> D.color.jv_ok to D.color.jv_ok_fond
                '-' -> D.color.jv_grave to D.color.jv_grave_fond
                else -> D.color.jv_texte_secondaire to 0
            }
            sb.setSpan(android.text.style.ForegroundColorSpan(c.getColor(avant)), debut, sb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (fond != 0) sb.setSpan(android.text.style.BackgroundColorSpan(c.getColor(fond)), debut, sb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (vues.isEmpty()) sb.append(getString(R.string.jv_manif_identique))
        val d = FenetreJv(c)
        d.setContentView(R.layout.jv_confirmation_longue)
        d.findViewById<TextView>(R.id.confirmation_titre).text = getString(R.string.jv_manif_titre_coche, f.nom) + "\n" +
            (if (actuelle != null) getString(R.string.jv_manif_remplace, actuelle.nom) else getString(R.string.jv_manif_premier)) + "\n" +
            getString(R.string.jv_manif_diff_resume, plus, moins) + "\n" + getString(R.string.jv_manif_legende)
        d.findViewById<TextView>(R.id.confirmation_texte).text = sb
        d.findViewById<View>(R.id.confirmation_annuler).setOnClickListener { d.dismiss() }
        d.findViewById<Button>(R.id.confirmation_action).apply {
            setText(R.string.jv_manif_approuver); setBackgroundResource(D.drawable.jv_bouton_principal)
            setOnClickListener {
                d.dismiss()
                if (occupe) return@setOnClickListener
                occuper(true); dire(getString(R.string.jv_manif_envoi))
                Approbation.envoyer(this@ProjetFragment, projet, f.id, f.nom, Approbation.empreinte(nouveau), actuelle?.fichier ?: "", true,
                    getString(R.string.jv_manif_empreinte_titre), getString(R.string.jv_manif_empreinte_texte, f.nom),
                    ok = { if (isAdded) { occuper(false); dire(null); lire() } }, echec = ::refus)
            }
        }
        d.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        d.show()
    }

    /** Décocher : le projet n'a plus de vérité tant qu'un autre manifeste n'est pas coché. Rien n'est effacé. */
    private fun confirmerDecocher(f: ProjetsPorte.Fichier, actuelle: Approbation.Coche) {
        val d = FenetreJv(requireContext())
        d.setContentView(R.layout.jv_confirmation)
        d.findViewById<TextView>(R.id.confirmation_titre).setText(R.string.jv_manif_decocher)
        d.findViewById<TextView>(R.id.confirmation_texte).text = getString(R.string.jv_manif_decocher_q, f.nom)
        d.findViewById<View>(R.id.confirmation_annuler).setOnClickListener { d.dismiss() }
        d.findViewById<Button>(R.id.confirmation_action).apply {
            setText(R.string.jv_manif_decocher)
            setOnClickListener {
                d.dismiss()
                if (occupe) return@setOnClickListener
                occuper(true); dire(getString(R.string.jv_manif_envoi))
                Approbation.envoyer(this@ProjetFragment, projet, f.id, f.nom, actuelle.empreinte, "", false,
                    getString(R.string.jv_manif_empreinte_titre), getString(R.string.jv_manif_empreinte_texte_retire, f.nom),
                    ok = { if (isAdded) { occuper(false); dire(null); lire() } }, echec = ::refus)
            }
        }
        d.show()
    }

    /** Le premier manifeste du projet (modèle court), déposé comme n'importe quel fichier : signé par la session d'Erick. */
    private fun creerManifeste() = deposerManifesteInitial("", montrerOnglet = true)

    private fun deposerManifesteInitial(but: String, montrerOnglet: Boolean = false) {
        if (fichiers.any { Approbation.estManifeste(it.nom) }) return
        val titre = requireArguments().getString(ARG_TITRE).orEmpty().ifBlank { getString(R.string.jv_menu_projets) }
        val date = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(Date())
        deposerTexte(Approbation.nomModele(titre), Approbation.modele(titre, but, date), montrerOnglet)
    }

    private fun ouvrirFichier(f: ProjetsPorte.Fichier) {
        if (occupe) return
        occuper(true); dire(getString(R.string.jv_projet_fichier_lecture))
        ProjetsPorte.envoyer(this, JSONObject().put("action", "lire_fichier").put("projet", projet).put("fichier", f.id), ok = { e ->
            if (!isAdded) return@envoyer
            occuper(false); dire(null)
            val (texte, ok) = ProjetsPorte.texteFichier(requireContext(), e) ?: run { dire(getString(R.string.jv_projet_refus, com.jarvis.jaiview.etat.EtatsJarvis.mots(requireContext(), "fichier_illisible"))); return@envoyer }
            if (texte.startsWith(IMAGE_PREFIXE)) { montrerImage(f, texte, ok); return@envoyer }
            val d = FenetreJv(requireContext())
            d.setContentView(R.layout.jv_confirmation_longue)
            d.findViewById<TextView>(R.id.confirmation_titre).text = f.nom + "\n" + f.de + " · " +
                getString(if (ok) R.string.jv_projet_signe else R.string.jv_projet_non_signe)
            d.findViewById<TextView>(R.id.confirmation_texte).text = texte
            d.findViewById<Button>(R.id.confirmation_annuler).apply {
                // Fermer la fenêtre ; un appui long retire le fichier (auteur ou propriétaire)
                setText(R.string.jv_projet_fermer); setOnClickListener { d.dismiss() }
            }
            d.findViewById<TextView>(R.id.confirmation_titre).setOnLongClickListener { d.dismiss(); confirmerRetirer(f); true }
            d.findViewById<Button>(R.id.confirmation_action).apply {
                setText(R.string.jv_action_partager); setBackgroundResource(D.drawable.jv_bouton_principal)
                setOnClickListener {
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_SUBJECT, f.nom).putExtra(Intent.EXTRA_TEXT, texte), null))
                }
            }
            d.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            d.show()
        }, echec = ::refus)
    }

    private fun confirmerRetirer(f: ProjetsPorte.Fichier) {
        val d = FenetreJv(requireContext())
        d.setContentView(R.layout.jv_confirmation)
        d.findViewById<TextView>(R.id.confirmation_titre).setText(R.string.jv_projet_retirer_fichier)
        d.findViewById<TextView>(R.id.confirmation_texte).text = getString(R.string.jv_projet_retirer_fichier_q, f.nom)
        d.findViewById<View>(R.id.confirmation_annuler).setOnClickListener { d.dismiss() }
        d.findViewById<Button>(R.id.confirmation_action).apply {
            setText(R.string.jv_projet_retirer_fichier); setBackgroundResource(D.drawable.jv_bouton_grave)
            setOnClickListener { d.dismiss(); agir(JSONObject().put("action", "retirer_fichier").put("fichier", f.id), R.string.jv_projet_envoi) }
        }
        d.show()
    }

    private fun montrerImage(f: ProjetsPorte.Fichier, texte: String, signe: Boolean) {
        val bmp = try {
            val o = java.util.Base64.getDecoder().decode(texte.removePrefix(IMAGE_PREFIXE))
            android.graphics.BitmapFactory.decodeByteArray(o, 0, o.size)
        } catch (_: Exception) { null } ?: run { dire(getString(R.string.jv_projet_refus, com.jarvis.jaiview.etat.EtatsJarvis.mots(requireContext(), "image_illisible"))); return }
        val c = requireContext()
        val d = FenetreJv(c)
        d.setContentView(LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundResource(D.drawable.jv_carte); setPadding(dp(16), dp(16), dp(16), dp(12))
            addView(TextView(c).apply { setTextAppearance(D.style.jv_etat); text = f.nom + "\n" + f.de + " · " + getString(if (signe) R.string.jv_projet_signe else R.string.jv_projet_non_signe) })
            addView(android.widget.ImageView(c).apply { setImageBitmap(bmp); adjustViewBounds = true },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(12) })
            addView(LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END
                addView(Button(c, null, 0, D.style.jv_BoutonSecondaire).apply { setText(R.string.jv_projet_retirer_fichier); setOnClickListener { d.dismiss(); confirmerRetirer(f) } })
                addView(Button(c, null, 0, D.style.jv_BoutonPrincipal).apply { setText(R.string.jv_projet_fermer); setOnClickListener { d.dismiss() } },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(10) })
            })
        })
        d.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        d.show()
    }

    /** Dépose un fichier TEXTE (UTF-8 strict, sans caractères de contrôle), en parties signées une à une. */
    private fun deposer(uri: Uri) {
        val c = requireContext()
        val brut = try {
            c.contentResolver.openInputStream(uri)?.use { it.readNBytes(ProjetsPorte.PARTIE_MAX * ProjetsPorte.PARTIES_MAX * 4 + 1) }
        } catch (_: Exception) { null } ?: run { dire(getString(R.string.jv_projet_fichier_illisible)); return }
        val texte = try {
            java.nio.charset.StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(brut)).toString().removePrefix("﻿")
        } catch (_: Exception) { dire(getString(R.string.jv_projet_fichier_pas_texte)); return }
        if (texte.isBlank() || texte.any { Character.isISOControl(it) && it != '\n' && it != '\r' && it != '\t' }) {
            dire(getString(R.string.jv_projet_fichier_pas_texte)); return
        }
        deposerTexte(nomDe(uri, "document.txt"), texte)
    }

    private fun nomDe(uri: Uri, defaut: String): String = (try {
        requireContext().contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { k -> if (k.moveToFirst()) k.getString(0) else null }
    } catch (_: Exception) { null } ?: defaut)
        .replace('/', '_').replace('\\', '_').filter { !Character.isISOControl(it) }.trim().take(110).ifEmpty { defaut }

    /**
     * Photo : réduite (1280 px au plus) et compressée en JPEG jusqu'à tenir dans un fichier du projet,
     * déposée en texte « data:image/jpeg;base64,… » (la porte ne garde que du texte signé).
     */
    private fun deposerImage(source: android.graphics.Bitmap, nom: String, apres: () -> Unit = {}) {
        Thread {
            val texte = com.jarvis.jaiview.coeur.ImagesChat.versTexte(source)
            principal.post {
                if (!isAdded) return@post
                if (texte == null) { dire(getString(R.string.jv_projet_fichier_trop_gros)); apres() } else deposerTexte(nom, texte, apres = apres)
            }
        }.start()
    }

    private fun deposerTexte(nom: String, texte: String, montrerOnglet: Boolean = true, apres: () -> Unit = {}) {
        val parties = texte.chunked(ProjetsPorte.PARTIE_MAX)
        if (parties.size > ProjetsPorte.PARTIES_MAX) { dire(getString(R.string.jv_projet_fichier_trop_gros)); return }
        val fid = ProjetsPorte.nouvelId()
        occuper(true)
        fun partie(i: Int) {
            if (!isAdded) return
            if (i > parties.size) { occuper(false); if (montrerOnglet) montrer(2); lire(); apres(); return }
            dire(getString(R.string.jv_projet_fichier_envoi, nom, i, parties.size))
            val corps = JSONObject().put("action", "fichier").put("projet", projet).put("fichier", fid).put("nom", nom)
                .put("partie", i).put("parties", parties.size).put("texte", parties[i - 1])
            ProjetsPorte.envoyer(this, corps, ok = { partie(i + 1) }, echec = ::refus)
        }
        partie(1)
    }

    /** La même feuille que le chat de Jarvis : Photos, Appareil photo, Fichiers. */
    private fun feuilleJoindre() {
        val d = Dialog(requireContext(), D.style.jv_FeuilleBas).apply {
            setContentView(R.layout.feuille_joindre)
            window?.setGravity(Gravity.BOTTOM)
            window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        d.findViewById<TextView>(R.id.joindre_note).setText(R.string.jv_projet_joindre_note)
        d.findViewById<View>(R.id.joindre_photos).setOnClickListener { d.dismiss(); choisirImage.launch("image/*") }
        d.findViewById<View>(R.id.joindre_appareil).setOnClickListener { d.dismiss(); prendrePhoto.launch(null) }
        d.findViewById<View>(R.id.joindre_fichiers).setOnClickListener { d.dismiss(); choisirFichier.launch(arrayOf("text/*", "application/json")) }
        d.findViewById<Button>(R.id.joindre_annuler).setOnClickListener { d.dismiss() }
        d.show()
    }

    // ---- Membres -----------------------------------------------------------------------

    private fun fenetreMembres() {
        val c = requireContext()
        val invitables = ProjetsPorte.invitables(c)
        val d = FenetreJv(c)
        val cases = ArrayList<Pair<String, CheckBox>>()
        val liste = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        for ((nom, type) in invitables) {
            val cb = CheckBox(c).apply {
                text = getString(if (type == "externe") R.string.jv_projet_membre_externe else R.string.jv_projet_membre_poste, nom)
                setTextColor(c.getColor(D.color.jv_texte)); isChecked = nom in membres
            }
            liste.addView(cb); cases += nom to cb
        }
        val manquants = ProjetsPorte.postesManquants(c)
        val note = TextView(c).apply {
            setTextAppearance(D.style.jv_libelle); setPadding(0, dp(10), 0, 0)
            text = getString(R.string.jv_projet_membres_note) + "\n" + getString(R.string.jv_projet_membres_aide) +
                (if (manquants.isEmpty()) "" else "\n" + getString(R.string.jv_projet_membres_manquants, manquants.joinToString(", ")))
        }
        val boite = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundResource(D.drawable.jv_carte); setPadding(dp(20), dp(20), dp(20), dp(16))
            addView(TextView(c).apply { setTextAppearance(D.style.jv_etat); setText(R.string.jv_projet_membres_titre) })
            addView(liste)
            addView(note)
            addView(LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END; setPadding(0, dp(12), 0, 0)
                addView(Button(c, null, 0, D.style.jv_BoutonSecondaire).apply { setText(R.string.jv_annuler); setOnClickListener { d.dismiss() } })
                addView(Button(c, null, 0, D.style.jv_BoutonPrincipal).apply {
                    setText(R.string.jv_projet_membres_valider)
                    setOnClickListener {
                        val choisis = cases.filter { it.second.isChecked }.map { it.first }
                        d.dismiss()
                        if (choisis.toSet() == membres.toSet()) return@setOnClickListener
                        confirmerMembres(choisis)
                    }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(10) })
            })
        }
        d.setContentView(android.widget.FrameLayout(c).apply { setPadding(dp(20), dp(20), dp(20), dp(20)); addView(boite) })
        d.show()
    }

    /** Projet terminé : fermé pour tous les membres ; rien n'est effacé, il se range dans « Projets terminés ». */
    private fun confirmerFermer() {
        val d = FenetreJv(requireContext())
        d.setContentView(R.layout.jv_confirmation)
        d.findViewById<TextView>(R.id.confirmation_titre).setText(R.string.jv_projet_fermer_projet)
        d.findViewById<TextView>(R.id.confirmation_texte).text = getString(R.string.jv_projet_fermer_q, membres.joinToString(", ").ifEmpty { "—" })
        d.findViewById<View>(R.id.confirmation_annuler).setOnClickListener { d.dismiss() }
        d.findViewById<Button>(R.id.confirmation_action).apply {
            setText(R.string.jv_projet_fermer_projet)
            setOnClickListener { d.dismiss(); agir(JSONObject().put("action", "fermer"), R.string.jv_projet_envoi) }
        }
        d.show()
    }

    /** Dit en mots clairs qui entre et qui sort, avant de signer. */
    private fun confirmerMembres(choisis: List<String>) {
        val entrent = choisis - membres.toSet(); val sortent = membres - choisis.toSet()
        val d = FenetreJv(requireContext())
        d.setContentView(R.layout.jv_confirmation)
        d.findViewById<TextView>(R.id.confirmation_titre).setText(R.string.jv_projet_membres_titre)
        d.findViewById<TextView>(R.id.confirmation_texte).text = buildString {
            if (entrent.isNotEmpty()) append(getString(R.string.jv_projet_membres_entrent, entrent.joinToString(", "))).append("\n")
            if (sortent.isNotEmpty()) append(getString(R.string.jv_projet_membres_sortent, sortent.joinToString(", "))).append("\n")
            append(getString(R.string.jv_projet_membres_droits))
        }
        d.findViewById<View>(R.id.confirmation_annuler).setOnClickListener { d.dismiss() }
        d.findViewById<Button>(R.id.confirmation_action).apply {
            setText(R.string.jv_projet_membres_valider)
            setOnClickListener { d.dismiss(); agir(JSONObject().put("action", "membres").put("membres", JSONArray(choisis)), R.string.jv_projet_envoi) }
        }
        d.show()
    }

    // ---- Dictée et mode voix (sur le téléphone) -----------------------------------------

    private fun microPermis() = ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /**
     * Dictée continue (micro) ou voix à voix (bouton voix). Les mots s'écrivent en direct dans la
     * zone de texte ; une pause ne coupe rien (l'écoute repart aussitôt) ; la flèche orange termine
     * le message et l'envoie ; X arrête (le texte reste dans la zone).
     */
    private fun commencerVoix(aVoix: Boolean) {
        if (!dictee.disponible()) { dire(getString(R.string.jv_dictee_indisponible)); return }
        modeVoix = true; voixAVoix = aVoix
        barreVoix.visibility = if (aVoix) View.VISIBLE else View.GONE
        rangeeDictee.visibility = View.VISIBLE; onde.vider()
        debutDictee = System.currentTimeMillis(); principal.removeCallbacks(tic); principal.post(tic)
        majBoutons()
        if (aVoix) lecture.parle()   // réveille la synthèse
        voixBase = champ.text.toString().trim()
        if (!microPermis()) { demandeMicro.launch(Manifest.permission.RECORD_AUDIO); return }
        ecouterVoix()
    }

    /** Un seul module de voix (coeur/DicteeLocale), le même que la conversation. */
    private val rappelsVoix = object : DicteeLocale.Rappels {
        override fun texte(total: String) { if (modeVoix) montrerVoix(total) }
        override fun volume(db: Float) { if (modeVoix) onde.pousser(db) }
        override fun arret(message: Int) {
            if (!modeVoix || !isAdded) return
            onde.vider(); dire(getString(message))
            if (voixAVoix) { etatVoix.setText(message); anneauVoix.arreter() }
        }
    }

    private fun ecouterVoix() {
        if (!modeVoix || !isAdded) return
        if (voixAVoix) { etatVoix.setText(R.string.jv_projet_voix_ecoute); anneauVoix.reflechir() }
        when {
            dictee.enEcoute() -> Unit
            ecoute -> dictee.reprendre()
            else -> ecoute = dictee.demarrer(rappelsVoix, voixBase)
        }
    }

    private fun montrerVoix(t: String) {
        champ.setText(t); champ.setSelection(champ.text.length)
    }

    /** La flèche orange : fin du message, envoi. En voix à voix, on attend ensuite les réponses. */
    private fun envoyerVoix() {
        val t = champ.text.toString().trim()
        dictee.pause(); dictee.vider()
        voixBase = ""
        if (t.isEmpty()) { if (voixAVoix) ecouterVoix() else finirVoix(); return }
        if (!voixAVoix) { finirVoix(); ecrire(); return }
        etatVoix.setText(R.string.jv_projet_voix_envoi)
        agirVoix(t)
    }

    private fun agirVoix(t: String) {
        if (occupe) { principal.postDelayed({ agirVoix(t) }, 800); return }
        agir(JSONObject().put("action", "ecrire").put("texte", t), R.string.jv_projet_envoi) { champ.setText(""); attendreReponses() }
    }

    /** Après l'envoi : on relit souvent ; une réponse d'un autre membre est lue à voix haute, puis on réécoute. */
    private fun attendreReponses() {
        if (!voixAVoix) return
        attenteVoix = System.currentTimeMillis()
        etatVoix.setText(R.string.jv_projet_voix_attente); anneauVoix.reflechir()
        principal.removeCallbacks(relecture); principal.postDelayed(relecture, VOIX_RELECTURE_MS)
    }

    private fun direAVoixHaute(neufs: List<ProjetsPorte.Msg>) {
        if (attenteVoix == 0L) return            // on n'attend rien : on écoute Erick, on ne lui coupe pas la parole
        if (neufs.isEmpty()) {
            if (System.currentTimeMillis() - attenteVoix > VOIX_ATTENTE_MAX_MS) {
                attenteVoix = 0; dire(getString(R.string.jv_projet_voix_rien))
                ecouterVoix()
            }
            return
        }
        attenteVoix = 0
        val texte = neufs.joinToString("\n") { getString(R.string.jv_projet_voix_dit, it.de, it.texte) }
        etatVoix.setText(R.string.jv_voix_parle)
        if (!lecture.lire(texte, Runnable { if (modeVoix && isAdded) ecouterVoix() })) ecouterVoix()
    }

    private fun finirVoix() {
        modeVoix = false; voixAVoix = false; attenteVoix = 0; voixBase = ""
        dictee.arreter(); ecoute = false; lecture.taire(); anneauVoix.arreter(); onde.vider()
        principal.removeCallbacks(tic)
        barreVoix.visibility = View.GONE; rangeeDictee.visibility = View.GONE; majBoutons()
    }

    companion object {
        /** Refus de la porte pour un projet en pause (porte/porte.py, PROJET_EN_PAUSE). */
        private const val RAISON_PAUSE = "projet_en_pause"
        const val ARG_PROJET = "projet"
        const val ARG_TITRE = "titre"
        const val ARG_MEMBRES = "membres"
        const val ARG_CREER = "creer"
        const val TEXTE_MAX = 16000
        private const val IMAGE_PREFIXE = "data:image/jpeg;base64,"
        private const val TAILLE_BULLE_SP = 16f
        private const val RELECTURE_MS = 15_000L
        private const val VOIX_RELECTURE_MS = 6_000L
        private const val VOIX_ATTENTE_MAX_MS = 180_000L

        const val ARG_BUT = "but"

        fun pour(projet: String, titre: String, membres: List<String>, creer: Boolean, but: String = "") = ProjetFragment().apply {
            arguments = Bundle().apply {
                putString(ARG_PROJET, projet); putString(ARG_TITRE, titre); putString(ARG_BUT, but)
                putStringArrayList(ARG_MEMBRES, ArrayList(membres)); putBoolean(ARG_CREER, creer)
            }
        }
    }
}

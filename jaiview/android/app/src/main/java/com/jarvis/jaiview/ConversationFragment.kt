package com.jarvis.jaiview

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import com.jarvis.jaiview.coeur.AucuneSource
import com.jarvis.jaiview.coeur.DecoupeReponse
import com.jarvis.jaiview.coeur.SourceExemple
import com.jarvis.jaiview.coeur.SourceReponse
import com.jarvis.jaiview.donnees.Auteur
import com.jarvis.jaiview.donnees.Config
import com.jarvis.jaiview.donnees.Depot
import com.jarvis.jaiview.donnees.Message
import com.jarvis.jaiview.ui.AnneauReflexion
import com.jaivu.design.R as D

/**
 * Le chat (maquette Jaivu-chat) pour un poste : Jarvis par défaut, ou un des 6 autres.
 *
 * Ce qui marche vraiment : écrire, garder la conversation sur le téléphone, joindre un
 * fichier (gardé sur le téléphone), copier, partager, donner un avis (gardé ici).
 * Ce qui n'est pas relié : aucune source de réponse (pas de porte, pas de modèle). Le chat
 * le dit au lieu d'inventer une réponse. Dictée et voix à voix : écrans seulement, le
 * module voix sera intégré tel quel (pas recodé).
 *
 * Mode exemple (ouvert depuis Réglages) : bandeau visible, réponses des maquettes rejouées,
 * rien n'est enregistré.
 */
class ConversationFragment : Fragment() {

    /** Ce que le chat demande à l'activité : le titre de la barre et le rafraîchissement du panneau. */
    interface Hote {
        fun titreEcran(titre: String, sousTitre: String)
        fun conversationsChangees()
    }

    private lateinit var fil: LinearLayout
    private lateinit var defilement: ScrollView
    private lateinit var champ: EditText
    private lateinit var boutonMicro: ImageButton
    private val dictee by lazy { com.jarvis.jaiview.coeur.DicteeLocale(requireContext()) }
    private val lecture by lazy { com.jarvis.jaiview.coeur.LectureLocale(requireContext()) }
    private val demandeMicro = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        view?.let { v ->
            if (modeVoix) { if (ok) ecouterVoix(v) else voixEtat(v, R.string.jv_dictee_micro_refuse, false) }
            else if (ok) commencerDictee(v) else arretDictee(v, R.string.jv_dictee_micro_refuse)
        }
    }
    private lateinit var boutonVoix: ImageButton
    private lateinit var pieceJointe: TextView
    private lateinit var boutonEnvoyer: ImageButton

    private val depot by lazy { Depot.de(requireContext()) }
    private val config by lazy { Config.de(requireContext()) }

    private var conversationId: String? = null
    private lateinit var poste: String
    private var exemple = false
    private var source: SourceReponse = AucuneSource
    /** Porte locale sans modèle : la conversation reste utilisable, on dit pourquoi personne ne répond. */
    private var sansModele = false
    private var enCours = false
    private var derniereQuestion: String? = null
    private var jointe: String? = null
    /** 3 déc. : les images jointes, prêtes à partir (plusieurs d'un coup) ; l'agent les reçoit comme de vraies images. */
    private val images = ArrayList<com.jarvis.jaiview.coeur.ImageJointe>()
    private val principalImages = android.os.Handler(android.os.Looper.getMainLooper())

    private val choisirImage = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        val place = com.jarvis.jaiview.coeur.ImagesChat.MAX_PAR_ENVOI - images.size
        if (uris.size > place) Toast.makeText(requireContext(), getString(R.string.jv_chat_images_trop, com.jarvis.jaiview.coeur.ImagesChat.MAX_PAR_ENVOI), Toast.LENGTH_SHORT).show()
        val ctx = requireContext().applicationContext
        for (u in uris.take(place.coerceAtLeast(0))) {
            val nom = nomUri(u)
            Thread {
                val t = com.jarvis.jaiview.coeur.ImagesChat.lire(ctx, u)?.let { com.jarvis.jaiview.coeur.ImagesChat.versTexte(it) }
                principalImages.post { if (isAdded) ajouterImage(nom, t) }
            }.start()
        }
    }
    private val choisirFichier = registerForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(::joindreUri) }
    private val prendrePhoto = registerForActivityResult(ActivityResultContracts.TakePicturePreview()) { bmp ->
        if (bmp != null) {
            val nom = "photo-" + java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.ROOT).format(java.util.Date()) + ".jpg"
            Thread { val t = com.jarvis.jaiview.coeur.ImagesChat.versTexte(bmp); principalImages.post { if (isAdded) ajouterImage(nom, t) } }.start()
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(R.layout.fragment_conversation, container, false)

    override fun onViewCreated(vue: View, savedInstanceState: Bundle?) {
        val args = requireArguments()
        exemple = args.getBoolean(ARG_EXEMPLE, false)
        poste = args.getString(ARG_POSTE) ?: config.posteDefaut
        conversationId = savedInstanceState?.getString(ARG_CONV) ?: args.getString(ARG_CONV)

        fil = vue.findViewById(R.id.fil)
        defilement = vue.findViewById(R.id.defilement)
        champ = vue.findViewById(R.id.champ)
        boutonMicro = vue.findViewById(R.id.bouton_micro)
        boutonVoix = vue.findViewById(R.id.bouton_voix)
        pieceJointe = vue.findViewById(R.id.piece_jointe)

        champ.hint = getString(R.string.jv_chat_champ, nomPoste())
        vue.findViewById<View>(R.id.bandeau_exemple).visibility = if (exemple) View.VISIBLE else View.GONE

        if (exemple) {
            source = SourceExemple(
                listOf(
                    getString(R.string.jv_exemple_etape_1) to getString(R.string.jv_exemple_etape_1_detail),
                    getString(R.string.jv_exemple_etape_2) to getString(R.string.jv_exemple_etape_2_detail),
                    getString(R.string.jv_exemple_etape_3) to null
                ),
                getString(R.string.jv_exemple_reponse)
            )
            champ.setText(R.string.jv_exemple_question)
        } else {
            conversationId?.let { id -> depot.conversation(id)?.messages?.forEach(::afficherMessage) }
            // Série jarvis : la porte est reliée (guichet + table signée). Série jaivu : rien.
            // Porte dans l'app (0.16.0) : aucun poste ni modèle n'y répond → aucune source, message clair.
            val rg = com.jarvis.jaiview.coeur.Guichet.reglages(requireContext())
            sansModele = rg?.local == true
            if (rg != null && !rg.local) source = com.jarvis.jaiview.coeur.SourcePorte(this)
            // 0.17.0 : source externe choisie dans Réglages (ex. claude-termux « Jarvis-code ») : elle passe avant.
            if (rg != null) com.jarvis.jaiview.coeur.SourceExterne.choisie(requireContext())?.let {
                source = com.jarvis.jaiview.coeur.SourceExterne(this, it.membre); sansModele = false
            }
            // 3 déc. (Erick : « chaque chat répond avec son modèle ») : un poste dont le MODÈLE, dans l'état signé de la porte,
            // est un membre externe (Jarvis, Claude Backend, Claude Frontend…) passe par ce membre, sous la marque du poste.
            if (rg != null) modeleExterneDuPoste()?.let { m ->
                source = com.jarvis.jaiview.coeur.SourceExterne(this, m, poste); sansModele = false
            }
        }
        annoncerTitre()

        boutonEnvoyer = vue.findViewById(R.id.bouton_envoyer)
        boutonEnvoyer.setOnClickListener { envoyer() }
        champ.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) = majBoutons()
        })
        majBoutons()
        champ.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_SEND) { envoyer(); true } else false
        }
        vue.findViewById<View>(R.id.bouton_joindre).setOnClickListener { feuilleJoindre() }
        boutonMicro.setOnClickListener { if (enCours) arreterReponse() else ouvrirDictee(vue) }
        boutonVoix.setOnClickListener { ouvrirVoix(vue) }
        vue.findViewById<View>(R.id.dictee_annuler).setOnClickListener { dictee.arreter(); montrerDictee(vue, false) }
        vue.findViewById<View>(R.id.dictee_envoyer).setOnClickListener {
            dictee.arreter(); montrerDictee(vue, false)
            if (champ.text.isNotBlank()) envoyer()
        }
        vue.findViewById<View>(R.id.voix_fermer).setOnClickListener { fermerVoix(vue) }
        vue.findViewById<View>(R.id.voix_terminer).setOnClickListener { fermerVoix(vue) }
        vue.findViewById<View>(R.id.voix_couper).setOnClickListener { couperVoix(vue) }
        vue.findViewById<View>(R.id.voix_ecrire).setOnClickListener {
            fermerVoix(vue)
            champ.requestFocus()
            (requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .showSoftInput(champ, InputMethodManager.SHOW_IMPLICIT)
        }
        descendre()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        conversationId?.let { outState.putString(ARG_CONV, it) }
    }

    override fun onDestroyView() {
        source.detacher()
        dictee.arreter()
        lecture.fermer()
        super.onDestroyView()
    }

    /** Identifiant de la conversation affichée (null tant que rien n'a été écrit). */
    fun conversation(): String? = if (exemple) null else conversationId

    /** Le membre externe qui est le modèle de ce poste (état signé de la porte, gardé dans les réglages), s'il est proposé. */
    private fun modeleExterneDuPoste(): String? = try {
        val m = org.json.JSONObject(com.jarvis.jaiview.donnees.Reglages(requireContext()).etatPorte)
            .optJSONObject("modeles")?.optJSONObject(poste)?.optString("modele").orEmpty()
        m.takeIf { it.isNotEmpty() && com.jarvis.jaiview.coeur.SourceExterne.proposees(requireContext()).any { s -> s.membre == it } }
    } catch (_: Exception) { null }

    private fun nomPoste(): String = config.poste(poste)?.nom ?: poste

    private fun annoncerTitre() {
        val titre = when {
            exemple -> getString(R.string.jv_exemple_titre)
            else -> conversationId?.let { depot.conversation(it)?.titre } ?: getString(R.string.jv_conv_nouvelle)
        }
        (activity as? Hote)?.titreEcran(titre, nomPoste())
    }

    // ---- Envoi -------------------------------------------------------------------------

    private fun envoyer() {
        if (enCours) return
        var texte = champ.text.toString().trim()
        jointe?.let { texte = if (texte.isEmpty()) getString(R.string.jv_joindre_ligne, it) else texte + "\n" + getString(R.string.jv_joindre_ligne, it) }
        val parties = ArrayList(images)
        // l'historique du téléphone garde le NOM des images ; l'image elle-même part dans le projet de la conversation
        for (im in parties) texte = if (texte.isEmpty()) getString(R.string.jv_joindre_ligne, im.nom) else texte + "\n" + getString(R.string.jv_joindre_ligne, im.nom)
        val propre = Depot.nettoyer(texte, Depot.TEXTE_MAX) ?: return
        champ.setText("")
        jointe = null
        images.clear()
        pieceJointe.visibility = View.GONE

        val m = Message(Auteur.TOI, propre, parVoix, System.currentTimeMillis())
        parVoix = false
        if (!exemple) {
            val id = conversationId ?: depot.nouvelleConversation(poste, propre, requireArguments().getString(ARG_CANAL)).id
                .also { conversationId = it }
            depot.ajouter(id, m, propre)
            annoncerTitre()
            (activity as? Hote)?.conversationsChangees()
        }
        afficherMessage(m)
        demander(propre, parties)
    }

    private fun demander(question: String, parties: List<com.jarvis.jaiview.coeur.ImageJointe> = emptyList()) {
        derniereQuestion = question
        val bloc = nouveauBlocIa()
        val anneau = bloc.findViewById<AnneauReflexion>(R.id.anneau)
        val etape = bloc.findViewById<TextView>(R.id.etape)
        val bulle = bloc.findViewById<TextView>(R.id.bulle)
        val etapes = bloc.findViewById<LinearLayout>(R.id.etapes)
        val detail = bloc.findViewById<ImageButton>(R.id.detail)
        detail.setOnClickListener {
            val ouvert = etapes.visibility == View.VISIBLE
            etapes.visibility = if (ouvert) View.GONE else View.VISIBLE
            detail.setImageResource(if (ouvert) D.drawable.jv_ic_chevron_bas else D.drawable.jv_ic_chevron_haut)
        }
        val texte = StringBuilder()
        // JV1 : en mode voix, la réponse est lue phrase par phrase dès qu'elle arrive (pas le bloc entier à la fin).
        val flux = com.jarvis.jaiview.coeur.Phrases.Flux()
        var parlePhrase = false
        val lectureOuverte = modeVoix && lecture.commencer(Runnable { if (modeVoix && isAdded) view?.let { ecouterVoix(it) } })
        fun dire(phrases: List<String>) {
            if (!lectureOuverte || phrases.isEmpty()) return
            if (!parlePhrase) { parlePhrase = true; view?.let { voixEtat(it, R.string.jv_voix_parle, true) } }
            for (ph in phrases) lecture.ajouter(ph)
        }

        // La réponse est gardée par la source elle-même, même si l'écran est quitté entre-temps.
        val idConv = conversationId
        if (!exemple && idConv != null) {
            val d = depot
            val ctxApp = requireContext().applicationContext
            source.garder { t ->
                Depot.nettoyer(DecoupeReponse.aGarder(ctxApp, t, Depot.TEXTE_MAX), Depot.TEXTE_MAX)?.let {
                    d.ajouter(idConv, Message(Auteur.IA, it, false, System.currentTimeMillis()), null)
                }
            }
        }
        // Attente du poste : UNE ligne avec chronomètre (n° 309), mise à jour chaque seconde.
        var ligneAttente: TextView? = null
        var attenteDepuis = 0L
        val tic = object : Runnable {
            override fun run() {
                val l = ligneAttente ?: return
                if (!isAdded) return
                val s = ((System.currentTimeMillis() - attenteDepuis) / 1000).toInt().coerceAtLeast(0)
                val ligne = getString(R.string.jv_attente_chrono, nomPoste(), s)
                l.text = ligne; etape.text = ligne
                l.postDelayed(this, 1000L)
            }
        }
        fun finAttente() { ligneAttente?.removeCallbacks(tic); ligneAttente = null }
        val lance = source.demander(poste, question, rappels = object : SourceReponse.Rappels {
            override fun etape(t: String, d: String?) {
                finAttente()
                etape.text = t
                detail.visibility = View.VISIBLE
                ajouterEtape(etapes, t, d)
            }
            override fun attente(depuisMs: Long) {
                if (ligneAttente != null) return
                attenteDepuis = depuisMs
                detail.visibility = View.VISIBLE
                ligneAttente = ajouterEtape(etapes, getString(R.string.jv_attente_chrono, nomPoste(), 0), null)
                tic.run()
            }
            override fun morceau(t: String) {
                texte.append(t)
                val corps = DecoupeReponse.decouper(requireContext(), texte.toString()).corps
                bulle.visibility = if (corps.isEmpty()) View.GONE else View.VISIBLE
                bulle.text = com.jarvis.jaiview.coeur.RenduTexte.rendre(requireContext(), corps)
                if (lectureOuverte) dire(flux.pousser(corps))
                descendre()
            }
            override fun tardive(t: String) {
                if (!isAdded) return
                afficherMessage(Message(Auteur.IA, t, false, System.currentTimeMillis()))
                (activity as? Hote)?.conversationsChangees()
                // JV1 : une réponse tardive est lue aussi quand le mode voix est ouvert.
                if (modeVoix) { dictee.pause(); view?.let { v -> repondreAVoixHaute(v, DecoupeReponse.decouper(requireContext(), t).corps) } }
                descendre()
            }
            override fun fin(secondes: Int) {
                finAttente()
                if (!exemple) (activity as? Hote)?.conversationsChangees()
                anneau.arreter()
                etape.text = getString(R.string.jv_reflexion_fin, secondes)
                etape.setTextColor(requireContext().getColor(D.color.jv_texte_secondaire))
                finReponse()
                val r = DecoupeReponse.decouper(requireContext(), texte.toString())
                remplirPanneau(etapes, r)
                detail.visibility = View.VISIBLE
                brancherActions(bloc, r.corps)
                if (lectureOuverte) { dire(flux.finir(r.corps)); lecture.terminer() }
                else if (modeVoix) view?.let { v -> repondreAVoixHaute(v, r.corps) }
                descendre()
            }
        }, images = parties)

        if (lance) {
            enCours = true
            anneau.reflechir()
            etape.text = getString(R.string.jv_reflexion_debut)
            boutonMicro.setImageResource(D.drawable.jv_ic_stop)
            boutonMicro.contentDescription = getString(R.string.jv_reponse_arreter)
            boutonMicro.imageTintList = android.content.res.ColorStateList.valueOf(requireContext().getColor(D.color.jv_texte))
            majBoutons()
        } else {
            // Rien n'est relié : on le dit, on n'invente pas de réponse.
            anneau.arreter()
            etape.text = getString(if (sansModele) R.string.jv_sans_modele_chat else R.string.jv_pas_relie_chat, nomPoste())
            if (lectureOuverte) lecture.taire()
            if (modeVoix) view?.let { v -> voixEtat(v, R.string.jv_voix_pas_relie, false) }
        }
        descendre()
    }

    /**
     * Pied : texte (ou pièce jointe) présent et pas de réponse en cours → bouton d'envoi carré à
     * flèche montante à la place du micro et de la voix ; sinon micro + voix (ou Arrêter).
     */
    private fun majBoutons() {
        val aEnvoyer = !enCours && (champ.text.isNotBlank() || jointe != null || images.isNotEmpty())
        boutonEnvoyer.visibility = if (aEnvoyer) View.VISIBLE else View.GONE
        boutonMicro.visibility = if (aEnvoyer) View.GONE else View.VISIBLE
        boutonVoix.visibility = if (aEnvoyer || enCours) View.GONE else View.VISIBLE
    }

    private fun arreterReponse() {
        source.arreter()
        finReponse()
    }

    private fun finReponse() {
        enCours = false
        boutonMicro.setImageResource(D.drawable.jv_ic_micro)
        boutonMicro.contentDescription = getString(R.string.jv_chat_dicter)
        boutonMicro.imageTintList = android.content.res.ColorStateList.valueOf(requireContext().getColor(D.color.jv_info))
        majBoutons()
    }

    // ---- Affichage ---------------------------------------------------------------------

    private fun largeurBulle(): Int = (resources.displayMetrics.widthPixels * 0.86f).toInt()

    private fun afficherMessage(m: Message) {
        if (m.auteur == Auteur.TOI) {
            val v = layoutInflater.inflate(R.layout.jv_message_toi, fil, false)
            val auteur = v.findViewById<TextView>(R.id.auteur)
            if (m.voix) {
                auteur.setText(R.string.jv_chat_toi_voix)
                auteur.setCompoundDrawablesRelativeWithIntrinsicBounds(D.drawable.jv_ic_voix, 0, 0, 0)
            }
            v.findViewById<TextView>(R.id.bulle).apply { maxWidth = largeurBulle(); text = m.texte }
            fil.addView(v)
        } else {
            val v = nouveauBlocIa()
            val r = DecoupeReponse.decouper(requireContext(), m.texte)
            v.findViewById<TextView>(R.id.bulle).apply { visibility = View.VISIBLE; text = com.jarvis.jaiview.coeur.RenduTexte.rendre(requireContext(), r.corps) }
            if (r.reflexion == null && r.gestes.isEmpty()) {
                v.findViewById<View>(R.id.reflexion).visibility = View.GONE
            } else {
                // Réponse gardée : le panneau replié redonne la réflexion et les gestes.
                v.findViewById<AnneauReflexion>(R.id.anneau).arreter()
                v.findViewById<TextView>(R.id.etape).text = getString(R.string.jv_reflexion_titre)
                val etapes = v.findViewById<LinearLayout>(R.id.etapes)
                val detail = v.findViewById<ImageButton>(R.id.detail)
                detail.visibility = View.VISIBLE
                detail.setOnClickListener {
                    val ouvert = etapes.visibility == View.VISIBLE
                    etapes.visibility = if (ouvert) View.GONE else View.VISIBLE
                    detail.setImageResource(if (ouvert) D.drawable.jv_ic_chevron_bas else D.drawable.jv_ic_chevron_haut)
                }
                remplirPanneau(etapes, r)
            }
            brancherActions(v, r.corps)
        }
    }

    private fun nouveauBlocIa(): View {
        val v = layoutInflater.inflate(R.layout.jv_message_ia, fil, false)
        v.findViewById<TextView>(R.id.auteur).text = nomPoste()
        v.findViewById<TextView>(R.id.bulle).maxWidth = largeurBulle()
        fil.addView(v)
        return v
    }

    /** Panneau « A réfléchi » : les gestes (✓ / ✗), puis la réflexion du modèle, ou le dire s'il ne l'a pas montrée. */
    private fun remplirPanneau(liste: LinearLayout, r: DecoupeReponse.Resultat) {
        r.gestes.forEach { ajouterEtape(liste, it.texte, null, it.etat) }
        val ctx = requireContext()
        if (r.reflexion == null) {
            ajouterEtape(liste, getString(R.string.jv_reflexion_absente), null, DecoupeReponse.Etat.NEUTRE)
            return
        }
        liste.addView(TextView(ctx).apply {
            text = getString(R.string.jv_reflexion_titre)
            textSize = 13f; setTextColor(ctx.getColor(D.color.jv_texte_secondaire))
            setPadding(0, dp(8), 0, dp(2))
        })
        // 0.15.0 : la réflexion se lit par étapes (un paragraphe = une étape), pas en un seul bloc.
        val pas = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        com.jarvis.jaiview.coeur.RenduTexte.etapesReflexion(ctx, r.reflexion).forEachIndexed { i, para ->
            pas.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(if (i == 0) 2 else 8), 0, 0)
                addView(View(ctx).apply { setBackgroundColor(ctx.getColor(D.color.jv_info)) }, LinearLayout.LayoutParams(dp(2), ViewGroup.LayoutParams.MATCH_PARENT))
                addView(TextView(ctx).apply {
                    text = getString(R.string.jv_reflexion_etape, i + 1, para)  // texte brut : jamais interprété comme du HTML
                    textSize = 13f; setTextColor(ctx.getColor(D.color.jv_texte_secondaire))
                    setTextIsSelectable(true); setPadding(dp(8), 0, 0, 0)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            })
        }
        val haut = dp(resources.getInteger(R.integer.jv_reflexion_hauteur_max_dp))
        val defile = object : android.widget.ScrollView(ctx) {
            override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(haut, View.MeasureSpec.AT_MOST))
        }.apply {
            addView(pas)
            setOnTouchListener { vue, ev ->
                // Le panneau défile sans faire défiler toute la conversation.
                vue.parent?.requestDisallowInterceptTouchEvent(ev.action != android.view.MotionEvent.ACTION_UP)
                false
            }
        }
        liste.addView(defile, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun ajouterEtape(liste: LinearLayout, texte: String, detail: String?,
                             etat: DecoupeReponse.Etat = DecoupeReponse.Etat.OK): TextView {
        val ligne = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(4))
        }
        val coche = android.widget.ImageView(requireContext()).apply {
            setImageResource(if (etat == DecoupeReponse.Etat.KO) D.drawable.jv_ic_fermer else D.drawable.jv_ic_coche_cercle)
            imageTintList = android.content.res.ColorStateList.valueOf(requireContext().getColor(when (etat) {
                DecoupeReponse.Etat.OK -> D.color.jv_ok
                DecoupeReponse.Etat.KO -> D.color.jv_grave
                DecoupeReponse.Etat.NEUTRE -> D.color.jv_texte_secondaire
            }))
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
        }
        val textes = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, 0, 0)
        }
        val principal = TextView(requireContext()).apply {
            text = texte; textSize = 15f; setTextColor(requireContext().getColor(D.color.jv_texte))
        }
        textes.addView(principal)
        if (detail != null) textes.addView(TextView(requireContext()).apply {
            text = detail; textSize = 13f; setTextColor(requireContext().getColor(D.color.jv_texte_secondaire))
        })
        ligne.addView(coche); ligne.addView(textes)
        liste.addView(ligne)
        return principal
    }

    /** Rangée d'actions sous une réponse : copier, partager, écouter, bonne, mauvaise, réessayer. */
    private fun brancherActions(bloc: View, texte: String) {
        val actions = bloc.findViewById<View>(R.id.actions)
        val retour = bloc.findViewById<TextView>(R.id.retour_action)
        actions.visibility = View.VISIBLE
        fun dire(res: Int) { retour.setText(res); retour.visibility = View.VISIBLE }

        bloc.findViewById<View>(R.id.action_copier).setOnClickListener {
            (requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(ClipData.newPlainText(nomPoste(), texte))
            dire(R.string.jv_action_copie_faite)
        }
        bloc.findViewById<View>(R.id.action_partager).setOnClickListener {
            startActivity(Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, texte), null
            ))
        }
        bloc.findViewById<View>(R.id.action_ecouter).setOnClickListener {
            when {
                lecture.parle() -> lecture.taire()
                !lecture.lire(texte) -> dire(R.string.jv_lecture_pas_prete)
            }
        }
        bloc.findViewById<ImageButton>(R.id.action_bonne).setOnClickListener { b ->
            (b as ImageButton).imageTintList = android.content.res.ColorStateList.valueOf(requireContext().getColor(D.color.jv_info))
            if (!exemple) conversationId?.let { depot.garderAvis(it, "bonne", "", System.currentTimeMillis()) }
            dire(R.string.jv_action_bonne_gardee)
        }
        bloc.findViewById<View>(R.id.action_mauvaise).setOnClickListener { feuilleAvis { dire(R.string.jv_avis_garde) } }
        bloc.findViewById<View>(R.id.action_reessayer).setOnClickListener { derniereQuestion?.let { if (!enCours) demander(it) } }
    }

    private fun descendre() { defilement.post { defilement.fullScroll(View.FOCUS_DOWN) } }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    // ---- Dictée et voix (écrans seulement) ----------------------------------------------

    private fun montrerDictee(vue: View, oui: Boolean) {
        vue.findViewById<View>(R.id.rangee_ecrire).visibility = if (oui) View.GONE else View.VISIBLE
        vue.findViewById<View>(R.id.rangee_dictee).visibility = if (oui) View.VISIBLE else View.GONE
    }

    /** Onde sonore de la dictée, la même que dans les projets (ajoutée à la rangée de dictée). */
    private fun onde(vue: View): com.jarvis.jaiview.ui.OndeSonore {
        val rangee = vue.findViewById<LinearLayout>(R.id.rangee_dictee)
        (rangee.findViewWithTag<View>("onde") as? com.jarvis.jaiview.ui.OndeSonore)?.let { return it }
        val o = com.jarvis.jaiview.ui.OndeSonore(requireContext()).apply {
            tag = "onde"; couleur = requireContext().getColor(D.color.jv_info)
        }
        rangee.addView(o, 2, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginStart = dp(12) })
        return o
    }

    /** Micro : demande l'autorisation la première fois, puis écoute sur le téléphone. */
    private fun ouvrirDictee(vue: View) {
        montrerDictee(vue, true)
        if (!dictee.disponible()) { arretDictee(vue, R.string.jv_dictee_indisponible); return }
        if (androidx.core.content.ContextCompat.checkSelfPermission(requireContext(), android.Manifest.permission.RECORD_AUDIO)
            == android.content.pm.PackageManager.PERMISSION_GRANTED) commencerDictee(vue)
        else demandeMicro.launch(android.Manifest.permission.RECORD_AUDIO)
    }

    /** Même module et même conduite que les projets : la dictée s'écrit dans la zone, la pause ne coupe rien. */
    private fun commencerDictee(vue: View) {
        val o = onde(vue); o.vider(); o.visibility = View.VISIBLE
        vue.findViewById<View>(R.id.dictee_etat).visibility = View.GONE
        val envoyer = vue.findViewById<ImageButton>(R.id.dictee_envoyer)
        envoyer.isEnabled = true; envoyer.alpha = 1f
        dictee.demarrer(object : com.jarvis.jaiview.coeur.DicteeLocale.Rappels {
            override fun texte(total: String) { champ.setText(total); champ.setSelection(champ.text.length) }
            override fun volume(db: Float) { o.pousser(db) }
            override fun arret(message: Int) { arretDictee(vue, message) }
        }, champ.text.toString())
    }

    /** L'écoute s'est arrêtée : on dit pourquoi à la place de l'onde ; le texte reste dans la zone. */
    private fun arretDictee(vue: View, message: Int) {
        onde(vue).visibility = View.GONE
        vue.findViewById<TextView>(R.id.dictee_etat).apply { visibility = View.VISIBLE; setText(message) }
    }

    // ---- Mode voix : écoute (téléphone) → texte à Jarvis → réponse lue (téléphone) → écoute ----

    private var modeVoix = false
    private var micCoupe = false
    private var parVoix = false
    private var voixSession = false

    private fun ouvrirVoix(vue: View) {
        vue.findViewById<View>(R.id.vue_voix).visibility = View.VISIBLE
        modeVoix = true; micCoupe = false
        lecture.parle()   // réveille la synthèse d'Android dès l'ouverture (elle met un instant à être prête)
        if (!dictee.disponible()) { voixEtat(vue, R.string.jv_dictee_indisponible, false); return }
        if (androidx.core.content.ContextCompat.checkSelfPermission(requireContext(), android.Manifest.permission.RECORD_AUDIO)
            != android.content.pm.PackageManager.PERMISSION_GRANTED) { demandeMicro.launch(android.Manifest.permission.RECORD_AUDIO); return }
        ecouterVoix(vue)
    }

    private fun voixEtat(vue: View, texte: Int, actif: Boolean) {
        vue.findViewById<TextView>(R.id.voix_etat).setText(texte)
        vue.findViewById<com.jarvis.jaiview.ui.AnneauReflexion>(R.id.voix_anneau).let { if (actif) it.reflechir() else it.arreter() }
    }

    private fun ecouterVoix(vue: View) {
        if (!modeVoix || micCoupe || enCours) return
        voixEtat(vue, R.string.jv_voix_ecoute, true)
        vue.findViewById<TextView>(R.id.voix_detail).setText(R.string.jv_voix_detail)
        if (dictee.enEcoute()) return
        if (voixSession) { dictee.reprendre(); return }
        voixSession = dictee.demarrer(object : com.jarvis.jaiview.coeur.DicteeLocale.Rappels {
            override fun texte(total: String) { if (modeVoix) vue.findViewById<TextView>(R.id.voix_detail).text = total }
            override fun phrase(texte: String) {
                // Mode voix : une phrase finie (silence) part à Jarvis ; le micro se tait pendant sa réponse.
                if (!modeVoix || enCours) return
                val t = dictee.total.trim()
                dictee.pause(); dictee.vider()
                if (t.isEmpty()) { dictee.reprendre(); return }
                voixEtat(vue, R.string.jv_voix_reflechit, true)
                vue.findViewById<TextView>(R.id.voix_detail).text = t
                parVoix = true
                champ.setText(t)
                envoyer()
            }
            override fun arret(message: Int) {
                if (!modeVoix) return
                voixEtat(vue, R.string.jv_voix_coupe, false)
                vue.findViewById<TextView>(R.id.voix_detail).setText(message)
                micCoupe = true; majCouper(vue)
            }
        })
    }

    private fun repondreAVoixHaute(vue: View, texte: String) {
        if (texte.isBlank()) { ecouterVoix(vue); return }
        voixEtat(vue, R.string.jv_voix_parle, true)
        val lu = lecture.lire(texte, Runnable { if (modeVoix && isAdded) ecouterVoix(vue) })
        if (!lu) { android.widget.Toast.makeText(requireContext(), R.string.jv_lecture_pas_prete, android.widget.Toast.LENGTH_SHORT).show(); ecouterVoix(vue) }
    }

    private fun couperVoix(vue: View) {
        micCoupe = !micCoupe
        if (micCoupe) { dictee.pause(); lecture.taire(); voixEtat(vue, R.string.jv_voix_coupe, false) }
        else ecouterVoix(vue)
        majCouper(vue)
    }

    private fun majCouper(vue: View) {
        (vue.findViewById<View>(R.id.voix_couper) as? TextView)?.setText(if (micCoupe) R.string.jv_voix_reprendre else R.string.jv_voix_couper)
    }

    private fun fermerVoix(vue: View) {
        modeVoix = false; micCoupe = false; voixSession = false
        dictee.arreter(); lecture.taire()
        vue.findViewById<com.jarvis.jaiview.ui.AnneauReflexion>(R.id.voix_anneau).arreter()
        vue.findViewById<View>(R.id.vue_voix).visibility = View.GONE
    }

    // ---- Joindre -----------------------------------------------------------------------

    private fun feuilleBas(layout: Int): Dialog = Dialog(requireContext(), D.style.jv_FeuilleBas).apply {
        setContentView(layout)
        window?.setGravity(Gravity.BOTTOM)
        window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun feuilleJoindre() {
        val d = feuilleBas(R.layout.feuille_joindre)
        d.findViewById<View>(R.id.joindre_photos).setOnClickListener { d.dismiss(); choisirImage.launch("image/*") }
        d.findViewById<View>(R.id.joindre_appareil).setOnClickListener { d.dismiss(); prendrePhoto.launch(null) }
        d.findViewById<View>(R.id.joindre_fichiers).setOnClickListener { d.dismiss(); choisirFichier.launch(arrayOf("*/*")) }
        d.findViewById<Button>(R.id.joindre_annuler).setOnClickListener { d.dismiss() }
        d.show()
    }

    private fun nomUri(uri: Uri): String {
        val nom = try {
            requireContext().contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) { null }
        return Depot.nettoyer(nom, 80) ?: getString(R.string.jv_joindre_sans_nom)
    }

    private fun joindreUri(uri: Uri) = montrerJointe(nomUri(uri))

    /** Une image prête (ou null : illisible / trop grosse) ; la ligne du bas dit combien partiront. Toucher la ligne les retire. */
    private fun ajouterImage(nom: String, texte: String?) {
        if (texte == null) { Toast.makeText(requireContext(), R.string.jv_projet_fichier_illisible, Toast.LENGTH_SHORT).show(); return }
        if (images.size >= com.jarvis.jaiview.coeur.ImagesChat.MAX_PAR_ENVOI) return
        images += com.jarvis.jaiview.coeur.ImageJointe(nom, texte)
        montrerPieces()
    }

    private fun montrerPieces() {
        val l = ArrayList<String>()
        jointe?.let { l += getString(R.string.jv_joindre_ligne, it) }
        if (images.isNotEmpty()) l += resources.getQuantityString(R.plurals.jv_chat_images, images.size, images.size)
        pieceJointe.text = l.joinToString("\n")
        pieceJointe.setCompoundDrawablesRelativeWithIntrinsicBounds(D.drawable.jv_ic_document, 0, 0, 0)
        pieceJointe.visibility = if (l.isEmpty()) View.GONE else View.VISIBLE
        pieceJointe.setOnClickListener { jointe = null; images.clear(); montrerPieces() }
        majBoutons()
    }

    private fun montrerJointe(nom: String) {
        jointe = nom
        montrerPieces()
    }

    // ---- Avis --------------------------------------------------------------------------

    private fun feuilleAvis(apres: () -> Unit) {
        val d = feuilleBas(R.layout.feuille_avis)
        val choix = listOf(
            R.id.avis_inexacte to "inexacte", R.id.avis_pas_utile to "pas_utile",
            R.id.avis_trop_longue to "trop_longue", R.id.avis_autre to "autre"
        )
        val segments = choix.map { d.findViewById<TextView>(it.first) }
        var raison = choix[0].second
        fun choisir(i: Int) {
            raison = choix[i].second
            JvSelecteur.marquer(segments, i)
        }
        segments.forEachIndexed { i, s -> s.setOnClickListener { choisir(i) } }
        choisir(0)
        d.findViewById<Button>(R.id.avis_annuler).setOnClickListener { d.dismiss() }
        d.findViewById<Button>(R.id.avis_envoyer).setOnClickListener {
            if (!exemple) conversationId?.let {
                depot.garderAvis(it, raison, d.findViewById<EditText>(R.id.avis_precision).text.toString(), System.currentTimeMillis())
            }
            d.dismiss()
            apres()
        }
        d.show()
    }

    companion object {
        const val ARG_CONV = "conversation"
        const val ARG_POSTE = "poste"
        const val ARG_EXEMPLE = "exemple"
        const val ARG_CANAL = "canal"

        fun pour(poste: String, conversation: String?, exemple: Boolean = false, canal: String? = null) = ConversationFragment().apply {
            arguments = Bundle().apply {
                putString(ARG_POSTE, poste)
                canal?.let { putString(ARG_CANAL, it) }
                conversation?.let { putString(ARG_CONV, it) }
                putBoolean(ARG_EXEMPLE, exemple)
            }
        }
    }
}

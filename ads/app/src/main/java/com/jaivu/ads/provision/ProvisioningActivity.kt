package com.jaivu.ads.provision

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.jaivu.ads.AdsApplication
import com.jaivu.ads.R
import com.jaivu.ads.config.AdsConfigProvider
import com.jaivu.ads.core.AdsLog
import com.jaivu.ads.core.Kinds
import com.jaivu.ads.core.Sources
import com.jaivu.ads.core.provisioning.ProvisioningQr
import com.jaivu.ads.guardian.AdsAdminReceiver
import com.jaivu.ads.net.BadgeManager
import com.jaivu.ads.ui.Jv
import com.jaivu.ads.ui.JvActivity
import com.jaivu.ads.ui.ThemeJaivu
import com.jaivu.ads.work.GuardWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Écran de provisioning : le QR Device Owner et l'enrôlement du badge mTLS.
 *
 * RÈGLES TENUES ICI :
 *  - **Aucun secret affiché, aucun secret journalisé.** Le jeton d'enrôlement est saisi en
 *    `textPassword`, n'est jamais recopié dans un journal, n'est jamais persisté, et le champ
 *    est vidé dès l'envoi (succès ou échec).
 *  - **Un QR faux fait effacer un téléphone.** Si l'empreinte de signature n'est pas injectée
 *    au build (`adsSignatureChecksum`), on n'affiche AUCUN QR et on explique pourquoi. C'est la
 *    seule position tenable : Android compare l'empreinte du QR à celle de l'APK téléchargé et,
 *    en cas d'écart, propose un effacement.
 *  - **Aucune donnée personnelle dans le QR** : `ProvisioningQr.audit` est exécuté avant
 *    l'affichage ; un contrôle non vide interdit l'affichage.
 *  - **Une seule description du QR** : la charge utile vient de `:core` ([ProvisioningQr]).
 *    Cet écran ne reconstruit aucun JSON.
 *  - Le QR est fabriqué par ZXing (Apache-2.0) EN LOCAL : aucune image n'est envoyée.
 *
 * Le contenu JSON est aussi affiché en texte sélectionnable et copiable : c'est ce qui permet
 * de vérifier à la main, sur un téléphone remis à zéro, ce qui va être installé.
 */
class ProvisioningActivity : JvActivity() {

    private val app: AdsApplication by lazy { AdsApplication.from(this) }

    private lateinit var imageQr: ImageView
    private lateinit var texteAvertissement: TextView
    private lateinit var valeurComposant: TextView
    private lateinit var valeurChecksum: TextView
    private lateinit var valeurApkUrl: TextView
    private lateinit var valeurPayload: TextView
    private lateinit var valeurEnrolement: TextView
    private lateinit var valeurPrerequis: TextView
    private lateinit var champJeton: EditText
    private lateinit var boutonEnroler: Button

    /** Charge utile rendue, gardée pour le bouton « copier ». Null = aucun QR affichable. */
    private var payload: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_provisioning)
        val racine = findViewById<android.view.View>(R.id.racine)
        Jv.marges(racine, racine)
        Jv.barreRetour(this, R.string.jv_menu_mise_en_service)
        val ti = ThemeJaivu.vueTI(this)
        findViewById<TextView>(R.id.lbl_apk_url).setText(
            if (ti) R.string.jv_mes_adresse_apk_ti else R.string.jv_mes_adresse_apk
        )

        imageQr = findViewById(R.id.image_qr)
        texteAvertissement = findViewById(R.id.texte_avertissement)
        valeurComposant = findViewById(R.id.valeur_composant)
        valeurChecksum = findViewById(R.id.valeur_checksum)
        valeurApkUrl = findViewById(R.id.valeur_apk_url)
        valeurPayload = findViewById(R.id.valeur_payload)
        valeurEnrolement = findViewById(R.id.valeur_enrolement)
        valeurPrerequis = findViewById(R.id.valeur_prerequis)
        champJeton = findViewById(R.id.champ_jeton)
        boutonEnroler = findViewById(R.id.bouton_enroler)

        findViewById<Button>(R.id.bouton_copier).setOnClickListener { copierPayload() }
        boutonEnroler.setOnClickListener { enroler() }

        // Pré-requis : de la documentation, aucune donnée personnelle.
        // Vue Utilisateur : les mots simples du fichier de textes. Vue TI : la liste technique du code.
        val prerequis = resources.getStringArray(
            if (ti) R.array.jv_mes_prerequis_ti else R.array.jv_mes_prerequis
        ).toList()
        valeurPrerequis.text = prerequis.joinToString("\n") { getString(R.string.jv_puce, it) }
        Jv.chasseFixe(champJeton)

        construireQr()
        rafraichirEnrolement()
    }

    override fun onResume() {
        super.onResume()
        rafraichirEnrolement()
    }

    // ───────────────────────────────────────────────────────────────────── QR

    private fun construireQr() {
        valeurComposant.text = ProvisioningQr.ADMIN_COMPONENT
        valeurApkUrl.text = QrProvisioningPayload.apkUrl()

        // Contrôle du composant : si le manifeste et la constante divergent, le provisioning
        // échouerait. On le dit AVANT le scan, pas après l'effacement.
        if (!QrProvisioningPayload.componentMatchesManifest(this)) {
            afficherAvertissement(getString(if (ThemeJaivu.vueTI(this)) R.string.msg_qr_component_mismatch else R.string.jv_mes_qr_indisponible))
            AdsLog.w(AdsLog.Code.CONFIG_INVALID, 5L)
            valeurChecksum.text = getString(R.string.unknown)
            imageQr.setImageBitmap(null)
            valeurPayload.text = ""
            payload = null
            return
        }

        val checksum = QrProvisioningPayload.signatureChecksum()
        if (checksum == null) {
            // Pas d'empreinte valide : aucun QR. Un QR sans empreinte correcte fait effacer.
            valeurChecksum.text = getString(R.string.unknown)
            afficherAvertissement(getString(if (ThemeJaivu.vueTI(this)) R.string.msg_qr_missing_checksum else R.string.jv_mes_qr_indisponible))
            imageQr.setImageBitmap(null)
            valeurPayload.text = ""
            payload = null
            AdsLog.w(AdsLog.Code.CONFIG_INVALID, 4L)
            return
        }
        valeurChecksum.text = checksum

        val params = ProvisioningQr.Params(
            apkUrl = QrProvisioningPayload.apkUrl(),
            signatureChecksum = checksum,
            locale = "fr_CA",
            timeZone = java.util.TimeZone.getDefault().id,
            leaveSystemAppsEnabled = true,
            skipEducationScreens = true,
            allowMobileData = QrProvisioningPayload.supportsMobileData(),
            // Le cloud visé vient de la configuration (VALEUR_ID), jamais d'une constante ici.
            cloudEndpoint = AdsConfigProvider.config()?.cloudEndpoint
        )

        val rendered = try {
            ProvisioningQr.render(params)
        } catch (e: IllegalArgumentException) {
            // Contrat violé (URL non HTTPS, empreinte mal formée) : on le dit, sans donner la
            // valeur fautive (elle pourrait, un jour, contenir un identifiant).
            afficherAvertissement(getString(if (ThemeJaivu.vueTI(this)) R.string.msg_qr_missing_checksum else R.string.jv_mes_qr_indisponible))
            AdsLog.e(AdsLog.Code.CONFIG_INVALID, e)
            return
        }

        // Contrôle anti-fuite AVANT affichage : un QR est photographié et archivé.
        val problems = ProvisioningQr.audit(ProvisioningQr.build(params))
        if (problems.isNotEmpty()) {
            afficherAvertissement(getString(if (ThemeJaivu.vueTI(this)) R.string.msg_qr_missing_checksum else R.string.jv_mes_qr_indisponible))
            AdsLog.w(AdsLog.Code.CONFIG_INVALID, problems.size.toLong())
            return
        }

        payload = rendered
        valeurPayload.text = rendered
        texteAvertissement.visibility = TextView.GONE

        // Le rendu du QR est un calcul : hors du thread d'interface.
        lifecycleScope.launch {
            val bitmap = withContext(Dispatchers.Default) { rendreQr(rendered) }
            if (bitmap == null) {
                afficherAvertissement(getString(R.string.msg_qr_render_failed))
            } else {
                imageQr.setImageBitmap(bitmap)
            }
        }
    }

    /**
     * Rend la charge utile en bitmap via ZXing (Apache-2.0), en LOCAL. Correction d'erreur
     * moyenne : un QR photographié sur un écran supporte des pixels sales, la densité maximale
     * n'apporterait rien à 280 dp.
     */
    private fun rendreQr(text: String): Bitmap? = try {
        val size = QR_SIZE_PX
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.MARGIN to 1
        )
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
        val pixels = IntArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                pixels[y * size + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
            }
        }
        Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also {
            it.setPixels(pixels, 0, size, 0, 0, size, size)
        }
    } catch (e: Exception) {
        AdsLog.e(AdsLog.Code.INTERNAL_ERROR, e)
        null
    }

    private fun copierPayload() {
        val text = payload
        if (text == null) {
            afficherAvertissement(getString(if (ThemeJaivu.vueTI(this)) R.string.msg_qr_missing_checksum else R.string.jv_mes_qr_indisponible))
            return
        }
        try {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(
                ClipData.newPlainText(getString(R.string.jv_mes_contenu_qr), text)
            )
            message(R.id.message_copie, R.string.jv_mes_copie)
        } catch (e: Exception) {
            AdsLog.e(AdsLog.Code.INTERNAL_ERROR, e)
            message(R.id.message_copie, R.string.msg_qr_copy_impossible)
        }
    }

    private fun afficherAvertissement(text: String) {
        imageQr.visibility = android.view.View.GONE
        // Sans QR, la phrase « Scanne ce code » n'a pas de sens. Le reste de l'écran (contenu du QR,
        // copie, jeton, enrôlement) reste tel qu'il était : ce parcours ne change pas.
        findViewById<android.view.View>(R.id.phrase_qr).visibility = android.view.View.GONE
        texteAvertissement.text = text
        texteAvertissement.visibility = TextView.VISIBLE
    }

    // ─────────────────────────────────────────────────────────────── enrôlement

    private fun rafraichirEnrolement() {
        val status = app.badgeManager.status()
        val gere = AdsAdminReceiver.isDeviceOwner(this)
        valeurEnrolement.text = when {
            !gere -> getString(R.string.jv_mes_non_gere)
            !status.present -> getString(R.string.jv_mes_badge_absent)
            status.daysLeft < 0L -> getString(R.string.jv_mes_badge_valide)
            else -> getString(R.string.jv_mes_badge_jours, status.daysLeft)
        }
        Jv.actif(boutonEnroler, gere)
    }

    /**
     * Enrôlement. Le jeton est lu, utilisé, puis EFFACÉ du champ immédiatement : il ne doit
     * rester ni dans une vue, ni dans le presse-papiers, ni dans un journal.
     */
    private fun enroler() {
        val token = champJeton.text?.toString()?.trim().orEmpty()
        // On vide le champ tout de suite, même si la validation échoue.
        champJeton.setText("")

        if (token.isEmpty() || !BadgeManager.tokenLooksPlausible(token)) {
            erreurJeton(true)
            AdsLog.w(AdsLog.Code.TOKEN_REJECTED)
            return
        }

        erreurJeton(false)
        Jv.actif(boutonEnroler, false)
        valeurEnrolement.text = getString(R.string.msg_token_sent)

        lifecycleScope.launch {
            val accepted = withContext(Dispatchers.IO) {
                try {
                    app.badgeManager.enroll(token)
                } catch (e: Exception) {
                    AdsLog.e(AdsLog.Code.ENROLL_FAILED, e)
                    false
                }
            }
            // Le jeton ne sert qu'une fois : on n'en garde aucune trace en mémoire.
            if (accepted) {
                // Un enrôlement accepté débloque l'envoi : on programme un passage.
                GuardWorker.scheduleImmediate(this@ProvisioningActivity, GuardWorker.Reason.USER)
                journaliserEnrolement()
            }
            rafraichirEnrolement()
            erreurJeton(!accepted)
            if (accepted) valeurEnrolement.text = getString(R.string.jv_mes_badge_cree)
        }
    }

    /**
     * Journalise le SUCCÈS de l'enrôlement (jamais le jeton, jamais un statut HTTP détaillé).
     * Aucun champ personnel.
     */
    private fun journaliserEnrolement() {
        try {
            app.eventRepository.record(
                Sources.ADS,
                Kinds.ENROLLMENT_ACCEPTED,
                JSONObject().apply {
                    put("method", "token")
                    put("config_fingerprint", AdsConfigProvider.fingerprintOrNull() ?: "")
                }
            )
        } catch (e: Exception) {
            AdsLog.e(AdsLog.Code.INTERNAL_ERROR, e)
        }
    }

    private fun message(vue: Int, texte: Int) {
        findViewById<TextView>(vue).setText(texte)
    }

    /**
     * Champ en erreur (5.8) : contour `grave`, et sous le champ un message en `grave` qui dit quoi
     * faire ensuite. Sinon l'aide normale.
     */
    private fun erreurJeton(erreur: Boolean) {
        champJeton.setBackgroundResource(if (erreur) R.drawable.jv_champ_erreur else R.drawable.jv_champ)
        findViewById<TextView>(R.id.aide_jeton).apply {
            setText(if (erreur) R.string.jv_mes_jeton_refuse else R.string.jv_mes_jeton_aide)
            setTextColor(getColor(if (erreur) com.jaivu.design.R.color.jv_grave else com.jaivu.design.R.color.jv_texte_secondaire))
        }
    }

    companion object {
        /** Côté du bitmap QR en pixels. 640 suffit pour un écran 1080p à 280 dp. */
        private const val QR_SIZE_PX = 640
    }
}
package com.jaivu.ads.shell

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import com.jaivu.ads.R
import com.jaivu.ads.ui.Jv
import com.jaivu.ads.ui.JvActivity
import com.jaivu.ads.ui.ThemeJaivu
import io.github.muntashirakon.adb.android.AdbMdns
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Écran d'état du processus shell (version de test : volontairement simple, le design
 * viendra après). Montre l'état du lien, sert à l'appairage unique du débogage sans fil,
 * et affiche les dernières chutes et relances.
 */
class ShellActivity : JvActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var codeField: EditText
    private lateinit var messageView: TextView
    private lateinit var listeJournal: ViewGroup
    private var config: ShellConfig? = null

    private val refresher = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, REFRESH_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val chargement = runCatching { ShellConfig.load(this) }
        config = chargement.getOrNull()
        configErreur = chargement.exceptionOrNull()?.message?.take(60) ?: ""

        setContentView(R.layout.activity_outils)
        val racine = findViewById<View>(R.id.racine)
        Jv.marges(racine, racine)
        Jv.barreRetour(this, R.string.jv_menu_outils)

        codeField = findViewById(R.id.champ_code)
        messageView = findViewById(R.id.message_appairage)
        listeJournal = findViewById(R.id.liste_journal)
        Jv.chasseFixe(codeField)

        findViewById<Button>(R.id.bouton_demarrer).setOnClickListener { ShellService.start(this) }
        // Arrêter coupe la collecte : l'action passe par la Fenêtre de confirmation (5.10).
        findViewById<Button>(R.id.bouton_arreter).setOnClickListener {
            Jv.confirmer(
                this,
                R.string.jv_outils_confirmer_titre,
                R.string.jv_outils_confirmer_texte,
                R.string.jv_outils_arreter
            ) { ShellService.stop(this) }
        }
        findViewById<Button>(R.id.bouton_appairer).setOnClickListener { pair() }
        // Lot 2 (PA48, PA50) : le gardien. La pose passe par le lien shell (ShellService lit d'abord les conditions) ;
        // le retrait par ActiviteRetraitGardien, qui demande d'abord le code du téléphone.
        findViewById<Button>(R.id.bouton_gardien_poser).setOnClickListener {
            val message = findViewById<TextView>(R.id.message_gardien)
            ShellService.dernierGardien = ""
            if (ShellService.demanderGardien("bouton_ads")) message.setText(R.string.gardien_verif)
            else message.setText(R.string.gardien_v_lien_absent)
        }
        findViewById<Button>(R.id.bouton_gardien_retirer).setOnClickListener {
            startActivity(android.content.Intent(this, com.jaivu.ads.guardian.ActiviteRetraitGardien::class.java))
        }
        findViewById<Button>(R.id.bouton_appairer_guide).setOnClickListener {
            if (config == null) messageView.text = getString(R.string.shell_pair_config_refusee, configErreur)
            else { messageView.setText(R.string.shell_guide_message); Appairage.guider(this) }
        }
        findViewById<TextView>(R.id.lbl_reglage).setText(
            if (ThemeJaivu.vueTI(this)) R.string.jv_outils_reglage_ti else R.string.jv_outils_reglage
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        handler.post(refresher)
    }

    override fun onPause() {
        handler.removeCallbacks(refresher)
        super.onPause()
    }

    private fun refresh() {
        refreshGardien()
        val ti = ThemeJaivu.vueTI(this)
        val secure = checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED
        val etat = ShellService.state.name
        findViewById<TextView>(R.id.valeur_lien).text =
            if (ti) etat else (Jv.motClair(this, PREFIXE_ETAT, etat) ?: etat)
        // Le détail est un texte brut du système (non traduit) : vue TI seulement.
        val detail = if (ti) ShellService.stateDetail else ""
        findViewById<View>(R.id.ligne_lien_detail).visibility = if (detail.isEmpty()) View.GONE else View.VISIBLE
        findViewById<TextView>(R.id.valeur_lien_detail).apply {
            visibility = if (detail.isEmpty()) View.GONE else View.VISIBLE
            text = detail
        }
        findViewById<TextView>(R.id.valeur_reglage)
            .setText(if (secure) R.string.shell_yes else R.string.shell_no)
        findViewById<View>(R.id.message_config).visibility = if (config == null) View.VISIBLE else View.GONE

        messageView.visibility = if (messageView.text.isNullOrEmpty()) View.GONE else View.VISIBLE

        val cfg = config
        val journal = if (cfg == null) emptyList() else ShellJournal(this, cfg).tail(JOURNAL_LINES)
        findViewById<View>(R.id.journal_vide).visibility = if (journal.isEmpty()) View.VISIBLE else View.GONE
        listeJournal.removeAllViews()
        for (line in journal) {
            val kind = line.optString("kind")
            val extra = DETAILS.filter { line.has(it) && !line.isNull(it) }
                .joinToString(" ") { it + "=" + line.get(it) }
            val vue = layoutInflater.inflate(R.layout.jv_ligne_journal, listeJournal, false)
            // Le mot clair d'abord, le code en petit dessous (section 9, point 8).
            vue.findViewById<TextView>(R.id.journal_mot).text = getString(
                R.string.jv_journal_ligne,
                Jv.heure(line.optLong("wall_ms")),
                Jv.motClair(this, PREFIXE_KIND, kind) ?: getString(R.string.jv_code_inconnu)
            )
            vue.findViewById<TextView>(R.id.journal_code).apply {
                text = getString(R.string.jv_journal_code, line.optLong("elapsed_ms"), kind, extra).trim()
                Jv.chasseFixe(this)
            }
            listeJournal.addView(vue)
        }
    }

    /** Appairage unique : le port est trouvé seul (mDNS), Erick ne tape que le code à 6 chiffres. */
    private var configErreur = ""

    /** Lot 2 : état mesuré du gardien (isDeviceOwnerApp) et dernier verdict de la pose, en mots pour le client. */
    private fun refreshGardien() {
        val gardien = com.jaivu.ads.guardian.AdsAdminReceiver.isDeviceOwner(this)
        findViewById<TextView>(R.id.valeur_gardien).setText(if (gardien) R.string.gardien_oui else R.string.gardien_non)
        findViewById<View>(R.id.bouton_gardien_poser).visibility = if (gardien) View.GONE else View.VISIBLE
        findViewById<View>(R.id.bouton_gardien_retirer).visibility = if (gardien) View.VISIBLE else View.GONE
        val verdict = ShellService.dernierGardien
        if (verdict.isNotEmpty()) findViewById<TextView>(R.id.message_gardien).text = texteGardien(verdict)
    }

    /** Les motifs fermés de Gardien (core) et de ShellService, une ligne par chose à faire, dans l'ordre. */
    private fun texteGardien(verdict: String): String {
        fun motif(m: String): String = when (m) {
            "deja_gardien" -> getString(R.string.gardien_v_deja)
            "comptes" -> getString(R.string.gardien_v_comptes)
            "utilisateurs" -> getString(R.string.gardien_v_utilisateurs)
            "autre_proprietaire" -> getString(R.string.gardien_v_autre)
            "lecture_impossible" -> getString(R.string.gardien_v_lecture)
            "lien_shell_absent" -> getString(R.string.gardien_v_lien_absent)
            "section_absente" -> getString(R.string.gardien_v_section)
            else -> getString(R.string.gardien_v_refus, m.take(40))
        }
        return when {
            verdict == "pose" -> getString(R.string.gardien_v_pose)
            verdict.startsWith("non_pose_") -> motif(verdict.removePrefix("non_pose_"))
            else -> verdict.split(',').filter { it.isNotBlank() }.joinToString("\n") { motif(it) }
        }
    }

    private fun pair() {
        val cfg = config ?: run {
            // Config shell refusée : le dire au lieu de ne rien faire (le nom du champ, jamais une valeur).
            messageView.text = getString(R.string.shell_pair_config_refusee, configErreur)
            return
        }
        val code = codeField.text.toString().trim()
        if (!CODE_SHAPE.matches(code)) {
            messageView.setText(R.string.shell_pair_bad_code)
            return
        }
        messageView.setText(R.string.shell_pair_running)
        Thread({
            val result = Appairage.lancer(this, cfg, code)
            handler.post {
                messageView.setText(result)
                codeField.setText("")
            }
        }, "ads-shell-pair").start()
    }

    companion object {
        private const val REFRESH_MS = 2000L
        private const val JOURNAL_LINES = 40
        private const val PREFIXE_ETAT = "jv_lien_"
        private const val PREFIXE_KIND = "jv_kind_"
        private val DETAILS = listOf("down_ms", "attempts", "reason", "error", "lines", "resume_from")
        private val CODE_SHAPE = Regex("^\\d{6}$")
    }
}

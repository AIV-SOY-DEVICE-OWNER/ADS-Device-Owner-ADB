package com.jarvis.nav.jaiview

import android.app.admin.DevicePolicyManager
import android.app.role.RoleManager
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.jaivu.design.commun.Apparence
import java.io.File
import java.security.KeyStore

/** Réglages (maquette Reglages-Navigateur). Chaque « oui / présente / active » est MESURÉ, jamais écrit d'avance. */
class ReglagesActivity : AppCompatActivity() {
    // Taille du texte commune (choisie dans AIV, ADS ou JARVIS ; « Appliquer partout »).
    override fun attachBaseContext(base: android.content.Context) { super.attachBaseContext(com.jaivu.design.commun.Apparence.contexte(base)) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_reglages)
        val racine = findViewById<android.view.View>(R.id.racine)
        ViewCompat.setOnApplyWindowInsetsListener(racine) { v, i ->
            val b = i.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()); v.setPadding(b.left, b.top, b.right, b.bottom); i
        }
        Apparence.brancher(findViewById(com.jaivu.design.R.id.jv_apparence_bloc))
        findViewById<TextView>(R.id.reg_defaut).setOnClickListener {
            try { startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) } catch (_: Exception) {}
        }
        findViewById<TextView>(R.id.reg_version).text = getString(R.string.jv_reg_version, packageManager.getPackageInfo(packageName, 0).versionName)
        brancherAccueil()
    }

    /** NV2 : la page d'accueil, changeable ; vide = aucune ; « Par défaut » = aiv.soy. */
    private fun brancherAccueil() {
        val champ = findViewById<android.widget.EditText>(R.id.reg_accueil)
        val etat = findViewById<TextView>(R.id.reg_accueil_etat)
        champ.setText(Accueil.pourChamp(this))
        fun dire(t: String) { etat.text = t; etat.visibility = android.view.View.VISIBLE }
        fun garder() {
            when (val a = Accueil.changer(this, champ.text.toString())) {
                null -> dire(getString(R.string.jv_reg_accueil_invalide))
                "" -> dire(getString(R.string.jv_reg_accueil_aucune))
                else -> { champ.setText(a); dire(getString(R.string.jv_reg_accueil_gardee, a)) }
            }
        }
        findViewById<android.widget.Button>(R.id.reg_accueil_garder).setOnClickListener { garder() }
        champ.setOnEditorActionListener { _, action, _ -> if (action == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) { garder(); true } else false }
        findViewById<android.widget.Button>(R.id.reg_accueil_defaut).setOnClickListener {
            val a = Accueil.parDefaut(this); champ.setText(a); dire(getString(R.string.jv_reg_accueil_gardee, a))
        }
    }

    override fun onResume() {
        super.onResume()
        val defaut = try { getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_BROWSER) == true } catch (_: Exception) { false }
        findViewById<TextView>(R.id.reg_defaut).text = getString(R.string.jv_reg_defaut, getString(if (defaut) R.string.jv_oui else R.string.jv_non))
        val cle = try { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias("jaiview_coffre_mdp") } catch (_: Exception) { false }
        findViewById<TextView>(R.id.reg_cle).text = getString(R.string.jv_reg_cle, getString(if (cle) R.string.jv_presente else R.string.jv_pas_encore))
        val ads = try { getSystemService(DevicePolicyManager::class.java)?.isDeviceOwnerApp(BuildConfig.PAQUET_ADS) == true } catch (_: Exception) { false }
        findViewById<TextView>(R.id.reg_ads).text = getString(R.string.jv_reg_ads, getString(if (ads) R.string.jv_active else R.string.jv_absente))
        val n = try { File(filesDir, "journal-cloud.jsonl").useLines { it.count() } } catch (_: Exception) { 0 }
        findViewById<TextView>(R.id.reg_journal).text = getString(R.string.jv_reg_journal, n)
    }
}

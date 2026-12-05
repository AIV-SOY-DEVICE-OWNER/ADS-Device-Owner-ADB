package com.jaivu.aiv.capture

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.view.Display
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyStore
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * c) du n° 8833, choix d'Erick n° 8851 : une capture de l'écran au moment où une anomalie naît, prise par le service
 * d'accessibilité de la pastille (takeScreenshot, Android 11+). SANS accord, rien n'est pris (l'écran d'accord de
 * claude-ai, Loi 25, l'allume, chez Erick aussi). Chiffrée AES-GCM par une clé du Keystore d'AIV qui ne sort jamais du
 * téléphone ; fichier noBackupFilesDir/captures/<numero>.cap ; effacée toute seule après 30 jours. Jamais écrite en clair,
 * jamais envoyée : lue en mémoire seulement, par l'écran de l'anomalie.
 * Plusieurs anomalies nées ensemble partagent UNE capture (lien numero → fichier dans les préférences).
 */
object CapturesAnomalie {
    const val JOURS = 30L
    private const val ALIAS = "aiv_captures_anomalie"
    private const val PREFS = "captures_anomalie"
    private const val ACCORD = "accord"
    private const val DERNIERE = "derniere_numero"
    private const val INTERVALLE_MIN_MS = 10_000L
    private const val PURGE_MS = 24 * 3_600_000L
    @Volatile private var derniereCaptureMs = 0L
    @Volatile private var dernierePurgeMs = 0L
    private val fil = Executors.newSingleThreadExecutor()

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun dossier(c: Context) = File(c.applicationContext.noBackupFilesDir, "captures").apply { mkdirs() }
    private fun fichierDe(c: Context, numero: Long): File? {
        val cible = prefs(c).getLong("lien_$numero", numero)
        return File(dossier(c), "$cible.cap").takeIf { it.isFile }
    }

    fun accord(c: Context): Boolean = prefs(c).getBoolean(ACCORD, false)

    /** L'écran d'accord (claude-ai). Retirer l'accord efface toutes les captures. */
    fun donnerAccord(c: Context, oui: Boolean) {
        prefs(c).edit().putBoolean(ACCORD, oui).apply()
        if (!oui) { dossier(c).listFiles()?.forEach { it.delete() }; prefs(c).edit().clear().putBoolean(ACCORD, false).apply() }
    }

    fun existe(c: Context, numero: Long): Boolean = fichierDe(c, numero) != null

    /** Déchiffrée en mémoire seulement. Null si absente, expirée ou illisible. Hors du fil principal de préférence. */
    fun lire(c: Context, numero: Long): Bitmap? = try {
        val f = fichierDe(c, numero) ?: return null
        val b = f.readBytes()
        val ci = Cipher.getInstance("AES/GCM/NoPadding")
        ci.init(Cipher.DECRYPT_MODE, cle(), GCMParameterSpec(128, b, 0, 12))
        val clair = ci.doFinal(b, 12, b.size - 12)
        BitmapFactory.decodeByteArray(clair, 0, clair.size)
    } catch (_: Exception) { null }

    fun effacer(c: Context, numero: Long) {
        val cible = prefs(c).getLong("lien_$numero", numero)
        File(dossier(c), "$cible.cap").delete()
        prefs(c).edit().remove("lien_$numero").apply()
    }

    /**
     * Appelé par la pastille à chaque relecture des alertes : [numeros] = numéros des anomalies connues.
     * Les nouvelles (plus grandes que la dernière vue) déclenchent UNE capture, au plus une toutes les 10 s.
     */
    fun nouvellesAnomalies(s: AccessibilityService, numeros: List<Long>) {
        val c = s.applicationContext
        purgerSiBesoin(c)
        val p = prefs(c)
        val max = numeros.maxOrNull() ?: return
        val derniere = p.getLong(DERNIERE, -1L)
        if (derniere < 0L) { p.edit().putLong(DERNIERE, max).apply(); return }   // premier passage : rien d'ancien n'est capturé
        if (max <= derniere) return
        val nouvelles = numeros.filter { it > derniere }
        p.edit().putLong(DERNIERE, max).apply()
        if (!accord(c) || Build.VERSION.SDK_INT < 30) return
        val t = SystemClock.elapsedRealtime()
        if (derniereCaptureMs != 0L && t - derniereCaptureMs < INTERVALLE_MIN_MS) return
        derniereCaptureMs = t
        prendre(s, max, nouvelles)
    }

    private fun prendre(s: AccessibilityService, numero: Long, tous: List<Long>) {
        if (Build.VERSION.SDK_INT < 30) return
        try {
            s.takeScreenshot(Display.DEFAULT_DISPLAY, fil, object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(r: AccessibilityService.ScreenshotResult) {
                    try {
                        val hb = r.hardwareBuffer
                        val bm = Bitmap.wrapHardwareBuffer(hb, r.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                        hb.close()
                        if (bm != null) ecrire(s.applicationContext, numero, tous, bm)
                    } catch (_: Exception) { }
                }
                override fun onFailure(code: Int) { }
            })
        } catch (_: Exception) { }
    }

    private fun ecrire(c: Context, numero: Long, tous: List<Long>, bm: Bitmap) {
        val o = ByteArrayOutputStream()
        bm.compress(Bitmap.CompressFormat.JPEG, 80, o)
        bm.recycle()
        val ci = Cipher.getInstance("AES/GCM/NoPadding")
        ci.init(Cipher.ENCRYPT_MODE, cle())
        val iv = ci.iv
        val chiffre = ci.doFinal(o.toByteArray())
        val f = File(dossier(c), "$numero.cap")
        val tmp = File(dossier(c), "$numero.cap.tmp")
        tmp.outputStream().use { it.write(iv); it.write(chiffre) }
        tmp.renameTo(f)
        val e = prefs(c).edit()
        for (n in tous) if (n != numero) e.putLong("lien_$n", numero)
        e.apply()
    }

    /** Efface ce qui a plus de 30 jours (au plus une fois par jour, et au premier appel). */
    fun purgerSiBesoin(c: Context) {
        val t = SystemClock.elapsedRealtime()
        if (dernierePurgeMs != 0L && t - dernierePurgeMs < PURGE_MS) return
        dernierePurgeMs = t
        val limite = System.currentTimeMillis() - JOURS * 24 * 3_600_000L
        val p = prefs(c)
        val restants = HashSet<Long>()
        dossier(c).listFiles()?.forEach { f ->
            if (f.lastModified() < limite || f.name.endsWith(".tmp")) f.delete()
            else f.name.removeSuffix(".cap").toLongOrNull()?.let { restants += it }
        }
        val e = p.edit()
        for ((k, v) in p.all) if (k.startsWith("lien_") && (v as? Long) !in restants) e.remove(k)
        e.apply()
    }

    private fun cle(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        return g.generateKey()
    }
}

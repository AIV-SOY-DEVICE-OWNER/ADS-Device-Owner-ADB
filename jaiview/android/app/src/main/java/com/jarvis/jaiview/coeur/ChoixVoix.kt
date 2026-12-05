package com.jarvis.jaiview.coeur

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.speech.RecognitionService

/**
 * JV3 (manifeste Jarvis/Jaivu v1.2) : la voix de Jarvis et le service de dictée, choisis dans les Réglages.
 * - Voix : le nom d'une voix de la synthèse d'Android (installée sur le téléphone). Vide = la voix par défaut.
 * - Dictée : vide = la reconnaissance SUR LE TÉLÉPHONE (createOnDeviceSpeechRecognizer, règle du 21 nov. :
 *   rien de personnel ne sort du téléphone). Sinon, un service de reconnaissance installé, choisi par l'utilisateur
 *   en sachant qu'il peut envoyer la voix hors du téléphone (l'écran le dit avant le choix).
 */
object ChoixVoix {
    private const val PREFS = "voix"
    private const val VOIX = "voix_nom"
    private const val DICTEE = "dictee_service"

    fun voix(c: Context): String = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(VOIX, "").orEmpty()
    fun choisirVoix(c: Context, nom: String) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(VOIX, nom.take(200)).apply()

    /** Le service de dictée choisi, ou null = la dictée sur le téléphone. Un service désinstallé revient au téléphone. */
    fun dictee(c: Context): ComponentName? {
        val v = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(DICTEE, "").orEmpty()
        if (v.isEmpty()) return null
        val cn = ComponentName.unflattenFromString(v) ?: return null
        return cn.takeIf { s -> services(c).any { it.first == s } }
    }

    fun choisirDictee(c: Context, service: ComponentName?) =
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(DICTEE, service?.flattenToString().orEmpty()).apply()

    /** Les services de reconnaissance installés : (composant, nom affiché). */
    fun services(c: Context): List<Pair<ComponentName, String>> = try {
        val pm = c.packageManager
        pm.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0).mapNotNull { ri ->
            val si = ri.serviceInfo ?: return@mapNotNull null
            ComponentName(si.packageName, si.name) to (ri.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: si.packageName)
        }.distinctBy { it.first }
    } catch (_: Exception) { emptyList() }
}

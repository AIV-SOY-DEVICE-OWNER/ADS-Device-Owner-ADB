package com.jarvis.nav.jaiview

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Va chercher une page (ou une image, une feuille de style) pour le nettoyeur.
 * http et https seulement, redirections suivies à la main (5 au plus), tailles bornées, aucun
 * cookie, aucun en-tête qui identifie Erick. Le moteur d'affichage ne passe JAMAIS par ici :
 * lui ne reçoit que la page déjà nettoyée.
 */
object Chercheur {
    class Page(val adresse: String, val type: String, val jeu: String?, val octets: ByteArray, val code: Int)
    class Echec(val raison: String) : Exception(raison)

    private const val AGENT = "Mozilla/5.0 (Android 16; Mobile; rv:159.0) Gecko/159.0 Firefox/159.0"
    const val PAGE_MAX = 6 * 1024 * 1024

    fun page(adresse: String): Page = obtenir(adresse, PAGE_MAX, "text/html,application/xhtml+xml;q=0.9,*/*;q=0.5")

    /** Pour le nettoyeur : (type, octets) ou null (jamais d'exception). */
    fun ressource(adresse: String, max: Int): Pair<String, ByteArray>? = try {
        obtenir(adresse, max, "*/*").let { if (it.code in 200..299) it.type to it.octets else null }
    } catch (_: Exception) { null }

    private fun obtenir(depart: String, max: Int, accepte: String): Page {
        var adresse = depart
        repeat(6) {
            val u = URL(adresse)
            if (u.protocol != "https" && u.protocol != "http") throw Echec("protocole_refuse")
            val c = u.openConnection() as HttpURLConnection
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = 10_000
                c.readTimeout = 20_000
                c.useCaches = false
                c.setRequestProperty("User-Agent", AGENT)
                c.setRequestProperty("Accept", accepte)
                c.setRequestProperty("Accept-Language", "fr-CA,fr;q=0.9,en;q=0.7")
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location") ?: throw Echec("redirection_sans_adresse")
                    adresse = URL(u, loc).toString()
                    return@repeat
                }
                val type = (c.contentType ?: "application/octet-stream").lowercase()
                val jeu = Regex("charset=([\\w-]+)").find(type)?.groupValues?.get(1)
                val flux = if (code < 400) c.inputStream else c.errorStream
                val sortie = ByteArrayOutputStream()
                flux?.use { f ->
                    val buf = ByteArray(16384)
                    while (true) {
                        val n = f.read(buf); if (n < 0) break
                        sortie.write(buf, 0, n)
                        if (sortie.size() > max) throw Echec("trop_gros")
                    }
                }
                return Page(adresse, type, jeu, sortie.toByteArray(), code)
            } finally { c.disconnect() }
        }
        throw Echec("trop_de_redirections")
    }
}

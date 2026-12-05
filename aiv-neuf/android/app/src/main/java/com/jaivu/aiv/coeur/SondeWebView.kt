// SondeWebView.kt — VRAIE vérification « WebView absent » (promesse du produit).
// Code neuf, noyau pur (java.util.zip seulement).
//
// L'ancienne AIV affichait « WebView absent » en texte fixe. Ici, on MESURE l'APK installé (le
// fichier réellement exécuté par Android) en lisant la STRUCTURE de chaque classes*.dex :
// table des types, table des méthodes, classes définies. On ne cherche pas du texte brut (la
// sonde se serait trouvée elle-même : elle contient les noms qu'elle cherche).
//
// CE QUI EST INTERDIT (une seule de ces preuves = PRESENTE)
//   - construire une WebView (méthode <init> de android.webkit.WebView) ;
//   - définir une classe qui hérite de WebView ;
//   - toute méthode de WebViewClient, WebChromeClient, WebSettings ;
//   - tout type de la bibliothèque androidx.webkit.
// CE QUI EST TOLÉRÉ ET DIT (aucune page affichée, aucun moteur web créé)
//   - les méthodes STATIQUES utilitaires de WebView (ex. findAddress, appelée par
//     androidx.core LinkifyCompat pour reconnaître une adresse postale dans un texte).
package com.jaivu.aiv.coeur

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile

enum class StatutWebView { ABSENT, PRESENT, ERREUR }

data class ResultatWebView(
    val statut: StatutWebView,
    val dexLus: Int,
    /** Preuves d'usage interdit (« Type.méthode » ou « hérite:Classe »). */
    val interdits: List<String>,
    /** Références tolérées (méthodes statiques utilitaires), dites telles quelles. */
    val tolerees: List<String>,
    val motif: String?
) {
    val typesTrouves: List<String> get() = interdits
}

object SondeWebView {

    // Descripteurs écrits À L'ENVERS : la sonde ne doit pas contenir elle-même, en clair, les
    // types qu'elle cherche (sinon un futur passage en recherche brute la trouverait).
    private fun d(envers: String) = envers.reversed()
    private val WEBVIEW = d(";weiVbeW/tikbew/diordnaL")
    private val CLIENTS = setOf(d(";tneilCweiVbeW/tikbew/diordnaL"), d(";tneilCemorhCbeW/tikbew/diordnaL"), d(";sgnitteSbeW/tikbew/diordnaL"))
    private val ANDROIDX_WEBKIT = d("/tikbew/xdiordnaL")
    /** Méthodes statiques utilitaires de WebView, sans moteur ni page. */
    private val STATIQUES_TOLEREES = setOf("findAddress", "getCurrentWebViewPackage", "setDataDirectorySuffix", "disableWebView")

    private class Dex(val b: ByteBuffer) {
        fun u32(o: Int) = b.getInt(o)
        fun u16(o: Int) = b.getShort(o).toInt() and 0xffff
        fun uleb(o0: Int): Pair<Int, Int> {
            var o = o0; var r = 0; var s = 0
            while (true) { val x = b.get(o).toInt() and 0xff; o++; r = r or ((x and 0x7f) shl s); s += 7; if (x < 0x80) return r to o }
        }
        fun chaine(i: Int): String {
            val (_, o) = uleb(u32(u32(0x3c) + 4 * i))
            var e = o
            while (b.get(e).toInt() != 0) e++
            val octets = ByteArray(e - o); for (k in octets.indices) octets[k] = b.get(o + k)
            return String(octets, Charsets.UTF_8)
        }
        val types: List<String> by lazy { (0 until u32(0x40)).map { chaine(u32(u32(0x44) + 4 * it)) } }
    }

    /** Analyse un dex (octets bruts). Rend (interdits, tolérées). */
    fun analyserDex(octets: ByteArray): Pair<List<String>, List<String>> {
        val x = Dex(ByteBuffer.wrap(octets).order(ByteOrder.LITTLE_ENDIAN))
        require(octets.size > 0x70 && String(octets, 0, 3, Charsets.US_ASCII) == "dex") { "pas_un_dex" }
        val types = x.types
        val interdits = LinkedHashSet<String>()
        val tolerees = LinkedHashSet<String>()
        for (t in types) if (t.startsWith(ANDROIDX_WEBKIT)) interdits.add(t)
        val nMeth = x.u32(0x58); val offMeth = x.u32(0x5c)
        for (i in 0 until nMeth) {
            val o = offMeth + 8 * i
            val classe = types[x.u16(o)]
            if (classe != WEBVIEW && classe !in CLIENTS) continue
            val nom = x.chaine(x.u32(o + 4))
            val etiquette = classe.removePrefix("L").removeSuffix(";").substringAfterLast('/') + "." + nom
            when {
                classe in CLIENTS -> interdits.add(etiquette)
                nom == "<init>" -> interdits.add(etiquette)
                nom in STATIQUES_TOLEREES -> tolerees.add(etiquette)
                else -> interdits.add(etiquette)
            }
        }
        // Classes définies qui héritent de WebView.
        val nCls = x.u32(0x60); val offCls = x.u32(0x64)
        for (i in 0 until nCls) {
            val o = offCls + 32 * i
            val sup = x.u32(o + 8)
            if (sup != -1 && sup >= 0 && sup < types.size && types[sup] == WEBVIEW) interdits.add("herite:" + types[x.u32(o)])
        }
        return interdits.toList() to tolerees.toList()
    }

    /** Mesure un APK. Aucun dex lu = ERREUR (jamais « absent » par défaut). */
    fun mesurer(apk: File): ResultatWebView = try {
        ZipFile(apk).use { z ->
            val dex = z.entries().toList().filter { it.name.matches(Regex("^classes\\d*\\.dex$")) }
            if (dex.isEmpty()) return ResultatWebView(StatutWebView.ERREUR, 0, emptyList(), emptyList(), "aucun_dex")
            val interdits = LinkedHashSet<String>(); val tolerees = LinkedHashSet<String>()
            for (e in dex) z.getInputStream(e).use { val (a, b) = analyserDex(it.readBytes()); interdits.addAll(a); tolerees.addAll(b) }
            ResultatWebView(if (interdits.isEmpty()) StatutWebView.ABSENT else StatutWebView.PRESENT, dex.size,
                interdits.toList(), tolerees.toList(), null)
        }
    } catch (e: Exception) {
        ResultatWebView(StatutWebView.ERREUR, 0, emptyList(), emptyList(), "apk_illisible:" + e.javaClass.simpleName)
    }

    /** Pour la compilation : `java ... SondeWebView <apk>` ; sort en 1 si ce n'est pas ABSENT. */
    @JvmStatic
    fun main(args: Array<String>) {
        val r = mesurer(File(args.firstOrNull() ?: error("usage : SondeWebView <apk>")))
        println("webview=${r.statut} dex=${r.dexLus} interdits=${r.interdits} tolerees=${r.tolerees} motif=${r.motif ?: "-"}")
        if (r.statut != StatutWebView.ABSENT) kotlin.system.exitProcess(1)
    }
}

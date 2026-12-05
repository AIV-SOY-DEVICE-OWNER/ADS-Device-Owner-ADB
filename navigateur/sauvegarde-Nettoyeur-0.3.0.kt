package com.jarvis.nav.jaiview

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI
import java.util.Base64

/**
 * Le script de reconstruction de JaiView : reçoit la page brute, rend une page NETTOYÉE.
 *
 *  - tous les scripts sont retirés (le moteur d'affichage a de toute façon JavaScript coupé) ;
 *  - cadres, objets, applets, attributs on*, liens javascript:, redirections meta : retirés ;
 *  - ce qui ne vient pas du domaine du site est retiré ;
 *  - ce qui vient du domaine (images, feuilles de style) est copié DANS la page (data:), pour
 *    que le moteur n'ait jamais à charger quoi que ce soit lui-même ;
 *  - une règle de sécurité (CSP) en tête interdit tout chargement extérieur, en plus.
 *
 * Le nettoyage RÉDUIT le risque, il ne l'élimine pas (JAIVU-2 §5.6) : la laisse du moteur et la
 * surveillance d'ADS restent actives autour.
 */
class Nettoyeur(private val chercher: (String, Int) -> Pair<String, ByteArray>?) {

    data class Bilan(
        var scripts: Int = 0,
        var scriptsAutreDomaine: Int = 0,
        var scriptsObscurs: Int = 0,
        var cadres: Int = 0,
        var cadresCaches: Int = 0,
        var attributsOn: Int = 0,
        var liensJavascript: Int = 0,
        var redirections: Int = 0,
        var exterieursRetires: Int = 0,
        var copiesDansLaPage: Int = 0,
        var formulairesAutreDomaine: Int = 0,
        /** Formulaire AVEC mot de passe qui part vers un autre domaine : le signe de l'hameçonnage. */
        var formulairesMdpAutreDomaine: Int = 0,
        var connexion: Boolean = false,
    ) {
        /**
         * Les cinq niveaux communs aux apps (JAIVU-2 §6). Règle simple, écrite, ajustable.
         * HOSTILE (page coupée) est réservé à un signe fort : un mot de passe envoyé à un autre domaine,
         * ou une redirection vers un autre domaine ET des pièges (liens javascript:). Une recherche, une
         * infolettre ou une redirection de secours (noscript) ne coupent pas la page : elles la rendent
         * « douteuse » au plus.
         */
        fun niveau(): Niveau = when {
            formulairesMdpAutreDomaine > 0 || (redirections > 0 && liensJavascript > 3) -> Niveau.HOSTILE
            scriptsObscurs > 0 || cadresCaches > 0 || redirections > 0 || liensJavascript > 3 -> Niveau.DOUTEUSE
            formulairesAutreDomaine > 0 -> Niveau.A_SURVEILLER
            scriptsAutreDomaine > 0 || cadres > 0 || exterieursRetires > 20 -> Niveau.A_SURVEILLER
            else -> Niveau.RIEN
        }
    }

    enum class Niveau { PAS_MESURE, RIEN, A_SURVEILLER, DOUTEUSE, HOSTILE }

    data class Resultat(val html: String, val bilan: Bilan, val titre: String)

    fun nettoyer(brut: ByteArray, jeu: String?, adresse: String): Resultat {
        val b = Bilan()
        val doc = Jsoup.parse(java.io.ByteArrayInputStream(brut), jeu, adresse)
        val domaine = domaineDe(adresse)
        var octetsCopies = 0L

        // 1. scripts : comptés (autre domaine, obscurs), puis retirés
        for (s in doc.select("script")) {
            b.scripts++
            val src = s.absUrl("src")
            if (src.isNotEmpty() && domaineDe(src) != domaine) b.scriptsAutreDomaine++
            val code = s.data()
            if (OBSCUR.any { it.containsMatchIn(code) } || LONG_BASE64.containsMatchIn(code)) b.scriptsObscurs++
            s.remove()
        }
        // <noscript> : JavaScript est coupé, son contenu est ce que le site prévoit pour nous
        doc.select("noscript").forEach { it.unwrap() }

        // 2. cadres et objets
        for (f in doc.select("iframe, frame, frameset, object, embed, applet, portal")) {
            b.cadres++
            val st = f.attr("style").lowercase()
            if (f.attr("width") == "0" || f.attr("height") == "0" || f.hasAttr("hidden") ||
                st.contains("display:none") || st.contains("visibility:hidden")) b.cadresCaches++
            f.remove()
        }
        // 3. redirections, base, préchargements, manifestes
        for (m in doc.select("meta[http-equiv]")) {
            // Seule une redirection vers un AUTRE domaine compte (pas un simple rafraîchissement du site).
            if (m.attr("http-equiv").equals("refresh", true)) {
                val cible = Regex("(?i)url\\s*=\\s*['\"]?([^'\";]+)").find(m.attr("content"))?.groupValues?.get(1)?.trim()
                val abs = cible?.let { try { java.net.URI(adresse).resolve(it).toString() } catch (_: Exception) { null } }
                if (abs != null && domaineDe(abs) != domaine) b.redirections++
            }
            m.remove()
        }
        doc.select("base, link[rel~=(?i)(preload|prefetch|dns-prefetch|preconnect|modulepreload|manifest|icon|apple-touch-icon)]").remove()

        // 4. attributs on* et liens javascript:
        for (e in doc.getAllElements()) {
            for (a in e.attributes().asList()) {
                val k = a.key.lowercase()
                if (k.startsWith("on")) { e.removeAttr(a.key); b.attributsOn++; continue }
                if (k in ATTR_URL && a.value.trim().lowercase().let { it.startsWith("javascript:") || it.startsWith("vbscript:") }) {
                    e.removeAttr(a.key); b.liensJavascript++
                }
            }
            e.removeAttr("srcset"); e.removeAttr("integrity"); e.removeAttr("ping")
        }

        // 5. formulaires : l'envoi est coupé par la règle de sécurité ; on compte ceux qui partent ailleurs
        for (f in doc.select("form")) {
            val act = f.absUrl("action")
            if (act.isNotEmpty() && domaineDe(act) != domaine) {
                b.formulairesAutreDomaine++
                if (f.select("input[type=password]").isNotEmpty()) b.formulairesMdpAutreDomaine++
            }
        }

        // 5 bis. aucun identifiant ne passe par une vue réécrite : les champs sont désactivés ;
        // une page de connexion est signalée (passer en Interactif ou ouvrir ailleurs)
        if (doc.select("input[type=password], input[type=email], input[autocomplete~=(?i)(username|email|password)]").isNotEmpty())
            b.connexion = true
        for (c in doc.select("input, textarea, select, button")) c.attr("disabled", "disabled")

        // 6. feuilles de style : celles du domaine sont copiées dans la page, les autres retirées
        for (l in doc.select("link[rel~=(?i)stylesheet]")) {
            val u = l.absUrl("href")
            val css = if (u.isNotEmpty() && domaineDe(u) == domaine && octetsCopies < TOTAL_MAX) chercher(u, CSS_MAX) else null
            if (css != null && css.first.startsWith("text/css")) {
                val texte = nettoyerCss(String(css.second, Charsets.UTF_8), u, domaine, b)
                octetsCopies += texte.length
                l.after(Element("style").appendText(texte)); b.copiesDansLaPage++
            } else b.exterieursRetires++
            l.remove()
        }
        for (s in doc.select("style")) {
            val t = nettoyerCss(s.data(), adresse, domaine, b)
            s.empty(); s.appendText(t)
        }
        for (e in doc.select("[style]")) e.attr("style", nettoyerCss(e.attr("style"), adresse, domaine, b))

        // 7. images et médias : copiées si du domaine (bornées), sinon retirées
        var images = 0
        for (img in doc.select("img[src], input[type=image][src], video[poster], source[src], video[src], audio[src], track[src]")) {
            val attr = if (img.hasAttr("poster")) "poster" else "src"
            val u = img.absUrl(attr)
            if (u.startsWith("data:")) continue
            val donnee = if (img.tagName() == "img" && domaineDe(u) == domaine && images < IMAGES_MAX && octetsCopies < TOTAL_MAX)
                chercher(u, IMAGE_MAX)?.takeIf { it.first.startsWith("image/") && !it.first.contains("svg") } else null
            if (donnee != null) {
                img.attr(attr, "data:" + donnee.first.substringBefore(';').trim() + ";base64," + Base64.getEncoder().encodeToString(donnee.second))
                images++; octetsCopies += donnee.second.size; b.copiesDansLaPage++
            } else {
                b.exterieursRetires++
                if (img.tagName() == "img") img.attr("src", "").attr("data-jaiview", "retiree") else img.remove()
            }
        }
        doc.select("svg use[href], svg use[xlink:href], svg image").forEach { b.exterieursRetires++; it.remove() }

        // 8. liens : rendus absolus (le moteur ne connaît pas l'adresse d'origine) ; un clic repasse par le nettoyage
        for (a in doc.select("a[href], area[href]")) {
            val u = a.absUrl("href")
            if (u.startsWith("http://") || u.startsWith("https://")) a.attr("href", u) else if (!a.attr("href").startsWith("#")) a.removeAttr("href")
        }

        // 9. règle de sécurité en tête : rien ne se charge de l'extérieur, aucun envoi de formulaire
        doc.head().prependElement("meta").attr("http-equiv", "Content-Security-Policy").attr("content", CSP)
        doc.head().prependElement("meta").attr("charset", "utf-8")
        doc.outputSettings().prettyPrint(false).charset(Charsets.UTF_8)
        return Resultat(doc.outerHtml(), b, doc.title().take(200))
    }

    private fun nettoyerCss(css: String, base: String, domaine: String, b: Bilan): String {
        var t = IMPORT.replace(css) { b.exterieursRetires++; "" }
        t = URL_CSS.replace(t) { m ->
            val brut = m.groupValues[2].trim()
            if (brut.startsWith("data:") && !brut.startsWith("data:text/html")) m.value
            else { b.exterieursRetires++; "none" }
        }
        t = EXPRESSION.replace(t) { b.liensJavascript++; "" }
        return t
    }

    companion object {
        const val CSP = "default-src 'none'; img-src data:; style-src 'unsafe-inline'; font-src data:; media-src data:; form-action 'none'; base-uri 'none'; frame-src 'none'; connect-src 'none'"
        private const val CSS_MAX = 512 * 1024
        private const val IMAGE_MAX = 1024 * 1024
        private const val IMAGES_MAX = 60
        private const val TOTAL_MAX = 12L * 1024 * 1024
        private val ATTR_URL = setOf("href", "src", "action", "formaction", "data", "xlink:href", "poster", "background")
        private val IMPORT = Regex("@import[^;]*;?", RegexOption.IGNORE_CASE)
        private val URL_CSS = Regex("url\\(\\s*(['\"]?)(.*?)\\1\\s*\\)", RegexOption.IGNORE_CASE)
        private val EXPRESSION = Regex("expression\\s*\\(|-moz-binding|behavior\\s*:", RegexOption.IGNORE_CASE)
        private val OBSCUR = listOf(
            Regex("\\beval\\s*\\("), Regex("\\bnew\\s+Function\\s*\\("), Regex("\\batob\\s*\\("),
            Regex("String\\.fromCharCode\\s*\\((\\s*\\d+\\s*,){20,}"), Regex("document\\.write\\s*\\(\\s*unescape"),
            Regex("(\\\\x[0-9a-fA-F]{2}){40,}")
        )
        private val LONG_BASE64 = Regex("[A-Za-z0-9+/]{2000,}={0,2}")
        // Domaines à deux niveaux connus (liste courte ; sans liste publique complète, on reste prudent).
        private val SUFFIXES_DOUBLES = setOf("co.uk", "org.uk", "ac.uk", "gov.uk", "com.au", "net.au", "org.au", "co.nz",
            "co.jp", "com.br", "com.mx", "co.za", "com.cn", "qc.ca", "on.ca", "bc.ca", "ab.ca", "gc.ca", "gouv.qc.ca", "gouv.fr", "co.in")

        /** Le domaine « du site » d'une adresse (ex. www.lapresse.ca → lapresse.ca). "" si illisible. */
        fun domaineDe(adresse: String): String {
            val h = try { URI(adresse).host?.lowercase()?.trimEnd('.') } catch (_: Exception) { null } ?: return ""
            if (h.all { it.isDigit() || it == '.' } || h.contains(':')) return h
            val p = h.split('.')
            if (p.size <= 2) return h
            val deux = p.takeLast(2).joinToString(".")
            val trois = p.takeLast(3).joinToString(".")
            return if (deux in SUFFIXES_DOUBLES || trois in SUFFIXES_DOUBLES) p.takeLast(if (trois in SUFFIXES_DOUBLES) 4 else 3).joinToString(".") else deux
        }
    }
}

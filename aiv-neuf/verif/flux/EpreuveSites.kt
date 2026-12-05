// AV8 (2 déc. 2026) : la page des connexions regroupée par app puis par site. PUR, JVM seule.
// cd aiv-neuf && C=android/app/src/main/java/com/jaivu/aiv/coeur && kotlinc $C/RegroupementFlux.kt $C/RegroupementSites.kt $C/EvenementJournal.kt $C/Json.kt $C/CatalogueEvenements.kt $C/IdFormat.kt verif/flux/EpreuveSites.kt -d /tmp/sites.jar
// java -cp /tmp/sites.jar:<stdlib> EpreuveSitesKt
import com.jaivu.aiv.coeur.RegroupementFlux.Flux
import com.jaivu.aiv.coeur.RegroupementSites
import java.util.Locale

fun main() {
    var ok = 0; var ko = 0
    fun k(n: String, c: Boolean) { if (c) ok++ else { ko++; println("ÉCHEC  $n") } }
    var seq = 0L
    fun f(p: String?, hote: String, port: Int? = 443, proto: String = "TCP", tx: Long? = 100, rx: Long? = 1000, ferme: Boolean = true, t: Long = 1_000) =
        Flux("c" + (++seq), p, 10123, proto, hote, port, tx, rx, ferme, null, t, t, seq, seq, 1)

    val l = listOf(
        f("com.app.a", "api.exemple.com", 443), f("com.app.a", "api.exemple.com", 8443, "UDP"), f("com.app.a", "API.Exemple.com."),
        f("com.app.a", "cdn.autre.net", t = 5_000), f("com.app.b", "142.250.80.46", tx = null, rx = null, ferme = false),
        f(null, "?"), f("com.app.b", "2607:f8b0:4004:c07::64"),
    )
    val apps = RegroupementSites.regrouper(l)
    k("3 groupes d'apps (a, b, non identifiée)", apps.map { it.paquet } == listOf("com.app.a", "com.app.b", null))
    val a = apps[0]
    k("app a : 4 flux, 2 sites", a.nombre == 4 && a.sites.size == 2)
    k("site regroupe ports, protocoles et casse", a.sites[0].nom == "api.exemple.com" && a.sites[0].nombre == 3 &&
        a.sites[0].ports == listOf(443, 8443) && a.sites[0].protocoles == listOf("TCP", "UDP"))
    k("site le plus utilisé d'abord", a.sites[1].nom == "cdn.autre.net")
    k("octets additionnés par site", a.sites[0].tx == 300L && a.sites[0].rx == 3000L)
    val b = apps[1]
    k("adresse IPv4 dite comme adresse", b.sites.first { it.nom == "142.250.80.46" }.estAdresse)
    k("adresse IPv6 dite comme adresse", b.sites.first { it.nom.startsWith("2607") }.estAdresse)
    k("un nom n'est pas une adresse", !a.sites[0].estAdresse)
    k("pas mesuré compté à part", b.sites.first { it.nom == "142.250.80.46" }.mesures == 0)
    k("ouverts comptés", b.sites.first { it.nom == "142.250.80.46" }.ouverts == 1)
    k("non identifiée en dernier même si plus active", RegroupementSites.regrouper(List(5) { f(null, "x.org") } + f("com.z", "y.org")).last().paquet == null)
    val fr = Locale.CANADA_FRENCH
    k("taille : octets", RegroupementSites.taille(512, fr) == RegroupementSites.Taille("512", 0))
    k("taille : Ko avec virgule", RegroupementSites.taille(1536, fr) == RegroupementSites.Taille("1,5", 1))
    k("taille : Mo", RegroupementSites.taille(5L * 1024 * 1024, Locale.ENGLISH) == RegroupementSites.Taille("5.0", 2))
    k("taille : grand nombre sans décimale", RegroupementSites.taille(300L * 1024 * 1024, Locale.ENGLISH) == RegroupementSites.Taille("300", 2))
    println("Sites : $ok réussies, $ko échouées")
    if (ko > 0) kotlin.system.exitProcess(1)
}

// Alerte vers claude-ai (2 déc. 2026) : forme du texte, regroupement, débit, suite d'un échec. PUR, JVM seule.
// kotlinc core/src/main/kotlin/com/jaivu/ads/core/reveil/AlerteClaude.kt verif/EpreuveAlerteClaude.kt -d /tmp/a.jar
// java -cp /tmp/a.jar:<stdlib> EpreuveAlerteClaudeKt
import com.jaivu.ads.core.reveil.AlerteClaude
import com.jaivu.ads.core.reveil.AlerteClaude.Avis

fun main() {
    var ok = 0; var ko = 0
    fun k(n: String, c: Boolean) { if (c) ok++ else { ko++; println("ÉCHEC  $n") } }
    val p1 = "2a34866526de0ccc194efe28d3c41360"; val p2 = "565ff2bcadb297d3aa8079265baefa25"

    k("url", AlerteClaude.url("trig_01V15k3Fu5S9J2Lvr9uGij4v") == "https://api.anthropic.com/v1/claude_code/routines/trig_01V15k3Fu5S9J2Lvr9uGij4v/fire")
    for (mal in listOf(null, "", "trig_x", "trig_01V15k3Fu5S9J2/../x", "trig_01V15k3Fu5S9J2Lvr9uGij4v?a=b", "http://x"))
        k("trigger refusé : $mal", AlerteClaude.url(mal) == null)
    k("avis valide", AlerteClaude.avis(p1, 8273, "claude-termux") == Avis(p1, 8273, "claude-termux"))
    for ((p, n, a) in listOf(Triple("ABC", 1L, "x"), Triple(p1, 0L, "x"), Triple(p1, 1L, "a b"), Triple(p1, 1L, "a\"}"), Triple(p1, 1L, "")))
        k("avis refusé : $p $n $a", AlerteClaude.avis(p, n, a) == null)
    for (mal in listOf("court", "a".repeat(19), "abc def ghi jkl mno pq", "x\r\nHost: y" + "a".repeat(20)))
        k("jeton refusé : ${mal.take(12)}", !AlerteClaude.JETON.matches(mal))
    k("jeton accepté", AlerteClaude.JETON.matches("sk-ant-rt01-" + "Ab9_".repeat(10)))

    val t = AlerteClaude.texte(listOf(Avis(p1, 5, "erick"), Avis(p2, 7, "claude-termux")))
    k("texte", t == "[reveil/1] projet=$p1 n=5 auteur=erick ; projet=$p2 n=7 auteur=claude-termux")
    k("corps JSON", AlerteClaude.corps(t) == "{\"text\":\"$t\"}")
    k("corps refuse un guillemet", runCatching { AlerteClaude.corps("a\"b") }.isFailure)
    val six = (1..7).map { Avis("%032x".format(it), it.toLong(), "x") }
    k("au plus 5 projets nommés, reste compté", AlerteClaude.texte(six).endsWith(" ; +2") && AlerteClaude.texte(six).split("projet=").size == 6)

    k("réponse ok", AlerteClaude.reponseOk(200, "{\"type\":\"routine_fire\",\"claude_code_session_id\":\"s\"}"))
    k("2xx sans type refusé", !AlerteClaude.reponseOk(200, "{}"))
    k("401 arrête", AlerteClaude.suite(401) == AlerteClaude.Suite.ARRETER)
    k("404 arrête", AlerteClaude.suite(404) == AlerteClaude.Suite.ARRETER)
    k("429 réessaie", AlerteClaude.suite(429) == AlerteClaude.Suite.REESSAYER)
    k("503 réessaie", AlerteClaude.suite(503) == AlerteClaude.Suite.REESSAYER)
    k("recul 1 min", AlerteClaude.recul(1) == 60_000L)
    k("recul plafonné 30 min", AlerteClaude.recul(20) == 30 * 60_000L)

    // File : regroupement et débit (intervalle 180 s, 3 par heure pour l'épreuve).
    val f = AlerteClaude.File(180_000L, 3)
    k("file vide : rien", f.delai(0) == null)
    f.ajouter(Avis(p1, 5, "a")); f.ajouter(Avis(p1, 3, "b")); f.ajouter(Avis(p2, 1, "c")); f.ajouter(Avis(p1, 9, "d"))
    k("un projet = une ligne, plus grand n°", f.taille() == 2)
    val l1 = f.prendre(1_000)!!
    k("premier envoi immédiat, n° 9 gardé", l1.size == 2 && l1[0] == Avis(p1, 9, "d"))
    f.ajouter(Avis(p2, 2, "c"))
    k("intervalle respecté", f.delai(60_000) == 120_000L && f.prendre(60_000) == null)
    k("après l'intervalle : part", f.prendre(181_000)?.size == 1)
    f.ajouter(Avis(p1, 10, "a")); k("3e envoi", f.prendre(400_000) != null)
    f.ajouter(Avis(p1, 11, "a"))
    k("plafond horaire : attend la fin de l'heure du 1er envoi", f.delai(600_000) == 1_000L + 3_600_000L - 600_000L)
    k("rien ne part avant", f.prendre(3_000_000) == null)
    k("part après l'heure", f.prendre(3_601_000)?.single()?.n == 11L)
    val g = AlerteClaude.File(0L, 25)
    g.ajouter(Avis(p1, 4, "a")); val l = g.prendre(0)!!; g.ajouter(Avis(p1, 6, "a")); g.rendre(l)
    k("échec rendu : le plus récent gagne", g.prendre(1)!!.single().n == 6L)
    k("par heure borné à 25", AlerteClaude.File(0, 999).parHeure == 25)

    println("Alerte claude-ai : $ok réussies, $ko échouées")
    if (ko > 0) kotlin.system.exitProcess(1)
}

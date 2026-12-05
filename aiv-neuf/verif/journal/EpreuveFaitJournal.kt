// AV5 (2 déc. 2026) : faits des journaux reçus d'ADS — forme, heure, faits autour d'une anomalie. PUR, JVM seule.
// kotlinc android/app/src/main/java/com/jaivu/aiv/coeur/Json.kt android/app/src/main/java/com/jaivu/aiv/coeur/FaitJournal.kt android/app/src/main/java/com/jaivu/aiv/coeur/ContratFaitsJournal.kt verif/journal/EpreuveFaitJournal.kt -d /tmp/fj.jar
// java -cp /tmp/fj.jar:<stdlib> EpreuveFaitJournalKt
import com.jaivu.aiv.coeur.FaitJournal

fun main() {
    var ok = 0; var ko = 0
    fun k(n: String, c: Boolean) { if (c) ok++ else { ko++; println("ÉCHEC  $n") } }
    val boot = "6f1c2a9e-1b2c-4d5e-8f90-123456789abc"
    fun f(app: String = "com.jarvis.ads", b: String? = boot, e: Long? = 1000L, s: String? = "crash", c: String? = "SIGSEGV", v: Map<String, Any?>? = mapOf("pid" to "4242"))
        = FaitJournal.valide(app, b, e, s, c, v)

    k("fait valide", f() != null)
    k("paquet invalide", f(app = "pas un paquet") == null)
    k("boot invalide", f(b = "x;y") == null)
    k("elapsed négatif", f(e = -1) == null)
    k("sorte invalide", f(s = "Crash!") == null)
    k("code invalide", f(c = "a b") == null)
    k("clé de valeur invalide", f(v = mapOf("Pid" to "1")) == null)
    k("valeur nulle refusée", f(v = mapOf("pid" to null)) == null)
    k("caractère de contrôle refusé", f(v = mapOf("m" to "a\nb")) == null)
    k("URL avec chemin refusée", f(v = mapOf("u" to "https://ex.com/secret?q=1")) == null)
    k("nom d'hôte seul accepté", f(v = mapOf("hote" to "api.example.com")) != null)
    k("plus de 8 valeurs refusé", f(v = (1..9).associate { "k$it" to "v" }) == null)
    k("boot mis en minuscules", f(b = boot.uppercase())!!.bootId == boot)

    val x = f()!!
    k("heure : même démarrage", FaitJournal.utc(x, boot, 61_000, 1_700_000_060_000) == 1_700_000_000_000)
    k("heure : autre démarrage = inconnue", FaitJournal.utc(x, "0000aaaa-0000", 61_000, 1_700_000_060_000) == null)
    k("heure : fait dans le futur = inconnue", FaitJournal.utc(x, boot, 500, 1_700_000_060_000) == null)

    val t0 = 1_700_000_000_000L
    val places = listOf(
        FaitJournal.Place(f(c = "A")!!, t0 - 5_000), FaitJournal.Place(f(c = "B")!!, t0 + 2_000),
        FaitJournal.Place(f(c = "C")!!, t0 + 90_000), FaitJournal.Place(f(app = "com.autre.app", c = "D")!!, t0))
    val p = FaitJournal.autour(places, "com.jarvis.ads", t0, 60_000)
    k("autour : même app, dans la fenêtre", p.map { it.fait.code } == listOf("B", "A"))
    k("autour : sens avant/après", !p[0].avant && p[1].avant && p[1].ecartMs == -5_000L)
    k("autour : max respecté", FaitJournal.autour(places, "com.jarvis.ads", t0, 600_000, max = 1).size == 1)

    // Format v1 (n° 8719) : valeurs chaînes ou entiers ; enveloppe lue par ContratFaitsJournal (AV7, claude-termux).
    k("valeur entière acceptée (en texte)", f(v = mapOf("pid" to 4242L))!!.valeurs["pid"] == "4242")
    k("valeur booléenne refusée", f(v = mapOf("x" to true)) == null)
    val bootK = com.jaivu.aiv.coeur.ContratFaitsJournal.bootFamille(boot, -1)
    k("boot de la famille (« k » + 32 hexa) accepté", bootK.length == 33 && bootK[0] == 'k' && f(b = bootK) != null)
    k("boot avec « c » accepté", f(b = "c" + "0123456789abcdef".repeat(2)) != null)
    k("boot avec une autre lettre refusé", f(b = "z" + "0123456789abcdef".repeat(2)) == null)
    val crash = """{"app":"com.jarvis.ads","boot_id":"$bootK","elapsed_ms":1200,"sorte":"crash","code":"app_plantee","valeurs":{"processus":"com.jarvis.ads","exception":"NullPointerException"}}"""
    val debut = """{"app":"com.jarvis.ads","boot_id":"$bootK","elapsed_ms":5,"sorte":"demarrage","code":"app_demarree","valeurs":{"processus":"com.jarvis.ads","pid":77}}"""
    val lu = com.jaivu.aiv.coeur.ContratFaitsJournal.valider("""{"v":1,"faits":[$crash,$debut]}""")
    k("envoi lu : 2 faits", lu != null && lu.size == 2)
    k("envoi : valeurs gardées (entier en texte)", lu!![0].valeurs["exception"] == "NullPointerException" && lu[1].valeurs["pid"] == "77")
    k("envoi : un fait hors forme refuse toute l'enveloppe", com.jaivu.aiv.coeur.ContratFaitsJournal.valider("""{"v":1,"faits":[$crash,{"app":"pas valide"}]}""") == null)
    k("envoi : code hors de sa sorte refusé", com.jaivu.aiv.coeur.ContratFaitsJournal.valider("""{"v":1,"faits":[${crash.replace("app_plantee", "app_bloquee")}]}""") == null)
    k("envoi : mauvaise version refusée", com.jaivu.aiv.coeur.ContratFaitsJournal.valider("""{"v":2,"faits":[$crash]}""") == null)
    k("envoi : plus de 50 faits refusé", com.jaivu.aiv.coeur.ContratFaitsJournal.valider("{\"v\":1,\"faits\":[" + (1..51).joinToString(",") { crash } + "]}") == null)

    println("FaitJournal : $ok réussies, $ko échouées")
    if (ko > 0) kotlin.system.exitProcess(1)
}

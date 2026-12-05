// Réveil par ADS (2 déc. 2026) : décision PURE du bip vers le Terminal (CiblesBip). JVM seule.
// kotlinc app/src/main/java/com/jaivu/ads/guardian/CiblesBip.kt verif/EpreuveReveil.kt -d /tmp/r.jar && java -cp /tmp/r.jar:<stdlib> EpreuveReveilKt [maintien-termux.json]
import com.jaivu.ads.guardian.CiblesBip
import java.io.File

fun main(args: Array<String>) {
    var ok = 0; var ko = 0
    fun k(n: String, c: Boolean) { if (c) ok++ else { ko++; println("ÉCHEC  $n") } }
    val ign = listOf("claude-terminal")
    fun d(refus: String? = null, titre: String = "Projet X · erick", arg: String? = "bip_projet", canal: String? = "projets",
          dernier: Long? = null, t: Long = 100_000L) = CiblesBip.decider(refus, ign, titre, arg, canal, dernier, t, 30)

    k("message d'Erick dans un projet → projet", d() == CiblesBip.Decision(null, "projet"))
    k("réponse → conversation", d(arg = "bip_conversation", canal = "reponses").quoi == "conversation")
    // AD7 (lot 0) : canal suivi = l'avis de Jarvis ; réveil seulement si la cible est à avertir et n'est pas l'auteur.
    val P = "0123456789abcdef0123456789abcdef"
    fun av(auteur: String = "claude-ai", pour: List<String?> = listOf("claude-terminal", "claude-termux")) = CiblesBip.lireAvis(P, 7L, auteur, pour)
    fun ds(avis: CiblesBip.Avis?, titre: String = "AIV · claude-ai") = CiblesBip.decider(null, ign, titre, "bip_projet", "suivi", null, 100_000L, 30, avis)
    k("avis valide : claude-terminal averti → projet", ds(av()) == CiblesBip.Decision(null, "projet"))
    k("avis : claude-terminal auteur → jamais réveillé par lui-même", ds(av(auteur = "claude-terminal"), "AIV · claude-terminal").motif == CiblesBip.REFUS_AUTEUR)
    k("avis : claude-terminal pas dans « pour » → rien", ds(av(pour = listOf("claude-termux"))).motif == CiblesBip.REFUS_PAS_MEMBRE)
    k("canal suivi sans avis → rien", ds(null).motif == CiblesBip.REFUS_AVIS)
    k("avis : projet hors forme refusé", CiblesBip.lireAvis("PAS-HEX", 7L, "erick", listOf("claude-terminal")) == null)
    k("avis : n absent ou nul refusé", CiblesBip.lireAvis(P, null, "erick", listOf("x")) == null && CiblesBip.lireAvis(P, 0L, "erick", listOf("x")) == null)
    k("avis : nom invalide dans « pour » refusé", av(pour = listOf("claude-terminal", "pas un nom !")) == null && av(pour = listOf("claude-terminal", null)) == null)
    k("avis : « pour » vide ou trop long refusé", av(pour = emptyList()) == null && av(pour = List(31) { "m$it" }) == null)
    k("avis : auteur invalide refusé", CiblesBip.lireAvis(P, 7L, "a b", listOf("claude-terminal")) == null)
    k("claude-termux : averti quand claude-ai écrit", CiblesBip.refusAvis(av(), listOf("claude-termux", "Jarvis-code")) == null)
    k("claude-termux : pas réveillé par lui-même", CiblesBip.refusAvis(av(auteur = "claude-termux"), listOf("claude-termux", "Jarvis-code")) == CiblesBip.REFUS_AUTEUR)
    k("le titre ne décide plus pour le canal suivi (l'avis fait foi)", ds(av(), "AIV · claude-terminal").quoi == "projet")
    k("avis jamais jeté par l'intervalle (le connecteur regroupe)", CiblesBip.decider(null, ign, "AIV · claude-ai", "bip_projet", "suivi", 95_000L, 100_000L, 30, av()).quoi == "projet")
    k("refus commun gardé", d(refus = "signature_differente") == CiblesBip.Decision("signature_differente", null))
    k("claude-terminal ne se réveille pas lui-même", d(titre = "Conversation Jarvis · claude-terminal").motif == CiblesBip.REFUS_AUTEUR)
    k("claude-termux réveille le Terminal", d(titre = "Conversation Jarvis · claude-termux").quoi == "projet")
    k("canal inconnu refusé", d(arg = null, canal = "autre").motif == CiblesBip.REFUS_CANAL)
    k("10 s après le dernier : regroupé", d(dernier = 90_000L).motif == CiblesBip.REFUS_REGROUPE)
    k("30 s après : permis", d(dernier = 70_000L).quoi == "projet")
    k("dernier d'un autre démarrage (plus grand) : permis", d(dernier = 500_000L).quoi == "projet")
    k("le texte n'entre jamais : quoi dans la liste fermée", listOf("projets", "reponses", "x").map { c ->
        CiblesBip.quoi(c, if (c == "reponses") "bip_conversation" else "bip_projet") }.all { it in setOf("projet", "conversation") })

    k("clé à part : le premier Terminal garde celle d'avant, les autres la leur",
        CiblesBip.cleDernier("b", "com.jarvis.terminal.jaiview", "com.jarvis.terminal.jaiview") == "b" &&
        CiblesBip.cleDernier("b", "com.jarvis.terminal.backend", "com.jarvis.terminal.jaiview") == "b_com_jarvis_terminal_backend")

    // La config de la série jarvis : canal suivi et cible terminal présents, auteurs ignorés corrects.
    args.getOrNull(0)?.let { f ->
        val t = File(f).readText()
        k("config : canal suivi", Regex("\"suivi\"\\s*:\\s*\"bip_projet\"").containsMatchIn(t))
        k("config : cible terminal", t.contains("\"com.jarvis.terminal.jaiview.REVEIL\"") && t.contains("\"com.jarvis.terminal.jaiview\""))
        // TM5 : 3 cibles, chacune ignore SON membre (jamais de réveil de soi-même) et vise <paquet>.REVEIL.
        for ((p, m) in listOf("jaiview" to "claude-terminal", "backend" to "claude-backend", "frontend" to "claude-frontend"))
            k("config : Terminal $p réveillé pour $m seulement",
                Regex("\"paquet\"\\s*:\\s*\"com\\.jarvis\\.terminal\\.$p\",\\s*\"action\"\\s*:\\s*\"com\\.jarvis\\.terminal\\.$p\\.REVEIL\",\\s*\"auteurs_ignores\"\\s*:\\s*\\[\\s*\"$m\"\\s*\\]").containsMatchIn(t))
        for (p in listOf("backend", "frontend"))
            k("config : Terminal $p réveillé par le canal suivi seulement",
                Regex("\"com\\.jarvis\\.terminal\\.$p\\.REVEIL\"[^}]*\"canaux\"\\s*:\\s*\\[\\s*\"suivi\"\\s*\\]").containsMatchIn(t))
    }
    println("Réveil (ADS → Terminal) : $ok réussies, $ko en échec")
    if (ko > 0) kotlin.system.exitProcess(1)
}


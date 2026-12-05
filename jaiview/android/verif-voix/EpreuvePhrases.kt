// JV1 (2 déc. 2026) : la réponse lue phrase par phrase. PUR, JVM seule.
// cd jaiview/android && kotlinc app/src/main/java/com/jarvis/jaiview/coeur/Phrases.kt verif-voix/EpreuvePhrases.kt -d /tmp/ph.jar
// java -cp /tmp/ph.jar:<stdlib> EpreuvePhrasesKt
import com.jarvis.jaiview.coeur.Phrases

fun main() {
    var ok = 0; var ko = 0
    fun k(n: String, c: Boolean) { if (c) ok++ else { ko++; println("ÉCHEC  $n") } }
    k("découpe simple", Phrases.decouper("Bonjour Erick. La pastille est verte ! Tout va bien ?") == listOf("Bonjour Erick.", "La pastille est verte !", "Tout va bien ?"))
    k("phrase courte collée", Phrases.decouper("Oui. La compilation n° 136 passe.") == listOf("Oui. La compilation n° 136 passe."))
    k("mise en forme retirée", Phrases.pourVoix("**Fait** : `apk-136` et # titre") == "Fait : apk-136 et titre")
    k("lien dit « lien »", Phrases.pourVoix("Voir https://aiv.soy/x?y=1 ici") == "Voir lien ici")
    k("bloc de code sauté", Phrases.decouper("Avant le code.\n```\nval x = 1\n```\nAprès le code.") == listOf("Avant le code.", "Après le code."))
    k("puces retirées", Phrases.decouper("- premier point ici\n- second point ici") == listOf("premier point ici", "second point ici"))
    k("nombre décimal pas coupé", Phrases.decouper("La version 3.6 est prête.") == listOf("La version 3.6 est prête."))
    val f = Phrases.Flux()
    k("flux : rien tant que la phrase n'est pas finie", f.pousser("La compilation").isEmpty())
    k("flux : phrase finie rendue", f.pousser("La compilation passe sur GitHub. Ensuite") == listOf("La compilation passe sur GitHub."))
    k("flux : pas relue", f.pousser("La compilation passe sur GitHub. Ensuite je coche").isEmpty())
    k("flux : la fin rend le reste", f.finir("La compilation passe sur GitHub. Ensuite je coche l'étape.") == listOf("Ensuite je coche l'étape."))
    val g = Phrases.Flux()
    g.pousser("Première phrase complète. ")
    k("flux : début remis en forme, on reprend après la partie commune", g.finir("Première phrase complète. Deuxième phrase complète.") == listOf("Deuxième phrase complète."))
    k("flux : texte entier d'un coup", Phrases.Flux().finir("Un. Deux trois quatre cinq.") == listOf("Un. Deux trois quatre cinq."))
    println("Phrases : $ok réussies, $ko échouées")
    if (ko > 0) kotlin.system.exitProcess(1)
}

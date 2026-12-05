// EvenementJournal.kt — la structure d'un événement du journal `journal-cellulaire/2`.
//
// LA SOURCE DE VÉRITÉ DU FORMAT
// Ce n'est pas ce fichier : c'est le LECTEUR de l'analyseur
// (`postes/analyseur-v2/aivwatcher/journal.py` et `schemas.py`), qui découvre
// les rôles par la FORME et la CARDINALITÉ des valeurs. Ce fichier a donc été
// écrit en lisant le lecteur, et les noms ET FORMES de champs sont choisis pour
// que la découverte tombe juste :
//
//   boot_id      → 32 hexadécimaux CONSTANTS par morceaux   → rôle `boot`
//   elapsed_ms   → entier croissant, < 10^10                → rôle `elapsed`
//   utc          → NOMBRE epoch en ms (> 10^11)             → rôle `utc`
//   category     → libellé court, cardinalité < 30          → rôle `categorie`
//   event        → libellé court, cardinalité ≤ 30          → rôle `evenement`
//   package      → nom de paquet Android                    → rôle `paquet`
//   severity     → `info`/`warn`/`high`/`critical`          → rôle `gravite`
//   event_version → entier petit, constant                  → rôle `version`
//   schema       → libellé constant                         → rôle `schema`
//   event_id     → 32 hexadécimaux VARIABLES                → rôle `id`
//   seq          → entier croissant                         → rôle `sequence`
//
// LA FORME DE `utc` A ÉTÉ CORRIGÉE (défaut mesuré, pas supposé)
// -------------------------------------------------------------
// Ce fichier disait `utc → chaîne ISO 8601 → rôle utc`. C'ÉTAIT FAUX. Mesuré avec
// le code de l'analyseur (`verif/sonde-roles2.py` puis
// `verif/epreuve-schema-journal.py`) :
//
//   `utc` en chaîne ISO : nom +0,35, forme +1,00, comportement −0,40 = 0,95  < seuil 1,2
//   `utc` en nombre ms  : nom +0,35, forme +1,00, comportement +0,60 = 1,95  ≥ seuil 1,2
//
// La cause exacte : `schemas._indice_comportement` note le rôle `utc` sur la
// MONOTONIE de la `Serie`, et `Serie.monotonie()` ne lit que `serie.valeurs`
// (les valeurs NUMÉRIQUES). Une chaîne ISO ne remplit que `serie.chaines` : la
// monotonie vaut 0, le comportement est pénalisé, le rôle n'est JAMAIS attribué.
// Le journal était écrit correctement et lu SANS DATE — le zéro silencieux que
// le produit doit empêcher. Le codec écrit donc un NOMBRE (voir `CodecJournal`).
//
// `ts` du contrat de la porte reste une chaîne ISO : ce n'est pas le journal,
// c'est un `datetime` Pydantic, et la porte l'analyse ainsi. Deux formats, deux
// contrats, chacun chez soi.
//
// TROIS NOMS SONT ÉCARTÉS VOLONTAIREMENT, et c'est un choix mesuré :
//
//   * `kind` : le lecteur lui donne un indice de nom pour la catégorie ET pour le
//     nom d'événement (`INDICES_NOM`), ce qui rendait `category` ambigu (marge
//     insuffisante, rôle non attribué). `kind` n'apparaît donc QU'AU MOMENT DE
//     L'ENVOI, où le contrat de la porte l'exige — pas dans le journal.
//   * `domain` : le produit n'émet AUCUN domaine. Une destination réseau, même
//     sans contenu, décrit les habitudes d'Erick ; la promesse est « idcrypto ou
//     compteur ». L'analyseur signalera `domaine` comme non attribué : c'est exact,
//     et c'est préférable à une fuite.
//   * `wall`, `time`, `ts` : trois noms d'heure supplémentaires rendraient `utc`
//     ambigu (deux horodatages proches, marge insuffisante). Un seul champ d'heure,
//     un seul d'horloge monotone, un seul de catégorie.
//
// CE QUI N'EST DIT NULLE PART DANS UNE LIGNE
// Aucun texte, aucun numéro, aucun nom de personne, aucun courriel, aucune
// position, aucun contenu d'écran, aucun IMEI. `data` n'accepte que trois champs
// (`n`, `duree_ms`, `etat`) dont les deux premiers sont des nombres et le troisième
// un libellé d'un ensemble FERMÉ.
package com.jaivu.aiv.coeur

/**
 * Un événement du journal, tel qu'il est écrit sur disque (chiffré) et tel qu'il
 * part vers la porte.
 *
 * @param eventId identifiant unique (32 hexadécimaux) : c'est lui que la porte
 *        renvoie dans son accusé, et c'est l'accusé qui autorise l'effacement.
 * @param seq numéro de séquence global, strictement croissant sur la vie de
 *        l'installation (jamais remis à zéro : un redémarrage ne le réinitialise
 *        pas, sinon deux événements porteraient le même numéro).
 * @param bootId identifiant du démarrage (32 hexadécimaux).
 * @param elapsedMs millisecondes depuis le démarrage — LE temps de référence.
 * @param utcMillis heure murale en millisecondes epoch — INDICATIVE seulement. Elle
 *        est écrite dans le journal sous forme de NOMBRE (voir l'en-tête) : c'est la
 *        seule forme que le lecteur de l'analyseur rattache au rôle `utc`.
 * @param categorie catégorie du catalogue fermé.
 * @param evenement nom d'événement du catalogue fermé.
 * @param gravite gravité de l'échelle fermée.
 * @param source source du contrat (une seule est émise par ce produit : `aiv`).
 * @param paquet nom de paquet Android, ou null. Jamais un nom d'application
 *        lisible : le nom technique, tel qu'Android le déclare.
 * @param donnees champs `n` / `duree_ms` / `etat`, et rien d'autre.
 */
data class EvenementJournal(
    val eventId: String,
    val seq: Long,
    val bootId: String,
    val elapsedMs: Long,
    val utcMillis: Long,
    val categorie: String,
    val evenement: String,
    val gravite: String,
    val source: String,
    val paquet: String? = null,
    val donnees: Map<String, ValeurJson> = emptyMap()
) {

    /** Vrai si les champs obligatoires ont la forme attendue (contrôle bon marché). */
    fun formeValide(): Boolean =
        IdFormat.digestValide(eventId) &&
            seq >= 0L &&
            IdFormat.identifiantDemarrageValide(bootId) &&
            elapsedMs >= 0L &&
            CatalogueEvenements.categorieConnue(categorie) &&
            CatalogueEvenements.connu(evenement) &&
            CatalogueEvenements.graviteConnue(gravite) &&
            CatalogueEvenements.sourceEmise(source) &&
            (paquet == null || IdFormat.paquetValide(paquet))

    /**
     * Taille approximative de la ligne encodée, en octets. Sert à la comptabilité
     * de la file (l'espace d'Erick est la contrainte) : une estimation honnête vaut
     * mieux qu'une mesure exacte qui coûte un encodage complet.
     */
    fun tailleEstimee(): Long {
        var taille = 200L
        if (paquet != null) taille += paquet.length
        for ((cle, valeur) in donnees) {
            taille += cle.length + 8
            taille += when (valeur) {
                is ValeurJson.Texte -> valeur.valeur.length
                else -> 16
            }
        }
        return taille
    }
}

/**
 * Ensembles FERMÉS de libellés d'état.
 *
 * Même raison que le catalogue des événements : un `etat` libre finirait par
 * contenir un nom d'application ou un message. Ici, un libellé inconnu est refusé et
 * l'événement est abandonné — pas écrit « au cas où ».
 */
object EtatConnu {

    /** Libellés d'état acceptés. Minuscules, sans accent, sans espace. */
    val LIBELLES: Set<String> = setOf(
        // générique
        "actif", "inactif", "present", "absent", "ok", "echec", "autorise", "refuse",
        // trio
        "accuse", "muet", "bloque", "reveille",
        // VPN
        "etabli", "revoque", "protege", "non_protege",
        // fichiers et file
        "saturee", "reprise", "vide", "pleine",
        // écran
        "allume", "eteint", "verrouille", "deverrouille",
        // applications
        "installee", "desinstallee",
        // envoi
        "reseau", "accuse_illisible", "accuse_different", "auth_refusee",
        "non_configure", "file_vide",
        // sources
        "logcat", "dumpsys", "security_log", "network_log",
        // device owner
        "ads", "autre", "aucun",
        // 26 nov. (lot 4) : libellés DÉJÀ émis par le code mais absents de cette liste — leurs
        // événements étaient refusés (ETAT_INCONNU) et jamais écrits : vpn_perdu, file_debordement,
        // espace_faible, premier_plan_type.
        "perdu", "sqlite", "bas", "critique", "normal", "systeme_exempte", "synchro_donnees", "sans_type"
    )

    /** Vrai si ce libellé appartient à l'ensemble fermé. */
    fun connu(valeur: String?): Boolean = valeur != null && LIBELLES.contains(valeur)
}
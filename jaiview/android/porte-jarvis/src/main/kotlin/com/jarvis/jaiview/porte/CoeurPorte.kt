package com.jarvis.jaiview.porte

import com.jaivu.porte.Horloge
import com.jaivu.porte.PorteLocale
import com.jaivu.porte.Py
import com.jaivu.porte.Signeur
import java.io.File

/**
 * La porte EN PROCESSUS, telle que Jarvis la tient (Kotlin pur ; l'app fournit horloge et clé).
 *  - Stockage : fichiers sous `racine/<dossierPorte>`, ajout seul, fichiers neufs atomiques.
 *  - Journaliste : file des actes avant/après, en ajout seul, sous `racine/<dossierActes>/<nomActes>`.
 *  - Postes : absents (aucun modèle). Projets, étapes, fichiers, membres marchent sans eux.
 * Une seule instance par processus (le journal est verrouillé).
 */
class CoeurPorte(
    racine: File,
    dossierPorte: String,
    dossierActes: String,
    nomActes: String,
    empreinteProprietaire: String,
    horloge: Horloge,
    val signeur: Signeur,
) {
    val stockage = StockageAtomique(File(racine, dossierPorte), File(racine, "$dossierPorte-neufs"))
    val stockageActes = StockageAtomique(File(racine, dossierActes), File(racine, "$dossierActes-neufs"))
    val journaliste = JournalisteFichier(stockageActes, nomActes, horloge)
    val porte = PorteLocale(stockage, empreinteProprietaire, horloge, signeur, journaliste, null)

    /** Octets d'une enveloppe → réponse JSON (signée par la porte si elle est ouverte). */
    fun repondre(brut: ByteArray): ByteArray = porte.repondre(brut)

    /** Ce qu'Erick voit avant de signer. `cleConcorde` = la table inscrit bien la clé de CETTE porte. */
    class Preparation(
        val doc: LinkedHashMap<String, Any?>,
        val texte: String,
        val octetsASigner: ByteArray,
        val nomTable: String, val octetsTable: ByteArray,
        val nomSignature: String, val signatureTable: ByteArray,
        val clePorteTable: String?, val clePorte: String,
    ) {
        /** La clé désignée par la série (`clePorte`), sinon celle de la table. */
        val cleDesignee: String? get() = (doc["clePorte"] as String?) ?: clePorteTable
        /** La clé qui fera foi est bien celle de CETTE porte : signer peut ouvrir. */
        val cleConcorde: Boolean get() = cleDesignee == clePorte
        /** La table inscrit une autre clé : la série signée désigne celle de la porte de l'app. */
        val parReglages: Boolean get() = doc["clePorte"] != null
        /** 0.17.1 : ce qui change par rapport à la série en vigueur (vide si la porte est fermée ou rien ne change). */
        var difference: List<String> = emptyList()
        /** La porte est ouverte et la proposition change quelque chose : une nouvelle série est à signer. */
        val aSigner: Boolean get() = difference.isNotEmpty()
    }

    fun preparer(valeurs: ByteArray, cleProprietaire: ByteArray, octetsTable: ByteArray, signatureTable: ByteArray,
                 serieTable: Long, modeleNomTable: String, clesExternes: Map<String, String> = emptyMap()): Preparation {
        val v = FabriqueReglages.valeurs(valeurs)
        val nomT = FabriqueReglages.nomTable(modeleNomTable, serieTable)
        val nomS = "$nomT.sig"
        val cleTable = FabriqueReglages.clePorteDeLaTable(octetsTable)
        val maCle = Py.b64encode(signeur.publique())
        // Décision d'Erick (25 nov.) : pas de nouvelle table ; si elle inscrit une autre clé de porte,
        // la série qu'il signe désigne celle-ci (champ clePorte, montré en clair avant l'empreinte).
        val doc = FabriqueReglages.proposition(v, FabriqueReglages.prochaineSerie(stockage, porte), cleProprietaire, nomT, nomS,
            if (cleTable == maCle) null else maCle, clesExternes)
        return Preparation(doc, FabriqueReglages.texteClair(doc), FabriqueReglages.octetsASigner(doc), nomT, octetsTable, nomS, signatureTable,
            cleTable, maCle).also { p -> FabriqueReglages.serieEnVigueur(stockage, porte)?.let { p.difference = FabriqueReglages.difference(it, doc) } }
    }

    /** Après l'empreinte : dépose la table (déjà signée, telle quelle) puis propose la série signée. */
    fun proposer(p: Preparation, signature: ByteArray): PorteLocale.Resultat {
        FabriqueReglages.deposerTable(stockage, p.nomTable, p.octetsTable, p.nomSignature, p.signatureTable)
        return porte.proposer(FabriqueReglages.assembler(p.doc, signature))
    }
}

package aiv.chaine

import java.util.Base64

/**
 * La partie PURE de la fermeture d'un bloc (BD07, seconde moitié) : à partir de lignes `contenu/1` déjà écrites,
 * fabrique l'en-tête, le bloc et l'entrée publique. Aucun accès au disque, à l'horloge ni à la puce : tout est passé en paramètre,
 * pour que GitHub l'éprouve sans téléphone. Même code dans AIV (un seul exemplaire).
 */
/** Lit seq, boot_id, elapsed_ms et utc_ms d'une ligne `contenu/1` ; rend null si la forme n'est pas la bonne. Fournie par l'appelant (AIV : son Json.kt ; épreuves : org.json). */
typealias Analyseur = (String) -> Fermeur.Info?

object Fermeur {
    const val EVENEMENTS_MAX = 496          // annexe : un bloc ferme à 496 événements,
    const val DELAI_MAX_S = 900             // après 900 s,
    const val LIGNE_MAX_OCTETS = 8192       // plafond d'un événement (annexe 3.3)

    class Info(val seq: Long, val bootHex: String, val elapsedMs: Long, val utcMs: Long?)

    /** Coupe une suite de lignes en groupes d'un seul démarrage, sans trou de `seq`, d'au plus 496 événements. Les lignes illisibles sont comptées à part. */
    class Decoupe(val groupes: List<List<Pair<String, Info>>>, val refusees: Int)
    fun decouper(lignes: List<String>, analyser: Analyseur): Decoupe {
        val groupes = ArrayList<MutableList<Pair<String, Info>>>(); var refusees = 0
        for (l in lignes) {
            val i = analyser(l)
            if (i == null || l.toByteArray().size > LIGNE_MAX_OCTETS) { refusees++; continue }
            val g = groupes.lastOrNull()
            val dernier = g?.last()?.second
            if (g == null || g.size >= EVENEMENTS_MAX || dernier!!.bootHex != i.bootHex || i.seq != dernier.seq + 1) groupes.add(mutableListOf())
            groupes.last().add(l to i)
        }
        return Decoupe(groupes, refusees)
    }

    /** En-tête canonique (annexe 3.2) : clés triées, sans espace. */
    fun entete(g: List<Pair<String, Info>>, tel: String, seqBloc: Long, prec: String): ByteArray {
        val p = g.first().second; val d = g.last().second
        val utc = (g.firstNotNullOfOrNull { it.second.utcMs } ?: 0L) / 1000
        return ("{\"boot_id\":\"${p.bootHex}\",\"dern_seq\":${d.seq},\"mono_debut\":${p.elapsedMs},\"mono_fin\":${d.elapsedMs}," +
            "\"nb\":${g.size},\"prec\":\"$prec\",\"prem_seq\":${p.seq},\"seq_bloc\":$seqBloc,\"tel\":\"$tel\",\"utc_indicatif\":$utc,\"v\":1}").toByteArray()
    }

    fun donneesAssociees(tel: String, seqBloc: Long): ByteArray = "{\"seq_bloc\":$seqBloc,\"tel\":\"$tel\",\"v\":1}".toByteArray()

    /** Le pseudonyme public du téléphone : 16 octets hexa tirés de la clé publique de signature (CHOIX D'ESSAI, à fixer par l'annexe). */
    fun tel(pubSignature: ByteArray): String = Bloc.hex(Bloc.sha256(pubSignature).copyOf(16))

    /** Entrée publique `bloc` (annexe 5.2, liste fermée), signée par `signer` sur PREFIXE ‖ JSON. */
    fun entree(bloc: ByteArray, nb: Int, prec: String, racEv: ByteArray, seqBloc: Long, tel: String, utcS: Long, signer: (ByteArray) -> ByteArray): ByteArray {
        val json = ("{\"h\":\"${Bloc.hex(Bloc.sha256(bloc))}\",\"nb\":$nb,\"prec_h\":\"$prec\",\"rac_ev\":\"${Bloc.hex(racEv)}\"," +
            "\"seq_bloc\":$seqBloc,\"sorte\":\"bloc\",\"taille\":${bloc.size},\"tel\":\"$tel\",\"utc\":$utcS,\"v\":1}").toByteArray()
        val m = Bloc.PREFIXE + json
        return m + "\n".toByteArray() + Base64.getEncoder().encode(signer(m))
    }

    class Ferme(val bloc: ByteArray, val entree: ByteArray, val h: String, val nb: Int, val premSeq: Long, val dernSeq: Long)

    /** Ferme UN groupe (déjà découpé). `faireEnvPuce` = enveloppe (a) ; `signer` = signature du téléphone. */
    fun fermer(g: List<Pair<String, Info>>, tel: String, seqBloc: Long, prec: String, utcS: Long,
               faireEnvPuce: (ByteArray, ByteArray) -> ByteArray, pubReprise: ByteArray, pubSecours: ByteArray,
               alea: (Int) -> ByteArray, signer: (ByteArray) -> ByteArray): Ferme {
        val evs = g.map { it.first.toByteArray() }
        val bloc = Bloc.fermerAvec(entete(g, tel, seqBloc, prec), donneesAssociees(tel, seqBloc), evs, emptyList(), faireEnvPuce,
            pubReprise, pubSecours, alea, alea(32), alea(32))
        val e = entree(bloc, g.size, prec, Bloc.racEv(evs, emptyList()), seqBloc, tel, utcS, signer)
        return Ferme(bloc, e, Bloc.hex(Bloc.sha256(bloc)), g.size, g.first().second.seq, g.last().second.seq)
    }
}

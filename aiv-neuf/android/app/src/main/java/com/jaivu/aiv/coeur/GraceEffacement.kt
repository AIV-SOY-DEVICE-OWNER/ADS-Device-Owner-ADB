// GraceEffacement.kt — période de grâce entre la confirmation d'OSS et l'effacement final.
//
// Demande d'Erick (21 nov.) : un événement n'est effacé du téléphone qu'après la confirmation
// d'OSS, et après une courte période de grâce, pour vérifier la fiabilité du relais au début.
//
// Règles :
//   1. un événement confirmé sort de la file d'envoi (il ne repart pas) mais reste sur disque ;
//   2. il n'est effacé qu'une fois la grâce écoulée, mesurée sur l'horloge MONOTONE
//      (elapsedRealtime + boot_id), jamais sur l'heure murale ;
//   3. un redémarrage remet le compte à zéro pour ce qui était en grâce : on garde PLUS
//      longtemps, jamais moins (deux démarrages ne se comparent pas) ;
//   4. persistance en texte simple, une ligne par événement ; une ligne hors forme est ignorée.
package com.jaivu.aiv.coeur

/** Un événement confirmé par OSS, en attente d'effacement final. */
data class Confirme(val eventId: String, val bootId: String, val confirmeMs: Long)

class GraceEffacement(private val graceMs: Long, private val maximum: Int = 50_000) {
    init { require(graceMs > 0L) { "grâce positive requise" } }

    private val entrees = LinkedHashMap<String, Confirme>()

    fun taille(): Int = entrees.size

    fun contient(eventId: String): Boolean = entrees.containsKey(eventId)

    fun identifiants(): Set<String> = entrees.keys.toSet()

    /** Marque un événement confirmé à cet instant. Une seconde confirmation ne repousse rien. */
    fun confirmer(eventId: String, maintenant: InstantMonotone) {
        if (entrees.containsKey(eventId)) return
        entrees[eventId] = Confirme(eventId, maintenant.bootId, maintenant.elapsedMs)
        // 26 nov. (lot 4) : plus AUCUN retrait silencieux ici. Avant, au-delà de [maximum], les plus
        // anciens sortaient de la liste, et leurs lignes étaient ensuite effacées comme « inconnues ».
        // Le surplus est maintenant rendu par [expires] : il est rangé dans la réserve, pas perdu.
    }

    /**
     * Identifiants à ranger MAINTENANT, sans rien retirer : ceux dont la grâce est écoulée, puis
     * les plus anciens au-delà de [maximum]. L'appelant les retire par [oublier] seulement APRÈS
     * les avoir recopiés dans la réserve. Les entrées d'un autre démarrage repartent de zéro.
     */
    fun expires(maintenant: InstantMonotone): List<String> {
        val expires = LinkedHashSet<String>()
        val rebases = ArrayList<Confirme>()
        for ((id, c) in entrees) {
            if (c.bootId != maintenant.bootId) { rebases += Confirme(id, maintenant.bootId, maintenant.elapsedMs); continue }
            if (maintenant.elapsedMs - c.confirmeMs >= graceMs) expires += id
        }
        for (r in rebases) entrees[r.eventId] = r
        var surplus = entrees.size - maximum
        for (id in entrees.keys) {
            if (surplus <= 0) break
            expires += id
            surplus -= 1
        }
        return expires.toList()
    }

    /** Retire de la liste des identifiants déjà rangés dans la réserve. */
    fun oublier(ids: Collection<String>) { for (id in ids) entrees.remove(id) }

    /**
     * Retire et rend les identifiants dont la grâce est écoulée. Les entrées d'un autre
     * démarrage repartent de zéro à cet instant (règle 3).
     */
    fun retirerExpires(maintenant: InstantMonotone): List<String> {
        val expires = ArrayList<String>()
        val iter = entrees.entries.iterator()
        val rebases = ArrayList<Confirme>()
        while (iter.hasNext()) {
            val (id, c) = iter.next()
            if (c.bootId != maintenant.bootId) {
                rebases += Confirme(id, maintenant.bootId, maintenant.elapsedMs)
                continue
            }
            if (maintenant.elapsedMs - c.confirmeMs >= graceMs) {
                expires += id
                iter.remove()
            }
        }
        for (r in rebases) entrees[r.eventId] = r
        return expires
    }

    fun versTexte(): String = buildString {
        for (c in entrees.values) append(c.eventId).append('\t').append(c.bootId).append('\t').append(c.confirmeMs).append('\n')
    }

    fun chargerTexte(texte: String?) {
        entrees.clear()
        if (texte == null) return
        for (ligne in texte.lineSequence()) {
            val p = ligne.split('\t')
            if (p.size != 3) continue
            val t = p[2].toLongOrNull() ?: continue
            if (!FORME_ID.matches(p[0]) || !FORME_BOOT.matches(p[1]) || t < 0L) continue
            entrees[p[0]] = Confirme(p[0], p[1], t)
        }
    }

    private companion object {
        val FORME_ID = Regex("^[A-Za-z0-9_\\-]{8,128}$")
        val FORME_BOOT = Regex("^[A-Za-z0-9_\\-]{1,128}$")
    }
}

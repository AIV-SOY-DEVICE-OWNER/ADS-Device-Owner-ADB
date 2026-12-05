package com.jaivu.ads.guardian

import android.content.Context
import com.jaivu.ads.core.BootClock
import com.jaivu.design.commun.LienFamille
import java.util.concurrent.Executors

/**
 * FT49 + FT51 (3 déc. 2026) : ADS S'ATTACHE aux apps du trio (LienFamille, module jaivu-design) au lieu
 * d'attendre leur accusé de vie périodique (FT50 : AIV ne l'envoie plus). Zéro message tant que tout va bien ;
 * Android prévient ADS à la mort (linkToDeath) et, le lien restant posé (BIND_AUTO_CREATE), relance l'app.
 *
 * Règles (relecture du 3 déc.) :
 *  - Un lien qui n'est pas vivant depuis plus de [delaiMs] (jamais connecté, ou mort et pas revenu : lien
 *    déclaré mort pour de bon par Android, app qui plante au démarrage) est rendu ; il est refait au tour
 *    suivant du gardien. Le recul est donc le tour du gardien, jamais une boucle serrée.
 *  - Pendant ce délai seulement, ADS ne relance pas lui-même ([attache]) : Android s'en charge.
 *  - Lien impossible (app absente, ancienne version sans LienFamille) : l'ancien constat par accusé reste,
 *    et un événement « lien_impossible » est écrit une fois.
 *  - Tout est sous un seul verrou ; les écritures (événements) partent sur un fil à part, jamais le principal.
 */
object LiensTrio {
    private class Etat(val lien: LienFamille.Lien, @Volatile var vivant: Boolean, @Volatile var depuisMs: Long)

    private val etats = HashMap<String, Etat>()
    private val impossibles = HashSet<String>()
    private val ecritures = Executors.newSingleThreadExecutor { r -> Thread(r, "ads-liens-trio") }

    @Synchronized fun vivant(pkg: String): Boolean = etats[pkg]?.vivant == true

    /** Vrai si un lien est posé et vivant, ou en attente de la relance par Android depuis moins de [delaiMs]. */
    @Synchronized fun attache(pkg: String, delaiMs: Long): Boolean {
        val e = etats[pkg] ?: return false
        return e.vivant || BootClock.elapsedMs() - e.depuisMs <= delaiMs
    }

    /** Appelé à chaque tour du gardien : rend les liens restés morts trop longtemps, attache ceux qui manquent. */
    @Synchronized fun assurer(context: Context, paquets: Collection<String>, keeper: TrioKeeper, delaiMs: Long) {
        val c = context.applicationContext
        val now = BootClock.elapsedMs()
        for (p in paquets) {
            val e = etats[p]
            if (e != null && !e.vivant && now - e.depuisMs > delaiMs) { etats.remove(p); e.lien.fermer() }
            if (!etats.containsKey(p)) attacher(c, p, keeper)
        }
    }

    private fun attacher(c: Context, pkg: String, keeper: TrioKeeper) {
        // Porteur lu SOUS le verrou dans [changer] : un rappel arrivé pendant l'attachement (app déjà en marche)
        // attend le verrou, puis voit l'état posé ici ; il n'est jamais perdu.
        val porteur = arrayOfNulls<Etat>(1)
        val lien = LienFamille.attacher(c, pkg, object : LienFamille.Ecoute {
            override fun retour(paquet: String) = changer(paquet, porteur, true, keeper)
            override fun mort(paquet: String) = changer(paquet, porteur, false, keeper)
        }, true)
        if (lien == null) {
            if (impossibles.add(pkg)) ecritures.execute { try { keeper.noterLienImpossible(pkg) } catch (_: Exception) { } }
            return
        }
        impossibles.remove(pkg)
        porteur[0] = Etat(lien, false, BootClock.elapsedMs()).also { etats[pkg] = it }
    }

    private fun changer(pkg: String, porteur: Array<Etat?>, vivant: Boolean, keeper: TrioKeeper) {
        synchronized(this) {
            val etat = porteur[0]
            // Un ancien lien (déjà rendu) qui parle encore : ignoré.
            if (etat == null || etats[pkg] !== etat || etat.vivant == vivant) return
            etat.vivant = vivant
            etat.depuisMs = BootClock.elapsedMs()
        }
        ecritures.execute { try { keeper.noterLien(pkg, vivant) } catch (_: Exception) { } }
    }
}

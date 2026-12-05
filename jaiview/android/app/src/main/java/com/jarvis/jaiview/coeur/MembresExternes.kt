package com.jarvis.jaiview.coeur

import android.content.Context
import com.jarvis.jaiview.porte.MembresAjoutes
import java.io.File

/**
 * Ajout et suppression des membres externes depuis Jarvis (3 déc. 2026, go d'Erick). Le cœur pur est
 * porte-jarvis …/MembresAjoutes.kt ; ici : le fichier de l'app et la table signée.
 *
 * Fichier : files/membres-externes.json (écrit d'un coup : .tmp puis renommé). Absent ou illisible = aucun
 * ajout ni retrait : la liste d'origine (assets) s'applique, jamais de plantage.
 *
 * À l'écran (claude-ai) : [ajouter] et [retirer] ne sont appelés qu'APRÈS le pouce d'Erick (même invite que la table).
 * Ensuite, pour que le changement compte : Erick coche / décoche le membre « externe » dans la table D'ABORD, puis
 * signe une nouvelle série (la clé entre dans clesExternes ou en sort). Le retrait révoque aussi ses connecteurs.
 */
object MembresExternes {
    private const val FICHIER = "membres-externes.json"

    private fun fichier(c: Context) = File(c.applicationContext.filesDir, FICHIER)

    @Synchronized fun etat(c: Context): MembresAjoutes.Etat = try {
        val f = fichier(c)
        if (!f.exists()) MembresAjoutes.VIDE else MembresAjoutes.lire(f.readBytes())
    } catch (_: Exception) { MembresAjoutes.VIDE }

    @Synchronized private fun poser(c: Context, e: MembresAjoutes.Etat) {
        val f = fichier(c)
        val tmp = File(f.parentFile, "$FICHIER.tmp")
        tmp.outputStream().use { it.write(MembresAjoutes.ecrire(e)); it.fd.sync() }
        if (!tmp.renameTo(f)) throw MembresAjoutes.Erreur("ecriture")
    }

    /** Les membres d'origine (assets porte-locale.json, cles_externes), sans les ajouts ni les retraits. */
    fun origine(c: Context): Map<String, String> = PorteJarvis.confOrigine(c)?.clesExternes ?: emptyMap()

    /**
     * Ajoute un membre (après le pouce). La clé du Keystore est créée à la prochaine série signée (PorteJarvis).
     * Rend null si fait, sinon le motif du refus (nom, nom_reserve, nom_affiche, deja_present, trop, ecriture, porte_absente).
     * ORDRE pour Erick : cocher le membre « externe » dans la table D'ABORD, puis signer la série (la porte refuse une
     * série dont clesExternes nomme un membre qui n'est pas externe dans la table).
     */
    @Synchronized fun ajouter(c: Context, nom: String, nomAffiche: String, source: Boolean, suivi: Boolean): String? = try {
        if (PorteJarvis.confOrigine(c) == null) throw MembresAjoutes.Erreur("porte_absente")
        // Jamais le nom d'Erick, d'un poste ou de la porte : seul un nom absent de la table, ou « externe », est permis.
        if (typeDansTable(c, nom).let { it != null && it != "externe" }) throw MembresAjoutes.Erreur("nom_reserve")
        poser(c, MembresAjoutes.ajouter(etat(c), nom, nomAffiche, source, suivi, origine(c).keys))
        null
    } catch (e: MembresAjoutes.Erreur) { e.motif } catch (e: Exception) { e.javaClass.simpleName }

    /**
     * Retire un membre (après le pouce) : il sort des listes et son choix de source est oublié. Sa clé du Keystore est
     * GARDÉE (actions réversibles : rajouté, il retrouve la même clé ; relecture du 3 déc.).
     * ORDRE pour Erick : décocher le membre dans la table D'ABORD (sinon son ancienne clé de la table revaudrait dès
     * que la série ne la remplace plus), puis signer la série. Rend null si fait, sinon le motif (inconnu, deja_retire…).
     */
    @Synchronized fun retirer(c: Context, nom: String): String? = try {
        val conf = PorteJarvis.confOrigine(c) ?: throw MembresAjoutes.Erreur("porte_absente")
        poser(c, MembresAjoutes.retirer(etat(c), nom, conf.clesExternes))
        try { SourceExterne.oublierChoix(c, nom) } catch (_: Exception) { }
        null
    } catch (e: MembresAjoutes.Erreur) { e.motif } catch (e: Exception) { e.javaClass.simpleName }

    /** Type du nom dans la table signée du téléphone (« externe », « humain », « poste »…), null s'il n'y est pas. */
    fun typeDansTable(c: Context, nom: String): String? = try {
        val t = org.json.JSONObject(String(CleProprietaire.derniereTable(c)!!.second, Charsets.UTF_8)).getJSONObject("identites")
        t.optJSONObject(nom)?.optString("type")?.ifEmpty { null }
    } catch (_: Exception) { null }

    /** Les noms de type « externe » dans la table signée du téléphone. */
    fun externesDeLaTable(c: Context): List<String> = try {
        val t = org.json.JSONObject(String(CleProprietaire.derniereTable(c)!!.second, Charsets.UTF_8)).getJSONObject("identites")
        t.keys().asSequence().filter { t.optJSONObject(it)?.optString("type") == "externe" }.toList()
    } catch (_: Exception) { emptyList() }

    /** Pour l'écran : les membres en vigueur, avec leur provenance (origine / ajouté). */
    fun liste(c: Context): List<Pair<String, Boolean>> {
        val e = etat(c)
        val o = origine(c)
        return MembresAjoutes.cles(e, o, PorteJarvis.confOrigine(c)?.aliasCle ?: "").keys.sorted().map { it to (it !in o) }
    }

    // ── 3 déc. 2026 (claude-ai) : PARTOUT en un geste, après UNE empreinte d'Erick (clé utilisable 30 s) ────────────
    // 1) le fichier des ajouts/retraits ; 2) la table suivante (TableMembres), signée par la clé d'Erick et posée à côté
    // des autres (table-serie-N.json + .sig) ; 3) la série de la porte, préparée et signée (elle emporte la table, les
    // clés des membres et les modèles permis des postes). Le membre est alors invitable dans les projets et choisissable
    // comme modèle d'un poste. À appeler HORS du fil principal, dans les 30 s de l'empreinte.

    /** Ce qui a été fait : [serieTable] = nouvelle table signée (null = inchangée) ; [seriePorte] = série acceptée. */
    class Bilan(val ok: Boolean, val motif: String, val serieTable: Int? = null, val seriePorte: Long? = null)

    fun ajouterPartout(c: Context, nom: String, nomAffiche: String): Bilan = try {
        val m = ajouter(c, nom, nomAffiche, true, true)
        if (m != null && m != "deja_present") Bilan(false, m)
        else {
            val conf = PorteJarvis.conf(c) ?: throw MembresAjoutes.Erreur("porte_absente")
            if (nom !in conf.clesExternes) throw MembresAjoutes.Erreur("cle_absente")
            val cle = PorteJarvis.clesExternes(conf.copy(clesExternes = conf.clesExternes.filterKeys { it == nom }))[nom]
                ?: throw MembresAjoutes.Erreur("cle_absente")
            val (_, octets) = CleProprietaire.derniereTable(c) ?: throw MembresAjoutes.Erreur("aucune_table_signee")
            signerTableEtSerie(c, com.jarvis.jaiview.porte.TableMembres.avecExterne(octets, nom, cle))
        }
    } catch (e: MembresAjoutes.Erreur) { Bilan(false, e.motif) }
    catch (e: com.jarvis.jaiview.porte.TableMembres.Erreur) { Bilan(false, e.motif) }
    catch (e: Exception) { Bilan(false, e.javaClass.simpleName + " " + (e.message ?: "").take(120)) }

    /** Retrait : la table D'ABORD (sinon son ancienne clé revaudrait), puis la liste locale, puis la série. */
    fun retirerPartout(c: Context, nom: String): Bilan = try {
        val (_, octets) = CleProprietaire.derniereTable(c) ?: throw MembresAjoutes.Erreur("aucune_table_signee")
        val nouvelle = com.jarvis.jaiview.porte.TableMembres.sansExterne(octets, nom)
        val serieTable = nouvelle?.let { signerTable(c, it) }
        val m = retirer(c, nom)
        if (m != null && m != "deja_retire" && m != "inconnu") Bilan(false, m, serieTable)
        else proposerSerie(c, serieTable)
    } catch (e: MembresAjoutes.Erreur) { Bilan(false, e.motif) }
    catch (e: com.jarvis.jaiview.porte.TableMembres.Erreur) { Bilan(false, e.motif) }
    catch (e: Exception) { Bilan(false, e.javaClass.simpleName + " " + (e.message ?: "").take(120)) }

    private fun signerTableEtSerie(c: Context, nouvelle: ByteArray?): Bilan =
        proposerSerie(c, nouvelle?.let { signerTable(c, it) })

    /** Signe la table (octets exacts) avec la clé d'Erick, la revérifie et la pose ; rend sa série. */
    private fun signerTable(c: Context, octets: ByteArray): Int {
        val r = ResumeTable.lire(octets) ?: throw MembresAjoutes.Erreur("table_illisible")
        val sig = CleProprietaire.signerTable(octets)
        if (!CleProprietaire.verifier(octets, sig)) throw MembresAjoutes.Erreur("verification_table")
        val d = CleProprietaire.dossierRemise(c)
        File(d, "table-serie-${r.serie}.json").writeBytes(octets)
        File(d, "table-serie-${r.serie}.json.sig").writeText(sig + "\n")
        return r.serie
    }

    /** Prépare la série (table, clés, modèles) et la propose si quelque chose change ou si la porte est fermée. */
    private fun proposerSerie(c: Context, serieTable: Int?): Bilan {
        val p = PorteJarvis.preparer(c)
        if (!p.cleConcorde) return Bilan(false, "cle_porte_differente", serieTable)
        val ouverte = PorteJarvis.porte()?.ouverte() == true
        if (ouverte && !p.aSigner) return Bilan(true, "", serieTable, PorteJarvis.porte()?.serie()?.toLong())
        val r = PorteJarvis.signerEtProposer(p)
        return if (r.accepte) Bilan(true, "", serieTable, r.serie)
        else Bilan(false, r.motif + if (r.detail.isNotEmpty()) " (${r.detail})" else "", serieTable)
    }
}

package com.jarvis.jaiview.porte.epreuves

import com.jaivu.porte.epreuves.*
import com.jarvis.jaiview.porte.*

/** Ajout et suppression des membres externes (MembresAjoutes, 3 déc. 2026). */
class EpreuvesMembres(private val ici: java.io.File) {
    private val porte = "jarvis_porte_locale_ed25519"
    private val origine = linkedMapOf("claude-ai" to "jarvis_externe_claude_ai_ed25519", "claude-termux" to "jarvis_externe_claude_termux_ed25519")
    private fun refuse(motif: String, f: () -> Unit) = try { f(); false } catch (e: MembresAjoutes.Erreur) { e.motif == motif }

    fun tout() {
        Banc.groupe("Membres externes : ajout et suppression")
        Banc.cas("vide : la liste d'origine s'applique telle quelle") {
            verifie(MembresAjoutes.cles(MembresAjoutes.VIDE, origine, porte) == origine)
        }
        Banc.cas("ajout : nom, alias, sources, suivi ; aller-retour du fichier identique") {
            val e = MembresAjoutes.ajouter(MembresAjoutes.VIDE, "claude-backend", "Claude Backend", true, true, origine.keys)
            val k = MembresAjoutes.cles(e, origine, porte)
            verifie(k["claude-backend"] == "jarvis_externe_claude_backend_ed25519" && k.size == 3)
            val s = MembresAjoutes.sources(e, listOf(ConversationExterne.Source("claude-termux", "Jarvis-code", "Conversation · Jarvis-code")))
            verifie(s.map { it.membre } == listOf("claude-termux", "claude-backend") && s[1].titreConversation == "Conversation · Claude Backend")
            verifie(MembresAjoutes.notifier(e, listOf("claude-ai")) == listOf("claude-ai", "claude-backend"))
            val octets = MembresAjoutes.ecrire(e)
            verifie(MembresAjoutes.lire(octets) == e && MembresAjoutes.ecrire(MembresAjoutes.lire(octets)).contentEquals(octets))
        }
        Banc.cas("ajout refusé : nom invalide, déjà présent, nom affiché vide, trop") {
            verifie(refuse("nom") { MembresAjoutes.ajouter(MembresAjoutes.VIDE, "Claude Backend", "x", true, true, origine.keys) })
            verifie(refuse("deja_present") { MembresAjoutes.ajouter(MembresAjoutes.VIDE, "claude-ai", "x", true, true, origine.keys) })
            verifie(refuse("nom_affiche") { MembresAjoutes.ajouter(MembresAjoutes.VIDE, "claude-x", " ", true, true, origine.keys) })
            var e = MembresAjoutes.VIDE
            for (i in 1..MembresAjoutes.MAX) e = MembresAjoutes.ajouter(e, "membre-$i", "M$i", false, false, origine.keys)
            verifie(refuse("trop") { MembresAjoutes.ajouter(e, "membre-x", "X", false, false, origine.keys) })
        }
        Banc.cas("retrait : un ajout disparaît, un membre d'origine est noté retiré puis peut revenir") {
            val e1 = MembresAjoutes.ajouter(MembresAjoutes.VIDE, "claude-backend", "Claude Backend", true, true, origine.keys)
            verifie(MembresAjoutes.retirer(e1, "claude-backend", origine) == MembresAjoutes.VIDE)
            val e3 = MembresAjoutes.retirer(MembresAjoutes.VIDE, "claude-ai", origine)
            verifie("claude-ai" !in MembresAjoutes.cles(e3, origine, porte))
            verifie(MembresAjoutes.sources(e3, listOf(ConversationExterne.Source("claude-ai", "A", "Conversation · A"))).isEmpty())
            verifie(MembresAjoutes.notifier(e3, listOf("claude-ai", "claude-termux")) == listOf("claude-termux"))
            verifie(refuse("deja_retire") { MembresAjoutes.retirer(e3, "claude-ai", origine) })
            verifie(refuse("inconnu") { MembresAjoutes.retirer(MembresAjoutes.VIDE, "personne", origine) })
            val e4 = MembresAjoutes.ajouter(e3, "claude-ai", "Claude", true, true, origine.keys)
            verifie(e4 == MembresAjoutes.VIDE && MembresAjoutes.cles(e4, origine, porte) == origine)
        }
        Banc.cas("relecture : un nom ajouté PUIS mis dans l'origine, retiré, ne reste pas actif") {
            val e1 = MembresAjoutes.ajouter(MembresAjoutes.VIDE, "claude-backend", "B", true, true, origine.keys)
            val origine2 = LinkedHashMap(origine).apply { put("claude-backend", "jarvis_externe_claude_backend_ed25519") }
            val e2 = MembresAjoutes.retirer(e1, "claude-backend", origine2)
            verifie("claude-backend" !in MembresAjoutes.cles(e2, origine2, porte))
            verifie(MembresAjoutes.lire(MembresAjoutes.ecrire(e2)) == e2)
        }
        Banc.cas("relecture : un vieux « retiré » sorti de l'origine puis rajouté donne un fichier lisible") {
            val e1 = MembresAjoutes.retirer(MembresAjoutes.VIDE, "claude-ai", origine)
            val origine2 = linkedMapOf("claude-termux" to origine["claude-termux"]!!)
            val e2 = MembresAjoutes.ajouter(e1, "claude-ai", "Claude", true, true, origine2.keys)
            verifie(e2.retires.isEmpty() && MembresAjoutes.lire(MembresAjoutes.ecrire(e2)) == e2)
            verifie(MembresAjoutes.cles(e2, origine2, porte)["claude-ai"] == "jarvis_externe_claude_ai_ed25519")
        }
        Banc.cas("lecture stricte : champ en trop, schéma faux, doublon, nom à la fois ajouté et retiré") {
            verifie(refuse("champs") { MembresAjoutes.lire("""{"ajoutes":[],"retires":[],"schema":"jarvis-membres-externes/1","x":1}""".toByteArray()) })
            verifie(refuse("schema") { MembresAjoutes.lire("""{"ajoutes":[],"retires":[],"schema":"autre/1"}""".toByteArray()) })
            verifie(refuse("double") { MembresAjoutes.lire("""{"ajoutes":[],"retires":["a1","a1"],"schema":"jarvis-membres-externes/1"}""".toByteArray()) })
            verifie(refuse("double") { MembresAjoutes.lire("""{"ajoutes":[{"nom":"a1","nom_affiche":"A","source":true,"suivi":false}],"retires":["a1"],"schema":"jarvis-membres-externes/1"}""".toByteArray()) })
        }
        Banc.cas("modèles des postes : les membres externes s'ajoutent à modelesPermis, sans doublon, le reste intact") {
            val v = """{"_note":"x","modelesPermis":["ZHIPU/GLM-5.2","claude-termux"],"nomPorte":"p"}""".toByteArray()
            val r = String(MembresAjoutes.avecModelesExternes(v, listOf("claude-termux", "claude-ai", "Pas Valide")), Charsets.UTF_8)
            verifie(r.contains("\"modelesPermis\":[\"ZHIPU/GLM-5.2\",\"claude-termux\",\"claude-ai\"]") && r.contains("\"nomPorte\":\"p\""))
            verifie(MembresAjoutes.avecModelesExternes(v, listOf("claude-termux")).contentEquals(v))
        }
        Banc.cas("un alias déjà pris ou celui de la porte n'est jamais servi à un ajout") {
            val e = MembresAjoutes.Etat(listOf(MembresAjoutes.Ajout("claude-zz", porte, "Z", false, false)), emptyList())
            verifie("claude-zz" !in MembresAjoutes.cles(e, origine, porte))
        }

        Banc.groupe("Membres externes : table suivante (un geste, partout)")
        val table = java.io.File(ici, "donnees-epreuves/table-serie-3.json").readBytes()
        val cle = java.util.Base64.getEncoder().encodeToString(ByteArray(32) { (it * 7 + 3).toByte() })
        Banc.cas("ajout : « externe » avec sa clé, série + 1, le reste identique") {
            val t2 = TableMembres.avecExterne(table, "claude-backend", cle)!!
            verifie(TableMembres.type(t2, "claude-backend") == "externe")
            @Suppress("UNCHECKED_CAST") val a = com.jaivu.porte.Json.lire(com.jaivu.porte.Json.utf8(table), true, 32) as Map<String, Any?>
            @Suppress("UNCHECKED_CAST") val b = com.jaivu.porte.Json.lire(com.jaivu.porte.Json.utf8(t2), true, 32) as Map<String, Any?>
            verifie(b["serie"] == (a["serie"] as Long) + 1 && b["routes"] == a["routes"] && b["messages"] == a["messages"] && b["porte"] == a["porte"])
            verifie((b["identites"] as Map<*, *>).size == (a["identites"] as Map<*, *>).size + 1)
            verifie(TableMembres.avecExterne(t2, "claude-backend", cle) == null)
        }
        Banc.cas("ajout refusé : poste ou propriétaire, clé déjà prise, nom invalide") {
            fun r(m: String, f: () -> Unit) = try { f(); false } catch (e: TableMembres.Erreur) { e.motif == m }
            verifie(r("nom_reserve") { TableMembres.avecExterne(table, "codeur-back-end", cle) })
            verifie(r("nom_reserve") { TableMembres.avecExterne(table, "erick", cle) })
            verifie(r("cle_prise") { TableMembres.avecExterne(table, "claude-x", "BRiaAD9DJUvbh6BL2RhdBhB36lgV4tah/qgy6Org86g=") })
            verifie(r("nom") { TableMembres.avecExterne(table, "Claude X", cle) })
        }
        Banc.cas("retrait : seulement un externe ; absent = rien à signer") {
            val t2 = TableMembres.sansExterne(table, "claude-termux")!!
            verifie(TableMembres.type(t2, "claude-termux") == null && TableMembres.type(t2, "claude-ai") == "externe")
            verifie(TableMembres.sansExterne(table, "inconnu") == null)
            verifie(try { TableMembres.sansExterne(table, "jarvis"); false } catch (e: TableMembres.Erreur) { e.motif == "nom_reserve" })
        }
    }
}

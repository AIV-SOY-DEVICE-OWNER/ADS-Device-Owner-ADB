package com.jaivu.ads.client

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import com.jaivu.ads.etat.EtatsVersAiv
import com.jaivu.ads.permissions.TourneePermissions
import org.json.JSONArray
import org.json.JSONObject

/**
 * JV13 (choix d'Erick du 2 déc. : « lire d'abord ») : la porte de LECTURE d'ADS pour le connecteur du client dans Jaivu.
 * Ouverte seulement aux apps de la famille (permission FAMILLE, niveau signature). Aucune écriture, aucune action :
 * insert, update et delete refusent. Rend du JSON par call() :
 *   - « etat » : le relevé de la pastille, le même qu'ADS donne à AIV (EtatsVersAiv.releve) ;
 *   - « apps » : {"apps":[{paquet, nom, accordees}]} (permissions sensibles accordées) ;
 *   - « permissions » (arg = paquet) : {"permissions":[{cle, categorie, etat, sens}]}, sens = description d'Android.
 */
class LectureClient : ContentProvider() {
    companion object {
        const val CLE = "json"
        private val PAQUET = Regex("^[A-Za-z][A-Za-z0-9_]{0,60}(\\.[A-Za-z][A-Za-z0-9_]{0,60}){1,10}$")
    }

    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val c = context?.applicationContext ?: return null
        val texte = try {
            when (method) {
                "etat" -> EtatsVersAiv.releveFrais(c).takeIf { it.isNotEmpty() } ?: return null
                "apps" -> {
                    val inv = TourneePermissions.inventaire(c) ?: return null
                    val a = JSONArray()
                    for (x in inv.apps) a.put(JSONObject().put("paquet", x.paquet).put("nom", x.nom)
                        .put("accordees", x.permissions.count { it.etat == TourneePermissions.ACCORDEE }))
                    JSONObject().put("apps", a).toString()
                }
                "permissions" -> {
                    val p = arg?.takeIf { PAQUET.matches(it) } ?: return null
                    val inv = TourneePermissions.inventaire(c) ?: return null
                    val app = inv.apps.firstOrNull { it.paquet == p }
                    val a = JSONArray()
                    for (x in app?.permissions.orEmpty()) a.put(JSONObject().put("cle", x.cle).put("categorie", x.categorie)
                        .put("etat", x.etat).put("sens", sens(c.packageManager, x.cle)))
                    JSONObject().put("permissions", a).toString()
                }
                else -> return null
            }
        } catch (_: Exception) { return null }
        return Bundle().apply { putString(CLE, texte) }
    }

    private fun sens(pm: PackageManager, cle: String): String = try {
        pm.getPermissionInfo(cle, 0).loadDescription(pm)?.toString()?.take(300) ?: ""
    } catch (_: Exception) { "" }

    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
    override fun getType(u: Uri): String? = null
    override fun insert(u: Uri, v: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(u: Uri, s: String?, a: Array<String>?): Int = throw UnsupportedOperationException()
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?): Int = throw UnsupportedOperationException()
}

package com.jarvis.jaiview.coeur

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri

/**
 * 3 déc. 2026 (Erick : « quand j'ajoute une image, je peux en ajouter plus qu'une », et Jarvis doit les VOIR) :
 * la même préparation d'image pour tous les chats. L'image est réduite (1280 px, JPEG) jusqu'à tenir dans un fichier
 * de la porte, puis rendue en texte « data:image/jpeg;base64,… » : la porte la garde comme un fichier du projet, et
 * l'outil lire_projet du serveur MCP la rend à l'agent comme une vraie image.
 */
object ImagesChat {
    const val PREFIXE = "data:image/jpeg;base64,"
    /** Au plus tant d'images par envoi (le serveur MCP en rend 8 au plus par appel). */
    const val MAX_PAR_ENVOI = 6

    /** Lit l'image sans charger plus que nécessaire (≈ 2 × 1280 px), ou null si elle est illisible. */
    fun lire(c: Context, uri: Uri): Bitmap? = try {
        val bornes = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bornes) }
        var ech = 1
        while (maxOf(bornes.outWidth, bornes.outHeight) / (ech * 2) >= 2560) ech *= 2
        c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = ech }) }
    } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }

    /** Le texte de l'image, ou null si elle ne tient pas même réduite. Hors du fil principal. */
    fun versTexte(source: Bitmap): String? {
        val max = ProjetsPorte.PARTIE_MAX * ProjetsPorte.PARTIES_MAX - 64
        var cote = 1280; var qualite = 80
        while (cote >= 320) {
            val f = minOf(1f, cote.toFloat() / maxOf(source.width, source.height))
            val b = if (f < 1f) Bitmap.createScaledBitmap(source, (source.width * f).toInt().coerceAtLeast(1), (source.height * f).toInt().coerceAtLeast(1), true) else source
            val o = java.io.ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.JPEG, qualite, o)
            val t = PREFIXE + java.util.Base64.getEncoder().encodeToString(o.toByteArray())
            if (t.length <= max) return t
            if (qualite > 50) qualite -= 15 else { cote = cote * 3 / 4; qualite = 80 }
        }
        return null
    }
}

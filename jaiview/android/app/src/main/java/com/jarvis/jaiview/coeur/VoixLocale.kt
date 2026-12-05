package com.jarvis.jaiview.coeur

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * Dépannage voix (décision d'Erick, 21 nov.) : reconnaissance et synthèse d'Android, SUR LE
 * TÉLÉPHONE. La vraie voix de Jarvis passera par le cloud plus tard.
 *
 * Règle « rien de personnel ne sort du téléphone » : la dictée n'utilise QUE la reconnaissance
 * embarquée (createOnDeviceSpeechRecognizer, Android 12+). Si elle n'existe pas, on le dit et on
 * n'ouvre pas une reconnaissance qui pourrait envoyer la voix à un serveur.
 */
class DicteeLocale(private val context: Context) {

    /** Rappels, toujours sur le fil principal. */
    interface Rappels {
        /** Tout le texte de cette dictée : phrases finies + phrase en cours. */
        fun texte(total: String) = Unit
        /** Une phrase vient de finir (silence). */
        fun phrase(texte: String) = Unit
        /** Volume de la voix (dB, environ -2 à 10) : fait bouger l'onde sonore. */
        fun volume(db: Float) = Unit
        /** L'écoute s'arrête d'elle-même ; `message` dit pourquoi en clair (ressource texte). */
        fun arret(message: Int) = Unit
    }

    private val principal = android.os.Handler(android.os.Looper.getMainLooper())
    private val r = context.resources
    private var reco: SpeechRecognizer? = null
    private var rappels: Rappels? = null
    private var generation = 0
    private var actif = false
    private var enPause = false
    private var acquis = ""
    private var partiel = ""
    private var erreurs = 0
    private var silences = 0

    /** Vrai si la reconnaissance embarquée existe sur ce téléphone. */
    fun disponible(): Boolean =
        if (ChoixVoix.dictee(context) != null) SpeechRecognizer.isRecognitionAvailable(context)
        else Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    /** JV3 : le service choisi dans les Réglages, sinon la reconnaissance sur le téléphone (par défaut). */
    private fun creer(): SpeechRecognizer =
        ChoixVoix.dictee(context)?.let { SpeechRecognizer.createSpeechRecognizer(context, it) }
            ?: SpeechRecognizer.createOnDeviceSpeechRecognizer(context)

    /** Ce qui a été dicté jusqu'ici (phrases finies + phrase en cours). */
    val total: String get() = joindre(acquis, partiel)

    /** Démarre une dictée continue : les pauses ne coupent rien, seule [arreter] la termine. */
    fun demarrer(rappels: Rappels, base: String = ""): Boolean {
        if (!disponible()) return false
        arreter()
        this.rappels = rappels
        acquis = base.trim(); partiel = ""; erreurs = 0; silences = 0
        actif = true; enPause = false
        lancer()
        return true
    }

    /** Pause (Jarvis parle, par exemple) : le micro se ferme, le texte reste. */
    fun pause() {
        if (!actif) return
        enPause = true; generation++
        acquis = total; partiel = ""
        reco?.let { runCatching { it.cancel() } }
    }

    fun reprendre() {
        if (!actif || !enPause) return
        enPause = false; erreurs = 0; silences = 0
        lancer()
    }

    fun enEcoute(): Boolean = actif && !enPause

    /** Vide le texte acquis (après un envoi) sans arrêter l'écoute. */
    fun vider() { acquis = ""; partiel = "" }

    /** Termine : rend le texte dicté. */
    fun arreter(): String {
        val t = total
        actif = false; enPause = false; generation++
        principal.removeCallbacksAndMessages(null)
        reco?.let { runCatching { it.cancel(); it.destroy() } }
        reco = null; rappels = null
        return t
    }

    private fun lancer() {
        if (!actif || enPause) return
        val gen = ++generation
        val rec = reco ?: creer().also { reco = it }
        rec.setRecognitionListener(object : RecognitionListener {
            fun vivant() = gen == generation && actif && !enPause
            override fun onReadyForSpeech(p: Bundle?) = Unit
            override fun onBeginningOfSpeech() { if (vivant()) { erreurs = 0; silences = 0 } }
            override fun onRmsChanged(v: Float) { if (vivant()) rappels?.volume(v) }
            override fun onBufferReceived(b: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(t: Int, p: Bundle?) = Unit
            override fun onPartialResults(p: Bundle?) {
                if (!vivant()) return
                premier(p)?.let { partiel = it; rappels?.texte(total) }
            }
            override fun onSegmentResults(p: Bundle) { if (vivant()) finPhrase(premier(p)) }
            override fun onEndOfSegmentedSession() { if (vivant()) relancer(0) }
            override fun onResults(p: Bundle?) {
                if (!vivant()) return
                finPhrase(premier(p)); relancer(0)
            }
            override fun onError(code: Int) { if (vivant()) erreur(code) }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            val silence = r.getInteger(com.jarvis.jaiview.R.integer.voix_silence_phrase_ms).toLong()
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, silence)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, silence)
            // Android 13+ : une seule session découpée en phrases, sans fermer le micro à chaque pause
            // (chaque fermeture et réouverture faisait un bip).
            if (Build.VERSION.SDK_INT >= 33)
                putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS)
        }
        try { rec.startListening(intent) } catch (e: Exception) { journal("startListening " + e.javaClass.simpleName); erreur(SpeechRecognizer.ERROR_CLIENT) }
    }

    private fun finPhrase(t: String?) {
        val p = t?.trim().orEmpty().ifEmpty { partiel.trim() }
        partiel = ""
        if (p.isEmpty()) return
        acquis = joindre(acquis, p); erreurs = 0; silences = 0
        rappels?.texte(total); rappels?.phrase(p)
    }

    private fun relancer(apresMs: Long) {
        if (!actif || enPause) return
        generation++
        principal.postDelayed({ lancer() }, apresMs)
    }

    private fun erreur(code: Int) {
        journal("erreur $code (échecs de suite : $erreurs, silences : $silences)")
        if (partiel.isNotBlank()) finPhrase(null)
        val delai = r.getInteger(com.jarvis.jaiview.R.integer.voix_delai_ms).toLong()
        when (code) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                if (++silences >= r.getInteger(com.jarvis.jaiview.R.integer.voix_silences_max)) {
                    pause(); rappels?.arret(com.jarvis.jaiview.R.string.jv_voix_pause_silence)
                } else relancer(delai)
            }
            SpeechRecognizer.ERROR_AUDIO, SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                val m = raisonMicro()
                com.jarvis.jaiview.etat.EtatsJarvis.mesurer("voix", if (m == com.jarvis.jaiview.R.string.jv_voix_service_sans_micro) "service" else "indisponible")
                com.jarvis.jaiview.etat.EtatsJarvis.mesurerTout()
                stop(m)
            }
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> {
                com.jarvis.jaiview.etat.EtatsJarvis.mesurer("voix", "indisponible")
                stop(com.jarvis.jaiview.R.string.jv_voix_langue)
            }
            else -> {
                if (code == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || code == SpeechRecognizer.ERROR_SERVER_DISCONNECTED) {
                    reco?.let { runCatching { it.destroy() } }; reco = null
                }
                if (++erreurs >= r.getInteger(com.jarvis.jaiview.R.integer.voix_essais_max)) {
                    com.jarvis.jaiview.etat.EtatsJarvis.mesurer("voix", if (raisonMicro() == com.jarvis.jaiview.R.string.jv_voix_service_sans_micro) "service" else "indisponible")
                    stop(if (raisonMicro() == com.jarvis.jaiview.R.string.jv_voix_service_sans_micro) raisonMicro()
                         else com.jarvis.jaiview.R.string.jv_voix_echec)
                } else relancer(delai * erreurs)
            }
        }
    }

    /** Le service vocal d'Android a-t-il encore le micro ? (sans lui, il ne capte rien et bipe). */
    private fun raisonMicro(): Int {
        val paquet = r.getString(com.jarvis.jaiview.R.string.voix_service_paquet)
        val ok = try {
            context.packageManager.checkPermission(android.Manifest.permission.RECORD_AUDIO, paquet) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        } catch (_: Exception) { true }
        return if (ok) com.jarvis.jaiview.R.string.jv_voix_micro_occupe else com.jarvis.jaiview.R.string.jv_voix_service_sans_micro
    }

    private fun stop(message: Int) {
        val rp = rappels
        pause()
        journal("arrêt : " + r.getResourceEntryName(message))
        rp?.arret(message)
    }

    private fun journal(t: String) { android.util.Log.i("JV_VOIX", t) }

    private fun joindre(a: String, b: String) = listOf(a.trim(), b.trim()).filter { it.isNotEmpty() }.joinToString(" ")

    private fun premier(p: Bundle?): String? =
        p?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }
}

/**
 * Lecture à voix haute par la synthèse d'Android (voix installées sur le téléphone).
 * JV1 : la réponse est lue PHRASE PAR PHRASE (file d'attente) : [commencer], puis [ajouter] chaque phrase dès qu'elle est
 * prête, puis [terminer]. `fin` n'est appelé qu'une fois, quand la dernière phrase est dite ET qu'aucune autre ne viendra.
 */
class LectureLocale(context: Context) {
    private val contexte = context.applicationContext
    @Volatile private var prete = false
    private val tts = TextToSpeech(context.applicationContext) { etat -> prete = etat == TextToSpeech.SUCCESS }

    private val principal = android.os.Handler(android.os.Looper.getMainLooper())
    private val verrou = Any()
    private var serie = 0
    private var suivant = 0
    private var enFile = 0
    private var ouverte = false
    private var apres: Runnable? = null

    init {
        tts.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit
            override fun onDone(id: String?) = finie(id)
            @Deprecated("Deprecated in Java") override fun onError(id: String?) = finie(id)
        })
    }

    private fun finie(id: String?) {
        val r: Runnable?
        synchronized(verrou) {
            if (id == null || !id.startsWith("jarvis-$serie-")) return
            enFile = (enFile - 1).coerceAtLeast(0)
            r = if (enFile == 0 && !ouverte) apres.also { apres = null } else null
        }
        r?.let { principal.post(it) }
    }

    /** Lit un texte entier, phrase par phrase ; rend false si la synthèse n'est pas prête. */
    fun lire(texte: String, fin: Runnable? = null): Boolean {
        if (!commencer(fin)) return false
        for (p in Phrases.decouper(texte)) ajouter(p)
        terminer()
        return true
    }

    /** Ouvre une lecture (coupe celle en cours). Rend false si la synthèse n'est pas prête. */
    fun commencer(fin: Runnable? = null): Boolean {
        if (!prete) return false
        synchronized(verrou) { serie++; enFile = 0; ouverte = true; apres = fin }
        try { tts.stop() } catch (_: Exception) { }
        appliquerVoix()
        return true
    }

    /** Ajoute une phrase à la file ; elle sera dite après les précédentes. */
    fun ajouter(phrase: String) {
        if (!prete) return
        val t = Phrases.pourVoix(phrase)
        if (t.isEmpty()) return
        val id = synchronized(verrou) { if (!ouverte) return; enFile++; "jarvis-$serie-" + (suivant++) }
        try { tts.speak(t.take(TextToSpeech.getMaxSpeechInputLength() - 1), TextToSpeech.QUEUE_ADD, null, id) }
        catch (_: Exception) { finie(id) }
    }

    /** Plus aucune phrase ne viendra : `fin` sera appelé quand la file sera vide (tout de suite si elle l'est). */
    fun terminer() {
        val r: Runnable?
        synchronized(verrou) { ouverte = false; r = if (enFile == 0) apres.also { apres = null } else null }
        r?.let { principal.post(it) }
    }

    /** JV3 : la voix choisie dans les Réglages si elle est installée, sinon la langue d'Android. */
    private fun appliquerVoix() {
        tts.language = Locale.getDefault()
        val nom = ChoixVoix.voix(contexte)
        if (nom.isEmpty()) return
        try { tts.voices?.firstOrNull { it.name == nom }?.let { tts.voice = it } } catch (_: Exception) { }
    }

    fun parle(): Boolean = prete && (tts.isSpeaking || synchronized(verrou) { enFile > 0 })

    /** Lecture en cours d'ouverture ou de lecture (des phrases peuvent encore venir). */
    fun ouverte(): Boolean = synchronized(verrou) { ouverte }

    fun taire() {
        synchronized(verrou) { serie++; enFile = 0; ouverte = false; apres = null }
        if (prete) try { tts.stop() } catch (_: Exception) { }
    }

    fun fermer() { runCatching { tts.stop(); tts.shutdown() } }
}

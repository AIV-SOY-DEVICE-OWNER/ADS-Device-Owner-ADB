package com.jaivu.design.commun;

import java.io.BufferedReader;
import java.io.FileReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.regex.Pattern;

/**
 * Format commun du signal d'état vers ADS et définition UNIQUE du démarrage (26 nov. 2026,
 * ADS 1.7.0 ; synthèse PASTILLE §5 et groupe 9). Les 4 apps reprennent CE fichier (il arrive dans
 * le module jaivu-design par generer.py, comme RetourApp) : mêmes noms de champs, même boot_id.
 *
 * Diffusion explicite vers le paquet ADS, protégée par la permission FAMILLE (même signature).
 * Champs (rien d'autre, ADS refuse tout champ inconnu) :
 *   v (int = 1), app (paquet émetteur), code (table fermée d'ADS, ex. « aiv.envoi_bloque »),
 *   couleur (vert|jaune|orange|rouge), couleur_avant (idem, absent au premier envoi),
 *   boot_id (String, {@link #bootId}), elapsed_ms (long, SystemClock.elapsedRealtime),
 *   seq (long, compteur par app, +1 à chaque signal ; un trou = un signal perdu).
 * Envoyé au CHANGEMENT seulement (le démarrage de l'app en est un). Jamais de texte libre, de site,
 * d'adresse, de contenu ni de raison brute.
 *
 * Accusé d'ADS (réponse à un signal accepté ou à un accusé de vie) : action {@link #ACTION_ACCUSE},
 * vers le paquet émetteur, même permission ; champs v, boot_id, elapsed_ms (heure d'ADS), seq
 * (le seq reçu, 0 pour un accusé de vie).
 *
 * Aucune dépendance Android : testable sur la JVM.
 */
public final class SignalFamille {
    /** Action du signal d'état : une app → ADS. */
    public static final String ACTION_ETAT = "com.jaivu.ads.action.ETAT";
    /** Action de l'accusé : ADS → l'app qui a envoyé. */
    public static final String ACTION_ACCUSE = "com.jaivu.ads.action.ACCUSE";

    public static final int V = 1;
    public static final String CHAMP_V = "v";
    public static final String CHAMP_APP = "app";
    public static final String CHAMP_CODE = "code";
    public static final String CHAMP_COULEUR = "couleur";
    public static final String CHAMP_COULEUR_AVANT = "couleur_avant";
    public static final String CHAMP_BOOT_ID = "boot_id";
    public static final String CHAMP_ELAPSED_MS = "elapsed_ms";
    public static final String CHAMP_SEQ = "seq";

    /** Fichier du noyau Linux : un identifiant aléatoire tiré à chaque démarrage. */
    public static final String FICHIER_NOYAU = "/proc/sys/kernel/random/boot_id";
    private static final String DOMAINE = "jaivu-demarrage/1|";
    private static final Pattern UUID = Pattern.compile("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");

    private SignalFamille() { }

    /**
     * Le boot_id commun aux 4 apps. PUR : [noyau] = contenu de {@link #FICHIER_NOYAU} (ou null),
     * [compteDemarrages] = Settings.Global.BOOT_COUNT (ou -1).
     * « k » + 32 hexa de SHA-256(domaine + noyau) si le noyau est lisible ; sinon « c » + 32 hexa
     * de SHA-256(domaine + « compte| » + compte) ; sinon "" (inconnu, ADS refuse le signal).
     * Le noyau n'est jamais recopié tel quel : seule son empreinte sort.
     */
    public static String bootId(String noyau, int compteDemarrages) {
        String n = noyau == null ? "" : noyau.trim().toLowerCase(java.util.Locale.ROOT);
        if (UUID.matcher(n).matches()) return "k" + empreinte(DOMAINE + n);
        if (compteDemarrages >= 1) return "c" + empreinte(DOMAINE + "compte|" + compteDemarrages);
        return "";
    }

    /** Lit le noyau (une ligne) ; null si illisible. */
    public static String lireNoyau() {
        try (BufferedReader r = new BufferedReader(new FileReader(FICHIER_NOYAU))) {
            String l = r.readLine();
            return l != null && l.length() <= 64 ? l : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static String empreinte(String s) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder(32);
            for (int i = 0; i < 16; i++) b.append(String.format("%02x", h[i] & 0xff));
            return b.toString();
        } catch (Exception e) {
            return "";
        }
    }
}

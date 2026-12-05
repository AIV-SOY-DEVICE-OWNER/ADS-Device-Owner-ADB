package com.jaivu.design.commun;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ResolveInfo;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatDelegate;

import com.jaivu.design.R;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Apparence commune des apps de la marque (cadre design du 2026-11-23).
 *
 * Trois choix : Sombre, Clair, Suivre le téléphone. Une case « Appliquer partout » :
 *   cochée   : le mode commun s'applique à toutes les apps de la même signature ;
 *   décochée : chaque app garde son propre mode (celui qu'elle avait au moment de décocher).
 * Le réglage commun voyage par diffusion EXPLICITE vers chaque app de la famille, protégée par la
 * permission de signature de la série (FAMILLE) dans les deux sens : aucune app étrangère ne
 * peut le lire ni le changer. Ordre : numéro de séquence (le plus grand gagne ; à égalité, le nom
 * de paquet), jamais l'heure. Au démarrage, l'app demande l'état aux autres (une app arrêtée
 * peut avoir manqué un changement).
 */
public final class Apparence {
    public static final String SOMBRE = "sombre", CLAIR = "clair", TELEPHONE = "telephone";
    /** Taille du texte commune (multiplie celle d'Android) : Petit 0,9 — Normal 1 — Grand 1,15. */
    public static final String PETIT = "petit", NORMAL = "normal", GRAND = "grand";
    static final String ACTION = "com.jaivu.design.APPARENCE";
    static final String X_TYPE = "type", X_PARTOUT = "partout", X_MODE = "mode", X_SEQ = "seq", X_AUTEUR = "auteur", X_DE = "de", X_TAILLE = "taille";
    static final String ETAT = "etat", QUESTION = "question";
    private static final String PREFS = "jv_apparence";
    private static final Pattern PAQUET = Pattern.compile("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$");

    static String permission = "";

    private Apparence() {}

    static boolean modeValide(String m) { return SOMBRE.equals(m) || CLAIR.equals(m) || TELEPHONE.equals(m); }
    static boolean tailleValide(String t) { return PETIT.equals(t) || NORMAL.equals(t) || GRAND.equals(t); }
    static boolean paquetValide(String p) { return p != null && p.length() <= 200 && PAQUET.matcher(p).matches(); }

    private static SharedPreferences p(Context c) { return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    /** À appeler dans Application.onCreate. `ancienMode` : le mode de l'ancien réglage de l'app (reprise une seule fois). */
    static void installer(Context c, String permissionFamille, String ancienMode, String ancienneTaille) {
        permission = permissionFamille == null ? "" : permissionFamille;
        SharedPreferences s = p(c);
        if (!s.contains("local")) s.edit().putString("local", modeValide(ancienMode) ? ancienMode : SOMBRE).apply();
        if (!s.contains("taille_local")) s.edit().putString("taille_local", tailleValide(ancienneTaille) ? ancienneTaille : NORMAL).apply();
        appliquer(c);
        diffuser(c, QUESTION, null);
    }

    public static String local(Context c) { String m = p(c).getString("local", SOMBRE); return modeValide(m) ? m : SOMBRE; }
    public static boolean partout(Context c) { return p(c).getBoolean("partout", false); }
    private static String commun(Context c) { String m = p(c).getString("commun", SOMBRE); return modeValide(m) ? m : SOMBRE; }

    private static String tailleLocale(Context c) { String t = p(c).getString("taille_local", NORMAL); return tailleValide(t) ? t : NORMAL; }
    private static String tailleCommune(Context c) { String t = p(c).getString("taille_commun", NORMAL); return tailleValide(t) ? t : NORMAL; }

    /** La taille du texte en vigueur dans CETTE app. */
    public static String taille(Context c) { return partout(c) ? tailleCommune(c) : tailleLocale(c); }

    public static float echelle(Context c) {
        String t = taille(c);
        return PETIT.equals(t) ? 0.9f : GRAND.equals(t) ? 1.15f : 1f;
    }

    /** La personne choisit une taille dans CETTE app (cochée « Appliquer partout » : toutes les apps suivent). */
    public static void choisirTaille(Context c, String t) {
        if (!tailleValide(t)) return;
        p(c).edit().putString("taille_local", t).commit();
        if (partout(c)) { nouvelEtat(c, true, commun(c), t); diffuser(c, ETAT, null); }
    }

    /** Contexte d'écran à la taille choisie (à passer dans attachBaseContext). */
    public static Context contexte(Context base) {
        float e = echelle(base);
        if (e == 1f) return base;
        android.content.res.Configuration cf = new android.content.res.Configuration(base.getResources().getConfiguration());
        cf.fontScale = cf.fontScale * e;
        return base.createConfigurationContext(cf);
    }

    /**
     * Contexte pour une vue hors écran d'app (bulle posée par un service) : mode sombre/clair ET
     * taille du texte communs, puisque AppCompat ne thème pas les services.
     */
    public static Context contexteBulle(Context base) {
        android.content.res.Configuration cf = new android.content.res.Configuration(base.getResources().getConfiguration());
        cf.fontScale = cf.fontScale * echelle(base);
        int nuit = sombre(base) ? android.content.res.Configuration.UI_MODE_NIGHT_YES : android.content.res.Configuration.UI_MODE_NIGHT_NO;
        cf.uiMode = (cf.uiMode & ~android.content.res.Configuration.UI_MODE_NIGHT_MASK) | nuit;
        return base.createConfigurationContext(cf);
    }

    /** Le mode en vigueur dans CETTE app. */
    public static String effectif(Context c) { return partout(c) ? commun(c) : local(c); }

    /** Vrai si l'app s'affiche en sombre en ce moment (pour les pages web de JaiView, par exemple). */
    public static boolean sombre(Context c) {
        String m = effectif(c);
        if (TELEPHONE.equals(m)) {
            int nuit = c.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
            return nuit == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        }
        return SOMBRE.equals(m);
    }

    public static void appliquer(Context c) {
        String m = effectif(c);
        AppCompatDelegate.setDefaultNightMode(SOMBRE.equals(m) ? AppCompatDelegate.MODE_NIGHT_YES
            : CLAIR.equals(m) ? AppCompatDelegate.MODE_NIGHT_NO : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
    }

    /** La personne choisit un mode dans CETTE app. */
    public static void choisir(Context c, String mode) {
        if (!modeValide(mode)) return;
        SharedPreferences s = p(c);
        s.edit().putString("local", mode).apply();
        if (partout(c)) { nouvelEtat(c, true, mode, tailleCommune(c)); diffuser(c, ETAT, null); }
        appliquer(c);
    }

    /** La personne coche ou décoche « Appliquer partout » dans CETTE app. */
    public static void changerPartout(Context c, boolean oui) {
        String actuel = effectif(c), t = taille(c);
        p(c).edit().putString("local", actuel).putString("taille_local", t).apply();   // en décochant, chaque app garde ce qu'elle montre
        nouvelEtat(c, oui, actuel, t);
        diffuser(c, ETAT, null);
        appliquer(c);
    }

    private static void nouvelEtat(Context c, boolean partout, String mode, String taille) {
        p(c).edit().putBoolean("partout", partout).putString("commun", mode).putString("taille_commun", taille)
            .putLong("seq", p(c).getLong("seq", 0) + 1).putString("auteur", c.getPackageName()).apply();
    }

    /** Diffuse l'état (ou une question) à chaque app de la famille, ou au seul paquet `vers`. */
    static void diffuser(Context c, String type, String vers) {
        if (permission.isEmpty()) return;
        SharedPreferences s = p(c);
        Intent base = new Intent(ACTION).putExtra(X_TYPE, type).putExtra(X_DE, c.getPackageName());
        if (ETAT.equals(type)) base.putExtra(X_PARTOUT, s.getBoolean("partout", false)).putExtra(X_MODE, commun(c)).putExtra(X_TAILLE, tailleCommune(c))
            .putExtra(X_SEQ, s.getLong("seq", 0)).putExtra(X_AUTEUR, s.getString("auteur", c.getPackageName()));
        List<ResolveInfo> l = c.getPackageManager().queryBroadcastReceivers(new Intent(ACTION), 0);
        for (ResolveInfo r : l) {
            String paquet = r.activityInfo.packageName;
            if (paquet.equals(c.getPackageName()) || (vers != null && !vers.equals(paquet))) continue;
            Intent i = new Intent(base).setClassName(paquet, r.activityInfo.name);
            try { c.sendBroadcast(i, permission); } catch (Exception ignore) {}
        }
    }

    /** Reçu d'une app de la famille (permission de signature vérifiée par Android). Validation stricte. */
    static void recevoir(Context c, Intent i) {
        String type = i.getStringExtra(X_TYPE), de = i.getStringExtra(X_DE);
        if (!paquetValide(de)) return;
        if (QUESTION.equals(type)) { diffuser(c, ETAT, de); return; }
        if (!ETAT.equals(type)) return;
        String mode = i.getStringExtra(X_MODE), auteur = i.getStringExtra(X_AUTEUR);
        long seq = i.getLongExtra(X_SEQ, -1);
        if (!modeValide(mode) || !paquetValide(auteur) || seq < 0 || seq > Long.MAX_VALUE / 2) return;
        boolean partout = i.getBooleanExtra(X_PARTOUT, false);
        String taille = i.getStringExtra(X_TAILLE);
        if (!tailleValide(taille)) taille = tailleCommune(c);   // app d'avant la taille commune : on garde la nôtre
        SharedPreferences s = p(c);
        long monSeq = s.getLong("seq", 0);
        String monAuteur = s.getString("auteur", "");
        if (seq < monSeq || (seq == monSeq && auteur.compareTo(monAuteur) <= 0)) return;
        SharedPreferences.Editor e = s.edit();
        if (!partout && s.getBoolean("partout", false)) e.putString("local", commun(c)).putString("taille_local", tailleCommune(c));   // on garde ce qu'on montrait
        e.putBoolean("partout", partout).putString("commun", mode).putString("taille_commun", taille).putLong("seq", seq).putString("auteur", auteur).commit();
        appliquer(c);
    }

    // ------------------------------------------------------------------ écran de réglage commun

    /** Branche le bloc `jv_apparence` (inclus dans l'écran Réglages de l'app). */
    public static void brancher(View bloc) {
        final Context c = bloc.getContext();
        final TextView[] seg = { bloc.findViewById(R.id.jv_app_sombre), bloc.findViewById(R.id.jv_app_clair), bloc.findViewById(R.id.jv_app_telephone) };
        final String[] modes = { SOMBRE, CLAIR, TELEPHONE };
        final Runnable marquer = () -> {
            String m = effectif(c);
            for (int k = 0; k < 3; k++) {
                boolean choisi = modes[k].equals(m);
                if (choisi) { seg[k].setBackgroundResource(R.drawable.jv_segment_choisi); seg[k].setTextColor(c.getColor(R.color.jv_fond)); }
                else { seg[k].setBackground(null); seg[k].setTextColor(c.getColor(R.color.jv_texte_secondaire)); }
                seg[k].setSelected(choisi);
            }
        };
        marquer.run();
        for (int k = 0; k < 3; k++) {
            final String mode = modes[k];
            // Redessiné tout de suite : si le rendu ne change pas (Clair ↔ Téléphone sur un téléphone clair),
            // l'écran n'est pas recréé et le choix doit quand même se voir.
            seg[k].setOnClickListener(v -> { if (!mode.equals(effectif(c))) { choisir(c, mode); marquer.run(); } });
        }
        CompoundButton partout = bloc.findViewById(R.id.jv_app_partout);
        partout.setChecked(partout(c));
        partout.setOnCheckedChangeListener((b, oui) -> { if (oui != partout(c)) { changerPartout(c, oui); marquer.run(); } });
    }
}

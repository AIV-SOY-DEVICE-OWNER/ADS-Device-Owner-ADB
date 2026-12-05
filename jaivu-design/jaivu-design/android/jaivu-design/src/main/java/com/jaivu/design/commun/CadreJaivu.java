package com.jaivu.design.commun;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.os.Bundle;
import android.os.LocaleList;
import android.text.Layout;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.EditText;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;

import com.jaivu.design.R;

/**
 * Le cadre design/multilingue commun aux apps de la marque (validé par Erick le 2026-11-23).
 * Une seule ligne dans Application.onCreate :
 *     CadreJaivu.installer(this, PERMISSION_FAMILLE, ancienModeApparence)
 *
 * 1. Apparence commune (voir Apparence).
 * 2. Langue : l'interface suit Android. Si AUCUNE langue préférée d'Android n'est le français ou
 *    l'anglais, une fenêtre bilingue laisse choisir l'un des deux (choix gardé pour cette app).
 * 3. Texte adaptatif : un texte qui ne tient pas dans sa place réduit sa police, pas à pas,
 *    jusqu'à 12 sp (mis à l'échelle de la police d'Android) ; s'il ne tient toujours pas, il est
 *    coupé « … » et un appui long montre le texte complet. Un avertissement de sécurité
 *    (étiquette `jv_securite`) ne se coupe jamais : il passe sur autant de lignes qu'il faut.
 */
public final class CadreJaivu {
    public static final String[] LANGUES = { "fr", "en" };
    public static final String SECURITE = "jv_securite";
    private static final float MIN_SP = 12f, PAS_SP = 1f;
    private static boolean fenetreMontree = false;
    private static final java.util.WeakHashMap<Activity, Float> echelles = new java.util.WeakHashMap<>();

    private CadreJaivu() {}

    public static void installer(Application app, String permissionFamille, String ancienMode) { installer(app, permissionFamille, ancienMode, null); }

    /** `ancienneTaille` : la taille du texte de l'ancien réglage de l'app (petit/normal/grand), reprise une seule fois. */
    public static void installer(Application app, String permissionFamille, String ancienMode, String ancienneTaille) {
        Apparence.installer(app, permissionFamille, ancienMode, ancienneTaille);
        RetourApp.installer(permissionFamille);
        reprendreLangue(app);
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(Activity a, Bundle b) { echelles.put(a, Apparence.echelle(a)); }
            @Override public void onActivityStarted(Activity a) { RetourApp.demarree(); }
            @Override public void onActivityResumed(Activity a) {
                // Taille du texte changée ailleurs (autre app, « Appliquer partout ») : l'écran se redessine.
                Float e = echelles.get(a);
                if (e != null && e != Apparence.echelle(a)) { echelles.put(a, Apparence.echelle(a)); a.recreate(); return; }
                surveillerTexte(a); verifierLangue(a);
            }
            @Override public void onActivityPaused(Activity a) {}
            @Override public void onActivityStopped(Activity a) { RetourApp.arretee(); }
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
            @Override public void onActivityDestroyed(Activity a) { echelles.remove(a); }
        });
    }

    // ------------------------------------------------------------------ langue

    private static SharedPreferences langue(Context c) { return c.getApplicationContext().getSharedPreferences("jv_langue", Context.MODE_PRIVATE); }

    /** Une langue est-elle prise en charge parmi les langues préférées d'Android ? */
    public static boolean androidParleNotreLangue() {
        LocaleList l = Resources.getSystem().getConfiguration().getLocales();
        for (int i = 0; i < l.size(); i++) for (String n : LANGUES) if (n.equals(l.get(i).getLanguage())) return true;
        return false;
    }

    private static void reprendreLangue(Context c) {
        String choix = langue(c).getString("choix", "");
        if (androidParleNotreLangue()) {
            if (!choix.isEmpty()) { langue(c).edit().remove("choix").apply(); AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList()); }
        } else if (choix.equals("fr") || choix.equals("en")) {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(choix));
        }
    }

    private static void verifierLangue(final Activity a) {
        if (fenetreMontree || androidParleNotreLangue() || !langue(a).getString("choix", "").isEmpty()) return;
        fenetreMontree = true;
        new AlertDialog.Builder(a)
            .setTitle(R.string.jv_langue_titre_bilingue)
            .setMessage(R.string.jv_langue_texte_bilingue)
            .setCancelable(false)
            .setPositiveButton("Français", (d, w) -> choisirLangue(a, "fr"))
            .setNegativeButton("English", (d, w) -> choisirLangue(a, "en"))
            .show();
    }

    private static void choisirLangue(Context c, String l) {
        langue(c).edit().putString("choix", l).apply();
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(l));
    }

    // ------------------------------------------------------------------ texte adaptatif

    private static void surveillerTexte(final Activity a) {
        final View racine = a.getWindow().getDecorView();
        if (racine.getTag(R.id.jv_cadre_surveille) != null) return;
        racine.setTag(R.id.jv_cadre_surveille, Boolean.TRUE);
        racine.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override public void onGlobalLayout() { ajuster(racine); }
        });
    }

    /** Ajuste tous les textes sous `v`. Utilisable aussi sur une vue ajoutée à la main. */
    public static void ajuster(View v) {
        if (v.getVisibility() != View.VISIBLE) return;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) ajuster(g.getChildAt(i));
        } else if (v instanceof TextView) {
            ajusterTexte((TextView) v);
        }
    }

    private static void ajusterTexte(TextView t) {
        if (SECURITE.equals(t.getTag())) {
            if (t.getMaxLines() != Integer.MAX_VALUE) { t.setMaxLines(Integer.MAX_VALUE); t.setEllipsize(null); }
            return;
        }
        if (t instanceof EditText && t.isFocused()) return;          // on ne touche pas un champ pendant la saisie
        Layout l = t.getLayout();
        int place = t.getWidth() - t.getTotalPaddingLeft() - t.getTotalPaddingRight();
        if (l == null || place <= 0) return;
        CharSequence texte = t.getText();
        // Empreinte du texte et de la place (jamais le texte lui-même : un champ peut contenir un code).
        int empreinte = texte.toString().hashCode() * 31 + place;
        Object vu = t.getTag(R.id.jv_cadre_texte);
        if (vu instanceof Integer && (Integer) vu == empreinte) return;  // déjà ajusté pour ce texte et cette place
        t.setTag(R.id.jv_cadre_texte, empreinte);
        Object o = t.getTag(R.id.jv_cadre_taille);
        float origine = o instanceof Float ? (Float) o : t.getTextSize();
        if (!(o instanceof Float)) t.setTag(R.id.jv_cadre_taille, origine);
        float min = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, MIN_SP, t.getResources().getDisplayMetrics());
        float pas = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, PAS_SP, t.getResources().getDisplayMetrics());
        // Taille finale calculée en UNE passe (mesure hors écran), appliquée une seule fois.
        float taille = origine;
        while (taille - pas >= min - 0.5f && deborde(t, texte, taille, place)) taille -= pas;
        if (taille < min) taille = min;
        if (Math.abs(t.getTextSize() - taille) > 0.5f) t.setTextSize(TypedValue.COMPLEX_UNIT_PX, taille);
        boolean encore = deborde(t, texte, taille, place);
        if (encore && !(t instanceof EditText) && !t.isLongClickable() && texte.length() > 0) t.setTooltipText(texte);  // appui long = texte complet
        else if (!encore && !(t instanceof EditText)) t.setTooltipText(null);
    }

    /** Le texte déborde-t-il de sa place à cette taille ? (lignes permises, coupure « … », ligne qui défile) */
    private static boolean deborde(TextView t, CharSequence texte, float taille, int place) {
        android.text.TextPaint p = new android.text.TextPaint(t.getPaint());
        p.setTextSize(taille);
        int max = t.getMaxLines();
        boolean uneLigne = max == 1 || (t instanceof EditText && max <= 1);
        if (uneLigne || (t instanceof EditText)) return p.measureText(texte, 0, texte.length()) > place + 1;
        android.text.StaticLayout s = android.text.StaticLayout.Builder.obtain(texte, 0, texte.length(), p, place)
            .setIncludePad(t.getIncludeFontPadding()).setLineSpacing(t.getLineSpacingExtra(), t.getLineSpacingMultiplier()).build();
        if (max > 0 && max != Integer.MAX_VALUE && s.getLineCount() > max) return true;
        // un mot plus large que la place (coupé au milieu) : déborde aussi
        for (int i = 0; i < s.getLineCount(); i++) if (s.getLineWidth(i) > place + 1) return true;
        return false;
    }
}

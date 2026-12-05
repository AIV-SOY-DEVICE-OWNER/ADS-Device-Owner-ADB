package com.jaivu.design.commun;

import android.app.Dialog;
import android.content.Context;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import com.jaivu.design.R;

import java.util.ArrayList;
import java.util.List;

/**
 * Fenêtre JAIVU à PIED fixe, commune aux apps de la marque (bug du 25 nov. 2026 dans JARVIS :
 * boutons écrasés ou coupés quand le contenu dépasse l'écran ; Erick : « règle-le une fois pour toutes »).
 * Suit la maquette « Confirmation » : titre, phrase, puis le pied « Annuler » + bouton d'action.
 *
 * Une fenêtre = trois parties :
 *   1. le titre (premier enfant de la carte) ;
 *   2. le corps (tout ce qui est entre les deux) dans UN défilement qui prend la place restante ;
 *   3. le pied (dernière rangée de boutons), toujours visible en bas, jamais écrasé.
 * Une carte qui a déjà un enfant à poids (défilement de la porte, confirmation longue) garde sa forme ;
 * seul son pied est réglé. Dans le pied, les boutons ne sont pas alignés sur la ligne de base : un
 * bouton sur deux lignes n'est plus poussé hors de la carte.
 *
 * Emploi : new FenetreJaivu(context) à la place de new Dialog(context, R.style.jv_Fenetre).
 */
public class FenetreJaivu extends Dialog {

    public FenetreJaivu(Context context) {
        super(context, R.style.jv_Fenetre);
    }

    @Override
    public void setContentView(int layoutResID) {
        setContentView(LayoutInflater.from(getContext()).inflate(layoutResID, new FrameLayout(getContext()), false));
    }

    @Override
    public void setContentView(View view) {
        reorganiser(view);
        super.setContentView(view);
    }

    @Override
    public void setContentView(View view, ViewGroup.LayoutParams params) {
        reorganiser(view);
        super.setContentView(view, params);
    }

    @Override
    public void show() {
        Window w = getWindow();
        if (w != null) w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        super.show();
    }

    private void reorganiser(View racine) {
        LinearLayout carte = carteDe(racine);
        if (carte == null) return;
        int n = carte.getChildCount();
        if (n < 2) return;
        View pied = carte.getChildAt(n - 1);
        if (!estPied(pied)) return;
        LinearLayout p = (LinearLayout) pied;
        p.setBaselineAligned(false);
        p.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        if (n < 3) return;
        List<View> milieu = new ArrayList<>();
        for (int i = 1; i < n - 1; i++) {
            View v = carte.getChildAt(i);
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            if (lp instanceof LinearLayout.LayoutParams && ((LinearLayout.LayoutParams) lp).weight > 0f) return;
            milieu.add(v);
        }
        LinearLayout corps = new LinearLayout(getContext());
        corps.setOrientation(LinearLayout.VERTICAL);
        for (View v : milieu) {
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            carte.removeView(v);
            if (v instanceof ScrollView) v.setNestedScrollingEnabled(false);
            corps.addView(v, lp);
        }
        ScrollView defile = new ScrollView(getContext());
        defile.addView(corps);
        carte.addView(defile, 1, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    /** La carte = la racine si c'est une colonne, ou la seule colonne d'un cadre (gabarit 5.10). */
    private static LinearLayout carteDe(View racine) {
        if (racine instanceof LinearLayout && ((LinearLayout) racine).getOrientation() == LinearLayout.VERTICAL)
            return (LinearLayout) racine;
        if (racine instanceof FrameLayout && ((FrameLayout) racine).getChildCount() == 1) {
            View c = ((FrameLayout) racine).getChildAt(0);
            if (c instanceof LinearLayout && ((LinearLayout) c).getOrientation() == LinearLayout.VERTICAL)
                return (LinearLayout) c;
        }
        return null;
    }

    private static boolean estPied(View v) {
        if (!(v instanceof LinearLayout) || ((LinearLayout) v).getOrientation() != LinearLayout.HORIZONTAL) return false;
        LinearLayout l = (LinearLayout) v;
        for (int i = 0; i < l.getChildCount(); i++) if (l.getChildAt(i) instanceof Button) return true;
        return false;
    }
}

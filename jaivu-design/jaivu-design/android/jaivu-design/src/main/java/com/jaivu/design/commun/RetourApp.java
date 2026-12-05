package com.jaivu.design.commun;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.SystemClock;


import java.util.List;
import java.util.regex.Pattern;

/**
 * Retour arrière ENTRE les apps de la famille (23 nov. 2026, demande d'Erick) :
 * quand une app en ouvre une autre par son panneau, le bouton retour d'Android dans l'app ouverte
 * (à sa page de départ) ramène à l'app d'avant, à la page où l'on était.
 *
 * L'app qui ouvre envoie d'abord l'avis RETOUR à l'app ouverte (diffusion explicite, permission
 * FAMILLE = même signature). L'avis n'est gardé que s'il arrive juste avant que l'app ouverte
 * passe au premier plan, et il tombe dès qu'elle quitte le premier plan.
 */
public final class RetourApp {
    public static final String ACTION = "com.jaivu.design.RETOUR";
    static final String EXTRA_DE = "de";
    private static final Pattern PAQUET = Pattern.compile("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$");
    private static final long FRAIS_MS = 15_000L;

    private static String permission;
    private static String retour;          // paquet de l'app d'avant
    private static long recuA;             // elapsedRealtime à la réception
    private static boolean vuAuPremierPlan;
    private static int demarrees;

    private RetourApp() {}

    static void installer(String permissionFamille) { permission = permissionFamille; }

    /** Ouvre une app de la famille ; rend false si elle n'est pas installée. */
    public static boolean ouvrir(Activity a, String paquet) {
        PackageManager pm = a.getPackageManager();
        Intent lancement = pm.getLaunchIntentForPackage(paquet);
        if (lancement == null) return false;
        prevenir(a, paquet);
        lancement.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        a.startActivity(lancement);
        return true;
    }

    /** Prévient l'app `paquet` qu'on l'ouvre (à appeler juste avant un startActivity vers elle). */
    public static void prevenir(Activity a, String paquet) {
        PackageManager pm = a.getPackageManager();
        if (permission != null) {
            Intent avis = new Intent(ACTION).setPackage(paquet).putExtra(EXTRA_DE, a.getPackageName());
            List<ResolveInfo> r = pm.queryBroadcastReceivers(avis, 0);
            for (ResolveInfo ri : r) {
                Intent i = new Intent(avis).setClassName(ri.activityInfo.packageName, ri.activityInfo.name);
                a.sendBroadcast(i, permission);
            }
        }
    }

    /** Avis reçu (récepteur gardé par la permission FAMILLE). Validation stricte. */
    static synchronized void recevoir(Context c, Intent i) {
        String de;
        try { de = i.getStringExtra(EXTRA_DE); } catch (Exception e) { return; }
        if (de == null || de.length() > 100 || !PAQUET.matcher(de).matches() || de.equals(c.getPackageName())) return;
        if (c.getPackageManager().checkSignatures(c.getPackageName(), de) != PackageManager.SIGNATURE_MATCH) return;
        retour = de; recuA = SystemClock.elapsedRealtime(); vuAuPremierPlan = demarrees > 0;
    }

    static synchronized void demarree() {
        demarrees++;
        if (retour != null && !vuAuPremierPlan) {
            if (SystemClock.elapsedRealtime() - recuA <= FRAIS_MS) vuAuPremierPlan = true; else retour = null;
        }
    }

    static synchronized void arretee() {
        demarrees = Math.max(0, demarrees - 1);
        if (demarrees == 0 && vuAuPremierPlan) { retour = null; vuAuPremierPlan = false; }
    }

    /**
     * À appeler par l'écran de départ d'une app quand le retour d'Android l'aurait fermée :
     * si l'app a été ouverte depuis une autre app de la famille, on y retourne (sa tâche revient
     * telle quelle, à la page où l'on était) et on rend true. Sinon false : l'app fait comme avant.
     */
    public static boolean retourner(Activity a) {
        String vers;
        synchronized (RetourApp.class) { vers = vuAuPremierPlan ? retour : null; }
        if (vers == null || !a.isTaskRoot()) return false;
        Intent i = a.getPackageManager().getLaunchIntentForPackage(vers);
        if (i == null) return false;
        synchronized (RetourApp.class) { retour = null; vuAuPremierPlan = false; }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);   // ramène la tâche existante telle quelle
        try { a.startActivity(i); } catch (Exception e) { return false; }
        return true;
    }
}

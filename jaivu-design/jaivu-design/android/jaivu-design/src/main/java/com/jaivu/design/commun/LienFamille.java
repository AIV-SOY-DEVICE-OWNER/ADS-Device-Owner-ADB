package com.jaivu.design.commun;

import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.IBinder;
import android.os.RemoteException;

/**
 * FT51 (manifeste Fine-tuning v1.6, 3 déc. 2026) : le point d'attache de la famille.
 *
 * Au lieu de demander « es-tu en vie ? » toutes les N secondes, une app de la famille s'ATTACHE à une
 * autre ({@link #attacher}) et Android la prévient tout seul quand l'autre meurt (linkToDeath) : zéro
 * message tant que tout va bien, un seul quand ça casse.
 *
 * Côté app attachée : ce service, déclaré par le module jaivu-design dans CHAQUE app qui l'utilise
 * (AIV, ADS, Jarvis/Jaivu, Navigateur), exporté mais protégé par la permission FAMILLE (signature :
 * seule une app signée par la même clé peut s'y attacher). Il ne fait rien d'autre que rendre un jeton
 * (Binder vide) : aucune donnée ne passe par lui.
 * Actions acceptées : {@link #ACTION} (commune, conseillée : une seule ligne &lt;queries&gt; suffit) et
 * « &lt;paquet&gt;.LIEN_FAMILLE ».
 *
 * Côté app qui s'attache : {@link #attacher} ; avec creer = true, Android démarre l'app visée si elle
 * dort et la relance après sa mort (le lien revient seul : {@link Ecoute#retour}).
 */
public final class LienFamille extends Service {
    /** Action commune : Intent(ACTION).setPackage(paquet visé). */
    public static final String ACTION = "com.jaivu.design.LIEN_FAMILLE";
    /** Suffixe de l'action propre à chaque app : paquet + SUFFIXE. */
    public static final String SUFFIXE = ".LIEN_FAMILLE";

    private final Binder jeton = new Binder();

    @Override public IBinder onBind(Intent i) { return jeton; }

    /** Ce que l'app qui s'attache apprend. Appelé sur le fil principal. */
    public interface Ecoute {
        /** Lien établi (au premier attachement et après chaque relance de l'app visée). */
        void retour(String paquet);
        /** L'app visée est morte (ou a coupé le lien). */
        void mort(String paquet);
    }

    /** Un lien ouvert ; {@link #fermer} pour le rendre. */
    public static final class Lien {
        private final Context c;
        private final ServiceConnection connexion;
        private volatile boolean ferme;
        private Lien(Context c, ServiceConnection connexion) { this.c = c; this.connexion = connexion; }
        public void fermer() {
            if (ferme) return;
            ferme = true;
            try { c.unbindService(connexion); } catch (RuntimeException ignore) { }
        }
    }

    /**
     * S'attache à l'app [paquet]. Rend null si l'app n'est pas là ou refuse (pas la même signature).
     * Une seule annonce de mort par perte de lien (linkToDeath et onServiceDisconnected peuvent arriver
     * tous les deux).
     */
    public static Lien attacher(Context contexte, final String paquet, final Ecoute ecoute, boolean creer) {
        final Context c = contexte.getApplicationContext();
        final boolean[] vivant = { false };
        ServiceConnection connexion = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName nom, IBinder b) {
                synchronized (vivant) { vivant[0] = true; }
                try {
                    b.linkToDeath(() -> new android.os.Handler(android.os.Looper.getMainLooper()).post(this::perdu), 0);
                } catch (RemoteException deja) { perdu(); return; }
                ecoute.retour(paquet);
            }
            @Override public void onServiceDisconnected(ComponentName nom) { perdu(); }
            @Override public void onBindingDied(ComponentName nom) { perdu(); }
            @Override public void onNullBinding(ComponentName nom) { perdu(); }
            private void perdu() {
                synchronized (vivant) { if (!vivant[0]) return; vivant[0] = false; }
                ecoute.mort(paquet);
            }
        };
        Intent i = new Intent(ACTION).setPackage(paquet);
        int drapeaux = creer ? Context.BIND_AUTO_CREATE : 0;
        try {
            if (!c.bindService(i, connexion, drapeaux)) {
                try { c.unbindService(connexion); } catch (RuntimeException ignore) { }
                return null;
            }
        } catch (SecurityException refus) {
            return null;
        }
        return new Lien(c, connexion);
    }
}

package com.jaivu.design.commun;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Reçoit l'apparence commune et l'avis « retour vers l'app d'avant » d'une app de la famille. Déclaré avec la permission FAMILLE (signature). */
public final class RecepteurApparence extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        if (i == null) return;
        if (Apparence.ACTION.equals(i.getAction())) Apparence.recevoir(c, i);
        else if (RetourApp.ACTION.equals(i.getAction())) RetourApp.recevoir(c, i);
    }
}

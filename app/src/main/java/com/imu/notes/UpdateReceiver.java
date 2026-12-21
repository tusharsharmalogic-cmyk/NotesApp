package com.imu.notes;

import android.content.*;

public class UpdateReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        if (!Intent.ACTION_MY_PACKAGE_REPLACED.equals(i.getAction())) return;
        try { Termux.run(c); } catch (Exception ignored) { } // app khulne par dobara hoga
    }
}

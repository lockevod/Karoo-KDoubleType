package com.enderthor.batterylogger;

import android.content.*;

public class Boot extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) { c.startForegroundService(new Intent(c, Logger.class)); }
}

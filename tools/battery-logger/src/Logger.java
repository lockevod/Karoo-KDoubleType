package com.enderthor.batterylogger;

import android.app.*;
import android.content.*;
import android.os.*;
import android.provider.Settings;
import java.io.*;

/**
 * Writes the battery current every 10 s and the CPU time of every app every minute.
 *   S,wallMs,elapsedMs,microAmps,milliVolts,tenthsOfDegree,level,plugged,screenOn,brightness
 *   C,wallMs,elapsedMs,dumpMs,uid:cpuMs,...        (cumulative, only counted on battery)
 * No wake lock: it must not keep the Karoo awake.
 * shortcut: files are never deleted (~2 MB per day); uninstall the app after measuring.
 */
public class Logger extends Service {
    private static final long SAMPLE_MS = 10_000;
    private static final int CPU_EVERY = 6;
    private Handler handler;
    private HandlerThread thread;
    private File file;
    private int n;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("log", "Battery logger", NotificationManager.IMPORTANCE_MIN));
        startForeground(1, new Notification.Builder(this, "log").setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentTitle("Battery logger").build());
        if (thread == null) {
            thread = new HandlerThread("log", android.os.Process.THREAD_PRIORITY_BACKGROUND);
            thread.start();
            handler = new Handler(thread.getLooper());
            handler.post(this::tick);
        }
        return START_STICKY;
    }

    @Override public void onDestroy() {
        if (thread != null) thread.quit();
        super.onDestroy();
    }

    private void tick() {
        handler.postDelayed(this::tick, SAMPLE_MS);
        if (file == null) {
            File dir = getExternalFilesDir(null);
            if (dir == null) return; // storage not ready yet after a boot
            file = new File(dir, "battery-" + System.currentTimeMillis() + ".csv");
        }
        try (FileWriter out = new FileWriter(file, true)) {
            out.write(sample());
            if (n++ % CPU_EVERY == 0) out.write(cpu());
        } catch (Exception e) {
            android.util.Log.e("BatteryLogger", "sample failed", e);
        }
    }

    private static String stamp() { return System.currentTimeMillis() + "," + SystemClock.elapsedRealtime(); }

    private String sample() {
        Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b == null) return "";
        int uA = getSystemService(BatteryManager.class).getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
        return "S," + stamp() + "," + uA + "," + b.getIntExtra("voltage", 0) + "," + b.getIntExtra("temperature", 0)
            + "," + b.getIntExtra("level", 0) + "," + b.getIntExtra("plugged", 0)
            + "," + (getSystemService(PowerManager.class).isInteractive() ? 1 : 0)
            + "," + Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, -1) + "\n";
    }

    private String cpu() throws IOException, InterruptedException {
        long t0 = SystemClock.elapsedRealtime();
        StringBuilder s = new StringBuilder();
        java.lang.Process p = new ProcessBuilder("dumpsys", "-t", "8", "batterystats", "-c", "--charged").redirectErrorStream(true).start();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            for (String l; (l = in.readLine()) != null; ) {
                if (l.startsWith("Security exception") || l.contains("Permission Denial") || l.contains("DUMP TIMEOUT")) throw new IOException(l);
                if (!l.contains(",l,cpu,")) continue;
                String[] f = l.split(",");
                s.append(',').append(f[1]).append(':').append(Long.parseLong(f[4]) + Long.parseLong(f[5]));
            }
            if (p.waitFor() != 0) throw new IOException("dumpsys failed");
        } finally { p.destroy(); }
        return "C," + stamp() + "," + (SystemClock.elapsedRealtime() - t0) + s + "\n";
    }
}

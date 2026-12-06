package __PACKAGE__;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

/**
 * ═══════════════════════════════════════════════════════════════════════════════
 * Cikkek – a gyűjtő kör ELŐTÉR-SZOLGÁLTATÁSKÉNT (v1.11).
 *
 * A v1.6.2-ben az ébresztő egy WorkManager-munkát indított – azt a gyártói energiakezelés (Honor MagicOS,
 * Xiaomi HyperOS) órákig visszatarthatja (12-05: 18:00–00:00 négy kör maradt ki). Most az ébresztő közvetlenül ezt
 * a rövid előtér-szolgáltatást indítja (a pontos ébresztő után az Android ezt megengedi): értesítéssel fut,
 * ébren tartja a telefont, és a kör végén leáll. Ha a rendszer mégsem engedi elindítani, marad a régi út
 * (WorkManager-munka), és a naplóban látszik, miért.
 * Ha nincs internet, legfeljebb 3 percig vár; utána a kört a WorkManagerre bízza (az akkor indul, amikor lesz net).
 * ═══════════════════════════════════════════════════════════════════════════════
 */
public class GyujtoSzolgaltatas extends Service {

    static final String INDOK = "indok";
    static long netVarMs = 3L * 60 * 1000;           // (a gépi tesztben rövidebb)

    /** Indítás (ébresztőből vagy az appból). Hibát dob, ha a rendszer nem engedi az előtér-szolgáltatást. */
    static void indit(Context ctx, String indok) {
        Intent i = new Intent(ctx, GyujtoSzolgaltatas.class);
        i.putExtra(INDOK, indok);
        ContextCompat.startForegroundService(ctx, i);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        final String indok = intent == null || intent.getStringExtra(INDOK) == null ? "idozitett" : intent.getStringExtra(INDOK);
        eloterbe();
        if (!GyujtoWorker.FUT.compareAndSet(false, true)) {         // már fut egy kör
            leall();
            return START_NOT_STICKY;
        }
        final Context ctx = getApplicationContext();
        new Thread(() -> {
            PowerManager.WakeLock zar = null;
            SharedPreferences sp = ctx.getSharedPreferences(GyujtoWorker.PREFS, Context.MODE_PRIVATE);
            boolean atadva = false;
            try {
                try {
                    zar = ((PowerManager) ctx.getSystemService(Context.POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "cikkek:gyujtes");
                    zar.acquire(GyujtoWorker.IDOKERET_MS + netVarMs + 60_000L);
                } catch (Exception ignored) {
                    zar = null;
                }
                TartalomSzolgaltatas.AndroidHalozat h = new TartalomSzolgaltatas.AndroidHalozat(ctx);
                long t0 = System.currentTimeMillis();
                while (!h.netOk() && System.currentTimeMillis() - t0 < netVarMs) {
                    Thread.sleep(Math.min(10_000, Math.max(50, netVarMs / 4)));
                }
                if (!h.netOk()) {
                    GyujtoWorker.naploSor(ctx, sp, "📡 nincs internet – a kör a hálózatra vár (háttérmunkaként indul, amint lesz net)");
                    GyujtoWorker.FUT.set(false);
                    atadva = true;
                    GyujtoRiaszto.kor(ctx, indok);
                    return;
                }
                GyujtoWorker.leallit = false;
                GyujtoWorker.korFuttat(ctx, sp, indok, () -> false);
            } catch (Throwable e) {
                sp.edit().putBoolean("fut", false).putString("allapot", "❌ " + TartalomSzolgaltatas.hibaSzoveg(e)).apply();
            } finally {
                if (!atadva) {
                    GyujtoWorker.FUT.set(false);
                }
                if (zar != null && zar.isHeld()) {
                    zar.release();
                }
                leall();
            }
        }, "gyujtes-kor").start();
        return START_NOT_STICKY;
    }

    private void eloterbe() {
        GyujtoWorker.csatorna(this);
        android.app.Notification n = new NotificationCompat.Builder(this, GyujtoWorker.CSATORNA)
                .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                .setContentTitle("📡 Hír-gyűjtés…")
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(GyujtoWorker.ERTESITES_ID + 1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(GyujtoWorker.ERTESITES_ID + 1, n);
        }
    }

    private void leall() {
        try {
            if (Build.VERSION.SDK_INT >= 24) {
                stopForeground(STOP_FOREGROUND_REMOVE);
            } else {
                stopForeground(true);
            }
        } catch (Exception ignored) {
            // nem végzetes
        }
        stopSelf();
    }
}

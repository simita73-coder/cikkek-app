package __PACKAGE__;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import androidx.work.Data;
import androidx.work.ExistingWorkPolicy;
import androidx.work.OneTimeWorkRequest;
import androidx.work.OutOfQuotaPolicy;
import androidx.work.WorkManager;

/**
 * ═══════════════════════════════════════════════════════════════════════════════
 * Cikkek – a gyűjtés PONTOS időzítése (v1.6.2).
 *
 * A v1.5–1.6.1 WorkManager-periódusa minden körrel csúszott (08:01 → 10:06 → … → 02:49), mert a következő
 * kört az előző tényleges idejétől számolta. Most egy Android-ébresztő (AlarmManager, „pontos riasztás”)
 * szól a következő kerek időpontban (2 óránként: a páros órákban), éjjel is (mélyalvásban is):
 *   ébresztő → ez a fogadó → egyszeri gyűjtő-munka azonnal (GyujtoWorker) + a következő ébresztő beállítása.
 * Mivel a következő időpontot mindig a „kerek” órához igazítja, egy esetleges késés nem adódik össze.
 *
 * Ugyanez a fogadó állítja vissza az ébresztőt újraindítás, app-frissítés és óraállítás után.
 * Ha valamiért mégis kimaradna egy kör, az őrszem (óránkénti WorkManager-munka) pótolja.
 * v1.11: az ébresztő a kört előtér-szolgáltatásként indítja (GyujtoSzolgaltatas); a kimaradt kör oka a naplóba kerül,
 * és az app megnyitásakor is pótol.
 * Ha a pontos riasztás nem engedélyezett, pontatlan (de mélyalvásban is működő) ébresztővel megy.
 * ═══════════════════════════════════════════════════════════════════════════════
 */
public class GyujtoRiaszto extends BroadcastReceiver {

    static final String AKCIO = "cikkek.gyujtes.RIASZTAS";
    static final String MUNKA_RIASZTAS = "gyujtes_riasztas";

    @Override
    public void onReceive(Context context, Intent intent) {
        Context ctx = context.getApplicationContext();
        String a = intent == null ? null : intent.getAction();
        SharedPreferences sp = ctx.getSharedPreferences(GyujtoWorker.PREFS, Context.MODE_PRIVATE);
        if (!sp.getBoolean("be", false)) {
            return;
        }
        if (AKCIO.equals(a)) {
            sp.edit().putLong("riasztasSzolt", System.currentTimeMillis()).remove("riasztasHiba").apply();
            // v1.11: közvetlenül előtér-szolgáltatásként (a WorkManager-munkát a gyártói energiakezelés visszatarthatja);
            // ha a rendszer ezt nem engedi, marad a háttérmunka, és az ok a naplóba kerül, ha a kör kimarad
            try {
                GyujtoSzolgaltatas.indit(ctx, "idozitett");
            } catch (Exception e) {
                sp.edit().putString("riasztasHiba", "az előtér-szolgáltatás nem indult (" + Gyujto.rovid(e) + ")").apply();
                kor(ctx, "idozitett");
            }
        }
        // minden esetben (ébresztő, újraindítás, frissítés, óraállítás): a következő ébresztő
        GyujtoWorker.utemez(ctx, false);
    }

    /** Egy gyűjtő kör azonnal (sürgős munkaként, ha a rendszer engedi), amint van internet. */
    static void kor(Context ctx, String indok) {
        OneTimeWorkRequest.Builder b = new OneTimeWorkRequest.Builder(GyujtoWorker.class)
                .setConstraints(GyujtoWorker.halozattal())
                .setInputData(new Data.Builder().putString("indok", indok).build());
        try {
            b.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST);
        } catch (Exception ignored) {
            // régi WorkManager / Android: sima munka
        }
        WorkManager.getInstance(ctx).enqueueUniqueWork(MUNKA_RIASZTAS, ExistingWorkPolicy.KEEP, b.build());
    }

    static PendingIntent pi(Context ctx) {
        Intent i = new Intent(ctx, GyujtoRiaszto.class);
        i.setAction(AKCIO);
        return PendingIntent.getBroadcast(ctx, 7703, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** Van-e engedély a pontos riasztásra (Android 12 alatt mindig van). */
    static boolean pontosEngedve(Context ctx) {
        try {
            if (Build.VERSION.SDK_INT < 31) {
                return true;
            }
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            return am != null && am.canScheduleExactAlarms();
        } catch (Exception e) {
            return false;
        }
    }

    /** Az ébresztő beállítása (a korábbit lecseréli). Visszaadja, hogy pontos-e. */
    static boolean beallit(Context ctx, long mikor) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) {
            return false;
        }
        PendingIntent p = pi(ctx);
        if (pontosEngedve(ctx)) {
            try {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, mikor, p);
                return true;
            } catch (SecurityException ignored) {
                // az engedélyt közben visszavonták: pontatlan ébresztő
            }
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, mikor, p);
        return false;
    }

    static void torol(Context ctx) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am != null) {
            am.cancel(pi(ctx));
        }
    }
}

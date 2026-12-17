package com.eveningoutpost.dexdrip.healthconnect;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.app.ActivityCompat;
import androidx.health.connect.client.PermissionController;

import com.eveningoutpost.dexdrip.BaseAppCompatActivity;
import com.eveningoutpost.dexdrip.models.UserError.Log;

import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

// Ecran "Somn si tensiune": date din Health Connect + scurtaturi la setarea de baterie.

public class HealthExtraActivity extends BaseAppCompatActivity {

    private static final String TAG = "HealthExtraActivity";
    private static final int REQ_PERMS = 7311;

    private static final String PKG_HEALTH_SYNC = "nl.appyhapps.healthsync";
    private static final String PKG_HUAWEI_HEALTH = "com.huawei.health";

    private LinearLayout root;
    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTitle("Somn și tensiune");
        final ScrollView scroll = new ScrollView(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        final int pad = dp(14);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);
        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        build(); // la intoarcerea din setari se vede noua stare a bateriei
    }

    private void build() {
        root.removeAllViews();

        // ---- stare ----
        header("Sincronizare");
        if (!HealthConnectEntry.receiveEnabled()) {
            text("Primirea din Health Connect e oprită. Pornește-o din Setări → Setări avansate → Google Health Connect → Primește date.");
        }
        final long last = HealthExtraStore.get().lastReceived();
        text("Ultima dată primită: " + (last == 0 ? "niciodată" : fmt("dd.MM HH:mm", last)));
        button("Dă permisiunile (tensiune, somn, citire în fundal)", v -> requestExtraPermissions());
        button("Citește acum din Health Connect", v -> {
            HealthGamut.init(this);
            Toast.makeText(this, "Citesc…", Toast.LENGTH_SHORT).show();
            handler.postDelayed(this::build, 4000);
        });

        // ---- baterie ----
        header("Baterie (să nu fie oprite în fundal)");
        batteryRow("Health Sync", PKG_HEALTH_SYNC);
        batteryRow("Huawei Health", PKG_HUAWEI_HEALTH);
        batteryRow("Aplicația aceasta", getPackageName());
        if (isHuaweiPhone()) {
            button("Huawei: Lansare aplicații (gestionare manuală)", v -> openHuaweiStartupManager());
        }

        // ---- somn ----
        header("Somn (ultimele nopți)");
        final List<HealthExtraStore.Sleep> nights = HealthExtraStore.get().latestSleep(14);
        if (nights.isEmpty()) {
            text("Nicio sesiune de somn încă.");
        } else {
            for (final HealthExtraStore.Sleep s : nights) {
                final StringBuilder b = new StringBuilder();
                b.append(fmt("EEE dd.MM", s.end)).append("   nota ").append(s.score()).append("/100\n");
                b.append(fmt("HH:mm", s.start)).append(" → ").append(fmt("HH:mm", s.end))
                        .append("   dormit ").append(hm(s.asleepMs())).append('\n');
                if (s.hasStages) {
                    b.append("profund ").append(hm(s.deep))
                            .append("  ușor ").append(hm(s.light))
                            .append("  REM ").append(hm(s.rem))
                            .append("  treaz ").append(hm(s.awake));
                    if (s.other > 0) b.append("  alt ").append(hm(s.other));
                } else {
                    b.append("fără faze (nota doar din durată)");
                }
                card(b.toString());
            }
            small("Nota e calculată de aplicație, nu e scorul Huawei: durata 40p (plin de la 7h), "
                    + "profund 20p (plin de la 15%), REM 20p (plin de la 20%), treaz noaptea 20p (scade până la 0 la 60 min).");
        }

        // ---- tensiune ----
        header("Tensiune arterială");
        final List<HealthExtraStore.Bp> bps = HealthExtraStore.get().latestBp(30);
        if (bps.isEmpty()) {
            text("Nicio măsurătoare încă.");
        } else {
            for (final HealthExtraStore.Bp b : bps) {
                card(fmt("dd.MM HH:mm", b.ts) + "    " + Math.round(b.sys) + " / " + Math.round(b.dia) + " mmHg");
            }
        }
    }

    // ---- permisiuni ----

    private void requestExtraPermissions() {
        try {
            final Intent intent = PermissionController.createRequestPermissionResultContract()
                    .createIntent(this, new HashSet<>(Arrays.asList(HealthConnectExtras.EXTRA_PERMISSIONS)));
            if (Build.VERSION.SDK_INT >= 34) {
                ActivityCompat.requestPermissions(this, HealthConnectExtras.EXTRA_PERMISSIONS, REQ_PERMS);
            } else {
                startActivityForResult(intent, REQ_PERMS);
            }
        } catch (Exception e) {
            Log.e(TAG, "Cerere permisiuni esuata: " + e);
            HealthGamut.init(this).openPermissionManager();
        }
    }

    @Override
    public void onRequestPermissionsResult(final int requestCode, final String[] permissions, final int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMS) afterPermissions();
    }

    @Override
    protected void onActivityResult(final int requestCode, final int resultCode, final Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PERMS) afterPermissions();
    }

    private void afterPermissions() {
        HealthGamut.init(this);
        handler.postDelayed(this::build, 4000);
    }

    // ---- baterie ----

    private void batteryRow(final String name, final String pkg) {
        if (!installed(pkg)) {
            text(name + ": nu e instalată");
            return;
        }
        final Boolean free = ignoringOptimizations(pkg);
        final String state = free == null ? "" : (free ? "  ✔ fără restricții" : "  ✘ restricționată");
        button(name + state + " — deschide setarea", v -> openBatterySetting(pkg));
    }

    private Boolean ignoringOptimizations(final String pkg) {
        try {
            final PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            return pm.isIgnoringBatteryOptimizations(pkg);
        } catch (Exception e) {
            return null;
        }
    }

    private void openBatterySetting(final String pkg) {
        // Pentru aplicatia noastra Android permite fereastra directa "Permite".
        if (pkg.equals(getPackageName()) && tryStart(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:" + pkg)))) {
            return;
        }
        // Pentru celelalte: pagina aplicatiei, unde Baterie e la o atingere.
        if (tryStart(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg)))) {
            Toast.makeText(this, "Apasă Baterie → Nerestricționat / Fără restricții", Toast.LENGTH_LONG).show();
            return;
        }
        tryStart(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
    }

    private static boolean isHuaweiPhone() {
        final String m = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.toLowerCase(Locale.ROOT);
        return m.contains("huawei") || m.contains("honor");
    }

    private void openHuaweiStartupManager() {
        final String[][] targets = {
                {"com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
                {"com.huawei.systemmanager", "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity"},
                {"com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"},
        };
        for (final String[] t : targets) {
            if (tryStart(new Intent().setComponent(new ComponentName(t[0], t[1])))) {
                Toast.makeText(this, "Pune Health Sync și Huawei Health pe gestionare manuală, cu toate cele 3 opțiuni pornite", Toast.LENGTH_LONG).show();
                return;
            }
        }
        Toast.makeText(this, "Nu găsesc ecranul Huawei pe acest telefon", Toast.LENGTH_LONG).show();
    }

    // ---- utilitare ----

    private boolean installed(final String pkg) {
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private boolean tryStart(final Intent intent) {
        try {
            startActivity(intent);
            return true;
        } catch (Exception e) {
            Log.d(TAG, "Nu pot deschide " + intent + ": " + e);
            return false;
        }
    }

    private void header(final String s) {
        final TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(18);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(16), 0, dp(6));
        root.addView(t);
    }

    private void text(final String s) {
        final TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(15);
        t.setPadding(0, dp(2), 0, dp(4));
        root.addView(t);
    }

    private void small(final String s) {
        final TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(12);
        t.setPadding(0, dp(6), 0, dp(4));
        root.addView(t);
    }

    private void card(final String s) {
        final TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(15);
        t.setPadding(0, dp(6), 0, dp(6));
        root.addView(t);
        final View line = new View(this);
        line.setBackgroundColor(0x33888888);
        root.addView(line, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1));
    }

    private void button(final String s, final View.OnClickListener l) {
        final Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        root.addView(b);
    }

    private int dp(final int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private static String fmt(final String pattern, final long ts) {
        return new SimpleDateFormat(pattern, new Locale("ro", "RO")).format(ts);
    }

    private static String hm(final long ms) {
        final long min = ms / 60000;
        return String.format(Locale.ROOT, "%dh%02d", min / 60, min % 60);
    }
}

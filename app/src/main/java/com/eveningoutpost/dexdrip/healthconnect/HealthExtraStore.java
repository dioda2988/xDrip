package com.eveningoutpost.dexdrip.healthconnect;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.eveningoutpost.dexdrip.models.UserError.Log;
import com.eveningoutpost.dexdrip.xdrip;

import java.util.ArrayList;
import java.util.List;

// Tensiune arteriala si somn citite din Health Connect.
// Baza de date separata, ca sa nu atingem baza principala xDrip.

public class HealthExtraStore extends SQLiteOpenHelper {

    private static final String TAG = "HealthExtraStore";
    private static final String DB_NAME = "health_extra.db";
    private static final int DB_VERSION = 1;

    private static HealthExtraStore instance;

    public static synchronized HealthExtraStore get() {
        if (instance == null) {
            instance = new HealthExtraStore(xdrip.getAppContext());
        }
        return instance;
    }

    private HealthExtraStore(final Context context) {
        super(context.getApplicationContext(), DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(final SQLiteDatabase db) {
        db.execSQL("CREATE TABLE bp (id TEXT PRIMARY KEY, ts INTEGER, sys REAL, dia REAL, src TEXT)");
        db.execSQL("CREATE INDEX bp_ts ON bp(ts)");
        db.execSQL("CREATE TABLE sleep (id TEXT PRIMARY KEY, start INTEGER, end INTEGER, "
                + "awake INTEGER, light INTEGER, deep INTEGER, rem INTEGER, other INTEGER, "
                + "has_stages INTEGER, src TEXT)");
        db.execSQL("CREATE INDEX sleep_start ON sleep(start)");
        db.execSQL("CREATE TABLE meta (k TEXT PRIMARY KEY, v INTEGER)");
    }

    @Override
    public void onUpgrade(final SQLiteDatabase db, final int oldVersion, final int newVersion) {
    }

    // ---- tensiune ----

    public static class Bp {
        public long ts;
        public double sys;
        public double dia;
        public String src;
    }

    public void putBp(final String id, final long ts, final double sys, final double dia, final String src) {
        try {
            final ContentValues v = new ContentValues();
            v.put("id", id);
            v.put("ts", ts);
            v.put("sys", sys);
            v.put("dia", dia);
            v.put("src", src);
            getWritableDatabase().insertWithOnConflict("bp", null, v, SQLiteDatabase.CONFLICT_REPLACE);
            markRead();
        } catch (Exception e) {
            Log.e(TAG, "putBp: " + e);
        }
    }

    public List<Bp> latestBp(final int limit) {
        final List<Bp> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT ts, sys, dia, src FROM bp ORDER BY ts DESC LIMIT " + limit, null)) {
            while (c.moveToNext()) {
                final Bp b = new Bp();
                b.ts = c.getLong(0);
                b.sys = c.getDouble(1);
                b.dia = c.getDouble(2);
                b.src = c.getString(3);
                list.add(b);
            }
        } catch (Exception e) {
            Log.e(TAG, "latestBp: " + e);
        }
        return list;
    }

    // ---- somn ----

    public static class Sleep {
        public long start;
        public long end;
        public long awake;   // ms
        public long light;   // ms
        public long deep;    // ms
        public long rem;     // ms
        public long other;   // ms somn fara faza precizata
        public boolean hasStages;
        public String src;

        public long asleepMs() {
            if (!hasStages) return Math.max(0, end - start);
            return light + deep + rem + other;
        }

        // Nota 0-100 calculata de noi (nu e scorul Huawei):
        // durata 40p (plin de la 7h), profund 20p (plin de la 15%),
        // REM 20p (plin de la 20%), treaz in timpul noptii 20p (0 min = 20p, 60+ min = 0p).
        // Fara faze: nota doar din durata, scalata la 100.
        public int score() {
            final double hours = asleepMs() / 3600000.0;
            final double dur = Math.min(hours / 7.0, 1.0);
            if (!hasStages) return (int) Math.round(dur * 100);
            final double total = Math.max(asleepMs(), 1);
            final double deepPart = Math.min((deep / total) / 0.15, 1.0);
            final double remPart = Math.min((rem / total) / 0.20, 1.0);
            final double awakePart = Math.max(0, 1.0 - (awake / 60000.0) / 60.0);
            return (int) Math.round(dur * 40 + deepPart * 20 + remPart * 20 + awakePart * 20);
        }
    }

    public void putSleep(final String id, final Sleep s) {
        try {
            final ContentValues v = new ContentValues();
            v.put("id", id);
            v.put("start", s.start);
            v.put("end", s.end);
            v.put("awake", s.awake);
            v.put("light", s.light);
            v.put("deep", s.deep);
            v.put("rem", s.rem);
            v.put("other", s.other);
            v.put("has_stages", s.hasStages ? 1 : 0);
            v.put("src", s.src);
            getWritableDatabase().insertWithOnConflict("sleep", null, v, SQLiteDatabase.CONFLICT_REPLACE);
            markRead();
        } catch (Exception e) {
            Log.e(TAG, "putSleep: " + e);
        }
    }

    public List<Sleep> latestSleep(final int limit) {
        final List<Sleep> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT start, end, awake, light, deep, rem, other, has_stages, src FROM sleep ORDER BY start DESC LIMIT " + limit, null)) {
            while (c.moveToNext()) {
                final Sleep s = new Sleep();
                s.start = c.getLong(0);
                s.end = c.getLong(1);
                s.awake = c.getLong(2);
                s.light = c.getLong(3);
                s.deep = c.getLong(4);
                s.rem = c.getLong(5);
                s.other = c.getLong(6);
                s.hasStages = c.getInt(7) == 1;
                s.src = c.getString(8);
                list.add(s);
            }
        } catch (Exception e) {
            Log.e(TAG, "latestSleep: " + e);
        }
        return list;
    }

    // ---- momentul ultimei date primite ----

    private void markRead() {
        try {
            final ContentValues v = new ContentValues();
            v.put("k", "last_received");
            v.put("v", System.currentTimeMillis());
            getWritableDatabase().insertWithOnConflict("meta", null, v, SQLiteDatabase.CONFLICT_REPLACE);
        } catch (Exception e) {
            Log.e(TAG, "markRead: " + e);
        }
    }

    public long lastReceived() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT v FROM meta WHERE k='last_received'", null)) {
            if (c.moveToNext()) return c.getLong(0);
        } catch (Exception e) {
            Log.e(TAG, "lastReceived: " + e);
        }
        return 0;
    }
}

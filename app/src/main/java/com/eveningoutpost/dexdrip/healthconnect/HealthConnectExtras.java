package com.eveningoutpost.dexdrip.healthconnect;

import static kotlin.jvm.internal.Reflection.createKotlinClass;

import androidx.health.connect.client.HealthConnectClient;
import androidx.health.connect.client.permission.HealthPermission;
import androidx.health.connect.client.records.BloodPressureRecord;
import androidx.health.connect.client.records.Record;
import androidx.health.connect.client.records.SleepSessionRecord;
import androidx.health.connect.client.request.ReadRecordsRequest;
import androidx.health.connect.client.time.TimeRangeFilter;

import com.eveningoutpost.dexdrip.models.UserError.Log;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import kotlin.reflect.KClass;

// Tensiune arteriala si somn din Health Connect (venite de la Huawei Health prin Health Sync).

@SuppressWarnings("unchecked")
public class HealthConnectExtras {

    private static final String TAG = "HealthConnectExtras";

    public static final String PERM_BLOOD_PRESSURE =
            HealthPermission.getReadPermission(createKotlinClass(BloodPressureRecord.class));
    public static final String PERM_SLEEP =
            HealthPermission.getReadPermission(createKotlinClass(SleepSessionRecord.class));
    // fara ea, Health Connect da date doar cand aplicatia e deschisa pe ecran
    public static final String PERM_BACKGROUND = "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND";

    public static final String[] EXTRA_PERMISSIONS = {PERM_BLOOD_PRESSURE, PERM_SLEEP, PERM_BACKGROUND};

    // Health Connect da acces doar la ultimele 30 de zile
    private static final int HISTORY_DAYS = 29;

    // tipurile pentru tokenul de modificari: cele vechi + cele noi pentru care avem permisiune
    public static Set<KClass<? extends Record>> tokenRecords(final Set<? extends KClass<? extends Record>> base, final Set<String> granted) {
        final Set<KClass<? extends Record>> set = new HashSet<>(base);
        if (granted != null) {
            if (granted.contains(PERM_BLOOD_PRESSURE)) set.add(createKotlinClass(BloodPressureRecord.class));
            if (granted.contains(PERM_SLEEP)) set.add(createKotlinClass(SleepSessionRecord.class));
        }
        return set;
    }

    // citire completa (pornire aplicatie sau cand tokenul a expirat)
    public static void readAll(final HealthConnectClient client, final Coroutines coroutines, final Set<String> granted) {
        if (granted == null) return;
        final Instant end = Instant.now();
        final Instant start = end.minus(HISTORY_DAYS, ChronoUnit.DAYS);

        if (granted.contains(PERM_BLOOD_PRESSURE)) {
            try {
                client.readRecords(new ReadRecordsRequest<BloodPressureRecord>(createKotlinClass(BloodPressureRecord.class),
                        TimeRangeFilter.between(start, end), Collections.emptySet(), false, 1000, null),
                        coroutines.getContinuation((result, throwable) -> {
                            if (throwable != null || result == null) {
                                Log.e(TAG, "Citire tensiune esuata: " + throwable);
                                return;
                            }
                            for (final BloodPressureRecord r : result.getRecords()) processRecord(r);
                            Log.d(TAG, "Tensiune: " + result.getRecords().size() + " inregistrari");
                        }));
            } catch (Exception e) {
                Log.e(TAG, "Exceptie citire tensiune: " + e);
            }
        }

        if (granted.contains(PERM_SLEEP)) {
            try {
                client.readRecords(new ReadRecordsRequest<SleepSessionRecord>(createKotlinClass(SleepSessionRecord.class),
                        TimeRangeFilter.between(start, end), Collections.emptySet(), false, 1000, null),
                        coroutines.getContinuation((result, throwable) -> {
                            if (throwable != null || result == null) {
                                Log.e(TAG, "Citire somn esuata: " + throwable);
                                return;
                            }
                            for (final SleepSessionRecord r : result.getRecords()) processRecord(r);
                            Log.d(TAG, "Somn: " + result.getRecords().size() + " sesiuni");
                        }));
            } catch (Exception e) {
                Log.e(TAG, "Exceptie citire somn: " + e);
            }
        }
    }

    // apelat si din citirea completa, si din fluxul de modificari
    public static void processRecord(final Record record) {
        try {
            if (record instanceof BloodPressureRecord) {
                final BloodPressureRecord r = (BloodPressureRecord) record;
                HealthExtraStore.get().putBp(
                        r.getMetadata().getId(),
                        r.getTime().toEpochMilli(),
                        r.getSystolic().getInMillimetersOfMercury(),
                        r.getDiastolic().getInMillimetersOfMercury(),
                        r.getMetadata().getDataOrigin().getPackageName());
            } else if (record instanceof SleepSessionRecord) {
                final SleepSessionRecord r = (SleepSessionRecord) record;
                final HealthExtraStore.Sleep s = new HealthExtraStore.Sleep();
                s.start = r.getStartTime().toEpochMilli();
                s.end = r.getEndTime().toEpochMilli();
                s.src = r.getMetadata().getDataOrigin().getPackageName();
                s.hasStages = !r.getStages().isEmpty();
                for (final SleepSessionRecord.Stage st : r.getStages()) {
                    final long ms = Math.max(0, st.getEndTime().toEpochMilli() - st.getStartTime().toEpochMilli());
                    switch (st.getStage()) {
                        case SleepSessionRecord.STAGE_TYPE_AWAKE:
                        case 7: // STAGE_TYPE_AWAKE_IN_BED (constanta lipseste in versiunile mai vechi ale bibliotecii)
                        case SleepSessionRecord.STAGE_TYPE_OUT_OF_BED:
                            s.awake += ms;
                            break;
                        case SleepSessionRecord.STAGE_TYPE_LIGHT:
                            s.light += ms;
                            break;
                        case SleepSessionRecord.STAGE_TYPE_DEEP:
                            s.deep += ms;
                            break;
                        case SleepSessionRecord.STAGE_TYPE_REM:
                            s.rem += ms;
                            break;
                        default: // SLEEPING, UNKNOWN
                            s.other += ms;
                            break;
                    }
                }
                HealthExtraStore.get().putSleep(r.getMetadata().getId(), s);
            }
        } catch (Exception e) {
            Log.e(TAG, "processRecord: " + e);
        }
    }
}

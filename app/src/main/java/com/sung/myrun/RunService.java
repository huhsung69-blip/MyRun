package com.sung.myrun;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import java.util.ArrayDeque;
import java.util.Locale;

/** 화면이 꺼져도 GPS·걸음 센서로 기록하는 서비스 */
public class RunService extends Service implements LocationListener, SensorEventListener {

    public static final String ACTION_START = "start";
    public static final String ACTION_PAUSE = "pause";
    public static final String ACTION_RESUME = "resume";
    public static final String ACTION_STOP = "stop";

    private static final String CHANNEL = "run";
    private static final int NOTI_ID = 1;
    private static final double SPLIT_M = 500;          // 음성 안내 구간
    private static final long STOP_AFTER_MS = 8000;     // 8초 움직임 없으면 자동 일시정지
    private static final double MOVING_KMH = 3.0;       // GPS 기준 움직임 판단 속도

    // 화면(MainActivity)이 읽어 가는 현재 상태
    public static volatile boolean running = false;
    public static volatile boolean paused = false;      // 버튼으로 일시정지
    public static volatile boolean autoPaused = false;  // 멈춰 서서 자동 일시정지
    public static volatile double meters = 0;
    public static volatile double speedKmh = 0;
    public static volatile int steps = 0;
    public static volatile int cadenceNow = 0;
    public static volatile boolean hasStepSensor = true;
    private static volatile long elapsedMs = 0;
    private static volatile long segStart = 0;
    private static volatile long lastFixAt = 0;

    private LocationManager lm;
    private SensorManager sm;
    private Sensor stepCounter, stepDetector;
    private Location last;
    private Speaker speaker;
    private final Handler h = new Handler(Looper.getMainLooper());
    private long lastNoti = 0;

    // 걸음
    private float stepBase = -1;
    private int stepsBefore = 0;
    private long lastStepAt = 0;
    private long lastMoveAt = 0;
    private final ArrayDeque<long[]> stepHist = new ArrayDeque<>();

    // 500m 구간
    private int splitIdx = 0;
    private double splitStartM = 0;
    private long splitStartMs = 0;
    private int splitStartSteps = 0;

    private static boolean counting() { return running && !paused && !autoPaused; }

    public static long getElapsed() {
        long e = elapsedMs;
        if (counting()) e += SystemClock.elapsedRealtime() - segStart;
        return e;
    }

    public static int avgCadence() {
        long ms = getElapsed();
        if (ms < 10000 || steps == 0) return 0;
        return (int) Math.round(steps / (ms / 60000.0));
    }

    public static double currentSpeed() {
        if (!counting() || SystemClock.elapsedRealtime() - lastFixAt > 5000) return 0;
        return speedKmh;
    }

    public static boolean autoPauseOn(Context c) {
        return c.getSharedPreferences("settings", MODE_PRIVATE).getBoolean("autopause", true);
    }

    // ---------- 표시용 도우미 ----------
    public static String fmtTime(long ms) {
        long s = ms / 1000, h = s / 3600, m = (s % 3600) / 60, x = s % 60;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d", h, m, x)
                     : String.format(Locale.US, "%02d:%02d", m, x);
    }

    public static String fmtPace(double m, long ms) {
        if (m < 50) return "--'--\"";
        long secPerKm = Math.round((ms / 1000.0) / (m / 1000.0));
        if (secPerKm > 5999) return "--'--\"";
        return String.format(Locale.US, "%d'%02d\"", secPerKm / 60, secPerKm % 60);
    }

    // ---------- 서비스 ----------
    @Override
    public void onCreate() {
        super.onCreate();
        lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        sm = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        stepCounter = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
        stepDetector = sm.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR);
        hasStepSensor = stepCounter != null;
        speaker = Speaker.forCurrentMode(this, null);
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "러닝 기록", NotificationManager.IMPORTANCE_LOW));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String a = intent != null ? intent.getAction() : null;
        if (a == null) return START_NOT_STICKY;
        long now = SystemClock.elapsedRealtime();

        switch (a) {
            case ACTION_START:
                meters = 0; elapsedMs = 0; speedKmh = 0;
                steps = 0; cadenceNow = 0; stepsBefore = 0; stepBase = -1;
                stepHist.clear();
                splitIdx = 0; splitStartM = 0; splitStartMs = 0; splitStartSteps = 0;
                last = null;
                paused = false; autoPaused = false;
                running = true;
                segStart = now;
                lastMoveAt = now;
                lastStepAt = 0;
                goForeground();
                listen();
                h.removeCallbacks(tick);
                h.postDelayed(tick, 1000);
                break;
            case ACTION_PAUSE:
                if (running && !paused) {
                    if (counting()) elapsedMs += now - segStart;
                    paused = true;
                    autoPaused = false;
                    unlisten();
                    updateNoti();
                }
                break;
            case ACTION_RESUME:
                if (running && paused) {
                    paused = false;
                    autoPaused = false;
                    segStart = now;
                    lastMoveAt = now;
                    listen();
                    updateNoti();
                }
                break;
            case ACTION_STOP:
                if (running) {
                    if (counting()) elapsedMs += now - segStart;
                    running = false;
                    paused = false;
                    autoPaused = false;
                    unlisten();
                    saveRun();
                }
                h.removeCallbacks(tick);
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
                break;
        }
        return START_NOT_STICKY;
    }

    private void goForeground() {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTI_ID, buildNoti(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
        } else {
            startForeground(NOTI_ID, buildNoti());
        }
    }

    private void listen() {
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, this, Looper.getMainLooper());
        } catch (SecurityException | IllegalArgumentException e) {
            // 권한이 없거나 GPS가 없는 경우: 시간만 기록됨
        }
        stepBase = -1;
        if (stepCounter != null) sm.registerListener(this, stepCounter, SensorManager.SENSOR_DELAY_UI, 0);
        if (stepDetector != null) sm.registerListener(this, stepDetector, SensorManager.SENSOR_DELAY_UI, 0);
    }

    private void unlisten() {
        try { lm.removeUpdates(this); } catch (Exception ignored) { }
        sm.unregisterListener(this);
        stepsBefore = steps;
        last = null;
        speedKmh = 0;
        cadenceNow = 0;
        stepHist.clear();
    }

    // ---------- 자동 일시정지 감시 (1초마다) ----------
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!running) return;
            if (!paused) checkMotion();
            h.postDelayed(this, 1000);
        }
    };

    private void checkMotion() {
        long now = SystemClock.elapsedRealtime();
        boolean stepping = now - lastStepAt < 4000;
        boolean gpsMoving = now - lastFixAt < 5000 && speedKmh > MOVING_KMH;
        boolean moving = stepping || gpsMoving;
        if (moving) lastMoveAt = now;
        if (!stepping) cadenceNow = 0;

        if (!autoPauseOn(this)) {
            if (autoPaused) resumeFromAuto(now);
            return;
        }
        if (!autoPaused && now - lastMoveAt > STOP_AFTER_MS) {
            elapsedMs += now - segStart;     // 시간 멈춤
            autoPaused = true;
            stepHist.clear();
            speaker.speak("일시정지", true);
            updateNoti();
        } else if (autoPaused && moving) {
            resumeFromAuto(now);
            speaker.speak("다시 시작", true);
        }
    }

    private void resumeFromAuto(long now) {
        autoPaused = false;
        segStart = now;
        updateNoti();
    }

    // ---------- 알림 ----------
    private Notification buildNoti() {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String text = String.format(Locale.US, "%.2f km · %s · %s/km",
                meters / 1000, fmtTime(getElapsed()), fmtPace(meters, getElapsed()));
        if (paused) text += " (일시정지)";
        else if (autoPaused) text += " (자동 일시정지)";
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_run)
                .setContentTitle("러닝 기록 중")
                .setContentText(text)
                .setContentIntent(pi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();
    }

    private void updateNoti() {
        getSystemService(NotificationManager.class).notify(NOTI_ID, buildNoti());
    }

    // ---------- GPS ----------
    @Override
    public void onLocationChanged(Location loc) {
        if (!running || paused) return;
        if (loc.hasAccuracy() && loc.getAccuracy() > 25) return;   // 오차 큰 값은 버림

        long now = SystemClock.elapsedRealtime();
        if (loc.hasSpeed()) speedKmh = speedKmh * 0.6 + loc.getSpeed() * 3.6 * 0.4;
        lastFixAt = now;

        if (last == null) { last = loc; return; }

        float d = last.distanceTo(loc);
        if (d < 3) return;                                          // 제자리 흔들림 무시

        double dt = (loc.getElapsedRealtimeNanos() - last.getElapsedRealtimeNanos()) / 1e9;
        if (dt > 0 && d / dt > 10) { last = loc; return; }          // 시속 36km 이상 튐 무시
        if (!loc.hasSpeed() && dt > 0) speedKmh = speedKmh * 0.6 + (d / dt * 3.6) * 0.4;

        if (autoPaused) { last = loc; return; }                     // 멈춘 동안 거리 안 셈

        meters += d;
        last = loc;
        checkSplit();

        if (now - lastNoti > 5000) { lastNoti = now; updateNoti(); }
    }

    // ---------- 걸음 센서 ----------
    @Override
    public void onSensorChanged(SensorEvent e) {
        if (!running || paused) return;
        long now = SystemClock.elapsedRealtime();

        if (e.sensor.getType() == Sensor.TYPE_STEP_DETECTOR) {
            lastStepAt = now;
            return;
        }

        float total = e.values[0];
        if (stepBase < 0) { stepBase = total; return; }
        int newSteps = stepsBefore + Math.max(0, Math.round(total - stepBase));
        if (newSteps > steps) lastStepAt = now;
        steps = newSteps;

        stepHist.addLast(new long[]{now, steps});
        while (stepHist.size() > 2 && now - stepHist.peekFirst()[0] > 30000) stepHist.removeFirst();
        long[] first = stepHist.peekFirst();
        double span = (now - first[0]) / 60000.0;
        if (span > 0.08) cadenceNow = (int) Math.round((steps - first[1]) / span);
    }

    @Override public void onAccuracyChanged(Sensor s, int a) { }

    // ---------- 500m 구간 음성 안내 ----------
    private void checkSplit() {
        int half = (int) (meters / SPLIT_M);
        if (half <= splitIdx) return;

        long nowMs = getElapsed();
        double segM = meters - splitStartM;
        long segMs = nowMs - splitStartMs;
        int segSteps = steps - splitStartSteps;
        int segCad = segMs > 0 && segSteps > 0 ? (int) Math.round(segSteps / (segMs / 60000.0)) : 0;

        StringBuilder msg = new StringBuilder();
        if (half == 1) {
            msg.append("첫 500미터. 시간 ").append(Speaker.sayDuration(segMs))
               .append(". 페이스 ").append(Speaker.sayPace(segMs, segM)).append(".");
            if (segCad > 0) msg.append(" 케이던스 ").append(segCad).append(".");
        } else {
            msg.append(half).append("번째 구간. 구간 시간 ").append(Speaker.sayDuration(segMs))
               .append(". 구간 페이스 ").append(Speaker.sayPace(segMs, segM)).append(".");
            if (segCad > 0) msg.append(" 구간 케이던스 ").append(segCad).append(".");
            msg.append(" 누적 ").append(Speaker.sayHalfKm(half))
               .append(". 누적 시간 ").append(Speaker.sayDuration(nowMs))
               .append(". 평균 페이스 ").append(Speaker.sayPace(nowMs, meters)).append(".");
            int avg = avgCadence();
            if (avg > 0) msg.append(" 평균 케이던스 ").append(avg).append(".");
        }
        speaker.speak(msg.toString(), true);

        splitIdx = half;
        splitStartM = meters;
        splitStartMs = nowMs;
        splitStartSteps = steps;
    }

    private void saveRun() {
        if (meters < 10 && elapsedMs < 10000) return;               // 너무 짧은 기록은 저장 안 함
        SharedPreferences p = getSharedPreferences("runs", MODE_PRIVATE);
        String line = System.currentTimeMillis() + "," + Math.round(meters) + "," + elapsedMs + "," + steps;
        String old = p.getString("list", "");
        p.edit().putString("list", old.isEmpty() ? line : line + "\n" + old).apply();
    }

    // 구형 안드로이드 호환용
    @Override public void onStatusChanged(String provider, int status, Bundle extras) { }
    @Override public void onProviderEnabled(String provider) { }
    @Override public void onProviderDisabled(String provider) { }

    @Override
    public void onDestroy() {
        h.removeCallbacks(tick);
        if (speaker != null) speaker.shutdown();
        try { lm.removeUpdates(this); } catch (Exception ignored) { }
        if (sm != null) sm.unregisterListener(this);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}

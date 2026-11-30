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
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;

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
    private static final double ANNOUNCE_EVERY_M = 500;

    // 화면(MainActivity)이 읽어 가는 현재 상태
    public static volatile boolean running = false;
    public static volatile boolean paused = false;
    public static volatile double meters = 0;
    public static volatile double speedKmh = 0;     // 현재 속도
    public static volatile int steps = 0;           // 이번 러닝 걸음 수
    public static volatile int cadenceNow = 0;      // 최근 30초 기준 분당 걸음
    public static volatile boolean hasStepSensor = true;
    private static volatile long elapsedMs = 0;
    private static volatile long segStart = 0;

    private LocationManager lm;
    private SensorManager sm;
    private Sensor stepSensor;
    private Location last;
    private static volatile long lastFixAt = 0;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private int lastHalf = 0;
    private long lastNoti = 0;

    private float stepBase = -1;     // 센서 누적값의 시작점
    private int stepsBefore = 0;     // 일시정지 전까지의 걸음
    private final ArrayDeque<long[]> stepHist = new ArrayDeque<>();   // {시각, 걸음}

    public static long getElapsed() {
        long e = elapsedMs;
        if (running && !paused) e += SystemClock.elapsedRealtime() - segStart;
        return e;
    }

    /** 전체 평균 케이던스 (분당 걸음) */
    public static int avgCadence() {
        long ms = getElapsed();
        if (ms < 10000 || steps == 0) return 0;
        return (int) Math.round(steps / (ms / 60000.0));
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

    /** 저장된 목소리 이름으로 TTS 목소리 적용 (화면·서비스 공용) */
    public static void applyVoice(Context c, TextToSpeech t) {
        t.setLanguage(Locale.KOREAN);
        String name = c.getSharedPreferences("settings", MODE_PRIVATE).getString("voice", null);
        if (name == null) return;
        try {
            for (Voice v : t.getVoices()) {
                if (v.getName().equals(name)) { t.setVoice(v); return; }
            }
        } catch (Exception ignored) { }
    }

    // ---------- 서비스 ----------
    @Override
    public void onCreate() {
        super.onCreate();
        lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        sm = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        stepSensor = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
        hasStepSensor = stepSensor != null;
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                applyVoice(this, tts);
                ttsReady = true;
            }
        });
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CHANNEL, "러닝 기록", NotificationManager.IMPORTANCE_LOW);
        nm.createNotificationChannel(ch);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String a = intent != null ? intent.getAction() : null;
        if (a == null) return START_NOT_STICKY;

        switch (a) {
            case ACTION_START:
                meters = 0;
                elapsedMs = 0;
                speedKmh = 0;
                steps = 0;
                cadenceNow = 0;
                stepsBefore = 0;
                stepBase = -1;
                stepHist.clear();
                lastHalf = 0;
                last = null;
                paused = false;
                running = true;
                segStart = SystemClock.elapsedRealtime();
                goForeground();
                listen();
                break;
            case ACTION_PAUSE:
                if (running && !paused) {
                    elapsedMs += SystemClock.elapsedRealtime() - segStart;
                    paused = true;
                    unlisten();
                    updateNoti();
                }
                break;
            case ACTION_RESUME:
                if (running && paused) {
                    paused = false;
                    segStart = SystemClock.elapsedRealtime();
                    listen();
                    updateNoti();
                }
                break;
            case ACTION_STOP:
                if (running) {
                    if (!paused) elapsedMs += SystemClock.elapsedRealtime() - segStart;
                    running = false;
                    paused = false;
                    unlisten();
                    saveRun();
                }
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
        if (stepSensor != null) {
            stepBase = -1;   // 다시 시작할 때 새 기준점
            sm.registerListener(this, stepSensor, SensorManager.SENSOR_DELAY_UI, 0);
        }
    }

    private void unlisten() {
        try { lm.removeUpdates(this); } catch (Exception ignored) { }
        if (stepSensor != null) sm.unregisterListener(this);
        stepsBefore = steps;
        last = null;
        speedKmh = 0;
        cadenceNow = 0;
        stepHist.clear();
    }

    private Notification buildNoti() {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String text = String.format(Locale.US, "%.2f km · %s · %s/km",
                meters / 1000, fmtTime(getElapsed()), fmtPace(meters, getElapsed()));
        if (paused) text += " (일시정지)";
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
        if (loc.hasSpeed()) {
            double v = loc.getSpeed() * 3.6;
            speedKmh = speedKmh * 0.6 + v * 0.4;                    // 부드럽게
        }
        lastFixAt = now;

        if (last == null) { last = loc; return; }

        float d = last.distanceTo(loc);
        if (d < 3) return;                                          // 제자리 흔들림 무시

        double dt = (loc.getElapsedRealtimeNanos() - last.getElapsedRealtimeNanos()) / 1e9;
        if (dt > 0 && d / dt > 10) { last = loc; return; }          // 시속 36km 이상 튐 무시

        if (!loc.hasSpeed() && dt > 0) speedKmh = speedKmh * 0.6 + (d / dt * 3.6) * 0.4;

        meters += d;
        last = loc;

        int half = (int) (meters / ANNOUNCE_EVERY_M);
        if (half > lastHalf) {
            lastHalf = half;
            announce(half);
        }

        if (now - lastNoti > 5000) { lastNoti = now; updateNoti(); }
    }

    /** 화면에서 호출: GPS가 5초 넘게 안 들어오면 속도 0으로 */
    public static double currentSpeed() {
        if (!running || paused || SystemClock.elapsedRealtime() - lastFixAt > 5000) return 0;
        return speedKmh;
    }

    // ---------- 걸음 센서 ----------
    @Override
    public void onSensorChanged(SensorEvent e) {
        if (!running || paused) return;
        float total = e.values[0];
        if (stepBase < 0) { stepBase = total; return; }
        steps = stepsBefore + Math.max(0, Math.round(total - stepBase));

        long now = SystemClock.elapsedRealtime();
        stepHist.addLast(new long[]{now, steps});
        while (stepHist.size() > 2 && now - stepHist.peekFirst()[0] > 30000) stepHist.removeFirst();
        long[] first = stepHist.peekFirst();
        double span = (now - first[0]) / 60000.0;
        if (span > 0.08) cadenceNow = (int) Math.round((steps - first[1]) / span);
    }

    @Override public void onAccuracyChanged(Sensor s, int a) { }

    // ---------- 음성 안내 ----------
    private void announce(int half) {
        if (!ttsReady) return;
        long ms = getElapsed();
        long s = ms / 1000;
        long pace = Math.round((ms / 1000.0) / (meters / 1000.0));

        String dist;
        if (half == 1) dist = "500미터";
        else if (half % 2 == 0) dist = (half / 2) + "킬로미터";
        else dist = (half / 2) + "점 5킬로미터";

        StringBuilder msg = new StringBuilder(dist).append(". 시간 ");
        if (s >= 3600) msg.append(s / 3600).append("시간 ");
        msg.append((s % 3600) / 60).append("분 ").append(s % 60).append("초. ");
        msg.append("평균 페이스 ").append(pace / 60).append("분 ").append(pace % 60).append("초.");
        int cad = avgCadence();
        if (cad > 0) msg.append(" 케이던스 ").append(cad);
        tts.speak(msg.toString(), TextToSpeech.QUEUE_FLUSH, null, "half" + half);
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
        if (tts != null) tts.shutdown();
        try { lm.removeUpdates(this); } catch (Exception ignored) { }
        if (sm != null) sm.unregisterListener(this);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}

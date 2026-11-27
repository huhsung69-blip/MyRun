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
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;

import java.util.Locale;

/** 화면이 꺼져도 GPS로 거리를 계속 기록하는 서비스 */
public class RunService extends Service implements LocationListener {

    public static final String ACTION_START = "start";
    public static final String ACTION_PAUSE = "pause";
    public static final String ACTION_RESUME = "resume";
    public static final String ACTION_STOP = "stop";

    private static final String CHANNEL = "run";
    private static final int NOTI_ID = 1;

    // 화면(MainActivity)이 읽어 가는 현재 상태
    public static volatile boolean running = false;
    public static volatile boolean paused = false;
    public static volatile double meters = 0;
    private static volatile long elapsedMs = 0;
    private static volatile long segStart = 0;

    private LocationManager lm;
    private Location last;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private int lastKm = 0;
    private long lastNoti = 0;

    public static long getElapsed() {
        long e = elapsedMs;
        if (running && !paused) e += SystemClock.elapsedRealtime() - segStart;
        return e;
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
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                tts.setLanguage(Locale.KOREAN);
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
                lastKm = 0;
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
                    lm.removeUpdates(this);
                    last = null;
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
                    lm.removeUpdates(this);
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
    }

    private Notification buildNoti() {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String text = String.format(Locale.US, "%.2f km · %s", meters / 1000, fmtTime(getElapsed()));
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

    @Override
    public void onLocationChanged(Location loc) {
        if (!running || paused) return;
        if (loc.hasAccuracy() && loc.getAccuracy() > 25) return;   // 오차 큰 값은 버림

        if (last == null) { last = loc; return; }

        float d = last.distanceTo(loc);
        if (d < 3) return;                                          // 제자리 흔들림 무시

        double dt = (loc.getElapsedRealtimeNanos() - last.getElapsedRealtimeNanos()) / 1e9;
        if (dt > 0 && d / dt > 10) { last = loc; return; }          // 시속 36km 이상 튐 무시

        meters += d;
        last = loc;

        int km = (int) (meters / 1000);
        if (km > lastKm) {
            lastKm = km;
            announce(km);
        }

        long now = SystemClock.elapsedRealtime();
        if (now - lastNoti > 5000) { lastNoti = now; updateNoti(); }
    }

    private void announce(int km) {
        if (!ttsReady) return;
        long s = getElapsed() / 1000;
        long pace = Math.round((getElapsed() / 1000.0) / (meters / 1000.0));
        String msg = km + "킬로미터. 시간 " + (s / 60) + "분 " + (s % 60) + "초. 페이스 "
                + (pace / 60) + "분 " + (pace % 60) + "초";
        tts.speak(msg, TextToSpeech.QUEUE_FLUSH, null, "km" + km);
    }

    private void saveRun() {
        if (meters < 10 && elapsedMs < 10000) return;               // 너무 짧은 기록은 저장 안 함
        SharedPreferences p = getSharedPreferences("runs", MODE_PRIVATE);
        String line = System.currentTimeMillis() + "," + Math.round(meters) + "," + elapsedMs;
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
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}

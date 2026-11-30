package com.sung.myrun;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    private TextView tvDist, tvTime, tvPace, tvSpeed, tvCad, tvSteps, tvHist;
    private Button bMain, bStop, bVoice;
    private final Handler h = new Handler(Looper.getMainLooper());
    private boolean wasRunning = false;

    private TextToSpeech tts;
    private final List<Voice> koVoices = new ArrayList<>();

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            render();
            h.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);
        tvDist = findViewById(R.id.dist);
        tvTime = findViewById(R.id.time);
        tvPace = findViewById(R.id.pace);
        tvSpeed = findViewById(R.id.speed);
        tvCad = findViewById(R.id.cadence);
        tvSteps = findViewById(R.id.steps);
        tvHist = findViewById(R.id.history);
        bMain = findViewById(R.id.btnMain);
        bStop = findViewById(R.id.btnStop);
        bVoice = findViewById(R.id.btnVoice);

        bMain.setOnClickListener(v -> onMain());
        bStop.setOnClickListener(v -> send(RunService.ACTION_STOP));
        bVoice.setOnClickListener(v -> nextVoice());

        tts = new TextToSpeech(this, status -> {
            if (status != TextToSpeech.SUCCESS) { bVoice.setText("음성 엔진 없음"); return; }
            RunService.applyVoice(this, tts);
            loadVoices();
        });
    }

    @Override protected void onResume() {
        super.onResume();
        wasRunning = RunService.running;
        renderHistory();
        h.post(tick);
    }

    @Override protected void onPause() {
        super.onPause();
        h.removeCallbacks(tick);
    }

    @Override protected void onDestroy() {
        if (tts != null) tts.shutdown();
        super.onDestroy();
    }

    // ---------- 목소리 고르기 ----------
    private void loadVoices() {
        koVoices.clear();
        try {
            for (Voice v : tts.getVoices()) {
                Locale l = v.getLocale();
                if (l != null && "ko".equals(l.getLanguage()) && !v.isNetworkConnectionRequired()) koVoices.add(v);
            }
        } catch (Exception ignored) { }
        Collections.sort(koVoices, (a, c) -> a.getName().compareTo(c.getName()));
        runOnUiThread(this::showVoiceLabel);
    }

    private int currentVoiceIndex() {
        String name = getSharedPreferences("settings", MODE_PRIVATE).getString("voice", null);
        for (int i = 0; i < koVoices.size(); i++) if (koVoices.get(i).getName().equals(name)) return i;
        return -1;
    }

    private void showVoiceLabel() {
        if (koVoices.isEmpty()) { bVoice.setText("목소리: 기본"); return; }
        int i = currentVoiceIndex();
        bVoice.setText(i < 0 ? "목소리: 기본  (눌러서 바꾸기)"
                             : "목소리 " + (i + 1) + " / " + koVoices.size() + "  (눌러서 바꾸기)");
    }

    private void nextVoice() {
        if (koVoices.isEmpty()) {
            Toast.makeText(this, "설정 → 일반 → 텍스트 음성 변환에서 한국어 음성을 내려받아 주세요", Toast.LENGTH_LONG).show();
            return;
        }
        int i = (currentVoiceIndex() + 1) % koVoices.size();
        Voice v = koVoices.get(i);
        getSharedPreferences("settings", MODE_PRIVATE).edit().putString("voice", v.getName()).apply();
        tts.setVoice(v);
        tts.speak("500미터. 시간 2분 50초. 평균 페이스 5분 40초.", TextToSpeech.QUEUE_FLUSH, null, "sample");
        showVoiceLabel();
    }

    // ---------- 시작 / 정지 ----------
    private void onMain() {
        if (!RunService.running) {
            if (hasPerm()) startRun();
            else requestPermissions(perms(), 1);
        } else if (RunService.paused) {
            send(RunService.ACTION_RESUME);
        } else {
            send(RunService.ACTION_PAUSE);
        }
    }

    private boolean hasPerm() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private String[] perms() {
        List<String> p = new ArrayList<>();
        p.add(Manifest.permission.ACCESS_FINE_LOCATION);
        p.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        if (Build.VERSION.SDK_INT >= 29) p.add(Manifest.permission.ACTIVITY_RECOGNITION);
        if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS);
        return p.toArray(new String[0]);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        super.onRequestPermissionsResult(code, p, r);
        if (hasPerm()) startRun();
        else Toast.makeText(this, "거리 측정을 위해 '정확한 위치' 권한이 필요합니다", Toast.LENGTH_LONG).show();
    }

    private void startRun() {
        if (Build.VERSION.SDK_INT >= 29
                && checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "'신체 활동' 권한이 없어 걸음 수·케이던스는 표시되지 않습니다", Toast.LENGTH_LONG).show();
        }
        Intent i = new Intent(this, RunService.class).setAction(RunService.ACTION_START);
        startForegroundService(i);
    }

    private void send(String action) {
        startService(new Intent(this, RunService.class).setAction(action));
    }

    // ---------- 화면 그리기 ----------
    private void render() {
        double m = RunService.meters;
        long ms = RunService.getElapsed();
        tvDist.setText(String.format(Locale.US, "%.2f", m / 1000));
        tvTime.setText(RunService.fmtTime(ms));
        tvPace.setText(RunService.fmtPace(m, ms));
        tvSpeed.setText(String.format(Locale.US, "%.1f", RunService.currentSpeed()));

        int cad = RunService.cadenceNow;
        tvCad.setText(RunService.running && !RunService.paused && cad > 0 ? String.valueOf(cad) : "--");
        tvSteps.setText(RunService.hasStepSensor
                ? String.format(Locale.US, "걸음 %,d · 평균 케이던스 %s", RunService.steps,
                        RunService.avgCadence() > 0 ? String.valueOf(RunService.avgCadence()) : "--")
                : "이 휴대폰에는 걸음 센서가 없습니다");

        if (!RunService.running) {
            bMain.setText("시작");
            bMain.setBackgroundResource(R.drawable.btn_go);
            bStop.setVisibility(View.GONE);
        } else if (RunService.paused) {
            bMain.setText("계속");
            bMain.setBackgroundResource(R.drawable.btn_go);
            bStop.setVisibility(View.VISIBLE);
        } else {
            bMain.setText("일시정지");
            bMain.setBackgroundResource(R.drawable.btn_pause);
            bStop.setVisibility(View.VISIBLE);
        }

        if (wasRunning && !RunService.running) renderHistory();   // 방금 종료됨
        wasRunning = RunService.running;
    }

    private void renderHistory() {
        SharedPreferences p = getSharedPreferences("runs", MODE_PRIVATE);
        String list = p.getString("list", "");
        if (list.isEmpty()) { tvHist.setText("아직 기록이 없습니다"); return; }

        SimpleDateFormat f = new SimpleDateFormat("M/d (E) HH:mm", Locale.KOREAN);
        StringBuilder sb = new StringBuilder();
        String[] lines = list.split("\n");
        for (int i = 0; i < lines.length && i < 50; i++) {
            String[] c = lines[i].split(",");
            if (c.length < 3) continue;
            try {
                long when = Long.parseLong(c[0]);
                double m = Double.parseDouble(c[1]);
                long ms = Long.parseLong(c[2]);
                sb.append(f.format(new Date(when)))
                  .append("\n   ")
                  .append(String.format(Locale.US, "%.2f km", m / 1000))
                  .append("   ").append(RunService.fmtTime(ms))
                  .append("   ").append(RunService.fmtPace(m, ms)).append("/km");
                if (c.length >= 4) {
                    int st = Integer.parseInt(c[3]);
                    if (st > 0 && ms > 0) sb.append("   ").append(Math.round(st / (ms / 60000.0))).append("spm");
                }
                sb.append("\n\n");
            } catch (NumberFormatException ignored) { }
        }
        tvHist.setText(sb.toString().trim());
    }
}

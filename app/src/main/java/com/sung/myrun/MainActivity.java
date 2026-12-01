package com.sung.myrun;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    private TextView tvDist, tvTime, tvPace, tvSpeed, tvCad, tvStride, tvSteps, tvState, tvCount;
    private TextView tvToday, tvLatest;
    private Button bMain, bStop;
    private final Handler h = new Handler(Looper.getMainLooper());
    private boolean wasRunning = false;
    private boolean counting = false;
    private Speaker speaker;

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
        tvStride = findViewById(R.id.stride);
        tvSteps = findViewById(R.id.steps);
        tvState = findViewById(R.id.state);
        tvCount = findViewById(R.id.countdown);
        tvToday = findViewById(R.id.today);
        tvLatest = findViewById(R.id.latest);
        bMain = findViewById(R.id.btnMain);
        bStop = findViewById(R.id.btnStop);

        bMain.setOnClickListener(v -> onMain());
        bStop.setOnClickListener(v -> send(RunService.ACTION_STOP));
        findViewById(R.id.btnSettings).setOnClickListener(v ->
                startActivity(new Intent(this, SettingsActivity.class)));
        findViewById(R.id.btnHistory).setOnClickListener(v ->
                startActivity(new Intent(this, HistoryActivity.class)));
        findViewById(R.id.todayCard).setOnClickListener(v ->
                startActivity(new Intent(this, HistoryActivity.class)
                        .putExtra(HistoryActivity.EXTRA_OPEN_TODAY, true)));
    }

    @Override protected void onResume() {
        super.onResume();
        // 설정에서 목소리를 바꿨을 수 있으니 매번 새로 준비
        if (speaker != null) speaker.shutdown();
        speaker = Speaker.forCurrentMode(this, null);
        wasRunning = RunService.running;
        renderToday();
        h.post(tick);
    }

    @Override protected void onPause() {
        super.onPause();
        h.removeCallbacks(tick);
    }

    @Override protected void onDestroy() {
        if (speaker != null) speaker.shutdown();
        super.onDestroy();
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

    /** 3, 2, 1 카운트다운 후 시작 */
    private void startRun() {
        if (counting) return;
        counting = true;
        bMain.setEnabled(false);
        tvCount.setVisibility(View.VISIBLE);
        String[] seq = {"3", "2", "1", "시작!"};
        for (int k = 0; k < seq.length; k++) {
            final String t = seq[k];
            final boolean go = k == seq.length - 1;
            h.postDelayed(() -> {
                tvCount.setText(t);
                tvCount.setTextSize(go ? 96 : 180);
                speaker.speak(go ? "시작" : t, true);
                if (go) {
                    reallyStart();
                    h.postDelayed(() -> {
                        tvCount.setVisibility(View.GONE);
                        bMain.setEnabled(true);
                        counting = false;
                    }, 700);
                }
            }, k * 1000L);
        }
    }

    private void reallyStart() {
        if (Build.VERSION.SDK_INT >= 29
                && checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "'신체 활동' 권한이 없어 걸음 수·케이던스는 표시되지 않습니다", Toast.LENGTH_LONG).show();
        }
        startForegroundService(new Intent(this, RunService.class).setAction(RunService.ACTION_START));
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
        // 평균 보폭 = 거리 ÷ 걸음 수 (거리 50m·20걸음 이상일 때만)
        int st = RunService.steps;
        tvStride.setText(st >= 20 && m >= 50 ? String.valueOf(Math.round(m / st * 100)) : "--");

        tvSteps.setText(RunService.hasStepSensor
                ? String.format(Locale.US, "걸음 %,d · 평균 케이던스 %s", st,
                        RunService.avgCadence() > 0 ? String.valueOf(RunService.avgCadence()) : "--")
                : "이 휴대폰에는 걸음 센서가 없습니다");

        if (RunService.running && RunService.autoPaused) tvState.setText("멈춤 감지 · 움직이면 다시 시작합니다");
        else if (RunService.running && RunService.paused) tvState.setText("일시정지");
        else tvState.setText("");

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

        if (wasRunning && !RunService.running) renderToday();   // 방금 종료됨
        wasRunning = RunService.running;
    }

    /** 오늘 누적 + 최근 1건 */
    private void renderToday() {
        List<RunStore.Run> runs = RunStore.load(this);
        double m = 0; long ms = 0; int st = 0, n = 0;
        for (RunStore.Run r : runs) {
            if (!RunStore.isToday(r.when)) continue;
            m += r.m; ms += r.ms; st += r.steps; n++;
        }
        tvToday.setText(n == 0 ? "오늘 기록 없음"
                : "오늘 " + n + "회  ·  " + RunStore.stats(m, ms, st));

        if (runs.isEmpty()) {
            tvLatest.setText("아직 기록이 없습니다");
        } else {
            RunStore.Run r = runs.get(0);
            tvLatest.setText("최근  " + RunStore.dayLabel(r.when) + " " + RunStore.timeOfDay(r.when)
                    + "\n" + RunStore.stats(r.m, r.ms, r.steps));
        }
    }
}

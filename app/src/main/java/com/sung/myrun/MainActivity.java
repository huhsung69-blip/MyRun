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
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    private TextView tvDist, tvTime, tvPace, tvHist;
    private Button bMain, bStop;
    private final Handler h = new Handler(Looper.getMainLooper());
    private boolean wasRunning = false;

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
        tvHist = findViewById(R.id.history);
        bMain = findViewById(R.id.btnMain);
        bStop = findViewById(R.id.btnStop);

        bMain.setOnClickListener(v -> onMain());
        bStop.setOnClickListener(v -> send(RunService.ACTION_STOP));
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
        Intent i = new Intent(this, RunService.class).setAction(RunService.ACTION_START);
        startForegroundService(i);
    }

    private void send(String action) {
        startService(new Intent(this, RunService.class).setAction(action));
    }

    private void render() {
        double m = RunService.meters;
        long ms = RunService.getElapsed();
        tvDist.setText(String.format(Locale.US, "%.2f", m / 1000));
        tvTime.setText(RunService.fmtTime(ms));
        tvPace.setText(RunService.fmtPace(m, ms));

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
                  .append("   ").append(RunService.fmtPace(m, ms)).append("/km")
                  .append("\n\n");
            } catch (NumberFormatException ignored) { }
        }
        tvHist.setText(sb.toString().trim());
    }
}

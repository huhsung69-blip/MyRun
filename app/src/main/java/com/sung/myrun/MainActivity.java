package com.sung.myrun;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.speech.tts.Voice;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    private TextView tvDist, tvTime, tvPace, tvSpeed, tvCad, tvSteps;
    private LinearLayout histList;
    private Button bMain, bStop, bVoice, bAdd, bAuto, bPitch, bTtsSet;
    private TextView tvCount, tvState;
    private boolean counting = false;
    private boolean backFromSettings = false;
    private final Handler h = new Handler(Looper.getMainLooper());
    private boolean wasRunning = false;

    private Speaker sysSpeaker;      // 휴대폰 설정 그대로
    private Speaker gSpeaker;        // 구글 엔진 (설치돼 있을 때)
    private List<Voice> gVoices = new ArrayList<>();
    private static final String SAMPLE = "첫 500미터. 시간 2분 50초. 페이스 5분 40초.";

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
        histList = findViewById(R.id.history);
        bAdd = findViewById(R.id.btnAdd);
        bMain = findViewById(R.id.btnMain);
        bStop = findViewById(R.id.btnStop);
        bVoice = findViewById(R.id.btnVoice);
        bAuto = findViewById(R.id.btnAuto);
        bPitch = findViewById(R.id.btnPitch);
        bTtsSet = findViewById(R.id.btnTtsSettings);
        tvCount = findViewById(R.id.countdown);
        tvState = findViewById(R.id.state);

        bMain.setOnClickListener(v -> onMain());
        bStop.setOnClickListener(v -> send(RunService.ACTION_STOP));
        bVoice.setOnClickListener(v -> nextVoice());
        bAdd.setOnClickListener(v -> showAddDialog());
        bAuto.setOnClickListener(v -> {
            boolean on = !RunService.autoPauseOn(this);
            getSharedPreferences("settings", MODE_PRIVATE).edit().putBoolean("autopause", on).apply();
            showAutoLabel();
        });
        showAutoLabel();

        bPitch.setOnClickListener(v -> nextPitch());
        bTtsSet.setOnClickListener(v -> openTtsSettings());
        showPitchLabel();

        sysSpeaker = new Speaker(this, false, () -> runOnUiThread(this::showVoiceLabel));
        if (Speaker.isInstalled(this, Speaker.GOOGLE_TTS)) {
            gSpeaker = new Speaker(this, true, () -> runOnUiThread(this::loadVoices));
        }
    }

    @Override protected void onResume() {
        super.onResume();
        // 휴대폰 음성 설정에서 돌아왔을 때 새 설정 반영
        if (sysSpeaker != null && backFromSettings) {
            backFromSettings = false;
            sysSpeaker.shutdown();
            sysSpeaker = new Speaker(this, false, () -> runOnUiThread(this::showVoiceLabel));
        }
        wasRunning = RunService.running;
        renderHistory();
        h.post(tick);
    }

    @Override protected void onPause() {
        super.onPause();
        h.removeCallbacks(tick);
    }

    @Override protected void onDestroy() {
        if (sysSpeaker != null) sysSpeaker.shutdown();
        if (gSpeaker != null) gSpeaker.shutdown();
        super.onDestroy();
    }

    // ---------- 목소리 고르기 ----------
    private boolean googleMode() {
        return gSpeaker != null && "google".equals(
                getSharedPreferences("settings", MODE_PRIVATE).getString("voice_mode", "system"));
    }

    /** 지금 설정으로 말하는 스피커 */
    private Speaker current() {
        return googleMode() ? gSpeaker : sysSpeaker;
    }

    private void loadVoices() {
        gVoices = gSpeaker.koreanVoices();
        showVoiceLabel();
    }

    private int currentVoiceIndex() {
        if (!googleMode()) return -1;
        String name = gSpeaker.savedVoiceName();
        for (int i = 0; i < gVoices.size(); i++) if (gVoices.get(i).getName().equals(name)) return i;
        return -1;
    }

    private void showVoiceLabel() {
        int i = currentVoiceIndex();
        if (i < 0) { bVoice.setText("목소리: 휴대폰 설정 따름  ▸ 바꾸기"); return; }
        Voice v = gVoices.get(i);
        bVoice.setText("목소리: 구글 " + (i + 1) + "/" + gVoices.size()
                + (v.isNetworkConnectionRequired() ? " 고음질" : "") + "  ▸ 바꾸기");
    }

    /** 휴대폰 설정 → 구글 목소리 1 → 2 → … → 다시 휴대폰 설정 */
    private void nextVoice() {
        if (gSpeaker == null || gVoices.isEmpty()) {
            Toast.makeText(this, gSpeaker == null
                    ? "구글 음성 엔진이 없어 휴대폰 설정 목소리만 쓸 수 있습니다"
                    : "구글 한국어 목소리 데이터가 없습니다. 아래 '휴대폰 음성 설정 열기'에서 내려받아 주세요",
                    Toast.LENGTH_LONG).show();
            sysSpeaker.speak(SAMPLE, true);
            return;
        }
        int next = currentVoiceIndex() + 1;
        SharedPreferences.Editor e = getSharedPreferences("settings", MODE_PRIVATE).edit();
        if (next >= gVoices.size()) {
            e.putString("voice_mode", "system").apply();
            gSpeaker.speak("", true);
            sysSpeaker.speak(SAMPLE, true);
        } else {
            e.putString("voice_mode", "google").apply();
            Voice v = gVoices.get(next);
            gSpeaker.setVoice(v);
            sysSpeaker.speak("", true);
            gSpeaker.speak(SAMPLE, true);
            if (v.isNetworkConnectionRequired()) {
                Toast.makeText(this, "고음질 목소리는 인터넷(데이터)이 필요합니다", Toast.LENGTH_SHORT).show();
            }
        }
        showVoiceLabel();
    }

    // ---------- 밝기 ----------
    private void showPitchLabel() {
        bPitch.setText("목소리 밝기: " + Speaker.PITCH_NAMES[Speaker.pitchIndex(this)] + "  ▸ 바꾸기");
    }

    private void nextPitch() {
        int i = (Speaker.pitchIndex(this) + 1) % Speaker.PITCHES.length;
        getSharedPreferences("settings", MODE_PRIVATE).edit().putInt("pitch_idx", i).apply();
        sysSpeaker.setPitchNow(i);
        if (gSpeaker != null) gSpeaker.setPitchNow(i);
        current().speak(SAMPLE, true);
        showPitchLabel();
    }

    /** 휴대폰의 '텍스트 음성 변환' 설정 화면 열기 */
    private void openTtsSettings() {
        try {
            backFromSettings = true;
            startActivity(new Intent("com.android.settings.TTS_SETTINGS"));
        } catch (Exception e) {
            try { startActivity(new Intent(Settings.ACTION_SETTINGS)); } catch (Exception ignored) { }
            Toast.makeText(this, "설정 → 일반 관리 → 텍스트 음성 변환 으로 들어가 주세요", Toast.LENGTH_LONG).show();
        }
    }

    private void showAutoLabel() {
        bAuto.setText(RunService.autoPauseOn(this) ? "자동 일시정지  켬" : "자동 일시정지  끔");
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
        String[] steps = {"3", "2", "1", "시작!"};
        for (int k = 0; k < steps.length; k++) {
            final String t = steps[k];
            final boolean go = k == steps.length - 1;
            h.postDelayed(() -> {
                tvCount.setText(t);
                tvCount.setTextSize(go ? 96 : 180);
                current().speak(go ? "시작" : t, true);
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

        if (wasRunning && !RunService.running) renderHistory();   // 방금 종료됨
        wasRunning = RunService.running;
    }

    // ---------- 기록 저장소 ----------
    private List<String> loadRecords() {
        String list = getSharedPreferences("runs", MODE_PRIVATE).getString("list", "");
        List<String> out = new ArrayList<>();
        for (String l : list.split("\n")) if (!l.trim().isEmpty()) out.add(l.trim());
        return out;
    }

    private void saveRecords(List<String> recs) {
        // 최신 기록이 위로 오도록 시각 기준 정렬
        Collections.sort(recs, (a, c) -> Long.compare(whenOf(c), whenOf(a)));
        getSharedPreferences("runs", MODE_PRIVATE).edit().putString("list", String.join("\n", recs)).apply();
    }

    private static long whenOf(String rec) {
        try { return Long.parseLong(rec.split(",")[0]); } catch (Exception e) { return 0; }
    }

    // ---------- 지난 기록 표시 ----------
    private void renderHistory() {
        histList.removeAllViews();
        List<String> recs = loadRecords();
        if (recs.isEmpty()) { histList.addView(histText("아직 기록이 없습니다", false)); return; }

        SimpleDateFormat f = new SimpleDateFormat("M/d (E) HH:mm", Locale.KOREAN);
        for (int i = 0; i < recs.size() && i < 100; i++) {
            String rec = recs.get(i);
            String[] c = rec.split(",");
            if (c.length < 3) continue;
            try {
                long when = Long.parseLong(c[0]);
                double m = Double.parseDouble(c[1]);
                long ms = Long.parseLong(c[2]);
                StringBuilder sb = new StringBuilder();
                sb.append(f.format(new Date(when)))
                  .append("\n   ")
                  .append(String.format(Locale.US, "%.2f km", m / 1000))
                  .append("   ").append(RunService.fmtTime(ms))
                  .append("   ").append(RunService.fmtPace(m, ms)).append("/km");
                if (c.length >= 4) {
                    int st = Integer.parseInt(c[3]);
                    if (st > 0 && ms > 0) sb.append("   ").append(Math.round(st / (ms / 60000.0))).append("spm");
                }
                TextView tv = histText(sb.toString(), true);
                tv.setOnLongClickListener(v -> { confirmDelete(rec); return true; });
                histList.addView(tv);
            } catch (NumberFormatException ignored) { }
        }
        TextView hint = histText("기록을 길게 누르면 삭제할 수 있어요", false);
        hint.setTextColor(getColor(R.color.dim));
        hint.setTextSize(13);
        histList.addView(hint);
    }

    private TextView histText(String text, boolean clickable) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(getColor(R.color.ink));
        tv.setTextSize(16);
        int pad = dp(10);
        tv.setPadding(0, pad, 0, pad);
        if (clickable) tv.setBackgroundResource(android.R.drawable.list_selector_background);
        return tv;
    }

    private void confirmDelete(String rec) {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("기록 삭제")
                .setMessage("이 기록을 삭제할까요? 되돌릴 수 없습니다.")
                .setNegativeButton("취소", null)
                .setPositiveButton("삭제", (d, w) -> {
                    List<String> recs = loadRecords();
                    recs.remove(rec);
                    saveRecords(recs);
                    renderHistory();
                })
                .show();
    }

    // ---------- 기록 직접 추가 ----------
    private void showAddDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(8), dp(24), 0);

        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.KOREA).format(new Date());
        EditText eDate  = field(box, "날짜 (예: 2026-11-28)", today, InputType.TYPE_CLASS_DATETIME);
        EditText eStart = field(box, "출발 시각 (예: 07:30)", "", InputType.TYPE_CLASS_DATETIME);
        EditText eDist  = field(box, "거리 km (예: 5.23)", "",
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        EditText eDur   = field(box, "걸린 시간 (예: 31:20 또는 1:05:30)", "", InputType.TYPE_CLASS_DATETIME);
        EditText eSteps = field(box, "걸음 수 (모르면 비워 두세요)", "", InputType.TYPE_CLASS_NUMBER);

        AlertDialog dlg = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("기록 추가")
                .setView(box)
                .setNegativeButton("취소", null)
                .setPositiveButton("저장", null)
                .create();
        dlg.setOnShowListener(d -> dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String err = null;
            long when = 0, ms = 0;
            double km = 0;
            int st = 0;
            try {
                String startTxt = eStart.getText().toString().trim();
                if (startTxt.isEmpty()) startTxt = "00:00";
                SimpleDateFormat pf = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.KOREA);
                pf.setLenient(false);
                when = pf.parse(eDate.getText().toString().trim() + " " + startTxt).getTime();
            } catch (Exception e) { err = "날짜·시각을 2026-11-28, 07:30 형식으로 넣어 주세요"; }
            if (err == null) {
                try {
                    km = Double.parseDouble(eDist.getText().toString().trim().replace(',', '.'));
                    if (km <= 0 || km > 500) err = "거리를 확인해 주세요";
                } catch (Exception e) { err = "거리를 숫자로 넣어 주세요 (예: 5.23)"; }
            }
            if (err == null) {
                ms = parseDuration(eDur.getText().toString().trim());
                if (ms <= 0) err = "걸린 시간을 31:20 또는 1:05:30 형식으로 넣어 주세요";
            }
            if (err == null) {
                String sTxt = eSteps.getText().toString().trim();
                if (!sTxt.isEmpty()) {
                    try { st = Integer.parseInt(sTxt); } catch (Exception e) { err = "걸음 수를 숫자로 넣어 주세요"; }
                }
            }
            if (err != null) { Toast.makeText(this, err, Toast.LENGTH_LONG).show(); return; }

            List<String> recs = loadRecords();
            recs.add(when + "," + Math.round(km * 1000) + "," + ms + "," + st);
            saveRecords(recs);
            renderHistory();
            Toast.makeText(this, "기록을 추가했습니다", Toast.LENGTH_SHORT).show();
            dlg.dismiss();
        }));
        dlg.show();
    }

    /** "31:20" → 31분 20초, "1:05:30" → 1시간 5분 30초 */
    private static long parseDuration(String t) {
        try {
            String[] p = t.split(":");
            long sec;
            if (p.length == 2) sec = Long.parseLong(p[0]) * 60 + Long.parseLong(p[1]);
            else if (p.length == 3) sec = Long.parseLong(p[0]) * 3600 + Long.parseLong(p[1]) * 60 + Long.parseLong(p[2]);
            else return -1;
            return sec * 1000;
        } catch (Exception e) { return -1; }
    }

    private EditText field(LinearLayout box, String label, String value, int type) {
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(14);
        l.setPadding(0, dp(12), 0, dp(2));
        box.addView(l);
        EditText e = new EditText(this);
        e.setText(value);
        e.setInputType(type);
        e.setSingleLine(true);
        e.setTextSize(18);
        box.addView(e);
        return e;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}

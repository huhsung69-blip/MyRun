package com.sung.myrun;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.provider.Settings;
import android.speech.tts.Voice;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/** 설정: 목소리 · 밝기 · 휴대폰 음성 설정 · 자동 일시정지 */
public class SettingsActivity extends Activity {

    private static final String SAMPLE = "첫 500미터. 시간 2분 50초. 페이스 5분 40초.";

    private Button bVoice, bPitch, bTts, bAuto;
    private Speaker sysSpeaker;      // 휴대폰 설정 그대로
    private Speaker gSpeaker;        // 구글 엔진 (설치돼 있을 때)
    private List<Voice> gVoices = new ArrayList<>();
    private boolean backFromSettings = false;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);

        LinearLayout box = Ui.column(this);
        int pad = Ui.dp(this, 24);
        box.setPadding(pad, Ui.dp(this, 40), pad, pad);
        box.addView(Ui.header(this, "설정", this::finish));

        box.addView(section("음성 안내"));
        bVoice = Ui.button(this, "목소리");
        bPitch = Ui.button(this, "목소리 밝기");
        bTts = Ui.button(this, "휴대폰 음성 설정 열기");
        box.addView(bVoice);
        box.addView(bPitch);
        box.addView(bTts);
        box.addView(note("‘휴대폰 설정 따름’이면 휴대폰 ‘텍스트 음성 변환’에서 고른 엔진과 목소리를 그대로 씁니다."));

        box.addView(section("기록"));
        bAuto = Ui.button(this, "자동 일시정지");
        box.addView(bAuto);
        box.addView(note("걷거나 뛰지 않고 8초가 지나면 기록을 멈추고, 다시 움직이면 이어서 기록합니다."));

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(getColor(R.color.bg));
        sv.addView(box);
        setContentView(sv);

        bVoice.setOnClickListener(v -> nextVoice());
        bPitch.setOnClickListener(v -> nextPitch());
        bTts.setOnClickListener(v -> openTtsSettings());
        bAuto.setOnClickListener(v -> {
            boolean on = !RunService.autoPauseOn(this);
            getSharedPreferences("settings", MODE_PRIVATE).edit().putBoolean("autopause", on).apply();
            showLabels();
        });

        sysSpeaker = new Speaker(this, false, () -> runOnUiThread(this::showLabels));
        if (Speaker.isInstalled(this, Speaker.GOOGLE_TTS)) {
            gSpeaker = new Speaker(this, true, () -> runOnUiThread(() -> {
                gVoices = gSpeaker.koreanVoices();
                showLabels();
            }));
        }
        showLabels();
    }

    private TextView section(String s) {
        TextView t = Ui.text(this, s, 15, R.color.dim, true);
        t.setPadding(0, Ui.dp(this, 20), 0, 0);
        return t;
    }

    private TextView note(String s) {
        TextView t = Ui.text(this, s, 13, R.color.dim, false);
        t.setPadding(Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4), 0);
        return t;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (backFromSettings) {       // 휴대폰 음성 설정에서 돌아오면 새 설정 반영
            backFromSettings = false;
            if (sysSpeaker != null) sysSpeaker.shutdown();
            sysSpeaker = new Speaker(this, false, () -> runOnUiThread(this::showLabels));
        }
    }

    @Override
    protected void onDestroy() {
        if (sysSpeaker != null) sysSpeaker.shutdown();
        if (gSpeaker != null) gSpeaker.shutdown();
        super.onDestroy();
    }

    // ---------- 라벨 ----------
    private void showLabels() {
        int i = currentVoiceIndex();
        if (i < 0) {
            bVoice.setText("목소리: 휴대폰 설정 따름  ▸");
        } else {
            Voice v = gVoices.get(i);
            bVoice.setText("목소리: 구글 " + (i + 1) + "/" + gVoices.size()
                    + (v.isNetworkConnectionRequired() ? " 고음질" : "") + "  ▸");
        }
        bPitch.setText("목소리 밝기: " + Speaker.PITCH_NAMES[Speaker.pitchIndex(this)] + "  ▸");
        bAuto.setText("자동 일시정지: " + (RunService.autoPauseOn(this) ? "켬" : "끔"));
    }

    // ---------- 목소리 ----------
    private boolean googleMode() {
        return gSpeaker != null && "google".equals(
                getSharedPreferences("settings", MODE_PRIVATE).getString("voice_mode", "system"));
    }

    private Speaker current() { return googleMode() ? gSpeaker : sysSpeaker; }

    private int currentVoiceIndex() {
        if (!googleMode()) return -1;
        String name = gSpeaker.savedVoiceName();
        for (int i = 0; i < gVoices.size(); i++) if (gVoices.get(i).getName().equals(name)) return i;
        return -1;
    }

    /** 휴대폰 설정 → 구글 목소리 1 → 2 → … → 다시 휴대폰 설정 */
    private void nextVoice() {
        if (gSpeaker == null || gVoices.isEmpty()) {
            Toast.makeText(this, gSpeaker == null
                    ? "구글 음성 엔진이 없어 휴대폰 설정 목소리만 쓸 수 있습니다"
                    : "구글 한국어 목소리 데이터가 없습니다. ‘휴대폰 음성 설정 열기’에서 내려받아 주세요",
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
        showLabels();
    }

    // ---------- 밝기 ----------
    private void nextPitch() {
        int i = (Speaker.pitchIndex(this) + 1) % Speaker.PITCHES.length;
        getSharedPreferences("settings", MODE_PRIVATE).edit().putInt("pitch_idx", i).apply();
        sysSpeaker.setPitchNow(i);
        if (gSpeaker != null) gSpeaker.setPitchNow(i);
        current().speak(SAMPLE, true);
        showLabels();
    }

    private void openTtsSettings() {
        try {
            backFromSettings = true;
            startActivity(new Intent("com.android.settings.TTS_SETTINGS"));
        } catch (Exception e) {
            try { startActivity(new Intent(Settings.ACTION_SETTINGS)); } catch (Exception ignored) { }
            Toast.makeText(this, "설정 → 일반 관리 → 텍스트 음성 변환 으로 들어가 주세요", Toast.LENGTH_LONG).show();
        }
    }
}

package com.sung.myrun;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 음성 안내 담당
 *  - 기본: 휴대폰 '텍스트 음성 변환' 설정(엔진·목소리·속도·높이)을 그대로 사용
 *  - 선택: 구글 엔진의 특정 목소리 지정
 *  - 밝기(음 높이) 조절
 *  - 말하는 동안 음악 등 다른 소리를 작게(덕킹)
 */
public class Speaker {

    public static final String GOOGLE_TTS = "com.google.android.tts";

    private final Context ctx;
    private final AudioManager am;
    private final AudioAttributes attrs;
    private final AudioFocusRequest focusReq;
    private final boolean google;
    private TextToSpeech tts;
    private volatile boolean ready = false;
    private int pending = 0;
    private int seq = 0;

    /** 설정된 방식(휴대폰 설정 / 구글 목소리)으로 만들기 */
    public static Speaker forCurrentMode(Context c, Runnable onReady) {
        boolean g = "google".equals(c.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .getString("voice_mode", "system")) && isInstalled(c, GOOGLE_TTS);
        return new Speaker(c, g, onReady);
    }

    public Speaker(Context c, boolean useGoogle, Runnable onReady) {
        ctx = c.getApplicationContext();
        am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build();
        focusReq = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(f -> { })
                .build();

        google = useGoogle && isInstalled(ctx, GOOGLE_TTS);
        TextToSpeech.OnInitListener init = status -> {
            if (status != TextToSpeech.SUCCESS) return;
            Voice cur = null;
            try { cur = tts.getVoice(); } catch (Exception ignored) { }
            if (cur == null || cur.getLocale() == null || !"ko".equals(cur.getLocale().getLanguage())) {
                tts.setLanguage(Locale.KOREAN);
            }
            tts.setAudioAttributes(attrs);
            if (google) applySavedVoice();      // 휴대폰 설정 모드에서는 목소리를 건드리지 않음
            applyPitch();
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) { }
                @Override public void onDone(String id) { finished(); }
                @Override public void onError(String id) { finished(); }
                @Override public void onStop(String id, boolean interrupted) { finished(); }
            });
            ready = true;
            if (onReady != null) onReady.run();
        };
        tts = google ? new TextToSpeech(ctx, init, GOOGLE_TTS) : new TextToSpeech(ctx, init);
    }

    public static boolean isInstalled(Context c, String pkg) {
        try {
            c.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    public boolean isGoogle() { return google; }
    public boolean isReady() { return ready; }

    // ---------- 말하기 + 다른 소리 줄이기 ----------
    public void speak(String text, boolean interrupt) {
        if (!ready) return;
        synchronized (this) {
            if (pending == 0) am.requestAudioFocus(focusReq);
            pending++;
        }
        tts.speak(text, interrupt ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD,
                new Bundle(), "u" + (seq++));
    }

    private synchronized void finished() {
        if (pending > 0) pending--;
        if (pending == 0) am.abandonAudioFocusRequest(focusReq);
    }

    // ---------- 목소리 ----------
    private SharedPreferences prefs() {
        return ctx.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    private String voiceKey() { return google ? "voice_google" : "voice"; }

    /** 기기에 내려받아져 있는 한국어 목소리 목록 */
    public List<Voice> koreanVoices() {
        List<Voice> out = new ArrayList<>();
        if (!ready) return out;
        try {
            for (Voice v : tts.getVoices()) {
                Locale l = v.getLocale();
                if (l == null || !"ko".equals(l.getLanguage())) continue;
                if (v.getFeatures() != null
                        && v.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)) continue;
                out.add(v);
            }
        } catch (Exception ignored) { }
        Collections.sort(out, (a, b) -> a.getName().compareTo(b.getName()));
        return out;
    }

    public String savedVoiceName() { return prefs().getString(voiceKey(), null); }

    public void setVoice(Voice v) {
        prefs().edit().putString(voiceKey(), v.getName()).apply();
        if (ready) tts.setVoice(v);
    }

    private void applySavedVoice() {
        String name = savedVoiceName();
        if (name == null) return;
        try {
            for (Voice v : tts.getVoices()) {
                if (v.getName().equals(name)) { tts.setVoice(v); return; }
            }
        } catch (Exception ignored) { }
    }

    // ---------- 밝기(음 높이) ----------
    public static final float[] PITCHES = {1.0f, 1.1f, 1.2f, 1.3f};
    public static final String[] PITCH_NAMES = {"보통", "조금 밝게", "밝게", "아주 밝게"};

    public static int pitchIndex(Context c) {
        return c.getSharedPreferences("settings", Context.MODE_PRIVATE).getInt("pitch_idx", 0);
    }

    public void applyPitch() {
        int i = pitchIndex(ctx);
        if (i <= 0 || i >= PITCHES.length) return;   // 보통이면 휴대폰 설정 그대로
        tts.setPitch(PITCHES[i]);
    }

    public void setPitchNow(int i) {
        if (!ready) return;
        tts.setPitch(i > 0 && i < PITCHES.length ? PITCHES[i] : 1.0f);
    }

    public void shutdown() {
        try { am.abandonAudioFocusRequest(focusReq); } catch (Exception ignored) { }
        if (tts != null) tts.shutdown();
    }

    // ---------- 읽기 좋은 문장 만들기 ----------
    /** 2분 48초 / 1시간 3분 5초 */
    public static String sayDuration(long ms) {
        long s = Math.round(ms / 1000.0);
        long h = s / 3600, m = (s % 3600) / 60, x = s % 60;
        StringBuilder b = new StringBuilder();
        if (h > 0) b.append(h).append("시간 ");
        if (h > 0 || m > 0) b.append(m).append("분 ");
        b.append(x).append("초");
        return b.toString();
    }

    /** 킬로미터당 시간 → 5분 36초 */
    public static String sayPace(long ms, double meters) {
        if (meters < 1) return "측정 불가";
        long sec = Math.round((ms / 1000.0) / (meters / 1000.0));
        return (sec / 60) + "분 " + (sec % 60) + "초";
    }

    /** 500m 단위 거리 → 500미터 / 1킬로미터 / 1점 5킬로미터 */
    public static String sayHalfKm(int halves) {
        if (halves == 1) return "500미터";
        if (halves % 2 == 0) return (halves / 2) + "킬로미터";
        return (halves / 2) + "점 5킬로미터";
    }
}

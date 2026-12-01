package com.sung.myrun;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 러닝 기록 저장·읽기 (한 줄 = 시작시각,미터,밀리초,걸음) */
public class RunStore {

    public static class Run {
        public long when;
        public double m;
        public long ms;
        public int steps;
        public String raw;

        public int cadence() {
            return steps > 0 && ms > 0 ? (int) Math.round(steps / (ms / 60000.0)) : 0;
        }
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("runs", Context.MODE_PRIVATE);
    }

    private static List<String> raws(Context c) {
        List<String> out = new ArrayList<>();
        for (String l : prefs(c).getString("list", "").split("\n")) if (!l.trim().isEmpty()) out.add(l.trim());
        return out;
    }

    private static void saveRaws(Context c, List<String> recs) {
        Collections.sort(recs, (a, b) -> Long.compare(whenOf(b), whenOf(a)));   // 최신이 위로
        prefs(c).edit().putString("list", String.join("\n", recs)).apply();
    }

    private static long whenOf(String rec) {
        try { return Long.parseLong(rec.split(",")[0]); } catch (Exception e) { return 0; }
    }

    /** 최신순 기록 목록 */
    public static List<Run> load(Context c) {
        List<Run> out = new ArrayList<>();
        for (String rec : raws(c)) {
            String[] p = rec.split(",");
            if (p.length < 3) continue;
            try {
                Run r = new Run();
                r.when = Long.parseLong(p[0]);
                r.m = Double.parseDouble(p[1]);
                r.ms = Long.parseLong(p[2]);
                r.steps = p.length >= 4 ? Integer.parseInt(p[3]) : 0;
                r.raw = rec;
                out.add(r);
            } catch (NumberFormatException ignored) { }
        }
        Collections.sort(out, (a, b) -> Long.compare(b.when, a.when));
        return out;
    }

    public static void add(Context c, long when, double meters, long ms, int steps) {
        List<String> recs = raws(c);
        recs.add(when + "," + Math.round(meters) + "," + ms + "," + steps);
        saveRaws(c, recs);
    }

    public static void remove(Context c, String raw) {
        List<String> recs = raws(c);
        recs.remove(raw);
        saveRaws(c, recs);
    }

    // ---------- 표시용 ----------
    public static String dayKey(long when) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.KOREA).format(new Date(when));
    }

    public static boolean isToday(long when) {
        return dayKey(when).equals(dayKey(System.currentTimeMillis()));
    }

    public static String dayLabel(long when) {
        String d = new SimpleDateFormat("M월 d일 (E)", Locale.KOREAN).format(new Date(when));
        return isToday(when) ? "오늘 · " + d : d;
    }

    /** "5.23 km · 31:20 · 6'00\"/km · 172spm" */
    public static String stats(double m, long ms, int steps) {
        StringBuilder b = new StringBuilder();
        b.append(String.format(Locale.US, "%.2f km", m / 1000))
         .append(" · ").append(RunService.fmtTime(ms))
         .append(" · ").append(RunService.fmtPace(m, ms)).append("/km");
        if (steps > 0 && ms > 0) b.append(" · ").append(Math.round(steps / (ms / 60000.0))).append("spm");
        return b.toString();
    }

    public static String timeOfDay(long when) {
        return new SimpleDateFormat("HH:mm", Locale.KOREA).format(new Date(when));
    }
}

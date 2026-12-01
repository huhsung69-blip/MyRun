package com.sung.myrun;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 기록 보기: 날짜별 누적 → 누르면 그날의 세부 기록 */
public class HistoryActivity extends Activity {

    public static final String EXTRA_OPEN_TODAY = "open_today";

    private LinearLayout list;
    private final java.util.Set<String> opened = new java.util.HashSet<>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);

        LinearLayout box = Ui.column(this);
        int pad = Ui.dp(this, 24);
        box.setPadding(pad, Ui.dp(this, 40), pad, pad);
        box.addView(Ui.header(this, "기록", this::finish));

        Button add = Ui.button(this, "+ 기록 직접 추가");
        add.setOnClickListener(v -> showAddDialog());
        box.addView(add);

        list = Ui.column(this);
        list.setPadding(0, Ui.dp(this, 12), 0, 0);
        box.addView(list);

        TextView hint = Ui.text(this, "날짜를 누르면 세부 기록이 펼쳐집니다. 세부 기록을 길게 누르면 삭제할 수 있어요.",
                13, R.color.dim, false);
        hint.setPadding(0, Ui.dp(this, 16), 0, 0);
        box.addView(hint);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(getColor(R.color.bg));
        sv.addView(box);
        setContentView(sv);

        if (getIntent().getBooleanExtra(EXTRA_OPEN_TODAY, false)) {
            opened.add(RunStore.dayKey(System.currentTimeMillis()));
        }
        render();
    }

    private void render() {
        list.removeAllViews();
        List<RunStore.Run> runs = RunStore.load(this);
        if (runs.isEmpty()) {
            list.addView(Ui.text(this, "아직 기록이 없습니다", 16, R.color.ink, false));
            return;
        }

        // 날짜별로 묶기 (최신 날짜가 위)
        Map<String, List<RunStore.Run>> byDay = new LinkedHashMap<>();
        for (RunStore.Run r : runs) {
            String k = RunStore.dayKey(r.when);
            if (!byDay.containsKey(k)) byDay.put(k, new ArrayList<>());
            byDay.get(k).add(r);
        }

        for (Map.Entry<String, List<RunStore.Run>> e : byDay.entrySet()) {
            String key = e.getKey();
            List<RunStore.Run> day = e.getValue();
            double m = 0; long ms = 0; int st = 0;
            for (RunStore.Run r : day) { m += r.m; ms += r.ms; st += r.steps; }
            boolean open = opened.contains(key);

            // 날짜 카드 (그날 누적)
            LinearLayout card = Ui.column(this);
            card.setBackgroundResource(R.drawable.btn_voice);
            int p = Ui.dp(this, 16);
            card.setPadding(p, Ui.dp(this, 14), p, Ui.dp(this, 14));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Ui.dp(this, 10);
            card.setLayoutParams(lp);

            card.addView(Ui.text(this, (open ? "▾  " : "▸  ") + RunStore.dayLabel(day.get(0).when)
                    + "  ·  " + day.size() + "회", 16, R.color.ink, true));
            TextView sum = Ui.text(this, RunStore.stats(m, ms, st), 18, R.color.go, true);
            sum.setPadding(0, Ui.dp(this, 4), 0, 0);
            card.addView(sum);

            card.setOnClickListener(v -> {
                if (opened.contains(key)) opened.remove(key); else opened.add(key);
                render();
            });
            list.addView(card);

            // 세부 기록
            if (open) {
                for (RunStore.Run r : day) {
                    TextView row = Ui.text(this, RunStore.timeOfDay(r.when) + " 출발\n"
                            + RunStore.stats(r.m, r.ms, r.steps), 15, R.color.ink, false);
                    row.setPadding(Ui.dp(this, 20), Ui.dp(this, 10), 0, Ui.dp(this, 6));
                    row.setBackgroundResource(android.R.drawable.list_selector_background);
                    row.setOnLongClickListener(v -> { confirmDelete(r); return true; });
                    list.addView(row);
                }
            }
        }
    }

    private void confirmDelete(RunStore.Run r) {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("기록 삭제")
                .setMessage(RunStore.dayLabel(r.when) + " " + RunStore.timeOfDay(r.when)
                        + " 기록을 삭제할까요? 되돌릴 수 없습니다.")
                .setNegativeButton("취소", null)
                .setPositiveButton("삭제", (d, w) -> { RunStore.remove(this, r.raw); render(); })
                .show();
    }

    // ---------- 기록 직접 추가 ----------
    private void showAddDialog() {
        LinearLayout box = Ui.column(this);
        box.setPadding(Ui.dp(this, 24), Ui.dp(this, 8), Ui.dp(this, 24), 0);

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

            RunStore.add(this, when, km * 1000, ms, st);
            opened.add(RunStore.dayKey(when));
            render();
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
        l.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 2));
        box.addView(l);
        EditText e = new EditText(this);
        e.setText(value);
        e.setInputType(type);
        e.setSingleLine(true);
        e.setTextSize(18);
        box.addView(e);
        return e;
    }
}

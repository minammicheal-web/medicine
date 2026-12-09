package com.mina.medicine;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.os.Build;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import java.util.Calendar;
import java.util.Date;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The full-screen dose alert (like Samsung Reminder): shows over the lock screen, wakes the screen,
 * and offers Taken, Snooze, Later and Skip (with a reason). It stays until each waiting reminder is answered; Back only
 * hides it (the notification stays).
 */
public class DoseAlertActivity extends Activity {
    private static WeakReference<DoseAlertActivity> open = new WeakReference<>(null);

    private static final int NAVY = 0xFF0B1F4D, NAVY2 = 0xFF071226, LIGHT = 0xFF8AB4F8, INK = 0xFF04122B;

    private JSONObject cur;
    private LinearLayout root;

    static void refreshIfOpen() {
        DoseAlertActivity a = open.get();
        if (a != null) a.runOnUiThread(a::draw);
    }

    static void closeIfOpen() {
        DoseAlertActivity a = open.get();
        if (a != null) a.runOnUiThread(a::finish);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        wake();
        open = new WeakReference<>(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFF163A85, NAVY, NAVY2});
        root.setBackground(bg);
        root.setPadding(dp(24), dp(56), dp(24), dp(28));
        setContentView(root);
        handle(getIntent());
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        handle(i);
    }

    @Override
    protected void onDestroy() {
        if (open.get() == this) open = new WeakReference<>(null);
        super.onDestroy();
    }

    @SuppressWarnings("deprecation")
    private void wake() {
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            w.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }
        w.setStatusBarColor(0xFF163A85);
        w.setNavigationBarColor(NAVY2);
    }

    private void handle(Intent i) {
        JSONObject want = null;
        try {
            String s = i.getStringExtra("item");
            if (s != null) want = new JSONObject(s);
        } catch (Exception ignored) { }
        cur = want != null && isWaiting(want) ? want : null;
        draw();
        if (cur != null && "later".equals(i.getStringExtra("mode"))) askLater();
    }

    private boolean isWaiting(JSONObject o) {
        JSONArray a = Reminders.active(this);
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x != null && Reminders.notifId(x) == Reminders.notifId(o)) return true;
        }
        return false;
    }

    /** Shows the reminder in hand, or the oldest one still waiting; closes when nothing is left. */
    private void draw() {
        JSONArray a = Reminders.active(this);
        if (cur == null || !isWaiting(cur)) cur = a.length() > 0 ? a.optJSONObject(0) : null;
        if (cur == null) { finish(); return; }
        root.removeAllViews();

        TextView kicker = text(MKLang.L(this, "MEDICINE REMINDER", "تذكير بالدوا"), 13, LIGHT, true);
        kicker.setLetterSpacing(0.12f);
        root.addView(kicker);

        TextView pill = new TextView(this);
        pill.setText("💊");
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 64);
        pill.setGravity(Gravity.CENTER);
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setColor(0x33FFFFFF);
        ring.setStroke(dp(2), 0x558AB4F8);
        pill.setBackground(ring);
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(dp(148), dp(148));
        pl.topMargin = dp(28);
        pl.bottomMargin = dp(24);
        root.addView(pill, pl);

        String title = cur.optString("title", "Medicine").replaceFirst("^💊\\s*", "");
        TextView t = text(title, 28, Color.WHITE, true);
        root.addView(t);

        String body = cur.optString("text", "");
        if (!body.isEmpty()) {
            TextView b = text(body, 17, 0xFFDCE7F8, false);
            b.setPadding(0, dp(10), 0, 0);
            root.addView(b);
        }

        long dt = cur.optLong("dt", cur.optLong("t", System.currentTimeMillis()));
        String when = MKLang.L(this, "Due at ", "ميعادها الساعة ") + DateFormat.getTimeFormat(this).format(new Date(dt));
        TextView w = text(when, 15, 0xFF9BABC4, false);
        w.setPadding(0, dp(14), 0, 0);
        root.addView(w);

        int more = a.length() - 1;
        if (more > 0) {
            TextView m = text(MKLang.L(this, "+" + more + " more waiting", "+" + more + " كمان مستنيين"), 14, LIGHT, true);
            GradientDrawable chip = new GradientDrawable();
            chip.setCornerRadius(dp(16));
            chip.setColor(0x2E8AB4F8);
            m.setBackground(chip);
            m.setPadding(dp(14), dp(6), dp(14), dp(6));
            LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            ml.topMargin = dp(14);
            root.addView(m, ml);
        }

        View space = new View(this);
        root.addView(space, new LinearLayout.LayoutParams(1, 0, 1f));

        boolean dose = Reminders.isDose(cur);
        if (dose) {
            Button taken = button("✓  Taken", LIGHT, INK, 0);
            taken.setOnClickListener(v -> { Reminders.taken(this, cur); after(); });
            root.addView(taken, full(64, 0));

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            Button snooze = button(MKLang.L(this, "Snooze " + Reminders.snoozeMin(cur) + " min", "غفوة " + Reminders.snoozeMin(cur) + " دقيقة"), 0x1FFFFFFF, Color.WHITE, 0x66FFFFFF);
            snooze.setOnClickListener(v -> {
                Reminders.later(this, cur, System.currentTimeMillis() + Reminders.snoozeMin(cur) * 60000L);
                toast(MKLang.L(this, "Reminding you again in " + Reminders.snoozeMin(cur) + " min", "هفكّرك تاني بعد " + Reminders.snoozeMin(cur) + " دقيقة"));
                after();
            });
            Button later = button("Later…", 0x1FFFFFFF, Color.WHITE, 0x66FFFFFF);
            later.setOnClickListener(v -> askLater());
            LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, dp(58), 1f);
            l1.rightMargin = dp(6);
            LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(0, dp(58), 1f);
            l2.leftMargin = dp(6);
            row.addView(snooze, l1);
            row.addView(later, l2);
            root.addView(row, full(58, 12));

            Button skip = button(MKLang.L(this, "Skip this dose", "تخطّي الجرعة دي"), 0x14FF8A80, 0xFFFFB4AB, 0x66FFB4AB);
            skip.setOnClickListener(v -> askSkip());
            root.addView(skip, full(54, 12));
        } else {
            Button ok = button("OK", LIGHT, INK, 0);
            ok.setOnClickListener(v -> { Reminders.clear(this, cur); after(); });
            root.addView(ok, full(64, 0));
        }

        TextView app = text(MKLang.L(this, "Open the app", "افتح التطبيق"), 15, LIGHT, false);
        app.setPadding(dp(16), dp(18), dp(16), dp(6));
        app.setOnClickListener(v -> openApp());
        root.addView(app);
    }

    /** Only this needs the phone unlocked: asks for the fingerprint / PIN, then opens the app. */
    private void openApp() {
        final Runnable go = () -> {
            Intent i = new Intent(this, MainActivity.class);
            i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(i);
            finish();
        };
        KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && km != null && km.isKeyguardLocked()) {
            km.requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
                @Override
                public void onDismissSucceeded() { go.run(); }
            });
        } else {
            go.run();
        }
    }

    private void after() {
        cur = null;
        draw();
    }

    // ---------------------------------------------------------------- "Later…"

    private void askLater() {
        if (cur == null) return;
        final JSONObject item = cur;
        String[] opts = MKLang.ar(this) ? new String[]{"بعد 30 دقيقة", "بعد ساعة", "بعد ساعتين", "بعد 4 ساعات", "اختار وقت…"} : new String[]{"In 30 minutes", "In 1 hour", "In 2 hours", "In 4 hours", "Pick a time…"};
        final int[] mins = {30, 60, 120, 240};
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle(MKLang.L(this, "Remind me about this dose", "فكّرني بالجرعة دي"))
                .setItems(opts, (d, which) -> {
                    if (which < mins.length) {
                        long to = System.currentTimeMillis() + mins[which] * 60000L;
                        laterAt(item, to);
                    } else {
                        pickTime(item);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void pickTime(final JSONObject item) {
        Calendar c = Calendar.getInstance();
        c.add(Calendar.HOUR_OF_DAY, 1);
        new TimePickerDialog(this, android.R.style.Theme_Material_Dialog_Alert, (v, h, m) -> {
            Calendar k = Calendar.getInstance();
            k.set(Calendar.HOUR_OF_DAY, h);
            k.set(Calendar.MINUTE, m);
            k.set(Calendar.SECOND, 0);
            k.set(Calendar.MILLISECOND, 0);
            if (k.getTimeInMillis() <= System.currentTimeMillis() + 30000) k.add(Calendar.DAY_OF_MONTH, 1);
            laterAt(item, k.getTimeInMillis());
        }, c.get(Calendar.HOUR_OF_DAY), 0, DateFormat.is24HourFormat(this)).show();
    }

    private void laterAt(JSONObject item, long to) {
        Reminders.later(this, item, to);
        Calendar k = Calendar.getInstance();
        k.setTimeInMillis(to);
        boolean tomorrow = k.get(Calendar.DAY_OF_YEAR) != Calendar.getInstance().get(Calendar.DAY_OF_YEAR);
        toast(MKLang.L(this, "I'll remind you " + (tomorrow ? "tomorrow " : "") + "at ", "هفكّرك " + (tomorrow ? "بكرة " : "") + "الساعة ") + DateFormat.getTimeFormat(this).format(new Date(to)));
        if (cur != null && Reminders.notifId(cur) == Reminders.notifId(item)) cur = null;
        draw();
    }

    // ---------------------------------------------------------------- "Skip"

    /** Reasons in English are what the app keeps (the app shows them in Arabic when set to Arabic). */
    private static final String[] WHY_EN = {"Busy", "Medicine not with me", "Ran out", "Not at home", "Felt sick", "Side effects"};
    private static final String[] WHY_AR = {"كنت مشغول", "الدوا مش معايا", "الدوا خلص", "مكنتش في البيت", "كنت تعبان", "أعراض جانبية"};

    private void askSkip() {
        if (cur == null) return;
        final JSONObject item = cur;
        boolean ar = MKLang.ar(this);
        String[] opts = new String[WHY_EN.length + 1];
        for (int i = 0; i < WHY_EN.length; i++) opts[i] = ar ? WHY_AR[i] : WHY_EN[i];
        opts[WHY_EN.length] = ar ? "سبب تاني…" : "Other reason…";
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle(MKLang.L(this, "Why are you skipping this dose?", "ليه هتتخطّى الجرعة دي؟"))
                .setItems(opts, (d, which) -> {
                    if (which < WHY_EN.length) skipWith(item, WHY_EN[which]);
                    else askOtherReason(item);
                })
                .setNegativeButton(MKLang.L(this, "Cancel", "إلغاء"), null)
                .show();
    }

    private void askOtherReason(final JSONObject item) {
        final android.widget.EditText in = new android.widget.EditText(this);
        in.setHint(MKLang.L(this, "Write the reason", "اكتب السبب"));
        in.setSingleLine(true);
        LinearLayout box = new LinearLayout(this);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(in, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle(MKLang.L(this, "Why are you skipping this dose?", "ليه هتتخطّى الجرعة دي؟"))
                .setView(box)
                .setPositiveButton(MKLang.L(this, "Skip", "تخطّي"), (d, w) -> skipWith(item, in.getText().toString()))
                .setNegativeButton(MKLang.L(this, "Cancel", "إلغاء"), null)
                .show();
    }

    private void skipWith(JSONObject item, String why) {
        Reminders.skipped(this, item, why);
        toast(MKLang.L(this, "Dose skipped", "الجرعة اتخطّت"));
        if (cur != null && Reminders.notifId(cur) == Reminders.notifId(item)) cur = null;
        draw();
    }

    // ---------------------------------------------------------------- bits

    private void toast(String s) {
        android.widget.Toast.makeText(getApplicationContext(), s, android.widget.Toast.LENGTH_SHORT).show();
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        return t;
    }

    private Button button(String s, int fill, int ink, int stroke) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        b.setTextColor(ink);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        b.setStateListAnimator(null);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(32));
        g.setColor(fill);
        if (stroke != 0) g.setStroke(dp(1), stroke);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), g, null));
        return b;
    }

    private LinearLayout.LayoutParams full(int h, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(h));
        p.topMargin = dp(top);
        return p;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}

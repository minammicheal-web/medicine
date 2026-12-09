package com.mina.medicine;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Keeps the list of upcoming reminders sent by the page, and always keeps exactly one system alarm
 * set for the earliest of them. When it fires, the reminder is shown and the next one is scheduled.
 *
 * Item: {t, id, k, title, text, cid, dt, sz}.
 *   k  = "full"   full-screen dose alert, one short tone, stays until answered (default)
 *        "alarm"  full-screen and rings like an alarm until answered
 *        "quiet"  quiet hours: a silent notification with the same buttons
 *        "miss"   nobody answered a dose: tells the person (and offers WhatsApp to whoever follows them)
 *        "remind" a normal notification
 *   rp = remind again every rp minutes while a dose is not answered (up to 3 times); rep = which repeat this is.
 *   wa / wamsg = WhatsApp number and message for a "miss" item.
 *   cid/dt = the course and the planned time of the dose (only for doses).
 *   sz = snooze minutes.
 *
 * What the person does from a notification or the full-screen alert is kept in "events" until the
 * page picks it up: {cid, dt, s:"taken"|"skipped"|"later", at, to, why, item}.
 */
final class Reminders {
    static final String CH_REMIND = "doses";
    static final String CH_ALARM = "dose_alarms";
    static final String CH_FULL = "dose_full";
    static final String CH_QUIET = "dose_quiet";
    static final String CH_MISS = "dose_missed";
    private static final String PREFS = "reminders";
    private static final String KEY = "plan";
    private static final String EVENTS = "taken";
    private static final String ACTIVE = "active";

    private Reminders() { }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static JSONArray arr(Context c, String key) {
        try {
            return new JSONArray(prefs(c).getString(key, "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private static void put(Context c, String key, JSONArray a) {
        prefs(c).edit().putString(key, a.toString()).apply();
    }

    static boolean isDose(JSONObject o) {
        return o != null && !o.optString("cid").isEmpty() && o.optLong("dt", 0) > 0;
    }

    private static boolean same(JSONObject a, String cid, long dt) {
        return a != null && cid.equals(a.optString("cid")) && a.optLong("dt", 0) == dt;
    }

    /** One notification per dose, so a snoozed or postponed dose replaces its old notification. */
    static int notifId(JSONObject o) {
        if (isDose(o)) return ("dose|" + o.optString("cid") + "|" + o.optLong("dt")).hashCode();
        return o.optString("id", "x").hashCode();
    }

    static int notifId(String cid, long dt) {
        return ("dose|" + cid + "|" + dt).hashCode();
    }

    // ---------------------------------------------------------------- plan from the page

    static synchronized void setPlan(Context c, String json) {
        JSONArray plan;
        try {
            plan = new JSONArray(json);
        } catch (Exception e) {
            return;
        }
        // The page may not have picked up what was done from a notification yet:
        // drop doses already taken, and keep reminders for doses put off until later.
        JSONArray ev = arr(c, EVENTS);
        long now = System.currentTimeMillis();
        JSONArray out = new JSONArray();
        for (int i = 0; i < plan.length(); i++) {
            JSONObject o = plan.optJSONObject(i);
            if (o == null) continue;
            boolean drop = false;
            if (isDose(o)) {
                for (int j = 0; j < ev.length(); j++) {
                    if (same(ev.optJSONObject(j), o.optString("cid"), o.optLong("dt"))) { drop = true; break; }
                }
            }
            if (!drop) out.put(o);
        }
        JSONArray old = arr(c, KEY);
        for (int i = 0; i < old.length(); i++) {
            JSONObject o = old.optJSONObject(i);
            if (o != null && o.optInt("rep", 0) > 0 && isActive(c, o)) out.put(o);
        }
        for (int j = 0; j < ev.length(); j++) {
            JSONObject e = ev.optJSONObject(j);
            if (e == null || !"later".equals(e.optString("s")) || e.optLong("to", 0) <= now) continue;
            JSONObject it = e.optJSONObject("item");
            if (it != null) out.put(it);
        }
        put(c, KEY, out);
        scheduleNext(c);
        MedWidget.update(c);
    }

    static synchronized void setWidget(Context c, String json) {
        prefs(c).edit().putString("widget", json).apply();
        MedWidget.update(c);
    }

    static synchronized String widgetData(Context c) {
        return prefs(c).getString("widget", "{}");
    }

    static synchronized JSONArray events(Context c) {
        return arr(c, EVENTS);
    }

    /** True while a dose (or reminder) is showing and waiting for an answer. */
    static boolean isActive(Context c, JSONObject item) {
        JSONArray a = arr(c, ACTIVE);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && notifId(o) == notifId(item)) return true;
        }
        return false;
    }

    /** True when the dose was taken or put off from a notification and the page hasn't picked it up yet. */
    private static boolean answered(Context c, JSONObject item) {
        JSONArray ev = arr(c, EVENTS);
        for (int j = 0; j < ev.length(); j++) {
            if (same(ev.optJSONObject(j), item.optString("cid"), item.optLong("dt"))) return true;
        }
        return false;
    }

    /** Doses done in the app: take their notifications and full-screen alerts away. JSON [[cid, dt], …] */
    static synchronized void dismiss(Context c, String json) {
        try {
            JSONArray a = new JSONArray(json);
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            JSONArray act = arr(c, ACTIVE), keep = new JSONArray();
            for (int i = 0; i < act.length(); i++) {
                JSONObject o = act.optJSONObject(i);
                boolean gone = false;
                for (int j = 0; j < a.length(); j++) {
                    JSONArray p = a.optJSONArray(j);
                    if (p != null && same(o, p.optString(0), p.optLong(1))) { gone = true; break; }
                }
                if (gone) { if (nm != null) nm.cancel(notifId(o)); } else keep.put(o);
            }
            put(c, ACTIVE, keep);
            if (keep.length() == 0) DoseAlertActivity.closeIfOpen();
            MedWidget.update(c);
        } catch (Exception ignored) { }
    }

    /** Hands over (and forgets) what was done from notifications: [{cid, dt, s, at, to}]. */
    static synchronized String pullTaken(Context c) {
        String s = prefs(c).getString(EVENTS, "[]");
        put(c, EVENTS, new JSONArray());
        return s;
    }

    // ---------------------------------------------------------------- answers

    private static void addEvent(Context c, JSONObject e) {
        JSONArray a = arr(c, EVENTS), keep = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (!same(o, e.optString("cid"), e.optLong("dt"))) keep.put(o);
        }
        keep.put(e);
        put(c, EVENTS, keep);
    }

    /** Marks a dose as taken (from the notification or the full-screen alert). */
    static synchronized void taken(Context c, JSONObject item) {
        answer(c, item, "taken", null);
    }

    /** Marks a dose as skipped, with the reason the person chose (from the full-screen alert). */
    static synchronized void skipped(Context c, JSONObject item, String why) {
        answer(c, item, "skipped", why);
    }

    private static void answer(Context c, JSONObject item, String s, String why) {
        if (item == null) return;
        String cid = item.optString("cid");
        long dt = item.optLong("dt", 0);
        clear(c, item);
        if (cid.isEmpty() || dt <= 0) return;
        try {
            JSONObject e = new JSONObject().put("cid", cid).put("dt", dt).put("s", s).put("at", System.currentTimeMillis());
            if (why != null && !why.trim().isEmpty()) e.put("why", why.trim());
            addEvent(c, e);
            // forget a pending "later" reminder for the same dose
            JSONArray a = arr(c, KEY), keep = new JSONArray();
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (!same(o, cid, dt)) keep.put(o);
            }
            put(c, KEY, keep);
            scheduleNext(c);
        } catch (Exception ignored) { }
        MedWidget.update(c);
    }

    /** Shows the same reminder again at {@code to} (snooze, or "remind me later"). */
    static synchronized void later(Context c, JSONObject item, long to) {
        if (item == null) return;
        clear(c, item);
        try {
            JSONObject o = new JSONObject(item.toString());
            o.put("t", to);
            o.remove("rep");
            if ("miss".equals(o.optString("k"))) o.put("k", "full");
            String base = isDose(o) ? "d-" + o.optString("cid") + "-" + o.optLong("dt") : o.optString("id");
            o.put("id", base + "-l");
            JSONArray a = arr(c, KEY), keep = new JSONArray();
            for (int i = 0; i < a.length(); i++) {
                JSONObject x = a.optJSONObject(i);
                if (x == null) continue;
                if (o.optString("id").equals(x.optString("id"))) continue;
                if (isDose(o) && same(x, o.optString("cid"), o.optLong("dt"))) continue;
                keep.put(x);
            }
            keep.put(o);
            put(c, KEY, keep);
            if (isDose(o)) {
                addEvent(c, new JSONObject().put("cid", o.optString("cid")).put("dt", o.optLong("dt"))
                        .put("s", "later").put("to", to).put("at", System.currentTimeMillis()).put("item", o));
            }
            scheduleNext(c);
        } catch (Exception ignored) { }
        MedWidget.update(c);
    }

    static int snoozeMin(JSONObject item) {
        int m = item == null ? 10 : item.optInt("sz", 10);
        return m > 0 ? m : 10;
    }

    /** Takes a reminder off the screen: its notification and its place in the full-screen alert. */
    static synchronized void clear(Context c, JSONObject item) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(notifId(item));
        JSONArray a = arr(c, ACTIVE), keep = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            boolean match = isDose(item) ? same(o, item.optString("cid"), item.optLong("dt"))
                    : item.optString("id").equals(o.optString("id"));
            if (!match) keep.put(o);
        }
        put(c, ACTIVE, keep);
    }

    /** Reminders that are showing and still waiting for an answer, oldest first. */
    static synchronized JSONArray active(Context c) {
        return arr(c, ACTIVE);
    }

    private static void addActive(Context c, JSONObject item) {
        JSONArray a = arr(c, ACTIVE), keep = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            boolean match = isDose(item) ? same(o, item.optString("cid"), item.optLong("dt"))
                    : item.optString("id").equals(o.optString("id"));
            if (!match) keep.put(o);
        }
        keep.put(item);
        // never keep more than 30 waiting
        JSONArray cut = new JSONArray();
        for (int i = Math.max(0, keep.length() - 30); i < keep.length(); i++) cut.put(keep.opt(i));
        put(c, ACTIVE, cut);
    }

    // ---------------------------------------------------------------- scheduling

    private static PendingIntent alarmIntent(Context c) {
        Intent i = new Intent(c, AlarmReceiver.class);
        return PendingIntent.getBroadcast(c, 4242, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static PendingIntent openApp(Context c) {
        Intent i = new Intent(c, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(c, 4243, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static PendingIntent openAlert(Context c, JSONObject o, String mode) {
        Intent i = new Intent(c, DoseAlertActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_USER_ACTION);
        i.putExtra("mode", mode);
        i.putExtra("item", o.toString());
        int code = (mode + notifId(o)).hashCode();
        return PendingIntent.getActivity(c, code, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static PendingIntent action(Context c, String act, JSONObject o) {
        Intent i = new Intent(c, ActionReceiver.class);
        i.putExtra("act", act);
        i.putExtra("item", o.toString());
        int code = (act + notifId(o)).hashCode();
        return PendingIntent.getBroadcast(c, code, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static synchronized void scheduleNext(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent pi = alarmIntent(c);
        am.cancel(pi);
        long now = System.currentTimeMillis();
        long best = Long.MAX_VALUE;
        boolean loud = false;
        JSONArray a = arr(c, KEY);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            long t = o.optLong("t", 0);
            if (t > 0 && t < best) {
                best = t;
                String k = o.optString("k");
                loud = "full".equals(k) || "alarm".equals(k);
            }
        }
        if (best == Long.MAX_VALUE) return;
        if (best < now + 1000) best = now + 1000;
        try {
            if (loud) {
                am.setAlarmClock(new AlarmManager.AlarmClockInfo(best, openApp(c)), pi);
            } else if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, best, pi);
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, best, pi);
            }
        } catch (SecurityException e) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, best, pi);
        }
    }

    /** Shows everything that is due, drops it from the plan, and schedules the next one. */
    static synchronized void fire(Context c) {
        long now = System.currentTimeMillis();
        JSONArray a = arr(c, KEY);
        JSONArray keep = new JSONArray(), again = new JSONArray();
        boolean full = false;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            long t = o.optLong("t", 0);
            if (t <= now + 30000) {
                if (now - t > 2 * 3600000L) continue; // skip very old ones after the phone was off
                String k = o.optString("k");
                int rep = o.optInt("rep", 0);
                if (rep > 0 && !isActive(c, o)) continue;              // answered meanwhile
                if ("miss".equals(k) && (answered(c, o) || laterPlanned(a, o))) continue;
                show(c, o);
                if ("full".equals(k) || "alarm".equals(k)) full = true;
                // remind again while it is not answered
                int rp = o.optInt("rp", 0);
                if (isDose(o) && rp > 0 && rep < 3 && ("full".equals(k) || "alarm".equals(k))) {
                    try {
                        JSONObject r = new JSONObject(o.toString());
                        r.put("t", now + rp * 60000L).put("rep", rep + 1).put("id", "d-" + o.optString("cid") + "-" + o.optLong("dt") + "-r");
                        again.put(r);
                    } catch (Exception ignored) { }
                }
            } else {
                keep.put(o);
            }
        }
        for (int i = 0; i < again.length(); i++) keep.put(again.opt(i));
        put(c, KEY, keep);
        scheduleNext(c);
        MedWidget.update(c);
        // With "Display over other apps" allowed, the alert covers the screen even while the phone is in use.
        if (full && Build.VERSION.SDK_INT >= 23 && Settings.canDrawOverlays(c)) {
            try {
                Intent i = new Intent(c, DoseAlertActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_USER_ACTION);
                c.startActivity(i);
            } catch (Exception ignored) { }
        }
    }

    /** A dose put off to later still has its reminder in the plan: don't call it missed yet. */
    private static boolean laterPlanned(JSONArray plan, JSONObject miss) {
        for (int i = 0; i < plan.length(); i++) {
            JSONObject o = plan.optJSONObject(i);
            if (o != null && o != miss && !"miss".equals(o.optString("k")) && same(o, miss.optString("cid"), miss.optLong("dt"))
                    && o.optLong("t", 0) > System.currentTimeMillis() + 30000) return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- notifications

    private static void ensureChannels(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel r = new NotificationChannel(CH_REMIND, MKLang.L(c, "Other reminders", "تذكيرات تانية"), NotificationManager.IMPORTANCE_HIGH);
        r.setDescription(MKLang.L(c, "Running low on stock and end of a course", "المخزون قرّب يخلص ونهاية الكورس"));
        r.enableVibration(true);
        nm.createNotificationChannel(r);

        NotificationChannel f = new NotificationChannel(CH_FULL, MKLang.L(c, "Dose alerts (full screen)", "تنبيهات الجرعات (شاشة كاملة)"), NotificationManager.IMPORTANCE_HIGH);
        f.setDescription(MKLang.L(c, "Fills the screen with one short tone and stays until you answer", "بيملا الشاشة بنغمة قصيرة ويفضل لحد ما ترد"));
        Uri tone = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
        f.setSound(tone, new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build());
        f.enableVibration(true);
        f.setVibrationPattern(new long[]{0, 350, 200, 350});
        f.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        f.setBypassDnd(false);
        nm.createNotificationChannel(f);

        NotificationChannel q = new NotificationChannel(CH_QUIET, MKLang.L(c, "Dose reminders in quiet hours", "تذكيرات الجرعات في ساعات الهدوء"), NotificationManager.IMPORTANCE_LOW);
        q.setDescription(MKLang.L(c, "Silent reminders during your quiet hours", "تذكيرات من غير صوت في ساعات الهدوء"));
        q.setSound(null, null);
        q.enableVibration(false);
        nm.createNotificationChannel(q);

        NotificationChannel ms = new NotificationChannel(CH_MISS, MKLang.L(c, "Missed doses", "جرعات فاتت"), NotificationManager.IMPORTANCE_HIGH);
        ms.setDescription(MKLang.L(c, "When a dose wasn't answered", "لما محدش يرد على جرعة"));
        ms.enableVibration(true);
        nm.createNotificationChannel(ms);

        Uri sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
        if (sound == null) sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
        NotificationChannel al = new NotificationChannel(CH_ALARM, MKLang.L(c, "Dose alarms (loud)", "منبّهات الجرعات (عالية)"), NotificationManager.IMPORTANCE_HIGH);
        al.setDescription(MKLang.L(c, "Rings like an alarm until you answer it", "بيرن زي المنبّه لحد ما ترد"));
        al.setSound(sound, new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build());
        al.enableVibration(true);
        al.setVibrationPattern(new long[]{0, 600, 400, 600, 400, 600});
        al.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(al);
    }

    @SuppressWarnings("deprecation")
    private static void show(Context c, JSONObject o) {
        try {
            ensureChannels(c);
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            String k = o.optString("k", "remind");
            boolean full = "full".equals(k), alarm = "alarm".equals(k), quiet = "quiet".equals(k), miss = "miss".equals(k), dose = isDose(o);
            String title = o.optString("title", MKLang.L(c, "Medicine", "الدوا"));
            String text = o.optString("text", "");
            Notification.Builder b;
            if (Build.VERSION.SDK_INT >= 26) b = new Notification.Builder(c, full ? CH_FULL : alarm ? CH_ALARM : quiet ? CH_QUIET : miss ? CH_MISS : CH_REMIND);
            else b = new Notification.Builder(c);
            b.setSmallIcon(R.drawable.ic_stat_pill)
                    .setColor(0xFF0D3B8C)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text))
                    .setWhen(System.currentTimeMillis())
                    .setShowWhen(true);
            Icon ic = Icon.createWithResource(c, R.drawable.ic_stat_pill);
            if (miss) {
                b.addAction(new Notification.Action.Builder(ic, MKLang.L(c, "✓ Taken", "✓ اتاخدت"), action(c, "taken", o)).build());
                b.addAction(new Notification.Action.Builder(ic, MKLang.L(c, "Later…", "بعدين…"), openAlert(c, o, "later")).build());
                String wa = o.optString("wa").replaceAll("[^0-9]", "");
                if (!wa.isEmpty()) {
                    Intent w = new Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/" + wa + "?text=" + Uri.encode(o.optString("wamsg"))));
                    w.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    PendingIntent wp = PendingIntent.getActivity(c, ("wa" + notifId(o)).hashCode(), w, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                    b.addAction(new Notification.Action.Builder(ic, o.optString("waname", "WhatsApp").isEmpty() ? "WhatsApp" : "WhatsApp " + o.optString("waname"), wp).build());
                }
                b.setCategory(Notification.CATEGORY_REMINDER).setContentIntent(openApp(c)).setAutoCancel(true).setColor(0xFFDC2626);
                if (Build.VERSION.SDK_INT < 26) { b.setPriority(Notification.PRIORITY_HIGH); b.setDefaults(Notification.DEFAULT_ALL); }
                nm.notify(notifId(o), b.build());
                return;
            }
            if (dose) {
                b.addAction(new Notification.Action.Builder(ic, MKLang.L(c, "Snooze " + snoozeMin(o) + " min", "غفوة " + snoozeMin(o) + " دقيقة"), action(c, "snooze", o)).build());
                b.addAction(new Notification.Action.Builder(ic, MKLang.L(c, "✓ Taken", "✓ اتاخدت"), action(c, "taken", o)).build());
                b.addAction(new Notification.Action.Builder(ic, MKLang.L(c, "Later…", "بعدين…"), openAlert(c, o, "later")).build());
            }
            if (quiet) {
                addActive(c, o);
                b.setCategory(Notification.CATEGORY_REMINDER)
                        .setContentIntent(openAlert(c, o, "show"))
                        .setOngoing(true)
                        .setAutoCancel(false);
                if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_LOW);
            } else if (full || alarm) {
                if (o.optInt("rep", 0) > 0) nm.cancel(notifId(o)); // a repeat sounds again
                addActive(c, o);
                b.setCategory(Notification.CATEGORY_ALARM)
                        .setFullScreenIntent(openAlert(c, o, "show"), true)
                        .setContentIntent(openAlert(c, o, "show"))
                        .setOngoing(true)       // stays until answered
                        .setAutoCancel(false)
                        .setOnlyAlertOnce(true)
                        .setVisibility(Notification.VISIBILITY_PUBLIC);
                if (!dose) b.addAction(new Notification.Action.Builder(ic, MKLang.L(c, "OK", "تمام"), action(c, "ok", o)).build());
                if (Build.VERSION.SDK_INT < 26) {
                    b.setPriority(Notification.PRIORITY_MAX);
                    if (alarm) {
                        b.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), AudioManager.STREAM_ALARM);
                        b.setVibrate(new long[]{0, 600, 400, 600, 400, 600});
                    } else {
                        b.setDefaults(Notification.DEFAULT_SOUND);
                        b.setVibrate(new long[]{0, 350, 200, 350});
                    }
                }
            } else {
                b.setCategory(Notification.CATEGORY_REMINDER).setContentIntent(openApp(c)).setAutoCancel(true);
                if (Build.VERSION.SDK_INT < 26) {
                    b.setPriority(Notification.PRIORITY_HIGH);
                    b.setDefaults(Notification.DEFAULT_ALL);
                }
            }
            Notification n = b.build();
            if (alarm) n.flags |= Notification.FLAG_INSISTENT; // keep ringing until answered
            if (full || alarm || quiet) n.flags |= Notification.FLAG_NO_CLEAR;
            nm.notify(notifId(o), n);
        } catch (Exception ignored) {
            // notifications may be switched off by the user
        }
    }

    /** True when the phone lets this app show full-screen alerts (Android 14 can switch it off). */
    static boolean canFullScreen(Context c) {
        if (Build.VERSION.SDK_INT < 34) return true;
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        return nm == null || nm.canUseFullScreenIntent();
    }
}

package com.mina.medicine;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.text.format.DateFormat;
import android.view.View;
import android.widget.RemoteViews;
import java.util.Calendar;
import java.util.Date;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Home-screen widget: the dose that is due now (with a "Taken" button) or the next one.
 * The page sends the coming doses with Android.setWidget({list:[{cid, dt, w, name, amt}]});
 * what was done from notifications is applied here so the widget is right even before the app is opened.
 */
public class MedWidget extends AppWidgetProvider {
    private static final long HOUR = 3600000L;

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        update(c);
    }

    static void update(Context c) {
        try {
            AppWidgetManager m = AppWidgetManager.getInstance(c);
            int[] ids = m.getAppWidgetIds(new ComponentName(c, MedWidget.class));
            if (ids == null || ids.length == 0) return;
            m.updateAppWidget(ids, build(c));
        } catch (Exception ignored) { }
    }

    private static RemoteViews build(Context c) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_dose);
        Intent open = new Intent(c, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        v.setOnClickPendingIntent(R.id.w_root, PendingIntent.getActivity(c, 5101, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));

        long now = System.currentTimeMillis();
        JSONArray list = new JSONArray(), ev = Reminders.events(c);
        try { list = new JSONObject(Reminders.widgetData(c)).optJSONArray("list"); } catch (Exception ignored) { }
        if (list == null) list = new JSONArray();

        JSONObject due = null, next = null;
        int dueCount = 0;
        for (int i = 0; i < list.length(); i++) {
            JSONObject o = list.optJSONObject(i);
            if (o == null) continue;
            long w = o.optLong("w", o.optLong("dt"));
            boolean done = false;
            for (int j = 0; j < ev.length(); j++) {
                JSONObject e = ev.optJSONObject(j);
                if (e != null && e.optString("cid").equals(o.optString("cid")) && e.optLong("dt") == o.optLong("dt")) {
                    if ("taken".equals(e.optString("s")) || "skipped".equals(e.optString("s"))) done = true;
                    else w = e.optLong("to", w);
                }
            }
            if (done) continue;
            try { o = new JSONObject(o.toString()).put("w", w); } catch (Exception ignored) { }
            if (w <= now + 60000 && now - w <= 3 * HOUR) {
                dueCount++;
                if (due == null) due = o;
            } else if (w > now && (next == null || w < next.optLong("w"))) {
                next = o;
            }
        }

        if (due != null) {
            v.setTextViewText(R.id.w_head, MKLang.L(c, "💊 DUE NOW", "💊 ميعادها دلوقتي"));
            v.setTextViewText(R.id.w_name, due.optString("name"));
            v.setTextViewText(R.id.w_when, due.optString("amt") + " · " + time(c, due.optLong("w")));
            v.setTextViewText(R.id.w_more, dueCount > 1 ? MKLang.L(c, "+" + (dueCount - 1) + " more due", "+" + (dueCount - 1) + " كمان ميعادهم دلوقتي") : (next != null ? MKLang.L(c, "Then ", "وبعدها ") + next.optString("name") + " " + when(c, next.optLong("w")) : ""));
            v.setViewVisibility(R.id.w_taken, View.VISIBLE);
            Intent t = new Intent(c, ActionReceiver.class);
            t.putExtra("act", "taken");
            try {
                t.putExtra("item", new JSONObject().put("cid", due.optString("cid")).put("dt", due.optLong("dt")).toString());
            } catch (Exception ignored) { }
            v.setOnClickPendingIntent(R.id.w_taken, PendingIntent.getBroadcast(c, 5102, t, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        } else if (next != null) {
            v.setTextViewText(R.id.w_head, MKLang.L(c, "💊 NEXT DOSE", "💊 الجرعة الجاية"));
            v.setTextViewText(R.id.w_name, next.optString("name"));
            v.setTextViewText(R.id.w_when, next.optString("amt") + " · " + when(c, next.optLong("w")));
            v.setTextViewText(R.id.w_more, "");
            v.setViewVisibility(R.id.w_taken, View.GONE);
        } else {
            v.setTextViewText(R.id.w_head, MKLang.L(c, "💊 MEDICINE", "💊 الدوا"));
            v.setTextViewText(R.id.w_name, MKLang.L(c, "No doses coming up", "مفيش جرعات جاية"));
            v.setTextViewText(R.id.w_when, MKLang.L(c, "Tap to open the app", "دوس عشان تفتح التطبيق"));
            v.setTextViewText(R.id.w_more, "");
            v.setViewVisibility(R.id.w_taken, View.GONE);
        }
        return v;
    }

    private static String time(Context c, long t) {
        return DateFormat.getTimeFormat(c).format(new Date(t));
    }

    private static String when(Context c, long t) {
        Calendar a = Calendar.getInstance(), b = Calendar.getInstance();
        b.setTimeInMillis(t);
        int d = (b.get(Calendar.YEAR) - a.get(Calendar.YEAR)) * 400 + b.get(Calendar.DAY_OF_YEAR) - a.get(Calendar.DAY_OF_YEAR);
        String day = d == 0 ? MKLang.L(c, "today", "النهارده") : d == 1 ? MKLang.L(c, "tomorrow", "بكرة") : DateFormat.format("EEE d MMM", b).toString();
        return day + " " + time(c, t);
    }
}

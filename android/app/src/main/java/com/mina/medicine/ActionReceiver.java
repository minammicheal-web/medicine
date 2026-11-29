package com.mina.medicine;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import org.json.JSONObject;

/** Handles the "Taken", "Snooze" and "OK" buttons on a reminder notification. */
public class ActionReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        String act = i.getStringExtra("act");
        JSONObject item;
        try {
            item = new JSONObject(i.getStringExtra("item"));
        } catch (Exception e) {
            return;
        }
        if ("taken".equals(act)) Reminders.taken(c, item);
        else if ("snooze".equals(act)) Reminders.later(c, item, System.currentTimeMillis() + Reminders.snoozeMin(item) * 60000L);
        else Reminders.clear(c, item);
        MedWidget.update(c);
        DoseAlertActivity.refreshIfOpen();
    }
}

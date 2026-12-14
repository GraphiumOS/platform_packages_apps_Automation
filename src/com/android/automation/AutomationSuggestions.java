package com.android.automation;

import android.app.automation.AutomationActionSpec;
import android.app.automation.AutomationRule;
import android.app.automation.AutomationTriggerSpec;
import android.app.automation.AutomationTypes;
import android.os.Bundle;

import java.util.ArrayList;
import java.util.List;

/** Ready-made rules shown on the home screen. Tapping one opens the editor pre-filled. */
final class AutomationSuggestions {
    private AutomationSuggestions() {}

    static final class Suggestion {
        final String title;
        final String description;
        final String category;
        final String iconType;
        final AutomationRule rule;

        Suggestion(String title, String description, String category,
                AutomationTriggerSpec trigger, AutomationActionSpec action) {
            this.title = title;
            this.description = description;
            this.category = category;
            this.iconType = action.type;
            AutomationRule r = new AutomationRule();
            r.name = title;
            r.triggers.add(trigger);
            r.actions.add(action);
            this.rule = r;
        }
    }

    private static Bundle b(Object... kv) {
        Bundle out = new Bundle();
        for (int i = 0; i < kv.length; i += 2) {
            Object v = kv[i + 1];
            if (v instanceof Integer) out.putInt((String) kv[i], (Integer) v);
            else if (v instanceof Boolean) out.putBoolean((String) kv[i], (Boolean) v);
            else out.putString((String) kv[i], String.valueOf(v));
        }
        return out;
    }

    private static AutomationTriggerSpec t(String type, Bundle params) {
        return new AutomationTriggerSpec(type, params);
    }

    private static AutomationActionSpec a(String type, Bundle params) {
        return new AutomationActionSpec(type, params, 0);
    }

    static List<Suggestion> all() {
        List<Suggestion> list = new ArrayList<>();
        list.add(new Suggestion("Bedtime Dim Screen",
                "Dim the screen to 15% when dark mode turns on", "Display",
                t(AutomationTypes.TRIGGER_DARK_MODE, b("state", 1)),
                a(AutomationTypes.ACTION_BRIGHTNESS, b("percent", 15))));
        list.add(new Suggestion("Battery Power Guard",
                "Turn on battery saver when the battery drops to 20%", "Power",
                t(AutomationTypes.TRIGGER_BATTERY, b("event", 0, "levelBelow", 20)),
                a(AutomationTypes.ACTION_BATTERY_SAVER, b("enabled", true))));
        list.add(new Suggestion("Earphones Safe Volume",
                "Set media volume to 30% when earphones are plugged in", "Audio",
                t(AutomationTypes.TRIGGER_HEADSET, b("state", 1)),
                a(AutomationTypes.ACTION_VOLUME, b("stream", 0, "percent", 30))));
        list.add(new Suggestion("Silent Meeting Mode",
                "Silence the ringer when connected to your office Wi-Fi", "Ringer",
                t(AutomationTypes.TRIGGER_WIFI, b("state", 1, "ssid", "")),
                a(AutomationTypes.ACTION_RINGER_MODE, b("mode", 0))));
        list.add(new Suggestion("Desk Dock",
                "Open Settings when charging starts", "Apps",
                t(AutomationTypes.TRIGGER_BATTERY, b("event", 1)),
                a(AutomationTypes.ACTION_LAUNCH_APP, b("package", "com.android.settings"))));
        list.add(new Suggestion("Quiet Nights",
                "Turn on Do Not Disturb at 22:00 every day", "Time",
                t(AutomationTypes.TRIGGER_TIME, b("at", 22 * 60, "daysMask", 127)),
                a(AutomationTypes.ACTION_DND, b("mode", 1))));
        list.add(new Suggestion("Wi-Fi Off When Away",
                "Turn Wi-Fi off when it disconnects, to save battery", "Network",
                t(AutomationTypes.TRIGGER_WIFI, b("state", 2, "ssid", "")),
                a(AutomationTypes.ACTION_WIFI, b("enabled", false))));
        list.add(new Suggestion("Car Audio Boost",
                "Raise media volume to 70% when a Bluetooth device connects", "Bluetooth",
                t(AutomationTypes.TRIGGER_BLUETOOTH, b("state", 1, "address", "")),
                a(AutomationTypes.ACTION_VOLUME, b("stream", 0, "percent", 70))));
        return list;
    }
}

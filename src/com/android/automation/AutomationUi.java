package com.android.automation;

import android.content.Context;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import java.util.Locale;

/** Small shared helpers: insets, icons and badges. */
final class AutomationUi {
    private AutomationUi() {}

    static int dp(Context c, int v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static void toast(Context c, String msg) {
        Toast.makeText(c, msg, Toast.LENGTH_LONG).show();
    }

    /** Pads the root view so content stays clear of the status bar, navigation bar and keyboard. */
    static void applyInsets(View root) {
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
    }

    /** Icon for a trigger / condition / action type string. */
    static int iconFor(String type) {
        String t = type == null ? "" : type;
        if (t.contains("hotspot") || t.contains("mobile_data") || t.contains("network_type")) {
            return R.drawable.ic_signal;
        }
        if (t.contains("alarm") && !t.contains("airplane")) return R.drawable.ic_time;
        if (t.contains("wifi")) return R.drawable.ic_wifi;
        if (t.contains("bluetooth")) return R.drawable.ic_bluetooth;
        if (t.contains("airplane")) return R.drawable.ic_airplane;
        if (t.contains("battery") || t.contains("charging")) return R.drawable.ic_battery;
        if (t.contains("flashlight")) return R.drawable.ic_flashlight;
        if (t.contains("sms")) return R.drawable.ic_sms;
        if (t.contains("call")) return R.drawable.ic_phone;
        if (t.contains("volume") || t.contains("ringer") || t.contains("dnd") || t.contains("media")
                || t.contains("headset") || t.contains("vibrate")) {
            return R.drawable.ic_volume;
        }
        if (t.contains("time") || t.contains("day_of_week")) return R.drawable.ic_time;
        if (t.contains("location")) return R.drawable.ic_location;
        if (t.contains("app") || t.contains("package") || t.contains("broadcast")
                || t.contains("notification")) {
            return R.drawable.ic_app;
        }
        if (t.contains("screen") || t.contains("brightness") || t.contains("dark")
                || t.contains("rotate") || t.contains("locked") || t.contains("boot")) {
            return R.drawable.ic_display;
        }
        return R.drawable.ic_bolt;
    }

    /** Colors a badge as one of the section styles. */
    static void styleBadge(TextView badge, int section) {
        int bg, fg;
        switch (section) {
            case AutomationRuleViewModel.TARGET_ALLOW:
                bg = R.drawable.bg_badge_cond; fg = R.color.badge_cond_text; break;
            case AutomationRuleViewModel.TARGET_RESTRICT:
                bg = R.drawable.bg_badge_not; fg = R.color.badge_not_text; break;
            case AutomationRuleViewModel.TARGET_ACTION:
                bg = R.drawable.bg_badge_then; fg = R.color.badge_then_text; break;
            default:
                bg = R.drawable.bg_badge_if; fg = R.color.badge_if_text;
        }
        badge.setBackgroundResource(bg);
        badge.setTextColor(badge.getContext().getColor(fg));
    }

    static String upper(String s) {
        return s == null ? "" : s.toUpperCase(Locale.getDefault());
    }
}

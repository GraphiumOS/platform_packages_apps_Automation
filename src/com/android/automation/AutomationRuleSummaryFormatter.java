package com.android.automation;

import android.app.automation.AutomationActionSpec;
import android.app.automation.AutomationConditionGroup;
import android.app.automation.AutomationConditionSpec;
import android.app.automation.AutomationParamDescriptor;
import android.app.automation.AutomationParams;
import android.app.automation.AutomationRule;
import android.app.automation.AutomationTriggerSpec;
import android.app.automation.AutomationTypeDescriptor;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Turns specs and rules into readable text using the type descriptors. */
public final class AutomationRuleSummaryFormatter {
    private static final String[] DAYS = {"Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"};

    private AutomationRuleSummaryFormatter() {}

    /** Label of a type, e.g. "Battery saver turns on/off". */
    public static String title(AutomationClient client, String type) {
        AutomationTypeDescriptor d = client.getDescriptor(type);
        return d == null ? type : d.label;
    }

    /** The chosen parameter values, e.g. "Turned on · 20%". Empty when there are none. */
    public static String params(Context ctx, AutomationClient client, String type, Bundle params) {
        AutomationTypeDescriptor d = client.getDescriptor(type);
        if (d == null || params == null) return "";
        List<String> parts = new ArrayList<>();
        for (AutomationParamDescriptor p : d.params) {
            if (!params.containsKey(p.name)) continue;
            String v = value(ctx, p, params);
            if (v != null && !v.isEmpty()) parts.add(v);
        }
        return join(parts, " · ");
    }

    private static String value(Context ctx, AutomationParamDescriptor p, Bundle params) {
        switch (p.kind) {
            case AutomationParamDescriptor.KIND_BOOLEAN:
                return onOffLabel(p.label, AutomationParams.getBoolean(params, p.name, true));
            case AutomationParamDescriptor.KIND_ENUM: {
                int i = AutomationParams.getInt(params, p.name, 0);
                return (i >= 0 && i < p.options.length) ? p.options[i] : String.valueOf(i);
            }
            case AutomationParamDescriptor.KIND_MINUTES: {
                int m = AutomationParams.getInt(params, p.name, 0);
                return String.format(Locale.getDefault(), "%02d:%02d", m / 60, m % 60);
            }
            case AutomationParamDescriptor.KIND_INT: {
                int v = AutomationParams.getInt(params, p.name, 0);
                if ("daysMask".equals(p.name)) return days(v);
                if (p.name.toLowerCase(Locale.ROOT).contains("percent")
                        || p.name.equals("levelBelow") || p.name.equals("levelAbove")) {
                    return v + "%";
                }
                if (p.name.endsWith("Ms")) return v + " ms";
                return p.label + ": " + v;
            }
            default: {
                String s = AutomationParams.getString(params, p.name, "").trim();
                if (s.isEmpty()) return null;
                if ("package".equals(p.name)) return appLabel(ctx, s);
                if ("password".equals(p.name)) return "Password set";
                return s;
            }
        }
    }

    /**
     * The label of an on/off switch for its state: "Turn on" reads "Turn off" when off,
     * "Auto-rotate on" reads "Auto-rotate off". Other labels are kept, with the state after them.
     */
    static String onOffLabel(String label, boolean on) {
        if (label.endsWith(" on")) {
            return on ? label : label.substring(0, label.length() - 2) + "off";
        }
        return label + ": " + (on ? "Yes" : "No");
    }

    static String days(int mask) {
        if ((mask & 127) == 127) return "Every day";
        if ((mask & 127) == 0b0111110) return "Weekdays";
        if ((mask & 127) == 0b1000001) return "Weekends";
        List<String> out = new ArrayList<>();
        for (int i = 0; i < 7; i++) if ((mask & (1 << i)) != 0) out.add(DAYS[i]);
        return join(out, ", ");
    }

    static String appLabel(Context ctx, String pkg) {
        try {
            PackageManager pm = ctx.getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            return pm.getApplicationLabel(ai).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    /** Title plus values, e.g. "Battery (Level drops to value · 20%)". */
    public static String describe(Context ctx, AutomationClient client, String type, Bundle params) {
        String p = params(ctx, client, type, params);
        return p.isEmpty() ? title(client, type) : title(client, type) + " (" + p + ")";
    }

    /** "Once", "Until 12 Dec 2026", "5 Dec 2026 to 12 Dec 2026"; empty for a rule that runs forever. */
    public static String schedule(Context ctx, AutomationRule r) {
        if (r.scheduleMode == AutomationRule.SCHEDULE_ONCE) return "Once";
        if (r.scheduleMode != AutomationRule.SCHEDULE_DATE_RANGE) return "";
        java.text.DateFormat f = android.text.format.DateFormat.getMediumDateFormat(ctx);
        String from = r.validFromMillis > 0 ? f.format(new java.util.Date(r.validFromMillis)) : null;
        String until = r.validUntilMillis > 0 ? f.format(new java.util.Date(r.validUntilMillis)) : null;
        if (from != null && until != null) return from + " to " + until;
        return from != null ? "From " + from : "Until " + until;
    }

    /** One-line card text: "IF: a or b ➔ THEN: x, y". */
    public static String shortSummary(Context ctx, AutomationClient client, AutomationRule r) {
        List<String> t = new ArrayList<>();
        for (AutomationTriggerSpec s : r.triggers) t.add(describe(ctx, client, s.type, s.params));
        List<String> a = new ArrayList<>();
        for (AutomationActionSpec s : r.actions) a.add(describe(ctx, client, s.type, s.params));
        String join = r.triggerMode == AutomationRule.TRIGGER_MODE_ALL ? " and " : " or ";
        StringBuilder sb = new StringBuilder("IF: ").append(join(t, join));
        int conds = count(r.allowConditions) + count(r.restrictConditions);
        if (conds > 0) sb.append(" (+").append(conds).append(conds == 1 ? " condition)" : " conditions)");
        sb.append("  ➔  THEN: ").append(join(a, ", "));
        String sched = schedule(ctx, r);
        if (!sched.isEmpty()) sb.append("  ·  ").append(sched);
        return sb.toString();
    }

    private static int count(AutomationConditionGroup g) {
        return g == null ? 0 : g.countLeaves();
    }

    /** Text for a nested group that the editor shows read-only. */
    public static String group(Context ctx, AutomationClient client, AutomationConditionGroup g) {
        List<String> parts = new ArrayList<>();
        for (AutomationConditionSpec c : g.conditions) parts.add(describe(ctx, client, c.type, c.params));
        for (AutomationConditionGroup child : g.children) {
            if (!child.isEmpty()) parts.add("(" + group(ctx, client, child) + ")");
        }
        switch (g.operator) {
            case AutomationConditionGroup.OP_OR:  return join(parts, " or ");
            case AutomationConditionGroup.OP_NOT: return "none of [" + join(parts, ", ") + "]";
            default:                              return join(parts, " and ");
        }
    }

    static String join(List<String> items, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(items.get(i));
        }
        return sb.toString();
    }
}

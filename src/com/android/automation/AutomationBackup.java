package com.android.automation;

import android.app.automation.AutomationResult;
import android.app.automation.AutomationRule;
import android.os.Parcel;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Saves the automation rules to a JSON file and loads them again. Each rule is stored as its
 * parcel, so nothing is lost, with the name and on/off state next to it so the file can be read.
 * Loading adds the rules in the file; a rule that is already there is skipped.
 */
public final class AutomationBackup {
    private static final int FORMAT = 1;

    private AutomationBackup() {}

    public static final class Result {
        public int added;
        public int skipped;
        public int failed;
    }

    public static String export(List<AutomationRule> rules) throws JSONException {
        JSONArray arr = new JSONArray();
        for (AutomationRule r : rules) {
            arr.put(new JSONObject()
                    .put("name", r.name)
                    .put("enabled", r.enabled)
                    .put("data", toBase64(r)));
        }
        return new JSONObject()
                .put("format", FORMAT)
                .put("type", "graphium-automation-rules")
                .put("rules", arr)
                .toString(2);
    }

    public static Result importRules(AutomationClient client, String json) throws JSONException {
        JSONObject root = new JSONObject(json);
        if (root.optInt("format", -1) != FORMAT
                || !"graphium-automation-rules".equals(root.optString("type"))) {
            throw new JSONException("not an automation backup");
        }
        Set<String> existing = new HashSet<>();
        for (AutomationRule r : client.getRules()) existing.add(fingerprint(r));

        Result out = new Result();
        JSONArray arr = root.getJSONArray("rules");
        for (int i = 0; i < arr.length(); i++) {
            AutomationRule rule;
            try {
                rule = fromBase64(arr.getJSONObject(i).getString("data"));
            } catch (RuntimeException | JSONException e) {
                out.failed++;
                continue;
            }
            if (!existing.add(fingerprint(rule))) {
                out.skipped++;
                continue;
            }
            // the service gives the rule its own id and owner
            rule.id = 0;
            AutomationResult res = client.register(rule);
            if (res != null && res.success) out.added++; else out.failed++;
        }
        return out;
    }

    private static String toBase64(AutomationRule rule) {
        Parcel p = Parcel.obtain();
        try {
            rule.writeToParcel(p, 0);
            return Base64.encodeToString(p.marshall(), Base64.NO_WRAP);
        } finally {
            p.recycle();
        }
    }

    private static AutomationRule fromBase64(String data) {
        byte[] bytes = Base64.decode(data, Base64.NO_WRAP);
        Parcel p = Parcel.obtain();
        try {
            p.unmarshall(bytes, 0, bytes.length);
            p.setDataPosition(0);
            return AutomationRule.CREATOR.createFromParcel(p);
        } finally {
            p.recycle();
        }
    }

    /** The rule without the fields the service fills in, to spot a rule that is already there. */
    private static String fingerprint(AutomationRule rule) {
        AutomationRule copy = fromBase64(toBase64(rule));
        copy.id = 0;
        copy.ownerUid = 0;
        copy.ownerPackage = null;
        copy.createdTime = 0;
        return toBase64(copy);
    }
}

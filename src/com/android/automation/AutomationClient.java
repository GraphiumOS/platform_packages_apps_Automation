package com.android.automation;

import android.app.automation.AutomationManager;
import android.app.automation.AutomationResult;
import android.app.automation.AutomationRule;
import android.app.automation.AutomationTypeDescriptor;
import android.content.Context;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Thin wrapper over AutomationManager used by every screen.
 * Binder calls are small and local, so they are made directly from the UI thread.
 */
public class AutomationClient {
    private final AutomationManager mManager;
    private Map<String, AutomationTypeDescriptor> mTypes;

    public AutomationClient(Context context) {
        mManager = context.getSystemService(AutomationManager.class);
    }

    public boolean isAvailable() { return mManager != null; }

    public AutomationResult register(AutomationRule rule) { return mManager.registerRule(rule); }
    public AutomationResult update(AutomationRule rule) { return mManager.updateRule(rule); }
    public AutomationResult remove(int ruleId) { return mManager.removeRule(ruleId); }
    public AutomationResult setEnabled(int ruleId, boolean enabled) { return mManager.setRuleEnabled(ruleId, enabled); }
    public List<AutomationRule> getRules() { return mManager.getRules(); }
    public AutomationRule getRule(int ruleId) { return mManager.getRule(ruleId); }
    public List<String> getHistory(int ruleId) { return mManager.getRuleHistory(ruleId); }
    public void setPaused(boolean paused) { mManager.setGlobalPaused(paused); }
    public boolean isPaused() { return mManager.isGlobalPaused(); }

    private synchronized Map<String, AutomationTypeDescriptor> types() {
        if (mTypes == null) {
            mTypes = new HashMap<>();
            for (AutomationTypeDescriptor d : mManager.getAvailableTypes()) mTypes.put(d.type, d);
        }
        return mTypes;
    }

    /** Descriptors of one kind (AutomationTypeDescriptor.KIND_*), sorted by category then label. */
    public List<AutomationTypeDescriptor> getTypes(int kind) {
        List<AutomationTypeDescriptor> out = new ArrayList<>();
        for (AutomationTypeDescriptor d : types().values()) if (d.kind == kind) out.add(d);
        out.sort((a, b) -> {
            int c = a.category.compareToIgnoreCase(b.category);
            return c != 0 ? c : a.label.compareToIgnoreCase(b.label);
        });
        return out;
    }

    /** Descriptor of one type, or null if the service does not know it. */
    public AutomationTypeDescriptor getDescriptor(String type) {
        return types().get(type);
    }
}

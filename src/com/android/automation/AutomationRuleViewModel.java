package com.android.automation;

import android.app.automation.AutomationActionSpec;
import android.app.automation.AutomationConditionGroup;
import android.app.automation.AutomationConditionSpec;
import android.app.automation.AutomationRule;
import android.app.automation.AutomationTriggerSpec;
import android.os.Bundle;

import androidx.lifecycle.ViewModel;

import java.util.ArrayList;
import java.util.List;

/**
 * Holds the rule being created or edited, and turns it into an AutomationRule that is
 * registered with AutomationManager. Survives configuration changes.
 */
public class AutomationRuleViewModel extends ViewModel {
    /** Which list of the editor a picked type goes to. */
    public static final int TARGET_TRIGGER = 0;
    public static final int TARGET_ALLOW = 1;
    public static final int TARGET_RESTRICT = 2;
    public static final int TARGET_ACTION = 3;

    public boolean loaded;
    public int pendingTarget = TARGET_TRIGGER;

    public int editingRuleId = 0;          // 0 = new rule
    public boolean enabled = true;
    public String name = "";

    public List<AutomationTriggerSpec> triggers = new ArrayList<>();
    public int triggerMode = AutomationRule.TRIGGER_MODE_ANY;
    public int windowSeconds = 30;

    public AutomationConditionGroup allow = new AutomationConditionGroup(AutomationConditionGroup.OP_AND);
    public AutomationConditionGroup restrict = new AutomationConditionGroup(AutomationConditionGroup.OP_OR);

    public List<AutomationActionSpec> actions = new ArrayList<>();
    public int actionMode = AutomationRule.ACTION_MODE_SEQUENTIAL;
    public int failurePolicy = AutomationRule.ON_FAILURE_CONTINUE;
    public int cooldownSeconds = 0;

    public int scheduleMode = AutomationRule.SCHEDULE_FOREVER;
    public long validFrom;     // start of the first day (0 = none)
    public long validUntil;    // end of the last day (0 = none)

    /** Returns an error message, or null when the rule can be saved. */
    public String validate() {
        if (triggers.isEmpty()) return "Add at least one trigger (IF)";
        if (actions.isEmpty()) return "Add at least one action (THEN)";
        if (scheduleMode == AutomationRule.SCHEDULE_DATE_RANGE) {
            if (validFrom <= 0 && validUntil <= 0) return "Choose a start or an end date";
            if (validFrom > 0 && validUntil > 0 && validUntil < validFrom) {
                return "The end date is before the start date";
            }
        }
        return null;
    }

    public AutomationRule buildRule() {
        AutomationRule r = new AutomationRule();
        r.id = editingRuleId;
        r.name = name == null ? "" : name.trim();
        r.enabled = enabled;
        r.triggers = new ArrayList<>(triggers);
        r.triggerMode = triggerMode;
        r.triggerWindowMillis = windowSeconds * 1000L;
        r.allowConditions = allow;
        r.restrictConditions = restrict;
        r.actions = new ArrayList<>(actions);
        r.actionMode = actionMode;
        r.onActionFailure = failurePolicy;
        r.cooldownMillis = cooldownSeconds * 1000L;
        r.scheduleMode = scheduleMode;
        r.validFromMillis = scheduleMode == AutomationRule.SCHEDULE_DATE_RANGE ? validFrom : 0;
        r.validUntilMillis = scheduleMode == AutomationRule.SCHEDULE_DATE_RANGE ? validUntil : 0;
        return r;
    }

    public void loadFrom(AutomationRule r) {
        editingRuleId = r.id;
        enabled = r.enabled;
        name = r.name == null ? "" : r.name;
        triggers = new ArrayList<>();
        for (AutomationTriggerSpec t : r.triggers) {
            triggers.add(new AutomationTriggerSpec(t.type, new Bundle(t.params)));
        }
        triggerMode = r.triggerMode;
        windowSeconds = (int) (r.triggerWindowMillis / 1000L);
        allow = r.allowConditions != null ? r.allowConditions
                : new AutomationConditionGroup(AutomationConditionGroup.OP_AND);
        restrict = r.restrictConditions != null ? r.restrictConditions
                : new AutomationConditionGroup(AutomationConditionGroup.OP_OR);
        actions = new ArrayList<>();
        for (AutomationActionSpec a : r.actions) {
            actions.add(new AutomationActionSpec(a.type, new Bundle(a.params), a.delayMillis));
        }
        actionMode = r.actionMode;
        failurePolicy = r.onActionFailure;
        cooldownSeconds = (int) (r.cooldownMillis / 1000L);
        scheduleMode = r.scheduleMode;
        validFrom = r.validFromMillis;
        validUntil = r.validUntilMillis;
    }

    /** The condition list a target refers to (allow or restrict). */
    public List<AutomationConditionSpec> conditionsOf(int target) {
        return target == TARGET_RESTRICT ? restrict.conditions : allow.conditions;
    }
}

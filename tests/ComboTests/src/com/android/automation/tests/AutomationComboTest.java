package com.android.automation.tests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;

import android.app.Instrumentation;
import android.app.UiAutomation;
import android.app.UiModeManager;
import android.app.automation.AutomationActionSpec;
import android.app.automation.AutomationConditionGroup;
import android.app.automation.AutomationConditionSpec;
import android.app.automation.AutomationManager;
import android.app.automation.AutomationResult;
import android.app.automation.AutomationRule;
import android.app.automation.AutomationTriggerSpec;
import android.app.automation.AutomationTypes;
import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ResolveInfo;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.location.LocationManager;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.provider.Settings;
import android.telecom.TelecomManager;
import android.telephony.SmsManager;
import android.telephony.TelephonyManager;
import android.util.Log;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.FixMethodOrder;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.MethodSorters;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * Pre-production combination test for the Automation service.
 *
 * <p>Phase 1 registers every trigger x action pair that cannot feed back into its own
 * trigger ("non-loop" combos). The service allows {@link #MAX_RULES_PER_OWNER} rules per
 * owner, so combos are registered in batches of that size; each batch is registered
 * (disabled), then every rule in it is enabled alone, its trigger is fired for real, the
 * execution callback is awaited and the action's effect is read back from the device.
 * The batch is then removed and the left-over combos are registered as the next batch.
 *
 * <p>Phase 2 runs the left-over loop combos (action changes the state its own trigger
 * watches) one at a time and checks the service keeps them bounded.
 *
 * <p>Phase 3 runs every condition as both an "only if" and a "but not if" condition,
 * with the condition made true and false, using a side-effect-free broadcast action.
 *
 * <p>Results go to logcat (tag {@value #TAG}) and to a TSV report in this package's
 * external files dir. Run with run-combo-tests.sh, which passes the emulator console
 * token needed to fake incoming calls and SMS.
 *
 * <p>Instrumentation args (all optional): {@code console_token}, {@code console_port}
 * (default 5554), {@code triggers} / {@code actions} / {@code conditions} (comma lists of
 * type suffixes, e.g. "wifi_state,call"), {@code skip_time} (true to skip the slow
 * time-of-day trigger), {@code allow_foreign_rules} (true to run while other apps have
 * enabled rules).
 */
@RunWith(AndroidJUnit4.class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class AutomationComboTest {
    private static final String TAG = "AutomationComboTest";

    /** Must match AutomationRuleValidator.MAX_RULES_PER_OWNER. */
    private static final int MAX_RULES_PER_OWNER = 50;
    /** Must match AutomationCooldownTracker.MAX_RUNS_PER_MINUTE. */
    private static final int MAX_RUNS_PER_MINUTE = 10;

    private static final String PING_ACTION = "automation.combotest.PING";   // android.* / com.android.* are refused
    private static final String TEST_APP = "com.android.deskclock";
    private static final String PACKAGE_UNDER_TEST = "com.android.automation.tests.dummy";
    private static final String DUMMY_APK = "/data/local/tmp/AutomationComboDummyApp.apk";
    private static final String WIFI_SSID = "AndroidWifi";
    private static final double GEO_LAT = 37.4220;
    private static final double GEO_LNG = -122.0841;

    private static final long DEFAULT_TRIGGER_TIMEOUT_MS = 15_000;
    private static final long VERIFY_TIMEOUT_MS = 10_000;
    private static final long LOOP_OBSERVE_MS = 15_000;
    /** Makes rule names (and notification titles) unique per run. */
    private static final String RUN_ID = Long.toString(System.currentTimeMillis() % 1_000_000);

    // ------------------------------------------------------------------ model

    private interface Step { void run() throws Exception; }

    /** Returns null when the device is in the expected state, else what was seen. */
    private interface Check { String check() throws Exception; }

    private static final Step NOOP = () -> { };

    private static final class TriggerCase {
        final String type;
        Bundle params = new Bundle();
        Set<String> touches = new HashSet<>();
        Step prepare = NOOP;
        Step fire = NOOP;
        Step cleanup = NOOP;
        long timeoutMs = DEFAULT_TRIGGER_TIMEOUT_MS;
        long armDelayMs = 1_500;
        /** Non-null: params to write into the rule right before it is enabled. */
        java.util.function.Supplier<Bundle> paramsAtArm;
        /** Non-null: trigger cannot be produced in this environment. */
        String skipReason;

        TriggerCase(String type) { this.type = type; }
    }

    private static final class ActionCase {
        final String type;
        Function<String, Bundle> params = name -> new Bundle();
        Set<String> touches = new HashSet<>();
        Step prepare = NOOP;
        /** Null: only the execution result is checked. */
        Check verify;
        /** Like verify, for checks that need the combo (rule) name. */
        Function<String, Check> verifyFor;
        Step cleanup = NOOP;

        ActionCase(String type) { this.type = type; }
    }

    private static final class ConditionCase {
        final String type;
        Bundle paramsTrue = new Bundle();
        Bundle paramsFalse;           // null = same as paramsTrue
        Step makeTrue = NOOP;
        Step makeFalse = NOOP;
        Set<String> touches = new HashSet<>();
        String skipTrue;              // non-null: cannot make the condition true here
        String skipFalse;
        String trigger = AutomationTypes.TRIGGER_BRIGHTNESS;

        ConditionCase(String type) { this.type = type; }
    }

    private static final class Combo {
        final TriggerCase t;
        final ActionCase a;
        final String name;
        int ruleId = -1;
        AutomationRule rule;

        Combo(TriggerCase t, ActionCase a) {
            this.t = t;
            this.a = a;
            this.name = "combo " + shortName(t.type) + " > " + shortName(a.type) + " #" + RUN_ID;
        }
    }

    private static final class Event {
        final boolean executed;
        final AutomationResult result;
        final String reason;

        Event(boolean executed, AutomationResult result, String reason) {
            this.executed = executed;
            this.result = result;
            this.reason = reason;
        }
    }

    /**
     * Trigger type -> action types that change the state the trigger watches, so the
     * rule could re-fire itself. These are the "loop" combos, kept out of phase 1.
     */
    private static final Map<String, Set<String>> LOOPS = new HashMap<>();
    static {
        loop(AutomationTypes.TRIGGER_SCREEN_STATE, AutomationTypes.ACTION_SCREEN);
        loop(AutomationTypes.TRIGGER_SCREEN_UNLOCK, AutomationTypes.ACTION_SCREEN);
        loop(AutomationTypes.TRIGGER_WIFI, AutomationTypes.ACTION_WIFI,
                AutomationTypes.ACTION_WIFI_NETWORK, AutomationTypes.ACTION_AIRPLANE_MODE,
                AutomationTypes.ACTION_HOTSPOT);
        loop(AutomationTypes.TRIGGER_WIFI_STATE, AutomationTypes.ACTION_WIFI,
                AutomationTypes.ACTION_WIFI_NETWORK, AutomationTypes.ACTION_AIRPLANE_MODE,
                AutomationTypes.ACTION_HOTSPOT);
        loop(AutomationTypes.TRIGGER_BLUETOOTH, AutomationTypes.ACTION_BLUETOOTH,
                AutomationTypes.ACTION_BLUETOOTH_DEVICE, AutomationTypes.ACTION_AIRPLANE_MODE);
        loop(AutomationTypes.TRIGGER_BLUETOOTH_STATE, AutomationTypes.ACTION_BLUETOOTH,
                AutomationTypes.ACTION_AIRPLANE_MODE);
        loop(AutomationTypes.TRIGGER_BATTERY_SAVER, AutomationTypes.ACTION_BATTERY_SAVER);
        // Battery saver can force the dark theme on.
        loop(AutomationTypes.TRIGGER_DARK_MODE, AutomationTypes.ACTION_DARK_MODE,
                AutomationTypes.ACTION_BATTERY_SAVER);
        loop(AutomationTypes.TRIGGER_RINGER_MODE, AutomationTypes.ACTION_RINGER_MODE,
                AutomationTypes.ACTION_DND, AutomationTypes.ACTION_VOLUME);
        loop(AutomationTypes.TRIGGER_VOLUME, AutomationTypes.ACTION_VOLUME,
                AutomationTypes.ACTION_RINGER_MODE, AutomationTypes.ACTION_DND);
        loop(AutomationTypes.TRIGGER_FLASHLIGHT, AutomationTypes.ACTION_FLASHLIGHT);
        loop(AutomationTypes.TRIGGER_BRIGHTNESS, AutomationTypes.ACTION_BRIGHTNESS,
                AutomationTypes.ACTION_BRIGHTNESS_MODE);
        loop(AutomationTypes.TRIGGER_MOBILE_DATA, AutomationTypes.ACTION_MOBILE_DATA,
                AutomationTypes.ACTION_AIRPLANE_MODE);
        loop(AutomationTypes.TRIGGER_AIRPLANE_MODE, AutomationTypes.ACTION_AIRPLANE_MODE);
        loop(AutomationTypes.TRIGGER_HOTSPOT, AutomationTypes.ACTION_HOTSPOT,
                AutomationTypes.ACTION_WIFI, AutomationTypes.ACTION_WIFI_NETWORK,
                AutomationTypes.ACTION_AIRPLANE_MODE);
        loop(AutomationTypes.TRIGGER_CALL, AutomationTypes.ACTION_CALL);
        loop(AutomationTypes.TRIGGER_SMS_RECEIVED, AutomationTypes.ACTION_SEND_SMS);
        loop(AutomationTypes.TRIGGER_SMS_SENT, AutomationTypes.ACTION_SEND_SMS);
        loop(AutomationTypes.TRIGGER_APP_LAUNCH, AutomationTypes.ACTION_LAUNCH_APP);
        loop(AutomationTypes.TRIGGER_LOCATION, AutomationTypes.ACTION_LOCATION,
                AutomationTypes.ACTION_AIRPLANE_MODE);
    }

    private static void loop(String trigger, String... actions) {
        LOOPS.put(trigger, new HashSet<>(Arrays.asList(actions)));
    }

    private static boolean isLoop(TriggerCase t, ActionCase a) {
        Set<String> s = LOOPS.get(t.type);
        return s != null && s.contains(a.type);
    }

    // ------------------------------------------------------------------ state

    private Context mContext;
    private UiAutomation mUi;
    private AutomationManager mAm;
    private Bundle mArgs;
    private Handler mHandler;
    private HandlerThread mThread;
    private ContentResolver mCr;

    private final Map<Integer, LinkedBlockingQueue<Event>> mEvents = new ConcurrentHashMap<>();
    private final AutomationManager.Listener mListener = new AutomationManager.Listener() {
        @Override public void onRuleExecuted(int ruleId, AutomationResult result) {
            queue(ruleId).add(new Event(true, result, null));
        }
        @Override public void onRuleBlocked(int ruleId, String reason) {
            queue(ruleId).add(new Event(false, null, reason));
        }
    };

    private volatile CountDownLatch mPingLatch = new CountDownLatch(1);
    private final BroadcastReceiver mPingReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { mPingLatch.countDown(); }
    };

    private String mTorchCameraId;
    private final Map<String, Boolean> mTorch = new ConcurrentHashMap<>();
    private final CameraManager.TorchCallback mTorchCallback = new CameraManager.TorchCallback() {
        @Override public void onTorchModeChanged(String id, boolean enabled) { mTorch.put(id, enabled); }
    };

    private String mConsoleToken;
    private int mConsolePort;
    private String mLauncherPackage;
    private Boolean mHotspotSupported;

    // Baseline device state, restored after every combo.
    private boolean mBaseWifi, mBaseBt, mBaseData, mBaseLocation;
    private int mBaseNight, mBaseRinger, mBaseZen, mBaseBrightness, mBaseBrightnessMode;
    private int mBaseTimeout, mBaseRotation, mBaseMediaVol, mBaseRingVol;

    private PrintWriter mReport;
    private final Map<String, Integer> mTally = new LinkedHashMap<>();
    private final List<String> mFailures = new ArrayList<>();

    // ------------------------------------------------------------------ setup

    @Before
    public void setUp() throws Exception {
        Instrumentation inst = InstrumentationRegistry.getInstrumentation();
        mContext = inst.getTargetContext();
        mUi = inst.getUiAutomation();
        mArgs = InstrumentationRegistry.getArguments();
        mCr = mContext.getContentResolver();
        mAm = mContext.getSystemService(AutomationManager.class);
        assertNotNull("AutomationManager not available", mAm);
        assertFalse("Automation is globally paused; resume it in the Automation app",
                mAm.isGlobalPaused());

        mThread = new HandlerThread(TAG);
        mThread.start();
        mHandler = new Handler(mThread.getLooper());

        mConsoleToken = mArgs.getString("console_token");
        mConsolePort = Integer.parseInt(mArgs.getString("console_port", "5554"));

        checkForeignRules();
        removeOwnRules();
        mAm.addListener(mListener);

        mContext.registerReceiver(mPingReceiver, new IntentFilter(PING_ACTION), null, mHandler,
                Context.RECEIVER_EXPORTED);

        CameraManager cm = mContext.getSystemService(CameraManager.class);
        for (String id : cm.getCameraIdList()) {
            Boolean flash = cm.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
            if (Boolean.TRUE.equals(flash)) {
                mTorchCameraId = id;
                break;
            }
        }
        cm.registerTorchCallback(mTorchCallback, mHandler);

        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        ResolveInfo ri = mContext.getPackageManager().resolveActivity(home, 0);
        mLauncherPackage = ri == null ? null : ri.activityInfo.packageName;

        captureBaseline();
        wakeAndUnlock();

        File dir = mContext.getExternalFilesDir(null);
        File out = new File(dir, "automation-combo-report.tsv");
        boolean append = out.exists();
        mReport = new PrintWriter(new FileWriter(out, append));
        if (!append) mReport.println("phase\ttrigger\taction_or_condition\toutcome\tdetail\tms");
        log("Report: " + out.getAbsolutePath());
    }

    @After
    public void tearDown() throws Exception {
        try {
            removeOwnRules();
            restore(allStateKeys());
        } finally {
            if (mAm != null) mAm.removeListener(mListener);
            try { mContext.unregisterReceiver(mPingReceiver); } catch (RuntimeException ignored) { }
            mContext.getSystemService(CameraManager.class).unregisterTorchCallback(mTorchCallback);
            if (mReport != null) mReport.close();
            if (mThread != null) mThread.quitSafely();
        }
    }

    private void checkForeignRules() throws Exception {
        String dump = sh("dumpsys automation");
        List<String> foreign = new ArrayList<>();
        for (String line : dump.split("\n")) {
            line = line.trim();
            if (line.startsWith("rule#") && line.contains("enabled=true")
                    && !line.contains("owner=" + mContext.getPackageName())) {
                foreign.add(line);
            }
        }
        if (!foreign.isEmpty()) {
            String msg = "Other enabled automation rules would interfere with this test; disable "
                    + "them in the Automation app first (or pass -e allow_foreign_rules true): "
                    + foreign;
            if (!"true".equals(mArgs.getString("allow_foreign_rules"))) {
                throw new IllegalStateException(msg);
            }
            Log.w(TAG, msg);
        }
    }

    private void removeOwnRules() {
        for (AutomationRule r : mAm.getRules()) {
            if (mContext.getPackageName().equals(r.ownerPackage)) mAm.removeRule(r.id);
        }
    }

    // ------------------------------------------------------------------ phase 1

    @Test
    public void test1_nonLoopTriggerActionCombos() throws Exception {
        List<Combo> combos = new ArrayList<>();
        for (TriggerCase t : triggerCases()) {
            for (ActionCase a : actionCases()) {
                if (!isLoop(t, a)) combos.add(new Combo(t, a));
            }
        }
        log("Phase 1: " + combos.size() + " non-loop combos, batches of " + MAX_RULES_PER_OWNER);
        runInBatches("combo", combos, this::runCombo);
        finish("Phase 1");
    }

    // ------------------------------------------------------------------ phase 2

    @Test
    public void test2_leftOverLoopCombos() throws Exception {
        List<Combo> combos = new ArrayList<>();
        for (TriggerCase t : triggerCases()) {
            for (ActionCase a : actionCases()) {
                if (isLoop(t, a)) combos.add(new Combo(t, a));
            }
        }
        log("Phase 2: " + combos.size() + " left-over loop combos");
        runInBatches("loop", combos, this::runLoopCombo);
        finish("Phase 2");
    }

    // ------------------------------------------------------------------ phase 3

    @Test
    public void test3_conditions() throws Exception {
        List<ConditionCase> cases = conditionCases();
        log("Phase 3: " + cases.size() + " conditions x (only-if, but-not-if) x (true, false)");
        for (ConditionCase c : cases) {
            for (boolean restrict : new boolean[] {false, true}) {
                for (boolean truth : new boolean[] {true, false}) {
                    runCondition(c, restrict, truth);
                }
            }
        }
        finish("Phase 3");
    }

    // ------------------------------------------------------------------ batching

    private interface ComboRunner { void run(String phase, Combo c) throws Exception; }

    /**
     * Registers combos MAX_RULES_PER_OWNER at a time (all disabled), runs each one, then
     * removes the batch and registers the left-over combos as the next batch.
     */
    private void runInBatches(String phase, List<Combo> combos, ComboRunner runner)
            throws Exception {
        List<Combo> selected = new ArrayList<>();
        for (Combo c : combos) if (selected(c)) selected.add(c);
        combos = selected;
        for (int start = 0; start < combos.size(); start += MAX_RULES_PER_OWNER) {
            List<Combo> batch = combos.subList(start,
                    Math.min(start + MAX_RULES_PER_OWNER, combos.size()));
            log(phase + ": registering batch " + (start / MAX_RULES_PER_OWNER + 1) + " ("
                    + batch.size() + " rules, " + (combos.size() - start - batch.size())
                    + " left over)");
            for (Combo c : batch) {
                c.rule = buildRule(c.name, c.t.type, c.t.params, c.a.type, c.a.params.apply(c.name));
                c.rule.enabled = false;
                AutomationResult r = mAm.registerRule(c.rule);
                if (r.success) {
                    c.ruleId = r.ruleId;
                    c.rule.id = r.ruleId;
                } else {
                    record(phase, c.t.type, c.a.type, "REGISTER_FAILED", r.message, 0);
                }
            }
            try {
                for (Combo c : batch) {
                    if (c.ruleId < 0) continue;
                    runner.run(phase, c);
                }
            } finally {
                for (Combo c : batch) if (c.ruleId >= 0) mAm.removeRule(c.ruleId);
            }
        }
    }

    private boolean selected(Combo c) {
        if (!inFilter("triggers", c.t.type)) return false;
        if (!inFilter("actions", c.a.type)) return false;
        return !("true".equals(mArgs.getString("skip_time"))
                && AutomationTypes.TRIGGER_TIME.equals(c.t.type));
    }

    private boolean inFilter(String arg, String type) {
        String f = mArgs.getString(arg);
        if (f == null || f.isEmpty()) return true;
        for (String s : f.split(",")) if (shortName(type).equals(s.trim())) return true;
        return false;
    }

    // ------------------------------------------------------------------ runners

    private void runCombo(String phase, Combo c) throws Exception {
        long t0 = System.currentTimeMillis();
        if (c.t.skipReason != null) {
            record(phase, c.t.type, c.a.type, "SKIPPED", c.t.skipReason, 0);
            return;
        }
        Set<String> dirty = union(c.t.touches, c.a.touches);
        String outcome;
        String detail = "";
        try {
            // Action first: the trigger's precondition must win when both touch a resource.
            c.a.prepare.run();
            c.t.prepare.run();
            sleep(1_000);
            arm(c);
            String early = drainEarly(c.ruleId);
            if (early != null) {
                c.a.prepare.run();   // the early run may have already applied the action
                sleep(500);
            }
            c.t.fire.run();
            Event e = queue(c.ruleId).poll(c.t.timeoutMs, TimeUnit.MILLISECONDS);
            if (e == null) {
                outcome = "NOT_TRIGGERED";
                detail = "no execution within " + c.t.timeoutMs + "ms";
            } else if (!e.executed) {
                outcome = "BLOCKED";
                detail = e.reason;
            } else if (!e.result.success) {
                outcome = "ACTION_FAILED";
                detail = e.result.message;
            } else if (c.a.verify != null || c.a.verifyFor != null) {
                Check v = c.a.verifyFor != null ? c.a.verifyFor.apply(c.name) : c.a.verify;
                String seen = waitFor(v, VERIFY_TIMEOUT_MS);
                outcome = seen == null ? "PASS" : "VERIFY_FAILED";
                detail = seen == null ? "" : seen;
            } else {
                outcome = "PASS";
                detail = "result only (" + e.result.message + ")";
            }
            if (early != null) detail = (detail + " [warning: fired before trigger: " + early + "]").trim();
        } catch (Exception ex) {
            outcome = "ERROR";
            detail = String.valueOf(ex);
            Log.e(TAG, c.name, ex);
        } finally {
            mAm.setRuleEnabled(c.ruleId, false);
            safe(c.t.cleanup);
            safe(c.a.cleanup);
            restore(dirty);
        }
        record(phase, c.t.type, c.a.type, outcome, detail, System.currentTimeMillis() - t0);
    }

    private void runLoopCombo(String phase, Combo c) throws Exception {
        long t0 = System.currentTimeMillis();
        if (c.t.skipReason != null) {
            record(phase, c.t.type, c.a.type, "SKIPPED", c.t.skipReason, 0);
            return;
        }
        Set<String> dirty = union(c.t.touches, c.a.touches);
        String outcome;
        String detail;
        String pidBefore = sh("pidof system_server").trim();
        try {
            // Action first: the trigger's precondition must win when both touch a resource.
            c.a.prepare.run();
            c.t.prepare.run();
            sleep(1_000);
            arm(c);
            drainEarly(c.ruleId);
            c.t.fire.run();
            int runs = 0, blocked = 0, failed = 0;
            long end = System.currentTimeMillis() + Math.max(LOOP_OBSERVE_MS, c.t.timeoutMs);
            long left;
            while ((left = end - System.currentTimeMillis()) > 0) {
                Event e = queue(c.ruleId).poll(left, TimeUnit.MILLISECONDS);
                if (e == null) break;
                if (!e.executed) blocked++;
                else if (e.result.success) runs++;
                else failed++;
            }
            String pidAfter = sh("pidof system_server").trim();
            detail = "runs=" + runs + " failedRuns=" + failed + " blocked=" + blocked;
            if (!pidBefore.equals(pidAfter)) {
                outcome = "SYSTEM_RESTARTED";
            } else if (runs + failed == 0) {
                outcome = "NOT_TRIGGERED";
            } else if (runs + failed > MAX_RUNS_PER_MINUTE) {
                outcome = "UNBOUNDED";
            } else {
                outcome = "PASS";
            }
        } catch (Exception ex) {
            outcome = "ERROR";
            detail = String.valueOf(ex);
            Log.e(TAG, c.name, ex);
        } finally {
            mAm.setRuleEnabled(c.ruleId, false);
            safe(c.t.cleanup);
            safe(c.a.cleanup);
            restore(dirty);
        }
        record(phase, c.t.type, c.a.type, outcome, detail, System.currentTimeMillis() - t0);
    }

    private void runCondition(ConditionCase c, boolean restrict, boolean truth) throws Exception {
        String label = shortName(c.type) + (restrict ? " (but not if)" : " (only if)")
                + (truth ? "=true" : "=false");
        if (!inFilter("conditions", c.type)) return;
        String skip = truth ? c.skipTrue : c.skipFalse;
        if (skip != null) {
            record("condition", c.trigger, label, "SKIPPED", skip, 0);
            return;
        }
        long t0 = System.currentTimeMillis();
        TriggerCase t = conditionTrigger(c.trigger);
        Bundle params = truth || c.paramsFalse == null ? c.paramsTrue : c.paramsFalse;
        AutomationRule rule = buildRule("cond " + label, t.type, t.params,
                AutomationTypes.ACTION_BROADCAST, pingParams());
        AutomationConditionGroup g = restrict ? rule.restrictConditions : rule.allowConditions;
        g.conditions.add(new AutomationConditionSpec(c.type, params));
        rule.enabled = false;

        // Expected: only-if runs when true; but-not-if runs when false.
        boolean expectRun = restrict != truth;
        Set<String> dirty = union(t.touches, c.touches);
        String outcome;
        String detail = "";
        int id = -1;
        try {
            AutomationResult reg = mAm.registerRule(rule);
            if (!reg.success) {
                record("condition", c.trigger, label, "REGISTER_FAILED", reg.message, 0);
                return;
            }
            id = reg.ruleId;
            t.prepare.run();
            (truth ? c.makeTrue : c.makeFalse).run();
            sleep(1_000);
            mPingLatch = new CountDownLatch(1);
            mAm.setRuleEnabled(id, true);
            sleep(t.armDelayMs);
            queue(id).clear();
            t.fire.run();
            Event e = queue(id).poll(t.timeoutMs, TimeUnit.MILLISECONDS);
            if (e == null) {
                outcome = "NOT_TRIGGERED";
                detail = "no callback within " + t.timeoutMs + "ms";
            } else if (expectRun && e.executed) {
                boolean pinged = mPingLatch.await(5, TimeUnit.SECONDS);
                outcome = pinged ? "PASS" : "VERIFY_FAILED";
                detail = pinged ? "ran" : "ran but broadcast not received";
            } else if (!expectRun && !e.executed) {
                outcome = "PASS";
                detail = "blocked: " + e.reason;
            } else {
                outcome = "WRONG_DECISION";
                detail = (expectRun ? "expected run, got blocked: " + e.reason
                        : "expected block, but it ran");
            }
        } catch (Exception ex) {
            outcome = "ERROR";
            detail = String.valueOf(ex);
            Log.e(TAG, label, ex);
        } finally {
            if (id >= 0) mAm.removeRule(id);
            safe(t.cleanup);
            restore(dirty);
        }
        record("condition", c.trigger, label, outcome, detail, System.currentTimeMillis() - t0);
    }

    /** Enables a combo's rule (after refreshing time-dependent params) and waits for its monitor. */
    private void arm(Combo c) throws Exception {
        if (c.t.paramsAtArm != null) {
            c.rule.triggers.get(0).params = c.t.paramsAtArm.get();
            c.rule.enabled = false;
            AutomationResult r = mAm.updateRule(c.rule);
            if (!r.success) throw new IllegalStateException("updateRule failed: " + r.message);
        }
        queue(c.ruleId).clear();
        mPingLatch = new CountDownLatch(1);
        mAm.setRuleEnabled(c.ruleId, true);
        sleep(c.t.armDelayMs);
    }

    /** Returns a description if the rule ran before its trigger was fired. */
    private String drainEarly(int ruleId) {
        List<Event> early = new ArrayList<>();
        queue(ruleId).drainTo(early);
        if (early.isEmpty()) return null;
        Event e = early.get(0);
        return early.size() + " event(s), first " + (e.executed ? "executed" : "blocked: " + e.reason);
    }

    // ------------------------------------------------------------------ cases

    private List<TriggerCase> triggerCases() {
        List<TriggerCase> l = new ArrayList<>();
        TriggerCase t;

        t = new TriggerCase(AutomationTypes.TRIGGER_SCREEN_STATE);
        t.params = p("state", 2);   // screen off
        t.touches = set("screen");
        t.prepare = this::wakeAndUnlock;
        t.fire = () -> sh("input keyevent KEYCODE_SLEEP");
        l.add(t);

        t = new TriggerCase(AutomationTypes.TRIGGER_WIFI);
        t.params = p("state", 1);   // connected
        t.touches = set("wifi");
        t.prepare = () -> setWifi(false);
        t.fire = () -> sh("svc wifi enable");
        t.timeoutMs = 40_000;
        l.add(t);

        t = new TriggerCase(AutomationTypes.TRIGGER_BLUETOOTH);
        t.params = p("state", 1);
        t.skipReason = "needs a real paired Bluetooth device to connect";
        l.add(t);

        t = new TriggerCase(AutomationTypes.TRIGGER_BATTERY);
        t.params = p("event", 1);   // starts charging
        t.touches = set("battery");
        t.prepare = () -> sh("dumpsys battery unplug");
        t.fire = () -> sh("dumpsys battery set ac 1");
        l.add(t);

        t = new TriggerCase(AutomationTypes.TRIGGER_TIME);
        t.params = p("at", 0, "daysMask", 127);
        t.paramsAtArm = () -> {
            Calendar now = Calendar.getInstance();
            int at = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE) + 1;
            if (now.get(Calendar.SECOND) > 50) at++;
            return p("at", at % 1440, "daysMask", 127);
        };
        t.timeoutMs = 150_000;
        l.add(t);

        t = new TriggerCase(AutomationTypes.TRIGGER_PACKAGE);
        t.params = p("action", 1, "package", PACKAGE_UNDER_TEST);   // installed
        t.touches = set("package");
        if (!shQuiet("ls " + DUMMY_APK).contains(DUMMY_APK)) {
            t.skipReason = DUMMY_APK + " missing (run-combo-tests.sh pushes it)";
        }
        t.prepare = () -> sh("pm uninstall " + PACKAGE_UNDER_TEST);
        t.fire = () -> sh("pm install -r " + DUMMY_APK);
        l.add(t);

        t = new TriggerCase(AutomationTypes.TRIGGER_LOCATION);
        t.params = p("lat", String.valueOf(GEO_LAT), "lng", String.valueOf(GEO_LNG),
                "radius", 200, "transition", 0);   // enter
        t.touches = set("location", "locprovider");
        t.prepare = () -> {
            sh("cmd location set-location-enabled true");
            // Replaces the real network provider (off by default on GrapheneOS).
            sh("appops set com.android.shell android:mock_location allow");
            sh("cmd location providers add-test-provider network");
            sh("cmd location providers set-test-provider-enabled network true");
        };
        t.armDelayMs = 2_000;
        // The trigger asks for one update per minute and the location service drops
        // fixes in between, so keep reporting "inside" until the next window opens.
        final Runnable[] inside = new Runnable[1];
        inside[0] = () -> {
            shQuiet("cmd location providers set-test-provider-location network --location "
                    + GEO_LAT + "," + GEO_LNG);
            mHandler.postDelayed(inside[0], 5_000);
        };
        t.fire = () -> {
            sh("cmd location providers set-test-provider-location network --location 0,0");
            mHandler.postDelayed(inside[0], 3_000);
        };
        t.cleanup = () -> mHandler.removeCallbacks(inside[0]);
        t.timeoutMs = 90_000;
        l.add(t);

        t = new TriggerCase(AutomationTypes.TRIGGER_HEADSET);
        t.params = p("state", 1);
        t.skipReason = "wired headset plug cannot be faked from shell";
        l.add(t);

        t = new TriggerCase(AutomationTypes.TRIGGER_SCREEN_UNLOCK);
        t.touches = set("screen");
        t.prepare = () -> {
            sh("input keyevent KEYCODE_SLEEP");
            sleep(1_500);
        };
        t.fire = () -> {
            sh("input keyevent KEYCODE_WAKEUP");
            sleep(500);
            sh("wm dismiss-keyguard");
        };
        l.add(t);

        t = new TriggerCase(AutomationTypes.TRIGGER_BOOT);
        t.skipReason = "needs a reboot; test separately";
        l.add(t);

        t = new TriggerCase(AutomationTypes.TRIGGER_BATTERY_SAVER);
        t.params = p("state", 1);
        t.touches = set("battery", "saver");
        t.prepare = () -> {
            sh("dumpsys battery unplug");
            sh("cmd power set-mode 0");
        };
        t.fire = () -> sh("cmd power set-mode 1");
        l.add(t);

        t = new TriggerCase(AutomationTypes.TRIGGER_DARK_MODE);
        t.params = p("state", 1);
        t.touches = set("dark");
        t.prepare = () -> sh("cmd uimode night no");
        t.fire = () -> sh("cmd uimode night yes");
        l.add(t);

        t = new TriggerCase(AutomationTypes.TRIGGER_RINGER_MODE);
        t.params = p("mode", 2);   // vibrate
        t.touches = set("ringer", "dnd");
        t.prepare = () -> {
            sh("cmd notification set_dnd off");
            sh("cmd audio set-ringer-mode NORMAL");
        };
        t.fire = () -> sh("cmd audio set-ringer-mode VIBRATE");
        l.add(t);

        t = new TriggerCase(AutomationTypes.TRIGGER_VOLUME);
        t.params = p("stream", 0, "op", 0);   // media, any change
        t.touches = set("volume");
        t.prepare = () -> setMediaVolume(mediaMax() / 3);
        t.fire = () -> setMediaVolume(mediaMax() * 2 / 3);
        l.add(t);

        t = new TriggerCase(AutomationTypes.TRIGGER_FLASHLIGHT);
        t.params = p("state", 1);
        t.touches = set("torch");
        if (mTorchCameraId == null) t.skipReason = "no camera with a flash unit";
        t.prepare = () -> setTorch(false);
        t.fire = () -> setTorch(true);
        l.add(t);

        t = new TriggerCase(AutomationTypes.TRIGGER_BRIGHTNESS);
        t.params = p("event", 0);   // auto brightness turned on
        t.touches = set("brightness");
        t.prepare = () -> putSystem(Settings.System.SCREEN_BRIGHTNESS_MODE, 0);
        t.fire = () -> putSystem(Settings.System.SCREEN_BRIGHTNESS_MODE, 1);
        l.add(t);

        t = new TriggerCase(AutomationTypes.TRIGGER_MOBILE_DATA);
        t.params = p("state", 2);   // unavailable
        t.touches = set("data");
        t.prepare = () -> {
            sh("svc data enable");
            waitFor(() -> cellularUp() ? null : "cellular not up", 20_000);
        };
        t.armDelayMs = 3_000;   // monitor settles for 2 s after start
        t.fire = () -> sh("svc data disable");
        t.timeoutMs = 30_000;
        l.add(t);

        t = new TriggerCase(AutomationTypes.TRIGGER_WIFI_STATE);
        t.params = p("state", 1);
        t.touches = set("wifi");
        t.prepare = () -> setWifi(false);
        t.fire = () -> sh("svc wifi enable");
        t.timeoutMs = 20_000;
        l.add(t);

        t = new TriggerCase(AutomationTypes.TRIGGER_BLUETOOTH_STATE);
        t.params = p("state", 1);
        t.touches = set("bt");
        if (BluetoothAdapter.getDefaultAdapter() == null) t.skipReason = "no Bluetooth adapter";
        t.prepare = () -> setBluetooth(false);
        t.fire = () -> sh("cmd bluetooth_manager enable");
        t.timeoutMs = 20_000;
        l.add(t);

        t = new TriggerCase(AutomationTypes.TRIGGER_AIRPLANE_MODE);
        t.params = p("state", 1);
        t.touches = set("airplane", "wifi", "data", "bt");
        t.prepare = () -> sh("cmd connectivity airplane-mode disable");
        t.fire = () -> sh("cmd connectivity airplane-mode enable");
        l.add(t);

        t = new TriggerCase(AutomationTypes.TRIGGER_HOTSPOT);
        t.params = p("state", 1);
        t.touches = set("hotspot", "wifi");
        if (!hotspotSupported()) t.skipReason = "hotspot (soft AP) not supported on this device";
        t.prepare = () -> setHotspot(false);
        t.fire = () -> setHotspot(true);
        t.timeoutMs = 20_000;
        l.add(t);

        t = new TriggerCase(AutomationTypes.TRIGGER_CALL);
        t.params = p("event", 0, "number", "");   // incoming
        t.touches = set("call");
        if (mConsoleToken == null) t.skipReason = "no console_token (use run-combo-tests.sh)";
        t.fire = () -> console("gsm call 5550111");
        t.cleanup = () -> console("gsm cancel 5550111");
        l.add(t);

        t = new TriggerCase(AutomationTypes.TRIGGER_SMS_RECEIVED);
        t.params = p("from", "", "keyword", "");
        if (mConsoleToken == null) t.skipReason = "no console_token (use run-combo-tests.sh)";
        t.fire = () -> console("sms send 5550112 automation-combo-test");
        l.add(t);

        t = new TriggerCase(AutomationTypes.TRIGGER_SMS_SENT);
        t.params = p("to", "", "keyword", "");
        t.fire = () -> SmsManager.getDefault()
                .sendTextMessage("5550113", null, "automation-combo-test", null, null);
        t.timeoutMs = 20_000;
        l.add(t);

        t = new TriggerCase(AutomationTypes.TRIGGER_APP_LAUNCH);
        t.params = p("event", 0, "package", TEST_APP);   // opened
        t.touches = set("app");
        t.prepare = () -> sh("input keyevent KEYCODE_HOME");
        t.fire = () -> launch(TEST_APP);
        l.add(t);

        return l;
    }

    private List<ActionCase> actionCases() {
        List<ActionCase> l = new ArrayList<>();
        ActionCase a;

        a = new ActionCase(AutomationTypes.ACTION_WIFI);
        a.params = n -> p("enabled", true);
        a.touches = set("wifi");
        a.prepare = () -> setWifi(false);
        a.verify = () -> wifi().isWifiEnabled() ? null : "Wi-Fi still off";
        l.add(a);

        a = new ActionCase(AutomationTypes.ACTION_DND);
        a.params = n -> p("mode", 1);   // priority only
        a.touches = set("dnd", "ringer");
        a.prepare = () -> sh("cmd notification set_dnd off");
        a.verify = () -> sysInt(Settings.Global.class, "zen_mode") != 0 ? null : "zen_mode still 0";
        l.add(a);

        a = new ActionCase(AutomationTypes.ACTION_LAUNCH_APP);
        a.params = n -> p("package", TEST_APP);
        a.touches = set("app", "screen");
        a.prepare = () -> sh("input keyevent KEYCODE_HOME");
        a.verify = () -> {
            String top = sh("dumpsys activity activities | grep -m1 topResumedActivity");
            return top.contains(TEST_APP) ? null : "top: " + top.trim();
        };
        l.add(a);

        a = new ActionCase(AutomationTypes.ACTION_BROADCAST);
        a.params = n -> pingParams();
        a.verify = () -> mPingLatch.getCount() == 0 ? null : "broadcast not received";
        l.add(a);

        a = new ActionCase(AutomationTypes.ACTION_BRIGHTNESS);
        a.params = n -> p("percent", 10);
        a.touches = set("brightness");
        a.prepare = () -> {
            putSystem(Settings.System.SCREEN_BRIGHTNESS_MODE, 0);
            putSystem(Settings.System.SCREEN_BRIGHTNESS, 255);
        };
        a.verify = () -> {
            int v = Settings.System.getInt(mCr, Settings.System.SCREEN_BRIGHTNESS, -1);
            return v >= 0 && v < 200 ? null : "brightness " + v;
        };
        l.add(a);

        a = new ActionCase(AutomationTypes.ACTION_VOLUME);
        a.params = n -> p("stream", 0, "percent", 20);
        a.touches = set("volume");
        a.prepare = () -> setMediaVolume(mediaMax());
        a.verify = () -> {
            int v = audio().getStreamVolume(AudioManager.STREAM_MUSIC);
            return v < mediaMax() ? null : "media volume still " + v;
        };
        l.add(a);

        a = new ActionCase(AutomationTypes.ACTION_RINGER_MODE);
        a.params = n -> p("mode", 1);   // vibrate
        a.touches = set("ringer", "dnd");
        a.prepare = () -> {
            sh("cmd notification set_dnd off");
            sh("cmd audio set-ringer-mode NORMAL");
        };
        a.verify = () -> audio().getRingerMode() == AudioManager.RINGER_MODE_VIBRATE ? null
                : "ringer " + audio().getRingerMode();
        l.add(a);

        a = new ActionCase(AutomationTypes.ACTION_SCREEN);
        a.params = n -> p("mode", 0);   // off
        a.touches = set("screen");
        a.prepare = this::wakeAndUnlock;
        a.verify = () -> power().isInteractive() ? "screen still on" : null;
        l.add(a);

        a = new ActionCase(AutomationTypes.ACTION_BATTERY_SAVER);
        a.params = n -> p("enabled", true);
        a.touches = set("battery", "saver");
        a.prepare = () -> {
            sh("dumpsys battery unplug");
            sh("cmd power set-mode 0");
        };
        a.verify = () -> power().isPowerSaveMode() ? null : "battery saver still off";
        l.add(a);

        a = new ActionCase(AutomationTypes.ACTION_DARK_MODE);
        a.params = n -> p("mode", 1);   // on
        a.touches = set("dark");
        a.prepare = () -> sh("cmd uimode night no");
        a.verify = () -> uiMode().getNightMode() == UiModeManager.MODE_NIGHT_YES ? null
                : "night mode " + uiMode().getNightMode();
        l.add(a);

        a = new ActionCase(AutomationTypes.ACTION_FLASHLIGHT);
        a.params = n -> p("enabled", true);
        a.touches = set("torch");
        a.prepare = () -> setTorch(false);
        a.verify = mTorchCameraId == null ? null
                : () -> Boolean.TRUE.equals(mTorch.get(mTorchCameraId)) ? null : "torch still off";
        l.add(a);

        a = new ActionCase(AutomationTypes.ACTION_BRIGHTNESS_MODE);
        a.params = n -> p("enabled", true);
        a.touches = set("brightness");
        a.prepare = () -> putSystem(Settings.System.SCREEN_BRIGHTNESS_MODE, 0);
        a.verify = () -> Settings.System.getInt(mCr, Settings.System.SCREEN_BRIGHTNESS_MODE, -1) == 1
                ? null : "auto brightness still off";
        l.add(a);

        a = new ActionCase(AutomationTypes.ACTION_MOBILE_DATA);
        a.params = n -> p("enabled", false);
        a.touches = set("data");
        a.prepare = () -> sh("svc data enable");
        a.verify = () -> telephony().isDataEnabled() ? "mobile data still on" : null;
        l.add(a);

        a = new ActionCase(AutomationTypes.ACTION_BLUETOOTH);
        a.params = n -> p("enabled", true);
        a.touches = set("bt");
        a.prepare = () -> setBluetooth(false);
        a.verify = () -> btOn() ? null : "Bluetooth still off";
        l.add(a);

        a = new ActionCase(AutomationTypes.ACTION_BLUETOOTH_DEVICE);
        a.params = n -> p("mode", 0, "name", "");   // connect all paired; none on emulator
        l.add(a);

        a = new ActionCase(AutomationTypes.ACTION_WIFI_NETWORK);
        a.params = n -> p("mode", 0, "ssid", WIFI_SSID, "password", "");
        a.touches = set("wifi");
        a.prepare = () -> sh("svc wifi enable");
        a.verify = () -> wifiConnected() ? null : "not connected to " + WIFI_SSID;
        l.add(a);

        a = new ActionCase(AutomationTypes.ACTION_AIRPLANE_MODE);
        a.params = n -> p("enabled", true);
        a.touches = set("airplane", "wifi", "data", "bt");
        a.prepare = () -> sh("cmd connectivity airplane-mode disable");
        a.verify = () -> sysInt(Settings.Global.class, Settings.Global.AIRPLANE_MODE_ON) == 1
                ? null : "airplane mode still off";
        l.add(a);

        a = new ActionCase(AutomationTypes.ACTION_HOTSPOT);
        a.params = n -> p("enabled", true);
        a.touches = set("hotspot", "wifi");
        a.verify = hotspotSupported() ? () -> hotspotOn() ? null : "hotspot still off" : null;
        l.add(a);

        a = new ActionCase(AutomationTypes.ACTION_CALL);
        a.params = n -> p("number", "5550100");
        a.touches = set("call", "app");
        a.verify = () -> telecom().isInCall() ? null : "no call in progress";
        a.cleanup = this::endCalls;
        l.add(a);

        a = new ActionCase(AutomationTypes.ACTION_SEND_SMS);
        a.params = n -> p("number", "5550101", "message", "automation-combo-test");
        l.add(a);

        a = new ActionCase(AutomationTypes.ACTION_NOTIFICATION);
        a.params = n -> p("title", n, "text", "automation combo test");
        a.verifyFor = n -> () -> sh("dumpsys notification --noredact").contains(n) ? null
                : "notification '" + n + "' not posted";
        l.add(a);

        a = new ActionCase(AutomationTypes.ACTION_VIBRATE);
        a.params = n -> p("durationMs", 200);
        l.add(a);

        a = new ActionCase(AutomationTypes.ACTION_SCREEN_TIMEOUT);
        a.params = n -> p("timeout", 0);   // 15 seconds
        a.touches = set("timeout");
        a.prepare = () -> putSystem(Settings.System.SCREEN_OFF_TIMEOUT, 600_000);
        a.verify = () -> {
            int v = Settings.System.getInt(mCr, Settings.System.SCREEN_OFF_TIMEOUT, -1);
            return v == 15_000 ? null : "timeout " + v;
        };
        l.add(a);

        a = new ActionCase(AutomationTypes.ACTION_AUTO_ROTATE);
        a.params = n -> p("enabled", true);
        a.touches = set("rotation");
        a.prepare = () -> putSystem(Settings.System.ACCELEROMETER_ROTATION, 0);
        a.verify = () -> Settings.System.getInt(mCr, Settings.System.ACCELEROMETER_ROTATION, -1) == 1
                ? null : "auto-rotate still off";
        l.add(a);

        a = new ActionCase(AutomationTypes.ACTION_LOCATION);
        a.params = n -> p("enabled", false);
        a.touches = set("location");
        a.prepare = () -> sh("cmd location set-location-enabled true");
        a.verify = () -> location().isLocationEnabled() ? "location still on" : null;
        l.add(a);

        a = new ActionCase(AutomationTypes.ACTION_MEDIA);
        a.params = n -> p("command", 0);   // play/pause
        l.add(a);

        return l;
    }

    /** Fixed triggers used by phase 3; each is fired the same way as in phase 1. */
    private TriggerCase conditionTrigger(String type) {
        for (TriggerCase t : triggerCases()) if (t.type.equals(type)) return t;
        throw new IllegalArgumentException(type);
    }

    private List<ConditionCase> conditionCases() {
        List<ConditionCase> l = new ArrayList<>();
        ConditionCase c;
        int nowMin = minutesNow();
        int today = Calendar.getInstance().get(Calendar.DAY_OF_WEEK);

        c = new ConditionCase(AutomationTypes.CONDITION_CHARGING);
        c.paramsTrue = p("expected", true);
        c.touches = set("battery");
        c.makeTrue = () -> sh("dumpsys battery set ac 1");
        c.makeFalse = () -> sh("dumpsys battery unplug");
        l.add(c);

        c = new ConditionCase(AutomationTypes.CONDITION_TIME_WINDOW);
        c.paramsTrue = p("from", (nowMin + 1440 - 120) % 1440, "to", (nowMin + 240) % 1440);
        c.paramsFalse = p("from", (nowMin + 300) % 1440, "to", (nowMin + 360) % 1440);
        l.add(c);

        c = new ConditionCase(AutomationTypes.CONDITION_WIFI);
        c.paramsTrue = p("ssid", "");
        c.touches = set("wifi");
        c.makeTrue = () -> {
            sh("svc wifi enable");
            waitFor(() -> wifiConnected() ? null : "not connected", 30_000);
        };
        c.makeFalse = () -> setWifi(false);
        l.add(c);

        c = new ConditionCase(AutomationTypes.CONDITION_FOREGROUND_APP);
        c.paramsTrue = p("package", TEST_APP);
        c.touches = set("app");
        c.makeTrue = () -> {
            launch(TEST_APP);
            sleep(1_500);
        };
        c.makeFalse = () -> sh("input keyevent KEYCODE_HOME");
        l.add(c);

        c = new ConditionCase(AutomationTypes.CONDITION_CALL_STATE);
        c.paramsTrue = p("state", 0);   // no call
        c.touches = set("call");
        c.makeTrue = this::endCalls;
        c.makeFalse = () -> {
            console("gsm call 5550114");
            sleep(2_000);
        };
        if (mConsoleToken == null) c.skipFalse = "no console_token to place a call";
        l.add(c);

        c = new ConditionCase(AutomationTypes.CONDITION_BATTERY_LEVEL);
        c.paramsTrue = p("op", 0, "value", 50);   // at or below 50
        c.touches = set("battery");
        c.makeTrue = () -> sh("dumpsys battery set level 30");
        c.makeFalse = () -> sh("dumpsys battery set level 80");
        l.add(c);

        c = new ConditionCase(AutomationTypes.CONDITION_AIRPLANE_MODE);
        c.paramsTrue = p("expected", true);
        c.touches = set("airplane", "wifi", "data", "bt");
        c.makeTrue = () -> sh("cmd connectivity airplane-mode enable");
        c.makeFalse = () -> sh("cmd connectivity airplane-mode disable");
        l.add(c);

        c = new ConditionCase(AutomationTypes.CONDITION_SCREEN_ON);
        c.paramsTrue = p("expected", true);
        c.touches = set("screen");
        c.makeTrue = this::wakeAndUnlock;
        c.makeFalse = () -> sh("input keyevent KEYCODE_SLEEP");
        l.add(c);

        c = new ConditionCase(AutomationTypes.CONDITION_DEVICE_LOCKED);
        c.paramsTrue = p("expected", true);
        c.touches = set("screen");
        c.makeTrue = () -> {
            sh("input keyevent KEYCODE_SLEEP");
            sleep(1_500);
        };
        c.makeFalse = this::wakeAndUnlock;
        l.add(c);

        c = new ConditionCase(AutomationTypes.CONDITION_DARK_MODE);
        c.paramsTrue = p("expected", true);
        c.touches = set("dark");
        c.makeTrue = () -> sh("cmd uimode night yes");
        c.makeFalse = () -> sh("cmd uimode night no");
        l.add(c);

        c = new ConditionCase(AutomationTypes.CONDITION_RINGER_MODE);
        c.paramsTrue = p("mode", 2);   // normal
        c.touches = set("ringer", "dnd");
        c.makeTrue = () -> {
            sh("cmd notification set_dnd off");
            sh("cmd audio set-ringer-mode NORMAL");
        };
        c.makeFalse = () -> sh("cmd audio set-ringer-mode SILENT");
        l.add(c);

        c = new ConditionCase(AutomationTypes.CONDITION_BATTERY_SAVER);
        c.paramsTrue = p("expected", true);
        c.touches = set("battery", "saver");
        c.makeTrue = () -> {
            sh("dumpsys battery unplug");
            sh("cmd power set-mode 1");
        };
        c.makeFalse = () -> sh("cmd power set-mode 0");
        l.add(c);

        c = new ConditionCase(AutomationTypes.CONDITION_BLUETOOTH_ON);
        c.paramsTrue = p("expected", true);
        c.touches = set("bt");
        c.makeTrue = () -> setBluetooth(true);
        c.makeFalse = () -> setBluetooth(false);
        if (BluetoothAdapter.getDefaultAdapter() == null) c.skipTrue = "no Bluetooth adapter";
        l.add(c);

        c = new ConditionCase(AutomationTypes.CONDITION_WIFI_ON);
        c.paramsTrue = p("expected", true);
        c.touches = set("wifi");
        c.makeTrue = () -> setWifi(true);
        c.makeFalse = () -> setWifi(false);
        l.add(c);

        c = new ConditionCase(AutomationTypes.CONDITION_MOBILE_DATA);
        c.paramsTrue = p("expected", true);
        c.touches = set("data");
        c.makeTrue = () -> sh("svc data enable");
        c.makeFalse = () -> sh("svc data disable");
        l.add(c);

        c = new ConditionCase(AutomationTypes.CONDITION_HOTSPOT);
        c.paramsTrue = p("expected", true);
        c.touches = set("hotspot", "wifi");
        c.makeTrue = () -> setHotspot(true);
        c.makeFalse = () -> setHotspot(false);
        if (!hotspotSupported()) c.skipTrue = "hotspot not supported on this device";
        l.add(c);

        c = new ConditionCase(AutomationTypes.CONDITION_HEADSET);
        c.paramsTrue = p("kind", 0);
        c.skipTrue = "headset cannot be connected from shell";
        l.add(c);

        c = new ConditionCase(AutomationTypes.CONDITION_DND);
        c.paramsTrue = p("mode", 0);   // off
        c.touches = set("dnd", "ringer");
        c.makeTrue = () -> sh("cmd notification set_dnd off");
        c.makeFalse = () -> sh("cmd notification set_dnd priority");
        l.add(c);

        c = new ConditionCase(AutomationTypes.CONDITION_DAY_OF_WEEK);
        c.paramsTrue = p("daysMask", 127);
        c.paramsFalse = p("daysMask", 127 & ~(1 << (today - 1)));
        l.add(c);

        c = new ConditionCase(AutomationTypes.CONDITION_VOLUME_LEVEL);
        c.paramsTrue = p("stream", 0, "op", 0, "percent", 50);   // media at or above 50%
        c.touches = set("volume");
        c.makeTrue = () -> setMediaVolume(mediaMax());
        c.makeFalse = () -> setMediaVolume(0);
        l.add(c);

        c = new ConditionCase(AutomationTypes.CONDITION_AUTO_BRIGHTNESS);
        c.paramsTrue = p("expected", true);
        c.trigger = AutomationTypes.TRIGGER_DARK_MODE;   // brightness trigger would clash
        c.touches = set("brightness");
        c.makeTrue = () -> putSystem(Settings.System.SCREEN_BRIGHTNESS_MODE, 1);
        c.makeFalse = () -> putSystem(Settings.System.SCREEN_BRIGHTNESS_MODE, 0);
        l.add(c);

        return l;
    }

    // ------------------------------------------------------------------ rule building

    private AutomationRule buildRule(String name, String triggerType, Bundle triggerParams,
            String actionType, Bundle actionParams) {
        AutomationRule r = new AutomationRule();
        r.name = name.length() > 100 ? name.substring(0, 100) : name;
        r.triggers.add(new AutomationTriggerSpec(triggerType, new Bundle(triggerParams)));
        r.actions.add(new AutomationActionSpec(actionType, actionParams, 0));
        r.cooldownMillis = 0;
        return r;
    }

    private Bundle pingParams() {
        return p("action", PING_ACTION, "package", mContext.getPackageName());
    }

    // ------------------------------------------------------------------ baseline / restore

    private void captureBaseline() {
        mBaseWifi = wifi().isWifiEnabled();
        mBaseBt = btOn();
        mBaseData = telephony().isDataEnabled();
        mBaseLocation = location().isLocationEnabled();
        mBaseNight = uiMode().getNightMode();
        mBaseRinger = audio().getRingerMode();
        mBaseZen = sysInt(Settings.Global.class, "zen_mode");
        mBaseBrightness = Settings.System.getInt(mCr, Settings.System.SCREEN_BRIGHTNESS, 128);
        mBaseBrightnessMode = Settings.System.getInt(mCr, Settings.System.SCREEN_BRIGHTNESS_MODE, 0);
        mBaseTimeout = Settings.System.getInt(mCr, Settings.System.SCREEN_OFF_TIMEOUT, 60_000);
        mBaseRotation = Settings.System.getInt(mCr, Settings.System.ACCELEROMETER_ROTATION, 0);
        mBaseMediaVol = audio().getStreamVolume(AudioManager.STREAM_MUSIC);
        mBaseRingVol = audio().getStreamVolume(AudioManager.STREAM_RING);
    }

    private static final List<String> RESTORE_ORDER = Arrays.asList(
            "call", "hotspot", "airplane", "screen", "app", "wifi", "bt", "data", "dark",
            "dnd", "ringer", "volume", "battery", "saver", "torch", "brightness", "timeout",
            "rotation", "location", "locprovider", "package");

    private static Set<String> allStateKeys() { return new HashSet<>(RESTORE_ORDER); }

    private void restore(Set<String> keys) {
        Set<String> k = new HashSet<>(keys);
        k.add("screen");   // every combo may leave the screen off or another app on top
        k.add("app");
        for (String key : RESTORE_ORDER) {
            if (!k.contains(key)) continue;
            try {
                restoreOne(key);
            } catch (Exception e) {
                Log.w(TAG, "restore " + key + " failed", e);
            }
        }
        sleep(800);
    }

    private void restoreOne(String key) throws Exception {
        switch (key) {
            case "call": endCalls(); break;
            case "hotspot": if (hotspotSupported()) setHotspot(false); break;
            case "airplane": sh("cmd connectivity airplane-mode disable"); break;
            case "screen": wakeAndUnlock(); break;
            case "app": sh("input keyevent KEYCODE_HOME"); break;
            case "wifi": setWifi(mBaseWifi); break;
            case "bt": if (BluetoothAdapter.getDefaultAdapter() != null) setBluetooth(mBaseBt); break;
            case "data": sh("svc data " + (mBaseData ? "enable" : "disable")); break;
            case "dark":
                sh("cmd uimode night " + (mBaseNight == UiModeManager.MODE_NIGHT_YES ? "yes"
                        : mBaseNight == UiModeManager.MODE_NIGHT_AUTO ? "auto" : "no"));
                break;
            case "dnd":
                sh("cmd notification set_dnd " + (mBaseZen == 1 ? "priority" : mBaseZen == 2
                        ? "none" : mBaseZen == 3 ? "alarms" : "off"));
                break;
            case "ringer":
                sh("cmd audio set-ringer-mode " + (mBaseRinger == AudioManager.RINGER_MODE_SILENT
                        ? "SILENT" : mBaseRinger == AudioManager.RINGER_MODE_VIBRATE ? "VIBRATE"
                        : "NORMAL"));
                break;
            case "volume":
                setMediaVolume(mBaseMediaVol);
                sh("cmd audio set-volume " + AudioManager.STREAM_RING + " " + mBaseRingVol);
                break;
            case "battery": sh("dumpsys battery reset"); break;
            case "saver": sh("cmd power set-mode 0"); break;
            case "torch": if (mTorchCameraId != null) setTorch(false); break;
            case "brightness":
                putSystem(Settings.System.SCREEN_BRIGHTNESS_MODE, mBaseBrightnessMode);
                putSystem(Settings.System.SCREEN_BRIGHTNESS, mBaseBrightness);
                break;
            case "timeout": putSystem(Settings.System.SCREEN_OFF_TIMEOUT, mBaseTimeout); break;
            case "rotation": putSystem(Settings.System.ACCELEROMETER_ROTATION, mBaseRotation); break;
            case "location": sh("cmd location set-location-enabled " + mBaseLocation); break;
            case "locprovider": sh("cmd location providers remove-test-provider network"); break;
            case "package": sh("pm uninstall " + PACKAGE_UNDER_TEST); break;
            default: break;
        }
    }

    // ------------------------------------------------------------------ device helpers

    private String shQuiet(String cmd) {
        try {
            return sh(cmd);
        } catch (IOException e) {
            return "";
        }
    }

    /**
     * Runs a command line as the shell user. UiAutomation.executeShellCommand splits on
     * spaces and does not support pipes or quotes, so the line is fed to sh on stdin.
     */
    private String sh(String cmd) throws IOException {
        ParcelFileDescriptor[] fds = mUi.executeShellCommandRw("sh");
        try (java.io.OutputStream os = new ParcelFileDescriptor.AutoCloseOutputStream(fds[1])) {
            os.write((cmd + "\nexit\n").getBytes(StandardCharsets.UTF_8));
        }
        StringBuilder sb = new StringBuilder();
        try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(fds[0]);
                BufferedReader r = new BufferedReader(new InputStreamReader(in,
                        StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
        }
        return sb.toString();
    }

    /**
     * Sends one command to the emulator console at 10.0.2.2 (the host). Apps cannot reach
     * it on the emulator's network, so it goes through the shell's nc. The auth token
     * comes from the host's ~/.emulator_console_auth_token.
     */
    private String console(String cmd) throws IOException {
        if (mConsoleToken == null) throw new IOException("no console_token argument");
        String out = sh("(printf 'auth " + mConsoleToken + "\\r\\n'; sleep 0.5; "
                + "printf '" + cmd + "\\r\\n'; sleep 0.5; printf 'quit\\r\\n') "
                + "| nc -w 3 10.0.2.2 " + mConsolePort);
        if (out.contains("KO:") || !out.contains("OK")) {
            throw new IOException("console '" + cmd + "' failed: " + out.trim());
        }
        return out;
    }

    private void wakeAndUnlock() throws IOException {
        sh("input keyevent KEYCODE_WAKEUP");
        sleep(300);
        sh("wm dismiss-keyguard");
        sleep(300);
    }

    private void launch(String pkg) throws IOException {
        sh("monkey -p " + pkg + " -c android.intent.category.LAUNCHER 1");
    }

    private void setWifi(boolean on) throws Exception {
        sh("svc wifi " + (on ? "enable" : "disable"));
        waitFor(() -> wifi().isWifiEnabled() == on ? null : "wifi not " + on, 10_000);
    }

    private void setBluetooth(boolean on) throws Exception {
        sh("cmd bluetooth_manager " + (on ? "enable" : "disable"));
        waitFor(() -> btOn() == on ? null : "bt not " + on, 10_000);
    }

    private void setMediaVolume(int index) throws IOException {
        sh("cmd audio set-volume " + AudioManager.STREAM_MUSIC + " " + index);
    }

    private int mediaMax() { return audio().getStreamMaxVolume(AudioManager.STREAM_MUSIC); }

    private void putSystem(String key, int value) throws IOException {
        sh("settings put system " + key + " " + value);
    }

    private void setTorch(boolean on) throws Exception {
        if (mTorchCameraId == null) return;
        mContext.getSystemService(CameraManager.class).setTorchMode(mTorchCameraId, on);
        waitFor(() -> Boolean.valueOf(on).equals(mTorch.get(mTorchCameraId)) ? null
                : "torch not " + on, 3_000);
    }

    private void endCalls() {
        try {
            if (mConsoleToken != null) {
                for (String n : new String[] {"5550100", "5550111", "5550114"}) {
                    try { console("gsm cancel " + n); } catch (IOException ignored) { }
                }
            }
            sh("input keyevent KEYCODE_ENDCALL");
        } catch (IOException ignored) {
        }
        try {
            waitFor(() -> telecom().isInCall() ? "still in call" : null, 5_000);
        } catch (Exception ignored) {
        }
    }

    /** TetheringManager is a module API; reflection keeps the test free of module stubs. */
    private boolean hotspotSupported() {
        if (mHotspotSupported == null) {
            boolean ok = false;
            try {
                Object tm = mContext.getSystemService("tethering");
                Method m = tm.getClass().getMethod("getTetherableWifiRegexs");
                String[] regexs = (String[]) m.invoke(tm);
                ok = regexs != null && regexs.length > 0;
            } catch (Exception e) {
                Log.w(TAG, "hotspot support check failed", e);
            }
            mHotspotSupported = ok;
        }
        return mHotspotSupported;
    }

    private void setHotspot(boolean on) throws Exception {
        Object tm = mContext.getSystemService("tethering");
        Class<?> tmc = tm.getClass();
        if (on) {
            Class<?> cb = Class.forName("android.net.TetheringManager$StartTetheringCallback");
            Object proxy = Proxy.newProxyInstance(cb.getClassLoader(), new Class<?>[] {cb},
                    (o, method, args) -> null);
            Executor ex = Runnable::run;
            tmc.getMethod("startTethering", int.class, Executor.class, cb)
                    .invoke(tm, 0 /* TETHERING_WIFI */, ex, proxy);
            waitFor(() -> hotspotOn() ? null : "hotspot not on", 15_000);
        } else {
            tmc.getMethod("stopTethering", int.class).invoke(tm, 0 /* TETHERING_WIFI */);
        }
    }

    private boolean hotspotOn() throws Exception {
        return (Boolean) WifiManager.class.getMethod("isWifiApEnabled").invoke(wifi());
    }

    private boolean btOn() {
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        return a != null && a.isEnabled();
    }

    private boolean wifiConnected() {
        ConnectivityManager cm = mContext.getSystemService(ConnectivityManager.class);
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities nc = cm.getNetworkCapabilities(n);
            if (nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return true;
        }
        return false;
    }

    private boolean cellularUp() {
        ConnectivityManager cm = mContext.getSystemService(ConnectivityManager.class);
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities nc = cm.getNetworkCapabilities(n);
            if (nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return true;
        }
        return false;
    }

    private int sysInt(Class<?> table, String key) {
        return table == Settings.Global.class ? Settings.Global.getInt(mCr, key, 0)
                : Settings.System.getInt(mCr, key, 0);
    }

    private WifiManager wifi() { return mContext.getSystemService(WifiManager.class); }
    private AudioManager audio() { return mContext.getSystemService(AudioManager.class); }
    private PowerManager power() { return mContext.getSystemService(PowerManager.class); }
    private UiModeManager uiMode() { return mContext.getSystemService(UiModeManager.class); }
    private TelephonyManager telephony() { return mContext.getSystemService(TelephonyManager.class); }
    private TelecomManager telecom() { return mContext.getSystemService(TelecomManager.class); }
    private LocationManager location() { return mContext.getSystemService(LocationManager.class); }

    // ------------------------------------------------------------------ utilities

    private LinkedBlockingQueue<Event> queue(int ruleId) {
        return mEvents.computeIfAbsent(ruleId, k -> new LinkedBlockingQueue<>());
    }

    private static String waitFor(Check c, long timeoutMs) throws Exception {
        long end = System.currentTimeMillis() + timeoutMs;
        String last;
        do {
            last = c.check();
            if (last == null) return null;
            sleep(250);
        } while (System.currentTimeMillis() < end);
        return last;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void safe(Step s) {
        try {
            s.run();
        } catch (Exception e) {
            Log.w(TAG, "cleanup failed", e);
        }
    }

    private static Set<String> set(String... s) { return new HashSet<>(Arrays.asList(s)); }

    private static Set<String> union(Set<String> a, Set<String> b) {
        Set<String> s = new HashSet<>(a);
        s.addAll(b);
        return s;
    }

    private static Bundle p(Object... kv) {
        Bundle b = new Bundle();
        for (int i = 0; i < kv.length; i += 2) {
            String k = (String) kv[i];
            Object v = kv[i + 1];
            if (v instanceof Integer) b.putInt(k, (Integer) v);
            else if (v instanceof Boolean) b.putBoolean(k, (Boolean) v);
            else if (v instanceof Long) b.putLong(k, (Long) v);
            else if (v instanceof Double) b.putDouble(k, (Double) v);
            else b.putString(k, String.valueOf(v));
        }
        return b;
    }

    private static int minutesNow() {
        Calendar c = Calendar.getInstance();
        return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
    }

    private static String shortName(String type) {
        int dot = type.indexOf('.');
        return dot < 0 ? type : type.substring(dot + 1);
    }

    private void log(String msg) {
        Log.i(TAG, msg);
    }

    private void record(String phase, String a, String b, String outcome, String detail, long ms) {
        String line = phase + "\t" + shortName(a) + "\t" + shortName(b) + "\t" + outcome + "\t"
                + (detail == null ? "" : detail.replace('\t', ' ').replace('\n', ' ')) + "\t" + ms;
        Log.i(TAG, line);
        mReport.println(line);
        mReport.flush();
        mTally.merge(phase + ":" + outcome, 1, Integer::sum);
        if (!outcome.equals("PASS") && !outcome.equals("SKIPPED")) {
            mFailures.add(shortName(a) + " > " + shortName(b) + ": " + outcome + " " + detail);
        }
    }

    private void finish(String phase) {
        log(phase + " tally: " + mTally);
        List<String> f = new ArrayList<>(mFailures);
        Collections.sort(f);
        for (String s : f) Log.w(TAG, "FAIL " + s);
        assertEquals(phase + ": " + f.size() + " failing combos (see " + TAG
                + " in logcat / report TSV): " + f, 0, f.size());
    }
}

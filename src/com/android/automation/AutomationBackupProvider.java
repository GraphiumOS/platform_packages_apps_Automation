package com.android.automation;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;

/**
 * Lets Settings save and load the automation rules together with the other GraphiumOS settings
 * (Settings > Graphium > Backup and restore). Only the system uid, which Settings runs as, may
 * call it. The rules are registered by this app, so it stays their owner.
 */
public class AutomationBackupProvider extends ContentProvider {
    public static final String METHOD_EXPORT = "export";
    public static final String METHOD_IMPORT = "import";

    @Override public boolean onCreate() { return true; }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        if (Binder.getCallingUid() != Process.SYSTEM_UID) {
            throw new SecurityException("only the system may use this");
        }
        AutomationClient client = new AutomationClient(getContext());
        Bundle out = new Bundle();
        if (!client.isAvailable()) {
            out.putString("error", "automation service not available");
            return out;
        }
        try {
            if (METHOD_EXPORT.equals(method)) {
                out.putString("json", AutomationBackup.export(client.getRules()));
            } else if (METHOD_IMPORT.equals(method) && arg != null) {
                AutomationBackup.Result r = AutomationBackup.importRules(client, arg);
                out.putInt("applied", r.added);
                out.putInt("skipped", r.skipped);
                out.putInt("failed", r.failed);
            } else {
                out.putString("error", "unknown method");
            }
        } catch (Exception e) {
            out.putString("error", String.valueOf(e.getMessage()));
        }
        return out;
    }

    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues v) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}

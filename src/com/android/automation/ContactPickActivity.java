package com.android.automation;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.widget.Toast;

/**
 * Invisible helper: opens the contacts picker and hands the chosen contact's phone number back to
 * the parameter sheet. The picker grants read access to the chosen contact only, so the app needs
 * no contacts permission.
 */
public class ContactPickActivity extends Activity {
    interface Callback {
        void onPicked(String number);
    }

    private static final int REQUEST_PICK = 1;
    private static Callback sCallback;

    static void pick(Context ctx, Callback cb) {
        sCallback = cb;
        ctx.startActivity(new Intent(ctx, ContactPickActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) return;   // the result is delivered after a recreate
        try {
            startActivityForResult(new Intent(Intent.ACTION_PICK,
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI), REQUEST_PICK);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "No contacts app found", Toast.LENGTH_LONG).show();
            finish();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        Callback cb = sCallback;
        sCallback = null;
        if (resultCode == RESULT_OK && data != null && data.getData() != null && cb != null) {
            Uri uri = data.getData();
            try (Cursor c = getContentResolver().query(uri,
                    new String[]{ContactsContract.CommonDataKinds.Phone.NUMBER}, null, null, null)) {
                if (c != null && c.moveToFirst() && c.getString(0) != null) {
                    cb.onPicked(c.getString(0).trim());
                }
            } catch (RuntimeException e) {
                Toast.makeText(this, "Could not read the contact", Toast.LENGTH_LONG).show();
            }
        }
        finish();
    }
}

// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

import java.util.ArrayList;
import java.util.Collections;

/**
 * <b>The test APK's app that takes text</b> (F-35, "process text"): it says to the test, with a broadcast, exactly what it was started with, and ends. The broadcast is how the test learns it: this activity
 * runs in a process of its own (the test package's), where the Kotlin library of the app is not available, so <b>this is Java with no Kotlin in it</b> and a static field would not be shared. What it reports is
 * only what the test needs to check the rules: the words, whether the read-only flag came, the data address, the clip, the keys of the extras, the component and whether a result was asked for.
 */
public class LookUpTestActivity extends Activity {
    public static final String ACTION_REPORT = "com.tworabbitssoftware.foldmark.test.LOOK_UP_REPORT";
    public static final String REPORT_KEY = "report";
    public static final String ACTION_KEY = "action";
    public static final String TYPE_KEY = "type";
    public static final String DATA_KEY = "data";
    public static final String HAS_CLIP_KEY = "hasClip";
    public static final String TEXT_KEY = "text";
    public static final String HAS_READONLY_KEY = "hasReadonly";
    public static final String READONLY_KEY = "readonly";
    public static final String EXTRA_KEYS_KEY = "extraKeys";
    public static final String COMPONENT_KEY = "component";
    public static final String RESULT_ASKED_KEY = "resultAsked";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent got = getIntent();
        Bundle report = new Bundle();
        report.putString(ACTION_KEY, got.getAction());
        report.putString(TYPE_KEY, got.getType());
        report.putString(DATA_KEY, got.getDataString());
        report.putBoolean(HAS_CLIP_KEY, got.getClipData() != null);
        CharSequence text = got.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
        report.putString(TEXT_KEY, text == null ? null : text.toString());
        report.putBoolean(HAS_READONLY_KEY, got.hasExtra(Intent.EXTRA_PROCESS_TEXT_READONLY));
        report.putBoolean(READONLY_KEY, got.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, false));
        ArrayList<String> keys = new ArrayList<>();
        if (got.getExtras() != null) keys.addAll(got.getExtras().keySet());
        Collections.sort(keys);
        report.putStringArrayList(EXTRA_KEYS_KEY, keys);
        report.putString(COMPONENT_KEY, got.getComponent() == null ? null : got.getComponent().flattenToShortString());
        // an activity started with startActivity has no caller waiting for a result
        report.putBoolean(RESULT_ASKED_KEY, getCallingActivity() != null);
        sendBroadcast(new Intent(ACTION_REPORT).putExtra(REPORT_KEY, report));
        finish();
    }
}

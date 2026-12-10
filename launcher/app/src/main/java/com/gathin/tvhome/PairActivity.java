package com.gathin.tvhome;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;

/** Shows the pairing code while a phone pairs with the remote receiver; closes itself when it pairs or after a minute. */
public class PairActivity extends Activity {
    private static WeakReference<PairActivity> shown = new WeakReference<>(null);

    static void close() {
        PairActivity a = shown.get();
        if (a != null) a.runOnUiThread(a::finish);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        shown = new WeakReference<>(this);
        float dp = getResources().getDisplayMetrics().density;
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setBackgroundColor(0xF00A0A12);
        TextView title = new TextView(this);
        title.setText("Pair your phone remote");
        title.setTextColor(0xFFECECF2);
        title.setTextSize(28);
        TextView codeView = new TextView(this);
        codeView.setText(String.valueOf(RemoteServer.code).replace("", " ").trim());
        codeView.setTextColor(0xFFA78BFF);
        codeView.setTextSize(96);
        codeView.setTypeface(Typeface.DEFAULT_BOLD);
        codeView.setPadding(0, (int) (24 * dp), 0, (int) (24 * dp));
        TextView hint = new TextView(this);
        hint.setText("Enter this code in the BoxKit Remote app on your phone");
        hint.setTextColor(0xFF8C8C99);
        hint.setTextSize(20);
        for (TextView t : new TextView[] {title, codeView, hint}) t.setGravity(Gravity.CENTER);
        col.addView(title);
        col.addView(codeView);
        col.addView(hint);
        setContentView(col);
        col.postDelayed(this::finish, 60_000);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (shown.get() == this) RemoteServer.code = null;
    }
}

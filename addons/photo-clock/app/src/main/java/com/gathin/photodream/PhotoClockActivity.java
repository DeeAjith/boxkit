package com.gathin.photodream;

import android.app.Activity;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;

/** Photo Clock full screen: what the launcher opens after the TV sits idle (this box won't bind a DreamService). OK opens the settings; any other key leaves. */
public class PhotoClockActivity extends Activity {
    private PhotoClockView view;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        view = new PhotoClockView(this);
        setContentView(view.root);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        view.start();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getAction() != KeyEvent.ACTION_UP) return true;
        int k = e.getKeyCode();
        if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_MENU)
            startActivity(new android.content.Intent(this, FolderActivity.class));   // OK: the settings
        finish();   // any other key just leaves
        return true;
    }

    @Override
    protected void onStop() {
        super.onStop();
        finish();   // a screensaver doesn't wait in Recents
    }

    @Override
    protected void onDestroy() {
        view.stop();
        super.onDestroy();
    }
}

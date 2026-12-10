package com.gathin.photodream;

import android.service.dreams.DreamService;

/** Photo Clock as the system screensaver, on TVs that let one run (the X9 Turbo doesn't: see PhotoClockActivity). */
public class PhotoClockDream extends DreamService {
    private PhotoClockView view;

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        setInteractive(false);
        setFullscreen(true);
        view = new PhotoClockView(this);
        setContentView(view.root);
    }

    @Override
    public void onDreamingStarted() {
        super.onDreamingStarted();
        view.start();
    }

    @Override
    public void onDetachedFromWindow() {
        if (view != null) view.stop();
        super.onDetachedFromWindow();
    }
}

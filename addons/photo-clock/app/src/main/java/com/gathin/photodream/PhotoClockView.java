package com.gathin.photodream;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * "Photo Clock" (PhotoClockActivity, PhotoClockDream): pictures crossfading with a clock, in one of two styles -
 * the picture full screen with the clock in a corner, or the picture as a card beside a big clock - over a blurred
 * copy of itself. Everything the TV can change is in SETTINGS, edited in FolderActivity. The blur is the picture
 * decoded a few dozen pixels wide and stretched back with filtering, so it costs nothing on a slow TV.
 */
final class PhotoClockView {
    /** One choice on the settings screen: OK steps through values; the first is the default. */
    static final class Setting {
        final String key, label;
        final String[] values, names;
        Setting(String key, String label, String[] values, String[] names) {
            this.key = key; this.label = label; this.values = values; this.names = names;
        }
    }

    static final Setting[] SETTINGS = {
        new Setting("photo_clock_style", "Style", new String[] {"full", "card"}, new String[] {"Full screen photo", "Photo card beside the clock"}),
        new Setting("clock_pos", "Clock position", new String[] {"br", "bl", "tr", "tl", "c"},
                new String[] {"Bottom right", "Bottom left", "Top right", "Top left", "Centre"}),
        new Setting("clock_size", "Clock size", new String[] {"s", "m", "l"}, new String[] {"Small", "Medium", "Large"}),
        new Setting("clock_seconds", "Seconds", new String[] {"on", "off"}, new String[] {"Show", "Hide"}),
        new Setting("clock_date", "Date", new String[] {"on", "off"}, new String[] {"Show", "Hide"}),
        new Setting("photo_fit", "Photo fit", new String[] {"fill", "whole"}, new String[] {"Fill the screen", "Whole photo, blur around it"}),
        new Setting("blur", "Background blur", new String[] {"soft", "strong", "light", "off"}, new String[] {"Soft", "Strong", "Light", "Off"}),
        new Setting("dim", "Darken photo", new String[] {"0", "20", "40"}, new String[] {"None", "A little", "More"}),
        new Setting("transition", "Transition", new String[] {"fade", "slide", "zoom", "none"},
                new String[] {"Crossfade", "Slide", "Zoom", "None (cut)"}),
        new Setting("slow_zoom", "Slow zoom while showing", new String[] {"on", "off"}, new String[] {"On", "Off"}),
        new Setting("order", "Order", new String[] {"shuffle", "sequential"},
                new String[] {"Shuffle (each photo once per round)", "In order"}),
        new Setting("interval", "Each photo", new String[] {"6", "3", "10", "15", "30", "60"},
                new String[] {"6 seconds", "3 seconds", "10 seconds", "15 seconds", "30 seconds", "1 minute"}),
    };

    static String get(Context c, String key) {
        for (Setting s : SETTINGS) if (s.key.equals(key)) return Options.preferences(c).getString(key, s.values[0]);
        throw new IllegalArgumentException(key);
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService decoder = Executors.newSingleThreadExecutor();
    private final FrameLayout[] layers = new FrameLayout[2];   // [1] draws over [0]
    private final ImageView[] backdrops = new ImageView[2], cards = new ImageView[2];
    private int shown = -1;
    private final TextView hours, seconds, date;
    private final LinearLayout clockColumn;
    private List<File> files = new ArrayList<>();
    private final List<File> round = new ArrayList<>();   // what is left to show before the next round
    private File last;

    private final Context ctx;
    final FrameLayout root;
    private final boolean cardStyle, fill, right, bottom, centre;
    private final int blurWidth;   // 0 = no blur
    private final long interval;
    private final String transition;
    private final boolean slowZoom;

    PhotoClockView(Context context) {
        ctx = context;
        float dp = ctx.getResources().getDisplayMetrics().density;
        cardStyle = "card".equals(get(ctx, "photo_clock_style"));
        fill = "fill".equals(get(ctx, "photo_fit"));
        String pos = get(ctx, "clock_pos");
        centre = pos.equals("c");
        right = pos.endsWith("r");
        bottom = pos.startsWith("b");
        String blur = get(ctx, "blur");
        blurWidth = blur.equals("off") ? 0 : blur.equals("strong") ? 16 : blur.equals("light") ? 128 : 48;
        interval = Long.parseLong(get(ctx, "interval")) * 1000L;
        transition = get(ctx, "transition");
        slowZoom = "on".equals(get(ctx, "slow_zoom"));
        int dim = Integer.parseInt(get(ctx, "dim")) * 255 / 100;

        root = new FrameLayout(ctx);
        root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[] {0xFF2A2C31, 0xFF141518}));

        // Two photo layers, crossfaded: the next picture goes into the hidden one, then the top layer fades.
        for (int i = 0; i < 2; i++) {
            FrameLayout photos = new FrameLayout(ctx);
            ImageView backdrop = new ImageView(ctx);
            backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
            photos.addView(backdrop, new FrameLayout.LayoutParams(-1, -1));
            ImageView card = new ImageView(ctx);
            if (dim > 0) card.setColorFilter(dim << 24);
            if (cardStyle) {
                View shade = new View(ctx);   // darkest behind the clock
                int[] ramp = {0xE6000000, 0xA6000000, 0x80000000};
                shade.setBackground(new GradientDrawable(right ? GradientDrawable.Orientation.RIGHT_LEFT
                        : GradientDrawable.Orientation.LEFT_RIGHT, ramp));
                photos.addView(shade, new FrameLayout.LayoutParams(-1, -1));
                card.setScaleType(ImageView.ScaleType.CENTER_CROP);
                card.setOutlineProvider(new ViewOutlineProvider() {
                    @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), 28 * dp); }
                });
                card.setClipToOutline(true);
                card.setElevation(24 * dp);
                FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(0, 0,
                        (right ? Gravity.START : Gravity.END) | Gravity.CENTER_VERTICAL);
                cardLp.leftMargin = cardLp.rightMargin = (int) (64 * dp);   // sized per picture in fit(): nothing cropped
                photos.addView(card, cardLp);
            } else {
                backdrop.setColorFilter(0x66000000);
                photos.addView(card, new FrameLayout.LayoutParams(-1, -1));
            }
            photos.setAlpha(0f);
            root.addView(photos, new FrameLayout.LayoutParams(-1, -1));
            layers[i] = photos;
            backdrops[i] = backdrop;
            cards[i] = card;
        }

        // Full screen: a soft dark fade on the clock's edge so it reads on a bright picture.
        if (!cardStyle) {
            View scrim = new View(ctx);
            if (centre) {
                scrim.setBackgroundColor(0x33000000);
                root.addView(scrim, new FrameLayout.LayoutParams(-1, -1));
            } else {
                scrim.setBackground(new GradientDrawable(bottom ? GradientDrawable.Orientation.TOP_BOTTOM
                        : GradientDrawable.Orientation.BOTTOM_TOP, new int[] {0x00000000, 0x40000000, 0x99000000}));
                root.addView(scrim, new FrameLayout.LayoutParams(-1, (int) (220 * dp), bottom ? Gravity.BOTTOM : Gravity.TOP));
            }
        }

        String size = get(ctx, "clock_size");
        int big = cardStyle ? (size.equals("s") ? 72 : size.equals("l") ? 128 : 100)
                            : (size.equals("s") ? 46 : size.equals("l") ? 84 : 62);
        Typeface face = Typeface.create(cardStyle ? "sans-serif-light" : "sans-serif", Typeface.NORMAL);
        clockColumn = new LinearLayout(ctx);
        clockColumn.setOrientation(LinearLayout.VERTICAL);
        int side = centre ? Gravity.CENTER_HORIZONTAL : right ? Gravity.END : Gravity.START;
        clockColumn.setGravity(side);
        LinearLayout time = new LinearLayout(ctx);
        time.setGravity(Gravity.BOTTOM);
        hours = text(big, 0xFFFFFFFF, face);
        seconds = text(big * 45 / 100, 0xD9FFFFFF, face);
        seconds.setPadding((int) (big * dp / 10), 0, 0, (int) (big * dp / 9));
        if ("off".equals(get(ctx, "clock_seconds"))) seconds.setVisibility(View.GONE);
        time.addView(hours);
        time.addView(seconds);
        date = text(Math.max(18, big * 3 / 10), 0xE6FFFFFF, Typeface.create("sans-serif", Typeface.NORMAL));
        date.setPadding((int) (2 * dp), (int) (4 * dp), (int) (2 * dp), 0);
        if ("off".equals(get(ctx, "clock_date"))) date.setVisibility(View.GONE);
        clockColumn.addView(time);
        clockColumn.addView(date);
        FrameLayout.LayoutParams clockLp;
        if (cardStyle) {
            clockLp = new FrameLayout.LayoutParams(-2, -2, (right ? Gravity.END : Gravity.START) | Gravity.CENTER_VERTICAL);
            clockLp.leftMargin = clockLp.rightMargin = (int) (72 * dp);
        } else {
            clockLp = new FrameLayout.LayoutParams(-2, -2, centre ? Gravity.CENTER
                    : (right ? Gravity.END : Gravity.START) | (bottom ? Gravity.BOTTOM : Gravity.TOP));
            clockLp.setMargins((int) (56 * dp), (int) (44 * dp), (int) (56 * dp), (int) (44 * dp));
        }
        root.addView(clockColumn, clockLp);
    }

    private TextView text(int sp, int color, Typeface face) {
        TextView t = new TextView(ctx);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(face);
        t.setIncludeFontPadding(false);
        t.setShadowLayer(10, 0, 1, 0xB3000000);
        return t;
    }

    void start() {
        files = pictures(ctx);
        tick.run();
        if (!files.isEmpty()) slide.run();
    }

    /** The picked folder's pictures by name (any file name, unlike sync.sh's folder), at most 500. */
    static List<File> pictures(Context c) {
        return pictures(c, folder(c));
    }

    static List<File> pictures(Context c, File dir) {
        List<File> out = new ArrayList<>();
        File[] all = dir == null ? null : dir.listFiles();
        if (all == null) return out;
        java.util.Arrays.sort(all, java.util.Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));
        for (File f : all) {
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (f.isFile() && f.length() > 0 && f.length() <= 20L * 1024 * 1024
                    && (n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp"))) out.add(f);
            if (out.size() == 500) break;
        }
        return out;
    }

    /** FolderActivity's choice, else Pictures/Screensaver, else the folder sync.sh fills. */
    static File folder(Context c) {
        String picked = Options.preferences(c).getString(FolderActivity.FOLDER, null);
        if (picked != null) return new File(picked);
        File shared = new File(android.os.Environment.getExternalStorageDirectory(), "Pictures/Screensaver");
        if (shared.isDirectory()) return shared;   // where the Mac copies photos, so no picking is needed
        File dir = c.getExternalFilesDir(null);
        return dir == null ? null : new File(dir, Media.PICTURES);
    }

    // ---- clock: every second, on the second; nudged a few pixels inwards each minute against burn-in -------

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            Calendar c = Calendar.getInstance();
            boolean h24 = DateFormat.is24HourFormat(ctx);
            hours.setText(DateFormat.format(h24 ? "HH:mm" : "h:mm", c));
            seconds.setText(String.format(Locale.getDefault(), "%02d", c.get(Calendar.SECOND)));
            date.setText(DateFormat.format(DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM"), c));
            if (c.get(Calendar.SECOND) == 0) {
                int m = c.get(Calendar.MINUTE);
                clockColumn.setTranslationX((right ? -1 : 1) * (m % 5) * 4f);
                clockColumn.setTranslationY((bottom ? -1 : 1) * ((m / 5) % 5) * 4f);
            }
            main.postDelayed(this, 1000 - System.currentTimeMillis() % 1000);
        }
    };

    // ---- pictures ------------------------------------------------------------------------------------------

    private final Runnable slide = new Runnable() {
        @Override public void run() {
            File f = next();
            android.util.DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            int w = dm.widthPixels, h = dm.heightPixels;   // decoded at about screen size
            decoder.execute(() -> {
                Bitmap sharp = decode(f, w, h), blur = sharp == null || blurWidth == 0 ? null : blur(sharp, blurWidth);
                main.post(() -> show(sharp, blur));
            });
            main.postDelayed(this, interval);
        }
    };

    /** The next picture: in name order, or shuffled so each is shown once a round and a new round never repeats the last. */
    private File next() {
        if (round.isEmpty()) {
            round.addAll(files);
            if ("shuffle".equals(get(ctx, "order"))) {
                java.util.Collections.shuffle(round);
                if (round.size() > 1 && round.get(0).equals(last)) java.util.Collections.swap(round, 0, round.size() - 1);
            }
        }
        last = round.remove(0);
        return last;
    }

    private void show(Bitmap sharp, Bitmap blur) {
        if (sharp == null) return;
        int next = shown == 1 ? 0 : 1;
        fit(cards[next], sharp);
        cards[next].setImageBitmap(sharp);
        backdrops[next].setImageBitmap(blur);
        // Slow zoom: the picture creeps in for its whole time on screen, through the next transition too.
        ImageView pic = cards[next];
        pic.animate().cancel();
        pic.setScaleX(1f);
        pic.setScaleY(1f);
        if (slowZoom) {
            float to = cardStyle ? 1.04f : 1.08f;   // a card grows past its rounded edge, so less
            pic.animate().scaleX(to).scaleY(to).setDuration(interval + 1100)
                    .setInterpolator(new android.view.animation.LinearInterpolator()).withLayer().start();
        }
        // The incoming layer goes on top of the other photo layer (still under the clock), then animates in.
        FrameLayout in = layers[next], out = shown < 0 ? null : layers[shown];
        in.animate().cancel();
        root.removeView(in);
        root.addView(in, 1);
        in.setAlpha(1f);
        in.setTranslationX(0f);
        in.setScaleX(1f);
        in.setScaleY(1f);
        String effect = out == null ? "fade" : transition;
        android.view.ViewPropertyAnimator a = in.animate().setDuration(out == null ? 600 : 1100)
                .setInterpolator(new AccelerateDecelerateInterpolator()).withLayer();
        int w = root.getWidth();
        switch (effect) {
            case "slide":   // pushes the old picture off to the left
                in.setTranslationX(w);
                a.translationX(0f);
                out.animate().translationX(-w).setDuration(1100).setInterpolator(new AccelerateDecelerateInterpolator()).withLayer().start();
                break;
            case "zoom":    // settles from a little larger while it fades in
                in.setAlpha(0f);
                in.setScaleX(1.12f);
                in.setScaleY(1.12f);
                a.alpha(1f).scaleX(1f).scaleY(1f);
                break;
            case "none":
                a.setDuration(0);
                break;
            default:        // crossfade
                in.setAlpha(0f);
                a.alpha(1f);
        }
        a.withEndAction(() -> {
            if (out == null) return;
            out.setAlpha(0f);
            out.setTranslationX(0f);
        }).start();
        shown = next;
    }

    /** Full screen: fill, or the whole picture over the blur (portrait ones always whole). Card: the card at the picture's shape. */
    private void fit(ImageView card, Bitmap b) {
        if (!cardStyle) {
            card.setScaleType(fill && b.getWidth() >= b.getHeight() ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_CENTER);
            return;
        }
        float dp = ctx.getResources().getDisplayMetrics().density;
        int used = clockColumn.getWidth() + (int) ((72 + 48 + 64) * dp), v = (int) (64 * dp);
        int maxW = Math.max(1, root.getWidth() - used), maxH = Math.max(1, root.getHeight() - 2 * v);
        float ratio = (float) b.getWidth() / b.getHeight();
        int w = maxW, h = Math.round(maxW / ratio);
        if (h > maxH) { h = maxH; w = Math.round(maxH * ratio); }
        ViewGroup.LayoutParams lp = card.getLayoutParams();
        lp.width = w;
        lp.height = h;
        card.setLayoutParams(lp);
    }

    /** The picture upright, decoded at about the screen's size. */
    private static Bitmap decode(File f, int w, int h) {
        int[] size = Photos.size(f);
        if (size == null) return null;
        int rot = Photos.rotation(f);
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = Media.sampleSize(size[0], size[1], w, h);   // size is already upright; the ratio is what counts
        Bitmap b = BitmapFactory.decodeFile(f.getPath(), o);
        if (b == null || rot == 0) return b;
        Matrix m = new Matrix();
        m.postRotate(rot);
        return Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
    }

    /** {@code width} pixels wide (fewer = blurrier), stretched back with filtering: the blur behind everything. */
    private static Bitmap blur(Bitmap b, int width) {
        int h = Math.max(1, width * b.getHeight() / Math.max(1, b.getWidth()));
        Bitmap small = Bitmap.createScaledBitmap(b, width, h, true);
        int up = Math.max(1, 192 / width);   // a second, filtered step smooths the blocks
        return Bitmap.createScaledBitmap(small, width * up, h * up, true);
    }

    void stop() {
        main.removeCallbacksAndMessages(null);
        decoder.shutdownNow();
    }
}

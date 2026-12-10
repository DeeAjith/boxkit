package com.gathin.photodream;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Environment;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * "Photo Clock" on the TV's app list: its settings. OK on a setting steps to its next choice; the folder row
 * browses the TV's storage and USB drives for the pictures; the first row starts Photo Clock to see the result.
 */
public class FolderActivity extends Activity {
    static final String FOLDER = "photo_clock_folder";
    private static final int SETTINGS = 0, DRIVES = 1, BROWSE = 2;

    private final List<Runnable> actions = new ArrayList<>();
    private final List<String> labels = new ArrayList<>();
    private ArrayAdapter<String> adapter;
    private ListView list;
    private int page = SETTINGS;
    private File dir;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        list = new ListView(this);
        int pad = (int) (48 * getResources().getDisplayMetrics().density);
        list.setPadding(pad, pad / 2, pad, pad / 2);
        list.setBackgroundColor(0xFF15161A);
        list.setClipToPadding(false);
        adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, labels);
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, i, id) -> actions.get(i).run());
        setContentView(list);
        if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[] {Manifest.permission.READ_EXTERNAL_STORAGE}, 1);
        settings();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (page == SETTINGS) settings();
    }

    private void begin(int p, String title) {
        page = p;
        setTitle(title);
        actions.clear();
        labels.clear();
    }

    private void row(String label, Runnable action) {
        labels.add(label);
        actions.add(action);
    }

    private void end(int focus) {
        adapter.notifyDataSetChanged();
        list.setSelection(focus);
    }

    private void settings() { settings(0); }

    private void settings(int focus) {
        begin(SETTINGS, "Photo Clock settings");
        row("▶  Start Photo Clock now", () -> startActivity(new Intent(this, PhotoClockActivity.class)));
        File current = PhotoClockView.folder(this);
        row("📁  Photo folder:  " + (current == null ? "none" : current.getPath())
                + "   (" + PhotoClockView.pictures(this).size() + " photos)", this::drives);
        SharedPreferences prefs = Options.preferences(this);
        for (PhotoClockView.Setting s : PhotoClockView.SETTINGS) {
            int at = labels.size();
            String value = PhotoClockView.get(this, s.key);
            int i = Math.max(0, Arrays.asList(s.values).indexOf(value));
            row(s.label + ":  " + s.names[i], () -> {
                prefs.edit().putString(s.key, s.values[(i + 1) % s.values.length]).apply();
                settings(at);
            });
        }
        end(focus);
    }

    private void drives() {
        begin(DRIVES, "Pick a folder");
        row("Internal storage", () -> browse(Environment.getExternalStorageDirectory()));
        File[] drives = new File("/storage").listFiles();
        if (drives != null) for (File f : drives)
            if (!f.getName().equals("emulated") && !f.getName().equals("self") && f.canRead())
                row("USB / card  " + f.getName(), () -> browse(f));
        end(0);
    }

    private void browse(File d) {
        dir = d;
        begin(BROWSE, d.getPath());
        row("✓  Use this folder   (" + PhotoClockView.pictures(this, d).size() + " photos)", () -> {
            Options.preferences(this).edit().putString(FOLDER, d.getPath()).apply();
            Toast.makeText(this, "Photo Clock will show " + d.getPath(), Toast.LENGTH_LONG).show();
            settings(1);
        });
        row("..  Back", this::back);
        File[] subs = d.listFiles(File::isDirectory);
        if (subs != null) {
            Arrays.sort(subs, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
            for (File f : subs) if (!f.getName().startsWith(".")) row("📁  " + f.getName(), () -> browse(f));
        }
        end(0);
    }

    private void back() {
        if (page == SETTINGS) { finish(); return; }
        if (page == DRIVES) { settings(1); return; }
        File up = dir.getParentFile();
        boolean top = up == null || dir.equals(Environment.getExternalStorageDirectory()) || "/storage".equals(up.getPath());
        if (top) drives(); else browse(up);
    }

    @Override
    public void onBackPressed() {
        back();
    }
}

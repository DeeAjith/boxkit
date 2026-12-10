package com.gathin.tvhome;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

/**
 * The phone remote's view of this TV, over adb (callers need WRITE_SECURE_SETTINGS, which the adb shell has):
 *
 *   content query --uri content://com.gathin.tvhome.remote/apps      every app the TV can open
 *   content query --uri content://com.gathin.tvhome.remote/recents   the Recents list, pinned first
 *   content call  --uri content://com.gathin.tvhome.remote --method pin|unpin|close --arg <package>
 *
 * Each row is one column, "line": package TAB label TAB pinned(0/1) TAB base64 PNG icon, so labels with
 * commas survive `content query`'s output format.
 */
public class RemoteProvider extends ContentProvider {
    private static final int ICON_PX = 96;

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        MatrixCursor out = new MatrixCursor(new String[] {"line"});
        for (String row : rows(getContext(), uri.getLastPathSegment())) out.addRow(new Object[] {row});
        return out;
    }

    /** "apps" or "recents" as lines, also sent to the phone by RemoteServer. */
    static List<String> rows(android.content.Context c, String what) {
        List<String> out = new java.util.ArrayList<>();
        PackageManager pm = c.getPackageManager();
        Set<String> pinned = Recents.pinned(c);
        if ("recents".equals(what)) {
            List<String> list = Recents.list(c, 8);
            if (list != null) for (String pkg : list) row(out, pm, pkg, pinned);
        } else if ("apps".equals(what)) {
            TreeMap<String, String> byLabel = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            for (String cat : new String[] {Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
                for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(cat), 0)) {
                    String pkg = r.activityInfo.packageName;
                    if (pkg.equals(c.getPackageName()) || byLabel.containsValue(pkg)) continue;
                    byLabel.put(String.valueOf(r.activityInfo.applicationInfo.loadLabel(pm)) + "\u0000" + pkg, pkg);
                }
            }
            for (String pkg : byLabel.values()) row(out, pm, pkg, pinned);
        }
        return out;
    }

    private static void row(List<String> out, PackageManager pm, String pkg, Set<String> pinned) {
        try {
            ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
            String label = String.valueOf(info.loadLabel(pm)).replaceAll("[\\t\\r\\n]", " ");
            out.add(pkg + "\t" + label + "\t" + (pinned.contains(pkg) ? 1 : 0) + "\t" + png(info.loadIcon(pm)));
        } catch (PackageManager.NameNotFoundException ignored) {
        }
    }

    private static String png(Drawable d) {
        Bitmap b = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, ICON_PX, ICON_PX);
        d.draw(new Canvas(b));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.PNG, 100, bytes);
        return Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP);
    }

    @Override
    public Bundle call(String method, String pkg, Bundle extras) {
        if (pkg == null || pkg.isEmpty()) return null;
        if ("pin".equals(method)) Recents.pin(getContext(), pkg, true);
        else if ("unpin".equals(method)) Recents.pin(getContext(), pkg, false);
        else if ("close".equals(method)) Recents.close(getContext(), pkg);
        return null;
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}

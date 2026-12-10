package com.gathin.tvhome;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Recent apps and pins, shared by the Recents menu on the TV and the phone remote (RemoteProvider). */
final class Recents {
    private Recents() {}

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("recents", Context.MODE_PRIVATE); }

    static Set<String> pinned(Context c) { return new HashSet<>(prefs(c).getStringSet("pinned", Collections.emptySet())); }

    static void pin(Context c, String pkg, boolean on) {
        Set<String> p = pinned(c);
        if (on) p.add(pkg); else p.remove(pkg);
        prefs(c).edit().putStringSet("pinned", p).apply();
    }

    /** Stops the app's processes and takes it off Recents until it is opened again. */
    static void close(Context c, String pkg) {
        ((android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE)).killBackgroundProcesses(pkg);
        prefs(c).edit().putLong("removed:" + pkg, System.currentTimeMillis()).apply();
    }

    /** Pinned apps first, then the most recently used of the last week; only apps that can be opened. Null without usage access. */
    static List<String> list(Context c, int max) {
        android.app.usage.UsageStatsManager usm = (android.app.usage.UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE);
        long now = System.currentTimeMillis();
        List<android.app.usage.UsageStats> stats = new ArrayList<>(usm.queryUsageStats(
                android.app.usage.UsageStatsManager.INTERVAL_BEST, now - 7L * 24 * 3600 * 1000, now));
        if (stats.isEmpty()) return null;
        Collections.sort(stats, (a, b) -> Long.compare(b.getLastTimeUsed(), a.getLastTimeUsed()));
        SharedPreferences prefs = prefs(c);
        Set<String> pinned = pinned(c);
        List<String> order = new ArrayList<>(pinned);
        Collections.sort(order);
        for (android.app.usage.UsageStats u : stats) {
            String pkg = u.getPackageName();
            if (u.getLastTimeUsed() <= prefs.getLong("removed:" + pkg, 0) || order.contains(pkg)) continue;
            order.add(pkg);
        }
        List<String> out = new ArrayList<>();
        for (String pkg : order) {
            if (out.size() >= max + pinned.size()) break;
            if (pkg.equals(c.getPackageName()) || launch(c, pkg) == null) continue;   // services and disabled apps have nothing to open
            out.add(pkg);
        }
        return out;
    }

    static Intent launch(Context c, String pkg) {
        PackageManager pm = c.getPackageManager();
        Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
        return i != null ? i : pm.getLaunchIntentForPackage(pkg);
    }
}

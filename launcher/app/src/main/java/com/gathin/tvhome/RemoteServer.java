package com.gathin.tvhome;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.util.Base64;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import dadb.AdbKeyPair;
import dadb.AdbStream;
import dadb.Dadb;

/**
 * The BoxKit phone remote's receiver. Phones find it on the Wi-Fi (mDNS "_x9remote._tcp"), pair once with a 4-digit
 * code shown on the TV, and then send one command per line over TCP. Button presses and the mouse go into a
 * virtual input device made by the box's own `uinput` tool, reached through the TV's adbd on 127.0.0.1: the only
 * way a non-system app gets real key and cursor input on this firmware. The phone never sees adb.
 *
 * Protocol (UTF-8 lines; replies end in \n):
 *   HELLO <token>          -> OK <tv name> | PAIR?
 *   PAIRREQ                -> SHOWN          (the TV shows a code)
 *   PAIR <code>            -> TOKEN <token> <tv name> | BAD
 *   KEY <code> <0|1>  MOVE <dx> <dy>  WHEEL <n>  CENTER  LAUNCH <pkg>  TEXT <base64>  DEL  MIRROR
 *   PIN|UNPIN|CLOSE <pkg>
 *   APPS | RECENTS         -> rows as RemoteProvider, then END
 *   FILE <bytes> <base64 name> + the bytes -> OK | ERR   (lands in the TV's Download folder)
 */
final class RemoteServer {
    static final int PORT = 7777;
    private static RemoteServer instance;
    static volatile String code;   // the pairing code on screen, null when none

    private final Context ctx;
    private final SharedPreferences prefs;
    private final Object adbLock = new Object();
    private Dadb adb;
    private AdbStream uinput;

    static synchronized void start(Context c) {
        if (instance != null) return;
        instance = new RemoteServer(c.getApplicationContext());
        new Thread(instance::serve, "x9-remote").start();
        new Thread(instance::idleWatch, "x9-idle").start();
    }

    // ---- Photo Clock after 10 idle minutes: this TV won't bind a DreamService, so Home opens it instead ----

    static final long IDLE_MS = 10 * 60_000L;   // ponytail: fixed; make it a theme key if anyone wants another

    private void idleWatch() {
        while (true) {
            try { Thread.sleep(30_000); } catch (InterruptedException e) { return; }
            String power;
            synchronized (adbLock) {
                try { ensureAdb(); power = adb.shell("dumpsys power | grep -E 'mWakefulness=|mLastUserActivityTime'; dumpsys activity activities | grep -m1 ResumedActivity:").getOutput(); } catch (Exception e) { resetAdb(); continue; }
            }
            if (idleEnough(power, android.os.SystemClock.uptimeMillis())) shell("am start -n com.gathin.photodream/.PhotoClockActivity");
        }
    }

    /** Home in front (so no app, no video is ever covered), screen awake, untouched for IDLE_MS by the power manager's clock. */
    static boolean idleEnough(String power, long now) {
        java.util.regex.Matcher last = java.util.regex.Pattern.compile("mLastUserActivityTime[^=]*=(\\d+)").matcher(power);
        if (!last.find() || !power.contains("mWakefulness=Awake") || !power.contains("com.gathin.tvhome/")) return false;
        return now - Long.parseLong(last.group(1)) >= IDLE_MS;
    }

    private RemoteServer(Context c) {
        ctx = c;
        prefs = c.getSharedPreferences("x9remote", Context.MODE_PRIVATE);
    }

    static String name() { return Build.MODEL.replace('_', ' '); }

    private void serve() {
        while (true) {
            try (ServerSocket ss = new ServerSocket(PORT)) {
                advertise();
                while (true) {
                    Socket s = ss.accept();
                    new Thread(() -> handle(s), "x9-remote-client").start();
                }
            } catch (IOException e) {
                try { Thread.sleep(5000); } catch (InterruptedException ignored) { return; }
            }
        }
    }

    private void advertise() {
        NsdServiceInfo info = new NsdServiceInfo();
        info.setServiceName(name());
        info.setServiceType("_x9remote._tcp");
        info.setPort(PORT);
        ((NsdManager) ctx.getSystemService(Context.NSD_SERVICE)).registerService(info, NsdManager.PROTOCOL_DNS_SD,
                new NsdManager.RegistrationListener() {
                    @Override public void onServiceRegistered(NsdServiceInfo i) {}
                    @Override public void onRegistrationFailed(NsdServiceInfo i, int e) {}
                    @Override public void onServiceUnregistered(NsdServiceInfo i) {}
                    @Override public void onUnregistrationFailed(NsdServiceInfo i, int e) {}
                });
    }

    // ---- one phone ------------------------------------------------------------------------------------------

    private void handle(Socket s) {
        try (Socket sock = s) {
            sock.setTcpNoDelay(true);
            InputStream in = new BufferedInputStream(sock.getInputStream());
            OutputStream out = sock.getOutputStream();
            boolean authed = false;
            String line;
            while ((line = readLine(in)) != null) {
                String[] a = line.split(" ", 3);
                String cmd = a[0];
                if (!authed) {
                    if (cmd.equals("HELLO") && a.length > 1 && tokens().contains(a[1])) { authed = true; reply(out, "OK " + name()); }
                    else if (cmd.equals("HELLO")) reply(out, "PAIR?");
                    else if (cmd.equals("PAIRREQ")) { showCode(); reply(out, "SHOWN"); }
                    else if (cmd.equals("PAIR") && a.length > 1 && code != null && code.equals(a[1])) {
                        String t = newToken();
                        code = null;
                        PairActivity.close();
                        authed = true;
                        reply(out, "TOKEN " + t + " " + name());
                    } else if (cmd.equals("PAIR")) reply(out, "BAD");
                    else return;   // anything else before pairing: hang up
                    continue;
                }
                run(cmd, a, in, out);
            }
        } catch (IOException ignored) {
        }
    }

    private void run(String cmd, String[] a, InputStream in, OutputStream out) throws IOException {
        switch (cmd) {
            case "KEY": inject("1," + num(a[1]) + "," + num(a[2])); break;
            case "MOVE": inject("2,0," + num(a[1]) + ",2,1," + num(a[2])); break;
            case "WHEEL": inject("2,8," + num(a[1])); break;
            case "CENTER":   // slam into the top-left corner, then one step to the middle of 1920x1080
                inject("2,0,-5000,2,1,-5000");
                try { Thread.sleep(300); } catch (InterruptedException ignored) {}
                inject("2,0,960,2,1,540");
                break;
            case "LAUNCH": {
                Intent i = Recents.launch(ctx, a[1]);
                if (i != null) ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                break;
            }
            case "MIRROR":
                ctx.startActivity(new Intent().setComponent(new ComponentName("com.softwinner.miracastReceiver",
                        "com.softwinner.miracastReceiver.Miracast")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                break;
            case "TEXT": {
                String t = new String(Base64.decode(a[1], Base64.DEFAULT), StandardCharsets.UTF_8)
                        .replace("%", "\\%").replace(" ", "%s").replace("'", "'\\''");
                shell("input text '" + t + "'");
                break;
            }
            case "DEL": shell("input keyevent KEYCODE_DEL"); break;
            case "PIN": Recents.pin(ctx, pkg(a[1]), true); break;
            case "UNPIN": Recents.pin(ctx, pkg(a[1]), false); break;
            case "CLOSE": Recents.close(ctx, pkg(a[1])); shell("am force-stop " + pkg(a[1])); break;
            case "APPS": case "RECENTS": {
                StringBuilder b = new StringBuilder();
                for (String row : RemoteProvider.rows(ctx, cmd.equals("APPS") ? "apps" : "recents")) b.append(row).append('\n');
                reply(out, b.append("END").toString());
                break;
            }
            case "FILE": reply(out, file(Long.parseLong(a[1]), new String(Base64.decode(a[2], Base64.DEFAULT), StandardCharsets.UTF_8), in) ? "OK" : "ERR"); break;
            default: break;
        }
    }

    private boolean file(long size, String name, InputStream in) throws IOException {
        String path = "/sdcard/Download/" + new File(name).getName().replace("'", "_");
        InputStream body = new Bounded(in, size);
        boolean ok;
        try {
            synchronized (adbLock) {
                ensureAdb();
                adb.push(okio.Okio.source(body), path, 0644, System.currentTimeMillis());
            }
            shell("am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d 'file://" + path + "'");
            ok = true;
        } catch (Exception e) {
            ok = false;
        }
        while (body.read() >= 0) { /* drain what the phone still sends */ }
        return ok;
    }

    // ---- input and shell through the TV's own adbd -------------------------------------------------------

    private static final String REGISTER = "{\"id\":1,\"command\":\"register\",\"name\":\"X9 Phone Remote\",\"vid\":4660,\"pid\":22136,"
            + "\"bus\":\"usb\",\"configuration\":[{\"type\":100,\"data\":[1,2]},"
            + "{\"type\":101,\"data\":[272,273,103,108,105,106,353,158,172,114,115,116]},{\"type\":102,\"data\":[0,1,8]}]}\n";

    private void ensureAdb() throws Exception {
        if (adb != null) return;
        File priv = new File(ctx.getFilesDir(), "adbkey"), pub = new File(ctx.getFilesDir(), "adbkey.pub");
        if (!priv.exists()) AdbKeyPair.Companion.generate(priv, pub);
        adb = Dadb.Companion.create("127.0.0.1", 5555, AdbKeyPair.Companion.read(priv, pub));
    }

    private void inject(String events) {
        String json = "{\"id\":1,\"command\":\"inject\",\"events\":[" + events + ",0,0,0]}\n";
        synchronized (adbLock) {
            for (int attempt = 0; attempt < 2; attempt++) {
                try {
                    ensureAdb();
                    if (uinput == null) {
                        uinput = adb.open("shell:uinput -");
                        uinput.getSink().writeUtf8(REGISTER).flush();
                        Thread.sleep(150);   // let the device appear before its first event
                    }
                    uinput.getSink().writeUtf8(json).flush();
                    return;
                } catch (Exception e) {
                    resetAdb();
                }
            }
        }
    }

    private void shell(String cmd) {
        synchronized (adbLock) {
            try { ensureAdb(); adb.shell(cmd); } catch (Exception e) { resetAdb(); }
        }
    }

    private void resetAdb() {
        try { if (uinput != null) uinput.close(); } catch (Exception ignored) {}
        try { if (adb != null) adb.close(); } catch (Exception ignored) {}
        uinput = null;
        adb = null;
    }

    // ---- pairing -------------------------------------------------------------------------------------------

    private void showCode() {
        code = String.format(java.util.Locale.ROOT, "%04d", new SecureRandom().nextInt(10000));
        ctx.startActivity(new Intent(ctx, PairActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private Set<String> tokens() { return prefs.getStringSet("tokens", new HashSet<>()); }

    private synchronized String newToken() {
        byte[] b = new byte[16];
        new SecureRandom().nextBytes(b);
        String t = Base64.encodeToString(b, Base64.NO_WRAP | Base64.URL_SAFE | Base64.NO_PADDING);
        Set<String> all = new HashSet<>(tokens());
        all.add(t);
        prefs.edit().putStringSet("tokens", all).apply();
        return t;
    }

    // ---- small helpers -------------------------------------------------------------------------------------

    private static String num(String s) { return String.valueOf(Integer.parseInt(s.trim())); }

    private static String pkg(String s) {
        if (!s.matches("[A-Za-z0-9._]+")) throw new IllegalArgumentException(s);
        return s;
    }

    private static void reply(OutputStream out, String s) throws IOException {
        out.write((s + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private static String readLine(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        int c;
        while ((c = in.read()) >= 0 && c != '\n') {
            if (b.size() > 64 * 1024) throw new IOException("line too long");
            b.write(c);
        }
        if (c < 0 && b.size() == 0) return null;
        return b.toString("UTF-8").trim();
    }

    /** The next [size] bytes of a stream, then end of stream. */
    private static final class Bounded extends InputStream {
        private final InputStream in;
        private long left;
        Bounded(InputStream in, long size) { this.in = in; left = size; }
        @Override public int read() throws IOException {
            if (left <= 0) return -1;
            int c = in.read();
            if (c >= 0) left--; else left = 0;
            return c;
        }
        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (left <= 0) return -1;
            int n = in.read(b, off, (int) Math.min(len, left));
            if (n > 0) left -= n; else left = 0;
            return n;
        }
    }
}

package vn.custom.sysui;

import android.content.pm.PackageManager;
import rikka.shizuku.Shizuku;

class Shell {
    static boolean ready() {
        try { return Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED; }
        catch (Exception e) { return false; }
    }
    static Process start(String cmd) throws Exception {
        java.lang.reflect.Method m = Shizuku.class.getDeclaredMethod("newProcess", String[].class, String[].class, String.class);
        m.setAccessible(true);
        return (Process) m.invoke(null, new String[]{"sh", "-c", cmd}, null, null);
    }
    static void run(String cmd) {
        new Thread(() -> {
            try { start(cmd).waitFor(); } catch (Exception e) { android.util.Log.e("CSUI", cmd, e); }
        }).start();
    }
    static String read(String cmd) {
        try (java.util.Scanner in = new java.util.Scanner(start(cmd).getInputStream()).useDelimiter("\\A")) {
            return in.hasNext() ? in.next() : "";
        } catch (Exception e) { return ""; }
    }
    static void block(boolean on) { run("cmd statusbar send-disable-flag " + (on ? "statusbar-expansion" : "none")); }
}

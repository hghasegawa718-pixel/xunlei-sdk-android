package com.coretools.magnet.line;

import android.content.Context;
import android.util.Log;
import org.json.JSONObject;
import java.lang.reflect.Method;

/** 迅雷试用加速（免登录）：getTrialKey -> commitTrialKey -> speedup_v10 -> token */
public final class XunleiTrial {
    private static final String TAG = "XunleiTrial";
    public static volatile String overridePeer, overrideGuid;

    private static String randPeer() {
        String a = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
        java.util.Random r = new java.util.Random();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 16; i++) b.append(a.charAt(r.nextInt(36)));
        return b.toString();
    }
    private static String randGuid() {
        String a = "0123456789abcdef";
        java.util.Random r = new java.util.Random();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 32; i++) b.append(a.charAt(r.nextInt(16)));
        return b.toString();
    }

    private static String peerId(Context ctx) {
        try {
            Class<?> u = Class.forName("com.xunlei.downloadlib.android.XLUtil");
            return (String) u.getMethod("getPeerid", Context.class).invoke(null, ctx);
        } catch (Throwable t) { return null; }
    }

    private static String guid(Context ctx) {
        try {
            Class<?> u = Class.forName("com.xunlei.downloadlib.android.XLUtil");
            Object gi = u.getMethod("generateGuid", Context.class).invoke(null, ctx);
            return gi == null ? null : (String) gi.getClass().getField("mGuid").get(gi);
        } catch (Throwable t) { return null; }
    }

    public static String token(Context ctx, String name, String hash, int index, long size,
                               String gcid, String cid) {
        try {
            Class<?> xl = Class.forName("com.xunlei.downloadlib.android.XlManager");
            JSONObject j = new JSONObject();
            j.put("name", name);
            j.put("hash", hash);
            j.put("index", index);
            j.put("size", size);
            j.put("gcid", gcid);
            j.put("cid", cid);
            j.put("peer_id", overridePeer != null ? overridePeer : randPeer());
            j.put("guid", overrideGuid != null ? overrideGuid : randGuid());
            Object r = xl.getMethod("getTrialKey", JSONObject.class).invoke(null, j);
            if (r == null) { Log.w(TAG, "getTrialKey null"); return null; }
            Object[] a = (Object[]) r;
            String tk = String.valueOf(a[0]);
            String seq = String.valueOf(a[1]);
            Log.i(TAG, "getTrialKey=" + tk + " seq=" + seq);
            Object verify = xl.getMethod("commitTrialKey", JSONObject.class, String.class, String.class)
                    .invoke(null, j, tk, seq);
            Log.i(TAG, "commit len=" + (verify == null ? "null" : String.valueOf(verify).length()));
            Method sm = xl.getDeclaredMethod("speedup_v10", JSONObject.class);
            sm.setAccessible(true);
            Object tok = sm.invoke(null, j);
            if (tok == null) { Log.w(TAG, "speedup_v10 null"); return null; }
            Log.i(TAG, "speedup_v10 token len=" + String.valueOf(tok).length());
            return String.valueOf(tok);
        } catch (Throwable t) {
            Log.w(TAG, "trial err " + t, t);
            return null;
        }
    }


    /** trial_map.txt format: hash|gcid|cid|name|size|index */
    public static String[] lookup(Context ctx, String hash) {
        try {
            java.io.File f = new java.io.File(ctx.getFilesDir(), "trial_map.txt");
            if (!f.exists()) return null;
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(f));
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith(hash)) {
                    String[] a = line.split("\\|");
                    r.close();
                    if (a.length >= 6) return new String[]{a[1], a[2], a[3], a[4], a[5]};
                }
            }
            r.close();
        } catch (Throwable t) { Log.w(TAG, "lookup err " + t); }
        return null;
    }

    public static boolean apply(Object loader, long taskId, String token) {
        try {
            Method m = loader.getClass().getMethod("setAccelerateToken",
                    long.class, int.class, long.class, int.class, String.class);
            Object r = m.invoke(loader, taskId, 1, taskId, 2, token);
            Log.i(TAG, "setAccelerateToken -> " + r);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "apply err " + t);
            return false;
        }
    }
}

package com.coretools.magnet.line;

import android.content.Context;
import android.util.Base64;
import android.util.Log;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.HashMap;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 悟空下载 PaidMagnetApi 的指纹查询（30.09 起完全匿名免登录）：
 *   1) 匿名开户：GET  http://app.1foo.com/api/user/randomRegister  -> code
 *                POST http://app.1foo.com/api/user/randomLogin     -> UserInfo{id,token,access_token}
 *      请求头：appid=1666533323 / udid(32位随机) / time / sign=AES256CBC(udid+time+"0FDA9D0274822C6E0284971446965AA3")
 *   2) 指纹：POST https://magnet-api-v2.8yy.app/api/v3/app/MagnetV2/fingerprint
 *      body {"q": AES256CBC(JSON{hash,index,package_name,version_name,version_code,app_name})}
 *      headers: uid/token/access-token（匿名账号的）
 *      resp.data: AES256CBC 密文 → {hash,index,size,cid,gcid}，index 为种子内 0 基文件序号
 *   账号三行缓存到 filesDir/wk_api.txt；没有或过期(4005)时自动重新匿名开户，不需要任何人工登录。
 */
public final class WkFingerprint {
    private static final String TAG = "WkFingerprint";
    private static final String BASE = "https://magnet-api-v2.8yy.app/api/v3/app/MagnetV2/";
    private static final String VIP_BASE = "http://app.1foo.com";
    private static final String APP_ID = "1666533323";
    private static final String SIGN_SALT = "0FDA9D0274822C6E0284971446965AA3";
    private static final String ENC_KEY = "xS544RXNm0P4JVLHIEsTqJNzDbZhiLjr";
    private static final String ENC_IV  = "KXTUDEdBs9zGlvy7";
    private static final String DEC_KEY = "xSdddRXNm0P5689HI34TqJNzDb666666";
    private static final String DEC_IV  = "dgjsJhf58aFlOk15";
    private static final String UDID_CHARS = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ";

    private static final Map<String, String[]> CACHE = new HashMap<String, String[]>();
    private static final Object PROVISION_LOCK = new Object();
    private static long lastProvisionAt = 0;

    private static byte[] aes(int mode, String key, String iv, byte[] data) throws Exception {
        Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
        c.init(mode, new SecretKeySpec(key.getBytes("UTF-8"), "AES"),
                new IvParameterSpec(iv.getBytes("UTF-8")));
        return c.doFinal(data);
    }

    private static String encB64(String plain) throws Exception {
        return Base64.encodeToString(aes(Cipher.ENCRYPT_MODE, ENC_KEY, ENC_IV, plain.getBytes("UTF-8")), Base64.NO_WRAP);
    }

    private static String sign(String udid, long timeSec) throws Exception {
        return encB64(udid + timeSec + SIGN_SALT);
    }

    private static String randUdid() {
        java.util.Random r = new java.util.Random();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 32; i++) b.append(UDID_CHARS.charAt(r.nextInt(UDID_CHARS.length())));
        return b.toString();
    }

    private static String[] readCreds(Context ctx) {
        try {
            File f = new File(ctx.getFilesDir(), "wk_api.txt");
            if (!f.exists()) return null;
            BufferedReader r = new BufferedReader(new FileReader(f));
            String uid = r.readLine(), token = r.readLine(), access = r.readLine();
            r.close();
            if (uid == null || token == null || access == null) return null;
            uid = uid.trim(); token = token.trim(); access = access.trim();
            if (uid.length() == 0 || token.length() == 0 || access.length() == 0) return null;
            return new String[]{uid, token, access};
        } catch (Throwable t) { return null; }
    }

    private static void writeCreds(Context ctx, String[] cr) {
        try {
            File f = new File(ctx.getFilesDir(), "wk_api.txt");
            FileWriter w = new FileWriter(f, false);
            w.write(cr[0] + "\n" + cr[1] + "\n" + cr[2] + "\n");
            w.close();
        } catch (Throwable t) { Log.w(TAG, "save creds err " + t); }
    }

    private static String[] http(String method, String url, byte[] body, Map<String, String> headers) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(8000);
        c.setReadTimeout(18000);
        c.setRequestProperty("User-Agent", "okhttp/3.12.8");
        for (Map.Entry<String, String> e : headers.entrySet()) c.setRequestProperty(e.getKey(), e.getValue());
        if (body != null) {
            c.setDoOutput(true);
            OutputStream os = c.getOutputStream();
            os.write(body);
            os.close();
        }
        int code = c.getResponseCode();
        InputStream is = code >= 400 ? c.getErrorStream() : c.getInputStream();
        String text = readAll(is);
        c.disconnect();
        return new String[]{String.valueOf(code), text == null ? "" : text};
    }

    /** 匿名开户：randomRegister → randomLogin → 保存三行凭据。 */
    private static String[] provision(Context ctx) {
        synchronized (PROVISION_LOCK) {
            long now = System.currentTimeMillis();
            if (now - lastProvisionAt < 1500) return readCreds(ctx);
            lastProvisionAt = now;
            try {
                String udid = randUdid();
                long t1 = now / 1000;
                Map<String, String> h = new HashMap<String, String>();
                h.put("appid", APP_ID); h.put("udid", udid);
                h.put("time", String.valueOf(t1)); h.put("sign", sign(udid, t1));
                String[] reg = http("GET", VIP_BASE + "/api/user/randomRegister", null, h);
                JSONObject j1 = new JSONObject(reg[1]);
                if (j1.optInt("code") != 200) { Log.w(TAG, "randomRegister " + reg[0] + " " + reg[1]); return null; }
                String code = j1.optString("data");
                if (code.length() == 0) return null;

                long t2 = System.currentTimeMillis() / 1000;
                Map<String, String> h2 = new HashMap<String, String>();
                h2.put("appid", APP_ID); h2.put("udid", udid); h2.put("Content-Type", "application/x-www-form-urlencoded");
                h2.put("time", String.valueOf(t2)); h2.put("sign", sign(udid, t2));
                byte[] form = ("code=" + URLEncoder.encode(code, "UTF-8")).getBytes("UTF-8");
                String[] login = http("POST", VIP_BASE + "/api/user/randomLogin", form, h2);
                JSONObject j2 = new JSONObject(login[1]);
                if (j2.optInt("code") != 200) { Log.w(TAG, "randomLogin " + login[0] + " " + login[1]); return null; }
                JSONObject d = j2.optJSONObject("data");
                if (d == null) return null;
                String uid = d.optString("id"), token = d.optString("token"), access = d.optString("access_token");
                if (uid.length() == 0 || token.length() == 0 || access.length() == 0) return null;
                String[] cr = new String[]{uid, token, access};
                writeCreds(ctx, cr);
                Log.i(TAG, "匿名账号已自动开户 uid=" + uid + " (randomRegister→randomLogin)");
                return cr;
            } catch (Throwable t) {
                Log.w(TAG, "provision err " + t);
                return null;
            }
        }
    }

    private static String[] callFingerprint(String[] cr, String hash, int index) throws Exception {
        JSONObject body = new JSONObject();
        body.put("hash", hash);
        body.put("index", index);
        body.put("package_name", "com.yfoo.wkDownloader");
        body.put("version_name", "1.6.4");
        body.put("version_code", "164");
        body.put("app_name", "悟空下载");
        String q = encB64(body.toString());
        JSONObject req = new JSONObject();
        req.put("q", q);
        Map<String, String> h = new HashMap<String, String>();
        h.put("Content-Type", "application/json; charset=utf-8");
        h.put("Accept", "application/json");
        h.put("uid", cr[0]); h.put("token", cr[1]); h.put("access-token", cr[2]);
        return http("POST", BASE + "fingerprint", req.toString().getBytes("UTF-8"), h);
    }

    /** @param index 种子内 0 基文件序号；返回 {gcid, cid, size} 或 null */
    public static String[] fetch(Context ctx, String hash, int index) {
        String h = hash == null ? "" : hash.toUpperCase();
        String ck = h + "#" + index;
        synchronized (CACHE) { String[] v = CACHE.get(ck); if (v != null) return v; }
        try {
            String[] cr = readCreds(ctx);
            if (cr == null) cr = provision(ctx);
            if (cr == null) return null;

            String[] resp = callFingerprint(cr, h, index);
            JSONObject j = null;
            try { j = new JSONObject(resp[1]); } catch (Throwable ignore) { }
            boolean authFail = j != null && (j.optInt("code") == 4005
                    || (j.optInt("code") == 400 && (j.optString("msg").contains("登录")
                        || "err001".equals(j.optString("desc")))));
            if (authFail) {
                Log.i(TAG, "凭据失效，重新匿名开户 " + resp[1]);
                cr = provision(ctx);
                if (cr == null) return null;
                resp = callFingerprint(cr, h, index);
                j = null;
                try { j = new JSONObject(resp[1]); } catch (Throwable ignore) { }
            }
            if (j == null) { Log.w(TAG, "http " + resp[0] + " " + resp[1]); return null; }
            // SHub 偶发查询超时：再试一次
            if (j.optInt("code") == 504) {
                Thread.sleep(1200);
                resp = callFingerprint(cr, h, index);
                j = new JSONObject(resp[1]);
            }
            if (j.optInt("code") != 200) { Log.w(TAG, "api " + resp[1]); return null; }
            Object data = j.opt("data");
            if (!(data instanceof String)) return null;
            byte[] dec = aes(Cipher.DECRYPT_MODE, DEC_KEY, DEC_IV, Base64.decode((String) data, Base64.DEFAULT));
            JSONObject fj = new JSONObject(new String(dec, "UTF-8"));
            String gcid = fj.optString("gcid"), cid = fj.optString("cid");
            long size = fj.optLong("size");
            if (gcid.length() != 40 || cid.length() != 40 || size <= 0) return null;
            String[] v = new String[]{gcid, cid, String.valueOf(size)};
            synchronized (CACHE) { CACHE.put(ck, v); }
            Log.i(TAG, "fingerprint " + h + "#" + index + " -> " + gcid + " / " + cid + " size=" + size);
            return v;
        } catch (Throwable t) { Log.w(TAG, "fetch err " + t); return null; }
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        StringBuilder b = new StringBuilder();
        String line;
        while ((line = r.readLine()) != null) b.append(line);
        r.close();
        return b.toString();
    }
}

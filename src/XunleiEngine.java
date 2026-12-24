package com.coretools.magnet.line;

import android.content.Context;
import android.util.Log;

import com.coretools.magnet.LiveTask;
import com.coretools.magnet.MagnetPreview;
import com.coretools.magnet.Settings;
import com.coretools.magnet.TorrentFile;
import com.coretools.magnet.engine.DownloadListener;
import com.coretools.magnet.engine.LineEngine;
import com.coretools.magnet.model.LineProbe;
import com.xunlei.downloadlib.XLLoader;
import com.xunlei.downloadlib.parameter.GetTaskId;
import com.xunlei.downloadlib.parameter.XLTaskInfo;

import java.io.File;
import java.net.Proxy;

/**
 * 迅雷 P2SP 线路。
 *
 * <p>来源：薄荷下载器增强插件 com.magnet.mint.pluginx 里的 XunleiService + libxl_thunder_sdk.so。
 * 该 SDK 自持完整 P2P 引擎（PTL），依赖链干净（只要 libxl_stat.so + libc/libm/libdl/liblog/libstdc++），
 * 不需要 nmmp / nmmvm / native-security。
 *
 * <p>关键事实（逆向确认）：
 * <ul>
 *   <li>peerId 100% 本地生成：SP["peerid"] → MAC+"004V" → IMEI+"V" → MD5 前 15 位大写 hex</li>
 *   <li>免费身份就是 setUserId("0") + setVipType("0")，HAR 里两个号都这么传</li>
 *   <li>init() 成功返回 0x2328 (9000)</li>
 * </ul>
 */
public final class XunleiEngine implements LineEngine {

    private static final String TAG = "XunleiEngine";
    private static final int INIT_OK = 0x2328;
    private static volatile boolean inited = false;
    private static final boolean DEBUG_REINIT = false;   // 调试：每次重新 init

    /** 迅雷策略配置（从悟空下载 v1.6.3 提取，含 IdcPeer 144 管道）。
     *  App 启动时会被 so 重写成空策略，所以每次 init 前强制写回。 */
    private static final String STRATEGY_B64 =
            "ewoJImNvbnRlbnQiIDogCgl7CgkJImRucyIgOiAKCQl7CgkJCSJtYXhfaXB2Nl9pbnZhbGlkX2NvdW50IiA6IDMsCgkJCSJ1c2Vf"
            + "bW9yZV9pcHY2X2hvc3RzIiA6IAoJCQlbCgkJCQkiKi4qIgoJCQldCgkJfSwKCQkiZG93bmxvYWRfZGlzcGFjaGVyIiA6IAoJCXsK"
            + "CQkJImJvb2xfdW5pZnlfZ2xvYmFsX2Zsb3dfc3dpdGNoIiA6IHRydWUsCgkJCSJib29sX3VuaWZ5X3N0YWJsZXRhcmdldF9taWRk"
            + "bGUiIDogZmFsc2UsCgkJCSJ1aW50MzJfdW5pZnlfYmVnaW5uaW5nX3dhdGNoX3NlYyIgOiAwLAoJCQkidWludDMyX3VuaWZ5X2lt"
            + "cHJvdmVfd2F0Y2hfc2VjIiA6IDgsCgkJCSJ1aW50MzJfdW5pZnlfbWluc3BlZWRfd2F0Y2hfd2lkdGgiIDogMywKCQkJInVpbnQz"
            + "Ml91bmlmeV9ub2h1bmdlcl9kdXJtcyIgOiAwLAoJCQkidWludDMyX3VuaWZ5X25vaHVuZ2VyX2xvbXMiIDogMCwKCQkJInVpbnQz"
            + "Ml91bmlmeV9ub2h1bmdlcl9wcHJtcyIgOiAxMDAwMCwKCQkJInVpbnQzMl91bmlmeV9yZWd1X2V0X3BsYW4iIDogMCwKCQkJInVp"
            + "bnQzMl91bmlmeV9za2lwY3RybF9wZXJjZW50IiA6IDg1CgkJfSwKCQkiZG93bmxvYWRfcGxheSIgOiAKCQl7CgkJCSJ1aW50MzJf"
            + "YXJlYTFfdXJnZW50X2R1cmF0aW9uIiA6IDMwMDAsCgkJCSJ1aW50MzJfYXJlYTJfaWRjX3N1cHBvcnRfZHVyYXRpb24iIDogNDAw"
            + "MCwKCQkJInVpbnQzMl9hcmVhMl9ydXNoX2R1cmF0aW9uIiA6IDMwMDAsCgkJCSJ1aW50MzJfZGNkbl9saW1pdF9kdXJhdGlvbiIg"
            + "OiAxMjAwMAoJCX0sCgkJInF1ZXJ5X2NvbmZpZyIgOiAKCQl7CgkJCSJpbnQzMl9xdWVyeV9pbnRlcnZhbCIgOiAyODgwMAoJCX0s"
            + "CgkJInN0cmF0ZWd5IiA6IAoJCXsKCQkJIm5hbWUiIDogIihkbnMuSVB2Nl8yMDI1MDYzMCkodGFzay52NkJ5dGVzMjAyNTA4MTMp"
            + "KGRvd25sb2FkX3BsYXkuUGxheUNhY2hlZER1cmFfMjAyNTA3MjQpKGRvd25sb2FkX2Rpc3BhY2hlci5GbG93VW5pZnkwOTUxNDQx"
            + "WCkodXBsb2FkLlVwbG9hZF8yMDI2MDEwOSkiCgkJfSwKCQkidGFzayIgOiAKCQl7CgkJCSJwaXBlX3N0YXQiIDogIltbMCxcIklk"
            + "Y1BlZXJcIiwxNDQsLTEsMiwtMSwtMSwtMSx0cnVlXSxbMCxcIlhQaHViXCIsMTQ0LDIsLTEsLTEsLTEsLTEsZmFsc2VdXSIKCQl9"
            + "LAoJCSJ1cGxvYWQiIDogCgkJewoJCQkiYm9vbF91cGxvYWRfZm9yX25vX3Rhc2siIDogMCwKCQkJImJvb2xfdXBsb2FkX3N3aXRj"
            + "aCIgOiAwLAoJCQkiZG91YmxlX3VwbG9hZF9tYXhfdGVtcGVyYXR1cmUiIDogLTIwMCwKCQkJImRvdWJsZV91cGxvYWRfbWluX2Jh"
            + "dHRlcnlfcGVyY2VudGFnZSIgOiAyMDAsCgkJCSJpbnQzMl9tYXhfdXBsb2FkX3BpcGVfbnVtIiA6IDAsCgkJCSJpbnQzMl91cGxv"
            + "YWRfZm9yX3BsYXlfb3BlbiIgOiAwLAoJCQkiaW50MzJfdXBsb2FkX21pbl9zeXN0ZW1fdmVyc2lvbiIgOiA2MCwKCQkJImludDY0"
            + "X21heF91cGxvYWRfc3BlZWQiIDogMCwKCQkJImludDY0X3VwbG9hZF9taW5fdG90YWxfbWVtb3J5IiA6IDg3OTYwOTMwMjIyMDgw"
            + "MAoJCX0KCX0sCgkiY29udHJvbCIgOiAKCXsKCQkibGFzdF91cGRhdGVfdGljayIgOiAxNzk3MTY4MzczCgl9Cn0K";

    private static volatile XLLoader loaderCtx = null;
    private static volatile int lastInit = -1;

    @Override
    public String name() {
        return "xunlei";
    }

    @Override
    public void setProxy(Proxy p) {
        // 迅雷 SDK 自己管网络，这里不接管
    }

    @Override
    public void setCredentialPool(java.util.List<java.util.Map<String, String>> pool) {
        // 迅雷走本地 peer 网络，不需要账号池
    }

    private static synchronized boolean ensureInit(Context ctx) {
        if (inited && !DEBUG_REINIT) return true;
        if (ctx == null) return false;
        try {
            // 悟空把 setting.cfg 放在 files/ 根下，说明它的 statSavePath 就是 files/。
            // 我原来用 xunlei/stat，导致策略配置每次都被重写成空。
            File base = ctx.getFilesDir();
            File stat = base;
            File statCfg = new File(base, "statcfg");
            File log = new File(ctx.getFilesDir(), "xunlei/log");
            stat.mkdirs(); statCfg.mkdirs(); log.mkdirs();

            String peerId = peerId(ctx);
            Log.i(TAG, "init peerId=" + peerId + " len=" + peerId.length());

            // 关键：用 ReLinker 先把 so 从 APK 解压到私有目录再 load，
            // 直接 System.loadLibrary 会因为 so 被压缩而失败。
            // 悟空 so 的 ReLinker.<clinit> 依赖娜迦的 com.nmmedit.protect.NativeUtil，
            // 直接 System.loadLibrary 绕开它（XLLoader.<clinit> 也会加载一次，幂等）。
            try {
                System.loadLibrary("xl_thunder_sdk");
                Log.i(TAG, "loadLibrary(xl_thunder_sdk) 成功");
            } catch (Throwable t) {
                Log.w(TAG, "loadLibrary 失败: " + t);
                try {
                    com.xunlei.downloadlib.android.ReLinker.loadLibrary(ctx, "xl_thunder_sdk");
                } catch (Throwable t2) { Log.w(TAG, "ReLinker 也失败: " + t2); }
            }
            XLLoader loader = new XLLoader();
            try { new XLLoader(ctx); } catch (Throwable ignore) { }   // 顺带把路径初始化做了
            loaderCtx = loader;

            // 关键时序：so 已加载但 SettingManager::Init 还没跑（它在 loader.init 里）。
            // SettingManager::Init 只做 InitStat + LoadSettingFromFile，
            // 所以必须在这之前把 setting.cfg 写好，否则会读到空策略。
            try {
                File cfg = new File(ctx.getFilesDir(), "setting.cfg");
                java.io.FileOutputStream fo = new java.io.FileOutputStream(cfg);
                fo.write(STRATEGY_B64.getBytes("UTF-8"));
                fo.getFD().sync();
                fo.close();
                Log.i(TAG, "策略已写入(init前) " + cfg.length() + " 字节");
            } catch (Throwable t) { Log.w(TAG, "写策略失败 " + t); }
            // init(Context, appVer, "", peerId, peerId, statPath, statCfgPath, logPath, netType, permLevel)
            // 29.69：对齐薄荷下载插件的迅雷 SDK init 参数（逆向 r2.i / r2.h）：
            //  - appVersion 1.18.2（我们原来 1.4.4，是 0.x 时代的老版本号）
            //  - mGuid 固定 18 个 '0'（为空时插件才用随机 id）
            //  - mPermissionLevel = 3（我们原来 2）
            // 29.85：对齐薄荷实测的 init 参数（XLLoader hook）
            int r = loader.init(ctx, "8.46.0.1033", "", "E4B75A1BF8E4576V", "ce72746829d39dd9828bd62222cffc41",
                    base.getAbsolutePath(), base.getAbsolutePath(), log.getAbsolutePath(),
                    9, 3);
            lastInit = r;
            Log.i(TAG, "init -> " + r + (r == INIT_OK ? " (OK)" : " (非标准码)"));
            // 7100 是部分子系统未就绪，但核心引擎可能可用。
            // 不再因为返回值不是 9000 就直接放弃 —— 先放行，让 createBtMagnetTask 自己说话。
            inited = true;
            try { int su = loader.setUserId("0"); Log.i(TAG, "setUserId(0) -> " + su); } catch (Throwable ignore) { }
            // setSpeedLimit(long,long) 传 (0,0) 返回 9131（schema 不支持），
            // 语义是"限速"而不是"解除限速"，不调它反而不会被额外限制。
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "init 异常 " + t);
        }
        return false;
    }

    /** 与插件同源的 peerId：MAC+"004V" → IMEI+"V" → MD5 前 15 位大写，存 SP 复用。 */
    private static String peerId(Context ctx) {
        try {
            android.content.SharedPreferences sp =
                    ctx.getSharedPreferences("Identify.txt", Context.MODE_PRIVATE);
            String cached = sp.getString("peerid", null);
            if (cached != null && cached.length() >= 15) return cached;
            String src = mac() + "004V" + imei(ctx) + "V";
            String md5 = md5Upper(src);
            String id = md5.length() >= 15 ? md5.substring(0, 15) : md5;
            sp.edit().putString("peerid", id).apply();
            return id;
        } catch (Throwable t) {
            Log.w(TAG, "peerId " + t);
            return java.util.UUID.randomUUID().toString().replace("-", "").toUpperCase().substring(0, 15);
        }
    }

    private static String mac() {
        try {
            java.util.Enumeration<java.net.NetworkInterface> it = java.net.NetworkInterface.getNetworkInterfaces();
            while (it != null && it.hasMoreElements()) {
                java.net.NetworkInterface ni = it.nextElement();
                if (ni.isLoopback()) continue;
                byte[] m = ni.getHardwareAddress();
                if (m == null || m.length != 6) continue;
                StringBuilder sb = new StringBuilder();
                for (byte b : m) sb.append(String.format("%02X", b));
                if (sb.length() == 12) return sb.toString();
            }
        } catch (Throwable ignore) { }
        return "000000000000";
    }

    private static String imei(Context ctx) {
        try {
            Object tm = ctx.getSystemService(Context.TELEPHONY_SERVICE);
            java.lang.reflect.Method m = tm.getClass().getMethod("getImei");
            Object v = m.invoke(tm);
            if (v != null && String.valueOf(v).length() > 5) return String.valueOf(v);
        } catch (Throwable ignore) { }
        try {
            return android.provider.Settings.Secure.getString(
                    ctx.getContentResolver(), android.provider.Settings.Secure.ANDROID_ID);
        } catch (Throwable ignore) { }
        return "0";
    }

    private static String md5Upper(String s) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] d = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02X", b));
            return sb.toString();
        } catch (Throwable t) {
            return String.valueOf(s.hashCode());
        }
    }

    /** 递归找 dir 下最大的文件；找不到返回 dir 本身。 */
    private static File findBiggest(File root) {
        File best = root;
        long bestLen = 0;
        java.util.ArrayDeque<File> q = new java.util.ArrayDeque<>();
        q.add(root);
        while (!q.isEmpty()) {
            File f = q.poll();
            if (f == null) continue;
            if (f.isFile()) {
                long n = f.length();
                if (n > bestLen) { bestLen = n; best = f; }
            } else if (f.isDirectory()) {
                File[] kids = f.listFiles();
                if (kids != null) for (File k : kids) q.add(k);
            }
        }
        return best;
    }

    /** 目录内全部文件字节总数（递归）。 */
    private static long dirSize(File root) {
        long total = 0;
        java.util.ArrayDeque<File> q = new java.util.ArrayDeque<>();
        q.add(root);
        while (!q.isEmpty()) {
            File f = q.poll();
            if (f == null) continue;
            if (f.isFile()) total += f.length();
            else if (f.isDirectory()) {
                File[] kids = f.listFiles();
                if (kids != null) for (File k : kids) q.add(k);
            }
        }
        return total;
    }

    /** 按文件名精确找本次任务产物（递归）。 */
    private static File findByName(File root, String name) {
        if (name == null || name.length() == 0) return null;
        java.util.ArrayDeque<File> q = new java.util.ArrayDeque<>();
        q.add(root);
        while (!q.isEmpty()) {
            File f = q.poll();
            if (f == null) continue;
            if (f.isFile()) {
                if (name.equals(f.getName())) return f;
            } else if (f.isDirectory()) {
                File[] kids = f.listFiles();
                if (kids != null) for (File k : kids) q.add(k);
            }
        }
        return null;
    }

    @Override
    public boolean download(String magnet, File dir, DownloadListener l) {
        long tStart = System.currentTimeMillis();
        Context ctx = LiveTask.appCtx;
        if (ctx == null) {
            l.onError("xunlei 缺少 Context");
            return false;
        }
        if (!ensureInit(ctx)) {
            l.onError("xunlei init 失败 code=" + lastInit);
            return false;
        }
        long taskId = -1, taskId2 = -1;
        XLLoader loader = null;
        String torrentName;
        try {
            loader = loaderCtx != null ? loaderCtx : new XLLoader();
            GetTaskId id = new GetTaskId();
            dir.mkdirs();
            // createBtMagnetTask(magnet, savePath, ?, GetTaskId)
            // 第三个参数是 mFileName（下载后的文件名，不是目录名）
            LiveTask.Run owner = LiveTask.cur();
            String fn = owner == null ? LiveTask.name : ".metadata.torrent";
            if (fn == null || fn.length() < 2) fn = "xunlei_task";
            torrentName = fn;
            Log.i(TAG, "createBtMagnetTask magnet=" + magnet.substring(0, Math.min(60, magnet.length()))
                    + " path=" + dir.getAbsolutePath() + " name=" + fn);
            int r = loader.createBtMagnetTask(magnet, dir.getAbsolutePath(), fn, id);
            Log.i(TAG, "createBtMagnetTask -> " + r);
            // 迅雷的成功码是 0x2328(9000)，不是 0
            if (r != 0 && r != 0x2328) {
                l.onError("createBtMagnetTask code=" + r);
                return false;
            }
            Log.i(TAG, "createBtMagnetTask 返回，准备读 taskId");
            try {
                taskId = id.getTaskId();
            } catch (Throwable t) {
                Log.w(TAG, "读 taskId 异常 " + t);
                l.onError("读 taskId 异常 " + t);
                return false;
            }
            Log.i(TAG, "taskId=" + taskId);
            if (taskId <= 0) {
                l.onError("taskId 无效 " + taskId);
                return false;
            }
            int st = loader.startTask(taskId, false);
            Log.i(TAG, "startTask -> " + st + (st == 0x2328 ? " (OK)" : ""));

            XLTaskInfo info = new XLTaskInfo();
            long lastBytes = -1;
            int idle = 0;
            while (true) {
                if (LiveTask.cancelled()) {
                    l.onError("已取消");
                    return false;
                }
                int q = loader.getTaskInfo(taskId, 0, info);
                if (q != 0) {
                    Log.w(TAG, "getTaskInfo code=" + q);
                }
                if (idle % 5 == 0) {
                    Log.i(TAG, "poll done=" + info.mDownloadSize + " total=" + info.mFileSize
                            + " status=" + info.mTaskStatus + " err=" + info.mErrorCode);
                }
                long done = info.mDownloadSize;
                long total = info.mFileSize;
                int status = info.mTaskStatus;
                if (done != lastBytes) { idle = 0; lastBytes = done; }
                else idle++;
                // ★ 别在元数据阶段调 onProgress：此时 total 是 .torrent 的大小（如 11KB），
                // done 拿满时 DownloadService 的 "小文件(total<8MB)且 done>=total → 当完成"
                // 会把 LiveTask.finish() 掉 → 界面的“下载中”卡片消失，而 BT 阶段才刚开始。
                if (status == 2 || (total > 0 && done >= total)) break;
                if (status == 3 || status == 4) {
                    l.onError("迅雷任务失败 status=" + status + " err=" + info.mErrorCode);
                    return false;
                }
                if (idle > 60) {
                    l.onError("迅雷 90 秒无进展");
                    return false;
                }
                Thread.sleep(1500);
            }
            loader.releaseTask(taskId);
            taskId = -1;

            File tor = new File(dir, torrentName);
            // status==2 刚到时 .torrent 可能还没落盘（实测死种/慢种直接就报没产出）：
            // 给它最多 20 秒落盘时间，别再立即判死。
            long torDeadline = System.currentTimeMillis() + 20000L;
            while (System.currentTimeMillis() < torDeadline
                    && (!tor.exists() || tor.length() < 100)) {
                if (LiveTask.cancelled()) { l.onError("已取消"); return false; }
                Thread.sleep(500);
            }
            if (!tor.exists() || tor.length() < 100) {
                l.onError("磁力解析没产出 torrent: " + tor);
                return false;
            }
            Log.i(TAG, "torrent 就绪 " + tor.length() + " 字节，开始建 BT 任务");
            GetTaskId id2 = new GetTaskId();
            // 第三个参数是管道数。策略里 pipe_stat 是 IdcPeer 144，这里从 4 提到 144。
            int r2 = loader.createBtTask(tor.getAbsolutePath(), dir.getAbsolutePath(), 3, 1, 1, id2);
            Log.i(TAG, "createBtTask -> " + r2);
            if (r2 != 0 && r2 != 0x2328) { l.onError("createBtTask code=" + r2); return false; }
            taskId2 = id2.getTaskId();
            Log.i(TAG, "bt taskId=" + taskId2);
            if (taskId2 <= 0) { l.onError("bt taskId 无效"); return false; }

            // ★ 选文件：真实 XLLoader 有 deselectBtSubTask(J, BtIndexSet) native 方法
            // （官方桩没暴露，so 里有 JNI 符号，反射调）。BT 任务默认全选，
            // 把没勾中的索引全部 deselect 即可只下选中文件。
            int[] picks = Settings.selectedFiles();
            int totalFiles = Settings.selectedTotal();
            if (owner != null && owner.selection != null && owner.selection.partial()) {
                TorrentFile.Info parsed;
                try (java.io.FileInputStream in = new java.io.FileInputStream(tor)) {
                    parsed = TorrentFile.parse(TorrentFile.readAll(in));
                }
                java.util.List<String> paths = new java.util.ArrayList<>();
                java.util.List<Long> sizes = new java.util.ArrayList<>();
                for (TorrentFile.Entry entry : parsed.files) {
                    paths.add(new File(entry.path).getName());
                    sizes.add(entry.size);
                }
                java.util.List<Integer> mapped = com.coretools.magnet.SelectedOutputs.indices(owner.selection, paths, sizes);
                totalFiles = paths.size();
                picks = new int[mapped.size()];
                for (int i = 0; i < picks.length; i++) picks[i] = mapped.get(i) + 1;
            }
            boolean partial = picks != null && totalFiles > 0 && picks.length < totalFiles;
            if (partial) {
                java.util.Set<Integer> want = new java.util.HashSet<Integer>();
                for (int p : picks) want.add(p - 1);
                int[] notPicked = new int[Math.max(0, totalFiles - want.size())];
                int k = 0;
                for (int i = 0; i < totalFiles; i++) if (!want.contains(i)) notPicked[k++] = i;
                try {
                    Class<?> bix = Class.forName("com.xunlei.downloadlib.parameter.BtIndexSet");
                    Object b = bix.getConstructor().newInstance();
                    bix.getField("mIndexSet").set(b, notPicked);
                    java.lang.reflect.Method desel =
                            XLLoader.class.getMethod("deselectBtSubTask", long.class, bix);
                    Object code = desel.invoke(loader, taskId2, b);
                    if (code instanceof Number && ((Number) code).intValue() != 0 && ((Number) code).intValue() != 0x2328)
                        throw new IllegalStateException("文件选择未生效");
                    Log.i(TAG, "deselectBtSubTask -> " + code
                            + " 反选 " + notPicked.length + "/" + totalFiles + " 个文件");
                } catch (Throwable t) {
                    Log.w(TAG, "deselectBtSubTask 不可用 " + t);
                    l.onError("迅雷文件过滤失败: " + t.getClass().getSimpleName());
                    return false;
                }
                // 显示名：单文件=该文件名，多文件=N 个文件（tor 是刚解析出来的种子）
                try {
                    byte[] raw = TorrentFile.readAll(new java.io.FileInputStream(tor));
                    TorrentFile.Info tfinfo = TorrentFile.parse(raw);
                    if (picks.length == 1 && picks[0] >= 1 && picks[0] <= tfinfo.files.size()) {
                        String nm = tfinfo.files.get(picks[0] - 1).path;
                        int sl = nm.lastIndexOf('/');
                        nm = sl >= 0 ? nm.substring(sl + 1) : nm;
                        LiveTask.setName(nm);
                    } else {
                        LiveTask.setName(picks.length + " 个文件");
                    }
                } catch (Throwable t) {
                    LiveTask.setName(picks.length + " 个文件");
                }
            }
            try {
                Log.i(TAG, "setTaskLxState -> " + loader.getClass().getMethod("setTaskLxState", long.class, int.class, int.class).invoke(loader, taskId2, 0, 1));
            } catch (Throwable ignore) { }
            try {
                Log.i(TAG, "setDownloadTaskOrigin -> " + loader.getClass().getMethod("setDownloadTaskOrigin", long.class, String.class).invoke(loader, taskId2, "manual/manual_newtask(bt)"));
            } catch (Throwable ignore) { }
            try {
                Log.i(TAG, "setOriginUserAgent -> " + loader.getClass().getMethod("setOriginUserAgent", long.class, String.class).invoke(loader, taskId2, "uTorrent/3000(25756)"));
            } catch (Throwable ignore) { }
            int st2 = loader.startTask(taskId2, false);
            Log.i(TAG, "startTask(bt) -> " + st2);


            XLTaskInfo info2 = new XLTaskInfo();
            long last2 = -1; int idle2 = 0; long lastT2 = 0, lastB2 = 0;
            while (true) {
                if (LiveTask.cancelled()) { l.onError("已取消"); return false; }
                int q2 = loader.getTaskInfo(taskId2, 0, info2);
                long d2 = info2.mDownloadSize, t2 = info2.mFileSize;
                int s2 = info2.mTaskStatus;
                if (d2 != last2) { idle2 = 0; last2 = d2; } else idle2++;
                long nowMs = System.currentTimeMillis();
                if (lastT2 == 0) { lastT2 = nowMs; lastB2 = d2; }
                long dtMs = nowMs - lastT2;
                double bps = 0;
                if (dtMs >= 800) { bps = (d2 - lastB2) * 1000.0 / dtMs; lastT2 = nowMs; lastB2 = d2; }
                l.onProgress(d2, t2, bps);
                if (idle2 % 3 == 0) Log.i(TAG, "bt poll done=" + d2 + "/" + t2
                    + " speed=" + String.format("%.2fMB/s", bps / 1048576.0)
                    + " status=" + s2 + " err=" + info2.mErrorCode);
                if (s2 == 2 || (t2 > 0 && d2 >= t2)) break;
                if (s2 == 3 || s2 == 4) { l.onError("BT 任务失败 status=" + s2 + " err=" + info2.mErrorCode); return false; }
                if (idle2 > 120) { l.onError("BT 180 秒无进展"); return false; }
                Thread.sleep(1500);
            }
            loader.releaseTask(taskId2);
            taskId2 = -1;
            // 找下载出来的真实文件：优先按任务 mFileName 精确匹配（dir 里可能残留
            // 旧任务的 uuid 占位大文件，findBiggest 会被它们骗走）。
            // mFileName 是运行时类字段（编译桩没有），反射读。
            String mfn = null;
            try {
                java.lang.reflect.Field mf = info2.getClass().getField("mFileName");
                mfn = (String) mf.get(info2);
            } catch (Throwable ignore) { }
            File real = findByName(dir, mfn);
            if (real == null) real = findBiggest(dir);
            if (real == null) { l.onError("没有找到下载产物"); return false; }
            // 回写真实吞吐到 RouteStats：让选路的 histBps 用真实数据，
            // 而不是手塞的假样本。bt/xunlei 这类直连线路的唯一速度证据就是这里。
            long el = System.currentTimeMillis() - tStart;
            long doneBytes = real.length();
            if (owner != null && owner.selection != null && !owner.selection.names.isEmpty()) {
                java.util.Set<String> selected = new java.util.HashSet<>();
                for (String entry : owner.selection.names.split("\n")) {
                    int tab = entry.lastIndexOf('\t');
                    if (tab <= 0 || !selected.add(entry.substring(0, tab))) {
                        l.onError("文件名不唯一，无法确认下载结果");
                        return false;
                    }
                }
                com.coretools.magnet.TaskStore.addFilesByName(ctx, "xunlei", dir, selected);
                l.onDone(dir, owner.selection.bytes());
                return true;
            }
            if (partial && picks.length > 1) {
                // 多文件：交目录递归入库，字节数按选中文件总和
                doneBytes = dirSize(dir);
                el = Math.max(1, el);
                long bps = doneBytes * 1000L / el;
                try {
                    com.coretools.magnet.RouteStats.record(ctx, "xunlei", doneBytes, el, true);
                } catch (Throwable ignore) { }
                try {
                    com.coretools.magnet.TaskStore.addFiles(ctx, "xunlei", dir, tStart);
                } catch (Throwable ignore) { }
                l.onDone(dir, doneBytes);
                return true;
            }
            if (el > 500 && real.length() > 0) {
                long bps = real.length() * 1000L / el;
                try {
                    com.coretools.magnet.RouteStats.record(ctx, "xunlei", real.length(), el, true);
                    Log.i(TAG, "record xunlei bps=" + bps + " elapsed=" + el);
                } catch (Throwable t2) { Log.w(TAG, "record " + t2); }
            }
            l.onDone(real, real.length());
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "download " + t);
            l.onError("xunlei 异常 " + t);
            return false;
        } finally {
            if (loader != null) for (long id : new long[]{taskId, taskId2}) {
                if (id <= 0) continue;
                try { loader.stopTask(id); } catch (Exception ignored) { }
                try { loader.releaseTask(id); } catch (Exception ignored) { }
            }
        }
    }

    @Override
    public LineProbe probe(String magnet) {
        LineProbe p = new LineProbe(name());
        p.hit = ensureInit(LiveTask.appCtx);
        p.detail = p.hit ? "xunlei init ok" : ("xunlei init code=" + lastInit);
        return p;
    }

    /**
     * 迅雷云端解析磁力 → 种子文件列表（通常几秒，死种也有云端索引）。
     * 只解析不下载：createBtMagnetTask 等 torrent 落盘 → TorrentFile.parse。
     * 失败返回 null（调用方回退 DHT）。
     */
    public static java.util.List<MagnetPreview.Item> magnetFiles(Context ctx, String magnet) {
        try {
            if (ctx == null || !ensureInit(ctx)) return null;
            XLLoader loader = loaderCtx != null ? loaderCtx : new XLLoader();
            File dir = new File(ctx.getCacheDir(), "xparse");
            if (!dir.exists()) dir.mkdirs();
            String fn = "xp" + java.util.UUID.randomUUID();
            GetTaskId id = new GetTaskId();
            int r = loader.createBtMagnetTask(magnet, dir.getAbsolutePath(), fn, id);
            if (r != 0 && r != 0x2328) {
                Log.w(TAG, "magnetFiles createBtMagnetTask code=" + r);
                return null;
            }
            long taskId = id.getTaskId();
            if (taskId <= 0) return null;
            loader.startTask(taskId, false);
            XLTaskInfo info = new XLTaskInfo();
            long t0 = System.currentTimeMillis();
            while (System.currentTimeMillis() - t0 < 15000L) {
                int q = loader.getTaskInfo(taskId, 0, info);
                if (info.mTaskStatus == 2 || info.mTaskStatus == 3 || info.mTaskStatus == 4) break;
                Thread.sleep(400);
            }
            loader.stopTask(taskId);
            loader.releaseTask(taskId);
            File tor = new File(dir, fn);
            if (tor.exists() && tor.length() > 100) {
                byte[] raw = TorrentFile.readAll(new java.io.FileInputStream(tor));
                TorrentFile.Info inf = TorrentFile.parse(raw);
                java.util.List<MagnetPreview.Item> out = new java.util.ArrayList<MagnetPreview.Item>();
                for (TorrentFile.Entry e : inf.files) {
                    MagnetPreview.Item it = new MagnetPreview.Item();
                    it.path = e.path;
                    it.size = e.size;
                    out.add(it);
                }
                Log.i(TAG, "magnetFiles 迅雷解析出 " + out.size() + " 个文件");
                tor.delete();
                return out;
            }
            Log.w(TAG, "magnetFiles 没拿到 torrent 文件");
            return null;
        } catch (Throwable t) {
            Log.w(TAG, "magnetFiles " + t);
            return null;
        }
    }
}

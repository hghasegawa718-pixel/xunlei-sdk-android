# XunleiSDK-Android

**迅雷下载引擎 SDK（`libxl_thunder_sdk.so` / `libvue-native.so`）在 Android 上的接口封装与逆向分析**。
已在 磁流 MagnetFlow 中作为 `xunlei` 线路**实测跑通**：创建 BT 任务、选文件、**MB/s 级下载完整下完**。


## 已打通（2026-12）

| 能力 | 状态 | 依据 |
|---|---|---|
| 基础 BT 下载（无登录、无 token） | ✅ MB/s | `XunleiEngine`，BBB 276,134,947 字节 md5 `babbe51…484b` |
| 免登录试用加速 | ✅ 匿名 HTTP | `getTrialKey → commitTrialKey → speedup_v10 → setAccelerateToken`；LineTrial 九线同台 `xunlei bps=33479452` 最高 → `picked=xunlei` |
| 随机指纹续领试用 | ✅ 连续 6/6 成功 | 每次随机 16 位 `peer_id` + 32 位 hex `guid` → 新的 `trial_key` + 820 字符 token（同 IP 短时验证，未做长跑） |
| nmmp（娜迦）VMP 脱壳 | ✅ 7077 方法 / 4 dex | unmmp 修好 handler 表/`vmResolver`/JNI wrapper 随机序，见 `docs/UNPACKING-NOTES.md` |
| 任意新种子自动加速 | ✅ 已打通 | `WkFingerprint` 调悟空指纹接口按 `hash+index` 取 `gcid/cid/size`（任意新种子，不依赖 `CidStore.DB`）|
| 匿名账号自动开户 | ✅ 零操作 | `randomRegister → randomLogin` 自动生成随机匿名号 + 自动签名，凭据失效(4005/400)自动重开 |

三行拿到加速 token：

```java
String token = XunleiTrial.token(ctx, name, hash, index, size, gcid, cid); // 内部随机 peer_id/guid
XunleiTrial.apply(loader, taskId, token);   // XLLoader.setAccelerateToken(taskId,1,taskId,2,token)
```

## 本仓库内容

- `src/XunleiEngine.java`：SDK 的完整封装（MagnetFlow 29.88 实际运行的代码）
- `src/XunleiTrial.java`：**免登录试用加速**（`XlManager.getTrialKey → commitTrialKey → speedup_v10 → XLLoader.setAccelerateToken`，随机 `peer_id/guid` 每次刷新试用）
- `src/DownloadHttpHelper.java`：`XlManager` 发 HTTP 需要的 `com.android.providers.downloads.DownloadHttpHelper` 最小实现
- `src/WkFingerprint.java`：悟空 `PaidMagnetApi.fingerprint` 客户端（AES-256-CBC 加密请求/解密响应）+ `randomRegister→randomLogin` 自动匿名开户、失效自动重开
- `docs/SDK-API.md`：两版 SDK 的接口表、调用时序、参数类、实测数据
- `docs/TRIAL-ACCEL.md`：试用加速协议全解（URL、AES key 派生、请求体字段、随机指纹、实测 33.5MB/s）
- `docs/UNPACKING-NOTES.md`：nmmp（娜迦）VMP 脱壳笔记（handler 表 0x45168、vmResolver 随机序、JNI wrapper 随机槽位、7077 方法还原）

## 关键事实（逆向结论，2026-12 更新）

- **新版 SDK**（来源：悟空下载 `libvue-native.so`，9.6MB，SONAME 仍是 `libxl_thunder_sdk.so`）：
  需要整包 Java 层——215 个 `com/xunlei/**` smali + `com/nmmedit/protect/NativeUtil`，
  原生侧 `libnmmp.so` `libnmmvm.so` `libpython-native.so` `libnative-security.so` `libvue-native.so`。
  它的 `XLTaskHelper.<clinit>` 会 `System.loadLibrary("python-native")`，`NativeUtil` 会加载 `libnmmp`。
- 签名校验：把 `CheckSignatureValid`（vaddr `0x27dc60`）打成 `mov w0,#1; ret`，`init` 才返回 `9000`。
- `init` 用薄荷下载实测的参数：
  `init(ctx, "8.46.0.1033", "", "E4B75A1BF8E4576V", "ce72746829d39dd9828bd62222cffc41", filesDir, filesDir, logDir, 9, 3)`，
  随后 `setUserId("0")`。
- **关键调用序列**（照抄薄荷下载在 `XLLoader` 上的实测调用；换成这套后速度从几十 KB/s 变成 MB/s）：
  `createBtTask(tor, dir, 3, 1, 1)` → `deselectBtSubTask` → `setTaskLxState(0,1)` →
  `setDownloadTaskOrigin("manual/manual_newtask(bt)")` → `setOriginUserAgent("uTorrent/3000(25756)")` →
  `startTask(tid,false)` → `getTaskInfo` 轮询。
- **不依赖登录/token 也能 MB/s**（这是基础能力）：`setAccelerateToken` 的匿名试用 JWT（`user_id:"0"`）不是速度来源
  （去掉后同样 MB/s）；`xl_peer_auth` 的 `uid/token/access-token` 也不是（薄荷里把这几个
  `addPeerApiHeader` 拦掉后照样 8.85MB/s）。
- **试用加速（可选增强）可免登录拿**：`docs/TRIAL-ACCEL.md` 有全协议；`XlManager` 的三个方法是匿名 HTTP
  （`Authorization: Basic base64("0:-:-:40")`，AES-128/ECB body，key=MD5("xl_android"+"15524"+"0"+ts)[:16].upper()）；
  `peer_id`/`guid` 每次随机换一对就能领新 `trial_key`。BBB 实测：LineTrial 试提交 `xunlei bps=33479452`
  （33.5MB/s，九线最高）→ `picked=xunlei` → 下载完成 `276445467` 字节，md5 `babbe51b47146187a66632daa791484b`。
  前提：要有该任务的 `gcid/cid`——现在任意新种子可由悟空指纹接口按 `hash+index` 直接取（见 `docs/TRIAL-ACCEL.md` 第 7 节，匿名自动开户）；gcid 不是文件 SHA1。
- 实测：Big Buck Bunny 276,134,947 字节，3–8.5MB/s 下完，md5 `babbe51b47146187a66632daa791484b`。

旧版 SDK（薄荷插件里的 `libxl_thunder_sdk.so` 8.47MB，依赖仅 `libxl_stat.so`）资料保留在
`docs/SDK-API.md` 的「旧版」一节。

## License

MIT

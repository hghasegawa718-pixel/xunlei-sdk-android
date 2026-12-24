# 迅雷下载 SDK 接口分析（实测版）

基于 `src/XunleiEngine.java` 的真实调用（MagnetFlow 的 `xunlei` 线路）。
分两版：**新版**（libvue-native 9.6MB / 悟空的 smali 包）和**旧版**（8.47MB 薄荷插件版）。

---

## 0. 两版对照

| | 旧版 | 新版 |
|---|---|---|
| so | `libxl_thunder_sdk.so` 8.47MB | `libvue-native.so` 9.6MB（SONAME 仍 `libxl_thunder_sdk.so`） |
| Java 层 | 67 个 smali（`com/xunlei/downloadlib`） | 215 个 smali（`com/xunlei/**`）+ `com/nmmedit/protect/NativeUtil` |
| 原生依赖 | 仅 `libxl_stat.so` + libc 等 | 还要 `libnmmp.so` `libnmmvm.so` `libpython-native.so` `libnative-security.so` `libvue-native.so` |
| 签名校验 | 无 | `CheckSignatureValid` vaddr `0x27dc60` → patch `mov w0,#1; ret`，否则 init 7100 / 任务 9102 |
| init | `"1.4.4"` 等 | `"8.46.0.1033"` + 固定 peer/guid（见下） |
| 速度 | 0.01–0.04MB/s（几十 KB/s） | **3–8.5MB/s** |

## 1. 新版：init + 调用序列（关键）

```java
// 1) init（薄荷下载实测参数）
loader.init(ctx, "8.46.0.1033", "", "E4B75A1BF8E4576V",
        "ce72746829d39dd9828bd62222cffc41", filesDir, filesDir, logDir, 9, 3);
loader.setUserId("0");

// 2) 磁力解析出 .torrent（createBtMagnetTask 只下元数据，拿到 .torrent 就够）
createBtMagnetTask(magnet, dir, fileName, id) → id.getTaskId()
// 3) 起 BT 任务（照薄荷的调用，参数 3,1,1 而不是原来的 144,0,0）
createBtTask(torrentPath, dir, 3, 1, 1, id2) → tid
deselectBtSubTask(tid, BtIndexSet{排除索引})   // 只下勾选文件
setTaskLxState(tid, 0, 1)          // 返回 9123（不是 9000，忽略继续）
setDownloadTaskOrigin(tid, "manual/manual_newtask(bt)")
setOriginUserAgent(tid, "uTorrent/3000(25756)")   // 返回 9121（同上）
startTask(tid, false)
// 4) 轮询
getTaskInfo(tid, 0, XLTaskInfo) → mDownloadSize / mFileSize / mTaskStatus
```

要点：
- **`createBtTask(tor, dir, 3, 1, 1)` 这一组参数 + 后面 `setTaskLxState / setDownloadTaskOrigin /
  setOriginUserAgent / startTask`** 才是把速度从几十 KB/s 拉到 MB/s 的那套调用
  （阶段实测：试提交探测 3 秒拿 8.7–97MB 字节；正式下载 276,134,947 字节 3–8.55MB/s 下完）。
- `setAccelerateToken(taskId,1,taskId,2,JWT)` **不是必需**：A/B 做过，去掉 token、
  薄荷不运行、token 文件不存在，照样 MB/s 下完。
- `xl_peer_auth`（uid/token/access_token）也不是必需：薄荷里拦掉 `XLTaskHelper.addPeerApiHeader`
  后仍然 8.85MB/s。
- 薄荷侧还有 `addTorrentTask(tor, dir, int[]{idx})`（`XLTaskHelper`）路径，我们试过 d 一直 0，
  不如上面的 XLLoader 序列可靠。

## 2. 新版：用到的 XLLoader 方法（实测）

| 方法 | 签名 | 作用 | 实测 |
|---|---|---|---|
| init | `(Context, "8.46.0.1033", "", peer, guid, statDir, statCfg, logDir, 9, 3)` | 初始化 | 9000 |
| setUserId | `(String)` | 身份 | "0" → 9000 |
| createBtMagnetTask | `(magnet, saveDir, fileName, GetTaskId)` | 磁力建任务（拿 .torrent） | 9000 |
| createBtTask | `(torrentPath, saveDir, 3, 1, 1, GetTaskId)` | 种子建 BT 任务 | 9000 |
| deselectBtSubTask | `(long, BtIndexSet)` | 反选不下的文件 | 9000 |
| setTaskLxState | `(long,int,int)` | 任务状态标记 | 9123 |
| setDownloadTaskOrigin | `(long,String)` | 任务来源 | 9000 |
| setOriginUserAgent | `(long,String)` | UA | 9121 |
| startTask | `(long, boolean)` | 启动 | 9000 |
| getTaskInfo | `(long, int, XLTaskInfo)` | 轮询进度 | 9000 |
| stopTask / releaseTask | `(long)` | 停止/释放 | ✓ |

## 3. 参数类

- `XLTaskInfo`：`mDownloadSize / mFileSize / mTaskStatus / mErrorCode`；真实文件名 `mFileName` 要反射读。
- `BtIndexSet`：`public int[] mIndexSet`（要排除的文件索引）。

## 4. 实测数据（新版）

- BBB（`DD8255ECDC7CA55FB0BBF81323D87062DB1F6D1C`）276,134,947 字节：
  19:22:34 完成，`speed=4.50MB/s status=2`，md5 `babbe51b47146187a66632daa791484b`；
  另一次 19:16 无 token 也完成（1.08–8.55MB/s）。
- 试提交探测：3 秒内 `btBytes=8.7–97.6MB` → 直接把 xunlei 线选为最优。
- `setTaskLxState` / `setOriginUserAgent` 返回 9123 / 9121 不影响下载。

## 5. 旧版（8.47MB，薄荷插件 `com.magnet.mint.pluginx`）

- Java 入口 `com.xunlei.downloadlib.XLLoader`，仅需 `libxl_stat.so`。
- 旧时序：`createBtMagnetTask → createBtTask(tor,dir,144,0,0) → startTask → getTaskInfo`。
- 实测速度 0.01–0.04MB/s（几十 KB/s），已被新版取代。
- 选文件：`deselectBtSubTask(long, BtIndexSet)` 旧版就有（反射调用）。

## 6. 与 P2SP 仓库的关系

同一套迅雷体系：本仓库是**完整 so 引擎**（P2P+P2SP 一体），
[p2sp-android](https://github.com/hghasegawa718-pixel/p2sp-android) 是把其中 hub 协议 HTTP 层用纯 Java 独立实现，
两者在 MagnetFlow 中作为 `xunlei` 与 `p2sp` 两条独立线路并存。

# libxl_thunder_sdk.so 接口分析（实测版）

基于 `XunleiEngine.java` 的真实调用（MagnetFlow 的 xunlei 线路）。

## 1. XLLoader 接口表（全部实测）

| 方法 | 签名 | 作用 | 实测 |
|---|---|---|---|
| init | `init(ctx, "1.4.4", "", peerId, peerId, ...)` | 初始化引擎（内部跑 SettingManager::Init） | 必须先调 |
| setUserId / setVipType | `(String)` | 身份/会员标记 | "0" |
| createBtMagnetTask | `(magnet, saveDir, fileName, id)` | 磁力建任务 | ✓ |
| createBtTask | `(torrentPath, saveDir, 144, 0, 0, id)` | 种子文件建任务 | ✓ |
| startTask | `(taskId, false)` | 启动 | 返回 `0x2328` = OK |
| getTaskInfo | `(taskId, 0, XLTaskInfo)` | 轮询进度/速度/状态 | 1s 轮询 |
| stopTask / releaseTask | `(taskId)` | 停止/释放 | 取消时成对调用 |
| getImei | `()` | 设备指纹（hub 协议用） | 反射 |
| deselectBtSubTask | `(long, BtIndexSet)` | **选文件（native，官方桩未暴露）** | 反射调用 ✓ |

## 2. 参数类

- `XLTaskInfo`：任务状态结构。编译桩字段不全（无 mFileName），
  运行时用**反射读 mFileName**（真实文件名）与 mTaskId/mFileSize 等
- `BtIndexSet`：文件索引集（`Class.forName("com.xunlei.downloadlib.parameter.BtIndexSet")`），
  位图表示选中/未选文件，传给 deselectBtSubTask 反选

## 3. 标准时序

```
loadLibrary(xl_thunder_sdk)  // 或 ReLinker 兜底
→ new XLLoader(ctx)           // 触发 <clinit> 与路径初始化
→ init(ctx, "1.4.4", ...)     // 引擎就绪
→ createBtMagnetTask(magnet, dir, fn, id)
→ [选文件] deselectBtSubTask(taskId, BtIndexSet)   // 只下勾选的
→ startTask(taskId, false)    // 返回 0x2328 = OK
→ loop: getTaskInfo(taskId, 0, info)               // 1s 轮询
→ 完成/取消 → stopTask + releaseTask
```

## 4. 实测数据

- 磁力 1.9GB 影片：建任务 → 启动 OK → 轮询下载完成
- **选文件实测**：勾选单个 srt 后 deselectBtSubTask，
  下载总量 total=1520（只有该字幕文件），验证反选真实生效
- 冷门小文件（字幕）P2P 无 peer 时下载极慢——这是 P2P 特性而非 SDK 缺陷

## 5. 与 P2SP 仓库的关系

同一套迅雷体系：本仓库是**完整 so 引擎**（PTL，P2P+P2SP 一体）；
p2sp-android 仓库是把其中的 **hub 协议 HTTP 层**用纯 Java 独立实现，
两者在 MagnetFlow 中作为 `xunlei` 与 `p2sp` 两条独立线路并存。

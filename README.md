# XunleiSDK-Android

**libxl_thunder_sdk.so（迅雷下载引擎 SDK）在 Android 上的接口封装与逆向分析**。
已在 磁流 MagnetFlow 中作为 `xunlei` 线路**实测跑通**：建磁力任务、选文件（只下勾选字幕）、
轮询进度、断点续传全部可用。

## 本仓库内容

- `src/XunleiEngine.java`：so SDK 的完整封装（本软件实际运行的代码）
- `docs/SDK-API.md`：接口表、调用时序、参数类、实测数据

## 关键事实（逆向结论）

- so：`libxl_thunder_sdk.so`（自持完整 P2P 引擎 PTL），依赖干净：
  仅 `libxl_stat.so` + libc/libm/libdl/liblog/libstdc++，**不需要** nmmp/nmmvm/native-security
- Java 侧入口：`com.xunlei.downloadlib.XLLoader`（来自薄荷下载器增强插件
  `com.magnet.mint.pluginx` 的 XunleiService）
- 加载：`System.loadLibrary` 直接加载（配合 ReLinker 兜底，绕开压缩 so 问题）
- 选文件：官方桩未暴露的 **`deselectBtSubTask(long, BtIndexSet)` native 方法**，
  反射调用实现"只下载勾选文件"

## License

MIT

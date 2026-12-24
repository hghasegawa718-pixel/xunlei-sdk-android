# nmmp（娜迦）VMP 脱壳笔记（薄荷 1.4.5 / 悟空 1.6.4）

工具：poping520/unmmp（Unicorn 语义探测）＋ 本仓库的几处修复，最终对薄荷 APK 产出 4 个 restored dex / **7077 个方法体**。

## 三个坑（缺一不可）

1. **handler 表选错**
   - `libnmmvm.so` 的 `vmInterpret` 里 `adr x24, 0x45168` → `ldr x8,[x24,x8,lsl #3]` → `br x8`，真表在 vaddr `0x45168`。
   - unmmp 的 `find_handler_table` 在 364 项的重定位连续段里只试“段头”和“右对齐”，选成 `0x454c0`（错位 107 项）→ boundary 永不触发 → 探测 `instruction budget exhausted`。
   - 修法：段内滑窗，取 256 项全部在 .text 且跨度最小的窗口（落到 0x45168）。
2. **`vmResolver` 字段顺序被随机化**（nmmp 的 `writeRandomResolver`）
   - 实测薄荷：`libnmmp.so` 的 `vmResolver` 在 vaddr `0x40c2f8`，6 个指针顺序为
     `0x00 resolveTypeUtf / 0x08 resolveMethod / 0x10 findClass / 0x18 resolveField / 0x20 constantString / 0x28 resolveClass`
     （源码顺序是 field/method/typeUtf/resolveClass/findClass/constantString）。
   - 修法：`probe.resolve` 按实际顺序取返回值并把事件 index 映射回源码语义；`recover.resolve` 调 resolver 时按 `{0:3,1:1,2:0,5:4}` 换偏移。
3. **JNI wrapper 槽位也被随机化**（`writeRandomJNIWrapper`）
   - `libnmmvm.so` 的 `getJNIWrapper@0x247b0` 返回 `0x45968` 的结构；269 个槽位每个是 12 字节 stub
     （`ldr x8,[x0]; ldr x?, [x8,#imm]; br x?`），`imm/8` = JNIEnv 函数号。
   - 例：槽位 `0x300` → stub `0x24c3c` → `ldr x2,[x8,#0x558]` → 171 = GetArrayLength。
   - 这也解释了为什么 unmmp 的 `structural_name` 会把若干 opcode 错标（旧 probe 按源码顺序返回 handle）。

## 其它

- handler 表里 `0x1dcd8` 被 30 个 opcode 共用（抛 ThrowNew 的默认 handler）→ 未使用的 Dalvik 槽位，不是字段指令。
- `InstructionProbe` 原来只造一个 `I` 类型 field（`vmField{type}` at +2）；可给 Z/B/C/S/I/J/F/D 各建一个，按需重试。
- 脱壳产物：`classes{,2,3,4}_restored.dex`、`lifted_bodies.json`（1771 类 / 7077 方法）、`opcode_mapping.json`。
- `XlManager` 的字符串表也是运行时解密：`lll:String[626]`（索引表 `lllll:int[626]`）+ `llll`(XOR)/`lIIII`(DES/ECB)/`lIIIl`(Blowfish/ECB) 三种解密；已在 CPU 上用 Python 复现（见 TRIAL-ACCEL.md）。

## 悟空 1.6.4（另一套 vmResolver 排列，2256/2256 方法）

- 悟空 `libnmmp.so` 的 `vmResolver` 物理顺序与薄荷不同：`0=typeUtf, 1=resolveClass, 2=field, 3=method, 4=findClass, 5=constantString`。
  探测法：Unicorn 里对 6 个槽位逐一 `call(fn,[env,index,0])` 看 JNI 事件——FindClass+GetFieldID → field；FindClass+GetMethodID → method；NewStringUTF → constantString；`L` 前缀处理+FindClass → resolveClass。
- 改 `probe._MINT2SRC = {0:2,1:3,2:0,3:1,4:4,5:5}`、`probe.resolve` 返回值数组同序、`recover._slot` 同序后：
  `blobs captured 2256/2256 (1 resolvers)` → `decoded/lifted 2256/2256` → `semantic opcode map: 256 values / 192 names`。
- 产物 `wk5/lifted_bodies.json`；`PaidMagnetApi` 的 `fingerprint / peers / request / headers` 均已还原（协议见 `TRIAL-ACCEL.md` 第 7 节）。
- 备注：直接跑悟空 App（Android 17）会在 ART 新校验处崩：`declaring_class->IsObsoleteObject()`、`monitor.cc m->GetCodeItem() != nullptr`；
  因此走离线脱壳 + 另写请求（AES 用 Java `javax.crypto`，不再调 SecurityJNI.nativeEncrypt/nativeInit）。

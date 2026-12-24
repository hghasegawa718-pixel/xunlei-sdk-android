# 迅雷试用加速（XlManager）逆向与免登录复现

2026-12 从薄荷下载（com.yfoo.mintdownloader 1.4.5）的 nmmp 脱壳结果里读出的 `com.xunlei.downloadlib.android.XlManager` 逻辑，已在 MagnetFlow（30.04）实测。

## 一句结论

`XlManager.getTrialKey → commitTrialKey → speedup_v10` 三步都是**匿名 HTTP**（`Authorization: Basic base64("0:-:-:40")`），拿到 RS256 JWT 后喂 `XLLoader.setAccelerateToken(taskId, 1, taskId, 2, token)`；`peer_id`/`guid` 每次随机换一对，就能重新领到新的 `trial_key`。

## 1. 接口

| 步 | URL | 方法 | 说明 |
|---|---|---|---|
| query | `http://try.speed.cdn.vip.xunlei.com/speed_trial/query/` | POST | 返回 `trial_key`、`client_sequence` |
| commit | `http://try.speed.cdn.vip.xunlei.com/speed_trial/commit/` | POST | 带 `trial_key`，返回 `trial_verify_info` |
| speedup | `http://ali.android.speed.auth.vip.xunlei.com/speed/speedup/` | POST | 返回最终加速 JWT（`task_infos[0].token`） |
| res_status | `http://ali.android.speed.auth.vip.xunlei.com/speed/res_status` | POST | 加速器状态 |

### query 参数（`getTrialKey`）
`r=<ts>&user_id=0&client_sequence=5&os_version=31&client_version=15524&release_version=8.24.1.9524&client_name=xl_android&isvip=0`

### commit 参数（`commitTrialKey`）
同上但 `client_sequence=9`。

### speedup 参数（`speedup_v10`）
`verify_type=10&r=<ts>&client_sequence=1&compress=0&isgroup=0&client_version=15524&release_version=8.24.1.9524&client_name=xl_android&isvip=0`

### 请求头（query/commit）
```
Authorization: Basic base64("0:-:-:40")   # Android Base64 flag=2(NO_WRAP)，带 "=" 的 MDotLTotNDA=
Accept: application/json;version=1.0
Content-Type: application/json; charset=utf-8
Accept-Encoding: gzip
User-Agent: okhttp/3.12.8
```

## 2. 加密

- body = **AES-128/ECB/PKCS5**，key = `MD5("xl_android" + "15524" + "0" + ts).toUpperCase().substring(0,16)`（`getDecryptKey(ts)`，取 UTF-8 字节做 SecretKeySpec 原文，不是 hex 解码）。
- 响应同样 `decryptLocal(bytes, key)` 解密。
- `XlManager.clientName` = `xl_android`，`clientVersion` = `15524`，`releaseVersion` = `8.24.1.9524`，`channel` = `0x10811062`，`userId` = `0`；都来自运行时解密的字符串表。

## 3. 请求体 JSON（query）

```json
{
  "bt_title": "<name>",
  "url": "bt://<hash>/<index>",
  "filename": "<name>",
  "filesize": 276134947,
  "gcid": "08E60499A3A973621FB29F1E0A773B74F815139D",
  "cid": "657FDCE1CACB77AA885C7672623F0DAFB3ECB7A3",
  "task_infos": [{
    "filename": "<name>", "filesize": 276134947,
    "gcid": "…", "cid": "…", "file_index": "1"
  }],
  "source_type": 0, "source_label": "", "advertising_user": 0,
  "scene": "package",
  "peer_id": "<16位，如 026FD77DECC9B1AV>",
  "guid": "<32位hex>",
  "channel": "0x10811062"
}
```

- commit 体在 query 体的基础上多 `trial_key`、`trial_switch:2`（去掉 `bt_title`/`task_infos` 等 query 特有字段也可以，实际按 `commitTrialKey` 的 14 个字段即可）。
- `gcid`/`cid` 来自迅雷自己的 `CidStore.DB`（薄荷 `files/CidStore.DB`，表 `CID_STORE(FILESIZE, CID, GCID, PATH, …)`）；**gcid 不是文件 SHA1**（BBB 实测 SHA1=18cd76…，gcid=08E6…）。
- 缺 gcid/cid 时服务端回 `result:44 "[0744] 校验不通过"`。

## 4. 返回与用法

- query 成功：`{"result":0,"trial_key":"33E1…","trial_left_times":3,"trial_refresh_time":6501,"is_second_download":true,"task_progress":20,"client_sequence":5,…}`
- commit 成功返回 `trial_verify_info`（HS256 JWT，约 484 字符）。
- speedup_v10 成功：`task_infos[0].token` = RS256 JWT（约 820 字符，payload 含 `peer_id/trial_type/res_type=gcid/res_value=gcid/user_id:"0"/jti:"SHOULEI_ANDROID"/exp`）。
- 把这个 token 传给 `XLLoader.setAccelerateToken(taskId, 1, taskId, 2, token)`（返回 `9000`）。

### 随机指纹 = 每次重新领额度

- `XlManager` 的请求里 `peer_id`/`guid` 是调用方传入的字符串；服务端试用额度按这对指纹计。
- 实测：随机 16 位 base36 `peer_id` + 32 位 hex `guid` 直接可用；连续 6 次（每次新随机指纹，同 IP 同机）都拿到新的 `trial_key` 和 820 字符 token。没有做长跑/换 IP 的限流验证。
- `trial_left_times` 初始 3，具体配额规则由服务端决定。

## 5. App 侧实现（MagnetFlow 30.03/30.04）

- `src/XunleiTrial.java`：`getTrialKey→commitTrialKey→speedup_v10`，`apply()` 调 `setAccelerateToken`；默认每次生成随机 peer_id/guid。
- `src/DownloadHttpHelper.java`：XlManager 需要的 `com.android.providers.downloads.DownloadHttpHelper`（Request/Response/Response$Body，`Body` 必须是 `Response` 的嵌套类）。
- 接入点：`LineTrial.xunlei`（试提交测速，先 `lookup` gcid/cid → token → setAccelerateToken）和 `XunleiEngine.download`（下载阶段）。

## 6. 实测数据（2026-12-24）

- query 成功：`trial_key=AD42BF20CEF39778257898BB7BAC0575`（seq=5）→ commit 484 → token 840。
- BBB（hash DD8255ECDC7CA55FB0BBF81323D87062DB1F6D1C，gcid 08E6…139D，cid 657F…B7A3）：
  - LineTrial 试提交：`xunlei bps=33479452`（33.5 MB/s）为九条线最高 → `RouteSel2: picked=xunlei`；
  - 下载：22:59:37 `done=276445467/276445467 status=2`，md5 `babbe51b47146187a66632daa791484b`。
- 没有 gcid/cid 的新种子（如 Matrix Resurrections）：迅雷试提交退回裸测（`xunlei bps=160`）落选，`picked=seedr`。

# Hark影视 — problems found in the user's app logs (read-only review, 12-22)

Logs read: `files/uploads/Hark影视日志*.txt` (8 files). They overlap. There are really 4 separate timelines:

| Timeline | Files | Time (CST) | Versions |
|---|---|---|---|
| A | 6997414cb1f9 ⊂ faa6de7e269f | 12-20 06:41–09:59 | v0.8.35 → 0.8.39 (in the log header) |
| B | f17d6c1ee3d4 | 12-20 20:58–21:07 | no header; **v0.8.43** worked out from the commit time (0.8.43 = 12-20 20:30 CST) |
| C | cb393ba2bc0e ⊂ 819ae8154db8 ⊂ 51d3aa7ac12d ⊂ 692e9daaf5e1 | 12-21 02:51 → 12-22 20:18 | v0.8.44 → 0.8.53 |
| D | c4acea2f03bf | 12-22 21:47–21:52 | **v0.8.56** (no header; the log ring was full of mpv lines, so everything before 21:47:50 is gone) |

`panda-log-*.txt` (the old app 1.7.35) was used only as a reference. It shows the user was on **mobile data** on 12-20, and that its own "ANR" warnings are false alarms from its background heartbeat check.

**No crash, no ANR, and no uncaught exception appear in any Hark log.**

PikPak plays in C+D: 26 reached a picture. They took **19.1 s on average**, and **21 of 26 took more than 8 s**.

Note: the working tree already has uncommitted changes from another task: `PluginPlayback.prepare` skips the size check when the plugin gives `size`, plus `NoRetryOnRefusal.kt`. This review changed nothing. Code locations below refer to HEAD plus that working tree, read only.

Tags: **KNOWN** = already on the user's list. **NEW** = not on it. **FIXED** = not seen in later versions, and code or a commit explains why.

---

## Ranked by user pain (how often × how bad)

### 1. PikPak sources take 10–25 s to start (every PikPak open, still in 0.8.56)
Plugins: 加里奥私藏 (pikpakshare), PikPak 资源分享 30TB (pikpakres30t), 大合集PikPak (pikpakdahj), AI短剧合集 15TB / 1.8TB (pikpakaidrama15t/18t), E-成人短剧 (pikpakaidrama). A typical open adds up like this (D 21:51:04 `new_ (9)`: total 14.5 s):
- a) **KNOWN.** Plugin `play` takes 5–9 s: it signs in again, gets a captcha for each step, deletes before returning, and runs a 2.5 s tail probe (`✕ GET dl-…/download/ 超时 2500ms`, 23× in C, 2× in D). Newest: D 21:51:04 `pikpakdahj.play 用时 7027ms`, D 21:52:01 `pikpakaidrama18t.play 用时 8807ms`. 401/403 on `/v1/auth/token` or `/drive/v1/files` (C 03:09:08, 19:02:19; D 21:50:57) are the same sign-in again.
- b) **KNOWN.** The app's `检查分段请求` takes 2.1–4.3 s (D 21:51:07 3135 ms, 21:52:04 3548 ms). `player/PluginPlayback.kt:prepare → rangeProbe`. A fix is in the working tree: skip the check when the plugin gives the size. It only helps if the PikPak plugins really return `size`.
- c) **NEW. Every new byte position on a PikPak node waits 3–5 s for its first byte, whatever the size.** Examples: `@0MB 首块 1024KB 用时 4089 ms` (D 21:51:11), `@235MB 首块 29KB 用时 3061 ms` (C 20:15:48), `@21MB 首块 157KB 用时 3317 ms` (C 19:46:27). An mp4 whose index sits at the end needs three of these waits one after another: start, then the end, then back to the start. Examples: C 03:03:54 → 03:03:58 → 03:04:06 (5.6 + 3.7 + 7.9 s); C 03:29:10 → :14 → :22; C 19:02:33 → :36 → :42. 0.8.45 (HEAD_KEEP) mostly fixed the trip back to the start. It is 10–60 ms in 0.8.53, but C 20:15:51 still took 2910 ms. The jump to the end is still a separate 3–4 s wait.
  Root cause: `player/ParallelProxy.kt:serve/pump`. Nothing is fetched before the player asks for it. The tail range is only requested after ExoPlayer has read the start and asked for it. With PikPak's ~3 s time to first byte, every serial range costs ~3 s.
- d) **NEW, older.** DNS look-up for each new PikPak download host takes 1.3–1.7 s (`解析域名 dl-a10b-1543.mypikpak.com 用了 1369ms`, 14× in C, last at 12-21 03:32, v0.8.45). `plugin/PluginHost.kt:isPrivateBounded` does a blocking look-up for each new host (a cache per host does not help, since every play gets a new `dl-*` node). OkHttp then looks it up again. Not seen in the 12-22 logs.
- e) **KNOWN.** Folder/detail calls for PikPak plugins take 5–12 s (C 02:55:03 `pikpakshare.detail 20448ms`, 03:00:04 11864 ms; D 21:51:52 1.8TB detail 12444 ms). Part of this is item 2 (waiting in line), part is the plugin itself (`share/detail 超时 1045ms（上限 1044ms）`: the plugin's time budget runs out).

### 2. Opening a show waits behind other work of the same plugin (NEW, still in 0.8.56)
Each plugin runs on **one thread** (`plugin/PluginRuntime.kt:25` single-thread executor, `call()` at :52). A home refresh in the background, the quiet detail refresh (0.8.47), or the next-episode address finder (0.8.55) blocks the detail/play the user just tapped. `Plugins.call` counts the waiting time in its `用时`.
- D 21:51:39 open 「性斗」 → `pikpakaidrama18t.home 用时 12330ms` ends 21:51:50, then `detail 用时 12444ms` ends 21:51:52. The detail waited ~10 s for home and then took ~2 s by itself. **This explains the KNOWN "1.8TB detail 12 s"**: mostly waiting in line.
- D 21:50:45 open 「Alys」 → `pikpakdahj.home 7850ms` was running, `detail 6915ms` (about 5 s of it waiting).
- C 20:14:05 (v0.8.53, right after app start) → `pikpakaidrama15t.home 7717ms`, then `detail 6347ms`. The user tapped again at 20:14:24.
- C 20:17:08 选集 第一集: `play 用时 14769ms`, queued behind the plays finding the next episodes' addresses.
- D 21:48:52: after the user left 「美人妓」 for 「我爱我的美丽妈妈」, the old show's address finder kept going (`已提前找到地址：美人妓 3/4/5/6` until 21:49:04, each `ksou.play` ~2.9 s). It delayed the new show's detail and play by ~1.5–3 s.

Root causes:
- One thread per plugin and no priority for what the user tapped (`PluginRuntime`).
- `ui/MainViewModel.kt:prefetchAhead` cancels `aheadJob` only when a *different* episode starts the loop. Leaving the player or opening another show does not stop it. The depth only rises: `BasePlayerActivity.tick` → `AheadWindow.depth`, and buffering never lowers it.
- Related: docs/bugs-from-code.md #8 (a call waiting in line can hit the 5/30 s timeout and kill the runtime).

### 3. The picture appears, then spins at 00:02–00:03 (NEW, still in 0.8.56)
19 spins, 292 s in total, in C+D; 13 of them longer than 10 s. Typical: `第 1 次转圈 6.6 秒，位置 00:02，开始时前方缓冲 0 秒` (D 21:50:08, Z-早春晴朗, PikPak). Also C 20:16:00 6.7 s, C 02:57:51 16.8 s, C 03:33:21 18.1 s. Quark: C 19:20:30 40.6 s at 00:02.

Root causes:
- `player/PlayerActivity.kt:85` `setBufferDurationsMs(20_000, 60_000, 2_000, 15_000)`: playback starts with only 2 s buffered, which is the first 1 MB chunk.
- `ParallelProxy.pump`: after the first chunk, `refill(up.limit)` starts 6 (PikPak) or 16 (Quark) chunks at once. They share the line equally, but the player needs them **in order**. The next in-order chunk gets only 1/6 to 1/16 of the bandwidth, so the player runs dry right away (`实测 0.4 MB/s，16 线程（播放占 17）` at C 19:20:09).
- A 06:50 国宝 4K (37 GB, ~1.3 MB/s): 32 s to the first picture for the same reason. The line was also simply too slow for that file.

### 4. The proxy treats every new player request as a seek and throws away chunks it is downloading (NEW; seen in v0.8.46/0.8.48, code unchanged)
- Retry at the same spot: C 19:20:16 (Quark 昂贵的糖果). ExoPlayer timed out (`SocketTimeoutException: Read timed out`) and asked again at almost the same position. The proxy cancelled all 16 running chunks, each with 0.25–1.3 MB already read (`断流详情 … 已读=408750/4194304` ×16), and started over: `@1MB 首块 1024KB 用时 3597 ms`. Then a **40.6 s spin**.
- Two read spots: C 19:02 and 03:33 (PikPak 30TB `qkrwldnjs614.mp4`, a badly interleaved file). ExoPlayer switched between ~863 MB and ~5345 MB. Each switch cancelled the other spot and paid PikPak's 3–5 s again: `代理送出首块（863MB 处）本步 16782 ms`, `（5365MB）9740 ms`, `（869MB）29409 ms`, then `60 秒还没出画面`. Earlier the same file had spins of 25.9 s and 39.1 s at 26:15–26:17.
- Root cause: `player/ParallelProxy.kt:serve` (~line 205–216). The comment says "A player reads one stream over one connection at a time, so a new read is a seek". So `generation++`, read-ahead is cancelled, and every call outside the first 4 MB is cancelled. `fetchNet` drops the partial bytes. `awaitChunk` throws `superseded`.
- The 断流 lines are in fact these cancels, not server cuts (see item 13). Related: docs/bugs-from-code.md #10.

### 5. Wrong episode when tapping a file in a folder — FIXED in 0.8.55 (seen in v0.8.48 and v0.8.53)
- C 19:46:10 tap 「第六集.mp4」 → `开始取流 PikPak 第1集` → `播放 第六集.mp4 第七集.mp4`.
- Same at C 20:14:27 (v0.8.53). C 20:16:24 tap 「第三集.mp4」 → `播放 第三集.mp4 第七集.mp4`.
- Fix: commit 6a3fd40 ("Plugin detail currentEpisodeId is kept"), released in 0.8.55. D (0.8.56) 21:50:57 tap 「new_ (9)」 → `播放 new_ (9).mp4`, correct. This is one confirming case only.
- The title showing the name twice (`第六集.mp4 第七集.mp4`) is still open: docs/bugs-from-code.md #9.

### 6. 下一集 runs backwards in a folder series (NEW, open per code)
- In AI短剧合集 15TB the episode list from the file's detail is reversed: 第一集 = `第7集`, 第二集 = `第6集`, 第三集 = `第5集` (C 20:16:54, 20:18:31, 20:17:44).
- 0.8.49 sorts only the folder's number buttons (`ui/DetailScreen.kt:182`, `EpisodeNo.all`). `source.episodes` keeps the plugin's order. So 下一集, auto-next and the address finder (`MainViewModel.prefetchAhead` index+1, `BasePlayerActivity` next) go 第三集 → 第二集.
- Not seen yet in 0.8.56 logs; the code is unchanged.

### 7. 红果短剧: encrypted (`key`) streams played as plain (NEW, v0.8.56; likely, not proven)
- D 21:47:50.844 `W/Plugin:红果短剧: 流声明了本 App 不支持的处理 [key]，按普通流播放，可能失败`.
- Ep 2 (ExoPlayer) picked a decoder at 21:47:51 but never logged `出首帧`. The user left about 3 s later.
- Just before that, mpv played something with **694 `[ad] Error decoding audio`** and ~700 AAC errors (`Reserved bit set`, `Prediction is not allowed in AAC-LC` …) in a few seconds, with a 19 s start (`mpv 开始播放 累计 19093 ms`). That is typical of encrypted samples.
- Root cause: `plugin/PluginVideo.kt` lists `key` as unsupported. `player/PluginPlayback.kt:prepare` only warns. There is no decryption.
- The plugin (`hongguo.js:sortAndBuildStreams`) puts clear streams first, but returns keyed ones when no clear one exists.

### 8. 电影侠: dead lines → 20 s and then fails (KNOWN part + plugin, v0.8.56)
- D 21:48:02 「放弃」: `dyx00.detail 用时 7343ms`, including `404 GET v.fengbao15.com/…/index.m3u8 2850ms`. The same 404 probe runs again in play (21:48:12, 621 ms).
- Then ExoPlayer got `403` on `player.yzzyvip-35.com` ×4 (21:48:16–21:48:23, **KNOWN**; the working-tree `NoRetryOnRefusal` targets it). After the switch to mpv nothing played; the user left at ~21:48:28.
- Root cause: mostly the plugin (`dyx00` line check: it probes the dead fengbao line twice; the yzzyvip CDN refuses by region). App side: the Exo 403 retries, and no automatic switch to the next line or stream after a 403.
- Also 电影侠 home 4.4 s (`/show/1-----1-1.html 3327ms`) and A 07:17 「文武」 12.7 s.

### 9. PikPak API TLS handshake failure → "打开失败" with raw SSL text (NEW, v0.8.48 and v0.8.56)
- C 19:45:54 `✕ GET api-drive.mypikpak.com/drive/v1/share/file_info … SSLV3_ALERT_HANDSHAKE_FAILURE / HANDSHAKE_FAILURE_ON_CLIENT_HELLO` → `pikpakaidrama15t.detail 失败：E_NETWORK` → `打开失败：详情加载失败：api-drive.mypikpak.com：Read error: ssl=0x…`. The user tapped again at 19:45:56 and it worked.
- D 21:49:04 same on `user.mypikpak.com/v1/shield/captcha/init` (E-成人短剧 home 6.5 s).
- Root cause: `plugin/PluginHost.kt:httpRequest`: any `IOException` becomes `E_NETWORK` at once, with no single retry on a fresh connection for a passing handshake failure. The raw BoringSSL text reaches the user.

### 10. Covers: slow, and the poster store adds a round trip that never pays off (NEW, still in 0.8.56)
- `PosterStore.get` runs before every new cover's original link (`ui/PosterStore.kt:FetcherImpl.fetch`: phone cache → store → original, one after another). A miss is a 404 that took ~2 s on 12-21 (`封面失败 posters.wrkjq8j2q.workers.dev：HTTP 404，2050ms`, 647× before 0.8.52 hid them).
- Store hits are **0** in every summary since 0.8.46 (`海报库：命中 0，未命中 500，新存 198`, D 21:51:40). Covers already stored are also in the 2 GB phone cache, so the store is never the one that answers.
- D average 1122–1258 ms per cover. PikPak thumbnails take 3–5 s each (`封面慢 sg-thumbnail-drive.mypikpak.com：HTTP 200，5157ms`, 22× in D). `pic.hfdqcn.cn` once took 30 s.
- Older: PikPak thumbnails 404 (C 12-21, 8×), the user's own `quark-links` worker 502/slow (C 18:57), `thumb-c-zb.drive.quark.cn` 403 (A).
- **FIXED:** 404s from the store counted as failed covers, and the 145 `Unable to create a fetcher that supports:` blank-cover lines (last at C 18:57:39, v0.8.47) were silenced by 0.8.52 (bb8e8b4).
- `海报库连不上，先跳过 5 分钟` is logged 21× in one second (C 15:55:53): `Breaker.failed()` is hit by many covers at once. Cosmetic.

### 11. The same thing gets opened 2–5 times, which doubles the work (NEW, v0.8.53, code unchanged)
- C 20:14:05 / 20:14:24 「第六集」: two `pikpakaidrama15t.play` at once (12849 ms and 753 ms).
- C 20:15:28 / :34 / :37 「第一集」: **two players launched**, `播放 第一集…` at 20:15:38 and 20:15:40, with two proxy streams.
- C 18:56:49–18:57:31 「11虎牙斗鱼网易cc主播舞蹈合集」 opened 5×, each `详情（已存）`.
- The user taps again because the first try is slow (items 1, 2). There is no single play job that a new tap cancels.
- Root cause: `ui/MainViewModel.kt:playPlugin` starts a new `viewModelScope.launch` each time (docs/bugs-from-code.md #3).
- Also each `详情（已存）` still runs a quiet detail refresh on the plugin thread (0.8.47), which feeds item 2.

### 12. A no-picture case with 36–47 s already buffered (v0.8.48; not seen again; cause unproven)
- C 19:46:20 `第六集 … 15 秒还没出画面，状态 就绪，已缓冲 36 秒` → `30 秒 … 已缓冲 47 秒，正在加载=false` → first picture after **58.9 s**.
- It happened right after a second open of the same file (19:46:17), so two players or pages were likely involved. 0.8.53 added more logging. The 0.8.53 retry (20:14) started in 17.5 s with no such state.

### 13. The log loses history and misleads diagnosis (NEW, low pain, still in 0.8.56)
- `player/MpvPlayerActivity.kt:logObserver` writes every libav message as `AppLog.w`. In D that was 1772 mpv lines plus 2530 `[overflow]` lines in a few seconds, and the shared log starts at 21:47:50 with everything earlier lost.
- `ParallelProxy.fetchNet` logs `断流详情` **before** checking whether the call was cancelled. Most 断流 lines in C/D are normal cancels from closing or seeking (no `区段 … 次失败` follows them). `预读失败 … ：null` and `：Canceled` are cancels too.

### 14. Plugin-side slowness and failures (plugin problems, not app code)
- 1.8TB home 12.3 s (D 21:51:50), 15TB home 6–9.8 s, 大合集PikPak home 7.9 s (`share/detail 超时 3328ms（上限 3324ms）`), E-成人短剧 home 6.5–7.9 s with `404 GET jingxuan.detat52593.workers.dev/covers/ea/index.json 3858ms`, quarkheji home 7.2 s, ksou home 5.2 s.
- A (v0.8.35): 黄桃短剧 ep 2 play 20.4 s (tries `aihuangdou.com` timeout → `huangdougw.com` 404 → `huangtaoc.com` 404). Not seen in D (huangtao.play 521 ms).
- A: JavRanking detail 7.7–12.8 s and 「SDNM-569」 `没有可播放的地址`. Not seen since 12-20.
- A: 快搜TV `E_UPSTREAM 该集需要会员或购买（原站VIP锁定）`. Expected; the site locks it.
- B 21:07:04 (v0.8.43): LTX无码合集 `detail 失败：E_TIMEOUT 超出时间预算（卡在：读取文件夹）` after 9.6 s.
- `播放域名 … 不在 permissions.media 里` (黄果/黄桃/电影侠): manifest housekeeping, harmless.

---

## Fixed or not seen in later versions
- **Likely FIXED by 0.8.41/0.8.43** (HTTP/1.1, 6 × 2 MB): PikPak chunks failing with `unexpected end of stream` → ExoPlayer `ERROR_CODE_IO_NETWORK_CONNECTION_FAILED` → switch to mpv → `E/mpv 播放失败 错误码 -16` (A ×5, B ×2; 121 + 12 lines; 0 in C/D).
- **Not seen since v0.8.43, unverified:** HTTP 416 on PikPak ranges near the end, which broke playback after a seek (A 07:19 IPX-177 at 6.77 GB, B 21:00 HBAD-268 at 4.94 GB, LTX plugin). 0.8.37 fixed it for plugins that take the app's PikPak login. C/D had no seeks near the end, so it is not proven gone for plugins without that login.
- **FIXED 0.8.54:** next-episode warm-up downloading bytes and running size checks beside the playing episode (C 20:14–20:16 `已提前准备好` with `检查分段请求` each). 0.8.56 shows only `已提前找到地址`.
- **FIXED 0.8.45 (mostly):** the trip back to the file start after reading the end index (8 s in v0.8.45/0.8.46; ~0 s in 0.8.53, once 2.9 s).
- **FIXED 0.8.52:** cover-log noise (see item 10).
- **FIXED 0.8.55:** wrong episode from a folder tap (item 5).

## Not established
- Whether the PikPak plugins return `size`, so the working-tree probe skip actually takes effect (item 1b).
- Whether 红果 keyed streams are really encrypted media. Strong hints only (item 7).
- What mpv played before 21:47:50 in D (cut from the log).
- The cause of item 12.

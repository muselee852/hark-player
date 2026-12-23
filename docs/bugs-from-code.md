# Bugs found by reading the code (read-only review, 2026-12-22, main @ 8d5f5f8 = 0.8.56)

Not committed. No code changed. Paths are relative to `app/src/main/java/com/muselee/harkplayer/`.
Severity: crash / wrong behavior / slow / cosmetic. Ranked by how many users hit it × how bad.
Nothing here was run on a device; every item is from the code only.

---

## 1. Folder file, landscape video: stays stuck in portrait (0.8.56 regression) — wrong behavior
- **Where:** `player/BasePlayerActivity.kt:156-158` + `:393-398`
- **What the user sees:** tap a normal (wide) video in a folder → black full screen in portrait, the picture is a thin strip in the middle; phone rotation does nothing (orientation is locked to USER_PORTRAIT).
- **Why:** `startChrome()` sets portrait + `portraitFull = true` for `fullOnly` and waits for "the picture says which way". `onVideoSize()` starts with `verticalVideo = false`; for a wide video `vertical == verticalVideo` → `return` at line 393, so line 396 (`SENSOR_LANDSCAPE`) is never reached. Applies to both cores (Exo calls it from `PlayerActivity.kt:280`, mpv from `MpvPlayerActivity.kt:263`).
- **Fix:** before the early return: `if (fullOnly && !vertical && requestedOrientation != SENSOR_LANDSCAPE) { portraitFull = false; requestedOrientation = SENSOR_LANDSCAPE }`.

## 2. Same lines: `else if` now hangs off the new `if` — wrong behavior (0.8.56 regression)
- **Where:** `player/BasePlayerActivity.kt:395-398`
- **What the user sees:** in a series (not from a folder), a vertical episode followed by a wide one: the wide one opens in "portrait full screen" (black page, small picture, no details under it) instead of the normal page.
- **Why:** before 0.8.56 the `else if (portrait) portraitFull = true` belonged to `if (!vertical) portraitFull = false`. Line 396 was inserted between them, so the `else` now runs whenever `!( !vertical && fullOnly )`, i.e. also for a wide video when not fullOnly → `portraitFull = true` right after it was set false.
- **Fix:** braces: `if (!vertical) { portraitFull = false; if (fullOnly) requestedOrientation = LANDSCAPE } else if (portrait) portraitFull = true`. (Fold together with #1.)

## 3. Tapping episodes quickly: the older one can win — wrong behavior
- **Where:** `ui/MainViewModel.kt:601-612` (plugin), `:649-667` (spider), `:505/511` (resume), `player/BasePlayerActivity.kt:260-273`
- **What the user sees:** in the player tap 第3集 then 第4集 before 3 loads → 第3集 plays while 选集 highlights 第4集 and 观看历史 says 4; or 4 plays from 3's resume position.
- **Why:** each `playPlugin`/`playSpider` starts a new `viewModelScope.launch` and never cancels the previous one. The only guard, `isCurrent(openId)`, is the show id, which does not change between episodes. Whichever finishes last calls `PlayerLauncher.playlist` (onNewIntent loads it). `pendingResumeMs` is one shared field, so the first finisher takes the other episode's resume.
- **Fix:** keep one `playJob`; `playJob?.cancel()` at the start of `playEpisode`, and capture `resumeMs` in the coroutine instead of `takeResume()`.

## 4. Leaving the player while the next episode loads: a player pops up again — wrong behavior
- **Where:** `player/BasePlayerActivity.kt:483` (abandon only `if (waiting …)`), `ui/MainViewModel.kt:609-610`, `:654-663`
- **What the user sees:** tap 选集 (or auto next) and press back before it starts → a few seconds later the player opens by itself on the home screen.
- **Why:** `abandon()` (which makes `isCurrent()` false) runs only while the page was still `waiting` for the first stream. After the first episode played, back does not bump `openId`, so the pending resolve still launches. Also the check is *before* `PluginPlayback.play()`, which then does network work (`resolvesToPrivate` DNS and, when the plugin gave no size, `rangeProbe`; `player/PluginPlayback.kt` `prepare`, ~lines 45-62) before launching — leaving during that probe is not caught even on the waiting page.
- **Fix:** in `onDestroy` abandon when `isFinishing && current === this && (waiting || switching != null)`; and re-check `isCurrent(openId)` right before `PluginPlayback.launch` (split `play` into `prepare` + check + `launch`).

## 5. An old show's failure shows up on the new show — wrong behavior
- **Where:** `ui/MainViewModel.kt:422`, `:611`, `:666`; `player/PlaybackSession.kt:88`
- **What the user sees:** open show A, back out while it loads, open show B → B's waiting page shows "这个视频暂时播不了" with A's reason (and a "播放失败" toast on home), and stops waiting.
- **Why:** the `onFailure` branches call `PlaybackSession.fail(...)` without `isCurrent(id/openId)`; `failure` is one global that B's `startWaiting()` loop reads (`BasePlayerActivity.kt:285`). (The success branches do check.) `playPlugin`'s onFailure also lacks the CancellationException filter the spider one has.
- **Fix:** `if (session.isCurrent(id)) session.fail(...)` in all three, same for the toast.

## 6. Download and playback delete each other's cache files — wrong behavior
- **Where:** `download/BlockCache.kt:110-120,144-147`; callers `player/ParallelProxy.kt:256` (keep = proxy streams only), `download/DownloadCenter.kt:209` and `download/HlsCache.kt:108` (keep = only their own key)
- **What the user sees:** cache near 12 GB, a download (缓存) running while watching another video → the video stalls / errors at already-cached parts, or the download fails with a file error.
- **Why:** each caller passes only its own key as "keep", so `makeRoom` can pick the other one's entry as least-recently-used. `delete()` closes the entry's `RandomAccessFile` and deletes the files, but the proxy still holds that `Entry` (`up.entry`) whose in-memory bitmap says "cached" → `entry.has()` true → `entry.read()` on a closed file throws for every cached range of that stream until the player is reopened.
- **Fix:** one in-use set inside BlockCache (add in `entry()`/download start, remove on player release/download end) that `makeRoom` always skips.

## 7. Home list jumps back / shows another category's items — wrong behavior
- **Where:** `ui/MainViewModel.kt:267-271` with `:190-212`, `:283-299`
- **What the user sees:** right after app start (list shown from disk, quiet refresh still running) scroll to the bottom → page 2 appears, then the list snaps back to page 1 and reloads; if you switch 目录 in that moment, the new 目录 can be overwritten by the home list.
- **Why:** `loadMore()` assigns `videoJob = launch{…}` without cancelling the running quiet refresh, so that job is orphaned (later `videoJob?.cancel()` in `selectCategory` no longer reaches it). When it finishes, `loadPage(1)` writes `videos = page 1, page = 1` over whatever is on screen; nothing checks that site/category are still the ones it loaded for.
- **Fix:** in `loadPage` onSuccess only apply if `it.site == site && it.categoryId == st.categoryId`; and in `loadMore` don't overwrite an active `videoJob` (use a separate `moreJob`).

## 8. Plugin calls time out while only waiting in line — wrong behavior
- **Where:** `plugin/PluginRuntime.kt:76-88` (`has()` 5 s at :49, `call()` 30 s at :52)
- **What the user sees:** "插件 … 执行超过 5s/30s" errors and the plugin restarting (login/cache lost) while it is busy, e.g. a search running on that plugin while opening its home, or 选集 tapped while next-episode addresses are being found ahead.
- **Why:** each plugin runs on one thread; `future.get(timeout)` starts counting when the task is *queued*, not when it starts. A call queued behind a long one times out → `dead = true`, `thread.shutdown()`, the whole runtime is thrown away though nothing was stuck.
- **Fix:** time the call from inside the task (record start in the callable; on timeout, if the task has not started yet, keep waiting / fail just this call without marking the runtime dead).

## 9. Title is the file name twice in folder playback — cosmetic (user-visible)
- **Where:** `ui/MainViewModel.kt:563`, `:603`, `:643` (same expression 3×); shown at `player/PlayerScreen.kt:280`
- **What the user sees:** "Show.S01E06.mkv Show.S01E06.mkv" (and when moving on: "Show.S01E06.mkv Show.S01E07.mkv").
- **Why:** for a file tapped in a folder, `vod.name` is the file name and the detail brings the whole series whose episode names are file names too (`autoPlay` already relies on `ep.name == vod.name`, line 442). Title = `"${vod.name} ${ep.name}"` when `episodes.size > 1`.
- **Fix (one helper used in all three):** use `ep.name` when `source.episodes.any { it.name == vod.name }`, else the current rule.
- Same root, lower impact: `seriesKey` (`BasePlayerActivity.kt:130`) = that file name, so a 片头/片尾 setting made in a folder only applies when that same file is opened first again, not to the folder's other files.

## 10. Seek on the proxy: old position keeps downloading — slow
- **Where:** `player/ParallelProxy.kt:211-216`, `:242-260`, `:262-313`, `:353-360`
- **What the user sees:** after dragging the progress bar, the new spot spins longer than needed on Quark/PikPak.
- **Why:** on a seek only calls already in `up.calls` are cancelled. Old `pump` tasks that are still blocked in `up.acquire()` or in the retry `Thread.sleep`, or waiting on `up.loading`, are not stopped (`cancel(false)` does not touch running tasks) and start a fresh request for the old range as soon as a permit frees — competing with the new position. No generation check inside `fetch`.
- **Fix:** pass the read's `gen` into `fetch`/`fetchNet` from `pump` and throw `CancellationException` if `up.generation.get() != gen` before `acquire()` and before each retry (calls already running for HEAD_KEEP stay as they are).

## 11. Cache check reads every cache file for every chunk — slow
- **Where:** `download/BlockCache.kt:110-111,125-141` called per chunk from `player/ParallelProxy.kt:256` and `download/DownloadCenter.kt:209`
- **What the user sees:** with many cached videos, high-speed streams/downloads write slower (all writers queue on one lock).
- **Why:** `makeRoom` is `@Synchronized` and calls `usedBytes()` → `list()`, which reads and parses every `.json` and every `.map` file (plus HlsCache.list) each time — once per 1-4 MB chunk.
- **Fix:** cache the used total like `sharedUsed()` does (re-measure at most every few seconds, add `incoming` in between).

## 12. Sub-folder tap shows a black full-screen player first — cosmetic (0.8.56)
- **Where:** `ui/DetailScreen.kt:185,192` → `ui/MainViewModel.kt:385-391,417-419`; `player/BasePlayerActivity.kt:158,283`
- **What the user sees:** in a folder, tapping an item that is itself a folder (first time) shows a black full-screen page with a spinner until its list loads, then it closes and the sub-folder grid appears.
- **Why:** `openVod(full = true)` launches `PlayerLauncher.pending(full)` before knowing it is a folder; `fullOnly` makes it black full screen; it only closes on `dismissed` (polled every 500 ms).
- **Fix:** for list items that the plugin marks as folders (or when `pending` is fullOnly), wait for the detail before opening the player; or open pending without `full` until the stream is known.

## 13. AES covers are never trimmed — wrong behavior (cache rule)
- **Where:** `ui/CoverImages.kt:79-80,93-95,103-106`
- **What the user sees:** nothing directly; video cache space slowly shrinks for users of sources with encrypted covers.
- **Why:** the 2 GB cover limit is Coil's disk cache on `covers/` only. Decrypted covers go to `covers-aes/` with no size limit and no deletion, yet that folder counts toward the 12 GB (`sharedDirs`), so past the cap videos are evicted instead.
- **Fix:** when writing to `covers-aes/`, delete oldest files (by lastModified, already touched on read) while `covers` + `covers-aes` > 2 GB.

## 14. mpv: possible native call after destroy — crash (rare, not proven on device)
- **Where:** `player/MpvPlayerActivity.kt:445-452` with `:256-265,270-279`
- **What could happen:** closing mpv right as a property event arrives.
- **Why:** `main.removeCallbacksAndMessages(null)` runs *before* `mpv.removeObserver(this)`. An event posted in between runs after `onDestroy` returned; `updateMediaInfo → maybeDirect` checks only `::mpv.isInitialized` (still true) and calls `mpv.setPropertyString` on the destroyed instance (runCatching can't catch a native fault). Whether the lib crashes on that I could not check.
- **Fix:** swap the order (removeObserver/removeLogObserver first, then removeCallbacks), or set a `destroyed` flag checked in the posted blocks.

---

## Checked, nothing found worth reporting
PlaybackSession prepare/claim (claim window is a known `shortcut`), PrefetchSlot(s), AheadWindow, PluginPlayback.prepare/rangeProbe, ParallelProxy parseRange/planChunks/awaitChunk, BlockCache entry (same-key/different-size is a known `shortcut`), Filters, DetailScreen Episodes/ranges, search jobs, PlayerActivity reload/switchToMpv/temp cleanup.

## Not checked (time)
Line by line: PluginHost (only skimmed), PluginVideo, Spiders/JsSpider/JarSpider, Quark/PikPak data classes, DownloadCenter beyond the cache call, HomeScreen/SearchScreen/Settings UI beyond back + paging, PlayerScreen beyond the top level. Main-thread IO: none proven (e.g. `Plugins.manifest()` on Main reads a file only on a cache miss, and `applyConfig` fills that cache on IO first) — not reported per the ANR rule.

## Note on the working tree
While this review ran, someone else had uncommitted edits in the repo (PlayerActivity.kt, PluginPlayback.kt, PluginVideo.kt, PluginVideoTest.kt, new NoRetryOnRefusal.kt + test). They are not mine and were left as they are. Line numbers above match the files as they are now, except PluginPlayback.kt, which is given by function.

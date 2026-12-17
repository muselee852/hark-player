# Hark影视

安卓影视播放器：Media3 ExoPlayer 硬件解码（4K / 60fps / 高码率），FFmpeg 补充音频格式。

- 订阅：TVBox 格式 `.json`（片源：苹果CMS JSON/XML 接口、type 3 JS 爬虫（drpy2 / catvod JS）、jar 爬虫（`csp_*`，dex jar）；多仓 `urls` / `storeHouse`；`parses` 解析；直播：m3u / txt）。Python 爬虫不支持
- 本地视频、网络链接（m3u8 / mp4 / mkv / rtsp / DASH）
- 播放时可查看分辨率、帧率、码率、解码器、丢帧

APK 由 GitHub Actions 自动编译（Actions → 最新一次运行 → Artifacts）。

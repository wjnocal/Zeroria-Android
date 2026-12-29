<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_app_icon.png" width="88" alt="Zeroria app icon">
</p>
<h1 align="center">Zeroria · Android</h1>
<p align="center">Separate shelves for novels and comics. Pick up where you left off on another device.</p>
<p align="center">
  <a href="README.md">简体中文</a> · <a href="#choose-an-apk">Download APK</a> · <a href="#first-steps">First steps</a> · <a href="#comics-and-illustrations">Comics</a> · <a href="#novel-source-updates">Source updates</a> · <a href="#sync-and-backups">Sync and backups</a> · <a href="#build-and-run">Build and run</a>
</p>

Zeroria is a native Android reader built with Java and XML. The interface is in Chinese. Read TXT and EPUB files offline without an account, browse public charts on Qidian and Fanqie, or use Discover (发现) to compare sources, preview chapters and download books.

> [!NOTE]
> This guide covers `feature/mangadex-comics`. Both editions built from this branch include **a separate comics shelf, online comics and in-app updates for novel sources**. The published [v4.130 release](https://github.com/wjnocal/Zeroria-Android/releases/tag/v4.130) predates these features. Check the version shown on the [latest release](https://github.com/wjnocal/Zeroria-Android/releases/latest) or [build this branch](#build-and-run).

<p align="center">
  <img src="docs/preview/shelf.png" width="30%" alt="Bookshelf with three sample texts">
  <img src="docs/preview/reading.png" width="30%" alt="Reading Su Shi on a light paper background">
  <img src="docs/preview/typesetting.png" width="30%" alt="Font size and line spacing controls">
</p>

<p align="center">
  <img src="docs/preview/comic-shelf.png" width="30%" alt="Comics shelf">
  <img src="docs/preview/comic-reader.png" width="30%" alt="Comic reader">
  <img src="docs/preview/source-updates.png" width="30%" alt="Novel source updates">
</p>
<p align="center">Branch preview · Comics shelf, comic reader and novel source updates</p>

## Choose an APK

Install one edition. Both share the same package name and signing certificate. The dual-engine edition adds the Tomato downloader for Fanqie novels.

| Latest stable release | Requirements | What you get |
| --- | --- | --- |
| [Standard · zeroria.apk](https://github.com/wjnocal/Zeroria-Android/releases/latest/download/zeroria.apk) | Android 7.0 or later | Local reading, third-party sources and Fanqie web sign-in. The native engine supports resumable downloads and reading while a book downloads. |
| [Dual engine · zeroria_tomato.apk](https://github.com/wjnocal/Zeroria-Android/releases/latest/download/zeroria_tomato.apk) | ARM64 device running Android 8.0 or later | All standard features plus the Tomato option in the Fanqie chapter preview. Tomato adds a book to the shelf once the download finishes. Chapter availability varies. |

The app update checker (我的 → 通用设置 → 检查软件更新) looks for your installed edition. To switch, install the other APK from the same or a newer [release](https://github.com/wjnocal/Zeroria-Android/releases) over the current installation.

## First steps

- **Open a book.** On the bookshelf (书架), select 小说 and tap ＋ in the top right to import a TXT or EPUB file, or open the sample essay 《赤壁赋》.
- **Adjust the page.** Tap the center of the page, then Settings (设置). Choose sliding pages, a page curl or scrolling. Adjust fonts, spacing and margins, or change the chapter detection rule for TXT files.
- **Keep notes and organize books.** Long-press text to add a note. Long-press a cover to categorize, pin, rename or export. Rebuild a TXT or EPUB offline from local chapters. EPUB includes a table of contents and the available cover. Choose **导出原文件** to keep the original layout and illustrations.
- **Review your reading.** Footprints (足迹) shows reading time and streaks. Under 我的 → 通用设置 → 界面颜色, follow the system or pick a color without changing your reading paper.

## Comics and illustrations

Open 书架 → 漫画 and tap the **magnifying glass** to search online, or go to 发现 → 漫画. Tap **＋** on the comics shelf to import a CBZ, ZIP or folder of images, or connect a Komga or Kavita library. The novel and comics shelves keep separate layouts.

| Goal | Where to start |
| --- | --- |
| Read on MangaDex | Search or browse rankings. Use 仅可读 to check for available chapters. Open a title, select a language and tap a chapter. Enable Bangumi under ⋯ → 漫画源管理 for additional Chinese descriptions and ratings. |
| Explore Pixiv | Select Pixiv separately in comic search. Find public, all-ages manga and still illustrations by tag or artwork link. Explore artists and series. The app remembers your preview position. Tap 收藏 to add a work to the shelf. |
| Resume and follow releases | Open a saved title. Tap the center of the page for the chapter list and settings. Choose a reading direction, two-page spreads or vertical scrolling. The ⋯ menu on the shelf includes chapter updates, offline files and source settings. |

MangaDex supports online reading. You can save eligible Pixiv works and Komga volumes offline with permission. See the [comics guide](docs/manga-reading.md) (Chinese). Replay tutorials under 我的 → 通用设置 → 帮助与教程.

## Charts and online search

| Where | What to try |
| --- | --- |
| Qidian | Browse popular new books and monthly votes in either channel. Open 全部榜单 for more charts, categories and time filters where available. |
| Fanqie | Browse picks by channel and switch between popular and new books by category. Open the original chart for rankings beyond the public preview. |
| Discover (发现) | Enter a title, author or supported book URL. Results appear as sources respond. Tap a grouped title to compare authors, sources and latest chapters. |

**From charts to your shelf.** Select 查看目录与下载 on a Fanqie book to preview that edition, or 在线搜这本书 to compare sources by title. In Discover, select 只搜番茄 or paste a Fanqie book URL or ID. Tap an available chapter to preview it and return later from 最近在线阅读.

**Fanqie accounts.** In both editions the native engine reads public chapters by default. Fanqie SVIP subscribers can open 我的 → 登录账号 → 番茄小说, sign in on Fanqie’s website and tap 完成 to use their web reading permissions. Switch back to public chapters under 我的 → 账号管理.

**Download text settings.** Under 我的 → 通用设置 → 下载正文, you can turn off ad filtering for third-party sources. Native Fanqie and Tomato skip this filter. On Android 10 and later you can convert new chapter text to Simplified or Traditional Chinese. The default keeps the original script. Existing chapters and titles stay unchanged. Resumed downloads keep their original settings.

**Read while downloading.** With the native engine, choose a source and TXT or EPUB. Start reading when the first chapter is ready. Other chapters download in parallel in the background. Check progress, pause or resume under 我的 → 下载管理. You can also resume by choosing the same book, source and format while the chapter list is unchanged. Only finished downloads sync over WebDAV.

Automatic updates from the original source and appending chapters from other sources are experimental. See the [source guide](docs/online-reading.md) (Chinese).

## Novel source updates

When a site changes, you can update its search, chapter list and text extraction rules without reinstalling Zeroria. Both editions fetch the same index from [Zeroria-Sources](https://github.com/wjnocal/Zeroria-Sources) and verify its signature and each rule file’s digest before use. Of the 32 bundled novel sources, 31 support independent updates. The native Fanqie adapter and comic sources ship with app updates.

1. Open 我的 → 通用设置 → 小说书源更新 or 发现 → 书源 → 小说书源更新. Tap 检查更新 to check for updates. Compare installed and repository versions under 全部书源.
2. Update one source or tap 全部更新. The app asks before adding new sources in bulk. By default, Zeroria checks when it enters the foreground and waits 24 hours after a successful check. Automatic installation is off by default and only updates installed sources when enabled.
3. Use 回退上次更新 to undo the last update or 恢复内置规则 to restore the bundled rules. Both actions turn off automatic installation and keep your shelf, reading positions and downloaded chapters.

In 全部书源, tap 复测 to check a site or 检测全部 to check all enabled novel sources. Manual checks request only home pages without search terms or account information. Searches, previews and downloads also track connectivity. Three consecutive failures display 站点暂时不可用. You can still retry. Automatic retries count once. Cancellation, offline periods, rate limits and access restrictions do not count. A successful connection clears the warning. The warning expires after 30 minutes. Verification challenges, denied requests and rate limits each have a separate message. A reachable home page does not guarantee access to a catalog or chapter.

Optional rechecks (自动复查异常站点) are off by default and require automatic update checks. While the app is open, enabled sources with repeated connection failures can be checked again at most once per day. A successful connection or an explicit restriction ends rechecks. These records stay on the device and are scoped to each rule version.

API 2 rules can select the mobile or desktop site for each source. If the published catalog is older, the app keeps its newer bundled rules. When 零点小说 returns a catalog error, the app offers previews of recent chapters and waits for a complete catalog before allowing a full download. Placeholder pages from 笔趣阁中文网 are excluded from saved chapters.

Checking source rules is separate from checking for new chapters. The [protocol for Android, iOS and HarmonyOS](https://github.com/wjnocal/Zeroria-Sources/blob/main/docs/protocol.md) documents the shared format for client developers.

## Sync and backups

> [!IMPORTANT]
> **Back up each device before your first sync or before enabling the new shelf.** On Android, 我的 → 备份数据 exports a JSON file with paths, reading positions, bookmarks and notes. **Book text and local comic images are excluded.** Keep the original files separately. Restore (我的 → 恢复数据) skips existing books. Before uninstalling or changing devices, check that your books open on the other device.

Open 我的 → WebDAV 同步. Enter the HTTPS endpoint, username and app password, then tap 测试连接 (Test connection) and 保存连接 (Save connection). Use the same account and directory on each device. After saving a new connection, choose a mode.

| Goal | What to tap | What syncs |
| --- | --- | --- |
| Share a novel shelf with [iOS](https://github.com/wjnocal/Zeroria-iOS), [HarmonyOS](https://github.com/wjnocal/Zeroria-HarmonyOS/releases) or older Android clients | 使用旧版全量同步 → 确认全量同步. If already using legacy sync, tap 立即全量同步. | Legacy sync covers all supported books, covers, categories, reading positions, bookmarks, notes and reading statistics. **Deletions propagate both ways.** Novels use `NovelReaderSync/manifest.json`. Online comics and local comic archives use a separate `comics.json` and require compatible clients. |
| Choose different books for each phone or tablet | On each device, go to 云端书架 and tap 浏览书架 → 启用新版. | **Selective sync is currently available only on Android.** Enabling it preserves the legacy shelf and stops this device from writing to the old manifests. Future changes stay separate between the two modes. |

### Using the new cloud shelf

On either the novel or comic shelf, tap **⋯ → 云端书架** at the top right to open the Cloud tab. If needed, tap 设置 WebDAV to set up the connection. Opening the shelf leaves your sync mode unchanged.

1. **Bring over older books.** Open the top-right menu (更多 → 迁移旧版书架), preview the list, select books and tap 确认迁移. The old manifests stay intact. Choose which devices should download the migrated books.
2. **Transfer books.** In 本机, long-press to select multiple books. Choose 仅上传一次 for a one-time upload or 上传并持续同步 to keep syncing. In 云端, tap a title and choose 只下载副本 for a local copy or 在本机持续同步 for ongoing sync. Stopping sync keeps existing copies.
3. **Assign devices.** On the cloud shelf, open 设备, choose a device and use 分配书单 to assign books or 同步设置 to pick what syncs. You can override settings per book. Changes take effect on the target device at its next sync. Profile, reading time and automatic uploads of new books are off by default. Enable each on the device itself. Reading time covers local history across the library and excludes events attributed to other accounts.
4. **Review and recover.** Tap 立即同步 to sync now. If prompted, choose which reading position to keep. 仅从云端移除 keeps local copies. 从所有设备删除 also requests deletion on synced devices. Removed books remain visible and recoverable in 更多 → 回收站 for **30 days**. Reassign devices after restoring. When entries disappear, history and files may still remain on the server.

**Comics.** MangaDex and Pixiv sync saved work IDs, chapter lists and reading positions. Existing xkcd bookmarks from earlier versions still sync. Cached and offline images stay on the device. Uploading local CBZ, ZIP or image-folder comics sends the images. Ongoing sync for local comic archives (本地漫画原文件) defaults to off in the new mode. Manual uploads still send the images. Private Komga and Kavita libraries stay out of WebDAV.

**Account access.** Anyone using the same WebDAV account can read the entire sync directory, including records and notes for unassigned books. Removing a device does not revoke account access. Keep your credentials private. Shelf backgrounds and local file paths stay on the device. See the [WebDAV v2 protocol](docs/webdav-v2.md) for details.

## Build and run

Open the repository root on `feature/mangadex-comics` in Android Studio and install Android SDK Platform 37. Use the bundled JDK for Gradle. The Java source level is 11. After Gradle sync, run the `app` module on an emulator or device, or build a standard debug APK from the repository root.

```sh
sh gradlew :app:assembleDebug
```

On Windows, run `.\gradlew.bat :app:assembleDebug`. The output is `app/build/outputs/apk/debug/app-debug.apk`.

**Signing and dual-engine builds.** For signed builds, set your own `storeFile`, `storePassword`, `keyAlias` and `keyPassword` in `~/.config/zeroria-android/signing.properties`. Keep the configuration and keystore outside the repository. Run `sh gradlew :app:assembleRelease` for the standard release build.

For the dual-engine build, save the [Tomato v2.5.2 Android ARM64 binary](https://github.com/zhongbai2333/Tomato-Novel-Downloader/releases/tag/v2.5.2) outside the repository. Gradle registers the dual-engine task only when you supply the file path.

```sh
sh gradlew :app:assembleTomato -PtomatoArm64=/absolute/path/to/TomatoNovelDownloader-Android_arm64-v2.5.2
```

The [build script](app/build.gradle.kts) checks the binary’s SHA-256 digest. The signed outputs are `app/build/outputs/apk/release/app-release.apk` and `app/build/outputs/apk/tomato/app-tomato.apk`.

The package name is `com.wjnocal.novelreader`. In-place updates require a matching signature and a version code at least as high as the installed version. A local build typically uses a different key from the published APK. Try it on an emulator first.

## Tests

```sh
sh gradlew :app:testDebugUnitTest
```

[Unit tests](app/src/test/java/com/wjnocal/novelreader) cover chart parsing, downloads, EPUB handling, comic catalogs and source rule updates. Network tests are skipped by default. Run the live Fanqie chart and public chapter checks separately.

```sh
NR_FANQIE_LIVE=1 sh gradlew :app:testDebugUnitTest --rerun-tasks --tests '*FanqieChartsTest'
NR_FANQIE_DOWNLOAD_LIVE=1 sh gradlew :app:testDebugUnitTest --rerun-tasks --tests '*FanqieSourceTest'
```

## Data and artwork

The app encrypts the WebDAV password locally using Android Keystore. Sync sends books and reading data to your chosen server. Search, charts, online comics, cover matching and downloads contact third-party sites. Some [sources](app/src/main/assets/online_sources.json) use HTTP. Source update checks fetch public rule files from GitHub. Redact credentials, server addresses and reading history when reporting issues. Keep backups private.

Zeroria is a personal learning project, not an official Qidian or Fanqie client. The source parser draws on [freeok/so-novel](https://github.com/freeok/so-novel). Third-party pages may change or become unavailable. Only access, download and export content you have permission to use.

The app icon, landscape and default covers were created with OpenAI image generation tools. See the [artwork list](docs/Artwork.md).

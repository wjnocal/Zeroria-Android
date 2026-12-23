<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_app_icon.png" width="88" alt="Zeroria app icon">
</p>
<h1 align="center">Zeroria · Android</h1>
<p align="center">Read TXT and EPUB on Android. Pick up where you left off on another device.</p>
<p align="center">
  <a href="README.md">简体中文</a> · <a href="https://github.com/wjnocal/Zeroria-Android/releases/latest/download/zeroria.apk">Download APK</a> · <a href="#build-and-run">Build and run</a> · <a href="#sync-and-backups">Sync and backups</a>
</p>

Zeroria is a native Android reader built with Java and XML, with a Chinese interface. Import a book and read offline without creating an account. When you want to find your next book, browse public charts on Qidian and Fanqie and send a title to search.

<p align="center">
  <img src="docs/preview/shelf.png" width="30%" alt="Bookshelf with three sample texts">
  <img src="docs/preview/reading.png" width="30%" alt="Reading Su Shi on a light paper background">
  <img src="docs/preview/typesetting.png" width="30%" alt="Font size and line spacing controls">
</p>

## First steps

- **Open a book.** Tap ＋ in the top right of the bookshelf (书架) to import a TXT or EPUB file, or open the sample essay 《赤壁赋》.
- **Adjust the page.** Tap the center of the page, then Settings (设置). Choose sliding pages, a page curl or scrolling. Adjust fonts, spacing and margins, or change the chapter detection rule for TXT files.
- **Keep notes and organize books.** Long-press text to add a note. Long-press a cover to categorize, pin, rename or export. Choose **导出 TXT/EPUB** to rebuild a TXT or EPUB offline from local chapters. EPUB includes a table of contents and the available cover. Choose **导出原文件** to keep the original layout and illustrations. Comics always export the original file.
- **Review your reading.** Footprints (足迹) shows reading time and streaks. Under 我的 → 通用设置 → 界面颜色, follow the system or pick a color without changing your reading paper.

## Charts and online search

| Where | What to try |
| --- | --- |
| Qidian | Browse popular new books and monthly votes in either channel. Open 全部榜单 for more charts, categories and time filters where available. |
| Fanqie | Browse picks by channel and switch between popular and new books by category. Open the original chart for rankings beyond the public preview. |
| Discover (发现) | Enter a title, author or supported book URL. Results appear as sources respond. Tap a grouped title to compare authors, sources and latest chapters. |

**From charts to your shelf.** Select 查看目录与下载 on a Fanqie book to preview that exact edition, or 在线搜这本书 to compare sources by title. In Discover, select 只搜番茄 or paste a Fanqie book URL or ID.

Standard builds access public pages directly. No custom server, cookies or external downloader are required. The preview counts available chapters, locked chapters and skipped front matter separately. Only public text is downloaded, which may be less than the full book. Read during background downloads, export TXT or EPUB, and resume with the same edition, source and format if the catalog is unchanged.

**Download text settings.** Under 我的 → 通用设置 → 下载正文, you can turn off ad filtering for third-party sources. Native Fanqie and Tomato skip this filter. On Android 10 and later you can convert new chapter text to Simplified or Traditional Chinese. The default keeps the original script. Existing chapters and titles stay unchanged. Resumed downloads keep their original settings.

**Read while downloading.** Choose a source and TXT or EPUB. Start reading when the first chapter is ready. Other chapters download in parallel in the background. Check progress under 我的 → 下载管理. To resume, choose the same book, source and format while the chapter list is unchanged. Only finished books sync over WebDAV.

Automatic updates from the original source and appending chapters from other sources are experimental. See the [source guide](docs/online-reading.md) (Chinese).

## Sync and backups

1. Keep the original book files on each device before your first sync. On Android, export a JSON backup under 我的 → 备份数据.
2. Open 我的 → WebDAV 同步. Enter the HTTPS endpoint, username and app password. Use the same account and directory on all devices.
3. Test the connection (测试连接), then save and sign in (保存并登入) to start syncing. The app syncs in the foreground. Tap 立即同步 for a manual sync. If prompted, choose which reading position to keep.

Android shares `NovelReaderSync/manifest.json` with [iOS](https://github.com/wjnocal/Zeroria-iOS) and [HarmonyOS](https://github.com/wjnocal/Zeroria-HarmonyOS/releases). Books, covers, categories, reading positions, bookmarks, notes and statistics sync. Shelf backgrounds and local file paths stay on the device. Leave the server directory name unchanged.

> [!IMPORTANT]
> Deletions propagate across devices. Android JSON backups include file paths, positions, bookmarks and notes, **not the book files**. Restore (我的 → 恢复数据) skips titles already on the shelf. Before switching devices or uninstalling, save your TXT or EPUB files separately or verify that the synced books open on another device.

## Build and run

Requires **Android 7.0 (API 24)** or later. [Download the latest APK](https://github.com/wjnocal/Zeroria-Android/releases/latest/download/zeroria.apk) or [browse releases](https://github.com/wjnocal/Zeroria-Android/releases). The screenshots and instructions describe the current source tree. Published builds may have a different name or feature set.

1. Open the repository root in Android Studio and install Android SDK Platform 36.1. Use the bundled JDK for Gradle. The Java source level is 11.
2. After Gradle sync, run the `app` module on an emulator or device. To build a debug APK from the repository root:

```sh
sh gradlew :app:assembleDebug
```

On Windows, run `.\gradlew.bat :app:assembleDebug`. The output is `app/build/outputs/apk/debug/app-debug.apk`.

The package name remains `com.wjnocal.novelreader`. In-place updates require a matching signature and a version code at least as high as the installed version. A local debug build may use a different signing key. Try it on an emulator first.

## Tests

```sh
sh gradlew :app:testDebugUnitTest
```

[Unit tests](app/src/test/java/com/wjnocal/novelreader) cover chart parsing, downloads, reading in progress and EPUB handling. Network tests are skipped by default. Run the live Fanqie chart and public chapter checks separately:

```sh
NR_FANQIE_LIVE=1 sh gradlew :app:testDebugUnitTest --rerun-tasks --tests '*FanqieChartsTest'
NR_FANQIE_DOWNLOAD_LIVE=1 sh gradlew :app:testDebugUnitTest --rerun-tasks --tests '*FanqieSourceTest'
```

## Data and artwork

The app encrypts the WebDAV password locally using Android Keystore. Sync sends books and reading data to your chosen server. Search, charts, cover matching and downloads contact third-party sites. Some [sources](app/src/main/assets/online_sources.json) use HTTP. Redact credentials, server addresses and reading history when reporting issues. Keep backups private.

Zeroria is a personal learning project, not an official Qidian or Fanqie client. The source parser draws on [freeok/so-novel](https://github.com/freeok/so-novel). Third-party pages may change or become unavailable. Only access, download and export content you have permission to use.

The app icon, landscape and default covers were created with OpenAI image generation tools. See the [artwork list](docs/Artwork.md).

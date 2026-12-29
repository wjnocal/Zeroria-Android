<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_app_icon.png" alt="Zeroria 应用图标" width="88">
</p>
<h1 align="center">Zeroria · Android</h1>
<p align="center">小说与漫画分架阅读，换一台设备也能接着读。</p>
<p align="center">
  <a href="#选择安装包">下载 APK</a> · <a href="#快速开始">快速开始</a> · <a href="#漫画与插画">漫画与插画</a> · <a href="#小说书源更新">书源更新</a> · <a href="#跨端同步与备份">同步与备份</a> · <a href="#编译与安装">编译与安装</a> · <a href="README.en.md">English</a>
</p>

Zeroria 是用 Java 和 XML 编写的原生 Android 阅读器。无需注册即可离线阅读 TXT 和 EPUB，也可以从起点、番茄的公开榜单找书，在「发现」里选书源、试读和下载。

> [!NOTE]
> 本文介绍 `feature/mangadex-comics` 分支。**漫画书架、在线漫画和小说书源热更新**在这个分支的纯净版和双引擎版中都可用，尚未包含在已发布的 [v4.130](https://github.com/wjnocal/Zeroria-Android/releases/tag/v4.130) 中。请检查[最新正式版](https://github.com/wjnocal/Zeroria-Android/releases/latest)的版本号，或[从本分支编译](#编译与安装)。

<p align="center">
  <img src="docs/preview/shelf.png" width="30%" alt="书架与三篇内置试读作品">
  <img src="docs/preview/reading.png" width="30%" alt="在浅色纸张上阅读苏轼的《赤壁赋》">
  <img src="docs/preview/typesetting.png" width="30%" alt="在阅读设置中调整字号与行距">
</p>

<p align="center">
  <img src="docs/preview/comic-shelf.png" width="30%" alt="漫画书架">
  <img src="docs/preview/comic-reader.png" width="30%" alt="漫画阅读器">
  <img src="docs/preview/source-updates.png" width="30%" alt="小说书源更新">
</p>
<p align="center">漫画分支预览 · 漫画书架、漫画阅读器、小说书源更新</p>

## 选择安装包

两个安装包任选其一。它们共用包名和签名，区别在于是否内置 Tomato 小说下载引擎。

| 最新正式版 | 设备要求 | 如何选择 |
| --- | --- | --- |
| [纯净版 · zeroria.apk](https://github.com/wjnocal/Zeroria-Android/releases/latest/download/zeroria.apk) | Android 7.0 及以上 | 适合本地阅读、第三方书源和番茄网页账号用户。原生引擎支持边下边读和断点续传。 |
| [双引擎版 · zeroria_tomato.apk](https://github.com/wjnocal/Zeroria-Android/releases/latest/download/zeroria_tomato.apk) | Android 8.0 及以上的 ARM64 设备 | 包含纯净版全部功能。番茄目录预览中还可选「Tomato · 下载整本」，整本下载完成后加入书架。可用章节取决于站点。 |

「我的 → 通用设置 → 检查软件更新」会匹配当前安装包。要切换版本，可从[发布页](https://github.com/wjnocal/Zeroria-Android/releases)下载同版或更高版本的另一个安装包，直接覆盖安装。

## 快速开始

- **读第一本书**　在「书架」切到「小说」，点右上角的 ＋，从设备导入 TXT 或 EPUB。也可以直接打开「随手读」里的《赤壁赋》，试试翻页和批注。
- **调整排版**　轻点正文中央，点「设置」。可选滑动翻页、仿真翻页或滚动阅读，也能调整字体、字号、行距和页边距。TXT 目录分章不准时，可以更换分章关键词。
- **整理书架**　长按正文选中文字、写笔记。长按书封可以分类、置顶、改名或导出。可从本地章节离线生成 TXT，或生成带目录和已有封面的 EPUB。要保留原书排版和插图，请选「导出原文件」。
- **回顾阅读**　到「足迹」查看阅读时长和连续阅读天数。「我的 → 通用设置 → 界面颜色」可跟随系统或自选颜色，不影响阅读时的纸张配色。

## 漫画与插画

打开「书架 → 漫画」，点**放大镜**在线搜索，或从「发现 → 漫画」进入。点 **＋** 可导入 CBZ、ZIP、图片文件夹，或连接 Komga、Kavita 个人书库。小说和漫画分别保存书架布局。

| 想做什么 | 怎么用 |
| --- | --- |
| 找中文漫画 | 在 MangaDex 搜索或浏览榜单，点「仅可读」检查目录。在作品详情切换语言，点章节开读。可在「⋯ → 漫画源管理」启用 Bangumi 补充中文简介和评分。 |
| 浏览 Pixiv | 在漫画搜索中单独选择 Pixiv。可按标签或作品链接查找公开的全年龄漫画和静态插画，查看画师和系列。试读保留进度，点收藏才加入书架。 |
| 续读与追更 | 从漫画书架打开收藏，轻点画面中央调出目录和设置，可选左右翻页、双页或纵向滚动。点书架「⋯」进入追更中心、离线管理或漫画源管理。 |

各来源支持的功能不同。MangaDex 提供在线阅读，部分 Pixiv 作品和 Komga 分册在获得授权后可离线保存。详见[漫画阅读与来源设置](docs/manga-reading.md)。要重看引导，打开「我的 → 通用设置 → 帮助与教程」。

## 广场与在线搜书

| 入口 | 可以做什么 |
| --- | --- |
| 起点中文网 | 切换男频、女频，浏览人气新书和月票总榜。「全部榜单」提供更多榜单，可按原榜支持的分类和周期筛选。 |
| 番茄小说 | 浏览男女频精选，按分类切换阅读榜和新书榜。每榜展示公开首屏，更多排名可打开原榜查看。 |
| 发现 | 输入书名、作者或支持的作品链接。同名结果合并展示，点开即可比较作者、书源和最新章节，不必等所有书源返回。 |

**从榜单到书架**　在番茄作品详情点「查看目录与下载」直接查看章节，或点「在线搜这本书」比较不同书源。在「发现」可切换「只搜番茄」，也可粘贴作品链接或书籍 ID。点可读章节即可试读，随后可从「最近在线阅读」继续。

**番茄网页账号**　两个版本的原生引擎默认读取公开章节。有番茄 SVIP 账号时，在「我的 → 登录账号 → 番茄小说」前往官网登录，点「完成」后按账号的网页阅读权限获取章节。可在「我的 → 账号管理」切回公开章节。

**下载正文**　在「我的 → 通用设置 → 下载正文」可关闭第三方书源的广告过滤。番茄原生和 Tomato 始终跳过这层过滤。Android 10 及以上可选择将新下载和追加的正文转为简体或繁体，默认保持原文。目录标题和已下载内容不变，续传沿用任务开始时的设置。

**边下边读**　使用原生引擎时，选好书源和 TXT 或 EPUB 格式，首章就绪后就能开读，其余章节在后台并行下载。到「我的 → 下载管理」查看进度、暂停或续传。也可重新选择同一本书、同一书源和格式，目录未变时可续传。下载完成后才能通过 WebDAV 同步这本书。

原书源自动查更和跨书源追加章节仍在验证。详见[在线搜书与书源维护](docs/online-reading.md)。

## 小说书源更新

网站改版后，可单独更新搜索、目录和正文解析规则，无需重装应用。两个版本从 [Zeroria-Sources](https://github.com/wjnocal/Zeroria-Sources) 获取同一份索引，核验签名和规则文件摘要后生效。内置 32 个小说书源，其中 31 个支持独立更新。番茄专用适配器和漫画来源随应用升级。

1. 打开「我的 → 通用设置 → 小说书源更新」，或从「发现 → 书源 → 小说书源更新」进入。点「检查更新」，在「全部书源」对照本地与仓库版本。
2. 可逐项更新或点「全部更新」。批量添加新书源前会请你确认。「自动检查」默认开启，应用进入前台时检查，成功后 24 小时内不重复自动检查。「自动更新」默认关闭，开启后只自动更新已安装的规则。
3. 若新规则不适用，可选「回退上次更新」或「恢复内置规则」。两项操作都会关闭自动更新，保留书架、阅读进度和已下载章节。

在「全部书源」中，点「复测」检查单个站点，或点「检测全部」检查所有已启用的小说书源。手动检测只请求站点首页，不发送搜索词或账号信息。搜索、预览和下载也会记录连接状态。连续 3 次连接失败时会提示「站点暂时不可用」，仍可继续尝试。自动重试合并计数，取消、断网、限流和权限错误不计入。成功访问会清零，提示在 30 分钟后失效。网页验证、拒绝访问和限流会分别提示。首页能连通时，目录和章节仍可能受限。

「自动复查异常站点」默认关闭，需先开启「自动检查」。开启后仅在使用应用时复测曾连续失败的已启用书源，每站至少间隔 24 小时。访问恢复或站点明确要求验证、拒绝访问、限流时停止复测。检测记录仅保存在本机，书源规则升级后重新计数。

客户端支持按书源选择手机版或电脑版页面的 API 2 规则。若线上目录暂时落后于内置规则，会保留当前规则。零点小说完整目录报错时可试读详情页的最近更新，恢复完整目录后才能下载全书。笔趣阁中文网的“手打中”占位页不会作为正文保存。

规则更新与小说追更彼此独立。维护者可参考 Android、iOS 和鸿蒙共用的[书源接入协议](https://github.com/wjnocal/Zeroria-Sources/blob/main/docs/protocol.md)。

## 跨端同步与备份

> [!IMPORTANT]
> **首次同步或启用新版前，先在每台设备上备份。** Android 在「我的 → 备份数据」导出 JSON，记录书籍路径、进度、书签和笔记等，**不含正文和本地漫画图片**。请另存原文件。「我的 → 恢复数据」会跳过已有书籍。换机或卸载前，先在另一台设备上确认书籍能正常打开。

打开「我的 → WebDAV 同步」，填写 HTTPS 服务地址、用户名和应用专用密码，点「测试连接」和「保存连接」。各设备使用同一账号和目录。首次保存后按需选择同步方式。

| 使用场景 | 如何选择 | 同步范围 |
| --- | --- | --- |
| 与 [iOS](https://github.com/wjnocal/Zeroria-iOS)、[鸿蒙](https://github.com/wjnocal/Zeroria-HarmonyOS/releases) 或旧版 Android 共用小说书架 | 点「使用旧版全量同步 → 确认全量同步」。已使用旧版的设备可点「立即全量同步」 | 双向同步全部受支持的书籍、封面、分类、进度、书签、笔记和阅读统计。**删除记录也会同步**。小说使用 `NovelReaderSync/manifest.json`，在线漫画和本地漫画归档另用 `comics.json`，需要兼容的漫画客户端。 |
| 只同步选中的书，给手机和平板分配不同书单 | 每台设备在「云端书架」点「浏览书架 → 启用新版」 | **新版按需同步目前仅支持 Android**。启用后本机保留旧书架，停止写入旧版清单。两个版本后续的改动不会自动互通。 |

### 使用新版云端书架

在小说或漫画书架，点右上角「⋯ → 云端书架」即可直达「云端」页。首次使用点「设置 WebDAV」保存连接。打开页面不会自动切换同步方式。

1. **迁移旧书**　点右上角「更多 → 迁移旧版书架」，预览后勾选需要的书，点「确认迁移」。旧版清单保持原样。迁移到云端后，再选择要下载的设备。
2. **上传或下载**　在「本机」长按多选，选「仅上传一次」或「上传并持续同步」。在「云端」点书名，选「只下载副本」或「在本机持续同步」。取消同步会保留已有副本。
3. **分配设备**　进入云端书架的「设备」页，选设备后点「分配书单」或「同步设置」，可单独设置每本书的同步内容。远程改动在目标设备下次同步时生效。头像与昵称、阅读时长、自动上传新增书籍默认关闭，只能在本机开启。开启阅读时长后会同步本机历史时长，已归属其他账号的时长记录会跳过。
4. **核对和恢复**　点「立即同步」，遇到进度冲突时选择保留本机或云端进度。「仅从云端移除」保留本地副本，「从所有设备删除」会传播到同步设备。移除的书在「更多 → 回收站」可见并可恢复 **30 天**。恢复后需重新分配设备。到期后应用隐藏记录，服务器上的历史和文件可能仍然保留。

**漫画范围**　MangaDex 和 Pixiv 同步收藏编号、目录和进度，旧版 xkcd 收藏仍可同步。缓存及离线图片留在本机。同步本地 CBZ、ZIP 或图片文件夹会上传漫画图片。新版的「本地漫画原文件」持续同步默认关闭，手动上传仍会传送图片。Komga 和 Kavita 私人书库内容不上传。

**账号权限**　同一 WebDAV 账号可读取整个同步目录，包括未分配书籍的记录和笔记。移除设备不会撤销账号权限。请使用自己的账号，避免共享密码。书架背景和本机文件路径留在本机。详见 [WebDAV v2 协议](docs/webdav-v2.md)。

## 编译与安装

用 Android Studio 打开 `feature/mangadex-comics` 分支的仓库根目录，安装 Android SDK Platform 37，使用 Android Studio 自带的 JDK 运行 Gradle。Java 源码级别为 11。同步完成后运行 `app` 模块，或在仓库根目录构建纯净版调试包。

```sh
sh gradlew :app:assembleDebug
```

Windows 使用 `.\gradlew.bat :app:assembleDebug`。产物位于 `app/build/outputs/apk/debug/app-debug.apk`。

**签名与双引擎版**　要构建已签名的纯净版或双引擎版，在 `~/.config/zeroria-android/signing.properties` 中配置自己的 `storeFile`、`storePassword`、`keyAlias` 和 `keyPassword`。请将签名文件和密钥库保存在仓库外。纯净版使用 `sh gradlew :app:assembleRelease`。

双引擎版还需将 [Tomato v2.5.2 的 Android ARM64 文件](https://github.com/zhongbai2333/Tomato-Novel-Downloader/releases/tag/v2.5.2) 单独保存在仓库外，传入文件的绝对路径。仅传入该参数时才注册双引擎构建任务。

```sh
sh gradlew :app:assembleTomato -PtomatoArm64=/absolute/path/to/TomatoNovelDownloader-Android_arm64-v2.5.2
```

[构建脚本](app/build.gradle.kts) 校验 Tomato 文件的 SHA-256。签名配置就绪时，两个正式构建的产物分别为 `app/build/outputs/apk/release/app-release.apk` 和 `app/build/outputs/apk/tomato/app-tomato.apk`。

应用包名为 `com.wjnocal.novelreader`。覆盖安装需要签名一致，且版本号不低于已安装版本。自行编译的包通常与发布包签名不同，建议先用模拟器试运行。

## 测试

```sh
sh gradlew :app:testDebugUnitTest
```

[单元测试](app/src/test/java/com/wjnocal/novelreader)覆盖榜单解析、在线下载、EPUB 处理、漫画目录和书源规则更新。联网用例默认跳过。以下命令分别验证番茄公开榜单和公开正文下载。

```sh
NR_FANQIE_LIVE=1 sh gradlew :app:testDebugUnitTest --rerun-tasks --tests '*FanqieChartsTest'
NR_FANQIE_DOWNLOAD_LIVE=1 sh gradlew :app:testDebugUnitTest --rerun-tasks --tests '*FanqieSourceTest'
```

## 数据与素材

WebDAV 密码通过 Android Keystore 加密保存在本机。同步会把书籍和阅读数据传到你指定的服务器。搜索、查看榜单、阅读在线漫画、匹配封面或下载时，应用会请求相应的第三方站点。部分[书源](app/src/main/assets/online_sources.json)使用 HTTP。检查书源更新时会访问 GitHub 上的公开规则。提交问题前，请遮盖账号、服务器地址和阅读记录，不要公开备份文件。

Zeroria 是个人练习项目，并非起点或番茄的官方客户端。书源解析参考了 [freeok/so-novel](https://github.com/freeok/so-novel)。第三方页面可能变化或暂时不可用，请仅访问、下载和导出你有权使用的内容。

应用图标、山水背景和默认书封插画使用 OpenAI 图像生成工具制作。详见[素材清单](docs/Artwork.md)。

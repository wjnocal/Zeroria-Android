<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_app_icon.png" alt="Zeroria 应用图标" width="88">
</p>
<h1 align="center">Zeroria · Android</h1>
<p align="center">在 Android 上读 TXT 和 EPUB，换一台设备也能接着读。</p>
<p align="center">
  <a href="https://github.com/wjnocal/Zeroria-Android/releases/latest/download/zeroria.apk">下载 APK</a> · <a href="#快速开始">快速开始</a> · <a href="#编译与安装">编译与安装</a> · <a href="#跨端同步与备份">同步与备份</a> · <a href="README.en.md">English</a>
</p>

Zeroria 是用 Java 和 XML 编写的原生 Android 阅读器。导入本地书籍就能离线阅读，不必注册账号。想找下一本书时，可以逛逛起点和番茄的公开榜单，再带着书名去「发现」选书源。

<p align="center">
  <img src="docs/preview/shelf.png" width="30%" alt="书架与三篇内置试读作品">
  <img src="docs/preview/reading.png" width="30%" alt="在浅色纸张上阅读苏轼的《赤壁赋》">
  <img src="docs/preview/typesetting.png" width="30%" alt="在阅读设置中调整字号与行距">
</p>

## 快速开始

- **读第一本书**　点「书架」右上角的 ＋，从设备导入 TXT 或 EPUB。也可以直接打开「随手读」里的《赤壁赋》，试试翻页和批注。
- **调整排版**　轻点正文中央，点「设置」。可选滑动翻页、仿真翻页或滚动阅读，也能调整字体、字号、行距和页边距。TXT 目录分章不准时，可以更换分章关键词。
- **整理书架**　长按正文选中文字、写笔记。长按书封可以分类、置顶、改名或导出。选择「导出 TXT/EPUB」可离线从本地章节生成 TXT 或带目录和已有封面的 EPUB。要保留原书排版和插图，请选「导出原文件」。漫画仅导出原文件。
- **回顾阅读**　到「足迹」查看阅读时长和连续阅读天数。「我的 → 通用设置 → 界面颜色」可跟随系统或自选颜色，不影响阅读时的纸张配色。

## 广场与在线搜书

| 入口 | 可以做什么 |
| --- | --- |
| 起点中文网 | 切换男频、女频，浏览人气新书和月票总榜。「全部榜单」提供更多榜单，可按原榜支持的分类和周期筛选。 |
| 番茄小说 | 浏览男女频精选，按分类切换阅读榜和新书榜。每榜展示公开首屏，更多排名可打开原榜查看。 |
| 发现 | 输入书名、作者或支持的作品链接。同名结果合并展示，点开即可比较作者、书源和最新章节，不必等所有书源返回。 |

**小说书源更新**　在「我的 → 通用设置 → 小说书源更新」或小说搜索的书源选择面板中，可从 [Zeroria-Sources](https://github.com/wjnocal/Zeroria-Sources) 检查、更新或回退规则，无需重装应用。自动检查默认开启，自动安装默认关闭。普通版和双引擎版共用同一份规则。番茄专用适配器仍随应用升级。

**从榜单到书架**　番茄作品详情可点「查看目录与下载」，直接查看这本书的公开章节；「在线搜这本书」仍可按书名比较不同书源。在「发现」可切换「只搜番茄」，也可粘贴作品链接或书籍 ID。

普通版直接访问番茄公开页面，无需配置服务器、Cookie 或外部下载器。下载前会列出可下载、锁定和跳过的封面版权页数量。仅收录公开正文，不下载锁定章节；公开范围可能少于全书。支持后台下载、边下边读和 TXT / EPUB 导出。中断后选择同一作品、书源和格式，在目录未变化时可续传。

**下载正文**　在「我的 → 通用设置 → 下载正文」可关闭第三方书源的广告过滤。番茄原生和 Tomato 始终跳过这层过滤。Android 10 及以上可选择将新下载和追加的正文转为简体或繁体，默认保持原文。目录标题和已下载内容不变，续传沿用任务开始时的设置。

**边下边读**　选好书源和 TXT 或 EPUB 格式，首章就绪后就能开读，其余章节在后台并行下载。到「我的 → 下载管理」查看进度。中断后重新选择同一本书、同一书源和格式，目录未变时可续传。下载完成后才能通过 WebDAV 同步这本书。

**在线漫画**　在「发现」点击「漫画」可搜索 MangaDex 的中文章节，查看目录并在线阅读。收藏后的漫画会出现在书架，退出后会保留章节和页码。首版使用 MangaDex 公开 API 和临时图片缓存，不绕过登录、验证或付费限制。详细说明见[在线漫画阅读](docs/manga-reading.md)。

原书源自动查更和跨书源追加章节仍在验证。详见[在线搜书与书源维护](docs/online-reading.md)。

## 跨端同步与备份

1. 首次同步前，在各设备上保留书籍原文件。Android 端还可在「我的 → 备份数据」导出 JSON。
2. 打开「我的 → WebDAV 同步」，填写 HTTPS 服务地址、用户名和应用专用密码。各端使用同一账号和目录。
3. 点「测试连接」，成功后点「保存并登入」开始首次同步。以后可在前台自动同步，也可点「立即同步」。若进度冲突，按提示选择保留本机或云端的位置。

与 [iOS 版](https://github.com/wjnocal/Zeroria-iOS) 和[鸿蒙版](https://github.com/wjnocal/Zeroria-HarmonyOS/releases) 共用 `NovelReaderSync/manifest.json`。书籍、封面、书架分类、进度、书签、笔记和阅读统计通过 WebDAV 同步。书架背景和本机文件路径不会同步，也无需手动改名或移动云端目录。

> [!IMPORTANT]
> 双向同步会传播删除操作。Android 的 JSON 备份记录书籍路径、进度、书签和笔记等信息，**不含书籍正文**。「我的 → 恢复数据」会跳过书架上已有的同名书。换机或卸载前，请另存 TXT / EPUB，或先在另一台设备上确认同步的书能打开。

## 编译与安装

最低支持 **Android 7.0（API 24）**。可直接[下载最新 APK](https://github.com/wjnocal/Zeroria-Android/releases/latest/download/zeroria.apk)，或查看[全部版本](https://github.com/wjnocal/Zeroria-Android/releases)。本文和截图对应当前源码，已发布 APK 的功能和名称以发布说明为准。

1. 用 Android Studio 打开仓库根目录，安装 Android SDK Platform 37.0。Gradle 使用 Android Studio 自带的 JDK，项目的 Java 源码级别为 11。
2. 等待 Gradle 同步完成，选择 `app` 和模拟器或实机，点击运行。也可以在仓库根目录构建调试包：

```sh
sh gradlew :app:assembleDebug
```

Windows 使用 `.\gradlew.bat :app:assembleDebug`。产物位于 `app/build/outputs/apk/debug/app-debug.apk`。

应用沿用包名 `com.wjnocal.novelreader`。覆盖安装需要签名一致、版本号不低于已安装版本。自编译的调试包可能与已发布 APK 签名不同，建议先用模拟器试运行。

## 测试

```sh
sh gradlew :app:testDebugUnitTest
```

[单元测试](app/src/test/java/com/wjnocal/novelreader)覆盖榜单解析、在线下载、边下边读和 EPUB 处理。联网用例默认跳过。以下命令分别验证番茄公开榜单和公开正文下载：

```sh
NR_FANQIE_LIVE=1 sh gradlew :app:testDebugUnitTest --rerun-tasks --tests '*FanqieChartsTest'
NR_FANQIE_DOWNLOAD_LIVE=1 sh gradlew :app:testDebugUnitTest --rerun-tasks --tests '*FanqieSourceTest'
```

## 数据与素材

WebDAV 密码通过 Android Keystore 加密保存在本机。同步会把书籍和阅读数据传到你指定的服务器。搜书、查看榜单、匹配封面或下载时，应用会请求相应的第三方站点；部分[书源](app/src/main/assets/online_sources.json)使用 HTTP。提交问题前，请遮盖账号、服务器地址和阅读记录，不要公开备份文件。

Zeroria 是个人练习项目，并非起点或番茄的官方客户端。书源解析参考了 [freeok/so-novel](https://github.com/freeok/so-novel)。第三方页面可能变化或暂时不可用，请仅访问、下载和导出你有权使用的内容。

应用图标、山水背景和默认书封插画使用 OpenAI 图像生成工具制作。详见[素材清单](docs/Artwork.md)。

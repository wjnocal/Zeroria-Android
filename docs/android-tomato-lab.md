# 安卓本机下载器验证

本地增强版与普通版共用包名 `com.wjnocal.novelreader`、签名配置、图标和[版本号](../app/build.gradle.kts)。签名一致时可覆盖安装并保留原书架，旧独立测试包 com.wjnocal.novelreader.tomatolab 的数据不会合并。仅供本地使用，未审核第三方发布文件的再分发许可。

## 构建

单独从 [Tomato v2.5.2](https://github.com/zhongbai2333/Tomato-Novel-Downloader/releases/tag/v2.5.2) 下载 TomatoNovelDownloader-Android_arm64-v2.5.2 到仓库外。仅 ARM64；不需要 Termux 或电脑上运行服务。Gradle 校验指定版本的 SHA-256，文件不随源码提交。

    sh gradlew :app:assembleTomato -PtomatoArm64=/absolute/path/to/TomatoNovelDownloader-Android_arm64-v2.5.2
    sh gradlew :app:testDebugUnitTest

不传属性时不注册实验构建。产物 app/build/outputs/apk/tomato/app-tomato.apk。普通 debug/release 不内置该下载器。

## 广场

在「广场」切换起点中文网、番茄小说。番茄显示男女频推荐、分类阅读榜和新书榜。榜单只显示官网公开首屏（最多 10 本），可点原榜继续查看。在详情中选择「番茄下载」会按作品编号打开下载页，仍需手动确认下载。浏览榜单不会启动下载器。

联网回归：`NR_FANQIE_LIVE=1 sh gradlew :app:testDebugUnitTest --rerun-tasks --tests '*FanqieChartsTest'`。

## 实测入口

1. 打开「发现 → 番茄小说」。输入书名、作者、作品编号或 fanqienovel.com/page/ 作品链接。
2. 示例《西游记》可单独试下第二回。其余作品需确认整本下载。只处理有权使用的作品。
3. 在此页面等候下载。完成时检查本次任务记录、失败数、EPUB 章节数与正文可读性，再导入书架。重复书名不会覆盖原书。单章和全书分别存放。
4. 本地下载器为独立进程，和阅读器共享 Android 身份，不是独立安全沙箱。仅绑定 127.0.0.1，随机端口和临时密码，客户端不用系统代理、不跟随重定向。仅当发起操作时运行。查询和下载会联网访问第三方服务。
5. 本阶段不支持退出页面后续传或自动追更。异常强退可能残留缓存。

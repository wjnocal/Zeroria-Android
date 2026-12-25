# MangaDex 漫画阅读

Zeroria 的漫画入口首版使用 MangaDex 公开 API。进入「发现」后点击「漫画」，可以搜索支持简体中文或繁体中文章节的作品，查看目录、收藏作品，并在线阅读章节。

## 阅读流程

1. 在「发现」点击「漫画」。
2. 输入标题并搜索。
3. 打开作品详情，选择章节。
4. 收藏后会在书架中显示为「在线漫画」。
5. 退出阅读器后再次打开，应用会恢复到上次的章节和页码。

章节图片会按页写入应用缓存。首版支持在线阅读和临时缓存，暂不把 MangaDex 章节导出为本地文件。

## API 处理

- 作品搜索和目录使用 `api.mangadex.org`。
- 章节图片使用 MangaDex `@Home` 返回的服务地址。
- 请求有间隔控制、超时、429 重试和失败提示。
- 章节图片使用磁盘缓存，缓存文件写入完成后才替换目标文件。

## 内容与来源说明

应用展示 MangaDex 和汉化组名称，并保留作品来源链接。MangaDex API 的使用要求包括署名、处理汉化组下架请求，以及不得对其内容投放广告或销售访问权限。应用只显示接口返回的可用章节，不绕过登录、验证或付费限制。

## 代码参考

- [MangaDex API 文档](https://gitlab.com/mangadex-pub/mangadex-api-docs)
- [Mihon](https://github.com/mihonapp/mihon)
- [Neko](https://github.com/nekomangaorg/Neko)
- [Keiyoushi extensions-source](https://github.com/keiyoushi/extensions-source)

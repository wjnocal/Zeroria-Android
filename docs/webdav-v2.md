# Zeroria WebDAV 云端书架协议 v2

本文按 Android 客户端当前实现整理，供 iOS、macOS 和鸿蒙实现互操作时使用。独立客户端应能在只给出 WebDAV 根地址和账号的情况下重建云端书架。文中的 ID、示例内容和测试向量均为虚构数据。本文描述的是 Android 的行为，其他客户端须通过互操作测试后才能声明兼容。

## 一次同步如何工作

1. 首次启用时建目录，读取全部事件，登记本设备。新设备的持续同步书单为空。只登记设备不会上传整个本地书架。
2. 每轮重新列出事件目录。校验本地缓存，下载尚未缓存的事件，按确定的顺序重放，得到设备、书籍、进度分支、回收站、设置和阅读时长。
3. 重试本机排队的传输，检查适用于本机的删除请求，再按本机书单和各组开关处理书籍。缺少本地副本且正文同步关闭时跳过该书。启用新增书籍自动上传后，只考虑随后出现且未排除的书。
4. 需要新增正文或头像时，先存对象，再发布引用它的事件。每个事件确认成功后才加入内存状态。按已启用的组单独处理个人资料、排版和时长。
5. 保存本机与云端各自的比较基准、待处理冲突及摘要。失败时保留已经发布的事件，下一轮从云端重新读取。一次操作可能产生多个事件，整个批次没有跨文件事务。

断网时将显式上传和下载按账号与书籍 ID 保存在本机，保留用户选择的一次性或持续同步模式。用户可以在离线状态取消待传输任务。取消和删除不会作为新任务自动重放。切回已启用的账号时，已有本机书籍不算新书，新增书籍自动上传只作用于之后加入的书籍。普通本机书架、书签和笔记的删除意图绑定当前账号。已有账号归属的阅读时长事件不会自动上传到另一个新版账号。

**选择同步控制正文传输和本机应用范围。** 同一账号下的客户端仍会读取其他书籍的事件，包括标题、目录、进度、书签、摘录、笔记和已发布的个人资料。设备分配不提供读写权限隔离。协议未对事件和 ZIP 做端到端加密，建议使用 HTTPS 和受信任的私有 WebDAV 账号。

## 目录与传输

所有路径均相对于用户配置的 WebDAV 基址。路径大小写固定。

```text
NovelReaderSync/
  v2/events/<event-id>.json
  objects/<sha256>.zip
  avatars/<sha256>.png
  tmp/
  history/
    previous-manifest.json
  manifest.json
  comics.json
```

- v2 只向 `v2/events/` 追加事件。`objects/` 和 `avatars/` 与 v1 共用。`manifest.json`、`comics.json` 和 `history/previous-manifest.json` 属于旧版，v2 不改写它们。`tmp/` 和 `history/` 会随目录初始化建立。
- 逐层 `MKCOL`。遇到 HTTP 405 先确认目录存在。列事件用 `PROPFIND` 和 `Depth: 1`，解析 `DAV:multistatus` 中的 `response/href`。关闭重定向和 DTD。地址只解码一次，保留字面量 `+`，限定同源同目录的直接子文件。忽略目录自身、外部地址、子目录、临时文件、带查询或片段的地址和非标准文件名。从合法文件名重新构造请求，避免直接访问返回的 URL。
- 文件名匹配 `[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\.json`，与正文 `id` 精确对应。使用 UTF-8 单个 JSON 对象，拒绝重复键、尾随数据、错误编号和无效编码。
- 写入事件前先 `GET`。若已存在，只有原始字节完全相同才算成功。若返回 404，用 `PUT` 加 `If-None-Match: *` 创建，随后 `GET` 回读并逐字节比较。409 和 412 也要回读验证，禁止回退到无条件覆盖。重试同一事件时保留相同 ID 和原始字节，重新排列 JSON 键可能被判为冲突。事件不依赖 ETag。
- Android 对正文和头像使用同目录临时文件加 `MOVE`，部分服务不支持时回退为直接 `PUT`。对象名是完整文件字节的 SHA-256 小写十六进制。接收方校验哈希后再安装，不能用标题或解压后文本代替哈希。
- 缓存按账号和服务地址隔离。Android 对事件缓存保存本地摘要，写入临时文件后原子改名。已验证的缓存不重复下载。已缓存的事件从列表消失、列表指向 404、缓存摘要异常或 JSON 失效时中止本轮。全新设备没有历史列表，无法单靠目录发现服务器漏列的旧事件。

### Android 当前读取边界

| 对象 | 限制 |
| --- | --- |
| 事件文件 | 每个 8 MiB |
| 事件目录 XML | 16 MiB |
| 一轮全部事件，含缓存 | 共 32 MiB，合计最多 750,000 个 JSON 值，嵌套深度最多 64 |
| 旧清单 | 每份 16 MiB |
| 远端头像 | 宽、高各在 1 至 2048 像素内 |

事件总量是**全历史**，会随使用增长。当前没有跨端确认的压缩、分页或安全回收协议。超过读取上限会阻止完整重放。不要自行截断目录、删除旧事件或清理看似未引用的对象。Android 写入前会按上次读取和本次追加估算剩余容量，拒绝超限的新增事件。同一时间其他客户端的并发写入仍可能使总量超限。

## 事件封装和排序

下面是一台新设备登记并开启进度同步的完整事件。文件名为 `aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa.json`。

```json
{
  "schema": 2,
  "id": "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
  "device": "11111111-1111-4111-8111-111111111111",
  "seq": 1,
  "time": 1700000000000,
  "kind": "device",
  "target": "11111111-1111-4111-8111-111111111111",
  "data": {
    "name": "测试设备 A",
    "options": {"progress": true}
  }
}
```

| 字段 | 含义 |
| --- | --- |
| `schema` | 整数 2。未知版本或未知事件类型须停止重放，提示升级 |
| `id` | 全局唯一事件编号。新写入使用小写 UUID |
| `device` | 发起设备的持久 ID，每次安装按账号空间独立生成和保存。换机恢复后需重新连接并登记新设备，不接管旧设备待传输任务 |
| `target` | 此次修改的设备或书籍 ID。个人设置和时长使用发起设备 ID |
| `seq` | 正整数，范围 1 至 9007199254740990。新事件取已见最大值加一 |
| `time` | 正的 Unix 毫秒时间，用于显示、最近活动和回收站期限 |
| `kind`、`data` | 已知事件类型和对应对象 |
| `parents` | 可选的进度父事件 ID 数组。只在写入 `data.progress` 且已有进度分支时添加 |
| `annotationBase` | 书签和笔记变更前的逐项摘要，见下文的并发规则 |

将所有事件按 `(seq, id)` 升序排列，先按数字，再按区分大小写的字符串比较。同一 ID 只应用一次。两台设备可以同时生成相同 `seq`，不能依赖本地时钟、文件修改时间、文件名枚举顺序或到达顺序决定胜负。客户端每次发现旧序号的新事件都需要按全局顺序重放。

设备和目标 ID 的账本检查为 `[a-zA-Z0-9_:-][a-zA-Z0-9_.:-]{0,159}`。Android 本地书籍和注释标识还受 128 字符限制。新写入建议统一使用小写 UUID。沿用旧书的 `syncId`，保持原大小写。同名、同作者、相同哈希的不同 ID 可以共存。Android 数据库自增 `localId` 仅在本机使用。

### 事件类型

| `kind` | `target` | `data` 语义 |
| --- | --- | --- |
| `device` | 设备 | 可含 `name`、`paused`、`removed` 和 `options`，按出现的键更新。空对象也可记录最近活动 |
| `select` | 设备 | `{"ids":["book-1","book-2"],"on":true}` 将指定书加入该设备书单。false 取消选择。不替换其他选择 |
| `options` | 设备 | `{"id":"book-1","options":{"progress":true,"notes":false}}` 替换该设备对单书的整组覆盖。空对象恢复继承 |
| `book` | 书籍 | 首次建立完整内容记录，后续仅携带有变化的组 |
| `import` | 书籍 | 从 v1 导入所选书，应用方式与 `book` 相同 |
| `revert` | 书籍 | 从指定历史事件重建整本书的状态，再追加恢复事件 |
| `trash` | 书籍 | `{"all":false}` 只移入云端回收站。true 同时请求移除符合安全条件的同步副本 |
| `restore` | 书籍 | `{"trashId":"cccccccc-cccc-4ccc-8ccc-cccccccccccc"}` 只取消当前匹配的删除事件 |
| `settings` | 发起设备 | 可含 `profile`、`font`、`theme`、`layout` 中一个或多个完整组快照 |
| `statistics` | 发起设备 | `events` 为不可变阅读时长记录数组，按记录自身的 `syncId` 去重 |

所有设备重放同一组事件。未出现的字段保持原值。空数组不会隐式删除已有书籍或注释。未选中的书和只保存在本地的书不会因为另一端缺少它们而被删除。

## 书籍和正文对象

以下示例展示一本只有一章的 TXT。书籍事件的 `target`、`data.id` 和 `content.syncId` 表示同一本书。追加进度时无需重复上传正文。

```json
{
  "schema": 2,
  "id": "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
  "device": "11111111-1111-4111-8111-111111111111",
  "seq": 2,
  "time": 1700000001000,
  "kind": "book",
  "target": "22222222-2222-4222-8222-222222222222",
  "data": {
    "id": "22222222-2222-4222-8222-222222222222",
    "title": "测试书",
    "author": "示例作者",
    "fileType": "txt",
    "comic": false,
    "archive": false,
    "size": 448,
    "content": {
      "syncId": "22222222-2222-4222-8222-222222222222",
      "title": "测试书",
      "author": "示例作者",
      "description": "",
      "fileType": "txt",
      "totalChapters": 1,
      "chapterSplitMode": 0,
      "createdAt": 1700000000000,
      "contentHash": "c07d7cb15edad8732d0b0dc855105b148d58ea645b6742c2247864e145b53264"
    },
    "category": "未分类",
    "finished": 0,
    "progress": {
      "currentChapterIndex": 0,
      "currentPageIndex": 0,
      "currentPageStartOffset": 0,
      "scrollY": 0,
      "chapterTitle": "第一章"
    },
    "bookmarks": [],
    "notes": []
  }
}
```

首次记录至少提供 `title` 和 `content`。摘要字段包含 `title`、`author`、`fileType`、`comic`、`archive` 和可选字节数 `size`。正文变化时同时更新摘要。可独立合并的七个组是 `content`、`progress`、`category`、`pin`、`finished`、`bookmarks` 和 `notes`。`category` 为名称，`pin` 和 `finished` 为 Unix 毫秒时间，0 取消对应状态。v2 当前不单独同步文件夹排序或空文件夹。

### 小说与 EPUB 漫画

`txt`、`epub`、`online-txt`、`online-epub` 和 `epub-comic` 使用 `objects/<contentHash>.zip`。EPUB 漫画设置 `comic=true`、`archive=false`，保留原文件。普通 TXT 的原文件和封面可为空。Android 排除未完成下载和章节不全的作品。

ZIP 根目录有 UTF-8 `book.json`，章节顺序与从 0 开始的 `index` 一致，数量等于 `totalChapters`。原文件、封面和章节路径只能指向 `payload/` 内的独立非目录条目。拒绝越界、重复覆盖、缺失或空章节。校验哈希与内容后，先在独立目录准备文件，再切换数据库引用。失败时保留旧内容。

```json
{"format":1,"original":"","cover":"","chapters":[{"index":0,"title":"第一章","path":"payload/chapters/00000/chapter.txt"}]}
```

上例的 ZIP 可用以下独立 Python 片段在内存中复现。条目顺序、时间、压缩参数和元数据都会改变哈希。各端复用同一正文时应保留云端原始对象哈希，避免重新打包后误报版本冲突。

```python
import hashlib, io, zipfile

body = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
metadata = '{"format":1,"original":"","cover":"","chapters":[{"index":0,"title":"第一章","path":"payload/chapters/00000/chapter.txt"}]}'
buffer = io.BytesIO()
with zipfile.ZipFile(buffer, "w") as archive:
    for path, value in [("payload/chapters/00000/chapter.txt", body), ("book.json", metadata)]:
        item = zipfile.ZipInfo(path)
        item.create_system = 3
        archive.writestr(item, value.encode("utf-8"))
assert len(buffer.getvalue()) == 448
assert hashlib.sha256(buffer.getvalue()).hexdigest() == "c07d7cb15edad8732d0b0dc855105b148d58ea645b6742c2247864e145b53264"
```

### 在线漫画与本地图片漫画

两类均使用 `fileType="remote-manga"` 和 `comic=true`，按 `archive`、`publicComic` 和 `archivePages` 区分。

- **公开在线漫画**使用 `archive=false`、`contentHash=""`，`content.publicComic` 只传来源、作品 ID 和顺序目录。接收端从可信来源重新构造访问地址。图片、登录状态、Cookie、令牌、私有服务器和文件系统路径都不写入目录。
- **本地图片漫画**使用 `archive=true`、`totalChapters=1` 和 `content.archivePages`。`contentHash` 指向仅含 `p0` 至 `pN-1` 的 ZIP，条目无扩展名，每项为可解码图片，页数须在 1 至 5000 之间。文件内没有 `book.json`。Android 内部 `pages-v1:` 前缀不进入协议。
- 当前公开目录支持 `mangadex` 和 `pixiv`，并保留旧版 `xkcd` 收藏的同步兼容。MangaDex 作品和话 ID 使用 UUID 形状。Pixiv、xkcd 使用不以 0 开头的 1 至 15 位十进制字符串，每话 ID 等于作品 ID。目录需有 1 至 20000 个唯一话 ID，安装时至少一话可读。私有漫画服务、未支持来源及其凭据均应留在本机。

`content.publicComic` 的结构如下。

```json
{
  "source": "xkcd",
  "id": "123",
  "chapters": [
    {"id":"123","title":"示例话","volume":"","number":"123","language":"en","group":"","pages":1,"unavailable":false,"published":1700000000000}
  ]
}
```

## 阅读进度和文字锚点

下例基于上面的书籍事件，`parents` 引用上一个包含进度的事件。锚点是可选增强信息，省略时仍可按原有章节和偏移定位。

```json
{
  "schema": 2,
  "id": "dddddddd-dddd-4ddd-8ddd-dddddddddddd",
  "device": "11111111-1111-4111-8111-111111111111",
  "seq": 3,
  "time": 1700000002000,
  "kind": "book",
  "target": "22222222-2222-4222-8222-222222222222",
  "parents": ["bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"],
  "data": {
    "progress": {
      "currentChapterIndex": 0,
      "chapterTitle": "第一章",
      "currentPageIndex": 0,
      "currentPageStartOffset": 29,
      "scrollY": 0,
      "textAnchor": {
        "v": 1,
        "unit": "utf16",
        "offset": 24,
        "length": 62,
        "bodyHash": "d2c7887f76f1a6d0736a067d29ab730548f9d5c7663d3232b22c5a339468a064",
        "before": 24,
        "width": 48,
        "contextHash": "25a8ba015c12dbb921f1e48a9175ee586d4d44bc1d0a40d03c4edce11d742aee"
      }
    }
  }
}
```

`currentChapterIndex` 和 `currentPageIndex` 从 0 开始。`scrollY` 为非负像素值。小说优先核对章节索引和 `chapterTitle`，不匹配时仅接受全书中唯一同名章节。缺失或重名时保留本机位置并报错。

漫画优先用 `progress.remoteChapterId` 定位，目录顺序改变时重新查索引。找不到该话时停止应用。已知页数时页码上限为页数减一。本地图片漫画只有一话，省略远端话 ID。`progress.readAt` 为漫画最后阅读时间，省略表示保留既有历史。显式 0 且回到第 0 话第 0 页时清除对应阅读历史。

### 跨端定位算法

1. 使用 Java `String.trim()` 的规则，去除首尾不大于 U+0020 的字符。对标题和 UTF-8 章节文字分别处理。如果正文以非空标题开头，去掉这一次标题，再做同样的首尾处理。保留其余换行和字符，不做 Unicode 归一化。
2. 全部长度和偏移使用 UTF-16 **码元**。标题非空时显示前缀为 `title + "\n\n"`，否则为空。`currentPageStartOffset` 相对显示文本，`textAnchor.offset` 相对正文，两者之差为前缀长度。示例中 3 个汉字加两次换行占 5 个码元。
3. 哈希作用域为 `"zeroria-text-v1\n" + bookId + "\n" + 十进制章节索引 + "\n" + 处理后的标题 + "\n"`。直接拼接正文或上下文窗口，用 UTF-8 字节计算 SHA-256，分别得到 `bodyHash` 和 `contextHash`。窗口原文不写入锚点。书签、笔记和正文对象本身仍可包含文本。
4. Android 仅对非漫画、显示偏移大于 0、章节文件不超过 1 MiB、正文至少 32 个码元且偏移有效时生成锚点。窗口左界 `max(0, min(offset - 24, length - 48))`，右界 `min(length, left + 48)`，右界不含在窗口内。边界落入代理对中间时向外扩展。只有窗口在整章中唯一才写 `before = offset - left`、`width = right - left` 和 `contextHash`。
5. 接收端核对版本、单位、边界和前缀关系。正文长度与哈希一致时采用原文字偏移并清零 `scrollY`。否则仅在长度差不超过 `r = min(256, max(16, floor(length / 8)))` 时尝试局部匹配。检查原窗口左界前后 `r` 个码元内、宽度为 32 至 50 的有效候选，验证哈希且要求候选原文在整章唯一。成功时把显示偏移改为 `前缀长度 + 新左界 + before` 并清零 `scrollY`。失败时保留常规进度字段，不能任选一个重复段落。

## 合并与冲突

**事件重放与本机三方合并是两个步骤。** 先从日志重建云端状态，再比较上次成功同步的本机值和云端值。两边分别记基准，因为不同客户端会规范化字号、目录或阅读位置。分组基准存于本机。笔记和书签还会单独发送变更前的逐项摘要。

| 情况 | Android 处理 |
| --- | --- |
| 仅一端改变某组 | 把变化传播到另一端。两端改不同组时可同时合并 |
| 初次加入，已有同 ID 本地副本 | 分类、置顶、读完状态优先取云端已有值。正文、位置和注释另行比较 |
| 同时改正文 | 普通对象比较 `contentHash`，两端都是在线漫画时比较 `source` 和作品 `id`。判定为不同版本时阻止整书自动覆盖 |
| 同时改进度 | 位置不同则保留本机位置并提示选择，其他独立组仍可合并 |
| 其他普通组同时改变 | 已有云端值优先。只有变化的组进入新事件 |

### 离线并发

每本书保留一组尚未被后续事件引用的进度事件。重放包含 `progress` 的事件时，从该书集合中移除 `parents` 列出的事件，再加入当前事件。写入进度时列出本端已见的所有进度分支。更改分类等其他字段不会收敛进度分支。

如果尚有多个分支且位置不同，显示冲突。Android 判定位置相同要求章节索引一致。若双方均有 `remoteChapterId`，它也必须一致。任一文字偏移非零时比较偏移，否则同时比较页码和滚动像素。`readAt` 和锚点哈希不单独触发位置冲突。用户选择本机或云端后，将选中进度写成新的 `book` 事件并引用已见分支。新出现且未被引用的分支仍须处理。

### 书签与笔记

下例为 `book.data` 的部分字段。`bookSyncId` 必须指向当前书，`syncId` 属于单条记录，不能复用为另一书的标识。

```json
{
  "bookmarks": [
    {"syncId":"mark-1","bookSyncId":"22222222-2222-4222-8222-222222222222","chapterIndex":0,"pageIndex":0,"pageStartOffset":29,"chapterTitle":"第一章","summary":"示例书签","createdAt":1700000001000,"updatedAt":1700000002000}
  ],
  "notes": [
    {"syncId":"note-1","bookSyncId":"22222222-2222-4222-8222-222222222222","chapterIndex":0,"pageIndex":0,"pageStartOffset":29,"chapterTitle":"第一章","selectedText":"示例摘录","noteText":"示例笔记","color":0,"createdAt":1700000001000,"updatedAt":1700000002000}
  ],
  "deletedBookmarks": ["mark-old"],
  "deletedNotes": ["note-old"]
}
```

- 事件顶层的 `annotationBase.notes` 与 `annotationBase.bookmarks` 以本次变动涉及的每个 `syncId` 为键。值为写入前已见的对应记录的摘要，新增项使用空字符串。旧事件没有这一字段时按原有顺序规则重放。
- 对单条标注对象，键按 UTF-16 码元递增排序，键和值之间用冒号连接，每项末尾均写一个逗号（含末项），外层用花括号。数组保持顺序，每个元素后也写逗号。字符串与键按 Android `JSONObject.quote` 转义，保留非 ASCII 文字，其余标量使用十进制整数、`true`、`false` 或 `null`。取此字符串 UTF-8 字节的 SHA-256 小写十六进制。例子中待计算的字符串为 `{"noteText":"试读","syncId":"note-1","updatedAt":42,}`，结果为 `51c86b170539bbb993ccd8f2473dce4a166e25af690e047b4464d859e298e455`。
- 删除时若当前记录摘要与预期不符，保留已经修改的记录。两端同时修改同一条笔记且文字、选区、颜色、章节或偏移不同时，保留两个版本。后来回放的版本以 `note-copy-` 加该版本改编号前的摘要为新 ID，重复回放不再新增。并发编辑同一书签时保留先回放的修改。
- 重放时分别按 `syncId` 建表，先应用显式删除数组，再更新新增或修改的项。同一 ID 的后续写入会取消该 ID 的删除标记。空列表不等于删除全组。
- 本机少了一条记录时，只有具备本地显式删除记录、基准中存在该条且当前远端内容仍与基准一致，才上报删除。远端已修改该条时优先拉回。
- 远端已删但本机从上次基准后改过同一条时，本机编辑可重新发布。无基准的旧副本不能复活已删项。双方均有同 ID 且内容不同，初次按较新的 `updatedAt` 判断。有基准后，本地实质修改可发布，否则拉取远端。
- 当前 Android 常规导出字段如示例，未定义可跨端保证的评论回复树。客户端不能依据本机数据库行号关联跨端回复。

## 选择、删除与恢复

- 上传一次会创建云端副本并取消本机对相应书的持续选择。仅下载保留当前选择。手动首次上传或下载明确包含正文，即使该类正文的后续自动同步关闭。
- 取消选择保留两端副本。普通本地书架删除有本地删除记录时，只停止本机的持续选择。仅移除同步副本需要基准和可恢复的云端正文。其他设备的选择保持不变。
- `trash` 对已存在的书生效，清除所有设备对它的选择。删除期间针对该书的 `book`、`import`、`revert` 不应用。`all=true` 时接收端仅在有对应基准、无待处理冲突、已纳入基准的字段没有本机改动且校验正文可恢复后移除本机副本。不能安全移除时保留本机文件。
- 回收站按 `time` 计算 30 天。`restore` 引用当前删除事件 ID，避免旧恢复请求抵消较新的删除。恢复只回到云端，需要重新选择设备。超期后 Android 隐藏条目、拒绝恢复，历史记录和对象仍可能保留。
- 历史回滚先重放至所选事件，取得当时该书快照，为当时不存在的现有注释生成显式删除，再追加 `revert`。撤销回滚时再选择回滚前的历史事件。不会原地修改旧事件。Android 历史界面摘要只展示最近 200 项。

## 设备偏好与个人资料

`device.data.options` 按键更新。`options.data.options` 是对某设备某本书的整组覆盖，只对书籍数据组有效。判断正文开关时，本地图片漫画用 `archives`，其余漫画用 `comics`，小说用 `content`。

| 默认值 | 开关 |
| --- | --- |
| 开 | `content`、`comics`、`category`、`progress`、`bookmarks`、`notes`、`finished`、`auto`、`wifi` |
| 关 | `archives`、`pin`、`profile`、`font`、`theme`、`layout`、`statistics`、`newBooks` |

`profile`、`statistics`、`newBooks` 只接受发起设备与目标设备相同的设备级修改。仅凭共享目录中的设备 ID 无法验证写入者身份。`wifi` 主要限制正文文件传输，Android 允许 Wi-Fi 和以太网，纯在线漫画目录可例外。事件目录、元数据等操作仍可能使用移动网络。

Android 将用户明确请求的上传和下载保存在本机队列中，不自动排队删除操作。`auto` 开启时，前台请求会合并约 5 秒内的连续修改。待处理的传输还可由系统按网络条件延迟重试。重试前重新确认账号空间、设备状态和开关。客户端不应假定后台任务一定按时运行。

`settings.data` 中只写已选择且有本地变化的组。组内按字段比较本地、基准和云端，首次和同字段冲突优先已有云端值。事件重放时整组替换，所以发布端需保留同组其他有效字段。两个离线客户端并发发布同一组快照时，排序在后的快照覆盖前一份。

```json
{
  "profile": {"name":"示例读者","avatarHash":""},
  "font": {"fontMode":0,"textSizeSp":19},
  "theme": {"themeMode":0,"followSystemTheme":false},
  "layout": {"readMode":0,"pageTurnMode":0,"pageMarginDp":22,"lineSpacingMultiplier":1.55,"paragraphSpacingDp":0,"firstLineIndentEm":2}
}
```

头像哈希为空字符串表示无头像，有值时先下到临时文件，核对 SHA-256 和图片尺寸，再替换当前头像。Android 字体模式 0、1、2 分别对应系统、衬线和等宽。主题 0 至 5 依次对应浅色、深色、护眼、纸张、灰色、绿色。`readMode` 为 0 分页、1 滚动，`pageTurnMode` 为 0 滑动、1 仿真。其他平台若无法呈现某个选项，应保留云端原值，避免把替代显示值当成用户修改回传。

`statistics` 需在本机单独启用，范围为全部阅读时长，不按书籍筛选。`statistics.data` 的示例如下。

```json
{"events":[{"syncId":"session-1","date":"2025-01-02","readingMillis":90000,"createdAt":1735776000000}]}
```

每条时长记录由独立 `syncId` 标识，重放保留第一次出现的记录。`date` 是设备记录的本地日历日，格式 `yyyy-MM-dd`，不要重算为 UTC 日期。`readingMillis` 为正的毫秒时长。Android 按 ID 去重后汇总每日时长，每批最多上传 500 条。迁移旧每日总量只补超过已有逐笔合计的差额。早期同日汇总记录可能共用 `legacy-日期` 标识，新写入的独立会话应使用唯一 ID。

## v1 迁移和兼容边界

Android 新账号先选择同步模式。v1 的共享清单和 v2 的事件目录可以并存，互相不会持续镜像。v1 客户端不会自动得知 v2 的新进度。手动整库 JSON 备份与 WebDAV 清单也不能互换。

1. 预览依次读取 `manifest.json` 和 `comics.json`，要求 `schema=1`。先合并两份清单的 `tombstones`，按类型和 ID 取最大的 `deletedAt`。再检查 `books` 和 `localArchives`，跳过已导入 ID、章节数无效或缺少有效目录或对象哈希的书籍。书籍和注释的删除时间大于或等于修改时间时排除该记录。同 ID 的候选书以 `updatedAt` 较大者为准，时间相同时保留后读到的候选。
2. 将选中书籍的正文、进度、分类、置顶、读完时间、关联书签及笔记转成 `import`。旧 `pinnedAt`、`finishedAt` 对应 `pin`、`finished`。公开漫画目录中的 `readAt` 移入进度。复用现有对象，不写回旧清单。
3. 导入旧书不会默认启用整库同步。个人资料、阅读偏好、统计和旧设备分配不随选书迁移。旧清单中的对象仍可能被 v2 历史引用，迁移后也应保留。

## 实现与测试入口

Android 实现位于 [sync 目录](../app/src/main/java/com/wjnocal/novelreader/sync)。传输见 `WebDavClient` 和 `CloudDav`，事件重放见 `CloudLedger`，会话及三方合并见 `CloudSession`、`CloudMerge`。正文与进度对应 `CloudBooks`、`BookArchive`、`PublicComicSync`、`LocalArchiveSync`，偏好与统计对应 `CloudExtras`。

[独立集成测试](../app/src/androidTest/java/com/wjnocal/novelreader/sync) 使用内存 WebDAV、独立偏好目录和内存数据库。运行 Android 仪器测试时使用专用模拟器或测试设备，避免在有用户数据的安装上运行整个测试套件。

| 测试类 | 跨端验收重点 |
| --- | --- |
| `CloudDavTest` | DAV 路径、编码、禁用 DTD、重复写入、丢失写入、条件冲突、损坏和取消 |
| `CloudSessionTest` | 云端 100 本只下载 3 本、另外 97 本不变、设备分配、停止同步、删除恢复、进度冲突、历史回滚和选择迁移 |
| `CloudBooksTest` | 正文与进度分离、损坏包回滚、UTF-16 偏移与重复上下文、注释归属、漫画目录和归档 |
| `CloudExtrasTest` | 隐私开关、同组字段合并、头像校验及重复统计去重 |

跨端实现可先重放本文三个完整事件，检查第 0 章的显示偏移为 29、正文偏移为 24。随后交换设备角色，在断网期间修改不同组及同一阅读位置，测试重新连接、主动选择、回滚与撤销。最后比较旧版两个清单、上一份清单和既有正文对象的原始字节，确认选择同步没有改动无关数据。

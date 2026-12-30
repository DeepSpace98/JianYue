# 简阅 · JianYue

简阅是一款面向 Android 9 及以上设备的中文 RSS / Atom 阅读器。单列新闻流按发布时间和已读状态整理报道，正文支持图文、视频和离线英译中。客户端采用 Kotlin 和 Jetpack Compose 开发。

## 安装与更新

在 [GitHub Releases](https://github.com/DeepSpace98/JianYue/releases/latest) 下载最新版的 `JianYue-版本号.apk`。已安装 2.0 至 2.1.1 独立版的用户，首次请手动覆盖安装。

从 2.2.0 起，独立版启动或回到前台时会在后台检查最新正式版。检查成功后 12 小时内跳过自动检查，失败后 15 分钟再试。点「头像 → 设置 → 检查更新」可随时手动检查，也可在同一页面关闭自动检查。

应用仅在点「下载更新」后获取 APK，校验文件大小、SHA-256、包名、版本和签名。首次点「安装更新」时，按系统提示允许简阅安装应用，返回后确认更新。检查版本会请求 GitHub 的公开发布信息，遇到限流时读取同一 Release 的 `update.json`。

## 从订阅到阅读

- **选择来源**　首次打开会载入 9 个默认订阅。点左上角头像进入「订阅」，可浏览精选、搜索公开来源、手动添加地址或导入和导出 OPML。长按新闻可以移除对应来源，保存过的文章仍可从书架打开。
- **浏览新闻**　首页和各分类按手机本地日期显示当天的新闻。当天暂无报道时，显示最近有报道的一天，并在顶部标明日期。收到当天首篇报道后自动切换。
- **刷新和翻页**　启动时先展示本地缓存。下拉优先加载新报道，暂无更新时轮换当前日期的未读内容。上滑接近列表底部时自动加载更多。向下滑动可唤出顶部栏，双击返回列表开头，点日期浏览往期。
- **阅读正文**　支持 HTML、Markdown、图片缩放、表格、代码块和可直接访问的 MP4 / HLS 视频。仅提供摘要或依赖网站播放器的报道，可通过「查看原文」继续阅读。
- **整理书架**　长按新闻可收藏、加入稍后读或标记已读。设置中可调整主题与排版、配置关键词提醒，或启用 WebDAV 同步。
- **全面屏手势**　新闻流和往期封面延伸到透明手势栏下方，底部操作控件会避开系统导航区域，适配 HyperOS 全面屏手势和三键导航。

默认订阅包括新华网、中新网要闻、澎湃新闻、南方周末、联合国新闻、中新财经、香港政府新闻网、科学网和中新社「东西问」。部分订阅通过 AnyFeeder 提供。应用会访问所选订阅地址及报道、图片和视频所在的网站。

## 翻译与 AI

点正文底部的「翻译」可在设备上将英文标题和已加载的正文译为简体中文。英译中模型随应用提供，首次使用即可离线运行。设备上的 Android System WebView 需支持 JavaScript 沙盒、WebAssembly 和数据传输。译文缓存在设备上，可随时切回原文。

AI 服务为可选功能。在「设置 → AI 模型」填写兼容接口的 HTTPS 地址、密钥和模型名称。应用使用 `GET /v1/models` 获取模型列表，通过 `POST /v1/chat/completions` 请求生成内容。

| 操作 | 发送给所配置服务的内容 |
| --- | --- |
| AI 简报 | 当前列表中最多 12 篇报道的标题、来源和简介 |
| AI 摘要 | 选中文章的标题和可用正文 |
| 更多操作 → AI 翻译 | 分批发送待翻译的文字，请求关闭思考模式 |

模型密钥和同步密码通过 Android Keystore 加密保存在设备上。启用 WebDAV 后，应用将订阅、阅读历史、已读标记、收藏和稍后读等数据与指定的远端 JSON 文件同步。

## 从源码构建

使用 JDK 17 或 21，安装 Android SDK Platform 35，在 Android Studio 中打开项目根目录，或为命令行设置 `ANDROID_HOME`。项目包含 Gradle 8.7 Wrapper。

### 调试版

在 macOS 或 Linux 中运行

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

在 Windows PowerShell 中运行

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

调试版应用 ID 为 `com.example.newsapp.preview`，输出文件为 `app/build/outputs/apk/debug/app-debug.apk`。

### 独立发行版

```sh
./gradlew -PstandaloneRelease=true :app:assembleRelease :app:testReleaseUnitTest
```

Windows 下将 `./gradlew` 换成 `.\gradlew.bat`。该构建启用 R8 和资源压缩，应用 ID 为 `com.example.newsapp.v2`。生成的 `app/build/outputs/apk/release/app-release-unsigned.apk` 需要使用自己的签名密钥签名后安装。覆盖安装需使用相同的应用 ID 和签名证书。

发布独立版时递增 `versionCode` 和 `versionName`。正式版标签使用 `v主版本.次版本.修订号`，安装包使用 `JianYue-主版本.次版本.修订号.apk`。上传签名 APK 后，将 GitHub 发布信息的 `tag_name`、`draft`、`prerelease`、`body` 和 `assets` 写入同一发布版本的 `update.json`。正式版清单的两个布尔值均为 `false`，安装包条目包含 `name`、`state`、`size` 和 `digest`。

## 许可证

简阅的原创代码采用 [MIT 许可证](LICENSE)。

Firefox Translations 英译中模型、词表、Bergamot 引擎及其 JavaScript 绑定采用 MPL 2.0。来源、修改说明及许可全文见 [NOTICE.txt](app/src/main/assets/translation/NOTICE.txt) 和 [MPL-2.0.txt](app/src/main/assets/translation/MPL-2.0.txt)。

Gradle Wrapper 采用 Apache License 2.0，许可文本位于 `gradle/wrapper/gradle-wrapper.jar` 内的 `META-INF/LICENSE`。第三方依赖各自适用其原有许可。新闻、图片与视频的权利归相应权利人所有。

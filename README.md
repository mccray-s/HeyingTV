# 鹤映 · HeyingTV

**给客厅电视用的原生 Android TV Emby 客户端。**

试过市面上能找到的几个电视端 App，都不太顺手。Emby 官方 App 在我家电视上也播不了我想看的 4K 片源。正好闲着，就用 AI 写了个鹤映，图个自己在家看电影、追剧方便。**只为自用，不提供任何使用支持。**

用鹤映需要你自己的 Emby 服务器。鹤映不是 Emby 官方应用，也不提供片源或 API Key。

**下载 APK：[GitHub Releases · 最新正式版](https://github.com/mccray-s/HeyingTV/releases/latest)** · [更新日志](CHANGELOG.md)

在 Assets 中按系统支持的应用架构选择一个安装包。鹤映已安装时，可在「设置 → 关于与设备」查看支持的架构。

- `arm64-v8a` 适用于支持 64 位 ARM 应用的设备。
- `armeabi-v7a` 适用于只支持 32 位 ARM 应用的电视或盒子。

安装支持自更新的版本后，进入首页会每天自动检查一次 GitHub 正式版。有更新时，首页设置图标会出现提示。打开「设置 → 关于与设备」可手动检查、下载并确认安装。电视限制安装时，可扫码打开发布页，下载后通过 U 盘安装。

![鹤映首页：媒体库入口、继续观看与最近入库](docs/screenshots/home.jpg)

## 功能

- **首页与片库**：首页跟随 Emby 的栏目配置，支持精选轮播、继续观看、最近入库、收藏和分季选集。主要页面按遥控器方向键设计，返回时尽量回到原来的海报或剧集。
- **播放与诊断**：基于 Media3，优先直放。按片源选择媒体版本、音轨和字幕；需要排查时，可以分开查看 Emby 的供流方式、播放器实际使用的解码器、缓冲与丢帧。
- **字幕**：可调整字号、描边、颜色和位置，默认保留作者字幕样式。需要找字幕时，可用 Assrt 或 OpenSubtitles 搜索和下载。
- **弹幕与跳过片段**：可连接自己的 LogVar 弹幕服务。片头片尾可手动标记，也可以读取 Emby 章节，或查询 IntroDB 和 TheIntroDB。
- **手机扫码填写**：Emby 登录、字幕凭据和弹幕 API 支持扫码，长地址和 Key 不用拿遥控器逐字输入。字幕和弹幕配置回填后，仍由电视端确认保存。

## 界面截图

| 片库海报墙 · 剧集视图 | 剧集详情 |
| :---: | :---: |
| [![片库海报墙：选中剧集视图](docs/screenshots/library.jpg)](docs/screenshots/library.jpg) | [![剧集详情](docs/screenshots/series.jpg)](docs/screenshots/series.jpg) |

| 搜索「变形金刚」 | 分季选集 |
| :---: | :---: |
| [![变形金刚搜索结果](docs/screenshots/search.jpg)](docs/screenshots/search.jpg) | [![分季选集与集数区间](docs/screenshots/episodes.jpg)](docs/screenshots/episodes.jpg) |

| 字幕样式预览 | 显示主题 |
| :---: | :---: |
| [![字幕样式与实时预览](docs/screenshots/subtitles.jpg)](docs/screenshots/subtitles.jpg) | [![显示主题预设](docs/screenshots/themes.jpg)](docs/screenshots/themes.jpg) |

截图中的海报和剧照仅用于展示 App 界面，不属于本项目的 MIT 授权范围。

## 开始使用

1. 打开鹤映，输入自己的 Emby 服务器地址和账号，或选择手机扫码登录。
2. 若要搜索在线字幕，在「设置 → 字幕 → 在线字幕来源」启用对应来源，并填入自己的 Assrt Token 或 OpenSubtitles API Key。
3. 若要看弹幕，在「设置 → 弹幕 → 添加线路」填写完整 LogVar API 地址。地址里的反代前缀和令牌路径要保留。

字幕和弹幕服务都是可选的，不配置也能使用 Emby 播放。手机扫码使用局域网 HTTP 明文传输，只建议在可信的家庭网络使用。

## 技术栈

| 用途 | 技术 |
| --- | --- |
| 应用与界面 | Kotlin 2.2.21、Jetpack Compose、AndroidX TV Material |
| 播放 | AndroidX Media3 1.8.0（ExoPlayer） |
| 网络与状态 | OkHttp、Kotlin Coroutines、AndroidX ViewModel |
| 海报与剧照 | Coil |
| 局域网扫码 | ZXing 生成二维码，NanoHTTPD 提供手机填写页面 |
| 测试 | JUnit 4、MockWebServer |

## 自行构建

需要 JDK 17 或 21 和 Android SDK 36。Java 和 Kotlin 的编译目标均为 JVM 17。在项目根目录设置 `ANDROID_HOME`，或在本地 `local.properties` 中设置 `sdk.dir`，然后运行：

```bash
./gradlew :app:assembleDebug
```

APK 输出到 `app/build/outputs/apk/debug/app-debug.apk`。默认 ABI 是 `armeabi-v7a`，构建 64 位 ARM 版本时追加 `-PheyingAbi=arm64-v8a`。

如果自用 Debug 构建注入了字幕 Key，**不要分享该 APK**。Release 构建不内置字幕 Key；用户可在设置中填写自己的凭据。

自更新读取本仓库的最新正式 Release。后续发布请同步提高 `versionCode` 和 `versionName`，例如版本 `1.1.0` 对应标签 `v1.1.0`，附件命名为 `HeyingTV-1.1.0-armeabi-v7a.apk` 和 `HeyingTV-1.1.0-arm64-v8a.apk`。App 会按设备支持的架构选择安装包，核对 GitHub 提供的 SHA-256、包名、版本和签名。调试版只检查更新，无法直接换成正式签名包。

## 关于开发、维护与 Fork

**本项目的应用代码全部由 AI 生成。**

**这是给我自己用的项目。** 日常主要用在雷鸟鹤 6 Pro 上，也做了部分平板适配，但不保证平板上的功能都完整、操作都顺手。硬解、HDR 和音频输出表现以实机和实际片源为准，不代表其他电视或盒子兼容。

欢迎自用、随意 Fork，也欢迎改成你自己喜欢的样子，不用先问我。这个仓库按我的需要维护，我可能随时改动、移除功能或停止更新。不承诺维护周期、使用支持、问题修复或其他设备适配。

项目按现状提供，不保证代码的正确性、安全性或适用性。在适用法律允许的范围内，我不对因使用或无法使用本项目产生的损失承担任何责任。

## 许可证

鹤映采用 [MIT 许可证](LICENSE)。复制或分发软件的全部或实质性部分时，请保留版权和许可声明。

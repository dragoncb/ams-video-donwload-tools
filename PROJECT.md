# 视频下载（爱弥斯媒体助手）项目说明

一款轻量级纯原生 Android 媒体下载应用（版本 `1.0.0`，APK 约 693 KB）。采用**纯 Android SDK + Java 11** 编写，**零第三方依赖**，无需 Gradle，直接使用 Android SDK 工具链编译打包。所有链接解析均在手机本地完成，无需中转服务器。
因为群里说有些视频没有下载功能，分享不方便，所以就弄了个小软件
本来只有73KB，但是因为我们觉得一开始的UI很low，就取了个共同爱好的爱弥斯~
没办法，我们俩年度歌单都是《远航星的告白》

---

## 1. 支持平台与能力

| 平台 | 图片下载 | 视频下载 | 解析机制 |
| :--- | :---: | :---: | :--- |
| **X (Twitter)** | 支持（多图） | 支持（最高码率 MP4） | 未登录走公开嵌入页；导入 `auth_token` / Cookie 登录后，通过隐藏 `WebView` 拦截 GraphQL (`TweetDetail` / `TweetResultByRestId`)，支持敏感内容、年龄限制及需登录帖子 |
| **微博** | 支持（最多 18 张高清原图） | 支持（最高清 MP4） | 优先请求 `m.weibo.cn` / `h5.video.weibo.com`；遇新浪访客系统跳转时，自动通过隐藏 `WebView` 完成访客通行并复用 Cookie |
| **小红书** | 支持（最多 18 张原图） | 支持（无水印优先） | 优先 HTTP 解析 `window.__INITIAL_STATE__` 与 `originVideoKey`；遇到前端验证时自动回退至隐藏 `WebView` 读取页面状态与 DOM |
| **抖音** | — | 支持（单文件视频） | 跟随短链跳转并解析公开分享页媒体字段 |
| **快手** | — | 支持（单文件视频） | 解析公开分享页视频直链 |
| **B 站** | — | 支持（单文件 MP4） | 调用公开 `view` / `playurl` 接口获取 HTML5 单文件视频 |
| **视频直链** | — | 支持 | 直接识别并校验 MP4、MOV、WebM 文件头后下载 |

---

## 2. 核心功能与界面特性

### 2.1 三套「爱弥斯」主题风格 & 自定义称呼
应用右上角点击 **「外观」** 可实时切换三套主题，并自定义爱弥斯对你的称呼（默认「漂泊者」，留空则不显示称呼），配置自动保存在本地：
1. **方案 1 · 星海全息（浅色科技）**：全息网格底纹、圆形头像在线光环、立绘欢迎终端卡，每条助手消息左侧带爱弥斯头像。
2. **方案 2 · 深空全息 HUD（暗黑赛博）**：深空蓝黑点阵底纹、顶部爱弥斯宽幅插画视窗、平台标签芯片、深色状态栏与霓虹青粉卡片。
3. **方案 3 · 悬浮看板娘（二次元陪伴）**：粉青渐变底色、悬浮顶栏，右下角常驻爱弥斯透明立绘与动态台词气泡（解析中自动切换状态提示，点击立绘可一键粘贴剪贴板链接，长按可打开外观设置）。

### 2.2 多图轮播与全屏缩放预览
- **对话内多图轮播**：同一条链接下载的多张图片自动合并为一张卡片，支持左右滑动切换、页码角标（`1 / N`）、左右切换箭头与底部圆点指示器，底部按钮针对当前展示图片进行「其他应用」打开或「分享当前」。
- **全屏图片预览器**：点击任意图片进入全屏深色画廊，支持：
  - 左右流畅滑动切换整组图片；
  - 双指捏合缩放（最高 5 倍）、双击放大/还原、放大后拖动查看细节；
  - 底部横向缩略图胶片条，点击任意缩略图快速跳转并自动居中；
  - 轻点屏幕中间隐藏/恢复顶部栏与底部缩略图条，进入纯净看图模式。

### 2.3 内置视频播放与文件管理
- 点击视频卡片封面可直接在应用内播放，支持点击暂停/播放、双击左侧后退 5 秒、双击右侧前进 5 秒、进度条拖动及全屏切换。
- 所有下载任务由系统 `DownloadManager` 托管，自动保存至手机公共目录 **`Download/视频下载/`**，支持随时在系统相册、文件管理器或第三方应用中打开与转发。
- 支持从其他 App 的安卓系统分享菜单直接分享链接到本应用。

---

## 3. 项目目录与模块结构

```text
F:\chengxu
├── build.ps1                                 # 一键编译、打包、对齐、签名脚本
├── README.md                                 # 简要使用说明
├── PROJECT.md                                # 本文档（完整项目说明）
├── build/
│   ├── local-signing.p12                     # 本地测试签名证书（保留以便覆盖安装）
│   └── video-downloader.apk                  # 构建产出的签名 APK
└── app/src/main/
    ├── AndroidManifest.xml                   # 应用清单（minSdk 29 / targetSdk 35）
    ├── res/
    │   ├── drawable/app_icon.xml             # 应用矢量图标
    │   └── drawable-nodpi/                   # 爱弥斯主题图片资源
    │       ├── aemeath_avatar.png            # 圆形头像裁切图
    │       ├── aemeath_banner.jpg            # 深空 HUD 顶部宽幅插画
    │       └── aemeath_stand.png             # 透明底全身立绘
    └── java/cn/linkvideo/downloader/
        ├── MainActivity.java                 # 主界面、三套主题渲染、多图轮播卡片、交互弹窗
        ├── UiTheme.java                      # 三套配色方案、HUD 网格绘制、主题与称呼持久化
        ├── ChatIcon.java                     # 纯代码绘制的矢量图标（发送/粘贴/播放/分享/勾选等）
        ├── PhotoViewerActivity.java          # 全屏多图画廊预览器（翻页、缩略图条、单击隐显 UI）
        ├── ZoomImageView.java                # 支持双指缩放、双击缩放、拖动与边界回弹的 ImageView
        ├── PlayerActivity.java               # 内置视频播放器（全屏、双击快进退、外部打开）
        ├── VideoPreviews.java                # 图片解码与视频首帧/时长异步缓存加载
        ├── Downloads.java                    # 会话历史持久化、解析调度、DownloadManager 任务管理
        ├── Links.java                        # 分享文案提取 URL 与平台识别
        ├── Http.java                         # 轻量 HTTP 客户端（重定向处理、编码识别、Range 探测）
        ├── MediaFile.java                    # 解析后的媒体文件数据结构（URL、Referer、MIME、后缀）
        ├── VideoResolver.java                # 抖音、快手、B 站及直链解析，以及媒体文件头校验 (probe)
        ├── WeiboResolver.java                # 微博多图与视频解析（含新浪访客 WebView 兜底）
        ├── XhsResolver.java                  # 小红书多图与视频解析（HTTP 状态解析 + WebView 兜底）
        ├── XEmbedResolver.java               # X 公开嵌入页（syndication）解析器
        ├── XWebResolver.java                 # X 登录态隐藏 WebView + JS Hook GraphQL 解析器
        ├── XPostMedia.java                   # X 嵌入页、GraphQL 响应的图片与最高码率 MP4 提取
        ├── XWebSession.java                  # X Cookie（auth_token / ct0）导入、检测、登出与 UA 处理
        └── XLoginActivity.java               # 应用内 X 网页登录页（支持多窗口弹窗）
```

---

## 4. 解析与下载流程

```text
用户输入 / 粘贴 / 系统分享文案
        │
        ▼
Links.fromShare() 提取有效链接并识别平台 (Links.Platform)
        │
        ├── X ────────▶ 已登录？──▶ 是 ──▶ XWebResolver (隐藏 WebView 拦截 GraphQL)
        │                  │
        │                  └── 否 ──▶ XEmbedResolver (公开嵌入页)
        ├── 微博 ─────▶ WeiboResolver (m.weibo.cn API / 视频组件 / 访客 WebView 兜底)
        ├── 小红书 ───▶ XhsResolver (HTML __INITIAL_STATE__ / WebView 兜底)
        └── 抖音 / 快手 / B站 / 直链 ──▶ VideoResolver (公开接口 + 文件头校验)
        │
        ▼
返回 List<MediaFile>（含直链、Referer、标题、MIME 与扩展名）
        │
        ▼
Downloads.enqueue() 交由系统 DownloadManager 后台下载到 Download/视频下载/
        │
        ▼
MainActivity 刷新对话卡片（视频卡 / 单图卡 / 多图轮播卡）
```

---

## 5. X 账号登录配置说明

普通公开帖无需登录即可尝试解析；如需下载 **敏感内容 / 年龄限制 / 需登录查看** 的 X 视频或图片：

1. 在电脑 Chrome / Edge 浏览器正常登录 `https://x.com`。
2. 按 `F12` 打开开发者工具 → **应用 (Application)** → **Cookie** → `https://x.com`。
3. 在过滤框输入 `auth_token`，复制其 **值 (Value)**。
4. 在手机应用右上角点 **「X 账号」**，粘贴该 `auth_token`（或整段 Cookie）并点击 **「保存登录」**。

---

## 6. 本地构建方式

### 环境要求
- Windows 系统（PowerShell）
- JDK 17 或更高版本
- Android SDK Platform 36（`platforms/android-36/android.jar`）
- Android SDK Build Tools 36.0.0（`aapt2.exe`、`d8.bat`、`zipalign.exe`、`apksigner.bat`）

### 构建命令
```powershell
.\build.ps1
```
若环境变量未自动检测到 SDK/JDK，可显式指定路径：
```powershell
.\build.ps1 -Sdk C:\Android\Sdk -Jdk C:\Java\jdk-17
```

构建脚本会依次执行 `aapt2 compile` → `aapt2 link`（生成 `R.java`）→ `javac` → `jar` → `d8` → `zipalign` → `apksigner`，最终输出已签名校验的安装包至 `build/video-downloader.apk`。保留 `build/local-signing.p12` 可确保后续重新构建的 APK 在手机上直接覆盖安装。

---

## 7. 已知限制

- 仅支持各平台可直接下载的单文件视频（MP4 / MOV / WebM）与图片（JPG / PNG / WebP / GIF）。
- 暂不支持直播流、加密媒体、音视频分离轨道以及仅提供 HLS（`.m3u8`）分段流的视频。
- X 平台访问依赖手机设备自身的网络环境。

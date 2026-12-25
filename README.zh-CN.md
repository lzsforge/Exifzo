# 元相册（MetaGallery）

[English](README.md) | **简体中文**

一款基于开源 **Fossify Gallery** 二次开发的轻量化、高性能、纯本地运行的专业 Android 相册应用。完整保留原版高速相册浏览、Glide 缩略图缓存、大图查看与视频播放体验，同时集成完全解耦的 `org.fossify.gallery.metadata.*` 专业元数据编辑套件，支持 EXIF / XMP / MP4 容器标签无损读写、智能时间修复、GPS 位置管理与批量处理。

---

## 核心设计原则

- **纯本地、零依赖、隐私优先**：无广告、无统计、无遥测、无需登录、不依赖 Google Play 服务（GMS）、默认无需 ROOT；在线 OpenStreetMap 地图瓦片与地名搜索默认为关闭状态，可按需开启。
- **无损优先写入引擎**：
  - **JPEG**：写入 EXIF/XMP 前后自动校验扫描数据（SOS–EOI）SHA-256 哈希，不重新解码像素，并自动保留 EOI 之后的动态照片（Motion Photo）及 Ultra HDR 尾随数据。
  - **MP4 / M4V / MOV / 3GP**：内置纯 Kotlin ISO BMFF / QuickTime 容器解析与重写引擎（`Mp4BoxEngine`），保证 `mdat` 媒体流逐字节不变（SHA-256 校验），并在 `moov` 位于 `mdat` 之前时自动修正 `stco`/`co64` 偏移量（超过 4GB 自动升级为 `co64`）。
  - **RAW / PNG / WebP / HEIF / MKV / WebM**：当格式不支持安全原位写入时，自动回退为伴随 `.xmp` 文件策略，绝不破坏原始文件。
- **诚实透明的文件时间处理**：明确区分文件修改时间（`mtime`）与创建时间（`Birth Time`）。由于 Android 主流文件系统（F2FS/EXT4/FUSE）不支持修改 `Birth Time`，应用仅同步 `mtime` 与 MediaStore 索引，绝不伪造写入结果。
- **独立共存**：采用独立包名（`com.aistudio.metagallery.kxmpzq`）、独立名称（`元相册 / MetaGallery`）及懒加载元数据数据库（`metagallery_metadata.db`），可与原版 Fossify Gallery 共存，且不影响相册冷启动速度。

---

## 主要功能

### 1. 单张照片与视频元数据编辑
- 可通过浏览界面（`ViewPagerActivity` / `PhotoVideoActivity`）右上角菜单或可自定义的底部工具栏 **“编辑信息”** 按钮进入（单击直达 6 标签页专业编辑器，长按弹出常用快捷菜单）。
- **快捷操作**：查看元数据、编辑元数据、智能修复、复制元数据、粘贴元数据、清除元数据、**分享干净副本**（生成脱敏临时副本，不改动原文件）。
- **6 标签页专业编辑器**：
  - **时间**：支持拍摄时间（`DateTimeOriginal`）、数字化时间（`DateTimeDigitized`）、修改时间（`DateTime`）、时区偏移（`OffsetTime*`）、亚秒（`SubSecTime*`）、GPS 日期时间、XMP 时间及视频时长联动时间。
  - **位置**：经纬度与海拔编辑、离线经纬网格选点（或可选 OSM 地图）、WGS-84 / GCJ-02 / BD-09 高精度坐标互转，支持剪贴板解析高德 / 百度 / 腾讯 / Google / OSM / `geo:` 链接及度分秒（DMS）。
  - **设备**：设备制造商（`Make`）、型号（`Model`）、镜头制造商/型号/规格、机身与镜头序列号、软件版本（`Software`）。
  - **拍摄参数**：光圈、快门、ISO、焦距、等效 35mm 焦距、曝光补偿、闪光灯、白平衡、测光/曝光模式、旋转方向等。
  - **描述与标签**：图片描述、作者、版权、用户备注、星级评分及 XMP 关键词标签。
  - **原始字段 / 冲突审计**：多来源时间与字段并列展示（EXIF / XMP / 文件名 / `mtime`），清晰定位冲突。

### 2. 多选批量处理
在相册多选上下文菜单（`MediaAdapter`）中直接调用，内置 **11 种批量模式**：
- 批量统一时间、固定时间偏移、顺序递增时间、视频时长联动修复、批量同步文件 `mtime`、按文件名智能修复、批量修改位置、批量应用设备模板、批量应用综合元数据模板、批量隐私脱敏。
- 支持 **执行前差异预览**、实时进度条、暂停/继续/中止，以及 **按批次号一键整批撤销**。

### 3. 独立元数据工具箱
提供独立工具入口（`MetadataToolsActivity`，可在设置中随时隐藏，不影响普通相册体验）：
- **元数据异常体检**：自动检测缺失拍摄时间、1970/1904 异常时间、未来时间、文件名与 `mtime` 冲突、缺少时区、视频时长失配及同秒批量重置簇。
- **Google Photos Takeout 本地修复**：支持 `.json`、`.supplemental-metadata.json`、`(1)` 重名、`-edited` 后缀、46 字符截断与 `title` 字段共 6 种匹配策略，并自动过滤 `(0.0, 0.0)` 无效坐标。
- **常用地点与 GPS 地点库**：收藏常用拍摄地，支持 JSON / CSV / GPX 导入与导出。
- **设备模板与综合模板**：内置常见相机与胶片扫描预设，支持自定义模板及“仅补全空字段”模式。
- **修改历史与备份恢复**：支持“仅元数据快照 / 完整文件备份 / 另存为副本”三种模式，可按单条或按批次无损回滚。

---

## 支持格式能力矩阵

| 格式 | 元数据读取 | 原位无损写入 | 伴随 `.xmp` | 说明 |
| :--- | :---: | :---: | :---: | :--- |
| **JPEG** | 支持 | 支持（EXIF + XMP） | 可选 | 校验扫描数据 SHA-256 并保留 Motion Photo / Ultra HDR 尾随数据 |
| **MP4 / M4V / MOV / 3GP** | 支持 | 支持（`mvhd`/`tkhd`/`mdhd`/`meta`/`udta`） | 可选 | `mdat` 零重编码校验 + `stco`/`co64` 偏移自动修正 |
| **PNG / WebP / HEIF / DNG** | 支持 | 视系统 `ExifInterface` 支持 | 自动回退 | 不支持原位修改的字段自动写入伴随 `.xmp` |
| **RAW (CR2/CR3/NEF/ARW…) / MKV / WebM** | 支持 | 原文件只读保护 | 支持 | 默认不修改原始文件，改动保存至 `.xmp` |

---

## 本地构建与测试

### 环境要求
- JDK 21（或 JDK 17+）
- Android SDK（与 `gradle/libs.versions.toml` 对应）

### 常用命令

```bash
# 运行全部核心引擎 JVM 单元测试（时间联动、坐标转换、无损 JPEG/MP4 重写、Takeout 匹配）
./gradlew :app:testFossDebugUnitTest --console=plain

# 编译 FOSS Debug APK
./gradlew :app:assembleFossDebug

# 编译 FOSS Release APK（配置 keystore.properties 或 SIGNING_* 环境变量时自动签名）
./gradlew :app:assembleFossRelease
```

构建产物目录：
- Debug：`app/build/outputs/apk/foss/debug/`
- Release：`app/build/outputs/apk/foss/release/`

---

## GitHub Actions 自动打包与发布说明

工作流 `.github/workflows/android-package.yml` **仅在推送代码或手动触发时运行**，不包含任何定时任务（`cron`）：

- **推送到 `main` / `master` 分支（或手动触发 `workflow_dispatch`）**：
  - 自动运行单元测试（`:app:testFossDebugUnitTest`）并打包 FOSS Debug APK，上传为工作流产物 `metagallery-foss-debug-apk`。
  - 若仓库已完整配置 4 个签名 Secrets，会同时编译、用 `apksigner` 校验并上传已签名的 `metagallery-foss-release-apk`。
  - 自动发布对应的 **GitHub Release**（标签为 `v<VERSION_NAME>-b<构建号>`），并附带已签名的 Release APK（未配置签名时附带 Debug APK）。
- **推送版本标签（例如 `v1.0.0`）**：
  - 自动创建或更新对应版本号的 GitHub Release（`v1.0.0`）并附带最新 APK。

### 配置正式签名 Secrets（可选）
如需在 GitHub Actions 中自动生成已签名 Release APK，请在仓库 **Settings → Secrets and variables → Actions** 中添加以下 4 个 Secret：

| Secret 名称 | 说明 |
| :--- | :--- |
| `SIGNING_KEYSTORE_BASE64` | 签名证书文件（`.jks` / `.keystore`）的 Base64 字符串（`base64 -w 0 release.jks`） |
| `SIGNING_KEY_ALIAS` | 证书中的密钥别名（Key Alias） |
| `SIGNING_KEY_PASSWORD` | 密钥密码（Key Password） |
| `SIGNING_STORE_PASSWORD` | 证书库密码（Store Password） |

---

## 开源许可与致谢

本项目遵循 **GNU General Public License v3.0（GPL-3.0）** 开源许可证，详情请参阅 [LICENSE](LICENSE)。

本项目基于开源项目 [Fossify Gallery](https://github.com/FossifyOrg/Gallery) 二次开发，完整保留原有开源许可证文件与版权声明。

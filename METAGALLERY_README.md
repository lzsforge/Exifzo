# MetaGallery（元相册）

基于开源 **Fossify Gallery** 二次开发的轻量化、纯本地运行的专业 Android 相册应用。完整保留原版高速相册浏览、Glide 缩略图缓存、大图与视频播放体验，同时集成解耦的 `org.fossify.gallery.metadata.*` 专业元数据编辑套件。

## 核心设计原则

- **纯本地、零依赖**：无广告、无遥测、无统计、无需登录、不依赖 GMS、默认无需 ROOT；在线 OpenStreetMap 瓦片与地名搜索为默认关闭的可选项。
- **无损优先**：
  - **JPEG**：写入 EXIF/XMP 前后校验扫描数据（SOS–EOI）SHA-256 哈希，自动保留 EOI 之后的动态照片（Motion Photo）或 Ultra HDR 尾随数据，不重新解码像素。
  - **MP4 / MOV / 3GP**：纯 Kotlin ISO BMFF/QuickTime 容器解析与重写引擎（`Mp4BoxEngine`），完整保留 `mdat` 媒体流逐字节不变（SHA-256 校验），并在 `moov` 位于 `mdat` 之前时自动修正 `stco`/`co64` 偏移量（超 4GB 自动升级 `co64`）。
  - **RAW / PNG / WebP / MKV 等格式**：原位写入受限时自动采用伴随 `.xmp` 文件策略，绝不破坏原始文件。
- **诚实透明的文件时间处理**：明确区分文件修改时间（`mtime`）与创建时间（`Birth Time`）。Android 文件系统（F2FS/EXT4/FUSE）不支持修改 `Birth Time`，应用仅同步 `mtime` 与 MediaStore 索引，绝不伪造写入结果。
- **独立共存**：独立包名 `com.aistudio.metagallery.kxmpzq`、独立名称 `MetaGallery / 元相册`、独立元数据数据库 `metagallery_metadata.db`（懒加载，不影响相册冷启动速度），可与原版共存。

## 主要功能入口

1. **单张照片 / 视频浏览（`ViewPagerActivity` / `PhotoVideoActivity`）**
   - 底部工具栏支持自定义“编辑信息”图标（单击直达 6 标签页专业编辑器，长按弹出常用快捷菜单）。
   - 更多菜单提供：查看元数据、编辑元数据、智能修复、复制元数据、粘贴元数据、清除元数据、分享干净副本（脱敏临时副本）。
2. **多选批量处理（`MediaAdapter` CAB 菜单）**
   - 内置 11 种批量模式：批量统一时间、时间偏移、递增时间、视频时长联动修复、同步文件时间、按文件名智能修复、批量修改位置、批量应用设备模板/综合模板、批量隐私脱敏。
   - 支持执行前预览、实时进度条、暂停/继续/中止，以及批次号整批撤销。
3. **独立元数据工具箱（`MetadataToolsActivity`，可在设置中隐藏）**
   - **元数据异常体检**：检测缺失拍摄时间、1970/1904 异常、未来时间、文件名/mtime 冲突、缺少时区、视频时长失配及同秒批量重置簇。
   - **Google Photos Takeout 本地修复**：支持 `.json`、`.supplemental-metadata.json`、`(1)` 重名、`-edited`、46 字符截断与 `title` 字段 6 种匹配策略，过滤 `(0.0, 0.0)` 无效坐标。
   - **常用地点与 GPS 管理**：离线经纬网格/可选 OSM 地图选点，WGS-84 / GCJ-02 / BD-09 高精度互转，剪贴板解析高德/百度/腾讯/Google/OSM/`geo:` 链接与 DMS，支持 JSON / CSV / GPX 导入导出。
   - **设备模板 & 综合元数据模板**：内置常见相机与胶片扫描模板，支持自定义与“仅补全空字段”模式。
   - **修改历史与备份恢复**：支持“仅元数据快照 / 完整文件备份 / 另存为副本”三种模式，可按单条或按批次无损撤销。

## 支持格式能力矩阵

| 格式 | 元数据读取 | 原位无损写入 | 伴随 `.xmp` | 说明 |
| :--- | :---: | :---: | :---: | :--- |
| JPEG | 支持 | 支持（EXIF + XMP） | 可选 | 校验扫描数据 SHA-256 并保留 Motion Photo 尾随数据 |
| MP4 / M4V / MOV / 3GP | 支持 | 支持（`mvhd`/`tkhd`/`mdhd`/`meta`/`udta`） | 可选 | `mdat` 零重编码校验 + `stco`/`co64` 自动修正 |
| PNG / WebP / HEIF / DNG | 支持 | 视系统 ExifInterface 支持 | 自动回退 | 不支持原位修改的字段自动写入伴随 `.xmp` |
| RAW (CR2/CR3/NEF/ARW 等) / MKV / WebM | 支持 | 只读原文件 | 支持 | 默认保护原始文件，使用 `.xmp` 保存 |

## 构建与单元测试

```bash
# 运行全部核心引擎 JVM 单元测试（时间联动、坐标转换、无损 JPEG/MP4 重写、Takeout 匹配）
./gradlew :app:testFossDebugUnitTest --console=plain

# 编译 FOSS Debug APK
./gradlew :app:assembleFossDebug
```

## 开源许可

本项目遵循原项目 **GPL-3.0** 开源许可证，并完整保留原有许可证文件与版权声明。

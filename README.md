# MetaGallery

**English** | [简体中文](README.zh-CN.md)

A lightweight, high-performance, 100% local Android photo and video gallery with a professional, lossless-first metadata editing suite. Built on top of the open-source **Fossify Gallery**, MetaGallery preserves its fast browsing, Glide thumbnail caching, image viewer, and video playback while adding a decoupled `org.fossify.gallery.metadata.*` toolkit for EXIF, XMP, QuickTime/MP4 container tags, GPS management, smart time repair, and batch processing.

---

## Key Principles

- **100% Local & Privacy-First**: No ads, no tracking, no analytics, no accounts, no Google Play Services (GMS) dependency, and no root required. Optional OpenStreetMap map tiles and geocoding are disabled by default.
- **Lossless-First Metadata Engine**:
  - **JPEG**: Verifies scan payload (SOS–EOI) SHA-256 checksums before and after writing EXIF/XMP without re-encoding pixels, and preserves trailing bytes after EOI (such as Motion Photos and Ultra HDR gain maps).
  - **MP4 / M4V / MOV / 3GP**: Pure-Kotlin ISO BMFF / QuickTime container engine (`Mp4BoxEngine`) that keeps the `mdat` media stream byte-for-byte identical (SHA-256 verified) while updating container metadata and automatically recalculating `stco`/`co64` chunk offsets (upgrading to `co64` beyond 4 GB when needed).
  - **RAW / PNG / WebP / HEIF / MKV / WebM**: Never corrupts unsupported containers—automatically falls back to sidecar `.xmp` files whenever safe in-place writing is unavailable.
- **Honest File Timestamps**: Clearly distinguishes filesystem modification time (`mtime`) from creation time (`Birth Time`). Because standard Android filesystems (F2FS/EXT4/FUSE) do not allow modifying `Birth Time`, MetaGallery only updates `mtime` and MediaStore indexes and never fabricates write status.
- **Side-by-Side Coexistence**: Uses an independent package name (`com.aistudio.metagallery.kxmpzq`), app name (`MetaGallery` / `元相册`), and lazy-loaded metadata database (`metagallery_metadata.db`) so it installs alongside Fossify Gallery without slowing down cold launch.

---

## Features

### 1. Single Photo & Video Metadata Editing
- Accessible from the viewer menu (`ViewPagerActivity` / `PhotoVideoActivity`) or an optional customizable **Edit Info** bottom toolbar button (tap to open the 6-tab editor; long-press for quick actions).
- **Quick Actions**: View Metadata, Edit Metadata, Smart Fix, Copy Metadata, Paste Metadata, Clear Metadata, and **Share Clean Copy** (exports a privacy-stripped temporary copy without altering the original).
- **6-Tab Professional Editor**:
  - **Time**: `DateTimeOriginal`, `DateTimeDigitized`, `DateTime`, timezone offsets (`OffsetTime*`), subseconds (`SubSecTime*`), GPS date/time, XMP timestamps, and video creation/modification/duration-linked timestamps.
  - **Location**: Latitude/longitude/altitude, offline coordinate picker (or optional OSM tiles), WGS-84 / GCJ-02 / BD-09 conversion, clipboard link parser (Google Maps, OpenStreetMap, Amap, Baidu, Tencent, `geo:` URIs, DMS).
  - **Device**: `Make`, `Model`, `LensMake`, `LensModel`, `LensSpecification`, body/lens serial numbers, and `Software`.
  - **Camera Parameters**: Aperture, shutter speed, ISO, focal length, 35mm equivalent, exposure bias, flash, white balance, metering/exposure program, orientation.
  - **Description & Tags**: `ImageDescription`, `Artist`, `Copyright`, `UserComment`, rating, title, and XMP keywords/subjects.
  - **Raw / Audit**: Inspect multi-source conflicts (EXIF vs. XMP vs. filename vs. `mtime`) side by side.

### 2. Multi-Select Batch Processing
Available directly from the album multi-select contextual action bar (`MediaAdapter`), supporting **11 batch modes**:
- Unified timestamp, fixed time offset, sequential increment time, video duration-linked time fix, sync file `mtime`, smart fix from filename, batch location, apply device template, apply full metadata template, and batch privacy strip.
- Includes **before-apply preview**, live progress bar, pause/resume/cancel controls, and **one-tap batch undo** by batch ID.

### 3. Standalone Metadata Toolbox
Optional dedicated screen (`MetadataToolsActivity`, can be hidden in Settings without affecting normal gallery use):
- **Metadata Anomaly Inspector**: Detects missing capture times, 1970/1904 epoch bugs, future timestamps, filename/`mtime` mismatches, missing timezones, video duration mismatches, and same-second bulk-reset clusters.
- **Google Photos Takeout Local Repair**: Matches sidecar JSONs with 6 fallback strategies (`.json`, `.supplemental-metadata.json`, `(1)` duplicates, `-edited` suffixes, 46-character truncation, and `title` field) while automatically filtering invalid `(0.0, 0.0)` coordinates.
- **Saved Places & GPS Library**: Manage favorite coordinates with JSON / CSV / GPX import and export.
- **Device & Full Templates**: Built-in camera and film-scan presets, custom templates, and a "fill empty fields only" mode.
- **History & Backup/Restore**: Supports Metadata Snapshot, Full File Backup, and Save-as-Copy modes with per-item or per-batch lossless rollback.

---

## Supported Formats Matrix

| Format | Read Metadata | Lossless In-Place Write | Sidecar `.xmp` | Notes |
| :--- | :---: | :---: | :---: | :--- |
| **JPEG** | Yes | Yes (EXIF + XMP) | Optional | Verifies scan payload SHA-256; preserves Motion Photo / Ultra HDR trailing data |
| **MP4 / M4V / MOV / 3GP** | Yes | Yes (`mvhd` / `tkhd` / `mdhd` / `meta` / `udta`) | Optional | Byte-identical `mdat` verification + automatic `stco`/`co64` offset fix |
| **PNG / WebP / HEIF / DNG** | Yes | Platform `ExifInterface` dependent | Auto fallback | Unsupported fields automatically fall back to sidecar `.xmp` |
| **RAW (CR2/CR3/NEF/ARW…) / MKV / WebM** | Yes | Read-only original | Yes | Original files remain untouched; edits stored in `.xmp` |

---

## Building Locally

### Prerequisites
- JDK 21 (or JDK 17+)
- Android SDK (matching `gradle/libs.versions.toml`)

### Commands

```bash
# Run core JVM unit tests (time engine, coordinate transforms, lossless JPEG/MP4 rewriting, Takeout matching)
./gradlew :app:testFossDebugUnitTest --console=plain

# Build FOSS Debug APK
./gradlew :app:assembleFossDebug

# Build FOSS Release APK (signed if keystore.properties or SIGNING_* env vars are configured)
./gradlew :app:assembleFossRelease
```

Built APKs are output to:
- Debug: `app/build/outputs/apk/foss/debug/`
- Release: `app/build/outputs/apk/foss/release/`

---

## Automated Packaging & Releases (GitHub Actions)

The workflow `.github/workflows/android-package.yml` runs **only when you push code or manually trigger it** (no scheduled cron jobs):

- **On every push to `main` / `master` (or manual `workflow_dispatch`)**:
  - Runs unit tests (`:app:testFossDebugUnitTest`) and builds the FOSS Debug APK, uploading it as the `metagallery-foss-debug-apk` workflow artifact.
  - If all 4 optional release signing secrets are configured, also builds, verifies (`apksigner`), and uploads `metagallery-foss-release-apk`.
  - Automatically publishes a **GitHub Release** (`v<VERSION_NAME>-b<RUN_NUMBER>`) with the signed Release APK attached (or Debug APK when signing secrets are not yet configured).
- **On pushing a version tag (e.g. `v1.0.0`)**:
  - Automatically creates or updates the tagged GitHub Release (`v1.0.0`) with the built APK attached.

### Optional Release Signing Secrets
To enable signed Release APKs in GitHub Actions, add these four secrets under **Settings → Secrets and variables → Actions**:

| Secret Name | Description |
| :--- | :--- |
| `SIGNING_KEYSTORE_BASE64` | Base64-encoded `.jks` / `.keystore` file (`base64 -w 0 release.jks`) |
| `SIGNING_KEY_ALIAS` | Key alias inside the keystore |
| `SIGNING_KEY_PASSWORD` | Password for the key alias |
| `SIGNING_STORE_PASSWORD` | Password for the keystore |

---

## License & Attribution

MetaGallery is licensed under the **GNU General Public License v3.0 (GPL-3.0)** — see the [LICENSE](LICENSE) file for details.

Based on the open-source [Fossify Gallery](https://github.com/FossifyOrg/Gallery) project, retaining all original license notices and attributions.

<p align="center">
  <img src="docs/icon.png" width="120" height="120" alt="CopycopyModa Icon" />
</p>

<h1 align="center">CopycopyModa</h1>

<p align="center">
  一款轻量、纯净无广告的 Android 原生漫画 & 轻小说阅读器（Kotlin + Jetpack Compose + Material 3）
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Platform-Android%208.0%2B-3DDC84?logo=android&logoColor=white" alt="Android 8.0+" />
  <img src="https://img.shields.io/badge/Kotlin-2.0-7F52FF?logo=kotlin&logoColor=white" alt="Kotlin 2.0" />
  <img src="https://img.shields.io/badge/UI-Jetpack%20Compose%20M3-4285F4?logo=jetpackcompose&logoColor=white" alt="Compose M3" />
  <img src="https://img.shields.io/badge/Version-v1.6.8-blue" alt="v1.6.8" />
  <img src="https://img.shields.io/badge/License-MIT-green" alt="MIT License" />
</p>

---

> **关于本仓库**
>
> CopycopyModa 是 [sui1559/Copycopy](https://github.com/sui1559/Copycopy) 的 Fork，在上游 v1.0.0 基础上做了大量功能扩展与体验修复。
> 本仓库沿用上游源码结构，但使用**独立包名** `com.stevenakac.copycopymoda` 与**独立签名**，可与原版共存安装，互不覆盖数据。
>
> 上游项目：<https://github.com/sui1559/Copycopy> · 本 Fork：<https://github.com/StevenAKAc/CopycopyModa>

---

## 核心特性

> 带「＋」的条目为本 Fork 相对上游新增或重做的部分，完整清单见下方[相对上游的改动](#相对上游的改动)。

- **阅读统计**＋：以 `reading_sessions` 单一时间源**按自然年统计**（跨年度不混算，可切年份）——总时长、累计作品/次数/活跃天数、漫画与小说分开占比、整年 GitHub 式热力图、读得最久的作品；支持导出 CSV（Excel 直接打开）。
- **平板横屏首页**＋：横幅收在左上角（高度≈两个书格，竖向封面完整显示），右侧「推荐」两行、列边界与下方板块对齐（大屏横屏统一栅格，不再重复列出「推荐」板块，板块数量不足时自动补拉），信息密度更高；竖屏与手机沿用原有单列大图。
- **纯净无广告**：彻底去除开屏广告、信息流广告与冗余弹窗，采用「首页 / 分类 / 排行 / 书架 / 我的」经典五栏结构与 Material 3 动态取色/深色模式。
- **漫画 + 轻小说双支持**：顶部一键切换漫画与轻小说；首页支持横屏人物轮播、板块折叠收起与「更多」无限分页浏览。
- **双通道高速网络架构**：
  - 漫画直连 6 节点高速镜像通道，详情/目录/高清 WebP 分页直出 JSON；轻小说与官方接口对接最新主站节点并支持自动故障切换与熔断冷却。
  - 内置**网络工具箱**：自定义 API/网页域名、大陆/海外 CDN 线路切换、HTTP/SOCKS5 代理、IPv4 优先 + 可选 DoH、一键节点测速与无广告 WebView 兜底。
- **漫画全能阅读器**：支持条漫竖滑（**下滑自动无缝衔接下一话**）、左到右翻页、日漫右到左翻页、双指与双击缩放、音量键翻页、站内选话目录与状态角标。＋ 条漫模式支持双指缩放并在放大后单指拖动查看局部；＋ 话末静默预取下一话正文与前几页图片，墨水屏话末翻页直接进下一话；＋ **可见页优先加载**（当前屏幕未加载页插队，后台仅单路补齐），前/本/后 3 话滚动缓存，回拨不重复下载，换同类型作品/冷启动自动清理
- **详情页流动缓存池**＋：进过的作品落盘保留详情与目录（约 1 MB，冷启动可复用），再进先出画面、后台静默核对更新；上限 4–40 部可调，按「最近打开 + 实际阅读时长」自动淘汰（不足 30 秒的「找书」不计权重）。「我的 → 详情缓存」可查看占用、调整上限、一键清除。
- **阅读期后台静默追更**＋：进入阅读器后自动检查书架更新（漫画与轻小说都覆盖），随机错峰、低并发、无任何弹窗提示，结果直接落到书架红点。
- **轻小说深度阅读器**：支持上下滚动 / 左右平移 / 覆盖翻页、插图内联渲染与全屏缩放预览、5 套护眼主题、字号/行距/边距调节、导入自定义 `.ttf` 字体与卷内小节目录；＋ 卷末静默预取下一卷、加载过渡页与关闭面板防误触；＋ 前/本/后 3 卷会话缓存，回拨不重新取数。
- **简繁自动转换**：纯 Kotlin 繁转简引擎，书名/简介/目录与轻小说正文一键实时转简体。＋ 字库按 OpenCC `TSCharacters` 全量重建（2853 组），并补充常用日文异体字与词组例外
- **本地书架、追更、离线与同步**：
  - 免登录即可本地收藏与记录进度，也支持可选登录拷贝账号一键导入官方收藏夹。
  - 支持书架下拉限流追更检查（红点提醒）、WorkManager 后台批量离线下载（断网可读），以及本地 JSON 备份与 WebDAV（坚果云 / Alist / Nextcloud）云端智能合并；备份文件 v4 以书籍唯一主键聚合，支持 **AES-256-GCM 加密导出**（本地与云端均可，导入自动识别）。
  - ＋ 离线内容可导出为 ZIP / EPUB / TXT（默认 EPUB，支持后台导出、完成提示与临时文件自动清理 + 手动清理入口实时显示占用大小）；书架支持文件夹分类、**手动排序**、改名跨设备同步与**批量移动/取消收藏**；下载管理支持本地搜索、类型筛选与多种排序
  - ＋ 下载/导出统一系统通知（总进度条、完成通知逐个保留、自动分组折叠）与前台服务保活；阅读/详情/首页/分类/排行及后台时下载自动限 2 路，其余页面全速；＋ 弱网 8 秒缓冲重试当前话，运行令牌防止网络恢复后并发超限
  - ＋ 已下载内容完全离线可访问：详情缓存缺失时自动回退离线章节，漫画离线目录与小说插图本地路径兜底，离线阅读不依赖网络

### 相对上游的改动

| 分类 | 内容 |
|---|---|
| **离线导出** | 已下载内容可导出 **ZIP / EPUB / TXT**（TXT 仅轻小说）；漫画按话打包，**合并话数可调 1–99**（默认 6），按卷下载的一卷一文件，文件名形如「作品名 第002话-第007话」 |
| | EPUB 采用**固定版式**（`rendition:layout=pre-paginated`，一图一页），阅读器的「总页数/当前页数」与实际图片数一致；自动写入**作品封面**（`cover-image` + EPUB2 `meta cover`） |
| | 轻小说导出为**单本合并 + 卷/章两级目录**；每卷的插图目录只保留一条、统一显示为「插图」不标号 |
| | 支持**默认导出文件夹**：开关记忆一个目录，开启后导出直接落盘不再弹选择器，可随时清除 |
| **章节批量选择** | 长按进入选择后**拖动经过即选中**，区间连续；**往回拖自动取消**；全选状态下从已选章节起拖转为**反向剔除** |
| | 手指停在列表上下边缘自动滚动，停留越久越快（约 2 秒半速、3 秒满速）；非省电且电量 > 20% 时全速（60fps / 8 倍上限），否则约 30fps / 4 倍以省电 |
| **书架文件夹** | 支持新建 / 重命名 / 删除 / **手动排序（左移右移）**，漫画与轻小说各自独立；删除文件夹时其中书籍在事务内自动回到书架根目录，旧版本遗留的孤儿归属启动时自愈；文件夹以稳定 uid 跨设备识别，改名后同步到已部分同步的设备可同步新名称且书籍并集保留 |
| **搜索** | 「首页 / 分类 / 排行」三处顶栏均提供**网络搜索**（同一入口同一页面）；「下载管理」提供**本地搜索**，仅检索已下载的作品与章节；「书架」保留独立的书架内搜索 |
| **下载管理** | 已下载内容**按作品自动折叠分组**，卡片展开可查看每一话的下载状态；支持失败任务一键重下、单话 / 整部删除与清空全部缓存 |
| **排序与筛选** | 下载管理：按漫画 / 轻小说筛选，按最近更新 / 名称 / 占用空间 / 章节数排序，支持**正序 ⇄ 逆序**；名称与书架书名按普通话拼音排序（非 Unicode 码点） |
| | 书架：最近阅读 / 最近添加 / 最近更新 / 书名，支持**正序 ⇄ 逆序**并随设置持久化 |
| **标签作品页** | 分类与排行中的标签可直接点开，查看该标签下的作品列表 |
| **备份与恢复** | v4 备份以书籍唯一主键聚合书架/历史/阅读会话（紧凑 JSON、不重复书目信息）；支持 **AES-256-GCM 加密导出**（本地与 WebDAV 通用，导入自动解密），旧版平铺备份兼容；包含**书架文件夹结构**与**阅读器偏好**（翻页模式、音量键、常亮、状态栏、段距、边距、衬线字体、书架排序）；恢复时先还原文件夹再写书，指向已删文件夹的书自动归位根目录 |
| | 备份文件名按变体区分（`purecopy_backup_moda.json`），与原版共用同一 WebDAV 目录也不会互相覆盖 |
| **数据兼容** | 数据库 schema 迁移到 **v6**（v5→v6 为下载任务加 `runToken`；v4→v5 文件夹 `uid/uidAliases/updatedAt`），覆盖安装后书架、文件夹、下载记录与阅读进度全部保留 |
| **墨水屏模式** | 去动画、纯白底黑灰字、当前项黑底白字；详情页标签与头部紧凑重排、批量下载底栏恒定不遮挡；「我的」隐藏无效配色与动态取色，一级页及全部子页支持按钮与音量键整页翻页（模块自适应分页不切割、末页小字压缩并入、返回保留页码）；下载管理展开作品保持当前排序、仅翻到续页时页顶重复作品抽屉并压缩章节行；WebDAV 常用操作前置、配置默认折叠 |
| **阅读体验** | 音量键翻页修复（主动取焦）；退出阅读器立即写入进度；漫画左右翻页支持**双页显示**（宽屏生效，默认关闭）；首页横幅高度限制为屏高 42%，平板横屏不再占满首屏 |
| | 设置内**大屏模式**开关：实时锁定当前方向（禁用自动旋转） |
| **繁简转换** | 开关切换后列表/搜索/标签/首页分区/详情缓存即时重载生效；补日文新字体（呪術廻戦 等）与「姊姊→姐姐（姊妹保留）」「覆/藉/沈/瞭/著」等词库；书架/历史/下载/统计展示与搜索均按当前开关重转旧文本，跨页面名称一致 |
| **搜索与追更** | 搜索可取消旧请求并缓存首屏结果；书架追更检查改为并发（最多 3 路） |
| **封面兜底** | 详情接口缺字段时，用列表封面缓存与网页多规则提取补齐，不再出现空白封面 |

---

## 技术栈与架构

- **语言与 UI**：Kotlin 2.0、Jetpack Compose、Material 3、Navigation Compose（类型安全路由）
- **架构模式**：Clean Architecture + MVI / UDF + `ContentSource` 多源抽象接口
- **核心组件**：Hilt、OkHttp 4（共享高并发连接池 + 磁盘缓存）、Coil 3、Room、DataStore、WorkManager、Kotlinx Serialization

```text
app/src/main/java/com/purecopy/reader/
├── core/       # 网络工具箱 / Room 数据库与迁移 / DataStore / 繁转简引擎 / WebDAV 备份 / 主题组件
├── domain/     # 领域模型 & ContentSource 多源抽象接口
├── source/     # CopyManga 双通道协议、轻小说解析、封面兜底（CoverMemo）
├── data/       # 书架、历史、追更与离线优先加载仓库
└── feature/
    ├── home · category · rank · search · tag    # 首页、分类、排行、搜索、标签作品页
    ├── detail/                                  # 详情页 + 长按拖动多选（DragSelection / DragScrollSpeed / ScrollBudget）
    ├── reader/manga · reader/novel              # 漫画、轻小说阅读器
    ├── download/                                # 离线管理：本地搜索/筛选/排序 + 导出
    │                                            #   ExportManager / ExportPlanner / EpubTocBuilder
    │                                            #   NovelSectionSplitter / DownloadListQuery
    ├── bookshelf/                               # 书架、文件夹与排序（BookshelfOrdering）
    └── profile/                                 # 个人中心、网络工具箱、备份、离线入口
```

---

## 本地构建指南

### 环境要求
- JDK 17
- Android SDK（`compileSdk = 35`，`minSdk = 26`）

### 签名配置（发布版需要）
在仓库根目录新建 `keystore.properties`（已被 `.gitignore` 排除，**切勿提交**）：

```properties
storeFile=/absolute/path/to/your.jks
storePassword=******
keyAlias=******
keyPassword=******
```

未提供该文件时 `assembleRelease` 仍可构建，但产物未签名。

### 构建命令
```bash
# 单元测试（48 个用例）
./gradlew testDebugUnitTest

# Debug APK → app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleDebug

# Release APK（需签名）→ app/build/outputs/apk/release/app-release.apk
./gradlew assembleRelease
```

### 包名与版本
| 变体 | applicationId | 说明 |
|---|---|---|
| release | `com.stevenakac.copycopymoda` | 正式包，与上游 `com.purecopy.reader` 互不冲突 |
| debug | `com.stevenakac.copycopymoda.debug` | 可同机共存，便于对照测试 |

`versionCode` 采用固定 6 位的「主 × 100000 + 次 × 100 + 修订」：次版本与修订各占两位十进制切片、按普通十进制加法自然进位，当前 `1.6.8 → 100608`（后续 `1.6.9 → 100609`、`1.6.15 → 100615`、`1.6.99 → 100699`、`1.7.0 → 100700`）。包名与签名保持不变时，同版本或更高版本均可直接覆盖安装。

---

## 变更记录

见 [CHANGELOG.md](CHANGELOG.md)。

## 开发计划

已发现但尚未排期的需求与缺陷见 [TODO.md](TODO.md)。

---

## 致谢

- 上游项目：[sui1559/Copycopy](https://github.com/sui1559/Copycopy)
- 繁简字库：[OpenCC](https://github.com/BYVoid/OpenCC) `TSCharacters` / `TSPhrases` + 项目自建词组与日文新字体增补
- 正式包精简：仅保留运行所需依赖；已移除未使用的 Retrofit / OkHttp Logging / Compose Tooling 与调试探针资源

---

## 免责声明

本项目仅供个人技术学习与交流使用，与任何第三方漫画/小说平台无官方关联。所有内容均来源于公开网络接口，软件本身不存储、不分发任何版权内容。请支持正版作品，下载后请在 24 小时内删除测试文件。

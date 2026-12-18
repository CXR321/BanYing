# 番映 · PICO 影院

在 PICO Space Pro 看头显视频、浏览电脑文件，或与朋友进入双人放映室。双人观影时，双方都能从自己的片库选片投屏、换片、暂停和拖动进度。支持语音、指示光点和弹幕。

## [下载最新版](https://github.com/CXR321/BanYing/releases/latest)

| 文件 | 用途 |
| --- | --- |
| [BanYing-3.5.0.apk](https://github.com/CXR321/BanYing/releases/download/v3.5.0/BanYing-3.5.0.apk) | 装在头显。单人、双人及电脑片库都在这一个应用中 |
| [BanYing-Setup-x64.exe](https://github.com/CXR321/BanYing/releases/download/v3.5.0/BanYing-Setup-x64.exe) | 需要串流或下载电脑视频时，在 Windows 10/11 x64 上运行一次。APK 内也有同一份程序 |
| [SHA256SUMS.txt](https://github.com/CXR321/BanYing/releases/download/v3.5.0/SHA256SUMS.txt) | 核对下载文件的 SHA-256 |

无需下载 GitHub 自动生成的 Source code 压缩包。当前版本在 PICO Space Pro 上验证，依赖 PICO 空间运行环境。Windows 安装程序尚无 Authenticode 签名，请使用本页链接或从官方发布的 APK 导出，核对校验值。

## 只用头显

安装 APK，打开番映。选「打开头显视频」即可单人播放。点「一起看」创建或加入房间，连接后再选片。没有影片也可以等朋友投屏。需要使用语音时再授予麦克风权限。

左侧番映窗口可浏览片库、搜索和选集。点击「投到放映室」并确认后双方一起播放，浏览片库不打断当前影片。点「收起」隐藏片库，用控制栏的「番映」重新展开。房间码需要联网，远程直连成功率取决于双方网络。请只把房间码发给信任的人。

## 第一次连接电脑

1. 在 Windows 安装并打开 [PICO 互联](https://www.picoxr.com/cn/software/pico-connect)，连接头显。请让电脑与头显在可互相访问的可信局域网内。
2. 打开头显番映，选择右上角「连接电脑」→「首次连接 Windows」。电脑端可直接下载上面的 EXE。已有 APK 的用户也可以选「保存内置安装包」，将头显 Download 目录中的 EXE 通过 USB 文件传输复制到电脑。两种方法任选一种。
3. 在电脑上打开安装程序，选择**要共享的视频文件夹**。该目录及其子目录中的受支持视频都可被配对头显读取和保存。请勿选择整个磁盘或包含私人文件的目录。
4. 弹弹play 便携版目录可以留空。需要番剧信息和缓存弹幕时，选择自己信任的弹弹play 目录，里面应有 LiteDB.dll 和 Cache。程序会尝试识别已打开的便携版。只读访问，不回写弹弹play 数据库。
5. 头显点「开始配对」，电脑点「安装并连接」。两边的 8 位校验码一致时，先在电脑点「是」，再在头显确认。配对码与观影房间码用途不同。陌生请求请拒绝。
6. 保留默认的「登录 Windows 后自动启动」。以后登录 Windows，连接 PICO 互联并打开番映，服务会自动重连。首次索引大目录可能需要稍等。

安装程序内含 Node.js 运行时，使用 Windows 自带的 PowerShell。普通用户无需单独安装开发工具，无需 ADB 或开发者模式。PC 安装程序需本人在电脑上运行，头显不会自动执行电脑程序。

## 串流与下载

![电脑文件里的串流和下载](Unified/computer-files.jpg)

打开「电脑文件」，按文件夹进入。选择「串流播放」可直接看电脑原片，选择「下载」会保存到头显 Download/番映，完成后可从「头显」离线观看。双人房间里同样可以浏览电脑文件并投屏。朋友只能接收你投屏的内容，不能浏览你的目录。

不要求弹弹play 收录影片。支持列出 MP4、MKV、MOV、M4V、WebM、AVI、TS、M2TS、MTS、WMV、FLV、MPG、MPEG、3GP 和 OGV。原片不转码，实际播放受头显解码能力和网络带宽限制。未匹配的视频可能没有封面、分集信息或弹幕。下载时还会尝试复制同名外挂字幕，字幕格式的播放支持有差异。

## 常见问题

- **自动发现失败**　保持头显配对窗口打开，在电脑端填入头显显示的局域网 IPv4 地址后重试。检查网络隔离和防火墙。请勿将配对或片库端口暴露到公网。
- **没看到新增文件**　在「电脑文件」点击刷新。连接期间后台也会定时更新。确认视频位于所选目录内，且当前 Windows 用户有权读取该文件。符号链接和目录联接会跳过。
- **更换共享目录或电脑**　重新打开安装程序并重新配对。新的配对会替换旧连接。程序按当前 Windows 用户安装在 `%LOCALAPPDATA%\BanYingConnect`，可从 Windows 已安装的应用中卸载。卸载前请结束传输。不要分享 work 目录。
- **旧版本升级**　旧公开版用户可以尝试覆盖安装，先备份重要影片。旧版电脑程序需要停止后再使用新版安装程序。开发预览版使用不同签名，不能直接与公开版互相覆盖。出现签名冲突时不要直接卸载，以免丢失应用数据。

## 源码与构建

[Unified](Unified) 是 3.5 的 Android 工程，含头显端源码和 [Windows 互联源码](Unified/Windows)。根目录旧版 Arc、Shelf 和 Setup.cmd 仅供旧版维护。旧版使用说明见 [旧版文档](README-legacy.md)。原始模板许可见 [Arc/LICENSE-MIT](Arc/LICENSE-MIT)。

在 Windows x64 上准备 JDK 17、Android SDK 35、PowerShell 7、.NET Framework 4.x 编译器以及带有效签名和 LICENSE 的官方 Node.js 24 x64 发行包。构建命令如下。

```powershell
Set-Location Unified
pwsh -NoProfile -File .\Windows\build.ps1
.\gradlew.bat assembleRelease
```

Windows 安装程序生成在 `app/src/main/assets/BanYing-Setup-x64.exe`，随后打进 APK。发布版 APK 需自行签名。仓库不含发布私钥、设备证书或用户片库。安装程序包含 Node.js 许可文件。

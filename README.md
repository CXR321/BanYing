# 番映 · PICO 影院

把 Windows 上的弹弹play 动画片库带进 PICO Space Pro，按季度找番，在沉浸曲幕上接着看。一个人可以直接播放头显文件，两个人可以先进房间，再轮流从各自的片库投屏。**只看头显视频或接收朋友的投屏，装一个 APK 就够了。**

**[下载头显版 APK](https://github.com/CXR321/BanYing/releases/latest/download/BanYing.apk)**　·　[下载 Windows 互联服务](https://github.com/CXR321/BanYing/releases/latest/download/BanYing-Setup-x64.exe)　·　[版本记录](https://github.com/CXR321/BanYing/releases)　·　[Agent 下载与校验](#agent-download)

| 我想做什么 | 需要安装 | 从这里开始 |
| --- | --- | --- |
| 看头显里的视频 | 头显装 APK | 首页 → 打开头显视频 |
| 和朋友一起看 | 两台头显各装 APK | 一起看 → 创建房间 / 加入朋友的房间 |
| 看电脑里的视频，或下载到头显 | 头显装 APK，自己的 Windows 电脑装互联服务 | 连接电脑 → 首次连接 Windows |
| 使用弹弹play 片库、弹幕和可选的记录同步 | 在电脑互联服务中另外指定弹弹play 目录 | 配对后打开媒体库 |

已验证设备为 **PICO Space Pro**，需要 PICO 空间运行环境、Android API 35 和 arm64-v8a。电脑端支持 Windows 10/11 x64。普通用户无需下载 Source code、克隆仓库或安装开发工具。

## 第一次打开

用头显浏览器下载上面的 [BanYing.apk](https://github.com/CXR321/BanYing/releases/latest/download/BanYing.apk)，下载完成后打开文件，按系统提示安装。启动「番映」即可选片。没有电脑、没有弹弹play 账号也能使用。

**从公开版升级**　请同时更新 3.8.6 头显 APK 和 Windows 互联服务。APK 已内置同一份电脑安装包。开发预览版签名不同，请勿直接卸载，以免丢失应用数据。

## 找片和选集

- **头显文件**　点「打开头显文件」，按目录逐级进入。首次浏览时允许番映读取视频。搜索可以跨目录查找文件，点「上一级」返回。影院内可在左侧番映窗口直接操作。
- **媒体库**　按最近播放优先排列。已匹配的番剧显示已看集数和总集数，例如 10/12。首页保留跨设备续播进度。再次打开时先显示缓存片库，电脑连上后自动刷新。离线时只能播放头显上已有的视频。
- **弹幕**　优先读取本机缓存。未缓存的剧集会通过运行中的弹弹play「远程访问」获取弹幕，需要该功能已开启、视频已匹配且弹幕源可用。互联服务沿用关键词和每秒条数设置，合并 8 秒内重复的文字，有用户标识时限制同一用户 1.5 秒内连发。
- **可选的记录同步**　勾选后，只处理启用后产生的匹配记录。停止观看约两分钟后尝试写入，少于 30 秒的记录跳过，正片观看达到 90% 时尝试更新已看集数。保留电脑上更新的进度。同步范围是弹弹play 本地数据库，账号云端结果由弹弹play 决定。
- **电脑补记**　已开启记录同步、进度达到 90% 且尚未确认云端记录时，可在影片详情手动补记。请让已登录且开启远程访问的弹弹play 保持空闲。电脑会短暂打开该集、跳转并停止，可能出声或改变最近播放顺序。只有收到成功回执才会显示已确认。
- **自动重启**　当数据库被占用时，互联服务通过「远程访问」检查播放器是否空闲。弹弹play 在后台、没有加载视频、下载任务均已停止且关闭方式为退出时，服务会尝试正常退出弹弹play、写入后再启动，期间远程访问会短暂停止。无法确认空闲时推迟写入。每天首次写入前在 %LOCALAPPDATA%\BanYingConnect\work\before-write 备份数据库。重新运行安装程序并取消勾选可停用。
- **季度番表**　在首页或媒体库点「季度番表」，按首播季度浏览自己的片库。点「跳转季度」快速定位。未能读取开播日期的影片归在末尾。观看进度优先采用弹弹play 的正片统计。
- **选集**　影院窗口每页显示 12 话。点选集数查看标题，再点播放或投屏。超过 12 话时用「上一页」「下一页」切换。
- **搜索**　支持片名、弹弹play 别名、文件名和文件夹。电脑上的视频需要放在已共享的目录中。

## 用手柄调银幕

单人和双人影院都可以按下任一摇杆打开「银幕」，调好后再按一次完成。轻推一次微调，持续推住可以连续调节。

| 银幕面板打开时 | 操作 | 范围 |
| --- | --- | --- |
| 左摇杆上下 | 上推拉远，下拉靠近 | 1.6–100 米 |
| 右摇杆上下 | 上推放大，下拉缩小 | 45%–10000% |
| 右摇杆左右 | 左推向下倾，右推向上倾 | −45° 至 +60° |

打开银幕面板，用手柄指向银幕按住扳机，或看向银幕捏住手指。向上拖推远，向下拖拉近，向右拖放大，向左拖缩小。每次拖动只调整一个方向。超大近距离银幕会自动减小曲率，拉远后恢复。关闭面板后，左右推摇杆恢复快退、快进。银幕设置保存在本机，不会改变朋友的银幕。

同一话的多个文件在选集时只占一个位置。点「版本」可切换文件，已看状态按话共享，续看位置按文件保存。连播会跳过同一话的其他版本。电脑文件和头显文件仍按文件展示，方便管理。

## 两个人一起看

1. 两人都打开「一起看」。一人选「创建房间」，将 4 位房间码私下发给朋友。另一人选「加入朋友的房间」并输入房间码。邀请 15 分钟内有效，双方核对屏幕显示的核对码，房主确认后允许加入。
2. 连接后，任意一方从自己的番映窗口选片，点「投到放映室」并确认。另一方无需提前下载同一视频。需要语音时再授予麦克风权限。
3. 双方都能暂停、继续、拖动进度。只有供片方保存自己的观看进度，房主和访客都适用。投屏时可以选择续看或从头播放。想换片就在左侧窗口浏览，确认投屏后才换片。点「收起」隐藏窗口，用控制栏的「番映」重新展开。

| 指示银幕 | 操作 |
| --- | --- |
| 眼手 | 看向目标并长捏，松开结束。短捏唤出菜单 |
| 左右手柄 | 对准银幕，按住侧握键移动，松开结束 |
| 头向 | 控制栏选「头向指示 8s」，转头移动光点 |
| 隐藏好友指示 | 在控制栏点「银幕」，关闭「好友指示」 |

眼手和手柄只显示指示点。颜色区分自己和朋友。双方使用不同大小或曲率的银幕时，指示仍跟随影片里的位置。

**固定房间**　两边在「固定房间」填同一个 4 位号码，分别点「保存并建房」和「保存并加入」。下次打开会自动填入。号码只记在各自头显上，不永久占用，遇到占用请换号。四位码容易猜，请通过可信渠道核对双方屏幕上的核对码。

房间码需要联网。异地直连受双方网络环境影响，连接失败时可查看「其他连接方式」。**房间码**用于邀请朋友，**电脑配对校验码**用于确认自己的两台设备，请勿混用。

在「加入房间」中可点文字键盘上的麦克风逐位读出房间码，核对后再点加入。语音识别依赖头显系统服务，也可直接手动输入。系统关闭双人影院时，番映会尝试在进程和网络仍可用的情况下保留连接 15 分钟，重新打开应用即可选择返回。主动离开会直接断开。

## 第一次连接电脑

1. 在 Windows 安装并打开 [PICO 互联](https://www.picoxr.com/cn/software/pico-connect)，连接头显。请让电脑与头显在可互相访问的可信局域网内。
2. 打开头显番映，选择右上角「连接电脑」→「首次连接 Windows」。电脑端可直接下载上面的 EXE。已有 APK 的用户也可以选「保存内置安装包」，将头显 Download 目录中的 EXE 通过 USB 文件传输复制到电脑。两种方法任选一种。
3. 在电脑上打开安装程序，点击「添加」选择**一个或多个共享视频目录**，可用「移除」取消选择。所选目录及其子目录中的受支持视频都可被配对头显读取和保存。请勿选择整个磁盘或包含私人文件的目录。
4. 弹弹play 便携版目录可以留空。需要番剧信息和缓存弹幕时，选择自己信任的弹弹play 目录，里面应有 LiteDB.dll 和 Cache。程序会尝试识别已打开的便携版。默认只读。要将头显进度写回电脑，请在安装界面勾选「同步新观看记录」。
5. 头显点「开始配对」，电脑点「安装并连接」。两边的 8 位校验码一致时，先在电脑点「是」，再在头显确认。配对码与观影房间码用途不同。陌生请求请拒绝。
6. 保留默认的「登录 Windows 后自动启动」。以后登录 Windows，连接 PICO 互联并打开番映，服务会自动重连。首次索引大目录可能需要稍等。

安装程序内含 Node.js 运行时，使用 Windows 自带的 PowerShell。普通用户无需单独安装开发工具，无需 ADB 或开发者模式。PC 安装程序需本人在电脑上运行，头显不会自动执行电脑程序。

## 内挂与外挂字幕

MKV 内挂字幕支持在「选字幕」切换。电脑串流借助弹弹play 自带的 FFmpeg 读取 SRT、ASS 和 WebVTT，头显本地可读取内挂 SRT。没有匹配的外挂时优先加载默认内挂轨道。

使用外挂时，把字幕和视频放在同一目录。番映优先查找同名和带语言后缀的字幕，再尝试按片名、季和集号匹配。

- **电脑串流**　更新番映互联后直接播放即可。外挂字幕仅在共享视频所在目录查找。
- **头显本地**　在「头显 → 授权字幕目录」选择视频所在文件夹，再重新打开影片。
- **手动纠正**　在影院控制栏点「字幕」，搜索并选择同目录文件，也可以恢复自动匹配或关闭。选择按影片保存，关闭弹幕不会关掉字幕。
- **一起看**　投屏时发送已选或自动匹配的字幕，保留 ASS 样式和定位。手动换字幕只影响本机。

支持 ASS、SSA、SRT 和 VTT 文本字幕，单文件最大 2 MiB。复杂排版和特效会简化，不支持 SUP 图形字幕。

## 串流与下载

![电脑文件里的串流和下载](Unified/computer-files.jpg)

打开「电脑文件」，按文件夹进入。选择「串流播放」可直接看电脑原片，选择「下载」会保存到头显 Download/番映，完成后可从「头显」离线观看。双人房间里同样可以浏览电脑文件并投屏。朋友只能接收你投屏的内容，不能浏览你的目录。

不要求弹弹play 收录影片。支持列出 MP4、MKV、MOV、M4V、WebM、AVI、TS、M2TS、MTS、WMV、FLV、MPG、MPEG、3GP 和 OGV。原片不转码，实际播放受头显解码能力和网络带宽限制。未匹配的视频可能没有封面、分集信息或弹幕。下载原片时会尝试一并保存匹配的字幕。

部分 H.264 High 10（Hi10P）视频在系统播放器中可能只有声音。3.6.1 支持在头显上使用 LibVLC 软件解码这类视频，无需电脑转码。软件解码可能增加功耗，流畅度随片源和设备而异。

## 管理头显空间

进入「头显」查看下载占用和每个视频的大小。点「删除本地」后，核对文件名和预计释放的空间，再点「确认删除」。断开电脑也可以操作。电脑原片、弹幕和观看记录都会保留。

手动打开的视频只提供「移除记录」，原文件仍在头显里。需要删除原文件时，请使用头显文件管理器。

## 常见问题

- **自动发现失败**　保持头显配对窗口打开，在电脑端填入头显显示的局域网 IPv4 地址后重试。检查网络隔离和防火墙。请勿将配对或片库端口暴露到公网。
- **没看到新增文件**　在「电脑文件」点击刷新。连接期间后台也会定时更新。确认视频位于所选目录内，且当前 Windows 用户有权读取该文件。符号链接和目录联接会跳过。
- **更换共享目录或电脑**　重新打开安装程序并重新配对。新的配对会替换旧连接。程序按当前 Windows 用户安装在 `%LOCALAPPDATA%\BanYingConnect`，可从 Windows 已安装的应用中卸载。卸载前请结束传输。不要分享 work 目录。
- **旧版本升级**　旧公开版用户可以尝试覆盖安装，先备份重要影片。旧版电脑程序需要停止后再使用新版安装程序。开发预览版使用不同签名，不能直接与公开版互相覆盖。出现签名冲突时不要直接卸载，以免丢失应用数据。

<a id="agent-download"></a>
## Agent 下载与校验

仓库为 `CXR321/BanYing`。自动化工具可直接读取 [最新发布清单 manifest.json](https://github.com/CXR321/BanYing/releases/latest/download/manifest.json)，不需要 GitHub 账号。清单中的 URL 固定到具体版本，避免下载过程中跨版本。

| 目标 | 最新版固定链接 |
| --- | --- |
| PICO 头显，默认下载 | [BanYing.apk](https://github.com/CXR321/BanYing/releases/latest/download/BanYing.apk) |
| Windows x64，仅在需要电脑互联时下载 | [BanYing-Setup-x64.exe](https://github.com/CXR321/BanYing/releases/latest/download/BanYing-Setup-x64.exe) |
| SHA-256 校验表 | [SHA256SUMS.txt](https://github.com/CXR321/BanYing/releases/latest/download/SHA256SUMS.txt) |

下面的 PowerShell 示例下载 APK 并校验，不会安装或运行文件。需要 Windows 安装程序时，将 `$m.apk` 换成 `$m.windows`。

```powershell
$ErrorActionPreference = 'Stop'
$m = Invoke-RestMethod 'https://github.com/CXR321/BanYing/releases/latest/download/manifest.json'
$f = $m.apk
$out = Join-Path $PWD $f.name
if (Test-Path -LiteralPath $out) { throw "File already exists: $out" }
Invoke-WebRequest -UseBasicParsing -Uri $f.url -OutFile $out
if ((Get-Item -LiteralPath $out).Length -ne $f.bytes -or
    (Get-FileHash -LiteralPath $out -Algorithm SHA256).Hash -ne $f.sha256) {
    throw 'Verification failed. Do not install.'
}
Write-Output "Verified $($m.version) $out"
```

已启用 ADB 的设备可在获得安装授权后执行以下命令。将 `SERIAL` 替换为目标头显序列号。遇到签名冲突时请停止，不要自动卸载。

```sh
adb -s SERIAL install -r BanYing.apk
adb -s SERIAL shell am start -n dev.cxr.byp.banying/.Home
```

公开版 APK 签名证书 SHA-256 为 `928770c82b185302c2cd35a6bbae7ec24713d3da850be75e10f3afe309c59cb2`。可用 Android SDK 的 `apksigner verify --print-certs BanYing.apk` 核对。Windows 安装程序尚无 Authenticode 签名，请从本仓库的 Release 下载并核对校验值。

## 源码与构建

[Unified](Unified) 是当前的 Android 工程，含头显端源码和 [Windows 互联源码](Unified/Windows)。根目录旧版 Arc、Shelf 和 Setup.cmd 仅供旧版维护。旧版使用说明见 [旧版文档](README-legacy.md)。原始模板许可见 [Arc/LICENSE-MIT](Arc/LICENSE-MIT)。

在 Windows x64 上准备 JDK 17、Android SDK 35、PowerShell 7、.NET Framework 4.x 编译器以及带有效签名和 LICENSE 的官方 Node.js 24 x64 发行包。构建命令如下。

```powershell
Set-Location Unified
pwsh -NoProfile -File .\Windows\build.ps1
.\gradlew.bat assembleRelease
```

Windows 安装程序生成在 `app/src/main/assets/BanYing-Setup-x64.exe`，随后打进 APK。发布版 APK 需自行签名。仓库不含发布私钥、设备证书或用户片库。安装程序包含 Node.js 许可文件。

兼容播放使用 [LibVLC for Android 3.6.5](https://code.videolan.org/videolan/libvlcjni)，构建时从 Maven Central 获取。见 [LibVLC 声明和 LGPL 2.1 许可](Unified/app/src/main/assets/LibVLC-NOTICE.txt)。

## 作者与反馈

[CXR321](https://github.com/CXR321) · [395004472@qq.com](mailto:395004472@qq.com) · [提交问题](https://github.com/CXR321/BanYing/issues)

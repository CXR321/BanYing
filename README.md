# 番映 BanYing

**作者**　[CXR321](https://github.com/CXR321) · [395004472@qq.com](mailto:395004472@qq.com)

在 PICO 上翻看 Windows 弹弹play 片库，把选中的剧集带进曲幕影院。原片和弹幕分开传输，观影时可以随时关闭弹幕，离开电脑也能继续看。

**[下载 Windows 安装包和两个头显应用](https://github.com/CXR321/BanYing/releases/latest)**

## 准备

- Windows 10/11，弹弹play 便携版，已扫描本地动画目录。开发环境使用 18.3 系列，数据目录内含 `Cache/dandanplay.litedb`、`Config` 和 `LiteDB.dll`。
- PICO 互联、支持 PICO Spatial SDK 6.3.4 的头显，曲幕影院需要 Android 15 / API 35 及以上、ARM64。没有验证旧系统。
- [PowerShell 7](https://github.com/PowerShell/PowerShell/releases/latest)、[Node.js 22 或 24](https://nodejs.org/zh-cn/download) 和 [Android Platform Tools](https://developer.android.com/tools/releases/platform-tools)。确保命令行能找到 pwsh 和 node。可将 platform-tools 文件夹放在 Setup.cmd 旁边。

## 第一次使用

1. 下载 Release 中的 **BanYing-Windows.zip** 并完整解压到可写的固定目录。GitHub 的 Source code 压缩包不含 APK。
2. 打开头显开发者模式和 USB 调试，通过 USB 连接电脑并在头显授权。已连接无线 ADB 也可以。确保只有一台已授权设备。
3. 双击 **Setup.cmd**，输入弹弹play 安装目录和要共享的动画根目录。按提示选择是否写回数据库、是否登录时自动启动。脚本安装两个 APK，并为这台电脑单独生成证书。
4. 连接 PICO 互联，打开头显中的「番映」。选中剧集，点「传原片＋弹幕」。完成后从「头显文件」进入「曲幕影院」。平时无需 ADB。单独安装 Cinema.apk 也可以通过系统打开本地视频，但片库和进度服务需配套应用。

用 Start.cmd 启动后台，Stop.cmd 停止。启用登录启动后，后台等待网络可用再运行。取消登录启动可在 Windows 的 shell:startup 文件夹删除 BanYing.lnk。升级时先停止服务，用新版本覆盖程序文件，保留 Shelf/work，再运行 Setup.cmd。

## 播放与同步

- 影院支持曲率、大小、居中、倍速、选集和躺姿观看。解码能力取决于头显系统。部分格式、音轨和外挂字幕可能无法播放。
- 弹幕来自电脑上弹弹play 的本地缓存。没有弹幕时，先在电脑加载该集，再点「更新弹幕」。自动更新默认开启，缓存超过一小时或缺失时尝试同步。部分第三方来源通过日志时间和条数匹配，可能漏配或错配。
- 正片按文件名尾部编号匹配，保留编号和「原片」标记。曲幕影院和番映约每 5 秒保存进度，重连后回传。原生影院不回传。断线或系统限制后台时，重新打开番映即可继续同步。
- 默认只读。启用写回后，电脑端等待弹弹play 退出并释放数据库，按最新时间更新 recentplays 和 libraryfiles。不会修改账号追番状态。首次启用前请自行备份数据库。程序约每 24 小时在写入前保留一次本地快照，位置为 Shelf/work/before-write。弹弹play 升级后建议先在只读模式验证兼容性。

## 隐私和排错

只在可信设备与网络上配对。电脑端监听本机 127.0.0.1 的 38751 端口，根据 PICO 互联进程的连接发现头显，通过 TLS 和固定证书连接头显 TCP 38752。若一直等待连接，请检查 PICO 互联、局域网连通性和防火墙的应用权限。无需关闭防火墙。电脑端日志在 Shelf/work/bridge.log。

**不要分享 Shelf/work**。其中包含本机配对凭据、片库路径、历史和备份。换电脑时重新配对。安装脚本只在已授权的 ADB 会话下配置头显。此项目为独立开发，与 PICO 和弹弹play 官方无隶属关系。安装包不含影片、弹幕或弹弹play 程序。

## 源码构建

使用 JDK 17、Android SDK 35、Build Tools 35.0.0 和 PowerShell 7。设置 JAVA_HOME、ANDROID_HOME、BANYING_STORE（本机签名密钥库路径）和 BANYING_PASSWORD（密钥库密码）。两个 APK 必须使用同一证书。请使用自己的签名，避免提交密钥。

```powershell
pwsh -File Shelf/build.ps1
Set-Location Arc
./gradlew.bat :app:assembleRelease
& "$env:ANDROID_HOME/build-tools/35.0.0/apksigner.bat" sign --ks "$env:BANYING_STORE" --ks-pass env:BANYING_PASSWORD --out ../Cinema.apk app/build/outputs/apk/release/app-release-unsigned.apk
Set-Location ..
```

生成 Shelf/Banying.apk 和 Cinema.apk 后即可运行 Setup.cmd。Arc 目录保留原始模板许可。

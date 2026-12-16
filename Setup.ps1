#requires -Version 7.2
param([string]$Player,[string]$Library,[string]$Adb,[switch]$ReadOnly,[switch]$NoStartup)
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
Set-Location $PSScriptRoot
if(!$Adb){$Adb=if(Test-Path './platform-tools/adb.exe'){"$pwd/platform-tools/adb.exe"}else{(Get-Command adb.exe).Source}}
$node=(Get-Command node.exe).Source
if([int](& $node -p 'process.versions.node.split(".")[0]') -lt 22){throw '需要 Node.js 22 或更新版本'}
if(!$Player){$Player=Read-Host '弹弹play 安装目录（含 Cache 和 LiteDB.dll）'}
if(!$Library){$Library=Read-Host '要同步的动画根目录'}
$Player=(Get-Item -LiteralPath $Player.Trim('"')).FullName
$Library=(Get-Item -LiteralPath $Library.Trim('"')).FullName.TrimEnd('\')+'\'
if(!(Test-Path -LiteralPath "$Player/Cache/dandanplay.litedb") -or !(Test-Path -LiteralPath "$Player/LiteDB.dll")){throw '未找到弹弹play 便携版数据库或 LiteDB.dll'}
if(!(Test-Path -LiteralPath $Library -PathType Container)){throw '动画目录无效'}
$writeback=!$ReadOnly -and (Read-Host '是否允许自动写入弹弹play 本地播放记录？输入 Y 启用，回车为只读') -eq 'Y'
$startup=!$NoStartup -and (Read-Host '是否登录 Windows 时自动启动？输入 Y 启用') -eq 'Y'
if((& $Adb get-state) -ne 'device'){throw '请仅连接一台已授权的 PICO 设备'}
if(Test-Path Shelf/work/worker.pid){
 & "$PSHOME/pwsh.exe" -NoProfile -File "$PSScriptRoot/Shelf/stop.ps1"
 if($LASTEXITCODE){throw '请先停止正在运行的番映服务'}
}
New-Item -ItemType Directory Shelf/work -Force | Out-Null
@{player=$Player;library=$Library;writeback=$writeback}|ConvertTo-Json|Set-Content Shelf/work/config.json -Encoding utf8NoBOM
$pfx="$pwd/Shelf/work/pair.p12"
if(!(Test-Path $pfx)){
 $rsa=[Security.Cryptography.RSA]::Create(3072)
 $req=[Security.Cryptography.X509Certificates.CertificateRequest]::new("CN=BanYing",$rsa,'SHA256',[Security.Cryptography.RSASignaturePadding]::Pkcs1)
 $cert=$req.CreateSelfSigned([DateTimeOffset]::Now.AddDays(-1),[DateTimeOffset]::Now.AddYears(10))
 [IO.File]::WriteAllBytes($pfx,$cert.Export([Security.Cryptography.X509Certificates.X509ContentType]::Pfx,'localstore'))
 [IO.File]::WriteAllBytes("$pwd/Shelf/work/shelf.der",$cert.RawData)
 $cert.Dispose();$rsa.Dispose()
}
(Get-FileHash $pfx).Hash.ToLowerInvariant() | Set-Content Shelf/work/key -NoNewline -Encoding ascii
& $Adb install -r Shelf/Banying.apk
& $Adb install -r Cinema.apk
& $Adb shell am force-stop dev.cxr.byp.banying
$uri='content://dev.cxr.byp.setup/pair'
$proc=[Diagnostics.ProcessStartInfo]::new($Adb,"exec-in content write --uri $uri")
$proc.UseShellExecute=$false
$proc.RedirectStandardInput=$true
$p=[Diagnostics.Process]::Start($proc)
$bytes=[IO.File]::ReadAllBytes($pfx)
$p.StandardInput.BaseStream.Write($bytes,0,$bytes.Length)
$p.StandardInput.Close()
if(!$p.WaitForExit(12000) -or $p.ExitCode){throw '配对传输失败'}
$expected=(Get-FileHash Shelf/work/shelf.der).Hash
$verified=$false
for($i=0;$i -lt 8;$i++){
 Start-Sleep -Milliseconds 600
 if((& $Adb shell content query --uri $uri | Out-String) -match $expected){$verified=$true;break}
}
if(!$verified){throw '配对证书校验失败，请确认头显已允许 USB 调试'}
& $Adb shell am force-stop dev.cxr.byp.banying
& $Adb shell am start -n dev.cxr.byp.banying/.Shelf
$shortcut=Join-Path ([Environment]::GetFolderPath('Startup')) 'BanYing.lnk'
if($startup){
 $lnk=(New-Object -ComObject WScript.Shell).CreateShortcut($shortcut)
 $lnk.TargetPath="$PSHOME/pwsh.exe"
 $lnk.Arguments='-NoProfile -WindowStyle Hidden -ExecutionPolicy Bypass -File "'+$PSScriptRoot+'\Shelf\login.ps1"'
 $lnk.Save()
}
Write-Host '已配对。连接 PICO 互联后，请在头显打开番映。'
& "$PSScriptRoot/Shelf/start.ps1"

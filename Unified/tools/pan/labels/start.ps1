param([string]$Root="$env:LOCALAPPDATA\BanYingPanWork\Review1222",[string]$Bridge="$env:LOCALAPPDATA\BanYingConnect\work")
$ErrorActionPreference='Stop'
$node=(Get-Command node.exe).Source
$server="$PSScriptRoot\server.cjs"
if(!(Test-Path "$Root\rows.json")){throw 'Missing rows.json'}
if(!(Get-NetTCPConnection -LocalPort 39149 -State Listen -ErrorAction SilentlyContinue)){
 Start-Process -WindowStyle Hidden -FilePath $node -ArgumentList @("`"$server`"","`"$Root`"","`"$Bridge`"") -RedirectStandardError "$Root\server.err" -RedirectStandardOutput "$Root\server.log"
 Start-Sleep -Seconds 1
}
Start-Process "http://127.0.0.1:39149/"

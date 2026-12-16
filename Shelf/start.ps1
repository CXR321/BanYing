$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
Remove-Item -LiteralPath work/login.pending -ErrorAction SilentlyContinue
$node=(Get-Command node.exe).Source
$ps7="$PSHOME/pwsh.exe"
if(!(Test-Path work/key)){throw 'Run Setup.cmd first'}
if(!$ps7 -or !$node){throw 'Missing PowerShell 7 or Node 24'}
$headers=@{'x-shelf'=(Get-Content work/key)}
function Get-ShelfState {
 try {Invoke-RestMethod 'http://127.0.0.1:38751/state' -Headers $headers -TimeoutSec 2} catch {return $null}
}
if(!(Get-ShelfState)){
 $worker=Start-Process $node -ArgumentList @('bridge.cjs',('"'+$ps7+'"')) -WindowStyle Hidden -RedirectStandardError "$pwd\work\bridge.log" -PassThru
 $worker.Id | Set-Content work/worker.pid
}
for($i=0;$i -lt 8;$i++){
 if(Get-ShelfState){exit 0}
 Start-Sleep -Milliseconds 500
}
throw 'Check work\bridge.log'

$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
Remove-Item -LiteralPath work/login.pending -ErrorAction SilentlyContinue
if(!(Test-Path work/worker.pid)){exit 0}
$workerId=[int](Get-Content work/worker.pid)
$p=Get-CimInstance Win32_Process -Filter "ProcessId=$workerId"
if($p.Name -eq 'node.exe' -and $p.CommandLine -like '*bridge.cjs*'){
 $s=Invoke-RestMethod 'http://127.0.0.1:38751/state' -Headers @{'x-shelf'=(Get-Content work/key)}
 if($s.jobs | Where-Object {!$_.done}){throw 'Finish or cancel transfers first.'}
 Stop-Process -Id $workerId
}
Remove-Item -LiteralPath work/worker.pid

param(
 [string]$Python="python.exe",
 [string]$Ffmpeg="ffmpeg.exe",
 [switch]$Disable
)
$ErrorActionPreference="Stop"
$base=Join-Path $env:LOCALAPPDATA 'BanYingPanWork'
$settings=Join-Path $base 'worker.json'
if($Disable){
 if(Test-Path $settings){Remove-Item -LiteralPath $settings}
 Write-Host 'Automatic analysis disabled. Existing PC canvases were retained.'
 return
}
$ff=(Get-Command $Ffmpeg -CommandType Application -ErrorAction Stop|Select-Object -First 1).Source
if(!(Test-Path (Join-Path (Split-Path $ff) 'ffprobe.exe'))){throw 'Place ffprobe.exe beside ffmpeg.exe.'}
$py=(Get-Command $Python -CommandType Application -ErrorAction Stop|Select-Object -First 1).Source
New-Item -ItemType Directory -Force "$base/bin"|Out-Null
Copy-Item "$PSScriptRoot/*.py" "$base/bin/" -Force
Push-Location $base
try {
 & $py -m venv venv
 if($LASTEXITCODE){throw 'Python 3.12 x64 required'}
 $exe=Join-Path $base 'venv\Scripts\python.exe'
 & $exe -m pip install -r "$PSScriptRoot\requirements.txt"
 if($LASTEXITCODE){throw 'Unable to prepare dependencies'}
 & $exe -X utf8 "$base/bin/models.py"
 if($LASTEXITCODE){throw 'Model check failed'}
 $json=@{enabled=$true;python=$exe;worker="$base/bin/worker.py";ffmpeg=$ff}|ConvertTo-Json
 [IO.File]::WriteAllText($settings,$json)
 Write-Host 'BanYing PC canvas worker is ready.'
}finally{Pop-Location}

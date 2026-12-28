$ErrorActionPreference="Stop"
$PSNativeCommandUseErrorActionPreference=$true
Push-Location $PSScriptRoot
try{
 if((Get-AuthenticodeSignature (Get-Command node.exe).Source).Status -ne 'Valid'){throw 'Use signed Windows Node.js x64'}

 $stage=(New-Item -ItemType Directory -Force ../build/pc).FullName
 $node=(Get-Command node.exe).Source
 Copy-Item $node "$stage/node.exe"
 Copy-Item (Join-Path (Split-Path $node) LICENSE) "$stage/Node-LICENSE.txt"
 Get-ChildItem -File -Path *.cjs,calendar.gz,aliases.gz,DATA.md,index.ps1,comments.ps1,writeback.ps1 | Copy-Item -Destination $stage
 $payload="$stage/portable.zip"
 $allowed=@('mapping.cjs','calendar.gz','aliases.gz','DATA.md','catalog.cjs','series.cjs','cast.cjs','pan.cjs','folders.cjs','bridge.cjs','history.cjs','link.cjs','comments.ps1','index.ps1','writeback.ps1','player.cjs','node.exe','Node-LICENSE.txt','pair.cjs')
 $stream=[IO.File]::Open($payload,'Create')
 $archive=[IO.Compression.ZipArchive]::new($stream,[IO.Compression.ZipArchiveMode]::Create)
 try{
  foreach($name in $allowed){[IO.Compression.ZipFileExtensions]::CreateEntryFromFile($archive,"$stage/$name",$name)|Out-Null}
 }finally{$archive.Dispose();$stream.Dispose()}
 & "$env:WINDIR/Microsoft.NET/Framework64/v4.0.30319/csc.exe" /nologo /target:winexe /codepage:65001 /platform:x64 /r:System.IO.Compression.dll /r:System.IO.Compression.FileSystem.dll /r:System.Web.Extensions.dll "/resource:$payload,payload" /out:../app/src/main/assets/BanYing-Setup-x64.exe Setup.cs
}finally{Pop-Location}

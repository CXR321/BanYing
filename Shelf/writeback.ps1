param([switch]$TestCopy)
$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
$config=Get-Content "$PSScriptRoot/work/config.json" -Raw | ConvertFrom-Json
$root=$config.player
$path=if($TestCopy){"$PSScriptRoot/work/inspect.litedb"}else{"$root/Cache/dandanplay.litedb"}
$queue=if($TestCopy){'work/test-write.json'}else{'work/write-queue.json'}
$items=Get-Content $queue -Raw -Encoding utf8 | ConvertFrom-Json -AsHashtable
if(!(Test-Path -LiteralPath $path -PathType Leaf)){throw 'Missing database'}
Add-Type -Path "$root/LiteDB.dll"
if(!$TestCopy){
 if(Get-Process dandanplay -ErrorAction SilentlyContinue){throw 'Player busy'}
 $backup="$PSScriptRoot/work/before-write"
 if(!(Test-Path "$backup/ready") -or (Get-Item "$backup/ready").LastWriteTime -lt (Get-Date).AddDays(-1)){
 [void][IO.Directory]::CreateDirectory($backup)
 $guard=[IO.File]::Open($path,'Open','ReadWrite','Read')
 try{
  if(Test-Path "$backup/ready"){Remove-Item -LiteralPath "$backup/ready"}
  Copy-Item -LiteralPath $path -Destination "$backup/dandanplay.litedb" -Force
  $log="$root/Cache/dandanplay-log.litedb"
  if(Test-Path $log){Copy-Item -LiteralPath $log -Destination "$backup/dandanplay-log.litedb" -Force}
  elseif(Test-Path "$backup/dandanplay-log.litedb"){Remove-Item -LiteralPath "$backup/dandanplay-log.litedb"}
  [IO.File]::WriteAllText("$backup/ready",[datetime]::Now.ToString("o"))
 }finally{$guard.Dispose()}
 }
}
function Get-PlayMillis($row){
 if(!$row -or !$row['LastPlay'] -or !$row['LastPlay'].IsDateTime){return 0L}
 return ([DateTimeOffset]$row['LastPlay'].AsDateTime.ToUniversalTime()).ToUnixTimeMilliseconds()
}
$result=@{}
$db=[LiteDB.LiteDatabase]::new("Filename=$path;Connection=direct")
try{
 if(!$db.CollectionExists('libraryfiles') -or !$db.CollectionExists('recentplays')){throw 'Unknown schema'}
 if(!$db.BeginTrans()){throw 'No transaction'}
 $library=$db.GetCollection('libraryfiles')
 $recent=$db.GetCollection('recentplays')
 $files=@{}
 $paths=@{}
 foreach($x in $library.FindAll()){
  $id=$x['FileId'].AsGuid.ToString()
  if($items.ContainsKey($id)){
   $files[$id]=$x
   $paths[$x['Path'].AsString]=$null
  }
 }
 foreach($entry in $recent.FindAll()){
  $p=$entry['FilePath'].AsString
  if(!$p -or !$paths.ContainsKey($p)){continue}
  if($paths[$p]){throw 'Ambiguous recent file'}
  $paths[$p]=$entry
 }
 foreach($id in $items.Keys){
  if($id -notmatch '^[a-f0-9-]{36}$'){continue}
  $x=$files[$id]
  if(!$x){continue}
  $r=$items[$id]
  $p=$x['Path'].AsString
  if(!$p.StartsWith($config.library,[StringComparison]::OrdinalIgnoreCase) -or ![IO.File]::Exists($p)){continue}
  $old=$paths[$p]
  if($r.at -le [Math]::Max([long](Get-PlayMillis $x),[long](Get-PlayMillis $old))){$result[$id]='newer-or-equal';continue}
  if($r.total -le 0 -or $r.sec -lt 0 -or $r.sec -gt $r.total -or $r.at -gt [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()+300000){throw 'Bad progress'}
  $length=$x['Duration'].AsInt32
  if($length -le 0){$length=$r.total}
  if([math]::Abs($length-$r.total) -gt [math]::Max(5.0,$length*.02)){continue}
  $done=$r.sec -eq $r.total
  $seconds=if($done){[double]$length}else{[math]::Min([double]$r.sec,$length-.1)}
  $stamp=[DateTimeOffset]::FromUnixTimeMilliseconds($r.at).UtcDateTime
  if(!$old){
   $old=[LiteDB.BsonDocument]::new()
   $old['_id']=[LiteDB.BsonValue]::new([LiteDB.ObjectId]::NewObjectId())
   $old['FilePath']=[LiteDB.BsonValue]::new($p)
   $old['StorageKey']=[LiteDB.BsonValue]::new($p)
   $old['DisplayName']=[LiteDB.BsonValue]::new([IO.Path]::GetFileName($p))
   $old['FileHash']=[LiteDB.BsonValue]::new($x['Hash'].AsString)
   $old['SourceKind']=[LiteDB.BsonValue]::new([int]0)
  }
  $old['LastPlay']=[LiteDB.BsonValue]::new($stamp)
  $old['ExitTime']=[LiteDB.BsonValue]::new([double]$seconds)
  $old['Position']=[LiteDB.BsonValue]::new([double]($seconds/$length))
  $x['LastPlay']=[LiteDB.BsonValue]::new($stamp)
  [void]$recent.Upsert($old)
  if(!$library.Update($x)){throw 'Library update failed'}
  $result[$id]='written'
 }
 if(!$db.Commit()){throw 'Commit failed'}
}catch{[void]$db.Rollback();throw}finally{$db.Dispose()}
ConvertTo-Json -InputObject $result -Compress

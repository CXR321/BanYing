$ErrorActionPreference='Stop'
$config=Get-Content "$PSScriptRoot/work/config.json" -Raw -Encoding UTF8 | ConvertFrom-Json
$base=$config.player
$cache="$base\Cache"
Add-Type -Path "$base\LiteDB.dll"
$copy="$PSScriptRoot\work\snapshot.litedb"
try {
 Copy-Item -LiteralPath "$cache\dandanplay.litedb" -Destination $copy
 if(Test-Path "$cache\dandanplay-log.litedb"){Copy-Item "$cache\dandanplay-log.litedb" "$PSScriptRoot\work\snapshot-log.litedb"}
 $db=[LiteDB.LiteDatabase]::new("Filename=$copy")
 $post=@{}
 foreach($x in $db.GetCollection('matches').FindAll()){
  $url=$x['ImageUrl'].AsString
  if($url){$key=[BitConverter]::ToString([Security.Cryptography.SHA1]::Create().ComputeHash([Text.Encoding]::UTF8.GetBytes($url))).Replace('-','')
   if([IO.File]::Exists("$cache\Image\$key")){$post[[string][math]::Floor($x['EpisodeId'].AsInt64/10000)]=$key}}
 }
 $rel=@{}
 foreach($x in $db.GetCollection('relateds').FindAll()){$rel[$x['FileName'].AsString]=($x.ToString()|ConvertFrom-Json).Related}
 $pos=@{};$times=@{}
 foreach($x in $db.GetCollection('recentplays').FindAll()){
  $p=$x['FilePath'].AsString
  if(!$p){continue}
  $pos[$p]=$x['Position'].AsDouble
  $times[$p]=$x['LastPlay'].AsDateTime
 }
 $list=foreach($x in $db.GetCollection('libraryfiles').FindAll()){
  $p=$x['Path'].AsString
  if(!$p.StartsWith($config.library,[StringComparison]::OrdinalIgnoreCase) -or $p -notmatch '\.(mp4|mkv|avi|mov|webm|m4v|ts|wmv|flv)$' -or ![IO.File]::Exists($p)){continue}
  $a=$x['AnimeId'].AsInt32
  $e=$x['EpisodeId'].AsInt64
  $h=$x['Hash'].AsString
  $name=[IO.Path]::GetFileNameWithoutExtension($p)
  $title=$x['AnimeTitle'].AsString
  $ep=$x['EpisodeTitle'].AsString
  $pic=$post["$a"]
  if(!$pic -and [IO.File]::Exists("$cache\LibraryImage\$h.jpg")){$pic=$h}
  $last=if($null -eq $x["LastPlay"].AsDateTime){[datetime]::MinValue}else{[datetime]$x["LastPlay"].AsDateTime}
  if($times[$p] -gt $last){$last=$times[$p]}
  [pscustomobject]@{id=$x['FileId'].AsGuid.ToString();path=$p;aid=if($a -gt 0){"$a"}else{[IO.Path]::GetDirectoryName($p).Substring(3)};eid=$e;title=if($title){$title}else{Split-Path (Split-Path $p) -Leaf};ep=if($ep){$ep}else{$name};name=$name;size=$x['Size'].AsInt64;pic=$pic;last=$last.ToUniversalTime().Ticks/10000000;played=([DateTimeOffset]$last.ToUniversalTime()).ToUnixTimeMilliseconds();duration=$x['Duration'].AsInt32;added=$x['IncludeTime'].AsDateTime.Ticks/10000000;pos=$pos[$p];rel=$rel[$name]}
 }
 if(!$list){$list=@()}
 [IO.File]::WriteAllText("$PSScriptRoot/work/library.tmp",(ConvertTo-Json -InputObject @($list) -Depth 6 -Compress),[Text.UTF8Encoding]::new($false))
 Move-Item work/library.tmp work/library.json -Force
 $list.Count
}finally{
 if($db){$db.Dispose()}
 Remove-Item -LiteralPath $copy,"$PSScriptRoot\work\snapshot-log.litedb" -ErrorAction SilentlyContinue
}




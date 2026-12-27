param([switch]$CheckLibrary)
$ErrorActionPreference='Stop'
$config=Get-Content "$PSScriptRoot/work/config.json" -Raw -Encoding UTF8 | ConvertFrom-Json
$base=$config.player
$cache="$base\Cache"
Add-Type -LiteralPath "$base\LiteDB.dll"
$copy="$PSScriptRoot\work\snapshot.litedb"
try {
 Copy-Item -LiteralPath "$cache\dandanplay.litedb" -Destination $copy
 if(Test-Path -LiteralPath "$cache\dandanplay-log.litedb"){Copy-Item -LiteralPath "$cache\dandanplay-log.litedb" "$PSScriptRoot\work\snapshot-log.litedb"}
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
 $roots=@($config.libraries)
 if(!$config.libraries){$roots=@($config.library)}
 $premiere=@{};$regular=@{};$series=@{};$watched=@{};$seen=@{};$lastSeen=@{}
 foreach($b in $db.GetCollection('bangumis').FindAll()){
  $a=$b['AnimeId'].AsInt32
  if($a -le 0){continue}
  foreach($v in $b['Metadata'].AsArray){
   if($v.AsString -match '^(?:放送开始|上映年度|发售日|开始|首播)[:：]\s*((?:19|20)\d\d)[年.\-/]\s*(\d{1,2})(?:[月.\-/]\s*(\d{1,2}))?'){
    $month=[int]$Matches[2]
    if($month -ge 1 -and $month -le 12){$premiere[$a]=[int]$Matches[1]*10000+$month*100+[int]$Matches[3];break}
   }
  }
  $airing=$b['IsOnAir'].IsBoolean -and $b['IsOnAir'].AsBoolean
  $aired=@{}
  $future=$false
  foreach($ep in $b['Episodes'].AsArray){
   if(!$ep){continue}
   $key=[string]$ep['EpisodeId'].AsInt64
   $regular[$key]=$ep['EpisodeNumber'].AsString -match '^\d+$'
   if($airing -and $regular[$key] -and $ep['AirDate'].IsDateTime){
    $date=$ep['AirDate'].AsDateTime.ToLocalTime()
    if($date.Year -gt 1970){
     if($date.Date -le [datetime]::Today){$aired[[int]$ep['EpisodeNumber'].AsString]=$true}
     else{$future=$true}
    }
   }
   if(!$premiere[$a] -and $ep['EpisodeNumber'].AsString -eq '1' -and $ep['AirDate'].IsDateTime){
    $date=$ep['AirDate'].AsDateTime.ToLocalTime()
    if($date.Year -ge 1900){$premiere[$a]=[int]$date.ToString('yyyyMMdd')}
   }
  }
  $titles=@($b['Titles'].AsArray | ForEach-Object {$_['Title'].AsString} | Select-Object -Unique)
  $total=$b['EpisodeTotal'].AsInt32
  if($airing -and $aired.Count -gt 0 -and ($future -or $total -le 0 -or $aired.Count -lt $total)){$total=$aired.Count}
  $al=0
  foreach($ref in $b['OnlineDatabases'].AsArray){
   if($ref['Url'].AsString -match '^https?://anilist\.co/anime/(\d+)'){$al=[int]$Matches[1];break}
  }
  $series[$a]=@{total=$total;anilist=$al;aliases=($titles -join ' ')}
 }
 foreach($b in $db.GetCollection('bangumihistories').FindAll()){
  $watched[$b['AnimeId'].AsInt32]=$b['EpisodeWatched'].AsInt32
 }
 foreach($b in $db.GetCollection('bangumiepisodehistories').FindAll()){
  $a=$b['AnimeId'].AsInt32
  foreach($episode in $b['Episodes'].AsArray){
   if(!$episode['LastWatched'].IsDateTime){continue}
   $dt=$episode['LastWatched'].AsDateTime
   if($dt.Year -lt 1971){continue}
   $ms=([DateTimeOffset]$dt.ToUniversalTime()).ToUnixTimeMilliseconds()
   $seen[[string]$episode['EpisodeId'].AsInt64]=$ms
   if($ms -gt $lastSeen[$a]){$lastSeen[$a]=$ms}
  }
 }
 $totalFiles=0
 $list=foreach($x in $db.GetCollection('libraryfiles').FindAll()){
  $totalFiles++
  $p=$x['Path'].AsString
  $allowed=$false
  foreach($root in $roots){if($root -and $p -and $p.StartsWith($root.TrimEnd('\')+'\',[StringComparison]::OrdinalIgnoreCase)){$allowed=$true;break}}
  if(!$allowed -or $p -notmatch '\.(mp4|mkv|avi|mov|webm|m4v|ts|wmv|flv)$' -or ![IO.File]::Exists($p)){continue}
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
  [pscustomobject]@{id=$x['FileId'].AsGuid.ToString();path=$p;aid=if($a -gt 0){"$a"}else{"folder-"+[BitConverter]::ToString([Security.Cryptography.SHA256]::Create().ComputeHash([Text.Encoding]::UTF8.GetBytes([IO.Path]::GetDirectoryName($p).ToLowerInvariant()))).Replace('-','')};eid=$e;air=[int]$premiere[$a];special=($regular["$e"] -eq $false);seenAt=$seen["$e"];seriesAt=$lastSeen[$a];watched=$watched[$a];episodeTotal=$series[$a].total;aliases=$series[$a].aliases;anilist=$series[$a].anilist;title=if($title){$title}else{Split-Path (Split-Path $p) -Leaf};ep=if($ep){$ep}else{$name};name=$name;size=$x['Size'].AsInt64;pic=$pic;last=$last.ToUniversalTime().Ticks/10000000;played=([DateTimeOffset]$last.ToUniversalTime()).ToUnixTimeMilliseconds();duration=$x['Duration'].AsInt32;added=$x['IncludeTime'].AsDateTime.Ticks/10000000;pos=$pos[$p];rel=$rel[$name]}
 }
 if(!$list){$list=@()}
 if($CheckLibrary){
  $matched=@($list | Where-Object {$_.eid -gt 0}).Count
  "$totalFiles,$(@($list).Count),$matched"
  return
 }
 [IO.File]::WriteAllText("$PSScriptRoot/work/library.tmp",(ConvertTo-Json -InputObject @($list) -Depth 6 -Compress),[Text.UTF8Encoding]::new($false))
 Move-Item work/library.tmp work/library.json -Force
 $list.Count
}finally{
 if($db){$db.Dispose()}
 Remove-Item -LiteralPath $copy,"$PSScriptRoot\work\snapshot-log.litedb" -ErrorAction SilentlyContinue
}

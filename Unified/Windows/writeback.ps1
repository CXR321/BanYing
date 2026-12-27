param([switch]$TestCopy,[switch]$IdleRestart)
$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
$config=Get-Content "$PSScriptRoot/work/config.json" -Encoding UTF8 -Raw | ConvertFrom-Json
$root=$config.player
$path=if($TestCopy){"$PSScriptRoot/work/inspect.litedb"}else{"$root/Cache/dandanplay.litedb"}
$queue=if($TestCopy){'work/test-write.json'}else{'work/write-queue.json'}
$items=@{}
$inputRows=Get-Content $queue -Raw -Encoding utf8 | ConvertFrom-Json
foreach($prop in $inputRows.PSObject.Properties){$items[$prop.Name]=$prop.Value}
$roots=if($config.libraries){$config.libraries}else{$config.library}
if(!(Test-Path -LiteralPath $path -PathType Leaf)){throw 'Missing database'}
Add-Type -Path "$root/LiteDB.dll"
$restart=$false
try{
if(!$TestCopy){
 if(!$config.writeback){throw 'Writeback disabled'}
 if($IdleRestart -and $config.idleRestart){
  $proc=@(Get-Process dandanplay -ErrorAction SilentlyContinue)
  $exe=Join-Path $root 'dandanplay.exe'
  if($proc.Count -ne 1 -or $proc[0].Path -ne $exe -or !$proc[0].MainWindowHandle.ToInt64()){throw 'No matching window'}
  if(!((Get-Content "$root/Config/AppearanceSettings.xml" -Raw -Encoding UTF8) -match '<ExitMode>Exit</ExitMode>')){throw 'Tray mode'}
  Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
public static class IdlePlayer {
 [DllImport("user32.dll")] static extern IntPtr GetForegroundWindow();
 [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr window, out uint process);
 [DllImport("user32.dll")] public static extern bool IsWindowEnabled(IntPtr window);
 public static uint Active(){uint pid;GetWindowThreadProcessId(GetForegroundWindow(),out pid);return pid;}
}
'@
  $web=([xml](Get-Content "$root/Config/WebHostSettings.xml" -Raw -Encoding UTF8)).DocumentElement
  $headers=@{}
  if($web.ApiToken){$headers.Authorization="Bearer $($web.ApiToken)"}
  $state=Invoke-RestMethod "http://127.0.0.1:$([int]$web.Port)/api/v1/current/video" -Headers $headers -MaximumRedirection 0 -TimeoutSec 3
  if($state.Playing -ne $false -or $state.Duration -ne 0 -or $state.Seekable -ne $false -or [IdlePlayer]::Active() -eq $proc[0].Id){throw 'Player in use'}
  # Only confirm known shutdown prompts in this player's own modal.
  Add-Type -AssemblyName UIAutomationClient,UIAutomationTypes
  $main=$proc[0].MainWindowHandle
  if(![IdlePlayer]::IsWindowEnabled($main) -or !$proc[0].CloseMainWindow()){throw 'Close deferred'}
  # Set the restart guard before the dialog can disappear during UI automation.
  $restart=$true
  for($attempt=0;$attempt -lt 30;$attempt++){
   if($proc[0].WaitForExit(150)){break}
   try{
   # WPF can leave the native parent enabled while showing an owned dialog.
   $win=[System.Windows.Automation.AutomationElement]::FromHandle($main)
   $dlg=$win.FindFirst([System.Windows.Automation.TreeScope]::Children,[System.Windows.Automation.PropertyCondition]::new([System.Windows.Automation.AutomationElement]::ControlTypeProperty,[System.Windows.Automation.ControlType]::Window))
   if(!$dlg -or $dlg.Current.ProcessId -ne $proc[0].Id){continue}
   $scope=[System.Windows.Automation.TreeScope]::Subtree
   $prompt='远程访问功能仍在工作中，关闭弹弹play后其他应用将无法访问此播放器的数据，是否继续？'
   $match=[System.Windows.Automation.PropertyCondition]::new([System.Windows.Automation.AutomationElement]::NameProperty,$prompt)
   if(!$dlg.FindFirst($scope,$match) -and $dlg.Current.Name -notmatch '^当前仍有[0-9]+个下载任务正在运行，是否继续关闭弹弹play？$'){continue}
   $buttons=$dlg.FindAll($scope,[System.Windows.Automation.PropertyCondition]::new([System.Windows.Automation.AutomationElement]::ControlTypeProperty,[System.Windows.Automation.ControlType]::Button))
   if($buttons.Count -ne 2){continue}
   $yes=@($buttons|Where-Object {$_.Current.Name -eq '是'})
   if($yes.Count -ne 1){continue}
   $yes[0].GetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern).Invoke()
   }catch{
    # A disappearing WPF window invalidates its automation elements.
    if($proc[0].HasExited){break}
   }
  }
  if(!$proc[0].WaitForExit(90000)){throw 'Close deferred'}
 }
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
  $allowed=$false
  foreach($dir in $roots){
   if($dir -and [IO.Path]::GetFullPath($p).StartsWith([IO.Path]::GetFullPath($dir).TrimEnd('\')+'\',[StringComparison]::OrdinalIgnoreCase)){$allowed=$true}
  }
  if(!$allowed -or ![IO.File]::Exists($p)){continue}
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
  # Update only a unique matching local series and regular episode, never infer progress from an episode number.
  if($r.sec/$r.total -ge .90 -and $x['EpisodeId'].AsInt64 -gt 0 -and $x['AnimeId'].AsInt32 -gt 0){
   $aid=$x['AnimeId'].AsInt32
   $eid=$x['EpisodeId'].AsInt64
   $series=$db.GetCollection('bangumihistories')
   $episodes=$db.GetCollection('bangumiepisodehistories')
   $a=@($series.FindAll()|Where-Object {$_['AnimeId'].AsInt32 -eq $aid})
   $b=@($episodes.FindAll()|Where-Object {$_['AnimeId'].AsInt32 -eq $aid})
   if($a.Count -eq 1 -and $b.Count -eq 1 -and $a[0]['UserId'].AsInt32 -eq $b[0]['UserId'].AsInt32){
    $ep=@($b[0]['Episodes'].AsArray|Where-Object {$_['EpisodeId'].AsInt64 -eq $eid -and $_['EpisodeNumber'].AsString -match '^\d+$'})
    if($ep.Count -eq 1){
     $prev=$ep[0]['LastWatched']
     $seen=$prev.IsDateTime -and $prev.AsDateTime.Year -gt 1970
     if(!$seen -or $prev.AsDateTime.ToUniversalTime() -lt $stamp){
      $ep[0]['LastWatched']=[LiteDB.BsonValue]::new($stamp)
      if(!$seen){
       $count=@($b[0]['Episodes'].AsArray|Where-Object {$_['EpisodeNumber'].AsString -match '^\d+$' -and $_['LastWatched'].IsDateTime -and $_['LastWatched'].AsDateTime.Year -gt 1970}).Count
       if($count -gt $a[0]['EpisodeWatched'].AsInt32){$a[0]['EpisodeWatched']=[LiteDB.BsonValue]::new([int]$count)}
      }
      if(!$a[0]['LastWatched'].IsDateTime -or $a[0]['LastWatched'].AsDateTime.ToUniversalTime() -lt $stamp){$a[0]['LastWatched']=[LiteDB.BsonValue]::new($stamp)}
      if(!$episodes.Update($b[0]) -or !$series.Update($a[0])){throw 'History update failed'}
     }
    }
   }
  }
  $result[$id]='written'
 }
 if(!$db.Commit()){throw 'Commit failed'}
}catch{[void]$db.Rollback();throw}finally{$db.Dispose()}
ConvertTo-Json -InputObject $result -Compress

}finally{
 if($restart -and !(Get-Process dandanplay -ErrorAction SilentlyContinue)){
  Start-Process -FilePath $exe -WorkingDirectory $root -WindowStyle Hidden
 }
}

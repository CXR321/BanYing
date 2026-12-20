param([string]$InputPath,[string]$OutputPath)
$ErrorActionPreference='Stop'

$job=Get-Content $InputPath -Raw -Encoding UTF8 | ConvertFrom-Json
$config=Get-Content "$PSScriptRoot/work/config.json" -Raw -Encoding UTF8 | ConvertFrom-Json
$base=$config.player
$cache = Join-Path $base 'Cache\ThirdPartyCommentCacheEntity'
[xml]$settings = Get-Content -LiteralPath (Join-Path $base 'Config\FilterSettings.xml') -Raw -Encoding UTF8
$keywords = @($settings.FilterSettings.OfficialKeywords.string | Where-Object { $_ })
$rules = @($settings.FilterSettings.OfficialFilter.FilterItem | Where-Object { $_.IsRegex -eq 'true' } | ForEach-Object { [regex]::new($_.'#text', [System.Text.RegularExpressions.RegexOptions]::IgnoreCase, [timespan]::FromMilliseconds(100)) })
[xml]$appearance=Get-Content "$base\Config\CommentAppearanceSettings.xml" -Raw -Encoding UTF8
$style=$appearance.DocumentElement
if($settings.FilterSettings.DisableOfficialFilter -eq "true"){$keywords=@();$rules=@()}

# Run keyword checks in compiled code. A PowerShell loop over millions of pairs
# can time out before a full episode reaches the headset.
Add-Type -TypeDefinition @'
using System;
using System.Text;
using System.Text.RegularExpressions;
public static class ScreenFilter {
 public static bool Block(string text, string[] words) {
  foreach(string word in words) if(text.IndexOf(word,StringComparison.OrdinalIgnoreCase)>=0)return true;
  return false;
 }
 public static string Key(string text) {
  string key=Regex.Replace(text.Normalize(NormalizationForm.FormKC).ToLowerInvariant(),@"[\s\p{P}\p{Cf}]+","");
  if(key.Length==0)return text.Trim();
  return Regex.Replace(key,@"([哈啊草笑？！!?~6w])\1+","$1");
 }
}
'@
$filter=$settings.FilterSettings
foreach($rule in $filter.CustomFilter.FilterItem){
 if(!$rule.'#text' -or $rule.Enabled -eq 'false'){continue}
 if($rule.IsRegex -eq 'true'){
  try{$rules+=[regex]::new($rule.'#text','IgnoreCase',[timespan]::FromMilliseconds(50))}catch{}
 }else{$keywords+=$rule.'#text'}
}
[string[]]$words=$keywords
$items=[Collections.Generic.List[object]]::new()
foreach($inputSource in $job){
 [xml]$data=Get-Content -LiteralPath $inputSource.file -Raw -Encoding UTF8
 foreach($c in $data.DocumentElement.ChildNodes){
  if($c.LocalName -eq 'd'){
   $p=$c.p.Split(',')
   if($p.Length -lt 4){continue}
   $time=$p[0];$mode=switch($p[1]){'4'{'Bottom'} '5'{'Top'} default{'Normal'}}
   $color=$p[3];$user=$null
  }elseif($c.LocalName -eq 'Comment'){
   $time=$c.Time;$mode=$c.Mode;$color=$c.Color;$user=$c.UserID
  }else{continue}
  $t=0.0
  if(![double]::TryParse($time,'Float',[Globalization.CultureInfo]::InvariantCulture,[ref]$t)){continue}
  $t+=$inputSource.shift
  $text=($c.InnerText -replace '[\r\n]+',' ').Trim()
  if(!$text -or !($t -ge 0 -and $t -lt 2147483) -or $filter."SysFilter$mode" -eq 'true'){continue}
  if($filter.SysFilterColor -eq 'true' -and [int]$color -ne 16777215){continue}
  if([ScreenFilter]::Block($text,$words)){continue}
  $blocked=$false
  foreach($rule in $rules){try{if($rule.IsMatch($text)){$blocked=$true;break}}catch{}}
  if($blocked){continue}
  if($filter.AllToNormal -eq 'true'){$mode='Normal'}
  $items.Add(@{Time=$t;Text=$text;Mode=$mode;Color=[int]$color;User=$user})
 }
}
$rows=[Collections.Generic.List[object]]::new()
$recent=@{};$users=@{};$burst=[Collections.Generic.Queue[double]]::new()
$limit=5
if($style.EnableTrimComment -eq 'true' -and [int]$style.TrimCommentPerSecond -gt 0){$limit=[int]$style.TrimCommentPerSecond}
$smart=$config.smartFilter -ne $false
if(!$smart -and $style.EnableTrimComment -ne 'true'){$limit=[int]::MaxValue}
$ordered=@($items|Sort-Object {$_.Time})
$left=0;$right=0
foreach($item in $ordered){
 $t=$item.Time
 while($burst.Count -and $t-$burst.Peek() -ge 1){$null=$burst.Dequeue()}
 if($burst.Count -ge $limit){continue}
 while($left -lt $ordered.Count -and $ordered[$left].Time -lt $t-4){$left++}
 while($right -lt $ordered.Count -and $ordered[$right].Time -le $t+4){$right++}
 if($smart -and $right-$left -gt 7){
  $key=[ScreenFilter]::Key($item.Text)
  if($recent.ContainsKey($key) -and $t-$recent[$key] -lt 8){continue}
  $uid=$item.User
  if($uid -and $uid -notin '0','00000000','-1'){
   if($users.ContainsKey($uid) -and $t-$users[$uid] -lt 1.5){continue}
   $users[$uid]=$t
  }
  $recent[$key]=$t
 }
 $burst.Enqueue($t)
 $rows.Add(@([int]($t*1000),$item.Mode,$item.Color,$item.Text))
}
$result=@{version=1;font=1.5*[double]$style.FontSize;opacity=[int]$style.Opacity;bottom=[int]$style.PreserveAreaPercent;duration=[int](1000*[double]$style.Duration);rows=$rows}
[IO.File]::WriteAllText($OutputPath,($result|ConvertTo-Json -Depth 5 -Compress),[Text.UTF8Encoding]::new($false))

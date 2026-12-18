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
$items = [Collections.Generic.List[object]]::new()
foreach ($inputSource in $job) {
    [xml]$data = Get-Content -LiteralPath $inputSource.file -Raw -Encoding UTF8
    foreach ($c in $data.DocumentElement.Comment) {
        $t = [double]::Parse($c.Time, [Globalization.CultureInfo]::InvariantCulture)
        $t += $inputSource.shift
        if ($t -lt 0) { continue }
        $text = $c.'#text'
        if (!$text) { continue }
        $blocked = $false
        foreach ($kw in $keywords) { if ($text.IndexOf($kw, [StringComparison]::OrdinalIgnoreCase) -ge 0) { $blocked = $true; break } }
        if (!$blocked) { foreach ($rule in $rules) { try { if ($rule.IsMatch($text)) { $blocked = $true; break } } catch {} } }
        if (!$blocked) { $items.Add([pscustomobject]@{ Time=$t; Text=$text; Mode=$c.Mode; Color=[int]$c.Color; Source=$key }) }
    }
}
$items = @($items | Sort-Object Time)
$rows=[Collections.Generic.List[object]]::new()
$last=-1
foreach($item in $items){
 $sec=[math]::Floor($item.Time)
 if($sec -ne $last){$last=$sec;$count=0}
 if($style.EnableTrimComment -eq 'true' -and $count -ge [int]$style.TrimCommentPerSecond){continue}
 $count++
 $rows.Add(@([int]($item.Time*1000),$item.Mode,$item.Color,($item.Text -replace '[\r\n]+',' ')))
}
$result=@{version=1;font=1.5*[double]$style.FontSize;opacity=[int]$style.Opacity;bottom=[int]$style.PreserveAreaPercent;duration=[int](1000*[double]$style.Duration);rows=$rows}
[IO.File]::WriteAllText($OutputPath,($result|ConvertTo-Json -Depth 5 -Compress),[Text.UTF8Encoding]::new($false))

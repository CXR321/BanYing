$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
Set-Location $PSScriptRoot
$tools="$env:ANDROID_HOME\build-tools\35.0.0"
$android="$env:ANDROID_HOME\platforms\android-35\android.jar"
New-Item work/assets,work/classes -ItemType Directory -Force | Out-Null
Copy-Item index.html work/assets/index.html -Force
if((Get-ChildItem work/assets -Force).Count -ne 1){throw "Unexpected APK assets"}
& "$env:JAVA_HOME\bin\javac.exe" -encoding UTF-8 -source 8 -target 8 -classpath $android -d work/classes Shelf.java Link.java Watch.java
& "$tools\d8.bat" --lib $android --min-api 28 --output work (Get-ChildItem work/classes -Filter *.class -Recurse).FullName
& "$tools\aapt.exe" package -f -M AndroidManifest.xml -I $android -S res -A work/assets -F work/base.apk
Push-Location work
try { & "$tools\aapt.exe" add base.apk classes.dex } finally { Pop-Location }
& "$tools\zipalign.exe" -f 4 work/base.apk work/aligned.apk
& "$tools\apksigner.bat" sign --ks "$env:BANYING_STORE" --ks-pass env:BANYING_PASSWORD --out Banying.apk work/aligned.apk
& "$tools\apksigner.bat" verify Banying.apk



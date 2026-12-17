param(
    [Parameter(Mandatory=$true)][int]$VersionCode,
    [Parameter(Mandatory=$true)][string]$VersionName,
    [Parameter(Mandatory=$true)][string]$Tag,
    [Parameter(Mandatory=$true)][string]$Changelog,
    [switch]$ForceUpdate
)

$ErrorActionPreference = "Stop"
$Owner = "caothuspam2010-design"
$Repo = "GetoutTV-Android4.4"
$Root = $PSScriptRoot
$ApkFileName = "GetOutTV-$Tag-Android4.4.apk"

# 1. Update app/build.gradle & activity_main.xml version badge
$gradlePath = Join-Path $Root "app\build.gradle"
$gradle = Get-Content $gradlePath -Raw -Encoding UTF8
$gradle = [regex]::Replace($gradle, 'versionCode\s+\d+', "versionCode $VersionCode")
$gradle = [regex]::Replace($gradle, 'versionName\s+"[^"]+"', "versionName `"$VersionName`"")
Set-Content -Path $gradlePath -Value $gradle -Encoding UTF8 -NoNewline

$shortTag = ($Tag.TrimStart('v') -replace '^(\d+\.\d+).*$', '$1')
$layoutPath = Join-Path $Root "app\src\main\res\layout\activity_main.xml"
$layout = Get-Content $layoutPath -Raw -Encoding UTF8
$layout = [regex]::Replace($layout, 'android:text="v[0-9.]+"', "android:text=`"v$shortTag`"")
Set-Content -Path $layoutPath -Value $layout -Encoding UTF8 -NoNewline

# 2. Run Unit Tests & Build signed release APK
Push-Location $Root
try {
    & .\gradlew.bat testDebugUnitTest assembleRelease --no-daemon
    if ($LASTEXITCODE -ne 0) { throw "Gradle test/build failed" }

    $builtApk = Join-Path $Root "app\build\outputs\apk\release\app-release.apk"
    $parentDir = Split-Path $Root -Parent
    $exportedApk = Join-Path $parentDir $ApkFileName
    Copy-Item -Path $builtApk -Destination $exportedApk -Force
    Copy-Item -Path $builtApk -Destination (Join-Path $parentDir "GetOutTV-Android4.4.apk") -Force

    # 3. Compute SHA-256 digest & update version.json
    $sha256 = (Get-FileHash -Path $exportedApk -Algorithm SHA256).Hash.ToLowerInvariant()
    $apkUrl = "https://github.com/$Owner/$Repo/releases/download/$Tag/$ApkFileName"
    $verObj = [ordered]@{
        versionCode = $VersionCode
        versionName = $VersionName
        apkUrl      = $apkUrl
        sha256      = $sha256
        changelog   = $Changelog
        forceUpdate = [bool]$ForceUpdate
    }
    $verJson = $verObj | ConvertTo-Json -Depth 4
    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    [System.IO.File]::WriteAllText((Join-Path $Root "version.json"), $verJson + "`n", $utf8NoBom)

    # 4. Commit & push main
    git add app/build.gradle app/src/main/res/layout/activity_main.xml version.json sources.json
    git commit -m "Release $Tag (versionCode $VersionCode)"
    git push origin main

    # 5. Create GitHub Release & upload APK via Git Credential Manager token
    $credLines = "protocol=https`nhost=github.com`n`n" | git credential fill
    $token = ($credLines | Where-Object { $_ -like "password=*" } | Select-Object -First 1) -replace "^password=", ""
    if (-not $token) { throw "Missing GitHub credentials in Git Credential Manager" }

    $headers = @{
        Authorization = "Bearer $token"
        Accept        = "application/vnd.github+json"
        "User-Agent"  = "GetoutTV-ReleaseScript"
    }
    $relBody = @{
        tag_name         = $Tag
        target_commitish = "main"
        name             = "Getout TV $Tag (Android 4.4+)"
        body             = "$Changelog`n`nSHA-256: ``$sha256``"
        draft            = $false
        prerelease       = $false
    } | ConvertTo-Json -Depth 4

    $rel = Invoke-RestMethod -Method Post -Uri "https://api.github.com/repos/$Owner/$Repo/releases" `
        -Headers $headers -ContentType "application/json; charset=utf-8" -Body ([System.Text.Encoding]::UTF8.GetBytes($relBody))

    $uploadBase = ($rel.upload_url -replace '\{\?name,label\}$', '')
    $uploadUrl = $uploadBase + "?name=" + [uri]::EscapeDataString($ApkFileName)
    $uploadHeaders = @{
        Authorization  = "Bearer $token"
        "Content-Type" = "application/vnd.android.package-archive"
        "User-Agent"   = "GetoutTV-ReleaseScript"
    }
    Invoke-RestMethod -Method Post -Uri $uploadUrl -Headers $uploadHeaders -InFile $exportedApk | Out-Null

    Write-Output "Published $Tag successfully! Release URL: $($rel.html_url)"
    Write-Output "APK URL: $apkUrl"
    Write-Output "SHA-256: $sha256"
} finally {
    Pop-Location
}

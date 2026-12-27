<#
  送气助手 · release 正式版一键构建 + 装机
  ------------------------------------------------------------------
  用法（在工程根目录 F:\Git Project\shuqi-android 下执行）：
    .\build-release.ps1                 # 打 release APK；若连着一台设备就装上
    .\build-release.ps1 -NoInstall      # 只打包，不装机
    .\build-release.ps1 -Serial UO9L8DV4YXZPJ7IV   # 多台设备时指定装哪台

  产物：app\build\outputs\apk\release\app-release.apk
  签名：keystore.properties 里的固定签名（没配则退回 debug 签名，只能自测不能外发）
#>
[CmdletBinding()]
param(
    [switch]$NoInstall,
    [string]$Serial
)

$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
Set-Location $root

$apkPath = Join-Path $root 'app\build\outputs\apk\release\app-release.apk'
$pkg     = 'cn.zhangheng.shuqi'

function Step($msg) { Write-Host "`n== $msg ==" -ForegroundColor Cyan }

# ---------- 1. 工具链环境 ----------
Step '检查构建环境'
# 取一个可用 java 的大版本号；AGP 要求 17 以上，系统里常见的 jdk8 会直接把 gradle 打挂
function Get-JavaMajor($javaHome) {
    $exe = Join-Path $javaHome 'bin\java.exe'
    if (-not (Test-Path $exe)) { return 0 }
    $first = (& $exe -version 2>&1 | Select-Object -First 1) -as [string]
    if ($first -match '"(\d+)\.?') {
        $m = [int]$Matches[1]
        if ($m -eq 1 -and $first -match '"1\.(\d+)') { return [int]$Matches[1] }
        return $m
    }
    return 0
}

$jbrCandidates = @(
    'E:\Program Files\Android\Android Studio\jbr',
    'C:\Program Files\Android\Android Studio\jbr'
)
if (-not $env:JAVA_HOME -or (Get-JavaMajor $env:JAVA_HOME) -lt 17) {
    $old = if ($env:JAVA_HOME) { "$env:JAVA_HOME (java $(Get-JavaMajor $env:JAVA_HOME))" } else { '未设置' }
    $env:JAVA_HOME = $jbrCandidates | Where-Object { (Get-JavaMajor $_) -ge 17 } | Select-Object -First 1
    if (-not $env:JAVA_HOME) { throw "找不到 JDK 17+：当前 JAVA_HOME=$old，请设置 JAVA_HOME 或确认 Android Studio 的 jbr 目录存在" }
    Write-Host "JAVA_HOME 原为 $old，改用 $env:JAVA_HOME (java $(Get-JavaMajor $env:JAVA_HOME))" -ForegroundColor Yellow
}
Write-Host "JAVA_HOME = $env:JAVA_HOME (java $(Get-JavaMajor $env:JAVA_HOME))"

if (-not $env:GRADLE_USER_HOME) { $env:GRADLE_USER_HOME = Join-Path $env:USERPROFILE '.gradle' }

$signProps = Join-Path $root 'keystore.properties'
$signReady = Test-Path $signProps
if (-not $signReady) {
    Write-Host '[警告] 缺少 keystore.properties：本次 release 会退回 debug 签名，不能分享给别人装' -ForegroundColor Yellow
} else {
    Write-Host '签名：固定 release 签名已配置'
}

# ---------- 2. 版本号 ----------
$gradleText = Get-Content (Join-Path $root 'app\build.gradle.kts') -Raw
$versionName = if ($gradleText -match 'versionName\s*=\s*"([^"]+)"') { $Matches[1] } else { '?' }
$versionCode = if ($gradleText -match 'versionCode\s*=\s*(\d+)')      { $Matches[1] } else { '?' }

# ---------- 3. 构建 ----------
Step "构建 release：v$versionName ($versionCode)"
$logFile = Join-Path $root 'build\release-build.log'
New-Item -ItemType Directory -Force -Path (Split-Path $logFile) | Out-Null
& (Join-Path $root 'gradlew.bat') assembleRelease --console=plain 2>&1 | Tee-Object -FilePath $logFile | Out-Host
if ($LASTEXITCODE -ne 0) {
    Write-Host "`n构建失败，关键信息：" -ForegroundColor Red
    Select-String -Path $logFile -Pattern 'FAILURE|What went wrong|ERROR:|^e: ' -Context 0,3 |
        Select-Object -First 6 | ForEach-Object { Write-Host $_.Line -ForegroundColor Red; $_.Context.PostContext | ForEach-Object { Write-Host $_ } }
    Write-Host "完整日志：$logFile" -ForegroundColor Yellow
    throw "构建失败（gradle exit $LASTEXITCODE）"
}
if (-not (Test-Path $apkPath)) { throw "没找到产物：$apkPath" }

$apk = Get-Item $apkPath
Step '构建成功'
Write-Host ('APK   : {0}' -f $apk.FullName) -ForegroundColor Green
Write-Host ('版本  : v{0} ({1})' -f $versionName, $versionCode)
Write-Host ('大小  : {0:N1} MB' -f ($apk.Length / 1MB))
Write-Host ('时间  : {0}' -f $apk.LastWriteTime)
Write-Host ('SHA256: {0}' -f (Get-FileHash $apk.FullName -Algorithm SHA256).Hash)

# ---------- 4. 签名校验（有 apksigner 就查一下证书指纹） ----------
function Find-BuildTool($exe) {
    foreach ($sdk in @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, 'E:\Users\Administrator\AppData\Local\Android\SDK', (Join-Path $env:LOCALAPPDATA 'Android\Sdk'))) {
        if (-not $sdk) { continue }
        $bt = Join-Path $sdk 'build-tools'
        if (-not (Test-Path $bt)) { continue }
        $hit = Get-ChildItem $bt -Directory | Sort-Object Name -Descending |
               ForEach-Object { Join-Path $_.FullName $exe } | Where-Object { Test-Path $_ } | Select-Object -First 1
        if ($hit) { return $hit }
    }
    return $null
}
$apksigner = Find-BuildTool 'apksigner.bat'
if ($apksigner) {
    $line = (& $apksigner verify --print-certs $apk.FullName 2>$null |
             Select-String -Pattern 'SHA-1.*digest' | Select-Object -First 1)
    if ($line) {
        $hex = (($line.Line -split ':', 2)[1]).Trim().ToUpper()
        if ($hex -match '^[0-9A-F]{40}$') { $hex = (($hex -split '(?<=\G..)' | Where-Object { $_ }) -join ':') }
        Write-Host "签名SHA1: $hex"
        if ($hex -ne '61:CE:B6:B3:BF:A2:99:7A:3B:65:50:90:94:AB:66:47:56:B0:7C:52') {
            Write-Host '[警告] 签名指纹和高德控制台登记的那把不一致：地图、定位可能不可用' -ForegroundColor Yellow
        }
    }
} else {
    Write-Host '（没找到 apksigner，跳过签名校验）' -ForegroundColor DarkGray
}

# ---------- 5. 装机 ----------
if ($NoInstall) { Step '已跳过装机（-NoInstall）'; return }

function Find-Adb {
    foreach ($sdk in @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, 'E:\Users\Administrator\AppData\Local\Android\SDK', (Join-Path $env:LOCALAPPDATA 'Android\Sdk'))) {
        if (-not $sdk) { continue }
        $p = Join-Path $sdk 'platform-tools\adb.exe'
        if (Test-Path $p) { return $p }
    }
    $c = Get-Command adb -ErrorAction SilentlyContinue
    if ($c) { return $c.Source }
    return $null
}

Step '检查设备'
$adb = Find-Adb
if (-not $adb) { Write-Host '没找到 adb，跳过装机' -ForegroundColor Yellow; return }
Write-Host "adb = $adb"

$devices = & $adb devices | Select-String -Pattern '^(\S+)\s+device$' | ForEach-Object { $_.Matches[0].Groups[1].Value }
if (-not $devices) {
    Write-Host '没有检测到已连接的设备，跳过装机（接上手机开 USB 调试后重跑即可）' -ForegroundColor Yellow
    return
}

$target = if ($Serial) {
    if ($devices -notcontains $Serial) { throw "设备 $Serial 不在已连接列表：$($devices -join ', ')" }
    $Serial
} elseif ($devices.Count -eq 1) {
    $devices[0]
} else {
    Write-Host "检测到多台设备：$($devices -join ', ')" -ForegroundColor Yellow
    throw '请用 -Serial 指定要装到哪一台'
}

Write-Host "目标设备：$target"
Step '安装 APK'
$installOut = (& $adb -s $target install -r $apk.FullName) 2>&1
if ($LASTEXITCODE -ne 0 -and ($installOut -join ' ') -match 'VERSION_DOWNGRADE') {
    Write-Host '手机上已有更高 versionCode 的版本，改用覆盖降级安装' -ForegroundColor Yellow
    $installOut = (& $adb -s $target install -r -d $apk.FullName) 2>&1
}
$installOut | ForEach-Object { Write-Host $_ }
if ($LASTEXITCODE -ne 0) { throw "安装失败（adb exit $LASTEXITCODE）：签名不一致请先卸载旧版，或用同一把 keystore 重打" }

$installed = (& $adb -s $target shell dumpsys package $pkg | Select-String -Pattern 'versionName=' | Select-Object -First 1)
Write-Host "已安装：$($installed.Line.Trim())" -ForegroundColor Green

& $adb -s $target shell monkey -p $pkg -c android.intent.category.LAUNCHER 1 > $null 2>&1
Write-Host '已启动 App' -ForegroundColor Green

<#
  送气助手 · release 正式版一键构建 + 装机
  ------------------------------------------------------------------
  用法（工程根目录）：
    .\build-release.ps1                    # 打 release APK；连着一台设备就装上并启动
    .\build-release.ps1 -NoInstall         # 只打包，不装机
    .\build-release.ps1 -Serial UO9L8DV4YXZPJ7IV   # 多台设备时指定装哪台
    或者直接双击 build-release.bat

  兼容 Windows PowerShell 5.1 与 PowerShell 7。
  产物：app\build\outputs\apk\release\app-release.apk
#>
[CmdletBinding()]
param(
    [switch]$NoInstall,
    [string]$Serial
)

$ErrorActionPreference = 'Continue'
$root    = $PSScriptRoot
$apkPath = Join-Path $root 'app\build\outputs\apk\release\app-release.apk'
$pkg     = 'cn.zhangheng.shuqi'
Set-Location -LiteralPath $root

function Step([string]$msg) { Write-Host "`n== $msg ==" -ForegroundColor Cyan }
function Die([string]$msg)  { Write-Host "`n[X] $msg" -ForegroundColor Red; exit 1 }

# 调本地程序统一走这里：stdout/stderr 都当普通文本收，不受 ErrorActionPreference 干扰
# （PowerShell 5.1 里 java -version 走 stderr，直接调会被当成终止错误）
function Invoke-Native {
    param([string]$Exe, [string[]]$Arguments = @())
    $prev = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $lines = & $Exe @Arguments 2>&1 | ForEach-Object { "$_" }
        $code  = $LASTEXITCODE
    } catch {
        $lines = @("$_")
        $code  = 1
    } finally {
        $ErrorActionPreference = $prev
    }
    [pscustomobject]@{ ExitCode = $code; Out = @($lines) }
}

# ---------- 1. JDK ----------
function Get-JavaMajor([string]$javaHome) {
    if (-not $javaHome) { return 0 }
    $exe = Join-Path $javaHome 'bin\java.exe'
    if (-not (Test-Path -LiteralPath $exe)) { return 0 }
    $r = Invoke-Native $exe @('-version')
    $first = "$($r.Out | Select-Object -First 1)"
    if ($first -match '"(\d+)\.?') {
        $m = [int]$Matches[1]
        if ($m -eq 1 -and $first -match '"1\.(\d+)') { return [int]$Matches[1] }
        return $m
    }
    return 0
}

Step '检查构建环境'
$jbrCandidates = @(
    'E:\Program Files\Android\Android Studio\jbr',
    'C:\Program Files\Android\Android Studio\jbr'
)
if (-not $env:JAVA_HOME -or (Get-JavaMajor $env:JAVA_HOME) -lt 17) {
    $old = if ($env:JAVA_HOME) { "$env:JAVA_HOME (java $(Get-JavaMajor $env:JAVA_HOME))" } else { '未设置' }
    foreach ($j in $jbrCandidates) {
        if ((Get-JavaMajor $j) -ge 17) { $env:JAVA_HOME = $j; break }
    }
    if (-not $env:JAVA_HOME -or (Get-JavaMajor $env:JAVA_HOME) -lt 17) {
        Die "找不到 JDK 17+：当前 JAVA_HOME=$old；请设置 JAVA_HOME，或确认 Android Studio 的 jbr 目录"
    }
    Write-Host "JAVA_HOME 原为 $old，改用 $env:JAVA_HOME (java $(Get-JavaMajor $env:JAVA_HOME))" -ForegroundColor Yellow
}
Write-Host "JAVA_HOME = $env:JAVA_HOME (java $(Get-JavaMajor $env:JAVA_HOME))"

if (-not $env:GRADLE_USER_HOME) { $env:GRADLE_USER_HOME = Join-Path $env:USERPROFILE '.gradle' }

$signProps = Join-Path $root 'keystore.properties'
if (Test-Path -LiteralPath $signProps) {
    Write-Host '签名：固定 release 签名已配置'
} else {
    Write-Host '[警告] 缺少 keystore.properties：本次 release 会退回 debug 签名，不能分享给别人装' -ForegroundColor Yellow
}

# ---------- 2. 版本号 ----------
$gradleText  = Get-Content -LiteralPath (Join-Path $root 'app\build.gradle.kts') -Raw
$versionName = if ($gradleText -match 'versionName\s*=\s*"([^"]+)"') { $Matches[1] } else { '?' }
$versionCode = if ($gradleText -match 'versionCode\s*=\s*(\d+)')      { $Matches[1] } else { '?' }

# ---------- 3. 构建 ----------
Step "构建 release：v$versionName ($versionCode)"
$logFile = Join-Path $root 'build\release-build.log'
New-Item -ItemType Directory -Force -Path (Split-Path -LiteralPath $logFile) | Out-Null
& (Join-Path $root 'gradlew.bat') assembleRelease --console=plain 2>&1 |
    Tee-Object -FilePath $logFile | Out-Host
$buildCode = $LASTEXITCODE
if ($buildCode -ne 0) {
    Write-Host "`n构建失败，关键信息：" -ForegroundColor Red
    Select-String -Path $logFile -Pattern 'FAILURE|What went wrong|ERROR:|^e: ' -Context 0,3 |
        Select-Object -First 6 | ForEach-Object {
            Write-Host $_.Line -ForegroundColor Red
            $_.Context.PostContext | ForEach-Object { Write-Host $_ }
        }
    Write-Host "完整日志：$logFile" -ForegroundColor Yellow
    Die "构建失败（gradle exit $buildCode）"
}
if (-not (Test-Path -LiteralPath $apkPath)) { Die "构建结束但没找到产物：$apkPath" }

$apk = Get-Item -LiteralPath $apkPath
Step '构建成功'
Write-Host ('APK   : {0}' -f $apk.FullName) -ForegroundColor Green
Write-Host ('版本  : v{0} ({1})' -f $versionName, $versionCode)
Write-Host ('大小  : {0:N1} MB' -f ($apk.Length / 1MB))
Write-Host ('时间  : {0}' -f $apk.LastWriteTime)
Write-Host ('SHA256: {0}' -f (Get-FileHash -LiteralPath $apk.FullName -Algorithm SHA256).Hash)

# ---------- 4. 签名校验 ----------
$sdkRoots = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT,
              'E:\Users\Administrator\AppData\Local\Android\SDK',
              (Join-Path $env:LOCALAPPDATA 'Android\Sdk')) | Where-Object { $_ }

function Find-SdkTool([string]$relative) {
    foreach ($sdk in $sdkRoots) {
        $full = Join-Path $sdk $relative
        if (Test-Path -LiteralPath $full) { return $full }
    }
    return $null
}
function Find-BuildTool([string]$exe) {
    foreach ($sdk in $sdkRoots) {
        $bt = Join-Path $sdk 'build-tools'
        if (-not (Test-Path -LiteralPath $bt)) { continue }
        $hit = Get-ChildItem -LiteralPath $bt -Directory | Sort-Object Name -Descending |
               ForEach-Object { Join-Path $_.FullName $exe } |
               Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
        if ($hit) { return $hit }
    }
    return $null
}

$apksigner = Find-BuildTool 'apksigner.bat'
if ($apksigner) {
    $r    = Invoke-Native $apksigner @('verify', '--print-certs', $apk.FullName)
    $line = $r.Out | Select-String -Pattern 'SHA-1.*digest' | Select-Object -First 1
    if ($line) {
        $hex = ("$line" -split ':', 2)[1].Trim().ToUpper()
        if ($hex -match '^[0-9A-F]{40}$') { $hex = $hex -replace '(..)(?!$)', '$1:' }
        Write-Host "签名SHA1: $hex"
        if ($hex -ne '61:CE:B6:B3:BF:A2:99:7A:3B:65:50:90:94:AB:66:47:56:B0:7C:52') {
            Write-Host '[警告] 签名指纹和高德控制台登记的不一致：地图、定位可能不可用' -ForegroundColor Yellow
        }
    }
} else {
    Write-Host '（没找到 apksigner，跳过签名校验）' -ForegroundColor DarkGray
}

# ---------- 5. 装机 ----------
if ($NoInstall) { Step '已跳过装机（-NoInstall）'; exit 0 }

Step '检查设备'
$adb = Find-SdkTool 'platform-tools\adb.exe'
if (-not $adb) {
    $cmd = Get-Command adb -ErrorAction SilentlyContinue
    if ($cmd) { $adb = $cmd.Source }
}
if (-not $adb) {
    Write-Host '没找到 adb，跳过装机（也可以手动 adb install -r 上面那个 APK）' -ForegroundColor Yellow
    exit 0
}
Write-Host "adb = $adb"

$r = Invoke-Native $adb @('devices')
$devices = @($r.Out | Select-String -Pattern '^(\S+)\s+device$' | ForEach-Object { $_.Matches[0].Groups[1].Value })
if ($devices.Count -eq 0) {
    Write-Host '没有检测到已连接的设备，跳过装机（手机插 USB、开 USB 调试后重跑即可）' -ForegroundColor Yellow
    exit 0
}

if ($Serial) {
    if ($devices -notcontains $Serial) { Die "设备 $Serial 不在已连接列表：$($devices -join ', ')" }
    $target = $Serial
} elseif ($devices.Count -eq 1) {
    $target = $devices[0]
} else {
    Write-Host "检测到多台设备：$($devices -join ', ')" -ForegroundColor Yellow
    Die '请用 -Serial 指定要装到哪一台'
}

Write-Host "目标设备：$target"
Step '安装 APK'
$r = Invoke-Native $adb @('-s', $target, 'install', '-r', $apk.FullName)
if ($r.ExitCode -ne 0 -and (($r.Out -join ' ') -match 'VERSION_DOWNGRADE')) {
    Write-Host '手机上已有更高 versionCode 的版本，改用覆盖降级安装' -ForegroundColor Yellow
    $r = Invoke-Native $adb @('-s', $target, 'install', '-r', '-d', $apk.FullName)
}
$r.Out | ForEach-Object { Write-Host $_ }
if ($r.ExitCode -ne 0) {
    Die "安装失败（adb exit $($r.ExitCode)）：签名不一致请先卸载旧版，或用同一把 keystore 重打"
}

$p = Invoke-Native $adb @('-s', $target, 'shell', 'dumpsys', 'package', $pkg)
$ver = $p.Out | Select-String -Pattern 'versionName=' | Select-Object -First 1
if ($ver) { Write-Host "已安装：$("$ver".Trim())" -ForegroundColor Green }

Invoke-Native $adb @('-s', $target, 'shell', 'monkey', '-p', $pkg, '-c', 'android.intent.category.LAUNCHER', '1') | Out-Null
Write-Host '已启动 App' -ForegroundColor Green

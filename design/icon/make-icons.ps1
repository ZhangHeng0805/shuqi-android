# 生成送气助手 App 图标（纯 PowerShell + System.Drawing）
Add-Type -AssemblyName System.Drawing
Add-Type -AssemblyName System.Drawing.Common -ErrorAction SilentlyContinue

$ErrorActionPreference = "Stop"

function New-Bmp([int]$w, [int]$h) {
    $b = New-Object System.Drawing.Bitmap($w, $h, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    return $b
}

function Get-BBox($bmp) {
    $w = $bmp.Width; $h = $bmp.Height
    $r = New-Object System.Drawing.Rectangle(0, 0, $w, $h)
    $d = $bmp.LockBits($r, [System.Drawing.Imaging.ImageLockMode]::ReadOnly, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $len = $d.Stride * $h
    $buf = New-Object byte[] $len
    [System.Runtime.InteropServices.Marshal]::Copy($d.Scan0, $buf, 0, $len)
    $bmp.UnlockBits($d)
    $minX = $w; $minY = $h; $maxX = -1; $maxY = -1
    for ($y = 0; $y -lt $h; $y++) {
        $row = $y * $d.Stride
        for ($x = 0; $x -lt $w; $x++) {
            if ($buf[$row + $x * 4 + 3] -gt 16) {
                if ($x -lt $minX) { $minX = $x }
                if ($x -gt $maxX) { $maxX = $x }
                if ($y -lt $minY) { $minY = $y }
                if ($y -gt $maxY) { $maxY = $y }
            }
        }
    }
    if ($maxX -lt 0) { return $null }
    return New-Object System.Drawing.Rectangle($minX, $minY, ($maxX - $minX + 1), ($maxY - $minY + 1))
}

function Resize-Bmp($src, [int]$w, [int]$h) {
    $b = New-Bmp $w $h
    $g = [System.Drawing.Graphics]::FromImage($b)
    $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
    $g.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $g.DrawImage($src, 0, 0, $w, $h)
    $g.Dispose()
    return $b
}

function Draw-Fit($g, $art, [single]$bx, [single]$by, [single]$bw, [single]$bh) {
    $scale = [Math]::Min($bw / $art.Width, $bh / $art.Height)
    $w = $art.Width * $scale; $h = $art.Height * $scale
    $x = $bx + ($bw - $w) / 2; $y = $by + ($bh - $h) / 2
    $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
    $g.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $g.DrawImage($art, [single]$x, [single]$y, [single]$w, [single]$h)
}

function New-RoundPath([System.Drawing.RectangleF]$r, [single]$rad) {
    $p = New-Object System.Drawing.Drawing2D.GraphicsPath
    $d = $rad * 2
    $p.AddArc($r.X, $r.Y, $d, $d, 180, 90)
    $p.AddArc(($r.Right - $d), $r.Y, $d, $d, 270, 90)
    $p.AddArc(($r.Right - $d), ($r.Bottom - $d), $d, $d, 0, 90)
    $p.AddArc($r.X, ($r.Bottom - $d), $d, $d, 90, 90)
    $p.CloseFigure()
    return $p
}

function New-Tile($art, [int]$size, [bool]$circle, [single]$artRatio) {
    $bmp = New-Bmp $size $size
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.Clear([System.Drawing.Color]::Transparent)
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $full = New-Object System.Drawing.RectangleF(0, 0, [single]$size, [single]$size)
    if ($circle) {
        $path = New-Object System.Drawing.Drawing2D.GraphicsPath
        $path.AddEllipse($full)
    } else {
        $path = New-RoundPath $full ([single]($size * 0.225))
    }
    $c1 = [System.Drawing.ColorTranslator]::FromHtml("#4F8BF7")
    $c2 = [System.Drawing.ColorTranslator]::FromHtml("#1B4FD6")
    $brush = New-Object System.Drawing.Drawing2D.LinearGradientBrush(
        (New-Object System.Drawing.PointF(0, 0)),
        (New-Object System.Drawing.PointF([single]$size, [single]$size)), $c1, $c2)
    $g.FillPath($brush, $path)
    $brush.Dispose()

    # 顶部柔光
    $g.SetClip($path)
    $glowRect = New-Object System.Drawing.RectangleF(
        [single](-$size * 0.25), [single](-$size * 0.75), [single]($size * 1.5), [single]($size * 1.1))
    $w1 = [System.Drawing.Color]::FromArgb(0, 255, 255, 255)
    $w2 = [System.Drawing.Color]::FromArgb(60, 255, 255, 255)
    $glow = New-Object System.Drawing.Drawing2D.LinearGradientBrush($glowRect, $w2, $w1, 90.0)
    $g.FillRectangle($glow, $glowRect)
    $glow.Dispose()
    $g.ResetClip()

    $inner = $size * $artRatio
    Draw-Fit $g $art ([single](($size - $inner) / 2)) ([single](($size - $inner) / 2)) ([single]$inner) ([single]$inner)
    $g.Dispose()
    $path.Dispose()
    return $bmp
}

function New-Foreground($art, [int]$size, [single]$artRatio) {
    $bmp = New-Bmp $size $size
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.Clear([System.Drawing.Color]::Transparent)
    $inner = $size * $artRatio
    Draw-Fit $g $art ([single](($size - $inner) / 2)) ([single](($size - $inner) / 2)) ([single]$inner) ([single]$inner)
    $g.Dispose()
    return $bmp
}

$root = "F:\Git Project\shuqi-android"
$design = Join-Path $root "design\icon"
$res = Join-Path $root "app\src\main\res"

$src = [System.Drawing.Bitmap]::FromFile((Join-Path $design "bottle-src.png"))
# 先缩到 384 找边界，再按比例裁原图，避免百万次取像素
$small = Resize-Bmp $src 384 384
$bb = Get-BBox $small
$small.Dispose()
$k = $src.Width / 384.0
$cropRect = New-Object System.Drawing.Rectangle(
    [int]($bb.X * $k), [int]($bb.Y * $k), [int]($bb.Width * $k), [int]($bb.Height * $k))
$art = $src.Clone($cropRect, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
$src.Dispose()
$art.Save((Join-Path $design "bottle-art.png"), [System.Drawing.Imaging.ImageFormat]::Png)
"art: $($art.Width)x$($art.Height)"

# 各密度
$dens = @{ "mdpi" = 48; "hdpi" = 72; "xhdpi" = 96; "xxhdpi" = 144; "xxxhdpi" = 192 }
foreach ($k2 in $dens.Keys) {
    $dir = Join-Path $res ("mipmap-" + $k2)
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
    $s = $dens[$k2]
    $sq = New-Tile $art $s $false 0.70
    $sq.Save((Join-Path $dir "ic_launcher.png"), [System.Drawing.Imaging.ImageFormat]::Png); $sq.Dispose()
    $rd = New-Tile $art $s $true 0.70
    $rd.Save((Join-Path $dir "ic_launcher_round.png"), [System.Drawing.Imaging.ImageFormat]::Png); $rd.Dispose()
    $fg = New-Foreground $art ([int]($s / 48.0 * 108)) 0.56
    $fg.Save((Join-Path $dir "ic_launcher_foreground.png"), [System.Drawing.Imaging.ImageFormat]::Png); $fg.Dispose()
    "mipmap-$k2 ok"
}

# 大图
$big = New-Tile $art 1024 $false 0.70
$big.Save((Join-Path $design "ic_launcher_1024.png"), [System.Drawing.Imaging.ImageFormat]::Png); $big.Dispose()
$bigr = New-Tile $art 1024 $true 0.70
$bigr.Save((Join-Path $design "ic_launcher_round_1024.png"), [System.Drawing.Imaging.ImageFormat]::Png); $bigr.Dispose()

# 设计稿
$W = 1200; $H = 1720
$sheet = New-Bmp $W $H
$g = [System.Drawing.Graphics]::FromImage($sheet)
$g.Clear([System.Drawing.Color]::White)
$g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
$g.TextRenderingHint = [System.Drawing.Text.TextRenderingHint]::ClearTypeGridFit

$topRect = New-Object System.Drawing.RectangleF(0, 0, [single]$W, [single]980)
$bg1 = [System.Drawing.ColorTranslator]::FromHtml("#F3F7FF")
$bg2 = [System.Drawing.Color]::White
$bgB = New-Object System.Drawing.Drawing2D.LinearGradientBrush($topRect, $bg1, $bg2, 90.0)
$g.FillRectangle($bgB, $topRect); $bgB.Dispose()

$icon = New-Tile $art 460 $false 0.70
$g.DrawImage($icon, [int]((($W - 460) / 2)), 150)
$icon.Dispose()
$iconR = New-Tile $art 200 $true 0.70
$g.DrawImage($iconR, [int]((($W - 200) / 2)), 650)
$iconR.Dispose()

$fam = "Microsoft YaHei"
function Draw-Text($g, $text, [single]$size, $color, [single]$y, [bool]$bold) {
    Draw-TextAt $g $text $size $color 600 $y $bold
}

function Draw-TextAt($g, $text, [single]$size, $color, [single]$centerX, [single]$y, [bool]$bold) {
    $style = if ($bold) { [System.Drawing.FontStyle]::Bold } else { [System.Drawing.FontStyle]::Regular }
    $f = New-Object System.Drawing.Font("Microsoft YaHei", $size, $style, [System.Drawing.GraphicsUnit]::Pixel)
    $b = New-Object System.Drawing.SolidBrush($color)
    $sz = $g.MeasureString($text, $f)
    $g.DrawString($text, $f, $b, [single]($centerX - $sz.Width / 2), $y)
    $f.Dispose(); $b.Dispose()
}

Draw-Text $g "送气助手" 64 ([System.Drawing.ColorTranslator]::FromHtml("#111827")) 890 $true
Draw-Text $g "作者：星曦向荣" 36 ([System.Drawing.ColorTranslator]::FromHtml("#2563EB")) 980 $false
Draw-Text $g "邮箱：zhangheng_0805@163.com" 28 ([System.Drawing.ColorTranslator]::FromHtml("#6B7280")) 1035 $false

# 色卡
$hexes = @("#2563EB", "#1B4FD6", "#60A5FA", "#F97316", "#FFFFFF")
$cw = 180; $gap = 24
$totalW = $hexes.Count * $cw + ($hexes.Count - 1) * $gap
$cx = [int]((($W - $totalW) / 2))
for ($i = 0; $i -lt $hexes.Count; $i++) {
    $r = New-Object System.Drawing.RectangleF([single]($cx + $i * ($cw + $gap)), [single]1120, [single]$cw, [single]150)
    $p = New-RoundPath $r ([single]20)
    $b = New-Object System.Drawing.SolidBrush([System.Drawing.ColorTranslator]::FromHtml($hexes[$i]))
    $g.FillPath($b, $p); $b.Dispose()
    $pen = New-Object System.Drawing.Pen([System.Drawing.ColorTranslator]::FromHtml("#E5E7EB"), 2)
    $g.DrawPath($pen, $p); $pen.Dispose(); $p.Dispose()
    Draw-TextAt $g $hexes[$i] 20 ([System.Drawing.ColorTranslator]::FromHtml("#6B7280")) ([single]($r.X + $cw / 2)) 1285 $false
}
Draw-Text $g "图标寓意：液化气钢瓶 + 蓝色火焰 = 送气上门；蓝色取品牌主色，瓶身留白便于小尺寸识别。" 22 ([System.Drawing.ColorTranslator]::FromHtml("#9CA3AF")) 1470 $false

$sheet.Save((Join-Path $design "icon-design.png"), [System.Drawing.Imaging.ImageFormat]::Png)
$g.Dispose(); $sheet.Dispose()
$art.Dispose()
"done"

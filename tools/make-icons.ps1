# Regenerate app launcher icons from ico.png.
#   powershell -File tools/make-icons.ps1          -> use ico.png as-is (black background kept)
#   powershell -File tools/make-icons.ps1 -Alpha   -> flood-fill the four black corners to transparent first
# Keep this file ASCII-only: Windows PowerShell 5.1 reads BOM-less UTF-8 as ANSI and would break on CJK text.
param([switch]$Alpha)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

$code = @'
using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Imaging;
using System.Runtime.InteropServices;

public static class IconAlpha
{
    private const int MaxR = 24;
    private const int MaxG = 24;
    private const int MaxB = 28;

    public static void MakeCornerBackgroundTransparent(string src, string dst)
    {
        using (var original = new Bitmap(src))
        {
            var rect = new Rectangle(0, 0, original.Width, original.Height);
            using (var bmp = original.Clone(rect, PixelFormat.Format32bppArgb))
            {
                var data = bmp.LockBits(rect, ImageLockMode.ReadWrite, PixelFormat.Format32bppArgb);
                int stride = data.Stride;
                int w = bmp.Width;
                int h = bmp.Height;
                var buffer = new byte[stride * h];
                Marshal.Copy(data.Scan0, buffer, 0, buffer.Length);

                Func<int, int, int> index = (x, y) => y * stride + x * 4;
                Func<int, int, bool> isBackground = (x, y) =>
                {
                    int i = index(x, y);
                    return buffer[i + 2] <= MaxR && buffer[i + 1] <= MaxG && buffer[i] <= MaxB;
                };

                var seen = new bool[w * h];
                var queue = new Queue<int>();
                Action<int, int> seed = (x, y) =>
                {
                    if (x < 0 || y < 0 || x >= w || y >= h) return;
                    if (!isBackground(x, y)) return;
                    if (seen[y * w + x]) return;
                    queue.Enqueue(y * w + x);
                };

                for (int x = 0; x < w; x++) { seed(x, 0); seed(x, h - 1); }
                for (int y = 0; y < h; y++) { seed(0, y); seed(w - 1, y); }

                while (queue.Count > 0)
                {
                    int key = queue.Dequeue();
                    if (seen[key]) continue;
                    seen[key] = true;
                    int x = key % w;
                    int y = key / w;
                    buffer[index(x, y) + 3] = 0;
                    seed(x - 1, y); seed(x + 1, y); seed(x, y - 1); seed(x, y + 1);
                }

                Marshal.Copy(buffer, 0, data.Scan0, buffer.Length);
                bmp.UnlockBits(data);
                bmp.Save(dst, ImageFormat.Png);
            }
        }
    }
}
'@

Add-Type -TypeDefinition $code -ReferencedAssemblies System.Drawing

$root = Split-Path -Parent $PSScriptRoot
$sourcePng = Join-Path $root 'ico.png'
$imageSource = $sourcePng
if ($Alpha) {
    $alphaPng = Join-Path $root 'ico-transparent.png'
    [IconAlpha]::MakeCornerBackgroundTransparent($sourcePng, $alphaPng)
    $imageSource = $alphaPng
}

$map = @{ 'mdpi' = 48; 'hdpi' = 72; 'xhdpi' = 96; 'xxhdpi' = 144; 'xxxhdpi' = 192 }
$image = [System.Drawing.Image]::FromFile($imageSource)
foreach ($key in $map.Keys) {
    $size = $map[$key]
    $dir = Join-Path $root "app\src\main\res\mipmap-$key"
    New-Item -ItemType Directory -Force $dir | Out-Null
    foreach ($name in @('ic_launcher', 'ic_launcher_round')) {
        $bmp = New-Object System.Drawing.Bitmap $size, $size
        $g = [System.Drawing.Graphics]::FromImage($bmp)
        $g.Clear([System.Drawing.Color]::Transparent)
        $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
        $g.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
        $g.DrawImage($image, 0, 0, $size, $size)
        $g.Dispose()
        $bmp.Save((Join-Path $dir "$name.png"), [System.Drawing.Imaging.ImageFormat]::Png)
        $bmp.Dispose()
    }
}
$image.Dispose()
Write-Host "icons generated from $imageSource"

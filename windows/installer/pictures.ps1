# Prints the pictures from the tour as small JPEGs in base64: "PICTURE name part", 4000 characters at a time.
Add-Type -AssemblyName System.Drawing
$jpeg = [System.Drawing.Imaging.ImageCodecInfo]::GetImageEncoders() | Where-Object MimeType -eq 'image/jpeg'
$quality = New-Object System.Drawing.Imaging.EncoderParameters 1
$quality.Param[0] = New-Object System.Drawing.Imaging.EncoderParameter ([System.Drawing.Imaging.Encoder]::Quality), 75L
foreach ($file in Get-ChildItem "$PSScriptRoot/../build/tour/shots/*.png" | Sort-Object Name) {
    $big = [System.Drawing.Image]::FromFile($file.FullName)
    $scale = [Math]::Min(1, 1280 / $big.Width)
    $small = New-Object System.Drawing.Bitmap ([int]($big.Width * $scale)), ([int]($big.Height * $scale))
    $canvas = [System.Drawing.Graphics]::FromImage($small)
    $canvas.InterpolationMode = 'HighQualityBicubic'
    $canvas.DrawImage($big, 0, 0, $small.Width, $small.Height)
    $out = New-Object System.IO.MemoryStream
    $small.Save($out, $jpeg, $quality)
    $text = [Convert]::ToBase64String($out.ToArray())
    for ($i = 0; $i -lt $text.Length; $i += 4000) { "PICTURE $($file.BaseName) " + $text.Substring($i, [Math]::Min(4000, $text.Length - $i)) }
}

# Installs Setup.exe like a user would, opens a video with the installed app, takes a picture, and uninstalls it again.
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Windows.Forms, System.Drawing
$root = Resolve-Path "$PSScriptRoot/.."
$setup = "$root/build/installer/SkyGrade-Setup.exe"
$place = "$env:LOCALAPPDATA/Programs/SkyGrade"
$link = "$env:APPDATA/Microsoft/Windows/Start Menu/Programs/SkyGrade.lnk"
$pictures = New-Item -ItemType Directory -Force "$root/build/tour/shots"

$p = Start-Process $setup -ArgumentList '/VERYSILENT', '/SUPPRESSMSGBOXES', '/NORESTART' -Wait -PassThru
if ($p.ExitCode -ne 0) { throw "Setup stopped with $($p.ExitCode)" }
if (!(Test-Path "$place/SkyGrade.exe")) { throw 'The app is missing' }
if (!(Test-Path $link)) { throw 'The Start menu shortcut is missing' }
"Installed: {0:N0} MB" -f ((Get-ChildItem $place -Recurse | Measure-Object Length -Sum).Sum / 1MB)

$clip = Resolve-Path "$root/../app/src/androidTest/assets/flight_dlog_4k.mp4"
$before = (Get-FileHash $clip).Hash
# The tests before this wrote to the same log.
$log = "$env:LOCALAPPDATA/SkyGrade/Data/log.txt"
Remove-Item $log -ErrorAction SilentlyContinue
$env:JPACKAGE_DEBUG = 'true'
$app = Start-Process "$place/SkyGrade.exe" -ArgumentList "`"$clip`"" -PassThru -RedirectStandardOutput "$root/build/out.txt" -RedirectStandardError "$root/build/err.txt"
Start-Sleep 20
$area = [System.Windows.Forms.SystemInformation]::VirtualScreen
$picture = New-Object System.Drawing.Bitmap $area.Width, $area.Height
[System.Drawing.Graphics]::FromImage($picture).CopyFromScreen($area.Location, [System.Drawing.Point]::Empty, $area.Size)
$picture.Save("$pictures/installed.png")
if (Test-Path $log) { Get-Content $log }
if ($app.HasExited) {
    Get-Content "$root/build/out.txt", "$root/build/err.txt"
    Get-Content "$place/app/SkyGrade.cfg" | Select-String -NotMatch 'classpath'
    Get-ChildItem "$place/app/resources" | Format-Table Name, Length
    # The same with a normal Java, which says more.
    $options = Get-Content "$place/app/SkyGrade.cfg" | Where-Object { $_ -like 'java-options=*' } | ForEach-Object { $_.Substring(13).Replace('$APPDIR', "$place/app") }
    $java = Start-Process "$env:JAVA_HOME/bin/java.exe" -ArgumentList ($options + '-cp', "$place/app/*", 'com.skygrade.app.MainKt', "$clip") -PassThru -RedirectStandardOutput "$root/build/out.txt" -RedirectStandardError "$root/build/err.txt"
    Start-Sleep 10
    "With a normal Java: closed $($java.HasExited) $($java.ExitCode)"
    Get-Content "$root/build/out.txt", "$root/build/err.txt"
    throw "The app closed by itself with $($app.ExitCode)"
}
if (!(Test-Path $log) -or !(Select-String -Path $log -Pattern 'Graphics:' -Quiet)) { throw "The installed app didn't play the clip" }
if (Select-String -Path $log -Pattern ' E ' -CaseSensitive -Quiet) { throw 'The installed app had a problem' }
Get-Process SkyGrade | Stop-Process -Force
Start-Sleep 2
if ((Get-FileHash $clip).Hash -ne $before) { throw 'The video was changed!' }

$p = Start-Process "$place/unins000.exe" -ArgumentList '/VERYSILENT', '/SUPPRESSMSGBOXES' -Wait -PassThru
Start-Sleep 5
if (Test-Path "$place/SkyGrade.exe") { throw 'The uninstaller left the app behind' }
if (Test-Path $link) { throw 'The uninstaller left the shortcut behind' }
'Installed, played a clip, and uninstalled.'

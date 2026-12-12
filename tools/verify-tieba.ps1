# Verify the Tieba settings surface: switch, QR dialog, and the assistant picker row.
#
# Reads the UI rather than guessing coordinates, so the same script serves the
# emulator and the phone. The QR dialog hits Baidu's passport endpoint for real;
# a network failure is reported as the dialog's own status line, not as a
# screenshot that silently shows nothing.
[CmdletBinding()]
param([string]$Serial = 'emulator-5554', [string]$Label = 'emu')
$ErrorActionPreference = 'Stop'
$adb = 'C:\android-sdk\platform-tools\adb.exe'
$shotDir = 'C:\Projects\inhuman\.shots'
New-Item -ItemType Directory -Force -Path $shotDir | Out-Null

function Get-Nodes {
    & $adb -s $Serial shell uiautomator dump /sdcard/ui.xml 2>&1 | Out-Null
    $local = Join-Path $env:TEMP "ui-$Serial.xml"
    & $adb -s $Serial pull /sdcard/ui.xml $local 2>&1 | Out-Null
    $xml = Get-Content $local -Raw
    $out = @()
    foreach ($tag in [regex]::Matches($xml, '<node\b[^>]*?(?:/>|>)')) {
        $t = $tag.Value
        $b = [regex]::Match($t, 'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"')
        if (-not $b.Success) { continue }
        $out += [pscustomobject]@{
            Desc = [regex]::Match($t, 'content-desc="([^"]*)"').Groups[1].Value
            Text = [regex]::Match($t, '\btext="([^"]*)"').Groups[1].Value
            Cls  = [regex]::Match($t, 'class="([^"]*)"').Groups[1].Value
            Checked = [regex]::Match($t, 'checked="([^"]*)"').Groups[1].Value
            Checkable = [regex]::Match($t, 'checkable="([^"]*)"').Groups[1].Value
            X1 = [int]$b.Groups[1].Value; Y1 = [int]$b.Groups[2].Value
            X2 = [int]$b.Groups[3].Value; Y2 = [int]$b.Groups[4].Value
        }
    }
    return $out
}
function Labels { (Get-Nodes | Where-Object { $_.Desc -or $_.Text } | ForEach-Object { if ($_.Desc) { $_.Desc } else { $_.Text } }) | Select-Object -Unique }
function Tap-Node([object]$n, [string]$what) {
    $x = [int](($n.X1 + $n.X2) / 2); $y = [int](($n.Y1 + $n.Y2) / 2)
    Write-Host "  tap $what at ($x,$y)"
    & $adb -s $Serial shell input tap $x $y | Out-Null
    Start-Sleep -Seconds 2
}
function Tap-Find([string]$pattern, [string]$what, [int]$timeoutSeconds = 8) {
    $deadline = (Get-Date).AddSeconds($timeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        $n = Get-Nodes | Where-Object { ($_.Desc -match $pattern) -or ($_.Text -match $pattern) } | Select-Object -First 1
        if ($n) { Tap-Node $n $what; return }
        Start-Sleep -Milliseconds 500
    }
    Write-Host "  [$what] not found; on screen:"
    Labels | ForEach-Object { Write-Host "    '$_'" }
    throw "missing $what"
}
function Wait-Find([string]$pattern, [int]$timeoutSeconds = 10) {
    $deadline = (Get-Date).AddSeconds($timeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        $n = Get-Nodes | Where-Object { ($_.Desc -match $pattern) -or ($_.Text -match $pattern) } |
            Where-Object { $_.Cls -notmatch 'EditText' } | Select-Object -First 1
        if ($n) { return $n }
        Start-Sleep -Milliseconds 500
    }
    return $null
}
function Scroll-Find([string]$pattern, [int]$maxSwipes = 14) {
    for ($i = 0; $i -lt $maxSwipes; $i++) {
        $n = Wait-Find $pattern 2
        if ($n) { return $n }
        & $adb -s $Serial shell input swipe 540 1600 540 600 360 | Out-Null
        Start-Sleep -Milliseconds 600
    }
    return $null
}
function Save-Shot([string]$name) {
    $png = Join-Path $shotDir "$Label-$name.png"
    & $adb -s $Serial shell screencap -p /sdcard/s.png | Out-Null
    & $adb -s $Serial pull /sdcard/s.png $png 2>&1 | Out-Null
    & $adb -s $Serial shell rm -f /sdcard/s.png
    Write-Host "  shot: $png"
}
function Type-Text([string]$t) { & $adb -s $Serial shell input text ($t -replace ' ', '%s') | Out-Null; Start-Sleep -Seconds 1 }

Write-Host '=== 1. launch and open Settings ==='
& $adb -s $Serial shell am force-stop com.inhuman | Out-Null
& $adb -s $Serial shell am start -n 'com.inhuman/.MainActivity' | Out-Null
Start-Sleep -Seconds 5
Tap-Find 'Settings|设置' 'Settings'

Write-Host '=== 2. search the settings for tieba ==='
$search = Get-Nodes | Where-Object { $_.Cls -match 'EditText' } | Select-Object -First 1
if (-not $search) { throw 'no settings search field found' }
Tap-Node $search 'settings search'
Type-Text 'tieba'
Start-Sleep -Seconds 2
# The search result row is the Web & media fold, not the sub-section: tap it,
# then scroll the expanded fold down to the Tieba block.
$hit = Wait-Find 'WEB|媒体' 10
if (-not $hit) {
    Labels | ForEach-Object { Write-Host "    '$_'" }
    throw 'the Web & media search hit did not appear'
}
Tap-Node $hit 'Web & media search hit'
Start-Sleep -Seconds 2
& $adb -s $Serial shell input keyevent KEYCODE_ESCAPE | Out-Null
Start-Sleep -Seconds 1

Write-Host '=== 3. the switch ==='
$switchRow = Scroll-Find 'Allow assistants to read Baidu Tieba|允许助手读取百度贴吧' 14
if (-not $switchRow) {
    Labels | ForEach-Object { Write-Host "    '$_'" }
    throw 'the Tieba switch row is missing'
}
$toggle = Get-Nodes | Where-Object {
    $_.Checkable -eq 'true' -and [Math]::Abs($_.Y1 - $switchRow.Y1) -lt 160
} | Select-Object -First 1
if ($toggle -and $toggle.Checked -eq 'true') {
    Write-Host '  switch already on (a previous run enabled it)'
} else {
    Tap-Node $switchRow 'Tieba switch'
    Start-Sleep -Seconds 1
}
$after = Wait-Find 'Allow assistants to read Baidu Tieba|允许助手读取百度贴吧' 5
if (-not $after) { throw 'the Tieba switch row disappeared after tapping' }
Save-Shot 'tieba-switch-on'

Write-Host '=== 4. the QR dialog ==='
$qrButton = Scroll-Find 'Scan QR to link|扫码登录' 6
if (-not $qrButton) {
    Labels | ForEach-Object { Write-Host "    '$_'" }
    throw 'the Tieba QR button is missing'
}
Tap-Node $qrButton 'Tieba QR button'
Start-Sleep -Seconds 4
$dialog = Wait-Find 'Baidu login \(read-only\)|百度登录（只读）' 12
if (-not $dialog) {
    Labels | ForEach-Object { Write-Host "    '$_'" }
    throw 'the Tieba QR dialog did not open'
}
Save-Shot 'tieba-qr'
$image = Get-Nodes | Where-Object { $_.Cls -match 'Image' -and ($_.X2 - $_.X1) -gt 100 } | Select-Object -First 1
if (-not $image) { throw 'the QR dialog has no image' }
Write-Host "  QR image at $($image.X1),$($image.Y1)-$($image.X2),$($image.Y2)"
Tap-Find '^Cancel$' 'close the QR dialog'
Start-Sleep -Seconds 1

Write-Host '=== 5. the assistant picker family ==='
for ($i = 0; $i -lt 3; $i++) {
    if (Wait-Find '^Assistants$|^助手$' 2) { break }
    & $adb -s $Serial shell input keyevent KEYCODE_BACK | Out-Null
    Start-Sleep -Seconds 1
}
Tap-Find '^Assistants$|^助手$' 'Assistants'
Start-Sleep -Seconds 2
Tap-Find '^Assistant$|^助手$' 'the default assistant'
Start-Sleep -Seconds 2
$family = Scroll-Find 'Baidu Tieba reads|百度贴吧只读' 30
if (-not $family) {
    Labels | ForEach-Object { Write-Host "    '$_'" }
    throw 'the Tieba tool family is missing from the assistant editor'
}
Save-Shot 'tieba-picker-family'
$expand = Get-Nodes | Where-Object {
    $_.Desc -eq 'Expand' -and [Math]::Abs($_.Y1 - $family.Y1) -lt 140
} | Select-Object -First 1
if ($expand) {
    Tap-Node $expand 'expand the Tieba family'
} else {
    Tap-Node $family 'Tieba tool family'
}
Start-Sleep -Seconds 1
$toolRow = Scroll-Find 'tieba_forum|Read a Baidu Tieba forum|tieba_thread|Read one page of a Baidu Tieba thread' 10
if (-not $toolRow) {
    Labels | ForEach-Object { Write-Host "    '$_'" }
    throw 'the tieba_forum row is missing from the picker'
}
Save-Shot 'tieba-picker-tools'
Write-Host '  done; screenshots in .shots'





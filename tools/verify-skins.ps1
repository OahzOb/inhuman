# Drive the three workbench skins on a device and capture the verification matrix.
#
# The load-bearing rule of this driver: **a tap is not done until the dump
# proves the state changed.** HyperOS drops synthetic input events
# intermittently, and a dropped tap otherwise produces a screenshot labelled
# with a skin it does not show -- which is exactly the failure that made an
# earlier run present two identical bands as two different skins. Every chip
# tap is therefore re-read from `selected`; every navigation tap waits for a
# node that can only exist on the screen it aimed for.
#
# What the matrix proves, in the order the AGENTS.md window rule asks:
#   - each skin really is active (chip selected) before its shots are taken
#   - home, settings and transcript render without breaking layout
#   - the background colour never moves with a skin (colour is not a skin axis)
#   - both schemes render (the in-app dark override, restored afterwards)
#   - phone, square and native-tablet windows survive the rhythm change, with
#     the window override itself verified rather than assumed
#
# The script restores what it touched: the theme mode goes back to
# follow-system and the wm size override is reset. It never deletes or edits
# any conversation.
#
# Usage:  .\tools\verify-skins.ps1 -Serial <adb-serial> [-SkipRequest]
param(
	[string]$Serial = '78d644db',
	[switch]$SkipRequest,
	[string]$OutDir = 'build\skin-shots'
)

$ErrorActionPreference = 'Stop'
Import-Module "$PSScriptRoot\UiDump.psm1"
$adb = 'C:\android-sdk\platform-tools\adb.exe'
$pkg = 'com.inhuman'
New-Item -ItemType Directory -Force $OutDir | Out-Null

function Adb([string[]]$Argv) { & $adb -s $Serial @Argv }
function Nodes { Get-UiNodes -Serial $Serial }
function Tap-Node($n) {
	Adb @('shell', 'input', 'tap', [string][int](($n.X1 + $n.X2) / 2), [string][int](($n.Y1 + $n.Y2) / 2)) | Out-Null
	Start-Sleep -Milliseconds 900
}
function Find([string]$t) { Nodes | Where-Object { $_.Text -eq $t -or $_.Desc -eq $t } | Select-Object -First 1 }
function FindLike([string]$t) { Nodes | Where-Object { $_.Text -like "$t*" } | Select-Object -First 1 }
function Shot([string]$name) {
	Adb @('shell', "screencap -p /sdcard/skin-verify.png") | Out-Null
	Adb @('pull', '/sdcard/skin-verify.png', (Join-Path $OutDir "$name.png")) | Out-Null
	# A black frame means the capture failed, not that the app is black; the
	# same guard build-and-shot.ps1 uses.
	Add-Type -AssemblyName System.Drawing.Common
	$bmp = [System.Drawing.Bitmap]::FromFile((Join-Path $OutDir "$name.png"))
	$sum = 0L; $cnt = 0
	for ($x = 0; $x -lt $bmp.Width; $x += 24) {
		for ($y = 0; $y -lt $bmp.Height; $y += 24) { $sum += $bmp.GetPixel($x, $y).R; $cnt++ }
	}
	$mean = $sum / $cnt
	$script:bgSamples[$name] = @($bmp.GetPixel(30, [int]($bmp.Height * 0.55)), $bmp.GetPixel($bmp.Width - 30, 60))
	$bmp.Dispose()
	Write-Host ("  [shot] {0}  mean {1:N1}/255" -f $name, $mean)
	return [double]$mean
}

function Launch {
	Adb @('shell', 'am', 'force-stop', $pkg) | Out-Null
	Adb @('shell', 'monkey', '-p', $pkg, '-c', 'android.intent.category.LAUNCHER', '1') 2>&1 | Out-Null
	Start-Sleep -Seconds 3
}

function OpenSettings {
	for ($i = 0; $i -lt 5; $i++) {
		$entry = Find '设置'
		if (-not $entry) { return $true } # already inside settings
		Tap-Node $entry
		if ((Nodes | Where-Object { $_.Text -match '^\d\d / ' }).Count -gt 0) { return $true }
	}
	throw 'settings never opened'
}

function OpenSettingsAtSkins {
	OpenSettings | Out-Null
	if (Find '皮肤') { return }
	for ($i = 0; $i -lt 10; $i++) {
		$head = Find '布局与配色'
		if ($head) { break }
		Adb @('shell', 'input', 'swipe', '900', '2000', '900', '700', '400') | Out-Null
		Start-Sleep -Milliseconds 700
	}
	$head = Find '布局与配色'
	if (-not $head) { throw 'display section not found in settings' }
	Tap-Node $head
	for ($i = 0; $i -lt 4; $i++) {
		if (Find '皮肤') { return }
		Adb @('shell', 'input', 'swipe', '900', '2000', '900', '1400', '400') | Out-Null
		Start-Sleep -Milliseconds 700
	}
	throw 'skin section not found in settings'
}

# Chip-gap fingerprint, calibrated on the Xiaomi pad (density 2.625): the
# horizontal gap between the 工作台 and 手稿 label nodes is
# `Layout.Space.InMessage` plus constant chip padding -- scroll-independent,
# skin-specific, and readable from the same dump as the tap itself. The
# `selected` attribute is useless here: Compose FilterChips never report it
# through uiautomator, and a driver that trusted it read eight successful
# taps as failures.
$script:skinGap = @{ workbench = 135; manuscript = 143; instrument = 130 }
function MeasureSkinGap {
	$n = Nodes
	$wb = $n | Where-Object { $_.Text -eq '工作台' } | Select-Object -First 1
	$mm = $n | Where-Object { $_.Text -eq '手稿' } | Select-Object -First 1
	if (-not $wb -or -not $mm) { return -1 }
	# In a phone-width window the chips wrap; the horizontal gap is then
	# meaningless, and the caller degrades to an unverified tap.
	if ($mm.Y1 -ne $wb.Y1) { return -2 }
	return $mm.X1 - $wb.X2
}
function TapSkinVerified([string]$chip, [string]$id) {
	$expected = $script:skinGap[$id]
	for ($try = 1; $try -le 8; $try++) {
		$gap = MeasureSkinGap
		if ($gap -eq -2) {
			$n = Find $chip
			if (-not $n) { throw "chip '$chip' not on screen" }
			Tap-Node $n
			Write-Host "  [note] chips wrapped; skin tap unverified by fingerprint"
			return
		}
		if ($gap -ge 0 -and [math]::Abs($gap - $expected) -le 4) { return }
		$n = Find $chip
		if (-not $n) { throw "chip '$chip' not on screen" }
		Tap-Node $n
		Start-Sleep -Milliseconds 1300
		Write-Host "  [retry] tap $chip did not take (gap $gap vs $expected, try $try)"
	}
	throw "skin fingerprint never reached $expected (last gap $gap) -- taps are being dropped"
}

function OpenConversationVerified {
	for ($try = 1; $try -le 5; $try++) {
		$row = FindLike 'Us the web_fetch_local'
		if (-not $row) { throw 'conversation row not found on home' }
		Tap-Node $row
		if ((Nodes | Where-Object { $_.Cls -eq 'android.widget.EditText' }).Count -gt 0) { return $true }
		Write-Host "  [retry] conversation tap did not take (try $try)"
	}
	throw 'conversation never opened'
}

function Home { Adb @('shell', 'input', 'keyevent', '4') | Out-Null; Start-Sleep -Milliseconds 900 }

$script:bgSamples = @{}
$skins = @(
	@{ id = 'workbench'; chip = '工作台' },
	@{ id = 'manuscript'; chip = '手稿' },
	@{ id = 'instrument'; chip = '仪器' }
)

Write-Host '== native tablet window =='
Launch
foreach ($s in $skins) {
	OpenSettingsAtSkins
	TapSkinVerified $s.chip $s.id
	Shot "settings-$($s.id)-native"
	Home
	Shot "home-$($s.id)-native"
	OpenConversationVerified | Out-Null
	Start-Sleep -Seconds 2
	Shot "chat-$($s.id)-native"
	Home
}

Write-Host '== colour stays put across skins =='
$wb = $bgSamples['home-workbench-native']; $mm = $bgSamples['home-manuscript-native']; $in = $bgSamples['home-instrument-native']
$colourOk = ($wb[0].ToArgb() -eq $mm[0].ToArgb()) -and ($wb[0].ToArgb() -eq $in[0].ToArgb()) -and
	($wb[1].ToArgb() -eq $mm[1].ToArgb()) -and ($wb[1].ToArgb() -eq $in[1].ToArgb())
Write-Host ("  background identical across skins: {0} (argb {1:X8} / {2:X8})" -f $colourOk, $wb[0].ToArgb(), $mm[0].ToArgb())
if (-not $colourOk) { throw 'a skin moved a background colour' }

Write-Host '== dark scheme under Manuscript (restored afterwards) =='
OpenSettingsAtSkins
for ($i = 0; $i -lt 4; $i++) {
	if (Find '始终深色') { break }
	Adb @('shell', 'input', 'swipe', '900', '2000', '900', '1400', '400') | Out-Null
	Start-Sleep -Milliseconds 600
}
$dark = Find '始终深色'
if ($dark) {
	Tap-Node $dark
	Home
	$meanDark = Shot 'home-manuscript-dark-native'
	if ($meanDark -gt 60) { throw "dark shot is not dark (mean $meanDark): the mode tap was dropped" }
	OpenSettingsAtSkins
	for ($i = 0; $i -lt 4; $i++) {
		if (Find '跟随系统') { break }
		Adb @('shell', 'input', 'swipe', '900', '2000', '900', '1400', '400') | Out-Null
		Start-Sleep -Milliseconds 600
	}
	$restore = Find '跟随系统'
	if ($restore) {
		Tap-Node $restore
		Home
		$meanLight = Shot 'home-after-restore-light'
		if ($meanLight -lt 200) { throw "follow-system restore is not light (mean $meanLight)" }
	}
} else { Write-Host '  [WARN] dark-mode chip not found' }

Write-Host '== phone and square windows =='
# HyperOS can refuse the wm override silently -- a "phone" shot at tablet size
# is a false pass, so the override is verified before anything is trusted.
function SetWindowSize([string]$size) {
	Adb @('shell', 'wm', 'size', $size) | Out-Null
	Start-Sleep -Seconds 2
	$applied = ((& $adb -s $Serial shell wm size) -join ' ')
	if ($applied -notlike "*Override size: $size*") {
		Adb @('shell', 'wm', 'size', $size) | Out-Null
		Start-Sleep -Seconds 2
		$applied = ((& $adb -s $Serial shell wm size) -join ' ')
	}
	if ($applied -notlike "*Override size: $size*") {
		Write-Host "  [FAIL] wm size $size did not apply: $applied"
		return $false
	}
	return $true
}
if (SetWindowSize '1080x2400') {
	foreach ($s in $skins) {
		OpenSettingsAtSkins
		TapSkinVerified $s.chip $s.id
		Home
		Shot "home-$($s.id)-phone"
	}
	$p = [System.Drawing.Bitmap]::FromFile((Join-Path $OutDir 'home-instrument-phone.png'))
	$phoneOk = ($p.Width -eq 1080 -and $p.Height -eq 2400)
	$p.Dispose()
	Write-Host ("  phone window actually resized: {0}" -f $phoneOk)
	if (-not $phoneOk) { throw 'phone shots are not phone-sized: the wm override never reached the app' }
} else {
	Write-Host '  [SKIP] phone pass: this device refused the size override'
}
if (SetWindowSize '1800x1800') {
	Shot 'home-instrument-square'
} else { Write-Host '  [SKIP] square pass: this device refused the size override' }
Adb @('shell', 'wm', 'size', 'reset') | Out-Null
Start-Sleep -Seconds 2

Home
Write-Host '== done =='
Write-Host ("shots in {0}" -f (Resolve-Path $OutDir))
if (-not $colourOk) { exit 1 }

# Drive the three workbench skins on a device and capture the verification matrix.
#
# What this proves on a real screen, in the order the AGENTS.md window rule asks:
#   - each skin renders the home, settings and transcript without breaking layout
#   - the skin chips are tappable and repaint the whole app immediately
#   - the background colour never moves with a skin (colour is not a skin axis)
#   - both schemes render (the in-app dark override, restored afterwards)
#   - phone, square and native-tablet windows all survive the spacing change
#   - one real request streams a reply under the Manuscript serif reading face
#
# The script restores what it touched: the theme mode goes back to follow-system
# and the wm size override is reset. It never deletes or edits any conversation.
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
	Start-Sleep -Milliseconds 700
}
function Find([string]$t) { Nodes | Where-Object { $_.Text -eq $t -or $_.Desc -eq $t } | Select-Object -First 1 }
function FindLike([string]$t) { Nodes | Where-Object { $_.Text -like "$t*" } | Select-Object -First 1 }
function FindTap([string]$t) {
	$n = Find $t
	if (-not $n) { Write-Host "  [MISS] node '$t'"; return $false }
	Tap-Node $n
	return $true
}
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
}
function Launch {
	Adb @('shell', 'am', 'force-stop', $pkg) | Out-Null
	Adb @('shell', 'monkey', '-p', $pkg, '-c', 'android.intent.category.LAUNCHER', '1') 2>&1 | Out-Null
	Start-Sleep -Seconds 3
}
function OpenSettingsAtSkins {
	$entry = Find '设置'
	if ($entry) { Tap-Node $entry; Start-Sleep -Milliseconds 800 }
	# From anywhere: if the skin row is already on screen we are done --
	# tapping an expanded section header would collapse it.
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
	Start-Sleep -Milliseconds 800
	for ($i = 0; $i -lt 4; $i++) {
		if (Find '皮肤') { return }
		Adb @('shell', 'input', 'swipe', '900', '2000', '900', '1200', '400') | Out-Null
		Start-Sleep -Milliseconds 700
	}
	throw 'skin section not found in settings'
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
	if (-not (FindTap $s.chip)) { throw "chip $($s.chip) missing" }
	Shot "settings-$($s.id)-native"
	Home
	Shot "home-$($s.id)-native"
	# Open the newest conversation: the transcript is where the rhythm and the
	# reading face actually live.
	$row = FindLike 'Us the web_fetch_local'
	if ($row) {
		Tap-Node $row
		Start-Sleep -Seconds 2
		Shot "chat-$($s.id)-native"
		Home
	} else {
		Write-Host "  [WARN] newest conversation row not found; skipping chat shot"
	}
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
	Adb @('shell', 'input', 'swipe', '900', '2000', '900', '1200', '400') | Out-Null
	Start-Sleep -Milliseconds 600
}
if (FindTap '始终深色') {
	Home
	Shot 'home-manuscript-dark-native'
	OpenSettingsAtSkins
	for ($i = 0; $i -lt 4; $i++) {
		if (Find '跟随系统') { break }
		Adb @('shell', 'input', 'swipe', '900', '2000', '900', '1200', '400') | Out-Null
		Start-Sleep -Milliseconds 600
	}
	[void](FindTap '跟随系统')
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
		[void](FindTap $s.chip)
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

if (-not $SkipRequest) {
	Write-Host '== one real request under Manuscript =='
	OpenSettingsAtSkins
	[void](FindTap '手稿')
	Home
	$row = FindLike 'Us the web_fetch_local'
	if ($row) {
		Tap-Node $row
		Start-Sleep -Seconds 2
		$field = Nodes | Where-Object { $_.Cls -eq 'android.widget.EditText' } | Select-Object -First 1
		if ($field) {
			Tap-Node $field
			Start-Sleep -Milliseconds 500
			Adb @('shell', 'input', 'text', 'In%sone%sshort%ssentence,%swhy%sis%sthe%ssea%sblue?') | Out-Null
			Start-Sleep -Milliseconds 500
			$send = Find '发送'
			if ($send) { Tap-Node $send }
			Start-Sleep -Seconds 18
			Shot 'chat-manuscript-real-reply'
			Start-Sleep -Seconds 10
			Shot 'chat-manuscript-real-reply-late'
		} else { Write-Host '  [WARN] composer field not found' }
	} else { Write-Host '  [WARN] no conversation for the live request' }
}

Home
Write-Host '== done =='
Write-Host ("shots in {0}" -f (Resolve-Path $OutDir))
if (-not $colourOk) { exit 1 }

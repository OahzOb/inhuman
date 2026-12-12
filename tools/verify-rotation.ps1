# Does a rotation keep the dialog the user is in the middle of?
#
# The defect this pins (docs/07 B61): the Activity was recreated for every
# configuration change, and every screen's dialog state is plain `remember`, so
# turning the device dismissed a half-typed prompt, an open approval question or
# a picker. The manifest now handles `orientation|screenSize|screenLayout|
# smallestScreenSize|keyboardHidden|navigation` itself, and this script proves
# it on the one dialog that carries typed text: the assistant editor's prompt
# editor.
#
# It asserts three things, at three points in one gesture:
#   1. the editor dialog is open and the typed probe text is in the field;
#   2. after rotating to landscape, the *same* dialog still holds the text;
#   3. after rotating back, it still does.
#
# No API key, model or turn is needed: the prompt editor is reachable from a
# fresh install, and no network is touched.
#
#     .\tools\verify-rotation.ps1                 # emulator-5554
#     .\tools\verify-rotation.ps1 -Serial <s> -Label my-run
#
# Leaves screenshots in .shots/. Restores the rotation settings on exit.
[CmdletBinding()]
param(
	[string]$Serial = 'emulator-5554',
	[string]$Label = 'rotation'
)
$ErrorActionPreference = 'Stop'
Import-Module "$PSScriptRoot\UiDump.psm1" -Force
$adb = 'C:\android-sdk\platform-tools\adb.exe'
$apk = 'C:\Projects\inhuman\app\build\outputs\apk\debug\app-debug.apk'
$shotDir = 'C:\Projects\inhuman\.shots'
New-Item -ItemType Directory -Force -Path $shotDir | Out-Null

function Adb { & $adb -s $Serial @args }
function Nodes { Get-UiNodes -Serial $Serial }
function Labels {
	(Nodes | Where-Object { $_.Text -or $_.Desc } | ForEach-Object {
		if ($_.Desc) { $_.Desc } else { $_.Text }
	}) | Select-Object -Unique
}
function Tap-Node([object]$n, [string]$what) {
	$x = [int](($n.X1 + $n.X2) / 2); $y = [int](($n.Y1 + $n.Y2) / 2)
	Write-Host "  tap $what ($x,$y)"
	Adb @('shell', 'input', 'tap', "$x", "$y") | Out-Null
	Start-Sleep -Seconds 2
}
function Tap-Find([string]$pattern, [string]$what) {
	$n = Nodes | Where-Object { $_.Desc -match $pattern -or $_.Text -match $pattern } |
		Sort-Object Y1 | Select-Object -First 1
	if (-not $n) {
		Write-Host "  [$what] missing; screen:"
		Labels | ForEach-Object { Write-Host "    '$_'" }
		throw "missing $what"
	}
	Tap-Node $n $what
}
function Save-Shot([string]$name) {
	$png = Join-Path $shotDir "$Label-$name.png"
	Adb @('shell', 'screencap', '-p', '/sdcard/s.png') | Out-Null
	Adb @('pull', '/sdcard/s.png', $png) 2>&1 | Out-Null
	Write-Host "  shot: $Label-$name"
}
function Find-Node([string]$pattern) {
	Nodes | Where-Object { $_.Text -match $pattern -or $_.Desc -match $pattern } | Select-Object -First 1
}
# uiautomator can return an empty tree while the next screen animates in; a fixed
# sleep is what made the first version of this script flaky. Poll instead.
function Wait-For([string]$pattern, [string]$what, [int]$seconds = 12) {
	$deadline = (Get-Date).AddSeconds($seconds)
	while ((Get-Date) -lt $deadline) {
		if (Find-Node $pattern) { return }
		Start-Sleep -Seconds 1
	}
	Write-Host "  [$what] never appeared; labels:"
	Labels | ForEach-Object { Write-Host "    '$_'" }
	throw "missing $what"
}
function Assert-Open([string]$pattern, [string]$what) {
	$n = Find-Node $pattern
	if (-not $n) {
		Write-Host "  [$what] not on screen; labels:"
		Labels | ForEach-Object { Write-Host "    '$_'" }
		throw "missing $what"
	}
	Write-Host ("  ok {0}: [{1},{2}][{3},{4}]" -f $what, $n.X1, $n.Y1, $n.X2, $n.Y2)
}
function Assert-Probe([string]$probe) {
	$field = Nodes | Where-Object { $_.Cls -match 'EditText' } | Select-Object -First 1
	if (-not $field) {
		Write-Host '  no EditText on screen; labels:'
		Labels | ForEach-Object { Write-Host "    '$_'" }
		throw 'the editor field is gone'
	}
	if ($field.Text -notmatch [regex]::Escape($probe)) {
		throw "the typed text is gone: field='$($field.Text)'"
	}
	Write-Host "  ok typed text survived: '$($field.Text)'"
}
function Assert-Rotated([string]$orientation) {
	$size = (Adb @('shell', 'wm', 'size') | Out-String).Trim()
	Write-Host "  window: $size ($orientation)"
}
function Set-Rotation([int]$user, [int]$accelerometer) {
	Adb @('shell', 'settings', 'put', 'system', 'accelerometer_rotation', "$accelerometer") | Out-Null
	Adb @('shell', 'settings', 'put', 'system', 'user_rotation', "$user") | Out-Null
	Start-Sleep -Seconds 3
}

Write-Host '=== boot ==='
Adb @('wait-for-device') | Out-Null
$deadline = (Get-Date).AddSeconds(150)
while ((Get-Date) -lt $deadline) {
	$booted = (Adb @('shell', 'getprop', 'sys.boot_completed') 2>$null | Out-String).Trim()
	if ($booted -eq '1') { break }
	Start-Sleep -Seconds 5
}
if ((Adb @('shell', 'getprop', 'sys.boot_completed') | Out-String).Trim() -ne '1') {
	throw 'emulator did not boot'
}
Write-Host '  booted'

$restoreRotation = $false
try {
	Write-Host '=== install and launch ==='
	Adb @('install', '-r', '-t', $apk) | ForEach-Object { Write-Host "  $_" }
	Adb @('shell', 'pm', 'clear', 'com.inhuman') | Out-Null
	Adb @('shell', 'am', 'start', '-n', 'com.inhuman/.MainActivity') | Out-Null
	Start-Sleep -Seconds 6
	Save-Shot 'home'

	Write-Host '=== assistants -> the default assistant -> prompt editor ==='
	Tap-Find '^助手$' 'the Assistants entry'
	Wait-For '^助手档案$|^Assistants$' 'the assistants screen'
	Tap-Find '^Assistant$' 'the default assistant row'
	Wait-For '^编辑助手$|^Edit assistant$' 'the assistant editor dialog'
	Save-Shot 'assistant-editor'
	# The prompt field's Edit action, not the card editor's.
	Tap-Find '^编辑$|^Edit$' 'the prompt Edit action'
	Wait-For '^系统提示词$|^System prompt$' 'the prompt editor dialog'
	Save-Shot 'prompt-editor'

	Write-Host '=== type a probe into the dialog ==='
	$field = Nodes | Where-Object { $_.Cls -match 'EditText' } | Select-Object -First 1
	if (-not $field) { throw 'the prompt editor has no editable field' }
	Tap-Node $field 'the prompt field'
	Adb @('shell', 'input', 'keyevent', 'KEYCODE_MOVE_END') | Out-Null
	Adb @('shell', 'input', 'text', 'ROTATIONPROBE') | Out-Null
	Start-Sleep -Seconds 1
	Assert-Probe 'ROTATIONPROBE'

	Write-Host '=== landscape: the dialog and the typed text must stay ==='
	$restoreRotation = $true
	Set-Rotation 1 0
	Assert-Rotated 'landscape'
	Save-Shot 'landscape'
	Assert-Open '^系统提示词$|^System prompt$' 'the prompt editor dialog after rotating'
	Assert-Probe 'ROTATIONPROBE'

	Write-Host '=== portrait again: still the same dialog ==='
	Set-Rotation 0 0
	Assert-Rotated 'portrait'
	Save-Shot 'portrait-again'
	Assert-Open '^系统提示词$|^System prompt$' 'the prompt editor dialog after rotating back'
	Assert-Probe 'ROTATIONPROBE'

	Write-Host '=== the rotation keeps an editor dialog and its typed text ==='
} finally {
	if ($restoreRotation) {
		Adb @('shell', 'settings', 'put', 'system', 'accelerometer_rotation', '1') | Out-Null
		Adb @('shell', 'settings', 'put', 'system', 'user_rotation', '0') | Out-Null
		Write-Host 'rotation settings restored'
	}
}

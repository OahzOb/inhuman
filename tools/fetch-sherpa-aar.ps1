<#
.SYNOPSIS
	Downloads the on-device ASR runtime (sherpa-onnx) and slims it to arm64.

.DESCRIPTION
	The runtime is a ~31 MB arm64-only native library. It is *not* checked in
	(`app/libs/*.aar` is gitignored): the repository stays small, and a build
	that has not run this script simply compiles without the engine -- the two
	offline transcription tools stay absent instead of existing and failing.

	The upstream AAR is 50 MB and carries four ABIs; `abiFilters` would drop the
	unused ones from the APK anyway, so they are dropped here as well. The
	upstream SHA-256 is pinned: a changed release asset fails this script rather
	than landing in the app.

.EXAMPLE
	$env:HTTPS_PROXY = 'http://127.0.0.1:7897'
	.\tools\fetch-sherpa-aar.ps1
#>
[CmdletBinding()]
param(
	# Where the slimmed AAR is written; the build reads exactly this path.
	[string]$Output = (Join-Path $PSScriptRoot '..\app\libs\sherpa-onnx-2.0.3-arm64.aar'),
	# Optional explicit proxy, for a machine without the system proxy setting.
	[string]$Proxy,
	# An already-downloaded upstream AAR to slim instead of downloading again.
	[string]$Source
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem

$version = '2.0.3'
$url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$version/sherpa-onnx-$version.aar"
$expectedSha256 = '4c766e2e74c9d33d595338c21fe3b305c73ba45d47e96a235675c33142a2ec50'
$keepAbi = 'arm64-v8a'

$temp = Join-Path ([System.IO.Path]::GetTempPath()) "sherpa-onnx-$version-full.aar"
if ($Source) {
	if (-not (Test-Path $Source)) { throw "no such upstream AAR: $Source" }
	Copy-Item $Source $temp -Force
} else {
	Write-Host "downloading $url"
	$params = @{ Uri = $url; OutFile = $temp; UseBasicParsing = $true; TimeoutSec = 1200 }
	if ($Proxy) { $params.Proxy = $Proxy }
	Invoke-WebRequest @params
}

$actual = (Get-FileHash -Algorithm SHA256 -Path $temp).Hash.ToLowerInvariant()
if ($actual -ne $expectedSha256) {
	Remove-Item $temp -Force
	throw "sherpa-onnx AAR hash mismatch: expected $expectedSha256, got $actual. The release asset changed; check it before updating this script."
}

$outDir = Split-Path -Parent $Output
New-Item -ItemType Directory -Force -Path $outDir | Out-Null
if (Test-Path $Output) { Remove-Item $Output -Force }

$sourceArchive = [System.IO.Compression.ZipFile]::OpenRead($temp)
try {
	$targetArchive = [System.IO.Compression.ZipFile]::Open($Output, [System.IO.Compression.ZipArchiveMode]::Create)
	try {
		foreach ($entry in $sourceArchive.Entries) {
			if ($entry.FullName -like 'jni/*' -and -not $entry.FullName.StartsWith("jni/$keepAbi/")) {
				continue
			}
			$copy = $targetArchive.CreateEntry($entry.FullName, [System.IO.Compression.CompressionLevel]::Optimal)
			# A directory entry has no content; leave it empty.
			if ($entry.Length -eq 0) { continue }
			# Not $input/$output: those are PowerShell automatic variables.
			$inStream = $entry.Open()
			$outStream = $copy.Open()
			try { $inStream.CopyTo($outStream) } finally { $outStream.Dispose(); $inStream.Dispose() }
		}
	} finally {
		$targetArchive.Dispose()
	}
} finally {
	$sourceArchive.Dispose()
	Remove-Item $temp -Force
}

$sizeMb = [math]::Round((Get-Item $Output).Length / 1MB, 1)
Write-Host "wrote $Output ($sizeMb MB, $keepAbi only)"

# The build branches on whether this file exists at configuration time, so a
# warm configuration cache would keep compiling without the engine after the
# first fetch. Drop it; reconfiguration costs seconds.
$cache = Join-Path $PSScriptRoot '..\.gradle\configuration-cache'
if (Test-Path $cache) {
	Remove-Item $cache -Recurse -Force
	Write-Host 'cleared the Gradle configuration cache so the engine is picked up'
}

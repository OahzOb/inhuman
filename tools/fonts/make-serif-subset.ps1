#Requires -Version 5.1
<#
.SYNOPSIS
    Regenerate the bundled Chinese serif subset that a role-play scene page uses.

.DESCRIPTION
    A scene page's `serif` reading face is Noto Serif SC, subset to the
    characters the app can actually meet and checked in at
    `app/src/main/res/font/noto_serif_sc_subset.otf`. The output is **checked
    in**, not fetched at build time: a build without the font would not compile
    the resource, so the repository carries it and this script is only the way
    to reproduce or refresh it.

    The source is the upstream Noto Serif SC static OTF (SIL Open Font License
    1.1, see THIRD-PARTY-NOTICES.md). The download is pinned by SHA-256 so a
    moved upstream branch fails here rather than silently changing the face.

    Requires Python 3 with `fonttools` (`pip install fonttools`). Nothing in
    the Gradle build uses this script.

.PARAMETER Python
    The interpreter with fonttools installed. Defaults to `python`.

.PARAMETER Work
    Working directory for the downloaded source and the intermediate charset.

.EXAMPLE
    .\tools\fonts\make-serif-subset.ps1 -Python .tmp\font-venv\Scripts\python.exe
#>
[CmdletBinding()]
param(
    [string]$Python = 'python',
    [string]$Work = '.tmp\fonts'
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$sourceUrl = 'https://raw.githubusercontent.com/googlefonts/noto-cjk/main/Serif/SubsetOTF/SC/NotoSerifSC-Regular.otf'
$sourceSha256 = 'E8F396DECC1F0963A016A989C3D8852E863D1350996F573860A80767C83A1CD3'
$out = Join-Path $repo 'app\src\main\res\font\noto_serif_sc_subset.otf'
New-Item -ItemType Directory -Force -Path (Join-Path $repo $Work) | Out-Null
$work = Join-Path $repo $Work
$source = Join-Path $work 'NotoSerifSC-Regular.otf'
$charset = Join-Path $work 'chars.txt'

if (-not (Test-Path $source)) {
    Write-Host "download: $sourceUrl"
    Invoke-WebRequest -Uri $sourceUrl -OutFile $source
}
$actual = (Get-FileHash $source -Algorithm SHA256).Hash
if ($actual -ne $sourceSha256) {
    throw "source font SHA-256 mismatch: got $actual, expected $sourceSha256"
}

# The subset covers what a Chinese role-play reply can contain: GB2312 (the
# common 6,763-hanzi set plus symbols and full-width punctuation), ASCII, the
# punctuation the app's own copy uses, and the stage ornaments (· ◆ ▍ …).
$charsetPython = @'
import sys
chars = set()
for hi in range(0xA1, 0xF8):
    for lo in range(0xA1, 0xFF):
        try:
            chars.add(bytes([hi, lo]).decode('gb2312'))
        except UnicodeDecodeError:
            pass
chars.update(chr(c) for c in range(0x20, 0x7F))
chars.update('·◆▍…—–‘’“”「」『』《》〈〉（）【】〔〕、。，！？；：　')
open(sys.argv[1], 'w', encoding='utf-8', newline='').write(''.join(sorted(chars)))
print('characters:', len(chars))
'@
$charsetPy = Join-Path $work 'charset.py'
Set-Content -Path $charsetPy -Value $charsetPython -Encoding UTF8
& $Python $charsetPy $charset
if ($LASTEXITCODE -ne 0) { throw "charset generation failed" }

& $Python -m fontTools.subset $source `
    --text-file=$charset `
    --output-file=$out `
    --no-hinting `
    --name-IDs=0,1,2,3,4,5,6,13,14 `
    --recalc-bounds
if ($LASTEXITCODE -ne 0) { throw "pyftsubset failed" }

$size = (Get-Item $out).Length
$hash = (Get-FileHash $out -Algorithm SHA256).Hash
Write-Host ("wrote {0} bytes  sha256={1}" -f $size, $hash)
Write-Host 'Keep THIRD-PARTY-NOTICES.md (Noto Serif SC section) in sync with the size and hash.'

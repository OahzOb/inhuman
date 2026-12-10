# ComfyUI as a background service: start it, and give the GPU back when idle.
#
# Measured on this machine (Arc B580, 11.9 GB):
#   clean start, nothing rendered ...... 783 MB RAM, 0 MB VRAM
#   after one render ................... 3.3 GB RAM, 6.7 GB VRAM
#   after POST /free {unload_models} ... 3.3 GB RAM, 0 MB VRAM
#
# So an always-on ComfyUI costs almost nothing *until* it is used, and then it keeps the
# checkpoint resident whether or not anyone asks for another picture. Starting it at logon
# is therefore only reasonable together with the unload below -- otherwise the card stays
# two-thirds full for the rest of the day.
#
# Written for the logon task to launch through comfyui-autostart.vbs, but it is also the
# ordinary way to run it by hand:  powershell -File tools\comfyui-service.ps1 -IdleMinutes 10
param(
	[int]$Port = 8188,
	[string]$Bind = '0.0.0.0',
	# Minutes with an empty queue before the models are unloaded. 0 disables the unload.
	[int]$IdleMinutes = 10
)

$ErrorActionPreference = 'Stop'
$py = 'C:\ProgramData\miniconda3\envs\llm_xpu\python.exe'
$dir = 'C:\Projects\ComfyUI-XPU'
$log = Join-Path $PSScriptRoot 'comfyui-service.log'
$base = "http://127.0.0.1:$Port"
$env:PYTHONIOENCODING = 'utf-8'

function Write-Log([string]$message) {
	$line = "{0} {1}" -f (Get-Date -Format 'yyyy-MM-dd HH:mm:ss'), $message
	Add-Content -Path $log -Value $line -Encoding utf8
}

# One instance only. A second launcher would fail on the port and log a traceback nobody
# reads; this says so once and leaves the running one alone.
#
# Both checks matter: the python one catches a server started by hand, and the supervisor one
# catches a second copy of **this script** -- two supervisors would each poll the queue and
# both unload, which is harmless once and confusing in the log forever after.
$siblings = Get-CimInstance Win32_Process -Filter "Name='powershell.exe'" |
	Where-Object { $_.CommandLine -match 'comfyui-service\.ps1' -and $_.ProcessId -ne $PID }
if ($siblings) {
	Write-Log "another supervisor is running (pid $($siblings.ProcessId -join ',')); nothing to do"
	exit 0
}
$already = Get-CimInstance Win32_Process -Filter "Name='python.exe'" |
	Where-Object { $_.CommandLine -match 'ComfyUI-XPU' }
if ($already) {
	Write-Log "already running (pid $($already.ProcessId -join ',')); nothing to do"
	exit 0
}

Write-Log "starting $dir on $base (bind $Bind)"
$proc = Start-Process -FilePath $py `
	-ArgumentList "$dir\main.py", '--port', $Port, '--listen', $Bind, '--disable-auto-launch' `
	-WorkingDirectory $dir -WindowStyle Hidden -PassThru

# Wait for the API rather than for the process: torch and the custom nodes take a while and
# a silent port is the only thing that matters to the app.
$up = $false
for ($i = 0; $i -lt 60; $i++) {
	Start-Sleep -Seconds 2
	try {
		Invoke-RestMethod "$base/system_stats" -TimeoutSec 4 | Out-Null
		$up = $true
		break
	} catch {
		if ($proc.HasExited) { break }
	}
}
if (-not $up) {
	Write-Log "did not answer within 120s; leaving it to fail on its own"
	exit 1
}
Write-Log "up (pid $($proc.Id))"

if ($IdleMinutes -le 0) {
	Write-Log "idle unload disabled"
	exit 0
}

# The supervisor. Empty queue for $IdleMinutes minutes -> unload the models, which is what
# returns the VRAM; the process and the loaded node set stay, so the next request is still
# one click away.
$idle = 0
$freed = $false
while (-not $proc.HasExited) {
	Start-Sleep -Seconds 60
	if ($proc.HasExited) { break }
	try {
		$queue = Invoke-RestMethod "$base/queue" -TimeoutSec 6
		$busy = @($queue.queue_running).Count + @($queue.queue_pending).Count
	} catch {
		Write-Log "queue unreadable: $($_.Exception.Message)"
		continue
	}
	if ($busy -gt 0) {
		$idle = 0
		$freed = $false
		continue
	}
	$idle++
	if ($idle -ge $IdleMinutes -and -not $freed) {
		try {
			Invoke-RestMethod -Method Post -Uri "$base/free" `
				-Body '{"unload_models":true,"free_memory":true}' `
				-ContentType 'application/json' -TimeoutSec 15 | Out-Null
			$stats = Invoke-RestMethod "$base/system_stats" -TimeoutSec 6
			$freeMb = [int]($stats.devices[0].vram_free / 1MB)
			Write-Log "idle ${IdleMinutes}m: unloaded models, vram_free=${freeMb}MB"
			$freed = $true
		} catch {
			Write-Log "unload failed: $($_.Exception.Message)"
		}
	}
}
Write-Log "process exited; supervisor stops"

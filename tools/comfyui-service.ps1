# ComfyUI as a background service: start it, and give the GPU back when idle.
#
# Measured on this machine (Arc B580, 11.9 GB), which is the whole reason this file exists:
#   fresh start, nothing rendered yet .... 783 MB RAM, 0 MB VRAM
#   right after a render ................. 3.3 GB RAM, ~6.7 GB VRAM
#   after POST /free {unload_models} ..... 5.5 GB RAM, ~2.4 GB VRAM  (torch keeps its pool)
#   after a restart ...................... 783 MB RAM, 0 MB VRAM
#
# So an always-on server is cheap *until* it is used, and `/free` alone does not get back to
# nothing: torch holds on to its allocator. The supervisor therefore has two stages -- unload
# the models after ten idle minutes, restart the process after thirty -- because "idle costs
# almost nothing" is only true of a process that has not done a render since it started.
#
# Written for the logon task to launch through comfyui-autostart.vbs, but it is also the
# ordinary way to run it by hand:  powershell -File tools\comfyui-service.ps1 -IdleMinutes 10
param(
	[int]$Port = 8188,
	[string]$Bind = '0.0.0.0',
	# Minutes with an empty queue before the models are unloaded. 0 disables the unload.
	[int]$IdleMinutes = 10,
	# Minutes with an empty queue before the server is restarted, which is what returns the
	# memory `/free` leaves behind. 0 disables the restart.
	[int]$RestartMinutes = 30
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
if (Get-CimInstance Win32_Process -Filter "Name='python.exe'" |
		Where-Object { $_.CommandLine -match 'ComfyUI-XPU' }) {
	Write-Log "a ComfyUI server is already running; nothing to do"
	exit 0
}

while ($true) {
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

	if ($IdleMinutes -le 0 -and $RestartMinutes -le 0) {
		Write-Log "idle handling disabled"
		exit 0
	}

	# The supervisor. Empty queue long enough -> unload the models; empty queue much longer ->
	# restart the process. Both are silent when there is nothing to do.
	$idle = 0
	$freed = $false
	$restart = $false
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
		if ($IdleMinutes -gt 0 -and $idle -ge $IdleMinutes -and -not $freed) {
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
		if ($RestartMinutes -gt 0 -and $idle -ge $RestartMinutes) {
			# `/free` leaves torch's pool behind; only a new process returns it to the baseline
			# above. A request that arrives during this is refused until the next start, which
			# takes ~11 s -- the alternative is several GB held all night.
			$stage = if ($freed) { 'the pool /free left behind' } else { 'the loaded models' }
			Write-Log "idle ${RestartMinutes}m: restarting to release $stage"
			Stop-Process -Id $proc.Id -Force -ErrorAction SilentlyContinue
			$restart = $true
			break
		}
	}
	if ($restart) { continue }
	Write-Log "process exited; supervisor stops"
	exit 0
}

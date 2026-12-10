' Start ComfyUI on logon, without a console window.
'
' Same shape as dev-server-autostart.vbs: wscript owns nothing, the hidden PowerShell is the
' supervisor (start the server, unload the models after ten idle minutes) and ComfyUI is its
' child. Window style 0 means nothing flashes at logon, and a crash is recorded in
' tools\comfyui-service.log instead of scrolling past in a console nobody is watching.
Set shell = CreateObject("WScript.Shell")
shell.CurrentDirectory = "C:\Projects\inhuman"
shell.Run "powershell.exe -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File ""C:\Projects\inhuman\tools\comfyui-service.ps1""", 0, False

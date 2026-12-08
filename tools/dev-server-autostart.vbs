' Start the local dev-server on logon, without a console window.
' python.exe, not pythonw.exe: the Windows firewall's inbound allow rule is
' bound to python.exe, and a pythonw process would be blocked from the tablet.
' Window style 0 hides the console, so nothing flashes at logon.
Set shell = CreateObject("WScript.Shell")
shell.CurrentDirectory = "C:\Projects\inhuman"
shell.Run """C:\python314\python.exe"" ""tools\dev-server.py"" --port 8787 --dist ""dist"" --logs ""logs""", 0, False

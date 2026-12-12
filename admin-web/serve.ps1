# Lance l'admin web localement
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $root
Write-Host "Admin web: http://127.0.0.1:8787" -ForegroundColor Cyan
Write-Host "Ctrl+C pour arrêter"
Start-Process "http://127.0.0.1:8787"
python -m http.server 8787

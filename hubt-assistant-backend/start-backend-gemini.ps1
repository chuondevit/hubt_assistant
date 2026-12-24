# Helper script to run HUBT Assistant Backend with Google Gemini (Free tier) API.
# Get a free API key at https://aistudio.google.com/apikey
# Run: .\start-backend-gemini.ps1

$ErrorActionPreference = "Stop"

# 1. Start local PostgreSQL if port 5432 is not listening
$pgListening = Get-NetTCPConnection -LocalPort 5432 -State Listen -ErrorAction SilentlyContinue
if (-not $pgListening) {
    $pgCtl = "C:\Users\PC\AppData\Local\Temp\tools\pgsql\bin\pg_ctl.exe"
    $pgData = "C:\Users\PC\AppData\Local\Temp\tools\pgdata"
    $pgLog = "C:\Users\PC\AppData\Local\Temp\tools\pg.log"
    if ((Test-Path $pgCtl) -and (Test-Path $pgData)) {
        Write-Host "Starting PostgreSQL..." -ForegroundColor Cyan
        & $pgCtl -D $pgData -l $pgLog start -o "-p 5432"
        Start-Sleep -Seconds 2
    }
}

# 2. Prompt for Gemini API Key if not already set in this session
if (-not $env:GEMINI_API_KEY) {
    $sec = Read-Host "Nhap GEMINI_API_KEY (Enter de bo qua va chay che do du lieu truc tiep)" -AsSecureString
    $plain = [System.Net.NetworkCredential]::new("", $sec).Password
    if ($plain) {
        $env:GEMINI_API_KEY = $plain
    }
    Remove-Variable sec, plain -ErrorAction SilentlyContinue
}

if (-not $env:GEMINI_MODEL) {
    $env:GEMINI_MODEL = "gemini-flash-lite-latest"
}
if ($env:GEMINI_API_KEY) {
    $env:AI_PROVIDER = "gemini"
    Write-Host "AI Provider: Gemini (model: $env:GEMINI_MODEL)" -ForegroundColor Green
} else {
    $env:AI_PROVIDER = "auto"
    Write-Host "Chua nhap GEMINI_API_KEY -> backend chay o che do du lieu truc tiep (local fallback)." -ForegroundColor Yellow
}

# 3. Ensure JWT_SECRET exists for this session
if (-not $env:JWT_SECRET) {
    $bytes = New-Object byte[] 48
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    $rng.GetBytes($bytes)
    $env:JWT_SECRET = [Convert]::ToBase64String($bytes)
    $rng.Dispose()
    Remove-Variable bytes, rng -ErrorAction SilentlyContinue
    Write-Host "Generated temporary JWT_SECRET for this session." -ForegroundColor Yellow
}

# 4. Placeholder mail properties if unset (spring.mail.test-connection=false)
if (-not $env:MAIL_USERNAME) { $env:MAIL_USERNAME = "not-configured@example.com" }
if (-not $env:MAIL_PASSWORD) { $env:MAIL_PASSWORD = "not-configured" }

Push-Location $PSScriptRoot
try {
    if (Test-Path "target/hubt-assistant-backend.jar") {
        java -jar "target/hubt-assistant-backend.jar"
    } else {
        mvn spring-boot:run
    }
} finally {
    Pop-Location
}

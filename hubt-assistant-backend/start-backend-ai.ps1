# Chạy HUBT Assistant với 2 khóa miễn phí: Groq (nhanh) + Gemini (sâu).
# Lấy khóa:
#   Groq   -> https://console.groq.com/keys
#   Gemini -> https://aistudio.google.com/apikey
# Chạy: .\start-backend-ai.ps1
# Khóa chỉ nằm trong phiên PowerShell này, không ghi vào file, không vào git.

$ErrorActionPreference = "Stop"

# 1. Bật PostgreSQL nếu cổng 5432 chưa mở
$pgListening = Get-NetTCPConnection -LocalPort 5432 -State Listen -ErrorAction SilentlyContinue
if (-not $pgListening) {
    $pgCtl = "C:\Users\PC\AppData\Local\Temp\tools\pgsql\bin\pg_ctl.exe"
    $pgData = "C:\Users\PC\AppData\Local\Temp\tools\pgdata"
    $pgLog = "C:\Users\PC\AppData\Local\Temp\tools\pg.log"
    if ((Test-Path $pgCtl) -and (Test-Path $pgData)) {
        Write-Host "Đang bật PostgreSQL..." -ForegroundColor Cyan
        & $pgCtl -D $pgData -l $pgLog start -o "-p 5432"
        Start-Sleep -Seconds 2
    }
}

function Read-Key([string]$name) {
    $sec = Read-Host "Nhập $name (Enter để bỏ qua)" -AsSecureString
    $plain = [System.Net.NetworkCredential]::new("", $sec).Password
    Remove-Variable sec -ErrorAction SilentlyContinue
    return $plain
}

# 2. Nhập khóa nếu chưa có trong phiên
if (-not $env:GROQ_API_KEY) {
    $key = Read-Key "GROQ_API_KEY"
    if ($key) { $env:GROQ_API_KEY = $key }
    Remove-Variable key -ErrorAction SilentlyContinue
}

if (-not $env:GEMINI_API_KEY) {
    $key = Read-Key "GEMINI_API_KEY"
    if ($key) { $env:GEMINI_API_KEY = $key }
    Remove-Variable key -ErrorAction SilentlyContinue
}

if (-not $env:GROQ_MODEL) { $env:GROQ_MODEL = "llama-3.3-70b-versatile" }
if (-not $env:GEMINI_MODEL) { $env:GEMINI_MODEL = "gemini-flash-lite-latest" }

# 3. Chế độ chia việc
$env:AI_PROVIDER = "auto"
$ready = @()
if ($env:GROQ_API_KEY) { $ready += "Groq ($env:GROQ_MODEL)" }
if ($env:GEMINI_API_KEY) { $ready += "Gemini ($env:GEMINI_MODEL)" }
if ($ready.Count -gt 0) {
    Write-Host ("AI: " + ($ready -join " + ") + " - chia việc tự động") -ForegroundColor Green
} else {
    Write-Host "Chưa có khóa AI -> backend chạy chế độ dữ liệu trực tiếp." -ForegroundColor Yellow
}

# 4. JWT_SECRET tạm cho phiên này
if (-not $env:JWT_SECRET) {
    $bytes = New-Object byte[] 48
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    $rng.GetBytes($bytes)
    $env:JWT_SECRET = [Convert]::ToBase64String($bytes)
    $rng.Dispose()
    Remove-Variable bytes, rng -ErrorAction SilentlyContinue
    Write-Host "Đã tạo JWT_SECRET tạm cho phiên này." -ForegroundColor Yellow
}

# 5. Mail giữ chỗ (spring.mail.test-connection=false)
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

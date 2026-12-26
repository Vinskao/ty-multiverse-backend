$ErrorActionPreference = "Stop"

$projectDir = Resolve-Path "$PSScriptRoot\.."
Set-Location -LiteralPath $projectDir.Path

$env:TYMB_URL = [Environment]::GetEnvironmentVariable("TYMB_URL", "User")
$env:AI_USAGE_INGEST_TOKEN = [Environment]::GetEnvironmentVariable("AI_USAGE_INGEST_TOKEN", "User")
$env:AI_USAGE_SOURCE_DEVICE = [Environment]::GetEnvironmentVariable("AI_USAGE_SOURCE_DEVICE", "User")

if (-not $env:TYMB_URL) {
    $env:TYMB_URL = "https://tymultiverse.cc/tymb"
}

if (-not $env:AI_USAGE_SOURCE_DEVICE) {
    $env:AI_USAGE_SOURCE_DEVICE = $env:COMPUTERNAME
}

# Through the website: this PC cannot reach the database.
# Failures must show in Task Scheduler, so pass the exit code on.
python "$PSScriptRoot\sync_ccusage_to_db.py"
exit $LASTEXITCODE

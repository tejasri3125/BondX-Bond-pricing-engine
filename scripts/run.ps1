# One-command local run on Windows (no Docker). Usage:  .\scripts\run.ps1 [serve|evaluate|benchmark]
# Requires JDK 21 and Node 20+ on PATH. Maven is fetched by the pinned wrapper (mvnw.cmd).
param([ValidateSet('serve', 'evaluate', 'benchmark')][string]$Mode = 'serve')
$ErrorActionPreference = 'Stop'
Set-Location (Join-Path $PSScriptRoot '..')

if (-not (Test-Path 'src/frontend/dist/index.html') -or $env:REBUILD_UI) {
    Write-Host '==> Building frontend'
    Push-Location src/frontend
    npm ci --no-audit --no-fund; if ($LASTEXITCODE -ne 0) { throw 'npm ci failed' }
    npm run build; if ($LASTEXITCODE -ne 0) { throw 'frontend build failed' }
    Pop-Location
}

Write-Host '==> Building backend (tests skipped; run .\scripts\test.ps1 for the suite)'
.\mvnw.cmd -B -q -DskipTests package
if ($LASTEXITCODE -ne 0) { throw 'maven build failed' }

Write-Host "==> Starting BondX in '$Mode' mode"
java -jar target/bondx.jar "--bondx.mode=$Mode"
exit $LASTEXITCODE

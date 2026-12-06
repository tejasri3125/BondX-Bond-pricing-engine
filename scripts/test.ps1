# Full test suite on Windows: frontend Vitest + backend JUnit 5.
$ErrorActionPreference = 'Stop'
Set-Location (Join-Path $PSScriptRoot '..')
Push-Location src/frontend
npm ci --no-audit --no-fund; if ($LASTEXITCODE -ne 0) { throw 'npm ci failed' }
npm test; if ($LASTEXITCODE -ne 0) { throw 'frontend tests failed' }
Pop-Location
.\mvnw.cmd -B test
exit $LASTEXITCODE

# Runs the benchmark harness and writes benchmarks/results/. Extra arguments are passed to the application.
$ErrorActionPreference = 'Stop'
Set-Location (Join-Path $PSScriptRoot '..')
if (-not (Test-Path 'target/bondx.jar')) {
    .\mvnw.cmd -B -q -DskipTests package
    if ($LASTEXITCODE -ne 0) { throw 'maven build failed' }
}
java -jar target/bondx.jar --bondx.mode=benchmark @args
exit $LASTEXITCODE

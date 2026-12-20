$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$workspace = Split-Path -Parent (Split-Path -Parent $root)
$compiler = Join-Path $workspace 'kobol\compiler\build\install\compiler\bin\compiler.bat'
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.11.10-hotspot'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
$examples = Split-Path -Parent $root
& (Join-Path $examples 'gradlew.bat') -p $examples ':order-service:prepareOrderKobolDependencies' --no-daemon --console=plain
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

& (Join-Path $workspace 'kobol\gradlew.bat') -p (Join-Path $workspace 'kobol') :compiler:installDist --no-daemon --console=plain
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Push-Location (Join-Path $root 'kobol')
& $compiler test
$code = $LASTEXITCODE
Pop-Location
exit $code

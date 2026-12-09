param(
    [string]$Edt = 'C:/EDT/installations/1C_EDT 2026.1/1cedt',
    [string]$Jdk = 'C:/Program Files/Axiom/AxiomJDK-Pro-17-Full'
)

$ErrorActionPreference = 'Stop'
$Edt = (Resolve-Path -LiteralPath $Edt).Path
$configuration = Join-Path $Edt 'configuration/org.eclipse.equinox.simpleconfigurator'
$dependencyPattern = '^(org\.eclipse\.(core\.(commands|resources|runtime)|equinox\.(common|preferences|registry)|osgi|emf\.(common|ecore)|jdt\.core\.compiler\.batch|jface|swt\.win32\.win32\.x86_64|ui(\.(workbench|navigator))?)|org\.osgi\.service\.prefs|com\._1c\.g5\.v8\.dt\.metadata)$'
$dependencies = @{}
foreach ($line in Get-Content -LiteralPath (Join-Path $configuration 'bundles.info')) {
    $bundle = $line.Split(',')
    if ($bundle[0] -match $dependencyPattern) {
        $location = [uri]::new($bundle[2], [UriKind]::RelativeOrAbsolute)
        if ($location.IsAbsoluteUri) {
            $dependencies[$bundle[0]] = $location.LocalPath
        } else {
            $dependencies[$bundle[0]] = Join-Path $Edt $bundle[2]
        }
    }
}

$staging = Join-Path ([IO.Path]::GetTempPath()) ([guid]::NewGuid().ToString())
New-Item -ItemType Directory -Path $staging | Out-Null
try {
    $sources = Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot 'src') -Recurse -Filter '*.java'
    & (Join-Path $Jdk 'bin/java.exe') -jar $dependencies['org.eclipse.jdt.core.compiler.batch'] -17 -proc:none -encoding UTF-8 -classpath ($dependencies.Values -join ';') -d $staging $sources.FullName
    if ($LASTEXITCODE -ne 0) { throw "Компилятор Eclipse завершился с кодом $LASTEXITCODE" }
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'plugin.xml') -Destination $staging
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'icons') -Destination $staging -Recurse
    $dist = Join-Path $PSScriptRoot 'dist'
    New-Item -ItemType Directory -Path $dist -Force | Out-Null
    $manifest = Join-Path $PSScriptRoot 'META-INF/MANIFEST.MF'
    $version = (Select-String -LiteralPath $manifest -Pattern '^Bundle-Version: ([0-9.]+)$').Matches[0].Groups[1].Value
    $jar = Join-Path $dist "local.edt.navigator.pin_${version}.jar"
    & (Join-Path $Jdk 'bin/jar.exe') --create --file $jar --manifest $manifest -C $staging .
    if ($LASTEXITCODE -ne 0) { throw "jar завершился с кодом $LASTEXITCODE" }
    Write-Output $jar
} finally {
    [IO.Directory]::Delete($staging, $true)
}

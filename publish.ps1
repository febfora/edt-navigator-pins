param(
    [string]$Edt = 'C:/EDT/installations/1C_EDT 2026.1/1cedt',
    [string]$Jdk = 'C:/Program Files/Axiom/AxiomJDK-Pro-17-Full'
)

$ErrorActionPreference = 'Stop'
$Edt = (Resolve-Path -LiteralPath $Edt).Path
$jar = & (Join-Path $PSScriptRoot 'build.ps1') -Edt $Edt -Jdk $Jdk
$version = [IO.Path]::GetFileNameWithoutExtension($jar).Split('_')[-1]
$bundlesInfo = Join-Path $Edt 'configuration/org.eclipse.equinox.simpleconfigurator/bundles.info'
$bundles = Get-Content -LiteralPath $bundlesInfo
$framework = ($bundles -match '^org\.eclipse\.osgi,' -split ',')[2]
$compatibility = ($bundles -match '^org\.eclipse\.osgi\.compatibility\.state,' -split ',')[2]
$configurator = ($bundles -match '^org\.eclipse\.equinox\.simpleconfigurator,' -split ',')[2]
$launcher = Get-ChildItem -LiteralPath (Join-Path $Edt 'plugins') -Filter 'org.eclipse.equinox.launcher_*.jar' | Select-Object -First 1
$java = Join-Path $Jdk 'bin/java.exe'

$stage = Join-Path ([IO.Path]::GetTempPath()) ([guid]::NewGuid().ToString())
$config = Join-Path $stage 'configuration'
$site = Join-Path $stage 'repository'
$source = Join-Path $stage 'source'
$plugins = Join-Path $source 'plugins'
$feature = Join-Path $source "features/local.edt.navigator.pin.install_${version}"
New-Item -ItemType Directory -Path $config, $site, $plugins, $feature | Out-Null
try {
    $runtimePattern = '^(#|(bcpg|bcpkix|bcprov|bcutil|jakarta\.(activation-api|servlet-api)|org\.sat4j\.(core|pb)|org\.osgi\.[^,]+|org\.eclipse\.(osgi(\.services)?|core\.(runtime|jobs|contenttype)|equinox\.(app|common|preferences|registry|security|frameworkadmin(\.equinox)?|simpleconfigurator(\.manipulator)?|p2\.(core|artifact\.repository|metadata|metadata\.repository|repository(\.tools)?|publisher(\.eclipse)?|director(\.app)?|engine|touchpoint\.(eclipse|natives)|garbagecollector|jarprocessor)))|org\.apache\.(felix\.scr|commons\.[^,]+)|org\.tukaani\.xz),)'
    $bundles | Where-Object { $_ -match $runtimePattern } | ForEach-Object {
        if ($_ -match '^(org\.apache\.felix\.scr|org\.eclipse\.core\.runtime),') {
            $_ -replace ',\d+,(true|false)$', ',4,true'
        } else {
            $_
        }
    } |
        Set-Content -LiteralPath (Join-Path $config 'bundles.info') -Encoding utf8
    @"
osgi.framework=$framework
osgi.framework.extensions=reference:$compatibility
osgi.bundles=reference:${configurator}@1:start
org.eclipse.equinox.simpleconfigurator.configUrl=file:bundles.info
osgi.bundles.defaultStartLevel=4
eclipse.p2.data.area=@config.dir/p2
"@ | Set-Content -LiteralPath (Join-Path $config 'config.ini') -Encoding ascii
    Copy-Item -LiteralPath $jar -Destination $plugins
    @"
<?xml version="1.0" encoding="UTF-8"?>
<feature id="local.edt.navigator.pin.install" label="Закрепление объектов в навигаторе EDT" version="$version">
    <description>Фильтр и быстрый переход к закреплённым объектам в проектах EDT.</description>
    <plugin id="local.edt.navigator.pin" version="$version" unpack="false"/>
</feature>
"@ | Set-Content -LiteralPath (Join-Path $feature 'feature.xml') -Encoding utf8
    $repository = ([uri]$site).AbsoluteUri
    $launch = @('-Declipse.application.launchDefault=true', '-jar', $launcher.FullName, '-install', $stage, '-configuration', $config, '-data', '@none', '-nosplash', '-consoleLog')
    & $java @launch -application org.eclipse.equinox.p2.publisher.FeaturesAndBundlesPublisher -metadataRepository $repository -artifactRepository $repository -source $source -publishArtifacts
    if ($LASTEXITCODE -ne 0 -or !(Test-Path -LiteralPath (Join-Path $site 'content.xml'))) {
        throw 'Не удалось создать репозиторий p2.'
    }
    $dist = Split-Path -Parent $jar
    $localSite = Join-Path $dist "edt-navigator-pin-site-$version"
    New-Item -ItemType Directory -Path $localSite -Force | Out-Null
    Copy-Item -Path (Join-Path $site '*') -Destination $localSite -Recurse -Force
    $localUri = ([uri]$localSite).AbsoluteUri
    $listed = & $java @launch -application org.eclipse.equinox.p2.director -repository $localUri -list 'local.edt.navigator.pin.install.feature.group'
    if ($LASTEXITCODE -ne 0 -or $listed -notcontains "local.edt.navigator.pin.install.feature.group=$version") {
        throw "p2 не нашёл плагин в локальном репозитории. $listed"
    }
    $mirror = Join-Path $stage 'mirror'
    & $java @launch -application org.eclipse.equinox.p2.artifact.repository.mirrorApplication -source ([uri]$localSite).ToString() -destination ([uri]$mirror).ToString()
    if ($LASTEXITCODE -ne 0) { throw 'p2 не удалось забрать артефакты из локального репозитория.' }
    foreach ($artifact in @("plugins/local.edt.navigator.pin_$version.jar", "features/local.edt.navigator.pin.install_$version.jar")) {
        $expected = (Get-FileHash -LiteralPath (Join-Path $localSite $artifact)).Hash
        $actual = (Get-FileHash -LiteralPath (Join-Path $mirror $artifact)).Hash
        if ($expected -ne $actual) { throw "Контрольная сумма артефакта $artifact не совпала." }
    }
    $archive = Join-Path $dist 'edt-navigator-pin-update-site.zip'
    Compress-Archive -Path (Join-Path $localSite '*') -DestinationPath $archive -Force
    Write-Output $localSite, $archive
} finally {
    [IO.Directory]::Delete($stage, $true)
}

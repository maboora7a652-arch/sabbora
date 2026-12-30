<#
Publishes a new version: .\release.ps1 1.1.0
First write what is new under "## 1.1.0" in CHANGELOG.md. People see those lines in the program.
GitHub then tests, builds and publishes it, which takes about a quarter of an hour.
#>
param([Parameter(Mandatory)][ValidatePattern('^\d{1,2}\.\d{1,2}\.\d{1,2}$')][string]$Version)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

function Invoke-Git { & git @args; if ($LASTEXITCODE) { throw "git $args did not work" } }
function Test-Published($Version) {
    try {
        Invoke-WebRequest "https://github.com/maboora7a652-arch/sabbora/releases/download/v$Version/update.json" -Method Head -UseBasicParsing | Out-Null
        $true
    } catch {
        # Anything but a clear "not found" stops the release.
        if (-not $_.Exception.Response -or [int]$_.Exception.Response.StatusCode -ne 404) { throw }
        $false
    }
}

$properties = Join-Path $PSScriptRoot 'gradle.properties'
$text = [IO.File]::ReadAllText($properties)
$old = [version][regex]::Match($text, '(?m)^sabbora\.version=([\d.]+)').Groups[1].Value
# One whose tests failed has a tag but was never published, and can be tried again.
if (Test-Published $Version) { throw "$Version is published already" }
if ([version]$Version -lt $old) { throw "$Version is older than $old" }
if ([IO.File]::ReadAllText((Join-Path $PSScriptRoot 'CHANGELOG.md')) -notmatch "(?m)^## $([regex]::Escape($Version))\s*$") {
    throw "Write what is new under '## $Version' in CHANGELOG.md first"
}
if ((& git rev-parse --abbrev-ref HEAD) -ne 'main') { throw 'Releases are made from main' }

[IO.File]::WriteAllText($properties, ($text -replace '(?m)^sabbora\.version=[\d.]+', "sabbora.version=$Version"))
Invoke-Git add -A
& git diff --cached --quiet
if ($LASTEXITCODE) { Invoke-Git commit -m "Version $Version" }
Invoke-Git tag --force "v$Version"
Invoke-Git push origin main "+refs/tags/v$Version"
"Version $Version is on its way: https://github.com/maboora7a652-arch/sabbora/actions"

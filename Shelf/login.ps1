$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot

function Test-ShelfNetwork {
    try {
        $indices = @(Get-NetAdapter -Physical | Where-Object Status -eq 'Up' |
            Select-Object -ExpandProperty InterfaceIndex)
        if (!$indices.Count) { return $false }
        $addresses = Get-NetIPAddress -AddressFamily IPv4 -AddressState Preferred
        foreach ($address in $addresses) {
            if ($address.InterfaceIndex -in $indices -and !$address.SkipAsSource -and
                $address.IPAddress -notmatch '^(127\.|169\.254\.|0\.)') { return $true }
        }
    } catch { return $false }
    return $false
}

$pending = Join-Path $PSScriptRoot 'work/login.pending'
Set-Content -LiteralPath $pending -Value $PID
while ((Get-Content -LiteralPath $pending -ErrorAction SilentlyContinue) -eq "$PID") {
    if (Test-ShelfNetwork) {
        if ((Get-Content -LiteralPath $pending -ErrorAction SilentlyContinue) -ne "$PID") { return }
        Remove-Item -LiteralPath $pending -ErrorAction SilentlyContinue
        & "$PSScriptRoot\start.ps1"
        return
    }
    Start-Sleep -Seconds 10
}

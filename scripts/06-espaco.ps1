# So LEITURA: mostra o que ocupa armazenamento e RAM na TV. Nao altera nada.
# Uso: .\scripts\06-espaco.ps1
# Salva tudo em backups\espaco-<data>.txt para revisar depois.
param([string]$Tv)
. "$PSScriptRoot\common.ps1"
Connect-Tv $Tv
$out = Join-Path $Script:Backups ("espaco-" + (Get-Date -Format 'yyyyMMdd-HHmmss') + '.txt')
New-Item -ItemType Directory -Force -Path $Script:Backups | Out-Null

function Say([string]$s, [string]$color = 'Gray') { Write-Host $s -ForegroundColor $color; $s | Out-File $out -Append -Encoding utf8 }
function Arr([string[]]$lines, [string]$name) {
    $l = $lines | Where-Object { $_ -like "${name}: *" } | Select-Object -First 1
    if (-not $l) { return @() }
    return @((($l -replace "^${name}: \[", '') -replace '\]$', '') -split ',' | ForEach-Object { $_.Trim().Trim('"') })
}

Say '=== Armazenamento interno ===' Yellow
Say ("" + ((Invoke-Tv df -h /data | Select-Object -Last 1) -replace '\s+', ' '))
$m = Invoke-Tv cat /proc/meminfo
$tot = ($m | Select-String '^MemTotal:\s+(\d+)').Matches.Groups[1].Value
$av = ($m | Select-String '^MemAvailable:\s+(\d+)').Matches.Groups[1].Value
if ($tot -and $av) { Say ("RAM livre: {0} MB de {1} MB" -f [int]([int64]$av / 1024), [int]([int64]$tot / 1024)) }

# Tamanho por app (o Android recalcula isso cerca de 1x por dia)
$ds = @(Invoke-Tv dumpsys diskstats)
$names = Arr $ds 'Package Names'; $app = Arr $ds 'App Sizes'; $data = Arr $ds 'App Data Sizes'; $cache = Arr $ds 'Cache Sizes'
$third = @(Get-TvPackages '-3')
$disabled = @(Get-TvPackages '-d')
Say ''
Say '=== Apps que mais ocupam armazenamento (MB: app + dados + cache) ===' Yellow
if ($names.Count -gt 0 -and $names.Count -eq $app.Count) {
    $rows = for ($i = 0; $i -lt $names.Count; $i++) {
        $a = [int64]$app[$i]; $d = if ($i -lt $data.Count) { [int64]$data[$i] } else { 0 }; $c = if ($i -lt $cache.Count) { [int64]$cache[$i] } else { 0 }
        [pscustomobject]@{ Pkg = $names[$i]; Total = $a + $d; App = $a; Dados = $d; Cache = $c }
    }
    foreach ($r in ($rows | Sort-Object Total -Descending | Select-Object -First 25)) {
        $tag = @()
        if ($third -contains $r.Pkg) { $tag += 'instalado por voce' } else { $tag += 'de fabrica' }
        if ($disabled -contains $r.Pkg) { $tag += 'CONGELADO' }
        Say ("  {0,6:N0} MB  {1,-48} (dados {2:N0}, cache {3:N0}) {4}" -f ($r.Total / 1MB), $r.Pkg, ($r.Dados / 1MB), ($r.Cache / 1MB), ($tag -join ', '))
    }
} else {
    Say '  (o Android ainda nao calculou os tamanhos; rode de novo amanha ou veja Configuracoes > Apps)'
}

Say ''
Say '=== Apps instalados por voce ===' Yellow
foreach ($p in ($third | Sort-Object)) {
    $st = if ($disabled -contains $p) { 'congelado' } else { 'ativo' }
    Say ("  {0,-45} {1}" -f $p, $st)
}

Say ''
Say '=== Quem mais usa RAM agora ===' Yellow
$mem = @(Invoke-Tv dumpsys meminfo)
$i = [array]::IndexOf($mem, ($mem | Where-Object { $_ -match 'Total PSS by process' } | Select-Object -First 1))
if ($i -ge 0) { $mem[($i + 1)..($i + 15)] | Where-Object { $_ -match 'K:' } | ForEach-Object { Say ("  " + $_.Trim()) } }

Write-Host ''
Write-Host "Nada foi alterado. Relatorio salvo em: $out" -ForegroundColor Green

$ErrorActionPreference = 'Continue'
$Gateway = 'http://localhost:8085'
$failures = @()

function Call([string]$method, [string]$path, [string]$token) {
    $args = @('-sS', '-X', $method, "$Gateway$path", '-w', "`n%{http_code}")
    if ($token) { $args += @('-H', "Authorization: Bearer $token") }
    $raw = & curl.exe @args 2>$null | Out-String
    $lines = $raw.TrimEnd("`r", "`n") -split "`n"
    $code = [int]($lines[-1])
    return @{ Code = $code; Text = ($lines[0..($lines.Count - 2)] -join "`n") }
}

function Login([string]$username, [string]$password) {
    $body = @{ username = $username; password = $password } | ConvertTo-Json -Compress
    $raw = $body | curl.exe -sS -X POST "$Gateway/auth/login" -H 'Content-Type: application/json' -d "@-"
    return ($raw | ConvertFrom-Json).accessToken
}

Write-Host 'Waiting for gateway health...'
for ($i = 0; $i -lt 30; $i++) {
    try {
        $health = Call 'GET' '/actuator/health' $null
        if ($health.Code -eq 200 -or $health.Text -match 'UP') { break }
    } catch { }
    Start-Sleep -Seconds 2
}

$tokens = @{
    ADMIN = Login 'admin' 'admin123'
    TEACHER = Login 'teacher' 'teacher123'
    STUDENT = Login 'student' 'student123'
}

$loginRaw = '{"username":"teacher","password":"teacher123"}' | curl.exe -sS -X POST "$Gateway/auth/login" -H 'Content-Type: application/json' -d "@-"
$expiresIn = ($loginRaw | ConvertFrom-Json).expiresIn
Write-Host "JWT expiresIn=$expiresIn seconds"
if ([int]$expiresIn -lt 3600) { $failures += "JWT session too short: $expiresIn s" }

$getPaths = @(
    '/api/notifications?limit=5',
    '/api/analytics/summary',
    '/api/v1/students?page=0&size=50',
    '/api/v1/courses?page=0&size=50',
    '/api/v1/results',
    '/api/v1/enrollments',
    '/api/v1/academic/exams',
    '/api/v1/exams/sessions',
    '/api/v1/exams/101/questions',
    '/api/v1/certification-requests',
    '/api/v1/certification-requests/eligibility/1',
    '/api/rooms',
    '/api/reservations'
)

foreach ($role in @('ADMIN', 'TEACHER', 'STUDENT')) {
    $token = $tokens[$role]
    foreach ($path in $getPaths) {
        $result = Call 'GET' $path $token
        $expected = if ($path -eq '/api/v1/certification-requests/eligibility/1') { @(200, 202, 404, 503) } else { @(200, 201, 204) }
        if ($expected -notcontains $result.Code) {
            $failures += "$role GET $path -> $($result.Code): $($result.Text.Substring(0, [Math]::Min(160, $result.Text.Length)))"
        }
    }
    $me = Call 'GET' '/api/v1/students/me' $token
    if ($role -eq 'STUDENT' -and $me.Code -ne 200) { $failures += "STUDENT GET /students/me -> $($me.Code)" }
}

# Student forbidden writes must be 403 but must not break the session.
$forbidden = Call 'POST' '/api/v1/exams/sessions/14/open' $tokens.STUDENT
Write-Host "STUDENT open session -> $($forbidden.Code) (expected 403)"
if ($forbidden.Code -ne 403) { $failures += "STUDENT open session -> $($forbidden.Code), expected 403" }
$after = Call 'GET' '/api/rooms' $tokens.STUDENT
if ($after.Code -ne 200) { $failures += "Session broken after 403: GET /api/rooms -> $($after.Code)" }

if ($failures.Count -eq 0) {
    Write-Host '=== UI SMOKE: 0 failure ==='
} else {
    Write-Host "=== UI SMOKE: $($failures.Count) failure(s) ==="
    $failures | ForEach-Object { Write-Host "FAIL $_" }
    exit 1
}

# =============================================================================
# EduCampus - end-to-end smoke test (PowerShell)
# Prérequis : docker compose up -d --build  (stack démarrée et healthy)
# Usage     : powershell -ExecutionPolicy Bypass -File scripts/demo-e2e.ps1
# =============================================================================

$ErrorActionPreference = 'Continue'
$Gateway = if ($env:GATEWAY_URL) { $env:GATEWAY_URL } else { 'http://localhost:8085' }
$Jaeger  = if ($env:JAEGER_URL) { $env:JAEGER_URL } else { 'http://localhost:16686' }

$failures = 0
function Check([string]$label, [bool]$ok, [string]$detail = '') {
    $mark = if ($ok) { 'PASS' } else { 'FAIL' }
    if (-not $ok) { $script:failures++ }
    Write-Host ("[{0}] {1}{2}" -f $mark, $label, $(if ($detail) { " - $detail" } else { '' }))
}

function Call([string]$method, [string]$path, [string]$token, $body) {
    # NB: $args est une variable automatique dans les fonctions PowerShell : ne pas la réutiliser.
    $curlArgs = @('-sS', '-X', $method, "$Gateway$path", '-H', 'Content-Type: application/json', '-w', "`n%{http_code}")
    if ($token) { $curlArgs += @('-H', "Authorization: Bearer $token") }
    if ($null -ne $body) {
        # Passage par stdin (-d @-) : PowerShell 5.1 mangle les guillemets des JSON
        # passes en argument natif, ce qui produit un corps invalide.
        $curlArgs += @('-d', '@-')
        # -InputObject conserve les tableaux JSON (un tableau d'une seule reponse
        # doit rester [...] ; avec le pipeline, PowerShell 5.1 le reduction a {}).
        $jsonBody = ConvertTo-Json -InputObject $body -Compress -Depth 10
        $raw = $jsonBody | & curl.exe @curlArgs 2>$null | Out-String
    } else {
        $raw = & curl.exe @curlArgs 2>$null | Out-String
    }
    $lines = $raw.TrimEnd("`r", "`n") -split "`n"
    $code = [int]($lines[-1])
    $text = ($lines[0..($lines.Count - 2)] -join "`n")
    $json = $null
    try { $json = $text | ConvertFrom-Json } catch { }
    return @{ Code = $code; Text = $text; Json = $json }
}

Write-Host "=== EduCampus E2E ($Gateway) ==="

# Attendre que les applications Spring Boot soient réellement prêtes (les conteneurs
# 'Up' ne garantissent pas que Tomcat ait fini de démarrer).
function Wait-Ready([string]$url, [string]$label) {
    for ($i = 0; $i -lt 45; $i++) {
        $code = & curl.exe -sS -o NUL -w '%{http_code}' --max-time 2 $url 2>$null
        if ("$code" -eq '200') { Write-Host "[READY] $label"; return $true }
        Start-Sleep -Seconds 2
    }
    Write-Host "[TIMEOUT] $label ($url)"
    return $false
}
Wait-Ready 'http://localhost:8084/actuator/health' 'auth-service'    | Out-Null
Wait-Ready 'http://localhost:8081/actuator/health' 'academic-service' | Out-Null
Wait-Ready 'http://localhost:8082/actuator/health' 'smartspace'      | Out-Null
Wait-Ready "$Gateway/actuator/health" 'api-gateway'                   | Out-Null

# --- 1. Auth : login / RBAC / register ---------------------------------------
$admin = Call 'POST' '/auth/login' $null @{ username = 'admin'; password = 'admin123' }
Check 'Login admin (200 + JWT Bearer ADMIN)' ($admin.Code -eq 200 -and $admin.Json.roles -contains 'ADMIN')
$adminToken = $admin.Json.accessToken

$student = Call 'POST' '/auth/login' $null @{ username = 'student'; password = 'student123' }
Check 'Login student (200 + JWT STUDENT)' ($student.Code -eq 200 -and $student.Json.roles -contains 'STUDENT')
$studentToken = $student.Json.accessToken

$teacher = Call 'POST' '/auth/login' $null @{ username = 'teacher'; password = 'teacher123' }
Check 'Login teacher (200 + JWT TEACHER)' ($teacher.Code -eq 200 -and $teacher.Json.roles -contains 'TEACHER')
$teacherToken = $teacher.Json.accessToken

$anonymous = Call 'GET' '/api/v1/students?page=0&size=1' $null $null
Check 'Route protegee sans token (401)' ($anonymous.Code -eq 401) "code=$($anonymous.Code)"

$forbidden = Call 'POST' '/api/v1/students' $studentToken @{
    studentNumber = 'ETUDEMO999'; firstName = 'Demo'; lastName = 'Student'
    email = 'demo@educampus.fr'; dateOfBirth = '2000-01-01'; level = 1
}
Check 'RBAC : etudiant ne peut pas creer un etudiant (403)' ($forbidden.Code -eq 403) "code=$($forbidden.Code)"

$unique = 'demo' + [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()
$registered = Call 'POST' '/auth/register' $null @{ username = $unique; password = 'secret123'; roles = @('ADMIN') }
Check 'Register (200, roles force a STUDENT)' ($registered.Code -eq 200 -and $registered.Json.roles.Count -eq 1 -and $registered.Json.roles[0] -eq 'STUDENT') "code=$($registered.Code)"

$duplicate = Call 'POST' '/auth/register' $null @{ username = $unique; password = 'secret123' }
Check 'Register doublon (409)' ($duplicate.Code -eq 409) "code=$($duplicate.Code)"

$bannedHeader = & curl.exe -sS -o NUL -w '%{http_code}' -H "Authorization: Bearer $adminToken" -H 'X-Roles: ADMIN' -H 'X-User: attacker' "$Gateway/api/v1/students?page=0&size=1"
Check 'En-tetes X-User/X-Roles ignores par la gateway' ("$bannedHeader" -eq '200') "code=$bannedHeader"

# Chaine d'identite : claim JWT studentNumber -> header gateway -> /students/me
$myProfile = Call 'GET' '/api/v1/students/me' $studentToken $null
Check 'JWT studentNumber -> GET /students/me' ($myProfile.Code -eq 200 -and $myProfile.Json.studentNumber) "code=$($myProfile.Code) no=$($myProfile.Json.studentNumber)"
$myStudentId = if ($myProfile.Json.id) { [int]$myProfile.Json.id } else { 1 }

# Le depot SOAP persiste les demandes dans PostgreSQL (volume admin_data) : une
# demande en attente laisse par une execution precedente declencherait la regle
# metier "une seule demande en cours" (fault SOAP -> fallback 503). On nettoie
# donc l'etat de demo avant de rejouer le parcours ; la regle SOAP reste intacte.
$soapStudent = $myProfile.Json.studentNumber
if ($soapStudent) {
    $null = & docker exec educampus-postgres-admin psql -U admin -d administration_db `
        -c "DELETE FROM university_admin.certification_requests WHERE student_id = '$soapStudent' AND status IN ('SUBMITTED','IN_REVIEW')" 2>$null | Out-String
    if ($LASTEXITCODE -ne 0) { Write-Host '[WARN] Nettoyage SOAP impossible (docker exec)' }
}

$myCert = Call 'POST' '/api/v1/certification-requests' $studentToken @{
    studentId = $myStudentId; certificationType = 'ENROLLMENT_CERTIFICATE'
}
Check 'Etudiant : demande attestation relayee vers SOAP' ($myCert.Code -eq 202) "code=$($myCert.Code)"

$certRegistry = Call 'GET' '/api/v1/certification-requests' $studentToken $null
$certCount = if ($null -eq $certRegistry.Json) { 0 } else { @($certRegistry.Json).Count }
Check 'Registre des demandes SOAP alimente' ($certRegistry.Code -eq 200 -and $certCount -gt 0) "items=$certCount"

# --- 2. REST / orchestration -------------------------------------------------
$students = Call 'GET' '/api/v1/students?page=0&size=5' $adminToken $null
Check 'REST Academic : liste etudiants (200)' ($students.Code -eq 200 -and $students.Json.content.Count -gt 0) "count=$($students.Json.content.Count)"

$courses = Call 'GET' '/api/v1/courses?page=0&size=5' $adminToken $null
Check 'REST Academic : liste cours (200)' ($courses.Code -eq 200) "code=$($courses.Code)"

# Preparation d'examen : REST academic (metadonnees) + facade REST du meme
# ExamAuthoringService que les RPC gRPC CreateQuestion / CreateExamSession.
$newExam = Call 'POST' '/api/v1/academic/exams' $teacherToken @{
    courseId = 1; title = 'E2E Architectures SOA'; examDate = '2026-12-15'
    durationMin = 60; maxGrade = 20.0
}
Check 'Enseignant : definition examen REST Academic (201)' ($newExam.Code -eq 201 -and $newExam.Json.id) "code=$($newExam.Code)"
$examId = if ($newExam.Json.id) { [int]$newExam.Json.id } else { 101 }

$newQuestion = Call 'POST' '/api/v1/exams/questions' $teacherToken @{
    examId = $examId; questionNumber = 1; type = 'MCQ'
    text = 'Quel protocole utilise des messages binaires protobuf ?'
    maxPoints = 20.0
    options = @(
        @{ optionLetter = 'A'; optionText = 'gRPC'; isCorrect = $true },
        @{ optionLetter = 'B'; optionText = 'SOAP'; isCorrect = $false }
    )
    referenceAnswers = @()
}
Check 'Enseignant : question + options via facade REST/gRPC (201)' ($newQuestion.Code -eq 201 -and $newQuestion.Json.id) "code=$($newQuestion.Code)"

$newSession = Call 'POST' '/api/v1/exams/sessions' $teacherToken @{
    examId = $examId; studentId = $myStudentId; roomId = 1; maxScore = 20.0; durationMin = 30
}
Check 'Enseignant : session preparee pour son etudiant (201)' ($newSession.Code -eq 201 -and $newSession.Json.id) "code=$($newSession.Code)"

$sessionId = if ($newSession.Json.id) { [int]$newSession.Json.id } else { 1 }

# L'etudiant ne doit pas pouvoir ouvrir sa propre session : c'est l'enseignant
# qui fixe l'echeance serveur et declenche la notification Kafka.
$studentOpen = Call 'POST' "/api/v1/exams/sessions/$sessionId/open" $studentToken @{}
Check 'RBAC : etudiant ne peut pas ouvrir la session (403)' ($studentOpen.Code -eq 403) "code=$($studentOpen.Code)"

$openedSession = Call 'POST' "/api/v1/exams/sessions/$sessionId/open" $teacherToken @{}
Check 'Enseignant : ouverture avec echeance serveur (200)' ($openedSession.Code -eq 200 -and $openedSession.Json.endsAt -and $openedSession.Json.status -eq 'IN_PROGRESS') "code=$($openedSession.Code) endsAt=$($openedSession.Json.endsAt)"

$rooms = Call 'GET' '/api/rooms' $adminToken $null
Check 'gRPC Smart Space : liste salles via gateway (200)' ($rooms.Code -eq 200) "code=$($rooms.Code)"

# L'endpoint attend l'ID numerique de l'etudiant (1 = ETU2025101 dans le seed).
$eligibility = Call 'GET' '/api/v1/certification-requests/eligibility/1' $adminToken $null
Check 'SOAP University Administration : eligibilite (200)' ($eligibility.Code -eq 200) "code=$($eligibility.Code)"

# --- 3. Pont REST -> gRPC (deadline 5s) --------------------------------------
# La session et la question viennent d'etre creees via les endpoint REST reels :
# aucune insertion SQL directe, le test est rejouable et reflecte le parcours UI.
$questionId = if ($newQuestion.Json.id) { [int]$newQuestion.Json.id } else { 1 }
$optionId = if ($newQuestion.Json.options -and $newQuestion.Json.options.Count -gt 0) {
    [int]$newQuestion.Json.options[0].id
} else { 2 }

# C'est bien l'etudiant (et non l'enseignant) qui passe et soumet l'epreuve.
$studentSubmit = Call 'POST' "/api/v1/exams/sessions/$sessionId/submit?studentId=$myStudentId&examId=$examId" $studentToken @(
    @{ questionId = $questionId; selectedOptionId = $optionId; textResponse = '' }
)
Check 'Etudiant : soumission reelle avant echeance (200)' ($studentSubmit.Code -eq 200) "code=$($studentSubmit.Code) score=$($studentSubmit.Json.totalScore)/$($studentSubmit.Json.maxScore) body=$($studentSubmit.Text)"

$lateSubmit = Call 'POST' "/api/v1/exams/sessions/$sessionId/submit?studentId=$myStudentId&examId=$examId" $studentToken @(
    @{ questionId = $questionId; selectedOptionId = $optionId; textResponse = '' }
)
Check 'Serveur : resoumission refusee (statut terminal)' ($lateSubmit.Code -ne 200) "code=$($lateSubmit.Code)"

# --- 4. Consommateurs Kafka separes, piping vers le frontend -----------------
# Apres un recreate du conteneur, le consumer group peut mettre ~20 s a rejoindre
# le broker : on attend la presence reelle des evenements au lieu d'un sleep fixe.
$notifications = $null
for ($attempt = 0; $attempt -lt 15; $attempt++) {
    Start-Sleep -Seconds 2
    $candidate = Call 'GET' '/api/notifications?limit=10' $adminToken $null
    $candidateCount = if ($null -eq $candidate.Json) { 0 } else { @($candidate.Json).Count }
    if ($candidate.Code -eq 200 -and $candidateCount -gt 0) {
        $notifications = $candidate
        break
    }
}
if ($null -eq $notifications) {
    $notifications = Call 'GET' '/api/notifications?limit=10' $adminToken $null
}
$notifCount = if ($null -eq $notifications.Json) { 0 } else { @($notifications.Json).Count }
Check 'Kafka -> notification-service (evenement exam.graded recu)' ($notifications.Code -eq 200 -and $notifCount -gt 0) "items=$notifCount"
$openedNotifications = @($notifications.Json | Where-Object { $_.type -eq 'SESSION_OPENED' })
Check 'Kafka -> notification-service (session.opened pour l etudiant)' ($openedNotifications.Count -gt 0 -and $openedNotifications[0].studentId -eq $myStudentId) "items=$($openedNotifications.Count)"

# Le flux SSE doit répondre immédiatement (commentaire initial), sinon la console
# navigateur affiche une requête pending puis ERR_EMPTY_RESPONSE / erreur EventSource.
$sseDump = & curl.exe -sS -D - -o NUL --max-time 3 "$Gateway/api/notifications/stream?token=$studentToken" 2>$null | Out-String
$sseStatus = @((($sseDump -split "`r?`n") | Where-Object { $_ -match '^HTTP/' }))
Check 'SSE notifications : reponse 200 immediate (initial flush)' ($sseStatus.Count -gt 0 -and $sseStatus[-1] -match ' 200') "status=$($sseStatus -join ' | ')"

$analytics = Call 'GET' '/api/analytics/summary' $adminToken $null
Check 'Kafka -> analytics-service (statistiques mises a jour)' ($analytics.Code -eq 200 -and $analytics.Json.totalSubmissions -gt 0) "submissions=$($analytics.Json.totalSubmissions)"

# CORS centralise : exactement une valeur Access-Control-Allow-Origin
$corsDump = & curl.exe -sS -D - -o NUL -X OPTIONS "$Gateway/api/analytics/summary" `
    -H 'Origin: http://localhost:4200' -H 'Access-Control-Request-Method: GET' 2>$null | Out-String
$allowOrigin = @((($corsDump -split "`r?`n") | Where-Object { $_ -match '^Access-Control-Allow-Origin:' }))
Check 'CORS : une seule origine autorisee par la gateway' `
    ($allowOrigin.Count -eq 1 -and $allowOrigin[0] -match 'http://localhost:4200') `
    "headers=$($allowOrigin -join ' | ')"

# --- 5. Tracing distribue -----------------------------------------------------
try {
    $services = (& curl.exe -sS --retry 3 --retry-delay 2 --retry-all-errors "$Jaeger/api/services" | ConvertFrom-Json).data
    $expected = @('api-gateway', 'auth-service', 'academic-service', 'smart-space-exam-service',
                  'notification-service', 'analytics-service', 'university-administration')
    $missing = @($expected | Where-Object { $services -notcontains $_ })
    Check 'Jaeger : services traces exportes' ($missing.Count -eq 0) "manquants=$($missing -join ',')"
} catch {
    Check 'Jaeger : services traces exportes' $false $_.Exception.Message
}

Write-Host "=== Resultat : $failures echec(s) ==="
if ($failures -gt 0) { exit 1 }

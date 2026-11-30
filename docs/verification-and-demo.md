# EduCampus — vérification fonctionnelle et démo (sans Kubernetes)

Ce guide décrit comment démarrer la stack complète, vérifier **chaque** brique demandée (REST, SOAP, gRPC, Gateway/JWT/RBAC, Kafka, Jaeger, résilience, frontend authentifié) et reproduire les tests automatisés.

## 1. Démarrage

```powershell
cd <racine du projet>
cp .env.example .env          # ajuster JWT_SECRET si besoin
docker compose up -d --build
docker compose ps
```

Aucun Kubernetes n'est nécessaire : Docker Compose orchestre les 14 services (2 PostgreSQL, ZooKeeper, Kafka, Jaeger, 7 applications Spring Boot, frontend Angular/nginx).

| Accès | URL |
|---|---|
| Frontend | http://localhost:4200 |
| API Gateway | http://localhost:8085 |
| Swagger academic | http://localhost:8085/swagger-ui.html |
| Swagger auth | http://localhost:8084/swagger-ui/index.html |
| Jaeger UI | http://localhost:16686 |

## 2. Test automatisé de bout en bout

```powershell
powershell -ExecutionPolicy Bypass -File scripts/demo-e2e.ps1
```

Le script valide, dans cet ordre :

1. **Authentification** : login `admin/admin123`, `student/student123` et `teacher/teacher123` → JWT `Bearer`, rôles corrects.
2. **Sécurité** : requête `/api/v1/students` sans token → `401` ; étudiant qui tente `POST /students` → `403` ; en-têtes `X-User`/`X-Roles` forgés ignorés par la Gateway.
3. **Inscription** : `POST /auth/register` → `200` avec rôle forcé `STUDENT` même si le client demande `ADMIN` ; doublon → `409`.
4. **REST + SOAP** : listes étudiants/cours via Academic, vérification d'éligibilité via `university-administration` (SOAP `/ws`), puis demande d'attestation du compte étudiant via `POST /api/v1/certification-requests` → `202` et registre Academic alimenté.
5. **Préparation d'examen (enseignant)** : l'enseignant crée un examen, une question avec ses options, puis **prépare une session pour le vrai dossier étudiant** (`studentId` issu de `GET /api/v1/students/me`) via `POST /api/v1/exams/sessions` avec `durationMin`. L'étudiant tente d'ouvrir la session → `403` : seul l'enseignant peut la ouvrir. L'enseignant appelle `POST /api/v1/exams/sessions/{id}/open` : SmartSpace fixe `startedAt`/`endsAt` côté serveur, passe la session en `IN_PROGRESS` et publie `exam.session.opened`.
6. **Passage de l'épreuve (étudiant)** : l'étudiant soumet ses réponses via `POST /api/v1/exams/sessions/{id}/submit?studentId=...&examId=...` ; Academic appelle `smart-space-exam-service:9090` via `ExamService/SubmitExam` (deadline gRPC 5 s). Le serveur vérifie que la session a bien été ouverte par l'enseignant, qu'elle est `IN_PROGRESS`, qu'elle appartient à l'étudiant et que `Instant.now() < endsAt`. Une resoumission est refusée (`400`). Le chrono du navigateur n'est qu'un affichage calculé à partir de `endsAt`.
7. **Kafka** : les services **séparés** `notification-service` (`/api/notifications`) et `analytics-service` (`/api/analytics/summary`) exposent les événements `exam.graded`, `exam.session.opened` et `student.created` consommés depuis Kafka ; le script vérifie la notification d'ouverture pour le bon `studentId`, la notification de correction et la mise à jour des statistiques. Le frontend lit ces REST endpoints et leurs flux SSE (`/api/notifications/stream`, `/api/analytics/stream`) avec le token JWT en query param. Les flux émettent un commentaire initial et un heartbeat pour éviter les `ERR_EMPTY_RESPONSE` / requêtes pending en console.
8. **CORS** : une requête `OPTIONS` préflight avec `Origin: http://localhost:4200` ne renvoie **qu'un seul** header `Access-Control-Allow-Origin` (déduplication centralisée dans la Gateway).
9. **Jaeger** : `GET http://localhost:16686/api/services` contient les 7 services instrumentés (les exporters OTLP utilisent bien `management.otlp.tracing.*` avec l'URL complète `.../v1/traces`, pas les clés `otel.*` ignorées par Spring Boot 3.3).

Résultat attendu : **28 checks PASS** (le contrôle Jaeger possède une branche `try`/`catch`, donc un seul des deux messages est affiché). Le script attend la disponibilité réelle des applications (`/actuator/health`) avant de commencer, crée ses propres examen/question/session via REST et est rejouable plusieurs fois : il purge au préalable les demandes de certification `SUBMITTED`/`IN_REVIEW` du compte de démo dans `administration_db`, car la règle métier SOAP « une seule demande en cours » est conservée (un doublon renverrait légitimement le fallback `503`).

**Résultat observé (29/11/2026, exécution finale après reconstruction complète, puis rejouée après l'audit frontend § 4.1)** : `=== Resultat : 0 echec(s) ===`, 28/28 PASS. Le smoke complémentaire de toutes les routes utilisées par l'UI (`powershell -ExecutionPolicy Bypass -File scripts/ui-smoke.ps1`, 3 rôles × 13 GET + contrôle `403` puis vérification que la session reste valide) donne `=== UI SMOKE: 0 failure ===` avec `expiresIn=28800`. Score de la soumission étudiante `20.0/20.0` (grade `A`), ouverture avec échéance serveur `endsAt`, notifications `SESSION_OPENED` + `exam.graded` reçues par le bon étudiant, analytics `submissions=1`, SSE `200` immédiat et les 7 services présents dans Jaeger. La chaîne de traces vérifiée reste `api-gateway → academic-service → smart-space-exam-service (gRPC)` : la Gateway ne route pas directement vers Smart Space. Le test SSE complémentaire (§ 2.0) a lui aussi été rejoué après la reconstruction : `200` + `completed` sur une session neuve, `200` + `event:error` sur une session déjà soumise.

### 2.0 Vérification live du flux SSE de correction

Une session neuve est créée puis ouverte par l'enseignant via les vrais endpoints REST ; la correction est ensuite demandée par l'étudiant à la Gateway avec `POST /api/v1/exams/sessions/{sessionId}/stream-submit?studentId={id réel}&examId={id réel}`, `Accept: text/event-stream` et le JWT transmis en `Authorization: Bearer` **ou** en `?token=` (les deux variantes ont été vérifiées) :

```text
HTTP/1.1 200 OK
Content-Type: text/event-stream
transfer-encoding: chunked

event:progress
data:{"status":"CORRECTING","progressPercentage":0,"isFinal":false}
event:progress
data:{"status":"CORRECTED","pointsEarned":20.0,"progressPercentage":100,"isFinal":true}
event:completed
data:{"totalScore":20.0,"maxScore":20.0,"grade":"A","passed":true}
```

Le composant Angular lit le flux octet par octet (`fetch` + `response.body.getReader()`) et achemine chaque événement vers l'UI. Si la session est déjà `COMPLETED`, le serveur Smart Space refuse légitimement la resoumission (`INVALID_ARGUMENT`) : la façade Academic émet alors un événement SSE `error` avec le message métier, que le frontend transforme en erreur affichée — plus de `500` vide ni de double log d'exception.

**Preuve live de l'échéance (29/11/2026)** : une session préparée avec `durationMin = 1` a été ouverte par l'enseignant (`endsAt = 20:36:36Z`, `IN_PROGRESS`), puis soumise après 65 s. Le serveur a répondu `400` avec `Exam session 21 is closed: the deadline (...) has passed.` Le chrono du navigateur n'est donc bien qu'un affichage de `endsAt`, pas une simulation locale.

### 2.1 Parcours métier interactifs (frontend)

| Rôle | Parcours réel (aucune donnée simulée) |
|---|---|
| Étudiant | `/academic` → onglet **Cours** → *S'inscrire* (`POST /api/v1/enrollments` avec l'ID issu de `GET /api/v1/students/me`) ; `/smart-space` → **Examens & Sessions** → attend la notification d'ouverture, puis *Passer l'épreuve* sur la session ouverte, réponses aux vraies questions, correction via gRPC + SSE dans le délai serveur `endsAt` ; `/portal` → vérification SOAP puis `POST /api/v1/certification-requests`. |
| Enseignant | `/academic` → *Nouveau Cours* / modifier / supprimer (REST Academic) ; `/smart-space` → **Préparer un Examen** : définition REST (`POST /api/v1/academic/exams`), questions + options via la même logique métier que les RPC gRPC `CreateQuestion`/`CreateResponseOption`, `CreateExamSession` pour préparer la session, puis *Ouvrir et notifier l'étudiant* (`OpenExamSession`). Le chrono n'est pas une simulation côté navigateur : l'enseignant fixe `durationMin`, SmartSpace calcule `endsAt`. |
| Admin | Tout ce qui précède + `/administration` → onglet **Inscriptions & Résultats** : changement de statut, suppression d'inscription, publication/suppression de résultat, vérification SOAP et émission d'attestation. |

Le rattachement compte ↔ dossier étudiant est fait par le claim JWT `studentNumber` : `auth-service` l'injecte, la Gateway le copie dans `X-Student-Number` en écrasant toute valeur forgée par le navigateur, et Academic expose `GET /api/v1/students/me`. Les comptes auto-inscrits sans numéro reçoivent un profil minimal à la première consultation.

### 2.2 Nouveaux endpoints de préparation d'examen

```text
# Définition (REST / academic-service)
GET|POST /api/v1/academic/exams
GET|PUT|DELETE /api/v1/academic/exams/{id}

# Questions, options, sessions — façade REST d'Academic -> gRPC Smart Space
POST /api/v1/exams/questions
PUT|DELETE /api/v1/exams/questions/{questionId}
GET /api/v1/exams/{examId}/questions
GET|POST /api/v1/exams/sessions?studentId=&examId=
GET /api/v1/exams/sessions/{sessionId}
POST /api/v1/exams/sessions/{sessionId}/open            (enseignant seulement : endsAt + Kafka)
POST /api/v1/exams/sessions/{sessionId}/submit           (étudiant concerné, avant endsAt)
POST /api/v1/exams/sessions/{sessionId}/stream-submit    (SSE, étudiant concerné)

# Salles et réservations — façade REST d'Academic -> gRPC Smart Space
GET /api/rooms
GET|POST /api/reservations

# RPC gRPC — educampus.exam.v1.ExamAuthoringService (préparation)
CreateQuestion, CreateResponseOption, CreateExamSession, OpenExamSession,
GetExamSession, ListExamSessions, ListQuestions, UpdateQuestion, DeleteQuestion

# RPC gRPC — educampus.exam.v1.ExamService (passage / correction)
SubmitExam, StreamExamProgress  (tous en binaire protobuf sur HTTP/2)
```

Le registre des demandes de certification (`GET /api/v1/certification-requests`) conserve les réponses SOAP réelles reçues pendant la session JVM : il s'agit d'une limite de démonstration explicite, pas d'une persistance base.

## 3. Tests unitaires / d'intégration Maven

```powershell
# Academic : REST, validation, SOAP, contrat XSD, services, façade examen
mvn -f projet_SOA-feature-openapi-students-courses/academic-service/pom.xml test
# SmartSpace : préparation, ouverture, soumission, échéance expirée, correction
mvn -f projet_SOA-feature-grpc-examsession-examprogress/gRPC/pom.xml test
# Consommateurs Kafka : notification d'ouverture + correction, analytics
mvn -f notification-service/pom.xml test
mvn -f analytics-service/pom.xml test
# Auth : login, register, RBAC des rôles, 409, validation
mvn -f auth-service/pom.xml test
```

## 4. Frontend : comportement authentifié

- Ouvrir http://localhost:4200 → redirection vers **`/login`** (plus d'accès direct au dashboard).
- Se connecter avec `admin/admin123`, `teacher/teacher123`, `student/student123`, ou créer un compte via **`/register`**.
- Le JWT est stocké dans `localStorage` sous `educampus.token` ; chaque requête Gateway reçoit `Authorization: Bearer ...`. La durée de vie est de **8 heures** (`JWT_EXPIRATION_MINUTES=480`, `expiresIn=28800` observé en E2E) au lieu des 15 minutes initiales ; au chargement, un token expiré est supprimé silencieusement avant tout appel API. L'intercepteur déconnecte l'utilisateur **uniquement sur `401`** et renvoie vers `/login?returnUrl=...` : un `403` (règle métier/rôle, par exemple un étudiant qui tente d'ouvrir une session) affiche l'erreur sans fermer la session.
- La navbar affiche le **vrai username et les vrais rôles** du token ; le bouton **Logout** supprime le token.
- Les tableaux (dashboard, academic, administration, smart-space, portal) chargent les API via `ApiService` avec états explicites `loading` / `erreur + Retry` / `empty` ; les données mockées et les identifiants codés en dur ont été supprimés.
- Le panneau **Kafka Live** du dashboard affiche notifications et analytics provenant des deux microservices consommateurs distincts, y compris en temps réel via SSE.
- La cloche de notifications n'est montée que lorsque `authService.isAuthenticated` est vrai : plus d'appel `/api/notifications?limit=15` avec `401` dans la console avant login. Pour un étudiant, elle filtre les événements sur son propre `studentId` (claim JWT → `GET /students/me`) ; professeurs et admin voient le flux complet.
- Dans `/smart-space`, les étudiants ne voient que les sessions qui leur sont destinées et qui sont réellement ouvertes ; le compte à rebours est recalculé chaque seconde à partir de `endsAt` renvoyé par SmartSpace. À échéance, une soumission automatique est tentée pour laisser le serveur refuser la requête tardive.

### 4.1 Audit final du frontend : aucune valeur inventée

- **Expiration en cours de session** : `AuthService.isAuthenticated` revérifie désormais le claim `exp` et `AuthGuard` déconnecte à chaque navigation. Un token qui expire pendant que l'utilisateur est sur une page ne provoque plus des appels API avec `401` silencieux.
- **Résultats personnels** : `/academic` et `/portal` résolvent d'abord `GET /api/v1/students/me`, puis chargent `GET /api/v1/results?studentId=<id réel>`. « Mes Résultats » n'affiche plus les notes de tous les étudiants au premier chargement.
- **Aucune donnée fabriquée côté navigateur** : le numéro étudiant, l'email et le téléphone saisis dans le formulaire sont envoyés tels quels (plus de `IIT-${Date.now()}`, d'email déduit ni de `+216 20 000 000`) ; les réservations utilisent le vrai `roomId` et soit la session réellement sélectionnée, soit une chaîne vide (plus de `SES-${Date.now()}` ni de `roomId: 1`) ; le type de salle n'est plus forcé à « Salle de Cours » car le contrat gRPC `Room` ne le porte pas (`Non renseigné`) ; l'emploi du temps n'invente plus de jour ouvré et le semestre par défaut n'est plus codé en dur.
- **Éligibilité administrative** : le contrat SOAP ne renvoie qu'un booléen global `eligible` et un `status`. Les quatre critères dérivés de ce seul booléen (frais, bibliothèque, discipline, ECTS) et la référence `SOAP-ADMIN-...` ont été supprimés ; l'UI affiche uniquement la réponse SOAP et les crédits enregistrés dans Academic. La fiche de demande est relue depuis le registre du service, jamais reconstruite côté navigateur.
- **Garde-fous anti double-clic** : création d'étudiant/cours, inscription/désinscription, suppression de cours, changement de statut d'inscription, publication/suppression de résultat, demande de certificat (admin et étudiant), réservation de salle, suppression de définition d'examen et ouverture de session désactivent leur bouton pendant la requête. Le formulaire de question valide aussi le numéro, le barème, les propositions et la bonne réponse.
- **Flux SSE résilients** : une coupure du flux notifications ou analytics ne tue plus la connexion : la cloche et le dashboard se réabonnent automatiquement (10 s / 15 s). Le témoin « live » n'est plus positionné par le polling REST 15 s : la cloche distingue « SSE connecté », « Reconnexion SSE… » et « Sync périodique (15 s) ». Les activités du dashboard ne sont plus toutes étiquetées « corrigé via Kafka » : les événements `SESSION_OPENED` sont affichés comme tels.
- **Erreur de soumission honnête** : une erreur SSE après l'envoi affiche « Soumission non confirmée » (le serveur a pu enregistrer la copie) et bloque une seconde tentative, au lieu de prétendre que l'examen n'a pas été soumis.
- **Identifiants de démo** : les boutons « remplir le formulaire » ont été retirés de `/login` et les messages d'erreur ne contiennent plus de mots de passe. Les comptes `admin/admin123`, `teacher/teacher123`, `student/student123` restent documentés pour la démo et sont authentifiés par `auth-service` via `/auth/login`.

## 5. Résilience et pannes (démonstration)

```powershell
# Circuit breaker / retry SOAP : couper l'administration
docker stop educampus-soap-admin
curl.exe -i -X POST http://localhost:8085/api/v1/certification-requests `
  -H "Authorization: Bearer $token" -H 'Content-Type: application/json' `
  -d '{"studentId":2,"certificationType":"SUCCESS_CERTIFICATE"}'
# -> 503 "Mode dégradé ... (circuit breaker)" après 3 tentatives / backoff
#    (vérifié en live : ~7 s avant la réponse 503, puis 200 après redémarrage
#     et demi-ouverture du circuit)
docker start educampus-soap-admin

# Voir l'état du circuit breaker
curl.exe -s http://localhost:8081/actuator/health
```

`resilience4j` est configuré dans `academic-service/application.yml` : `Retry` (3 tentatives, backoff exponentiel 300 ms), `CircuitBreaker` (fenêtre 10, seuil 50 %, ouverture 10 s) et fallback contrôlé (jamais de faux résultat d'éligibilité). Le SOAP Fault métier (`422`) n'est pas retenté.

## 6. Notes

- **Topologie stricte** : `Navigateur → Gateway → Academic → (gRPC) Smart Space` et `Academic → (SOAP) University Administration`. La Gateway ne contient aucun client gRPC ni SOAP ; elle ne parle que HTTP/JSON. Les deux seules routes qui ne passent pas par Academic sont `/api/notifications/**` et `/api/analytics/**` (consommateurs Kafka séparés qui alimentent le frontend). Toutes les URLs `/api/rooms`, `/api/reservations` et `/api/v1/exams/**` sont désormais implémentées par la façade REST d'Academic (`SmartSpaceFacadeController`).
- **Ouverture d'une session** : elle échoue volontairement avec `409` si l'examen n'a aucune question publiée (`Cannot open session ...: no questions published for exam ...`) ou si la session n'est plus `NOT_STARTED`. L'UI vérifie d'abord `GET /api/v1/exams/{examId}/questions`, désactive le bouton pendant l'appel et redirige l'enseignant vers l'onglet **Préparer** avec un message explicite ; aucun `409` répété n'est émis pour un double-clic.
- **Préparation des questions** : le formulaire propose automatiquement le prochain `questionNumber` libre d'après les questions réellement chargées, valide le barème, les deux propositions et la bonne réponse avant l'envoi, et désactive « Ajouter la question » pendant la requête. Un double-clic ne peut donc plus produire le `400` `questionNumber ... already exists for examId=...`. Les boutons de création d'examen et de session possèdent le même garde-fou.
- **Présentation des sessions** : les anciennes lignes « #14 · exam 1 · étudiant 1 » ont été remplacées par des cartes avec titre de l'examen, nom réel de l'étudiant, durée, échéance calculée par le serveur, statut lisible (`NOT_STARTED` / `OUVERTE` / `ÉCHUE` / `COMPLETED`) et états vides/erreur/chargement explicites.
- Les comptes sont **en mémoire** : `auth-service` redémarré perd les comptes créés via `/auth/register`. C'est un choix de démo, documenté dans `docs/auth-jwt.md`.
- Les données SOAP de l'administration sont **persistées** dans `administration_db` (volume `admin_data`) : les demandes de certification survivent au redémarrage du conteneur SOAP. C'est pourquoi le script de démo nettoie l'état de démo avant chaque exécution.
- Les traces OTLP sont envoyées à `http://jaeger:4318/v1/traces` (HTTP/protobuf) avec sampling 1.0 ; la configuration Spring Boot native est `management.otlp.tracing.endpoint` / `.protocol`. **Le suffixe `/v1/traces` est obligatoire** : sans lui, l'exporter POSTe sur `/` et Jaeger répond `404`. Le saut gRPC est propagé explicitement par `GrpcTraceContextClientInterceptor` (voir `docs/architecture-deep-dive.md` § 2.3.1) : sans lui, le span Smart Space apparaissait dans une trace séparée.
- **Reste simulé / limites assumées de démonstration** : les comptes `auth-service` sont en mémoire (les comptes auto-inscrits disparaissent au redémarrage) ; l'éligibilité SOAP repose sur une liste d'étudiants figée dans `EligibilityService` ; les magasins `notification-service` et `analytics-service` sont en mémoire et se reconstruisent depuis Kafka `earliest` ; les topics utilisent 1 partition / 1 réplica ; les `SseEmitter` sont locaux à une instance (pas de session collante) ; le gRPC est en plaintext ; la configuration `@TimeLimiter` Resilience4j est présente mais non appliquée (les timeouts réels sont les deadlines de transport). Aucun de ces points ne simule le **passage d'examen** : la session, l'ouverture, l'échéance, la correction et la publication Kafka sont réelles et serveur-autoritatives.

## 7. Explication détaillée des briques transverses

Voir [`docs/architecture-deep-dive.md`](architecture-deep-dive.md) : implémentation réelle du gRPC binaire et de son pont REST/SSE, du traçage Jaeger (propagation `traceparent`, export OTLP, services observés), des producteurs/consommateurs Kafka (`student.created`, `exam.graded`) et des politiques Resilience4j (retry, circuit breaker, fallback) avec leurs limites actuelles.

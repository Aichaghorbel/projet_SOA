# Architecture approfondie — gRPC, Jaeger, Kafka et résilience

> **Objet** : comprendre, à partir du code réellement présent dans ce dépôt, comment EduCampus implémente quatre briques transverses : le gRPC binaire avec pont REST, le traçage distribué Jaeger, les événements Kafka et la résilience Resilience4j.
>
> **Périmètre** : documentaire uniquement. Aucun code source n'a été modifié pour produire ce fichier. Tous les chemins sont relatifs à la racine du dépôt ; les numéros de ligne correspondent à l'état des fichiers au moment de la rédaction.
>
> **Versions observées** : Spring Boot `3.3.5`, Java `21` (runtime vérifié), gRPC Java `1.63.0`, protobuf Java `3.25.5`, Resilience4j `2.2.0`, Spring Cloud `2023.0.3` (voir les `pom.xml` cités plus bas).

---

## 0. Carte d'ensemble

```
 Navigateur (Angular, :4200)
        │  HTTP/1.1 + JSON        (REST / SSE)
        ▼
 API Gateway (:8085)  ──── traces OTLP ────┐
        │  HTTP (WebClient, traceparent)    │
        ├──► academic-service (:8081) ─────┤
        │       ├── SOAP/HTTP ──► university-administration (:8083)
        │       ├── gRPC/HTTP2 ─► smart-space-exam-service (:9090)
        │       └── Kafka       ─► exam.graded / student.created
        ├──► notification-service (:8086)  │
        ├──► analytics-service (:8087)     │
        └──► aucune route directe vers Smart Space ─────┤
                                            ▼
                                  Jaeger all-in-one (:16686, OTLP :4318)
```

Point clé : **ni le navigateur ni la gateway ne parlent gRPC**. Le navigateur parle REST/SSE à la gateway ; celle-ci ne parle que HTTP/JSON et route tout `/api/**` vers Academic (sauf `/api/notifications/**` et `/api/analytics/**`, qui vont aux consommateurs Kafka). Academic est le seul point d'entrée applicatif : il convertit le REST en gRPC binaire vers Smart Space (port 9090) et en SOAP vers l'administration. Le port REST 8082 de Smart Space n'est plus sollicité par la stack.

---

## 1. gRPC : contrat, stubs générés et pont REST

### 1.1 Le contrat : `exam.proto`

Le contrat de référence du service d'examen est :

`projet_SOA-feature-grpc-examsession-examprogress/gRPC/src/main/proto/exam.proto` (service `ExamService`)

```proto
syntax = "proto3";
package educampus.exam.v1;
option java_package = "com.educampus.smartspace.grpc.exam";
option java_multiple_files = true;
option java_outer_classname = "ExamProto";

enum ProgressStatus {
  PROGRESS_STATUS_UNSPECIFIED = 0;
  CORRECTING = 1;
  CORRECTED = 2;
  ERROR = 3;
}

message StudentAnswerInput {
  int64 question_id = 1;
  int64 selected_option_id = 2;   // for MCQ (0 if not applicable)
  string text_response = 3;        // for SHORT_ANSWER (empty if not applicable)
}

message ExamSubmissionRequest {
  int64 exam_session_id = 1;
  int64 exam_id = 2;
  int64 student_id = 3;
  repeated StudentAnswerInput answers = 4;
}

message ExamSubmissionResponse {
  int64 exam_session_id = 1;
  double total_score = 2;
  double max_score = 3;
  string grade = 4;
  bool passed = 5;
}

message ExamProgressEvent {
  ...
}

service ExamAuthoringService {
  // Préparation (enseignant) — mêmes méthodes métier que la façade REST
  rpc CreateQuestion(CreateQuestionRequest) returns (CreateQuestionResponse);
  rpc CreateResponseOption(CreateResponseOptionRequest) returns (CreateResponseOptionResponse);
  rpc CreateExamSession(CreateExamSessionRequest) returns (CreateExamSessionResponse);
  rpc GetExamSession(GetExamSessionRequest) returns (CreateExamSessionResponse);
  rpc ListExamSessions(ListExamSessionsRequest) returns (ListExamSessionsResponse);
  rpc ListQuestions(ListQuestionsRequest) returns (ListQuestionsResponse);
  rpc UpdateQuestion(UpdateQuestionRequest) returns (CreateQuestionResponse);
  rpc DeleteQuestion(DeleteQuestionRequest) returns (DeleteQuestionResponse);
}

service ExamService {
  // Passage / correction (étudiant)
  rpc SubmitExam(ExamSubmissionRequest) returns (ExamSubmissionResponse);
  rpc StreamExamProgress(ExamSubmissionRequest) returns (stream ExamProgressEvent);
}
```

Ce qu'il faut retenir pédagogiquement :

- `proto3` définit un **schéma binaire** : chaque champ porte un numéro de tag (`= 1`, `= 2`, …). Sur le réseau, ce n'est pas `{"examId":101}` mais un octet de tag + une valeur encodée (varint pour les entiers, IEEE 754 pour les `double`, longueur préfixée pour les chaînes). Il n'y a **ni clés de champ textuelles, ni conversion JSON** sur ce trajet.
- `PROGRESS_STATUS_UNSPECIFIED = 0` est obligatoire en proto3 : la valeur zéro est la valeur par défaut d'un champ non renseigné.
- `java_multiple_files = true` (`:4`) produit une classe Java par message, au lieu d'un seul fichier englobant.
- `option java_package = "com.educampus.smartspace.grpc.exam"` (`:3`) explique les imports `com.educampus.smartspace.grpc.exam.*` côté client **et** côté serveur.
- Dix RPC coexistent, répartis en **deux services gRPC distincts** pour éviter l'enregistrement en double d'une même implémentation par le starter `net.devh` : `ExamAuthoringService` (8 RPC de préparation/lecture : `CreateQuestion`, `CreateResponseOption`, `CreateExamSession`, `GetExamSession`, `ListExamSessions`, `ListQuestions`, `UpdateQuestion`, `DeleteQuestion`) implémenté par `ExamAuthoringGrpcService`, et `ExamService` (`SubmitExam` **unaire** et `StreamExamProgress` en **server-streaming**) implémenté par `ExamGrpcService`. Les deux adaptateurs délèguent à des services métier partagés (`ExamAuthoringService` et `ExamService`), exactement comme les façades REST : un seul code métier, deux protocoles.

> **Honnêteté sur la duplication du contrat** : une copie fonctionnellement identique existe dans `projet_SOA-feature-openapi-students-courses/academic-service/src/main/proto/exam.proto` (mêmes messages, numéros de champs et RPC, avec des commentaires différents), et une troisième copie dans `projet_SOA-feature-grpc-examsession-examprogress/contracts/exam.proto`. Le client et le serveur génèrent donc leurs stubs depuis **deux fichiers distincts**. Les deux copies `src/main/proto` ont été étendues ensemble des RPC de lecture/création (`GetExamSession`, `ListExamSessions`, `ListQuestions`, `UpdateQuestion`, `DeleteQuestion`) et du champ `final_result` de l'événement de streaming. Le contrat des salles/réservations `room.proto` est également dupliqué côté Academic. Aujourd'hui les tags et les signatures concordent ; c'est une dette de conception : une modification de l'un sans l'autre créerait une incompatibilité silencieuse (les numéros de champs sont la seule source de vérité sur le fil). En production, on publierait un artefact Maven `exam-contract` unique dont dépendraient les deux services.

### 1.2 Génération des stubs : `protobuf-maven-plugin`

Deux POM exécutent le même plugin `org.xolstice.maven.plugins:protobuf-maven-plugin:0.6.1` :

- Serveur : `projet_SOA-feature-grpc-examsession-examprogress/gRPC/pom.xml:187-206`
- Client : `projet_SOA-feature-openapi-students-courses/academic-service/pom.xml:172-191`

Extrait (côté academic-service, `pom.xml:173-190`) :

```xml
<plugin>
    <groupId>org.xolstice.maven.plugins</groupId>
    <artifactId>protobuf-maven-plugin</artifactId>
    <version>${protobuf-maven-plugin.version}</version>
    <configuration>
        <protoSourceRoot>${project.basedir}/src/main/proto</protoSourceRoot>
        <protocArtifact>com.google.protobuf:protoc:${protobuf-java.version}:exe:${os.detected.classifier}</protocArtifact>
        <pluginId>grpc-java</pluginId>
        <pluginArtifact>io.grpc:protoc-gen-grpc-java:${grpc-java.version}:exe:${os.detected.classifier}</pluginArtifact>
    </configuration>
    <executions>
        <execution>
            <goals><goal>compile</goal><goal>compile-custom</goal></goals>
        </execution>
    </executions>
</plugin>
```

- `compile` génère les **messages** (classes `ExamSubmissionRequest`, `ExamProgressEvent`, …) via `protoc`.
- `compile-custom` avec `protoc-gen-grpc-java` génère les **stubs de service** (`ExamServiceGrpc`).
- `os-maven-plugin` (POM gRPC `:164-171`, POM academic `:139-146`) fournit `os.detected.classifier` pour télécharger le binaire `protoc` correspondant au système (Windows, Linux, macOS). C'est pour cela que le build fonctionne sur la machine de développement et dans l'image Docker.
- Dépendances nécessaires : `grpc-stub`, `grpc-protobuf`, `protobuf-java`, `grpc-netty-shaded` (`academic-service/pom.xml:93-115`) et `javax.annotation-api` pour les annotations `@Generated` du code produit. Côté serveur, les starters `net.devh:grpc-server-spring-boot-starter` et `grpc-client-spring-boot-starter` `3.1.0.RELEASE` (`gRPC/pom.xml:69-79`) intègrent le cycle de vie du serveur gRPC à Spring Boot.

Résultat observable sur disque (généré, non versionné) :

- `projet_SOA-feature-grpc-examsession-examprogress/gRPC/target/generated-sources/protobuf/grpc-java/com/educampus/smartspace/grpc/exam/ExamServiceGrpc.java`
- `projet_SOA-feature-openapi-students-courses/academic-service/target/generated-sources/protobuf/grpc-java/com/educampus/smartspace/grpc/exam/ExamServiceGrpc.java`

Et c'est ici que se voit l'absence de JSON. Dans `ExamServiceGrpc.java:33-42` du client :

```java
io.grpc.MethodDescriptor.<ExamSubmissionRequest, ExamSubmissionResponse>newBuilder()
    .setType(io.grpc.MethodDescriptor.MethodType.UNARY)
    .setFullMethodName(generateFullMethodName(SERVICE_NAME, "SubmitExam"))
    .setSampledToLocalTracing(true)
    .setRequestMarshaller(io.grpc.protobuf.ProtoUtils.marshaller(
        com.educampus.smartspace.grpc.exam.ExamSubmissionRequest.getDefaultInstance()))
    .setResponseMarshaller(io.grpc.protobuf.ProtoUtils.marshaller(
        com.educampus.smartspace.grpc.exam.ExamSubmissionResponse.getDefaultInstance()))
    ...
```

`ProtoUtils.marshaller(...)` serialize directement les objets protobuf. Le descripteur du second RPC (`ExamServiceGrpc.java:64-73`) utilise `MethodType.SERVER_STREAMING` et le même marshaller binaire. Aucun `ObjectMapper`, aucun `JsonFormat`, aucun `HttpMessageConverter` n'intervient entre les deux services.

### 1.3 Le serveur gRPC

`projet_SOA-feature-grpc-examsession-examprogress/gRPC/src/main/java/com/educampus/smartspace/grpc/ExamGrpcService.java:26-31` :

```java
@GrpcService
@RequiredArgsConstructor
@Slf4j
public class ExamGrpcService extends ExamServiceGrpc.ExamServiceImplBase {
    private final ExamService examService;
```

L'annotation `@GrpcService` (fournie par le starter `net.devh`) enregistre le service auprès du serveur gRPC embarqué, sur le port configuré dans `gRPC/src/main/resources/application.properties:9-10` :

```properties
grpc.server.port=${GRPC_PORT:9090}
```

Le port HTTP classique du même processus reste `PORT:8082` (`application.properties:6-7`) : le service Smart Space expose donc **deux ports**, un REST/actuator (8082) et un gRPC HTTP/2 (9090), tous deux publiés par `docker-compose.yml:143-145`.

L'adaptateur traduit les messages protobuf en DTO métier et traduit les exceptions en **codes de statut gRPC** (`ExamGrpcService.java:57-73`) :

```java
} catch (InvalidExamSubmissionException e) {
    responseObserver.onError(Status.INVALID_ARGUMENT.withDescription(e.getMessage()).asRuntimeException());
} catch (ExamSessionNotFoundException | QuestionNotFoundException e) {
    responseObserver.onError(Status.NOT_FOUND.withDescription(e.getMessage()).asRuntimeException());
} catch (org.springframework.dao.DataIntegrityViolationException e) {
    ...
    responseObserver.onError(Status.ALREADY_EXISTS.withDescription(...).asRuntimeException());
} catch (IllegalArgumentException | IllegalStateException e) {
    responseObserver.onError(Status.FAILED_PRECONDITION.withDescription(e.getMessage()).asRuntimeException());
} catch (Exception e) {
    responseObserver.onError(Status.INTERNAL.withDescription("Internal error: " + e.getMessage()).asRuntimeException());
}
```

La validation applicative est dans `validateRequest()` (`ExamGrpcService.java:137-152`) : identifiants positifs, au moins une réponse, identifiants de question valides. La réponse est reconstruite message par message dans `buildResponse()` (`:163-171`). Le streaming, lui, émet un `ExamProgressEvent` par question via `responseObserver.onNext(...)` (`:99`) puis un dernier événement synthétique `final_result` (`:105-109`), en réutilisant exactement le même pipeline de correction (`ExamService.java:100-164`).

### 1.4 Le client gRPC d'Academic : canal, stub et deadline

Fichier : `projet_SOA-feature-openapi-students-courses/academic-service/src/main/java/com/educampus/academic/grpc/SmartSpaceGrpcClient.java:28-45`

```java
@Component
public class SmartSpaceGrpcClient {
    private final ManagedChannel channel;
    private final ExamServiceGrpc.ExamServiceBlockingStub examStub;
    private final ExamAuthoringServiceGrpc.ExamAuthoringServiceBlockingStub authoringStub;
    private final RoomServiceGrpc.RoomServiceBlockingStub roomStub;
    private final ReservationServiceGrpc.ReservationServiceBlockingStub reservationStub;
    private final Duration deadline;

    public SmartSpaceGrpcClient(
            @Value("${smartspace.grpc.host:localhost}") String host,
            @Value("${smartspace.grpc.port:9090}") int port,
            @Value("${smartspace.grpc.deadline-ms:5000}") long deadlineMs) {
        this.channel = ManagedChannelBuilder.forAddress(host, port).usePlaintext().build();
        this.examStub = ExamServiceGrpc.newBlockingStub(channel);
        this.authoringStub = ExamAuthoringServiceGrpc.newBlockingStub(channel);
        this.roomStub = RoomServiceGrpc.newBlockingStub(channel);
        this.reservationStub = ReservationServiceGrpc.newBlockingStub(channel);
        this.deadline = Duration.ofMillis(deadlineMs);
        ...
    }
```

Explications :

- `ManagedChannelBuilder.forAddress(host, port)` crée un canal gRPC **réutilisé** pour toute la durée de vie du bean Spring : les connexions HTTP/2 et le pooling sont conservés entre les appels. `host` vaut `grpc-smartspace-service` dans Docker (`docker-compose.yml:91`) et `localhost` en développement.
- `.usePlaintext()` désactive TLS : acceptable pour une démo sur réseau Docker interne, **pas** pour une production. Le port 9090 est exposé sur l'hôte (`docker-compose.yml:145`), donc accessible sans authentification depuis la machine.
- `newBlockingStub(channel)` donne une API synchrone, adaptée à un contrôleur REST qui doit attendre le résultat. Le stub **async** n'est pas utilisé ici.
- La deadline est configurée dans `academic-service/src/main/resources/application.yml:81-86` (`deadline-ms: ${SMARTSPACE_GRPC_DEADLINE_MS:5000}`), surchargée par `docker-compose.yml:91-93` à `5000` ms.

Construction de la requête (`SmartSpaceGrpcClient.java:187-205`) et appel (`:91-95`) :

```java
ExamSubmissionRequest.Builder request = ExamSubmissionRequest.newBuilder()
        .setExamSessionId(sessionId)
        .setExamId(examId)
        .setStudentId(studentId);
for (StudentAnswer answer : answers) {
    StudentAnswerInput.Builder input = StudentAnswerInput.newBuilder()
            .setQuestionId(answer.questionId())
            .setTextResponse(answer.textResponse() == null ? "" : answer.textResponse());
    if (answer.selectedOptionId() != null) {
        input.setSelectedOptionId(answer.selectedOptionId());
    }
    request.addAnswers(input.build());
}
return examStub.withDeadlineAfter(deadline.toMillis(), TimeUnit.MILLISECONDS)
        .submitExam(request.build());
```

Deux détails importants :

1. `withDeadlineAfter(...)` est appliqué **par appel**, sur une copie du stub. Si le serveur ne répond pas dans les 5 secondes, gRPC lève `StatusRuntimeException` avec `DEADLINE_EXCEEDED` : le thread du contrôleur REST n'est pas bloqué indéfiniment.
2. Les réponses sont lues par getters générés (`result.getTotalScore()`, etc.) dans le contrôleur : ici encore, aucune sérialisation JSON intermédiaire. Le JSON n'apparaît qu'aux frontières REST.

`@PreDestroy` (`:282-288`) ferme proprement le canal lors de l'arrêt du conteneur.

### 1.5 Traduction `StatusRuntimeException` → statut HTTP

Le `catch (StatusRuntimeException e)` du client (`SmartSpaceGrpcClient.java:242-259`) transforme le code gRPC en exception métier :

```java
switch (e.getStatus().getCode()) {
    case UNAVAILABLE, DEADLINE_EXCEEDED, UNKNOWN, INTERNAL, RESOURCE_EXHAUSTED -> {
        throw new SmartSpaceUnavailableException(
                "Smart Space indisponible (gRPC " + e.getStatus().getCode() + ")", e);
    }
    case FAILED_PRECONDITION, ALREADY_EXISTS ->
        throw new SmartSpaceRejectedException(description, HttpStatus.CONFLICT);
    case NOT_FOUND -> throw new SmartSpaceRejectedException(description, HttpStatus.NOT_FOUND);
    case INVALID_ARGUMENT -> throw new SmartSpaceRejectedException(description, HttpStatus.BAD_REQUEST);
    default -> throw new SmartSpaceRejectedException(description, HttpStatus.UNPROCESSABLE_ENTITY);
}
```

Puis `GlobalExceptionHandler.java:102-113` convertit ces exceptions en réponses REST homogènes (`ErrorResponse`) :

```java
@ExceptionHandler(SmartSpaceUnavailableException.class)
public ResponseEntity<ErrorResponse> handleSmartSpaceUnavailable(...) {
    return build(HttpStatus.SERVICE_UNAVAILABLE, ex.getMessage(), request, null);
}

@ExceptionHandler(SmartSpaceRejectedException.class)
public ResponseEntity<ErrorResponse> handleSmartSpaceRejected(...) {
    return build(ex.status(), ex.getMessage(), request, null);
}
```

Tableau complet du mapping observé :

| Code gRPC reçu | Exception levée | Statut HTTP renvoyé |
|---|---|---|
| `INVALID_ARGUMENT` | `SmartSpaceRejectedException` | `400 Bad Request` |
| `NOT_FOUND` | `SmartSpaceRejectedException` | `404 Not Found` |
| `FAILED_PRECONDITION`, `ALREADY_EXISTS` | `SmartSpaceRejectedException` | `409 Conflict` |
| tout autre code (hors liste ci-dessous) | `SmartSpaceRejectedException` | `422 Unprocessable Entity` |
| `UNAVAILABLE`, `DEADLINE_EXCEEDED`, `UNKNOWN`, `INTERNAL`, `RESOURCE_EXHAUSTED` | `SmartSpaceUnavailableException` | `503 Service Unavailable` |

`SmartSpaceRejectedException` (`exception/SmartSpaceRejectedException.java:5-17`) transporte explicitement le `HttpStatus` voulu, ce qui évite une table de correspondance dupliquée dans le handler.

### 1.6 Le pont REST → gRPC et le choix REST côté navigateur

`projet_SOA-feature-openapi-students-courses/academic-service/src/main/java/com/educampus/academic/controller/GrpcExamController.java:23-48` :

```java
@RestController
@RequestMapping("/api/v1/academic/exams")
@Tag(name = "Academic -> Smart Space (gRPC)")
public class GrpcExamController {
    @PostMapping("/sessions/{sessionId}/submit-via-grpc")
    public ResponseEntity<GrpcExamResult> submitViaGrpc(
            @PathVariable long sessionId,
            @Valid @RequestBody GrpcExamSubmissionRequest request) {
        List<StudentAnswer> answers = ...;   // DTO JSON -> record Java
        ExamSubmissionResponse result = grpcClient.submitExam(
                sessionId, request.examId(), request.studentId(), answers);
        return ResponseEntity.ok(new GrpcExamResult(
                result.getExamSessionId(), result.getTotalScore(), result.getMaxScore(),
                result.getGrade(), result.getPassed()));
    }
}
```

Les DTO `GrpcExamSubmissionRequest`, `GrpcAnswer` et `GrpcExamResult` sont des `record` (`GrpcExamController.java:50-64`). Le contrôleur est donc bien un **adaptateur** : JSON entrant → types Java → messages protobuf → binaire HTTP/2 → messages protobuf → JSON sortant. Le chemin gRPC lui-même reste binaire de bout en bout.

Routage dans la gateway (`api-gateway/src/main/resources/application.yml`) :

- `notification-service` couvre `/api/notifications/**` (SSE Kafka) ;
- `analytics-service` couvre `/api/analytics/**` (SSE Kafka) ;
- `academic-service` couvre `/api/**` — **tous les autres** appels applicatifs, y compris `/api/rooms/**`, `/api/reservations/**` et `/api/v1/exams/**`.

Il n'y a **plus de route `smartspace-service`** : toute la façade Smart Space est servie par Academic (`SmartSpaceFacadeController.java`). Le chemin d'un appel typique est donc :

```
Navigateur ──HTTP/JSON──► Gateway ──HTTP/JSON──► Academic ──gRPC binaire──► Smart Space
                                                      └──HTTP/JSON──► Navigateur (SSE pour le streaming)
```

`SmartSpaceFacadeController` expose les URLs utilisées par le navigateur (`/api/rooms`, `/api/reservations`, `/api/v1/exams/sessions`, `/api/v1/exams/{examId}/questions`, `/api/v1/exams/questions`, `.../open`, `.../submit`, `.../stream-submit`). Aucune URL publique n'a changé de service : tout est servi par Academic, qui traduit en gRPC vers Smart Space. `POST .../open` est réservé à l'enseignant (RBAC Gateway), tandis que `.../submit` et `.../stream-submit` sont réservés à l'étudiant concerné. Un `403` sur ces règles métier/rôle n'est **pas** un échec d'authentification : l'intercepteur Angular ne déconnecte que sur `401`, la session JWT (8 h, `JWT_EXPIRATION_MINUTES=480`) reste valide et l'erreur est affichée dans l'UI. `AuthGuard` revérifie le claim `exp` à chaque navigation, ce qui couvre aussi une expiration survenant pendant que l'utilisateur est déjà sur une page. Le pont `GrpcExamController` (`/api/v1/academic/exams/...`) reste disponible comme endpoint d'intégration, mais l'UI et le script E2E empruntent désormais la façade unifiée.

**Pourquoi le navigateur reste en REST ?** Les navigateurs n'exposent pas d'API gRPC native : ils ne peuvent pas contrôler les trames HTTP/2 ni les trailers gRPC ; il leur faut `grpc-web` avec un proxy. Le projet a choisi une façade REST plus simple. On le voit dans le frontend :

- `frontend/FrontendInterface/src/app/core/services/api.service.ts:322-332` : `submitExam()` POSTe du JSON sur `${gatewayUrl}/api/v1/exams/sessions/${sessionId}/submit?...` ;
- `api.service.ts:335-417` : `streamSubmitExam()` consomme une réponse `text/event-stream` via `fetch` et `response.body.getReader()` ;
- ces endpoints sont implémentés par **Academic**, dans `SmartSpaceFacadeController.java` (`submit()` et `streamSubmit()`). Le contrôleur consomme le server-streaming gRPC `StreamExamProgress` et réémet chaque `ExamProgressEvent` sous forme d'événement SSE `progress`. Le dernier événement gRPC est synthétique (`final_result`, cf. `ExamGrpcService.java`) et porte le résultat complet : la façade l'émet alors sous forme d'événement SSE `completed`, sans second appel réseau.
- en cas d'erreur gRPC (session déjà soumise, service indisponible, deadline dépassé), la façade n'appelle **pas** `SseEmitter.completeWithError()` : une fois la réponse `text/event-stream` engagée, Spring essaierait de rendre le JSON du `@RestControllerAdvice` alors que le client n'accepte que du SSE (`HttpMediaTypeNotAcceptableException`), ce qui produisait un `500` vide. Elle émet un événement SSE `error` avec `{"message":...}` puis `complete()` ; le frontend le traduit en `Observable.error(...)`.

Le flux SSE est donc « backed by the exact same streaming correction pipeline as gRPC StreamExamProgress » : **deux adaptateurs (REST/SSE côté Academic et gRPC côté Smart Space) partagent un seul service métier**. Le navigateur paie le coût du JSON uniquement à la périphérie ; le saut interservices critique, lui, conserve la compacité protobuf et le multiplexage HTTP/2.

> **Limite à connaître** : le pont `GrpcExamController` reste un endpoint d'intégration, mais `scripts/demo-e2e.ps1` n'en a plus besoin : il reproduit le parcours réel de l'UI via la façade REST d'Academic. Les deux chemins déclenchent le même `ExamService.submitExam` et donc le même événement Kafka `exam.graded`.

---

## 2. Traçage distribué avec Jaeger (OTLP)

### 2.1 Dépendances et configuration native Spring Boot 3.3

Chaque application Spring Boot instrumentée déclare :

```xml
<dependency>
    <groupId>io.micrometer</groupId>
    <artifactId>micrometer-tracing-bridge-otel</artifactId>
</dependency>
<dependency>
    <groupId>io.opentelemetry</groupId>
    <artifactId>opentelemetry-exporter-otlp</artifactId>
</dependency>
```

Voir `academic-service/pom.xml:128-136`, `gRPC/pom.xml:116-124`, `api-gateway/pom.xml:59-67` (et de façon équivalente dans auth, notification, analytics et university-administration). Le pont Micrometer → OpenTelemetry crée les spans ; l'exporter OTLP les envoie à Jaeger.

Configuration type, ici `academic-service/src/main/resources/application.yml:44-59` :

```yaml
management:
  endpoints:
    web:
      exposure:
        include: health,info,metrics
  tracing:
    sampling:
      probability: 1.0
  # Spring Boot 3.3 native OTLP exporter configuration.
  otlp:
    tracing:
      endpoint: ${OTEL_EXPORTER_OTLP_ENDPOINT:http://localhost:4318/v1/traces}
      protocol: ${OTEL_EXPORTER_OTLP_PROTOCOL:http/protobuf}
```

On retrouve exactement ce bloc dans :

| Service | Fichier et lignes |
|---|---|
| api-gateway | `api-gateway/src/main/resources/application.yml:80-96` |
| auth-service | `auth-service/src/main/resources/application.yml:27-42` |
| academic-service | `projet_SOA-feature-openapi-students-courses/academic-service/src/main/resources/application.yml:44-59` |
| smart-space-exam-service | `projet_SOA-feature-grpc-examsession-examprogress/gRPC/src/main/resources/application.properties:47-57` (format `.properties` : `management.otlp.tracing.endpoint=...`) |
| university-administration | `projet_SOA-feature-admin-data-model/university-administration/src/main/resources/application.yml:30-45` |
| notification-service | `notification-service/src/main/resources/application.yml:20-37` |
| analytics-service | `analytics-service/src/main/resources/application.yml:20-37` |

`sampling.probability: 1.0` signifie **100 % des requêtes échantillonnées** : en démo on préfère la complétude des traces au coût. En production on baisserait cette valeur.

### 2.2 Pourquoi l'URL complète `/v1/traces` est obligatoire

Tous les fichiers conservent aussi un bloc `otel:` « maison », par exemple `academic-service/application.yml:67-74` :

```yaml
otel:
  exporter:
    otlp:
      endpoint: ${OTEL_EXPORTER_OTLP_ENDPOINT:http://localhost:4318/v1/traces}
      protocol: http/protobuf
  resource:
    attributes:
      service.name: ${spring.application.name}
```

**Ce bloc est purement documentaire** : Spring Boot 3.3 n'interprète pas ces clés `otel.*` pour configurer son exporter ; il lit `management.otlp.tracing.*`. Le commentaire l'indique explicitement dans la gateway (`api-gateway/application.yml:91-92`) et dans `gRPC/application.properties:49-51`. La preuve empirique est consignée dans `docs/verification-and-demo.md` (§ 6) : avec seulement `http://jaeger:4318`, l'exporter POSTe sur la racine `/` et Jaeger répond **404** ; aucun service n'apparaît dans Jaeger. Le collecteur OTLP/HTTP de Jaeger n'accepte les traces que sur `/api/traces` (legacy) ou **`/v1/traces`** (OTLP standard).

Dans Docker, la variable `OTEL_EXPORTER_OTLP_ENDPOINT` est positionnée pour chaque conteneur sur `http://jaeger:4318/v1/traces` : `docker-compose.yml:43` (SOAP), `:95` (Academic), `:142` (Smart Space), `:226` (auth), `:245` (notification), `:264` (analytics), `:290` (gateway). Le service Jaeger (`docker-compose.yml:200-209`) active le collecteur OTLP avec `COLLECTOR_OTLP_ENABLED=true` et publie `16686` (UI/API), `4317` (OTLP/gRPC) et `4318` (OTLP/HTTP).

### 2.3 Propagation du contexte : `traceparent`

Le protocole W3C `traceparent` (format `00-<trace-id-32hex>-<span-id-16hex>-<flags>`) est le véhicule du contexte de trace. Sur les sauts **HTTP**, aucun code applicatif ne fabrique ce header : la propagation est assurée par l'instrumentation Spring (serveur WebFlux/WebMVC + client `WebClient` utilisé par Spring Cloud Gateway) dès lors que le bridge Micrometer–OTel est dans le classpath. Le saut **gRPC**, lui, nécessite un intercepteur explicite (§ 2.3.1).

Chemin d'une requête typique :

1. Le navigateur appelle `http://localhost:8085/api/v1/students`. S'il n'envoie pas de `traceparent`, la gateway **démarre** une trace et génère un `trace-id`.
2. Le filtre `JwtAuthenticationFilter` (`api-gateway/src/main/java/com/educampus/gateway/filter/JwtAuthenticationFilter.java:48-105`) nettoie la requête, mais ne retire **que** `X-User`, `X-Roles` et `X-Student-Number` (`:54-61`) avant de réinjecter l'identité (`:99-104`). Les headers de trace ne sont donc pas effacés par le filtre.
3. Le `WebClient` de la gateway propage le contexte au service aval : `academic-service` reçoit le `traceparent` et crée un span enfant du span gateway.
4. Les appels sortants d'Academic vers SOAP (`WebServiceTemplate`) et vers Kafka (`KafkaTemplate`) peuvent à leur tour être instrumentés par les observations Micrometer des bibliothèques Spring correspondantes.

#### 2.3.1 Propagation explicite sur le saut gRPC Academic → Smart Space

Le client `SmartSpaceGrpcClient` construit ses stubs à la main (`ExamServiceGrpc.newBlockingStub(channel)`, etc.) au lieu d'utiliser les stubs injectés par `@GrpcClient`. Il échappe donc au registre d'intercepteurs globaux du starter gRPC : le client d'observation Micrometer n'était pas appliqué et **le serveur Smart Space créait un span racine**, coupant la trace en deux. La preuve observée avant correction : un span `educampus.exam.v1.ExamService/SubmitExam` avec un `traceID` différent de celui du span `POST /api/v1/academic/exams/sessions/{id}/submit-via-grpc`.

La correction est en deux parties, toutes deux dans le code réel :

- `academic-service/src/main/java/com/educampus/academic/grpc/GrpcTraceContextClientInterceptor.java` : un `ClientInterceptor` qui, dans `start(...)`, récupère `tracer.currentSpan()` et injecte son contexte dans les métadonnées gRPC via `propagator.inject(..., headers, setter)`. Le `Setter` traduit chaque clé W3C en `Metadata.Key.of(key, ASCII_STRING_MARSHALLER)`.
- `SmartSpaceGrpcClient` : le canal est enveloppé avec `ClientInterceptors.intercept(channel, traceContextInterceptor)` avant la création des quatre stubs (exam, authoring, room, reservation). Le deadline `withDeadlineAfter(...)` continue de s'appliquer normalement car il modifie les `CallOptions` du stub, pas les intercepteurs du canal.

Côté serveur, aucun code supplémentaire n'est nécessaire : `grpc-server-spring-boot-starter` enregistre l'`ObservationGrpcServerInterceptor` de Micrometer, qui lit `traceparent` depuis les métadonnées gRPC et crée le span serveur comme enfant. La chaîne verificable dans Jaeger est donc bien `api-gateway → academic-service → smart-space-exam-service (gRPC)`.

> **Ce que le code garantit et ce qu'il ne garantit pas.** Les dépendances et la configuration d'export sont présentes partout, donc chaque service produit bien des spans visibles dans Jaeger. La continuité parent/enfant est maintenant **explicite et vérifiée** sur le saut gRPC. Elle repose encore sur l'instrumentation automatique pour les sauts SOAP et Kafka : il n'existe **aucune configuration explicite** de propagation Kafka (`spring.kafka.*observation*`) et aucun test automatisé n'asserte les liens parent/enfant. Le script `scripts/demo-e2e.ps1` ne vérifie que la **présence des 7 services** dans Jaeger ; la continuité de la trace se contrôle via l'UI (§ 2.4) ou l'API `/api/traces/{traceID}`.

### 2.4 Vérification

```bash
# 1. Les 7 services ont bien exporté au moins un span
curl -s http://localhost:16686/api/services
# → {"data":["api-gateway","auth-service","academic-service",
#             "smart-space-exam-service","notification-service",
#             "analytics-service","university-administration"], ...}

# 2. UI : rechercher "academic-service", puis ouvrir un span POST /api/v1/...
#    et comparer le Trace ID avec le span de la gateway
start http://localhost:16686

# 3. Vérifier la continuité du saut gRPC : les 3 services doivent partager le
#    même traceID (remplacer <traceID> par celui du span gateway observé)
curl -s http://localhost:16686/api/traces/<traceID> | ConvertFrom-Json |
  ForEach-Object { $_.data[0].spans | ForEach-Object { $_.operationName } }
# → "HTTP POST" (gateway), "http post .../submit-via-grpc" (academic),
#   "educampus.exam.v1.ExamService/SubmitExam" (smart-space-exam-service)

# 4. Confirmer l'exporter utilisé (ne doit pas contenir "otel.exporter..." ignoré)
docker compose logs academic-service | Select-String "otlp|tracing"
```

Si la liste est vide, vérifier d'abord `curl -s http://localhost:4318/` : une réponse 404 est **normale** ; c'est `/v1/traces` qui doit répondre. En cas d'URL erronée (`http://jaeger:4318` sans suffixe), les logs de l'exporter mentionnent le 404.

---

## 3. Kafka : événements, consommateurs séparés, état en mémoire et SSE

### 3.1 Le broker et les topics

`docker-compose.yml:169-195` déploie Kafka 7.7.1 avec ZooKeeper. Deux listeners : `INTERNAL://kafka:29092` pour les conteneurs et `EXTERNAL://localhost:9092` pour le poste de développement (`:182-183`). Tous les services utilisent `KAFKA_BOOTSTRAP_SERVERS: kafka:29092` en Docker.

Trois topics sont utilisés :

| Topic | Producteur | Clé | Consommateurs (groupes) |
|---|---|---|---|
| `exam.graded` | Smart Space (`ExamService`) | `studentId` en `String` | `academic-group`, `notification-group`, `analytics-group` |
| `exam.session.opened` | Smart Space (`ExamAuthoringService`) | `studentId` en `String` | `notification-session-opened-group` |
| `student.created` | Academic (`StudentService`) | `studentNumber` en `String` | `admin-group` |

`exam.graded` et `exam.session.opened` sont **déclarés explicitement** par `gRPC/src/main/java/com/educampus/smartspace/kafka/KafkaTopicConfig.java:17-33`, tous deux avec 1 partition / 1 réplica pour la démo locale :

```java
@Bean
public NewTopic examGradedTopic() {
    return TopicBuilder.name("exam.graded")
            .partitions(1)
            .replicas(1)
            .build();
}

@Bean
public NewTopic examSessionOpenedTopic() {
    return TopicBuilder.name("exam.session.opened")
            .partitions(1)
            .replicas(1)
            .build();
}
```

`student.created`, lui, n'a pas de bean `NewTopic` : il repose sur la création automatique du broker. Les consommateurs lisent depuis `earliest` (`academic-service/application.yml:29-37`, `notification-service/application.yml:10-18`, `analytics-service/application.yml:10-18`, `university-administration/application.yml:12-22`), ce qui permet de rejouer les événements après un redémarrage en démo.

Les producteurs sérialisent en JSON avec `JsonSerializer`, sans header de type (`spring.json.add.type.headers: false`) : `academic-service/application.yml:22-28`, `gRPC/src/main/resources/application.properties:40-45`. Les consommateurs utilisent `JsonDeserializer` avec un type par défaut explicite (`spring.json.value.default.type`) et désactivent `spring.json.use.type.headers`.

### 3.2 Producteurs

**Smart Space, `exam.graded`** — `gRPC/src/main/java/com/educampus/smartspace/kafka/ExamEventPublisher.java:22-51` :

```java
static final String TOPIC = "exam.graded";

public void publishExamGraded(ExamGradedEvent event) {
    // Key = studentId (string) → all events for a student land on the same partition
    String key = String.valueOf(event.studentId());
    CompletableFuture<SendResult<String, ExamGradedEvent>> future =
            kafkaTemplate.send(TOPIC, key, event);
    future.whenComplete((result, ex) -> { ... log partition/offset ... });
}
```

La clé `studentId` garantit l'ordre des événements d'un même étudiant dans la partition (utile ici malgré une seule partition). L'envoi est **asynchrone** : le commentaire de `:14-15` indique que la réponse gRPC n'attend pas l'accusé Kafka (`fire-and-forget` observé). Le callback journalise la partition et l'offset, ou l'erreur.

L'événement est publié aux deux points de sortie du service métier :

- `ExamService.java:85-87` dans `submitExam()` (RPC unaire et REST submit) ;
- `ExamService.java:159-161` dans `streamExamProgress()` (RPC streaming et SSE).

Le record `ExamGradedEvent` (`gRPC/.../kafka/ExamGradedEvent.java:9-30`) contient `examSessionId`, `studentId`, `examId`, `totalScore`, `maxScore`, `grade`, `passed`, `gradedAt` (ISO-8601) et `serviceName = "smart-space-exam-service"`.

**Smart Space, `exam.session.opened`** — `ExamAuthoringService.openSession()` (`gRPC/.../service/ExamAuthoringService.java:168-201`) appelle `ExamEventPublisher.publishSessionOpened(...)` après avoir positionné `startedAt`, `endsAt` et le statut `IN_PROGRESS`. Le record `ExamSessionOpenedEvent` contient `examSessionId`, `studentId`, `examId`, `title`, `durationMin`, `startedAt`, `endsAt`, `openedBy` et `serviceName`. Cet événement est la notification réelle reçue par l'étudiant quand l'enseignant ouvre l'épreuve : il n'y a aucun faux message généré par le frontend.

**Academic, `student.created`** — `projet_SOA-feature-openapi-students-courses/academic-service/src/main/java/com/educampus/academic/service/StudentService.java:104-125` :

```java
Student saved = repository.saveAndFlush(student);
publishStudentCreated(saved);
...
private void publishStudentCreated(Student saved) {
    if (kafkaTemplate == null) return;
    try {
        Map<String, Object> payload = Map.of(
                "id", saved.getId(), "studentNumber", saved.getStudentNumber(),
                "firstName", ..., "lastName", ..., "email", ...,
                "level", ..., "program", ..., "createdAt", Instant.now().toString());
        kafkaTemplate.send("student.created", saved.getStudentNumber(), payload);
    } catch (Exception e) {
        log.warn("Kafka publish student.created failed for {}: {}", ...);
    }
}
```

La publication est **best-effort** : un échec Kafka ne fait pas échouer la création de l'étudiant (`:123-125`). À noter : l'appel `send()` étant asynchrone, le `try/catch` n'attrape que les erreurs synchrones d'envoi ; les erreurs de broker arrivent dans le `CompletableFuture` ignoré ici. C'est une limite de robustesse à connaître.

### 3.3 Consommateurs séparés

1. **Academic — `academic-group`** : `academic-service/src/main/java/com/educampus/academic/kafka/ExamGradedAcademicConsumer.java:41-85`. `@KafkaListener(topics = "exam.graded", groupId = "academic-group")` et `@Transactional`. Il retrouve l'`Exam` puis l'`Enrollment`, normalise la note sur `exam.getMaxGrade()` (`:62-66`), et crée ou met à jour un `Result` avec `source = EXAM_AUTO` et `status = PUBLISHED` (`:68-82`). **Celui-ci écrit donc en PostgreSQL, pas en mémoire.** Il est activable/désactivable via `academic.kafka.consumer.enabled` (`:23` et `application.yml:39-42`).

2. **Notification — `notification-group`** : `notification-service/src/main/java/com/educampus/notification/consumer/ExamGradedConsumer.java:33-56`. Il reçoit un `ConsumerRecord<String, ExamGradedEvent>`, journalise topic/partition/offset, puis appelle `NotificationService.addFromEvent(event)`. Le bean est activé par défaut ; `notification-service/application.yml:11` fixe le groupe et `:12` l'offset `earliest`.

   Un second consommateur, `ExamSessionOpenedConsumer` (`notification-session-opened-group`), écoute `exam.session.opened` et appelle `NotificationService.addFromSessionOpened(event)`, ce qui crée une notification de type `SESSION_OPENED` visible dans la cloche et le flux SSE de l'étudiant.

3. **Analytics — `analytics-group`** : `analytics-service/src/main/java/com/educampus/analytics/kafka/ExamGradedAnalyticsConsumer.java:20-25`. Délègue à `AnalyticsService.recordEvent(event)`.

4. **Administration — `admin-group`** : `projet_SOA-feature-admin-data-model/university-administration/src/main/java/com/educampus/administration/kafka/StudentCreatedConsumer.java:27-48`. Consomme `student.created` et fait un `INSERT ... ON CONFLICT DO UPDATE` dans `university_admin.students` (`:33-43`) : la synchronisation Academic → administration se fait ainsi par événement, en plus de l'appel SOAP synchrone pour l'éligibilité.

### 3.4 État en mémoire et exposition REST/SSE

`notification-service/src/main/java/com/educampus/notification/service/NotificationService.java:25-91` :

```java
static final int MAX_SIZE = 500;
private final ConcurrentLinkedDeque<Notification> store = new ConcurrentLinkedDeque<>();
private final CopyOnWriteArrayList<SseEmitter> emitters = new CopyOnWriteArrayList<>();

public SseEmitter subscribe() {
    SseEmitter emitter = new SseEmitter(0L); // pas de timeout applicatif
    emitters.add(emitter);
    emitter.onCompletion(() -> emitters.remove(emitter));
    ...
}
public Notification addFromEvent(ExamGradedEvent event) {
    store.addFirst(Notification.from(event));
    while (store.size() > MAX_SIZE) store.pollLast();
    for (SseEmitter emitter : emitters) {
        emitter.send(SseEmitter.event().name("notification").data(notification));
    }
    ...
}
```

`analytics-service/src/main/java/com/educampus/analytics/service/AnalyticsService.java:24-143` suit le même motif : deque bornée à 500 événements, `ConcurrentHashMap` de distribution des notes, méthodes `synchronized`, diffusion d'un `AnalyticsSummary` recomputé à chaque événement via l'event SSE `analytics`.

Endpoints exposés :

| Service | Fichier | Routes |
|---|---|---|
| Notification | `notification-service/.../controller/NotificationController.java:33-69` | `GET /api/notifications?limit=20`, `GET /api/notifications/student/{id}`, `GET /api/notifications/stream` (SSE, event `notification`), `GET /api/notifications/health` |
| Analytics | `analytics-service/.../controller/AnalyticsController.java:26-57` | `GET /api/analytics/summary`, `GET /api/analytics/exams/{id}`, `GET /api/analytics/recent`, `GET /api/analytics/stream` (SSE, event `analytics`), `GET /api/analytics/health` |

La gateway route ces préfixes vers les bons conteneurs (`api-gateway/application.yml:50-65`) et gère le CORS centralisé (`:9-27`).

Côté Angular :

- `frontend/FrontendInterface/src/app/core/services/api.service.ts:96-124` : méthode générique `stream<T>()` qui ouvre un `EventSource`. Comme `EventSource` ne permet pas de poser d'en-tête `Authorization`, le JWT est passé en **query param** `?token=...` (`:104-106`), ce que le filtre de la gateway accepte (`JwtAuthenticationFilter.java:72-76`).
- `api.service.ts:130-136` et `:282-288` : `getNotifications()`/`streamNotifications()` et `getAnalyticsSummary()`/`streamAnalytics()`.
- `frontend/FrontendInterface/src/app/components/dashboard/dashboard.component.ts` : `forkJoin` des appels REST au chargement (`notifications`, `analytics`, étudiants, cours, salles) puis abonnement aux deux flux SSE via `switchMap` sur un `BehaviorSubject` de reconnexion ; chaque notification reçue incrémente `liveEventCount` et met à jour `lastKafkaUpdate`. Les deux flux utilisent en plus `retry({delay: timer(15000)})` : une coupure réseau ne tue plus définitivement l'abonnement.
- `frontend/FrontendInterface/src/app/components/notifications/notifications-bell.component.ts` : polling de 15 s **en plus** du flux SSE, pour se resynchroniser après une déconnexion. Le polling ne pilote plus le témoin « live » : celui-ci n'est vert que lorsque le SSE émet effectivement un événement. Le flux SSE se réabonne automatiquement après 10 s en cas d'erreur (`retry`). La cloche n'est montée que si `authService.isAuthenticated` est vrai (sinon `GET /api/notifications?limit=15` renverrait `401` avant login), et un étudiant ne reçoit dans son panneau que les notifications dont le `studentId` correspond à son dossier issu du JWT — si le profil n'a pas pu être chargé, le panneau reste vide plutôt que d'afficher le flux de tout le monde.

### 3.4.1 Durcissement final du frontend (audit de bout en bout)

Le dernier audit du client Angular a supprimé les dernières valeurs inventées et les doubles écritures :

- `academic` et `portal` résolvent `GET /students/me` **avant** de charger `GET /results?studentId=...` : les notes affichées sont celles du dossier réellement rattaché au JWT, y compris au premier chargement.
- Le formulaire d'inscription d'étudiant exige un `studentNumber` valide (4–20 caractères), un email et un téléphone saisis : plus de matricule `IIT-${Date.now()}`, d'email déduit ni de `+216 20 000 000`. Le `level` est converti en entier dans la plage `[1,5]` attendue par `StudentRequest`.
- Les réservations envoient le `roomId` réel et `examenSessionId = ''` lorsqu'aucune session n'est sélectionnée (le proto gRPC accepte une chaîne vide) : plus de `roomId: 1` ni de `SES-${Date.now()}`. Le type de salle est `Non renseigné` quand le contrat gRPC `Room` ne le fournit pas, au lieu d'être forcé à « Salle de Cours ».
- L'emploi du temps ne fabrique plus de jour de la semaine à partir de l'index du cours : il affiche le jour réellement présent dans le créneau, sinon « Non planifié ».
- L'écran d'éligibilité administrative n'affiche plus quatre critères dérivés du seul booléen SOAP : il montre `eligible`, `status`, les crédits enregistrés dans Academic et la date d'audit. La fiche de demande transmise est relue depuis le registre SOAP et non reconstruite dans le navigateur.
- Toutes les écritures (étudiants, cours, inscriptions, résultats, certificats, réservations, examens, sessions) portent un garde-fou `en cours` qui désactive le bouton pendant l'appel HTTP. C'est le même correctif que celui appliqué au `400` de création de question : un double-clic ne peut plus produire de `400`/`409` en série.
- `/login` n'affiche plus de boutons pré-remplissant les identifiants de démonstration : les comptes sont documentés et authentifiés côté `auth-service`, pas codés dans le composant.

### 3.5 Limites réelles de la démo

- Les notifications et les statistiques analytics sont **en mémoire** : un redémarrage du conteneur vide le magasin. Comme les consommateurs démarrent sur `earliest`, les événements encore présents dans Kafka sont rejoués et l'état se reconstruit ; les événements expirés ou supprimés du broker restent perdus.
- Les `SseEmitter` sont locaux à une instance : sans session collante ou bus de diffusion, deux réplicas d'un même service n'enverraient pas les événements reçus par l'autre.
- `exam.graded` est déclaré avec **1 partition / 1 réplica** (`KafkaTopicConfig.java:20-23`) : il n'y a ni parallélisme de consommation ni tolérance à la perte d'un broker. Le commentaire du fichier le dit explicitement.
- Le `fire-and-forget` de `ExamEventPublisher` signifie qu'un incident Kafka peut faire perdre l'événement après que la note a déjà été renvoyée au client gRPC. Un système réel utiliserait une table outbox ou attendrait l'accusé.
- Academic applique l'événement `exam.graded` à une session d'examen `NORMAL` et retrouve l'inscription par `findFirstByStudentIdAndCourseIdOrderByIdDesc` : si plusieurs inscriptions existent, la plus récente est utilisée. C'est un choix de simplification de démo.

---

## 4. Résilience4j : retries, circuit breaker, timeouts et fallbacks

### 4.1 Ce que Resilience4j apporte (et ce qui est réellement utilisé)

Résilience4j est une bibliothèque de **résilience fonctionnelle** pour Java. Ses briques :

| Brique | Rôle | État dans ce dépôt |
|---|---|---|
| **TimeLimiter** | borne la durée d'un appel asynchrone | instance `universityAdmin` configurée à `6s` (`application.yml:113-116`) mais **aucune annotation `@TimeLimiter` ni décorateur programmatique trouvé** : la config est inerte en l'état. Les timeouts réels sont ceux du transport (voir ci-dessous). |
| **Retry** | rejoue les erreurs transitoires avec backoff | implémenté sur les deux méthodes SOAP via `@Retry` |
| **CircuitBreaker** | coupe temporairement un dépendant défaillant pour éviter de saturer | implémenté sur les deux méthodes SOAP via `@CircuitBreaker` |
| **Bulkhead** | limite la concurrence (threads/sémaphore) | **aucun bulkhead configuré** |
| **Fallback** | réponse contrôlée quand tout échoue | implémenté : exception 503 explicite, jamais de faux résultat |

Les timeouts effectivement actifs sont :

- SOAP : `university-admin.connect-timeout-ms: 2000` et `read-timeout-ms: 5000` (`academic-service/application.yml:76-79`), appliqués dans `config/UniversityAdministrationConfig.java:26-37` via `HttpUrlConnectionMessageSender.setConnectionTimeout(Duration.ofMillis(...))` et `setReadTimeout(...)`.
- gRPC : `deadline(5s)` configuré dans le constructeur (`SmartSpaceGrpcClient.java:83`) et appliqué via `withDeadlineAfter(...)` sur chaque stub (`:93`, `:100`), décrit en section 1.4.

> **Précision importante** : contrairement à ce qu'on pourrait attendre, **le client gRPC n'est pas décoré par Resilience4j**. `SmartSpaceGrpcClient.java` ne contient ni `@Retry`, ni `@CircuitBreaker`, ni `@TimeLimiter`. C'est cohérent avec la sémantique métier : soumettre un examen n'est pas idempotent (le serveur refuse une resoumission, `gRPC/.../service/ExamService.java:176-179`), donc rejouer automatiquement l'appel pourrait créer des doublons ou des effets Kafka indésirables. Sa protection est le deadline + la traduction des statuts. Le fichier `projet_SOA-feature-openapi-students-courses/docs/integrations.md:98-123` décrit une cible (« à appliquer sur chaque appel sortant ») avec des noms de variables différents (`SMART_SPACE_GRPC_HOST`, `GRPC_DEADLINE_MS`) : **ce n'est pas l'état implémenté**, la source de vérité est `academic-service/application.yml` + les classes annotées.

Dépendances : `academic-service/pom.xml:117-126` :

```xml
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-aop</artifactId>
</dependency>
<dependency>
    <groupId>io.github.resilience4j</groupId>
    <artifactId>resilience4j-spring-boot3</artifactId>
    <version>${resilience4j.version}</version>  <!-- 2.2.0, pom.xml:27 -->
</dependency>
```

`spring-boot-starter-aop` est indispensable : les annotations `@Retry` et `@CircuitBreaker` sont implémentées par des aspects AOP.

### 4.2 Configuration exacte

`projet_SOA-feature-openapi-students-courses/academic-service/src/main/resources/application.yml:88-116` :

```yaml
resilience4j:
  retry:
    instances:
      universityAdmin:
        max-attempts: 3
        wait-duration: 300ms
        enable-exponential-backoff: true
        exponential-backoff-multiplier: 2
        retry-exceptions:
          - com.educampus.academic.exception.UniversityAdministrationUnavailableException
  circuitbreaker:
    instances:
      universityAdmin:
        sliding-window-size: 10
        minimum-number-of-calls: 3
        failure-rate-threshold: 50
        wait-duration-in-open-state: 10s
        permitted-number-of-calls-in-half-open-state: 2
        automatic-transition-from-open-to-half-open-enabled: true
        record-exceptions:
          - com.educampus.academic.exception.UniversityAdministrationUnavailableException
        ignore-exceptions:
          - com.educampus.academic.exception.UniversityAdministrationRejectedException
  timelimiter:
    instances:
      universityAdmin:
        timeout-duration: 6s
```

Lecture pédagogique :

- `max-attempts: 3` = 1 appel initial + 2 rejoués ; `wait-duration: 300ms` avec multiplicateur `2` donne des attentes d'environ 300 ms puis 600 ms.
- `sliding-window-size: 10`, `minimum-number-of-calls: 3` : le taux d'échec n'est évalué qu'après au moins 3 appels ; au-delà de 50 % d'échecs, le circuit s'ouvre.
- `wait-duration-in-open-state: 10s` : au bout de 10 s, le circuit passe en **half-open** et autorise 2 appels Tests ; s'ils réussissent, le circuit se referme, sinon il rouvre.
- `retry-exceptions` limite le retry aux erreurs **transitoires** ; `ignore-exceptions` exclut les refus métier du calcul du taux d'échec du circuit.

### 4.3 Annotations et fallbacks sur le client SOAP

`projet_SOA-feature-openapi-students-courses/academic-service/src/main/java/com/educampus/academic/soap/UniversityAdministrationClient.java:33-63` :

```java
@CircuitBreaker(name = "universityAdmin", fallbackMethod = "checkEligibilityFallback")
@Retry(name = "universityAdmin")
public CheckEligibilityResponse checkEligibility(String studentId, String academicYear) {
    CheckEligibilityRequest request = new CheckEligibilityRequest();
    request.setStudentId(studentId);
    request.setAcademicYear(academicYear);
    return (CheckEligibilityResponse) send(request);
}

/** Fallback contrôlé : on ne fabrique jamais un résultat d'éligibilité erroné. */
public CheckEligibilityResponse checkEligibilityFallback(
        String studentId, String academicYear, Throwable cause) {
    throw new UniversityAdministrationUnavailableException(
            "Mode dégradé : éligibilité indisponible (circuit breaker)", cause);
}

@CircuitBreaker(name = "universityAdmin", fallbackMethod = "submitCertificationFallback")
@Retry(name = "universityAdmin")
public SubmitCertificationResponse submitCertification(...) { ... }

/** Fallback contrôlé : erreur 503 explicite plutôt qu'une fausse certification. */
public SubmitCertificationResponse submitCertificationFallback(..., Throwable cause) {
    throw new UniversityAdministrationUnavailableException(
            "Mode dégradé : dépôt de certification indisponible (circuit breaker)", cause);
}
```

Le fallback **ne retourne pas un `CheckEligibilityResponse` favorable** : il lève une exception. `GlobalExceptionHandler.java:89-94` la traduit en `503 Service Unavailable` avec un corps `ErrorResponse` lisible. Le message « Mode dégradé » permet de distinguer une panne aval d'une règle métier.

### 4.4 Pourquoi les SOAP Faults métier ne sont pas retentées

La méthode privée `send()` (`UniversityAdministrationClient.java:65-79`) sépare deux familles d'erreurs :

```java
try {
    return template.marshalSendAndReceive(request);
} catch (SoapFaultClientException e) {
    // Refus métier de l'administration -> 422
    throw new UniversityAdministrationRejectedException(e.getMessage());
} catch (WebServiceClientException e) {
    // Délai dépassé ou service injoignable -> 503
    if (isTimeout(e)) {
        throw new UniversityAdministrationUnavailableException(
                "délai dépassé en attendant l'administration", e);
    }
    throw new UniversityAdministrationUnavailableException(e);
}
```

`isTimeout()` (`:81-88`) parcourt la chaîne de causes à la recherche d'un `SocketTimeoutException`.

- Une **SOAP Fault** (« étudiant introuvable », « année invalide », doublon, …) est déterministe : la rejouer trois fois ne changera rien, et le retry masquerait un refus métier derrière une erreur technique. Elle devient `UniversityAdministrationRejectedException`, qui n'est **ni** dans `retry-exceptions`, **ni** comptée comme échec du circuit (`ignore-exceptions`) ; `GlobalExceptionHandler.java:83-87` la traduit en `422`.
- Une **indisponibilité réseau / timeout** est transitoire : elle devient `UniversityAdministrationUnavailableException`, seule exception éligible au retry et enregistrée comme échec du circuit → `503` après épuisement.

Le workflow qui consomme ces appels est `CertificationRequestService.java:34-56` : il vérifie d'abord l'éligibilité (`:43`), refuse l'étudiant non éligible (`:44-47`), puis dépose la certification (`:49`). Comme le fallback lève une exception, aucune certification n'est enregistrée « au hasard » pendant une panne.

### 4.5 Procédure de démonstration (panne SOAP)

```bash
# 0. Récupérer un JWT admin
TOKEN=$(curl -s -X POST http://localhost:8085/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"admin123"}' | jq -r .accessToken)

# 1. Arrêter le service SOAP
docker stop educampus-soap-admin

# 2. Déclencher l'appel : retry (3 tentatives, 300 ms puis 600 ms) + timeout de lecture 5 s
curl -i -X POST http://localhost:8085/api/v1/certification-requests \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"studentId":2,"certificationType":"SUCCESS_CERTIFICATE"}'
# → 503 {"status":503,...,"message":"Mode dégradé : ... (circuit breaker)"}
#    latence observée sur la stack live : ~7 s (docs/verification-and-demo.md:69-70)
#    ordre de grandeur = 2e/3e tentatives + timeouts de connexion/lecture + backoff
#    (le chiffre dépend du mode d'échec : connection refused immédiat ou timeout)

# 3. Redémarrer l'administration
docker start educampus-soap-admin

# 4. Attendre la demi-ouverture (10 s), puis 2 appels-tests autorisés
sleep 12
curl -i -X POST http://localhost:8085/api/v1/certification-requests \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"studentId":2,"certificationType":"SUCCESS_CERTIFICATE"}'
# → 200 (circuit refermé après réussite des appels en half-open)
```

Variante PowerShell (identique à `docs/verification-and-demo.md:60-75`) :

```powershell
docker stop educampus-soap-admin
curl.exe -i -X POST http://localhost:8085/api/v1/certification-requests `
  -H "Authorization: Bearer $token" -H 'Content-Type: application/json' `
  -d '{"studentId":2,"certificationType":"SUCCESS_CERTIFICATE"}'
docker start educampus-soap-admin
```

**Observer l'état du circuit** : la configuration n'expose que `health,info,metrics` (`academic-service/application.yml:44-49`) et ne pose pas `management.health.circuitbreakers.enabled=true`. Par conséquent, `GET /actuator/health` ne garantit *pas* l'affichage de l'état Resilience4j tel quel. Pour l'observer, il faut temporairement compléter la configuration (changement de configuration, pas de code) :

```yaml
management:
  endpoints:
    web:
      exposure:
        include: health,info,metrics,circuitbreakers,circuitbreakerevents
  health:
    circuitbreakers:
      enabled: true
```

 puis `curl -s http://localhost:8081/actuator/circuitbreakers`. En l'absence de cette modification, les logs d'Academic (`docker compose logs -f rest-academic-service`) et la latence/statut HTTP restent les signaux de la démo. L'état du circuit est **en mémoire** : redémarrer Academic remet le compteur à zéro.

---

## 5. Pourquoi ces choix

- **Binaire là où ça compte, JSON à la périphérie.** Le protocole et les stubs générés garantissent un contrat typé et versionné (numéros de champs), une sérialisation compacte et le multiplexage HTTP/2 entre services, tout en laissant au navigateur une API REST/SSE qu'il sait consommer nativement. On paie le coût du JSON une seule fois, au bord du système.
- **Des adaptateurs, pas des doublons métier.** `ExamGrpcService` (gRPC), `ExamController` (REST/SSE) et `GrpcExamController` (pont REST→gRPC) délèguent tous au même `ExamService`. La logique de correction et la publication Kafka ne sont écrites qu'une fois.
- **Une deadline explicite plutôt qu'un blocage infini.** 5 s sur l'appel gRPC, 2 s/5 s sur le client SOAP : chaque dépendance distante borne son attente, et l'erreur est traduite en statut HTTP explicite pour l'appelant.
- **Retry sélectif.** On ne rejoue que ce qui est transitoire. Un refus métier SOAP (422) ou une session d'examen déjà soumise (409) sont définitifs : les rejouer serait faux, coûteux et potentiellement dangereux.
- **Fallback honnête.** En mode dégradé, le système dit « je ne sais pas » (503) au lieu d'inventer une éligibilité ou une certification. C'est préférable pour la confidentialité et pour la confiance dans les résultats.
- **Événements pour découpler.** `exam.graded` permet à trois consommateurs indépendants (Academic pour la persistance, Notification et Analytics pour l'affichage) de réagir sans que le service de correction ne connaisse leurs API. `student.created` synchronise l'administration sans couplage synchrone supplémentaire.
- **Traçage complet en démo.** Sampling 1.0 et export OTLP vers Jaeger donnent une visibilité immédiate sur les 7 services ; le bloc `otel.*` est conservé pour la documentation des variables d'environnement mais n'est pas la source de configuration Spring Boot 3.3.
- **Des choix assumés comme pédagogiques.** Comptes en mémoire, notifications/analytics en mémoire, topics à 1 partition, gRPC en plaintext : cela rend la démo reproductible sur un portable avec `docker compose`, mais ce n'est pas une configuration de production.

---

## 6. Vérification rapide

```bash
# Démarrage complet
cd <racine du projet>
cp .env.example .env
docker compose up -d --build
docker compose ps

# --- gRPC via le pont REST d'Academic (deadline 5 s) ---
TOKEN=$(curl -s -X POST http://localhost:8085/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"admin123"}' | jq -r .accessToken)

curl -i -X POST \
  'http://localhost:8085/api/v1/academic/exams/sessions/1/submit-via-grpc' \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"examId":101,"studentId":42,"answers":[
        {"questionId":1,"selectedOptionId":2,"textResponse":""},
        {"questionId":2,"selectedOptionId":7,"textResponse":""},
        {"questionId":3,"selectedOptionId":null,
         "textResponse":"gRPC uses HTTP/2 and Protocol Buffers while REST uses JSON"}]}'
# → 200 + totalScore/maxScore/grade/passed
#   (créer une session neuve si la session 1 est déjà soumise ; voir scripts/demo-e2e.ps1, § 3)

# --- Effet Kafka dans les deux consommateurs séparés ---
curl -s 'http://localhost:8085/api/notifications?limit=10'  -H "Authorization: Bearer $TOKEN"
curl -s 'http://localhost:8085/api/analytics/summary'       -H "Authorization: Bearer $TOKEN"
# Flux temps réel (SSE) : EventSource côté navigateur, ou :
curl -N 'http://localhost:8085/api/notifications/stream?token='"$TOKEN"
curl -N 'http://localhost:8085/api/analytics/stream?token='"$TOKEN"

# Voir les topics et les groupes
docker exec kafka kafka-topics --bootstrap-server localhost:9092 --list
docker exec kafka kafka-consumer-groups --bootstrap-server localhost:9092 --list

# --- Jaeger ---
curl -s http://localhost:16686/api/services
# UI : http://localhost:16686 → Service "academic-service" → Find Traces

# --- Résilience : voir la section 4.5 ---
docker stop educampus-soap-admin   # puis curl certification → 503 après ~7 s
docker start educampus-soap-admin  # puis curl après 12 s → 200

# --- Test automatisé complet (16 checks) ---
powershell -ExecutionPolicy Bypass -File scripts/demo-e2e.ps1
```

Commandes PowerShell équivalentes pour les flux SSE et les topics :

```powershell
curl.exe -N "http://localhost:8085/api/notifications/stream?token=$token"
docker exec kafka kafka-topics --bootstrap-server localhost:9092 --list
docker compose logs -f rest-academic-service
```

**Signaux d'alerte rapides** :

| Symptôme | Cause probable |
|---|---|
| Aucun service dans `GET /api/services` | URL OTLP sans `/v1/traces` (404) ou `COLLECTOR_OTLP_ENABLED=false` |
| `503` sur `submit-via-grpc` | Smart Space arrêté ou deadline 5 s dépassée (`DEADLINE_EXCEEDED`) |
| `409` sur `submit-via-grpc` | session déjà soumise (`FAILED_PRECONDITION`/`ALREADY_EXISTS`) |
| Notifications/SSE vides | aucun `exam.graded` publié, consommateur en `earliest` pas encore démarré, ou `notification-service` redémarré après purge du topic |
| `503` « Mode dégradé » sur certification | SOAP indisponible : retry épuisé ou circuit ouvert (voir §4.5) |

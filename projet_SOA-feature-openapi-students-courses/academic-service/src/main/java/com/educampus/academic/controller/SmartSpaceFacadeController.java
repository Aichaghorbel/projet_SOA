package com.educampus.academic.controller;

import com.educampus.academic.grpc.SmartSpaceGrpcClient;
import com.educampus.academic.grpc.SmartSpaceGrpcClient.OptionInput;
import com.educampus.academic.grpc.SmartSpaceGrpcClient.QuestionInput;
import com.educampus.academic.grpc.SmartSpaceGrpcClient.ReservationInput;
import com.educampus.academic.grpc.SmartSpaceGrpcClient.SessionInput;
import com.educampus.academic.grpc.SmartSpaceGrpcClient.StudentAnswer;
import com.educampus.academic.grpc.SmartSpaceJsonMapper;
import com.educampus.smartspace.grpc.exam.ExamProgressEvent;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Facade REST exposee par Academic pour toutes les ressources Smart Space.
 *
 * <p>La Gateway n'a qu'une seule route applicative : /api/** -> academic-service.
 * Academic convertit chaque requete HTTP/JSON en appel gRPC binaire vers
 * Smart Space, puis renvoie du JSON (ou un flux SSE) au navigateur. Le protocole
 * gRPC n'est donc jamais expose au bord du systeme.</p>
 */
@RestController
@Tag(name = "Smart Space facade", description = "REST/JSON -> gRPC/protobuf (Academic -> Smart Space)")
public class SmartSpaceFacadeController {

    private static final Logger log = LoggerFactory.getLogger(SmartSpaceFacadeController.class);

    private final SmartSpaceGrpcClient grpc;
    private final SmartSpaceJsonMapper mapper;

    public SmartSpaceFacadeController(SmartSpaceGrpcClient grpc, SmartSpaceJsonMapper mapper) {
        this.grpc = grpc;
        this.mapper = mapper;
    }

    // ---------------------------------------------------------------------
    // Salles et réservations
    // ---------------------------------------------------------------------

    @GetMapping("/api/rooms")
    @Operation(summary="Lister les salles (gRPC SmartSpace)")
    public List<Map<String, Object>> rooms() {
        return grpc.listRooms().stream().map(mapper::room).toList();
    }

    @GetMapping("/api/reservations")
    @Operation(summary="Lister les réservations (gRPC SmartSpace)")
    public List<Map<String, Object>> reservations() {
        return grpc.listReservations().stream().map(mapper::reservation).toList();
    }

    @PostMapping("/api/reservations")
    @Operation(summary="Créer une réservation (gRPC SmartSpace)")
    public ResponseEntity<Map<String, Object>> createReservation(@RequestBody Map<String, Object> body) {
        String user = text(body.get("etudiantId"));
        if (user == null) user = text(body.get("user"));
        if (user == null) user = text(body.get("bookedBy"));
        ReservationInput input = new ReservationInput(
                asLong(body.get("roomId")),
                user,
                text(body.get("startTime")),
                text(body.get("endTime")),
                text(body.get("examenSessionId")));
        return ResponseEntity.status(201).body(mapper.reservation(grpc.createReservation(input)));
    }

    // ---------------------------------------------------------------------
    // Sessions d'examen
    // ---------------------------------------------------------------------

    @GetMapping("/api/v1/exams/sessions")
    @Operation(summary="Lister les sessions (gRPC SmartSpace)")
    public List<Map<String, Object>> sessions(
            @RequestParam(required = false) Long studentId,
            @RequestParam(required = false) Long examId) {
        return grpc.listSessions(studentId, examId).getSessionsList().stream()
                .map(mapper::session)
                .toList();
    }

    @GetMapping("/api/v1/exams/sessions/{sessionId}")
    @Operation(summary="Récupérer une session (gRPC SmartSpace)")
    public Map<String, Object> session(@PathVariable long sessionId) {
        return mapper.session(grpc.getSession(sessionId));
    }

    @PostMapping("/api/v1/exams/sessions")
    @Operation(summary="Créer une session (gRPC SmartSpace)")
    public ResponseEntity<Map<String, Object>> createSession(@RequestBody Map<String, Object> body) {
        SessionInput input = new SessionInput(
                asLong(body.get("examId")),
                asLong(body.get("studentId")),
                body.get("roomId") == null ? null : asLong(body.get("roomId")),
                asDouble(body.get("maxScore")),
                body.get("durationMin") == null ? null : asInt(body.get("durationMin")));
        return ResponseEntity.status(201).body(mapper.session(grpc.createSession(input)));
    }

    /**
     * L'enseignant ouvre une session préparée : l'échéance est calculée côté
     * SmartSpace et un événement Kafka {@code exam.session.opened} est publié.
     */
    @PostMapping("/api/v1/exams/sessions/{sessionId}/open")
    @Operation(summary="Ouvrir une session (REST → gRPC, démarre le chrono serveur + Kafka)")
    public Map<String, Object> openSession(@PathVariable long sessionId,
                                           @RequestBody(required = false) Map<String, Object> body) {
        Integer durationMin = body == null || body.get("durationMin") == null
                ? null : asInt(body.get("durationMin"));
        return mapper.session(grpc.openSession(sessionId, durationMin));
    }

    @PostMapping("/api/v1/exams/sessions/{sessionId}/submit")
    @Operation(summary="Soumettre un examen via le RPC unaire SubmitExam")
    public Map<String, Object> submit(
            @PathVariable long sessionId,
            @RequestParam long studentId,
            @RequestParam long examId,
            @RequestBody List<Map<String, Object>> answers) {
        return mapper.submission(grpc.submitExam(sessionId, examId, studentId, answers(answers)));
    }

    /**
     * Pont SSE : le server-streaming gRPC est consommé cote Academic et re-emis
     * en text/event-stream pour le navigateur. Le dernier evenement porte le
     * resultat complet (champ protobuf final_result).
     */
    @PostMapping(value = "/api/v1/exams/sessions/{sessionId}/stream-submit",
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary="Correction en streaming : gRPC server-streaming -> SSE")
    public SseEmitter streamSubmit(
            @PathVariable long sessionId,
            @RequestParam long studentId,
            @RequestParam long examId,
            @RequestBody List<Map<String, Object>> answers) {
        SseEmitter emitter = new SseEmitter(60_000L);
        CompletableFuture.runAsync(() -> {
            try {
                Iterator<ExamProgressEvent> events =
                        grpc.streamExamProgress(sessionId, examId, studentId, answers(answers));
                while (events.hasNext()) {
                    ExamProgressEvent event = events.next();
                    if (event.hasFinalResult()) {
                        emitter.send(SseEmitter.event().name("completed")
                                .data(mapper.submission(event.getFinalResult())));
                    } else {
                        emitter.send(SseEmitter.event().name("progress").data(mapper.progress(event)));
                    }
                }
                emitter.complete();
            } catch (Exception e) {
                // Un SseEmitter deja engage dans une reponse text/event-stream ne peut pas
                // etre relaye vers le @RestControllerAdvice : Spring tentera de rendre du
                // JSON alors que le client n'accepte que du SSE (HttpMediaTypeNotAcceptableException)
                // et renverra un 500 vide. On emet donc un evenement SSE "error" explicite,
                // que le frontend transforme en Observable.error().
                log.error("SSE stream error for session {}: {}", sessionId, e.getMessage());
                try {
                    emitter.send(SseEmitter.event().name("error")
                            .data(Map.of("message", e.getMessage() == null ? "Erreur de correction" : e.getMessage())));
                } catch (Exception sendError) {
                    log.warn("Impossible d'emettre l'evenement SSE d'erreur pour la session {}: {}",
                            sessionId, sendError.getMessage());
                } finally {
                    emitter.complete();
                }
            }
        });
        return emitter;
    }

    // ---------------------------------------------------------------------
    // Questions et options (préparation enseignant)
    // ---------------------------------------------------------------------

    @GetMapping("/api/v1/exams/{examId}/questions")
    @Operation(summary="Lister les questions d'un examen (gRPC SmartSpace)")
    public List<Map<String, Object>> questions(@PathVariable long examId) {
        return grpc.listQuestions(examId).getQuestionsList().stream()
                .map(mapper::question)
                .toList();
    }

    @PostMapping("/api/v1/exams/questions")
    @Operation(summary="Créer une question avec ses options (gRPC SmartSpace)")
    public ResponseEntity<Map<String, Object>> createQuestion(@RequestBody Map<String, Object> body) {
        return ResponseEntity.status(201)
                .body(mapper.question(grpc.createQuestion(question(body))));
    }

    @PutMapping("/api/v1/exams/questions/{questionId}")
    @Operation(summary="Modifier une question (gRPC SmartSpace)")
    public Map<String, Object> updateQuestion(@PathVariable long questionId,
                                              @RequestBody Map<String, Object> body) {
        return mapper.question(grpc.updateQuestion(questionId, question(body)));
    }

    @DeleteMapping("/api/v1/exams/questions/{questionId}")
    @Operation(summary="Supprimer une question (gRPC SmartSpace)")
    public ResponseEntity<Void> deleteQuestion(@PathVariable long questionId) {
        grpc.deleteQuestion(questionId);
        return ResponseEntity.noContent().build();
    }

    // ---------------------------------------------------------------------
    // Conversion JSON -> DTO gRPC (aucune logique métier ici)
    // ---------------------------------------------------------------------

    private QuestionInput question(Map<String, Object> body) {
        List<OptionInput> options = new ArrayList<>();
        Object rawOptions = body.get("options");
        if (rawOptions instanceof List<?> list) {
            for (Object raw : list) {
                if (raw instanceof Map<?, ?> option) {
                    options.add(new OptionInput(
                            text(option.get("optionLetter")),
                            text(option.get("optionText")),
                            Boolean.TRUE.equals(option.get("isCorrect"))));
                }
            }
        }
        List<String> references = new ArrayList<>();
        Object rawReferences = body.get("referenceAnswers");
        if (rawReferences instanceof List<?> list) {
            for (Object reference : list) {
                String value = text(reference);
                if (value != null && !value.isBlank()) references.add(value);
            }
        }
        String type = text(body.get("type"));
        if (type != null) type = type.toUpperCase(Locale.ROOT);
        return new QuestionInput(
                asLong(body.get("examId")),
                (int) asLong(body.get("questionNumber")),
                type,
                text(body.get("text")),
                asDouble(body.get("maxPoints")),
                options,
                references);
    }

    private List<StudentAnswer> answers(List<Map<String, Object>> body) {
        List<StudentAnswer> answers = new ArrayList<>();
        if (body == null) return answers;
        for (Map<String, Object> item : body) {
            Long optionId = item.get("selectedOptionId") == null ? null : asLong(item.get("selectedOptionId"));
            if (optionId != null && optionId == 0L) optionId = null;
            answers.add(new StudentAnswer(
                    asLong(item.get("questionId")),
                    optionId,
                    text(item.get("textResponse"))));
        }
        return answers;
    }

    private long asLong(Object value) {
        if (value instanceof Number number) return number.longValue();
        if (value != null && !value.toString().isBlank()) return Long.parseLong(value.toString().trim());
        return 0L;
    }

    private Integer asInt(Object value) {
        if (value instanceof Number number) return number.intValue();
        if (value != null && !value.toString().isBlank()) return Integer.valueOf(value.toString().trim());
        return null;
    }

    private double asDouble(Object value) {
        if (value instanceof Number number) return number.doubleValue();
        if (value != null && !value.toString().isBlank()) return Double.parseDouble(value.toString().trim());
        return 0.0;
    }

    private String text(Object value) {
        return value == null ? null : value.toString();
    }
}

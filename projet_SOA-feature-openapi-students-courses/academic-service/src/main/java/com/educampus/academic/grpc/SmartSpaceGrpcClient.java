package com.educampus.academic.grpc;

import com.educampus.academic.exception.SmartSpaceRejectedException;
import com.educampus.academic.exception.SmartSpaceUnavailableException;
import com.educampus.smartspace.grpc.exam.CreateExamSessionRequest;
import com.educampus.smartspace.grpc.exam.CreateExamSessionResponse;
import com.educampus.smartspace.grpc.exam.CreateQuestionRequest;
import com.educampus.smartspace.grpc.exam.CreateQuestionResponse;
import com.educampus.smartspace.grpc.exam.DeleteQuestionRequest;
import com.educampus.smartspace.grpc.exam.ExamProgressEvent;
import com.educampus.smartspace.grpc.exam.ExamAuthoringServiceGrpc;
import com.educampus.smartspace.grpc.exam.ExamServiceGrpc;
import com.educampus.smartspace.grpc.exam.ExamSubmissionRequest;
import com.educampus.smartspace.grpc.exam.ExamSubmissionResponse;
import com.educampus.smartspace.grpc.exam.GetExamSessionRequest;
import com.educampus.smartspace.grpc.exam.ListExamSessionsRequest;
import com.educampus.smartspace.grpc.exam.ListExamSessionsResponse;
import com.educampus.smartspace.grpc.exam.ListQuestionsRequest;
import com.educampus.smartspace.grpc.exam.ListQuestionsResponse;
import com.educampus.smartspace.grpc.exam.OpenExamSessionRequest;
import com.educampus.smartspace.grpc.exam.QuestionType;
import com.educampus.smartspace.grpc.exam.ResponseOptionInput;
import com.educampus.smartspace.grpc.exam.StudentAnswerInput;
import com.educampus.smartspace.grpc.exam.UpdateQuestionRequest;
import com.educampus.smartspace.grpc.room.CreateReservationRequest;
import com.educampus.smartspace.grpc.room.ListReservationsRequest;
import com.educampus.smartspace.grpc.room.ListRoomsRequest;
import com.educampus.smartspace.grpc.room.Reservation;
import com.educampus.smartspace.grpc.room.ReservationServiceGrpc;
import com.educampus.smartspace.grpc.room.Room;
import com.educampus.smartspace.grpc.room.RoomServiceGrpc;
import io.grpc.Channel;
import io.grpc.ClientInterceptors;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.StatusRuntimeException;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Client gRPC unique Academic -> Smart Space.
 *
 * <p>C'est le seul passage inter-services vers Smart Space : toutes les routes
 * REST du navigateur (/api/rooms, /api/reservations, /api/v1/exams/**) sont
 * servies par Academic, qui les convertit en RPC protobuf binaire. La Gateway
 * ne parle ni gRPC ni SOAP : elle ne fait que du HTTP/JSON avec Academic.</p>
 */
@Component
public class SmartSpaceGrpcClient {

    private static final Logger log = LoggerFactory.getLogger(SmartSpaceGrpcClient.class);

    private final ManagedChannel channel;
    private final ExamServiceGrpc.ExamServiceBlockingStub examStub;
    private final ExamAuthoringServiceGrpc.ExamAuthoringServiceBlockingStub authoringStub;
    private final RoomServiceGrpc.RoomServiceBlockingStub roomStub;
    private final ReservationServiceGrpc.ReservationServiceBlockingStub reservationStub;
    private final Duration deadline;

    public SmartSpaceGrpcClient(
            @Value("${smartspace.grpc.host:localhost}") String host,
            @Value("${smartspace.grpc.port:9090}") int port,
            @Value("${smartspace.grpc.deadline-ms:5000}") long deadlineMs,
            GrpcTraceContextClientInterceptor traceContextInterceptor) {
        this.channel = ManagedChannelBuilder.forAddress(host, port).usePlaintext().build();
        // Les stubs sont créés à la main : on leur attache explicitement
        // l'intercepteur de propagation W3C pour que Jaeger relie le span gRPC
        // serveur au span HTTP Academic (et donc à la trace de la Gateway).
        Channel traced = ClientInterceptors.intercept(channel, traceContextInterceptor);
        this.examStub = ExamServiceGrpc.newBlockingStub(traced);
        this.authoringStub = ExamAuthoringServiceGrpc.newBlockingStub(traced);
        this.roomStub = RoomServiceGrpc.newBlockingStub(traced);
        this.reservationStub = ReservationServiceGrpc.newBlockingStub(traced);
        this.deadline = Duration.ofMillis(deadlineMs);
        log.info("Client gRPC Smart Space initialisé : {}:{} (deadline {} ms)", host, port, deadlineMs);
    }

    // =====================================================================
    // Examens : préparation + passage/correction
    // =====================================================================

    public ExamSubmissionResponse submitExam(long sessionId, long examId, long studentId,
                                             List<StudentAnswer> answers) {
        return execute(() -> examStub.withDeadlineAfter(deadline.toMillis(), TimeUnit.MILLISECONDS)
                .submitExam(buildSubmission(sessionId, examId, studentId, answers)));
    }

    /** Flux gRPC server-streaming consommé par la façade SSE d'Academic. */
    public Iterator<ExamProgressEvent> streamExamProgress(long sessionId, long examId, long studentId,
                                                          List<StudentAnswer> answers) {
        return execute(() -> examStub.withDeadlineAfter(deadline.toMillis(), TimeUnit.MILLISECONDS)
                .streamExamProgress(buildSubmission(sessionId, examId, studentId, answers)));
    }

    public CreateQuestionResponse createQuestion(QuestionInput input) {
        return execute(() -> authoringStub.withDeadlineAfter(deadline.toMillis(), TimeUnit.MILLISECONDS)
                .createQuestion(buildQuestion(input)));
    }

    public CreateQuestionResponse updateQuestion(long questionId, QuestionInput input) {
        CreateQuestionRequest question = buildQuestion(input);
        return execute(() -> authoringStub.withDeadlineAfter(deadline.toMillis(), TimeUnit.MILLISECONDS)
                .updateQuestion(UpdateQuestionRequest.newBuilder()
                        .setQuestionId(questionId)
                        .setQuestion(question)
                        .build()));
    }

    public void deleteQuestion(long questionId) {
        execute(() -> authoringStub.withDeadlineAfter(deadline.toMillis(), TimeUnit.MILLISECONDS)
                .deleteQuestion(DeleteQuestionRequest.newBuilder().setQuestionId(questionId).build()));
    }

    public ListQuestionsResponse listQuestions(long examId) {
        return execute(() -> authoringStub.withDeadlineAfter(deadline.toMillis(), TimeUnit.MILLISECONDS)
                .listQuestions(ListQuestionsRequest.newBuilder().setExamId(examId).build()));
    }

    public CreateExamSessionResponse createSession(SessionInput input) {
        CreateExamSessionRequest.Builder request = CreateExamSessionRequest.newBuilder()
                .setExamId(input.examId())
                .setStudentId(input.studentId())
                .setMaxScore(input.maxScore());
        if (input.roomId() != null) {
            request.setRoomId(input.roomId());
        }
        if (input.durationMin() != null && input.durationMin() > 0) {
            request.setDurationMin(input.durationMin());
        }
        return execute(() -> authoringStub.withDeadlineAfter(deadline.toMillis(), TimeUnit.MILLISECONDS)
                .createExamSession(request.build()));
    }

    /** RPC binaire OpenExamSession : démarre l'échéance serveur et publie l'événement Kafka. */
    public CreateExamSessionResponse openSession(long sessionId, Integer durationMin) {
        OpenExamSessionRequest.Builder request = OpenExamSessionRequest.newBuilder()
                .setSessionId(sessionId);
        if (durationMin != null && durationMin > 0) {
            request.setDurationMin(durationMin);
        }
        return execute(() -> authoringStub.withDeadlineAfter(deadline.toMillis(), TimeUnit.MILLISECONDS)
                .openExamSession(request.build()));
    }

    public CreateExamSessionResponse getSession(long sessionId) {
        return execute(() -> authoringStub.withDeadlineAfter(deadline.toMillis(), TimeUnit.MILLISECONDS)
                .getExamSession(GetExamSessionRequest.newBuilder().setSessionId(sessionId).build()));
    }

    public ListExamSessionsResponse listSessions(Long studentId, Long examId) {
        ListExamSessionsRequest.Builder request = ListExamSessionsRequest.newBuilder();
        if (studentId != null) {
            request.setStudentId(studentId);
        }
        if (examId != null) {
            request.setExamId(examId);
        }
        return execute(() -> authoringStub.withDeadlineAfter(deadline.toMillis(), TimeUnit.MILLISECONDS)
                .listExamSessions(request.build()));
    }

    // =====================================================================
    // Salles et réservations
    // =====================================================================

    public List<Room> listRooms() {
        return execute(() -> roomStub.withDeadlineAfter(deadline.toMillis(), TimeUnit.MILLISECONDS)
                .listRooms(ListRoomsRequest.getDefaultInstance()).getRoomsList());
    }

    public List<Reservation> listReservations() {
        return execute(() -> reservationStub.withDeadlineAfter(deadline.toMillis(), TimeUnit.MILLISECONDS)
                .listReservations(ListReservationsRequest.getDefaultInstance()).getReservationsList());
    }

    public Reservation createReservation(ReservationInput input) {
        CreateReservationRequest request = CreateReservationRequest.newBuilder()
                .setRoomId(input.roomId())
                .setUser(input.user() == null ? "" : input.user())
                .setStartTime(input.startTime() == null ? "" : input.startTime())
                .setEndTime(input.endTime() == null ? "" : input.endTime())
                .setExamenSessionId(input.examenSessionId() == null ? "" : input.examenSessionId())
                .build();
        return execute(() -> reservationStub.withDeadlineAfter(deadline.toMillis(), TimeUnit.MILLISECONDS)
                .createReservation(request).getReservation());
    }

    // =====================================================================
    // Mapping / erreurs
    // =====================================================================

    private ExamSubmissionRequest buildSubmission(long sessionId, long examId, long studentId,
                                                  List<StudentAnswer> answers) {
        ExamSubmissionRequest.Builder request = ExamSubmissionRequest.newBuilder()
                .setExamSessionId(sessionId)
                .setExamId(examId)
                .setStudentId(studentId);
        if (answers != null) {
            for (StudentAnswer answer : answers) {
                StudentAnswerInput.Builder input = StudentAnswerInput.newBuilder()
                        .setQuestionId(answer.questionId())
                        .setTextResponse(answer.textResponse() == null ? "" : answer.textResponse());
                if (answer.selectedOptionId() != null) {
                    input.setSelectedOptionId(answer.selectedOptionId());
                }
                request.addAnswers(input.build());
            }
        }
        return request.build();
    }

    private CreateQuestionRequest buildQuestion(QuestionInput input) {
        CreateQuestionRequest.Builder request = CreateQuestionRequest.newBuilder()
                .setExamId(input.examId())
                .setQuestionNumber(input.questionNumber())
                .setType(mapType(input.type()))
                .setText(input.text() == null ? "" : input.text())
                .setMaxPoints(input.maxPoints());
        if (input.options() != null) {
            for (OptionInput option : input.options()) {
                request.addOptions(ResponseOptionInput.newBuilder()
                        .setOptionLetter(option.optionLetter() == null ? "" : option.optionLetter())
                        .setOptionText(option.optionText() == null ? "" : option.optionText())
                        .setIsCorrect(option.isCorrect())
                        .build());
            }
        }
        if (input.referenceAnswers() != null) {
            request.addAllReferenceAnswers(input.referenceAnswers().stream()
                    .filter(answer -> answer != null && !answer.isBlank())
                    .toList());
        }
        return request.build();
    }

    private QuestionType mapType(String type) {
        if (type == null) {
            return QuestionType.QUESTION_TYPE_UNSPECIFIED;
        }
        return switch (type.trim().toUpperCase(Locale.ROOT)) {
            case "MCQ" -> QuestionType.MCQ;
            case "SHORT_ANSWER" -> QuestionType.SHORT_ANSWER;
            default -> QuestionType.QUESTION_TYPE_UNSPECIFIED;
        };
    }

    private <T> T execute(Supplier<T> call) {
        try {
            return call.get();
        } catch (StatusRuntimeException e) {
            String description = e.getStatus().getDescription() == null
                    ? e.getStatus().getCode().name() : e.getStatus().getDescription();
            switch (e.getStatus().getCode()) {
                case UNAVAILABLE, DEADLINE_EXCEEDED, UNKNOWN, INTERNAL, RESOURCE_EXHAUSTED -> {
                    log.error("Appel gRPC Smart Space indisponible : {}", e.getStatus(), e);
                    throw new SmartSpaceUnavailableException(
                            "Smart Space indisponible (gRPC " + e.getStatus().getCode() + ")", e);
                }
                case FAILED_PRECONDITION, ALREADY_EXISTS -> {
                    log.warn("Refus métier Smart Space : {}", description);
                    throw new SmartSpaceRejectedException(description, HttpStatus.CONFLICT);
                }
                case NOT_FOUND -> throw new SmartSpaceRejectedException(description, HttpStatus.NOT_FOUND);
                case INVALID_ARGUMENT -> throw new SmartSpaceRejectedException(description, HttpStatus.BAD_REQUEST);
                default -> throw new SmartSpaceRejectedException(description, HttpStatus.UNPROCESSABLE_ENTITY);
            }
        }
    }

    public record StudentAnswer(long questionId, Long selectedOptionId, String textResponse) {
    }

    public record OptionInput(String optionLetter, String optionText, boolean isCorrect) {
    }

    public record QuestionInput(long examId, int questionNumber, String type, String text,
                                double maxPoints, List<OptionInput> options, List<String> referenceAnswers) {
    }

    public record SessionInput(long examId, long studentId, Long roomId, double maxScore,
                               Integer durationMin) {

        public SessionInput(long examId, long studentId, Long roomId, double maxScore) {
            this(examId, studentId, roomId, maxScore, null);
        }
    }

    public record ReservationInput(long roomId, String user, String startTime, String endTime,
                                   String examenSessionId) {
    }

    @PreDestroy
    public void close() {
        channel.shutdown();
    }
}

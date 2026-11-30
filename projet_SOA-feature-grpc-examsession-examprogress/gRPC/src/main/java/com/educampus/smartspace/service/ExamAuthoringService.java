package com.educampus.smartspace.service;

import com.educampus.smartspace.exception.ExamSessionNotFoundException;
import com.educampus.smartspace.exception.QuestionNotFoundException;
import com.educampus.smartspace.model.ExamSession;
import com.educampus.smartspace.model.ExamStatus;
import com.educampus.smartspace.model.Question;
import com.educampus.smartspace.model.QuestionType;
import com.educampus.smartspace.model.ResponseOption;
import com.educampus.smartspace.kafka.ExamEventPublisher;
import com.educampus.smartspace.kafka.ExamSessionOpenedEvent;
import com.educampus.smartspace.repository.ExamSessionRepository;
import com.educampus.smartspace.repository.QuestionRepository;
import com.educampus.smartspace.repository.ResponseOptionRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Authoring logic for exam questions, response options and exam sessions.
 * Shared by the REST facade ({@code ExamAuthoringController}) and the gRPC
 * adapter ({@code ExamAuthoringGrpcService}) so both protocols persist through
 * exactly the same JPA repositories and validation rules.
 */
@Service
@Transactional
@RequiredArgsConstructor
@Slf4j
public class ExamAuthoringService {

    private final QuestionRepository questionRepository;
    private final ResponseOptionRepository responseOptionRepository;
    private final ExamSessionRepository examSessionRepository;
    private final ExamEventPublisher examEventPublisher;

    // =====================================================================
    // Questions
    // =====================================================================

    public QuestionResponse createQuestion(QuestionRequest request) {
        validateQuestionRequest(request, null);

        Question question = new Question();
        applyQuestion(question, request);
        Question saved = questionRepository.saveAndFlush(question);
        log.info("Authoring: created question id={} exam={} number={}", saved.getId(),
                saved.getExamId(), saved.getQuestionNumber());
        return toResponse(saved);
    }

    public QuestionResponse updateQuestion(Long questionId, QuestionRequest request) {
        if (questionId == null || questionId <= 0) {
            throw new IllegalArgumentException("questionId must be a positive number");
        }
        Question question = questionRepository.findById(questionId)
                .orElseThrow(() -> new QuestionNotFoundException("Question not found: id=" + questionId));
        validateQuestionRequest(request, questionId);

        applyQuestion(question, request);
        Question saved = questionRepository.saveAndFlush(question);
        log.info("Authoring: updated question id={} exam={} number={}", saved.getId(),
                saved.getExamId(), saved.getQuestionNumber());
        return toResponse(saved);
    }

    public void deleteQuestion(Long questionId) {
        if (questionId == null || questionId <= 0) {
            throw new IllegalArgumentException("questionId must be a positive number");
        }
        Question question = questionRepository.findById(questionId)
                .orElseThrow(() -> new QuestionNotFoundException("Question not found: id=" + questionId));
        questionRepository.delete(question);
        questionRepository.flush();
        log.info("Authoring: deleted question id={}", questionId);
    }

    @Transactional(readOnly = true)
    public List<QuestionResponse> listQuestions(Long examId) {
        if (examId == null || examId <= 0) {
            throw new IllegalArgumentException("examId must be a positive number");
        }
        return questionRepository.findByExamIdOrderByQuestionNumberAsc(examId).stream()
                .map(ExamAuthoringService::toResponse)
                .toList();
    }

    // =====================================================================
    // Response options (standalone RPC)
    // =====================================================================

    public OptionResponse createResponseOption(Long questionId, OptionRequest request) {
        if (questionId == null || questionId <= 0) {
            throw new IllegalArgumentException("questionId must be a positive number");
        }
        Question question = questionRepository.findById(questionId)
                .orElseThrow(() -> new QuestionNotFoundException("Question not found: id=" + questionId));
        validateOption(request);

        if (responseOptionRepository.findByQuestionIdAndOptionLetter(questionId, request.optionLetter().trim()).isPresent()) {
            throw new IllegalArgumentException("Option letter already exists for questionId=" + questionId
                    + ": " + request.optionLetter());
        }

        ResponseOption option = ResponseOption.builder()
                .question(question)
                .optionLetter(request.optionLetter().trim())
                .optionText(request.optionText().trim())
                .isCorrect(Boolean.TRUE.equals(request.isCorrect()))
                .build();
        ResponseOption saved = responseOptionRepository.saveAndFlush(option);
        log.info("Authoring: created response option id={} question={}", saved.getId(), questionId);
        return toResponse(saved, questionId);
    }

    // =====================================================================
    // Exam sessions
    // =====================================================================

    public SessionResponse createSession(SessionRequest request) {
        validateSessionRequest(request);

        ExamSession session = ExamSession.builder()
                .examId(request.examId())
                .studentId(request.studentId())
                .roomId(request.roomId())
                .maxScore(request.maxScore())
                .durationMin(request.durationMin() == null || request.durationMin() <= 0
                        ? 60 : request.durationMin())
                .status(ExamStatus.NOT_STARTED)
                .startedAt(Instant.now())
                .build();
        ExamSession saved = examSessionRepository.saveAndFlush(session);
        log.info("Authoring: created exam session id={} exam={} student={}",
                saved.getId(), saved.getExamId(), saved.getStudentId());
        return toResponse(saved);
    }

    @Transactional(readOnly = true)
    public SessionResponse getSession(Long sessionId) {
        if (sessionId == null || sessionId <= 0) {
            throw new IllegalArgumentException("sessionId must be a positive number");
        }
        ExamSession session = examSessionRepository.findById(sessionId)
                .orElseThrow(() -> new ExamSessionNotFoundException("Exam session not found: id=" + sessionId));
        return toResponse(session);
    }

    /**
     * Opens a prepared session for its student: starts the authoritative server
     * clock (startedAt + durationMin = endsAt) and publishes a Kafka event that
     * the notification service turns into a real notification for the student.
     * A session without at least one published question cannot be opened.
     */
    public SessionResponse openSession(Long sessionId, Integer durationOverrideMin, String openedBy) {
        if (sessionId == null || sessionId <= 0) {
            throw new IllegalArgumentException("sessionId must be a positive number");
        }
        ExamSession session = examSessionRepository.findById(sessionId)
                .orElseThrow(() -> new ExamSessionNotFoundException("Exam session not found: id=" + sessionId));
        if (session.getStatus() != ExamStatus.NOT_STARTED) {
            throw new IllegalStateException("Only a NOT_STARTED session can be opened (current status="
                    + session.getStatus() + ")");
        }
        if (questionRepository.findByExamIdOrderByQuestionNumberAsc(session.getExamId()).isEmpty()) {
            throw new IllegalStateException("Cannot open session " + sessionId
                    + ": no questions published for exam " + session.getExamId());
        }

        int duration = durationOverrideMin != null && durationOverrideMin > 0
                ? durationOverrideMin
                : (session.getDurationMin() != null && session.getDurationMin() > 0
                        ? session.getDurationMin() : 60);
        Instant now = Instant.now();
        session.setDurationMin(duration);
        session.setStartedAt(now);
        session.setEndsAt(now.plus(Duration.ofMinutes(duration)));
        session.setStatus(ExamStatus.IN_PROGRESS);
        ExamSession saved = examSessionRepository.saveAndFlush(session);

        examEventPublisher.publishSessionOpened(ExamSessionOpenedEvent.of(
                saved.getId(), saved.getStudentId(), saved.getExamId(),
                "Examen #" + saved.getExamId(), duration, now, saved.getEndsAt(),
                openedBy == null ? "teacher" : openedBy));

        log.info("Authoring: OPENED session id={} exam={} student={} duration={}min endsAt={}",
                saved.getId(), saved.getExamId(), saved.getStudentId(), duration, saved.getEndsAt());
        return toResponse(saved);
    }

    @Transactional(readOnly = true)
    public List<SessionResponse> listSessions(Long studentId, Long examId) {
        List<ExamSession> sessions;
        if (studentId != null && examId != null) {
            sessions = examSessionRepository.findByStudentIdAndExamId(studentId, examId);
        } else if (studentId != null) {
            sessions = examSessionRepository.findByStudentId(studentId);
        } else if (examId != null) {
            sessions = examSessionRepository.findByExamId(examId);
        } else {
            sessions = examSessionRepository.findAll();
        }
        return sessions.stream().map(ExamAuthoringService::toResponse).toList();
    }

    // =====================================================================
    // Validation and mapping
    // =====================================================================

    private void validateQuestionRequest(QuestionRequest request, Long currentQuestionId) {
        if (request == null) {
            throw new IllegalArgumentException("Question request is required");
        }
        if (request.examId() == null || request.examId() <= 0) {
            throw new IllegalArgumentException("examId must be a positive number");
        }
        if (request.questionNumber() == null || request.questionNumber() <= 0) {
            throw new IllegalArgumentException("questionNumber must be a positive number");
        }
        QuestionType type = parseType(request.type());
        if (request.text() == null || request.text().isBlank()) {
            throw new IllegalArgumentException("Question text must not be blank");
        }
        if (request.maxPoints() == null || request.maxPoints() <= 0) {
            throw new IllegalArgumentException("maxPoints must be greater than 0");
        }

        questionRepository.findByExamIdAndQuestionNumber(request.examId(), request.questionNumber())
                .filter(existing -> currentQuestionId == null || !currentQuestionId.equals(existing.getId()))
                .ifPresent(existing -> {
                    throw new IllegalArgumentException("questionNumber " + request.questionNumber()
                            + " already exists for examId=" + request.examId());
                });

        if (type == QuestionType.MCQ) {
            List<OptionRequest> options = request.options() == null ? List.of() : request.options();
            if (options.isEmpty()) {
                throw new IllegalArgumentException("At least one response option is required for an MCQ question");
            }
            boolean hasCorrect = false;
            Set<String> letters = new HashSet<>();
            for (OptionRequest option : options) {
                validateOption(option);
                String letter = option.optionLetter().trim();
                if (!letters.add(letter)) {
                    throw new IllegalArgumentException("Duplicate option letter: " + letter);
                }
                if (Boolean.TRUE.equals(option.isCorrect())) {
                    hasCorrect = true;
                }
            }
            if (!hasCorrect) {
                throw new IllegalArgumentException("At least one correct response option is required for an MCQ question");
            }
        }
    }

    private void validateOption(OptionRequest option) {
        if (option == null) {
            throw new IllegalArgumentException("Response option is required");
        }
        if (option.optionLetter() == null || option.optionLetter().isBlank()) {
            throw new IllegalArgumentException("optionLetter must not be blank");
        }
        if (option.optionText() == null || option.optionText().isBlank()) {
            throw new IllegalArgumentException("optionText must not be blank");
        }
        if (option.isCorrect() == null) {
            throw new IllegalArgumentException("isCorrect is required for a response option");
        }
    }

    private void validateSessionRequest(SessionRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Session request is required");
        }
        if (request.examId() == null || request.examId() <= 0) {
            throw new IllegalArgumentException("examId must be a positive number");
        }
        if (request.studentId() == null || request.studentId() <= 0) {
            throw new IllegalArgumentException("studentId must be a positive number");
        }
        if (request.roomId() != null && request.roomId() <= 0) {
            throw new IllegalArgumentException("roomId must be a positive number when provided");
        }
        if (request.maxScore() == null || request.maxScore() <= 0) {
            throw new IllegalArgumentException("maxScore must be greater than 0");
        }
    }

    private QuestionType parseType(String type) {
        if (type == null || type.isBlank()) {
            throw new IllegalArgumentException("Question type is required (MCQ or SHORT_ANSWER)");
        }
        try {
            return QuestionType.valueOf(type.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid question type: " + type + " (expected MCQ or SHORT_ANSWER)");
        }
    }

    private void applyQuestion(Question question, QuestionRequest request) {
        QuestionType type = parseType(request.type());
        question.setExamId(request.examId());
        question.setQuestionNumber(request.questionNumber());
        question.setType(type);
        question.setText(request.text().trim());
        question.setMaxPoints(request.maxPoints());

        List<String> references = request.referenceAnswers() == null
                ? new ArrayList<>()
                : request.referenceAnswers().stream()
                        .filter(ref -> ref != null && !ref.isBlank())
                        .map(String::trim)
                        .toList();
        question.setReferenceAnswers(new ArrayList<>(references));

        List<OptionRequest> optionRequests = type == QuestionType.MCQ && request.options() != null
                ? request.options() : List.of();
        if (question.getOptions() == null) {
            question.setOptions(new ArrayList<>());
        }
        question.getOptions().clear();
        for (OptionRequest optionRequest : optionRequests) {
            ResponseOption option = ResponseOption.builder()
                    .question(question)
                    .optionLetter(optionRequest.optionLetter().trim())
                    .optionText(optionRequest.optionText().trim())
                    .isCorrect(Boolean.TRUE.equals(optionRequest.isCorrect()))
                    .build();
            question.getOptions().add(option);
        }
    }

    public static QuestionResponse toResponse(Question question) {
        List<OptionResponse> options = question.getOptions() == null ? List.of()
                : question.getOptions().stream()
                        .map(option -> toResponse(option, question.getId()))
                        .toList();
        List<String> references = question.getReferenceAnswers() == null ? List.of()
                : List.copyOf(question.getReferenceAnswers());
        return new QuestionResponse(
                question.getId(), question.getExamId(), question.getQuestionNumber(),
                question.getType() == null ? null : question.getType().name(),
                question.getText(), question.getMaxPoints(), options, references);
    }

    public static OptionResponse toResponse(ResponseOption option, Long questionId) {
        return new OptionResponse(option.getId(), questionId, option.getOptionLetter(),
                option.getOptionText(), option.getIsCorrect());
    }

    public static SessionResponse toResponse(ExamSession session) {
        return new SessionResponse(
                session.getId(), session.getExamId(), session.getStudentId(), session.getRoomId(),
                session.getStatus() == null ? null : session.getStatus().name(),
                session.getMaxScore(),
                session.getStartedAt() == null ? null : session.getStartedAt().toString(),
                session.getSubmittedAt() == null ? null : session.getSubmittedAt().toString(),
                session.getDurationMin(),
                session.getEndsAt() == null ? null : session.getEndsAt().toString());
    }

    // =====================================================================
    // DTOs shared by REST and gRPC adapters
    // =====================================================================

    public record QuestionRequest(
            @NotNull(message = "examId is required") @Positive(message = "examId must be positive") Long examId,
            @NotNull(message = "questionNumber is required") @Positive(message = "questionNumber must be positive") Integer questionNumber,
            @NotBlank(message = "type is required") @Pattern(regexp = "MCQ|SHORT_ANSWER", message = "type must be MCQ or SHORT_ANSWER") String type,
            @NotBlank(message = "text must not be blank") String text,
            @NotNull(message = "maxPoints is required") @Positive(message = "maxPoints must be positive") Double maxPoints,
            List<@Valid OptionRequest> options,
            List<String> referenceAnswers) {
    }

    public record OptionRequest(
            @NotBlank(message = "optionLetter must not be blank") String optionLetter,
            @NotBlank(message = "optionText must not be blank") String optionText,
            @NotNull(message = "isCorrect is required") Boolean isCorrect) {
    }

    public record SessionRequest(
            @NotNull(message = "examId is required") @Positive(message = "examId must be positive") Long examId,
            @NotNull(message = "studentId is required") @Positive(message = "studentId must be positive") Long studentId,
            @Positive(message = "roomId must be positive when provided") Long roomId,
            @NotNull(message = "maxScore is required") @Positive(message = "maxScore must be positive") Double maxScore,
            Integer durationMin) {

        /** Compatibility constructor for callers that do not provide a duration. */
        public SessionRequest(Long examId, Long studentId, Long roomId, Double maxScore) {
            this(examId, studentId, roomId, maxScore, 60);
        }
    }

    public record QuestionResponse(
            Long id,
            Long examId,
            Integer questionNumber,
            String type,
            String text,
            Double maxPoints,
            List<OptionResponse> options,
            List<String> referenceAnswers) {
    }

    public record OptionResponse(
            Long id,
            Long questionId,
            String optionLetter,
            String optionText,
            Boolean isCorrect) {
    }

    public record SessionResponse(
            Long id,
            Long examId,
            Long studentId,
            Long roomId,
            String status,
            Double maxScore,
            String startedAt,
            String submittedAt,
            Integer durationMin,
            String endsAt) {
    }
}

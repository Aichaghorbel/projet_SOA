package com.educampus.smartspace.grpc;

import com.educampus.smartspace.exception.ExamSessionNotFoundException;
import com.educampus.smartspace.exception.QuestionNotFoundException;
import com.educampus.smartspace.grpc.exam.CreateExamSessionRequest;
import com.educampus.smartspace.grpc.exam.CreateExamSessionResponse;
import com.educampus.smartspace.grpc.exam.CreateQuestionRequest;
import com.educampus.smartspace.grpc.exam.CreateQuestionResponse;
import com.educampus.smartspace.grpc.exam.CreateResponseOptionRequest;
import com.educampus.smartspace.grpc.exam.CreateResponseOptionResponse;
import com.educampus.smartspace.grpc.exam.DeleteQuestionRequest;
import com.educampus.smartspace.grpc.exam.DeleteQuestionResponse;
import com.educampus.smartspace.grpc.exam.ExamAuthoringServiceGrpc;
import com.educampus.smartspace.grpc.exam.GetExamSessionRequest;
import com.educampus.smartspace.grpc.exam.ListExamSessionsRequest;
import com.educampus.smartspace.grpc.exam.ListExamSessionsResponse;
import com.educampus.smartspace.grpc.exam.ListQuestionsRequest;
import com.educampus.smartspace.grpc.exam.ListQuestionsResponse;
import com.educampus.smartspace.grpc.exam.OpenExamSessionRequest;
import com.educampus.smartspace.grpc.exam.ResponseOptionInput;
import com.educampus.smartspace.grpc.exam.UpdateQuestionRequest;
import com.educampus.smartspace.service.ExamAuthoringService;
import com.educampus.smartspace.service.ExamAuthoringService.OptionRequest;
import com.educampus.smartspace.service.ExamAuthoringService.OptionResponse;
import com.educampus.smartspace.service.ExamAuthoringService.QuestionRequest;
import com.educampus.smartspace.service.ExamAuthoringService.QuestionResponse;
import com.educampus.smartspace.service.ExamAuthoringService.SessionRequest;
import com.educampus.smartspace.service.ExamAuthoringService.SessionResponse;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.devh.boot.grpc.server.service.GrpcService;

import java.util.List;

/**
 * gRPC adapter for exam authoring. Maps proto messages to the same
 * {@link ExamAuthoringService} methods used by the REST facade.
 */
@GrpcService
@RequiredArgsConstructor
@Slf4j
public class ExamAuthoringGrpcService extends ExamAuthoringServiceGrpc.ExamAuthoringServiceImplBase {

    private final ExamAuthoringService authoringService;

    @Override
    public void createQuestion(CreateQuestionRequest request,
                               StreamObserver<CreateQuestionResponse> responseObserver) {
        log.info("gRPC CreateQuestion: exam={}, number={}, type={}", request.getExamId(),
                request.getQuestionNumber(), request.getType());
        try {
            QuestionResponse created = authoringService.createQuestion(new ExamAuthoringService.QuestionRequest(
                    request.getExamId(),
                    request.getQuestionNumber(),
                    mapType(request.getType()),
                    request.getText(),
                    request.getMaxPoints(),
                    mapOptions(request.getOptionsList()),
                    request.getReferenceAnswersList()
            ));
            responseObserver.onNext(buildQuestionResponse(created));
            responseObserver.onCompleted();
        } catch (IllegalArgumentException e) {
            respondError(responseObserver, Status.INVALID_ARGUMENT, e);
        } catch (QuestionNotFoundException e) {
            respondError(responseObserver, Status.NOT_FOUND, e);
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            respondError(responseObserver, Status.ALREADY_EXISTS, e);
        } catch (Exception e) {
            log.error("Internal error in createQuestion", e);
            respondError(responseObserver, Status.INTERNAL, e);
        }
    }

    @Override
    public void createResponseOption(CreateResponseOptionRequest request,
                                     StreamObserver<CreateResponseOptionResponse> responseObserver) {
        log.info("gRPC CreateResponseOption: question={}, letter={}",
                request.getQuestionId(), request.getOptionLetter());
        try {
            OptionResponse created = authoringService.createResponseOption(request.getQuestionId(),
                    new OptionRequest(request.getOptionLetter(), request.getOptionText(), request.getIsCorrect()));
            responseObserver.onNext(CreateResponseOptionResponse.newBuilder()
                    .setId(created.id())
                    .setQuestionId(created.questionId())
                    .setOptionLetter(created.optionLetter())
                    .setOptionText(created.optionText())
                    .setIsCorrect(Boolean.TRUE.equals(created.isCorrect()))
                    .build());
            responseObserver.onCompleted();
        } catch (IllegalArgumentException e) {
            respondError(responseObserver, Status.INVALID_ARGUMENT, e);
        } catch (QuestionNotFoundException e) {
            respondError(responseObserver, Status.NOT_FOUND, e);
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            respondError(responseObserver, Status.ALREADY_EXISTS, e);
        } catch (Exception e) {
            log.error("Internal error in createResponseOption", e);
            respondError(responseObserver, Status.INTERNAL, e);
        }
    }

    @Override
    public void createExamSession(CreateExamSessionRequest request,
                                  StreamObserver<CreateExamSessionResponse> responseObserver) {
        log.info("gRPC CreateExamSession: exam={}, student={}, room={}",
                request.getExamId(), request.getStudentId(), request.getRoomId());
        try {
            SessionResponse created = authoringService.createSession(new SessionRequest(
                    request.getExamId(),
                    request.getStudentId(),
                    request.getRoomId() > 0 ? request.getRoomId() : null,
                    request.getMaxScore(),
                    request.getDurationMin()
            ));
            responseObserver.onNext(buildSessionResponse(created));
            responseObserver.onCompleted();
        } catch (IllegalArgumentException e) {
            respondError(responseObserver, Status.INVALID_ARGUMENT, e);
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            respondError(responseObserver, Status.ALREADY_EXISTS, e);
        } catch (Exception e) {
            log.error("Internal error in createExamSession", e);
            respondError(responseObserver, Status.INTERNAL, e);
        }
    }

    @Override
    public void openExamSession(OpenExamSessionRequest request,
                                StreamObserver<CreateExamSessionResponse> responseObserver) {
        log.info("gRPC OpenExamSession: session={}, durationOverride={}",
                request.getSessionId(), request.getDurationMin());
        try {
            SessionResponse opened = authoringService.openSession(
                    request.getSessionId(), request.getDurationMin(), "teacher");
            responseObserver.onNext(buildSessionResponse(opened));
            responseObserver.onCompleted();
        } catch (IllegalStateException e) {
            respondError(responseObserver, Status.FAILED_PRECONDITION, e);
        } catch (IllegalArgumentException e) {
            respondError(responseObserver, Status.INVALID_ARGUMENT, e);
        } catch (ExamSessionNotFoundException e) {
            respondError(responseObserver, Status.NOT_FOUND, e);
        } catch (Exception e) {
            log.error("Internal error in openExamSession", e);
            respondError(responseObserver, Status.INTERNAL, e);
        }
    }

    @Override
    public void getExamSession(GetExamSessionRequest request,
                               StreamObserver<CreateExamSessionResponse> responseObserver) {
        try {
            responseObserver.onNext(buildSessionResponse(authoringService.getSession(request.getSessionId())));
            responseObserver.onCompleted();
        } catch (ExamSessionNotFoundException e) {
            respondError(responseObserver, Status.NOT_FOUND, e);
        } catch (IllegalArgumentException e) {
            respondError(responseObserver, Status.INVALID_ARGUMENT, e);
        } catch (Exception e) {
            log.error("Internal error in getExamSession", e);
            respondError(responseObserver, Status.INTERNAL, e);
        }
    }

    @Override
    public void listExamSessions(ListExamSessionsRequest request,
                                 StreamObserver<ListExamSessionsResponse> responseObserver) {
        try {
            Long studentId = request.getStudentId() > 0 ? request.getStudentId() : null;
            Long examId = request.getExamId() > 0 ? request.getExamId() : null;
            ListExamSessionsResponse.Builder response = ListExamSessionsResponse.newBuilder();
            for (SessionResponse session : authoringService.listSessions(studentId, examId)) {
                response.addSessions(buildSessionResponse(session));
            }
            responseObserver.onNext(response.build());
            responseObserver.onCompleted();
        } catch (Exception e) {
            log.error("Internal error in listExamSessions", e);
            respondError(responseObserver, Status.INTERNAL, e);
        }
    }

    @Override
    public void listQuestions(ListQuestionsRequest request,
                              StreamObserver<ListQuestionsResponse> responseObserver) {
        try {
            ListQuestionsResponse.Builder response = ListQuestionsResponse.newBuilder();
            for (QuestionResponse question : authoringService.listQuestions(request.getExamId())) {
                response.addQuestions(buildQuestionResponse(question));
            }
            responseObserver.onNext(response.build());
            responseObserver.onCompleted();
        } catch (IllegalArgumentException e) {
            respondError(responseObserver, Status.INVALID_ARGUMENT, e);
        } catch (Exception e) {
            log.error("Internal error in listQuestions", e);
            respondError(responseObserver, Status.INTERNAL, e);
        }
    }

    @Override
    public void updateQuestion(UpdateQuestionRequest request,
                               StreamObserver<CreateQuestionResponse> responseObserver) {
        try {
            QuestionResponse updated = authoringService.updateQuestion(
                    request.getQuestionId(), mapQuestionRequest(request.getQuestion()));
            responseObserver.onNext(buildQuestionResponse(updated));
            responseObserver.onCompleted();
        } catch (QuestionNotFoundException e) {
            respondError(responseObserver, Status.NOT_FOUND, e);
        } catch (IllegalArgumentException e) {
            respondError(responseObserver, Status.INVALID_ARGUMENT, e);
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            respondError(responseObserver, Status.ALREADY_EXISTS, e);
        } catch (Exception e) {
            log.error("Internal error in updateQuestion", e);
            respondError(responseObserver, Status.INTERNAL, e);
        }
    }

    @Override
    public void deleteQuestion(DeleteQuestionRequest request,
                               StreamObserver<DeleteQuestionResponse> responseObserver) {
        try {
            authoringService.deleteQuestion(request.getQuestionId());
            responseObserver.onNext(DeleteQuestionResponse.newBuilder().setSuccess(true).build());
            responseObserver.onCompleted();
        } catch (QuestionNotFoundException e) {
            respondError(responseObserver, Status.NOT_FOUND, e);
        } catch (IllegalArgumentException e) {
            respondError(responseObserver, Status.INVALID_ARGUMENT, e);
        } catch (Exception e) {
            log.error("Internal error in deleteQuestion", e);
            respondError(responseObserver, Status.INTERNAL, e);
        }
    }

    private QuestionRequest mapQuestionRequest(CreateQuestionRequest request) {
        return new QuestionRequest(
                request.getExamId(),
                request.getQuestionNumber(),
                mapType(request.getType()),
                request.getText(),
                request.getMaxPoints(),
                mapOptions(request.getOptionsList()),
                request.getReferenceAnswersList());
    }

    private List<OptionRequest> mapOptions(List<ResponseOptionInput> inputs) {
        return inputs.stream()
                .map(option -> new OptionRequest(option.getOptionLetter(), option.getOptionText(), option.getIsCorrect()))
                .toList();
    }

    private String mapType(com.educampus.smartspace.grpc.exam.QuestionType type) {
        return switch (type) {
            case MCQ -> "MCQ";
            case SHORT_ANSWER -> "SHORT_ANSWER";
            default -> throw new IllegalArgumentException("Invalid question type: " + type);
        };
    }

    private CreateQuestionResponse buildQuestionResponse(QuestionResponse response) {
        CreateQuestionResponse.Builder builder = CreateQuestionResponse.newBuilder()
                .setId(response.id() == null ? 0L : response.id())
                .setExamId(response.examId() == null ? 0L : response.examId())
                .setQuestionNumber(response.questionNumber() == null ? 0 : response.questionNumber())
                .setType(mapType(response.type()))
                .setText(response.text() == null ? "" : response.text())
                .setMaxPoints(response.maxPoints() == null ? 0.0 : response.maxPoints())
                .addAllReferenceAnswers(response.referenceAnswers() == null ? List.of() : response.referenceAnswers());
        if (response.options() != null) {
            for (OptionResponse option : response.options()) {
                builder.addOptions(com.educampus.smartspace.grpc.exam.ResponseOption.newBuilder()
                        .setId(option.id() == null ? 0L : option.id())
                        .setQuestionId(option.questionId() == null ? 0L : option.questionId())
                        .setOptionLetter(option.optionLetter() == null ? "" : option.optionLetter())
                        .setOptionText(option.optionText() == null ? "" : option.optionText())
                        .setIsCorrect(Boolean.TRUE.equals(option.isCorrect()))
                        .build());
            }
        }
        return builder.build();
    }

    private com.educampus.smartspace.grpc.exam.QuestionType mapType(String type) {
        if ("MCQ".equals(type)) {
            return com.educampus.smartspace.grpc.exam.QuestionType.MCQ;
        }
        if ("SHORT_ANSWER".equals(type)) {
            return com.educampus.smartspace.grpc.exam.QuestionType.SHORT_ANSWER;
        }
        return com.educampus.smartspace.grpc.exam.QuestionType.QUESTION_TYPE_UNSPECIFIED;
    }

    private CreateExamSessionResponse buildSessionResponse(SessionResponse response) {
        CreateExamSessionResponse.Builder builder = CreateExamSessionResponse.newBuilder()
                .setId(response.id() == null ? 0L : response.id())
                .setExamId(response.examId() == null ? 0L : response.examId())
                .setStudentId(response.studentId() == null ? 0L : response.studentId())
                .setMaxScore(response.maxScore() == null ? 0.0 : response.maxScore());
        if (response.roomId() != null) {
            builder.setRoomId(response.roomId());
        }
        if (response.status() != null) {
            builder.setStatus(response.status());
        }
        if (response.startedAt() != null) {
            builder.setStartedAt(response.startedAt());
        }
        if (response.submittedAt() != null) {
            builder.setSubmittedAt(response.submittedAt());
        }
        if (response.durationMin() != null) {
            builder.setDurationMin(response.durationMin());
        }
        if (response.endsAt() != null) {
            builder.setEndsAt(response.endsAt());
        }
        return builder.build();
    }

    private <T> void respondError(StreamObserver<T> observer, Status status, Exception e) {
        log.warn("{}: {}", status.getCode(), e.getMessage());
        observer.onError(status.withDescription(e.getMessage()).asRuntimeException());
    }
}

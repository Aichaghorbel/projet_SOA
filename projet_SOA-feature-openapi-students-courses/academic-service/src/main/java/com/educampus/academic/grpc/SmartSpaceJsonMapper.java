package com.educampus.academic.grpc;

import com.educampus.smartspace.grpc.exam.CreateExamSessionResponse;
import com.educampus.smartspace.grpc.exam.CreateQuestionResponse;
import com.educampus.smartspace.grpc.exam.ExamProgressEvent;
import com.educampus.smartspace.grpc.exam.ExamSubmissionResponse;
import com.educampus.smartspace.grpc.exam.ResponseOption;
import com.educampus.smartspace.grpc.room.Reservation;
import com.educampus.smartspace.grpc.room.Room;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Convertit les messages protobuf reçus de Smart Space en JSON simple pour le
 * navigateur. La Gateway ne voit que du REST/JSON ; le binaire protobuf reste
 * strictement confiné à l'appel Academic -> Smart Space.
 */
@Component
public class SmartSpaceJsonMapper {

    public Map<String, Object> room(Room room) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", room.getId());
        map.put("name", room.getName());
        map.put("capacity", room.getCapacity());
        map.put("location", room.getLocation());
        // Le frontend lit "active" ou "isActive" ; les deux sont fournis.
        map.put("active", room.getIsActive());
        map.put("isActive", room.getIsActive());
        map.put("available", room.getIsActive());
        map.put("reservations", room.getReservationsList().stream().map(this::reservation).toList());
        map.put("equipments", "");
        return map;
    }

    public Map<String, Object> reservation(Reservation reservation) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", reservation.getId());
        map.put("roomId", reservation.getRoomId());
        map.put("user", reservation.getUser());
        map.put("etudiantId", reservation.getUser());
        map.put("startTime", reservation.getStartTime());
        map.put("endTime", reservation.getEndTime());
        map.put("status", reservation.getStatus());
        map.put("examenSessionId", reservation.getExamenSessionId());
        return map;
    }

    public Map<String, Object> session(CreateExamSessionResponse session) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", session.getId());
        map.put("examId", session.getExamId());
        map.put("studentId", session.getStudentId());
        map.put("roomId", session.getRoomId());
        map.put("status", session.getStatus());
        map.put("maxScore", session.getMaxScore());
        map.put("startedAt", session.getStartedAt());
        map.put("submittedAt", session.getSubmittedAt());
        map.put("durationMin", session.getDurationMin());
        map.put("endsAt", session.getEndsAt());
        return map;
    }

    public Map<String, Object> question(CreateQuestionResponse question) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", question.getId());
        map.put("examId", question.getExamId());
        map.put("questionNumber", question.getQuestionNumber());
        map.put("type", question.getType().name());
        map.put("text", question.getText());
        map.put("maxPoints", question.getMaxPoints());
        List<Map<String, Object>> options = question.getOptionsList().stream()
                .map(this::option)
                .toList();
        map.put("options", options);
        map.put("referenceAnswers", question.getReferenceAnswersList());
        return map;
    }

    private Map<String, Object> option(ResponseOption option) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", option.getId());
        map.put("questionId", option.getQuestionId());
        map.put("optionLetter", option.getOptionLetter());
        map.put("optionText", option.getOptionText());
        map.put("isCorrect", option.getIsCorrect());
        return map;
    }

    public Map<String, Object> submission(ExamSubmissionResponse result) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("examSessionId", result.getExamSessionId());
        map.put("totalScore", result.getTotalScore());
        map.put("maxScore", result.getMaxScore());
        map.put("grade", result.getGrade());
        map.put("passed", result.getPassed());
        return map;
    }

    public Map<String, Object> progress(ExamProgressEvent event) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("examSessionId", event.getExamSessionId());
        map.put("questionId", event.getQuestionId());
        map.put("questionNumber", event.getQuestionNumber());
        map.put("status", event.getStatus().name());
        map.put("pointsEarned", event.getPointsEarned());
        map.put("progressPercentage", event.getProgressPercentage());
        map.put("timestamp", event.getTimestamp());
        map.put("isFinal", event.getIsFinal());
        return map;
    }
}

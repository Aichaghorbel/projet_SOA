package com.educampus.analytics.service;

import com.educampus.analytics.model.AnalyticsSummary;
import com.educampus.analytics.model.AnalyticsSummary.ExamStat;
import com.educampus.analytics.model.ExamGradedEvent;
import java.io.IOException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Computes real-time exam statistics from {@code exam.graded} Kafka events
 * and broadcasts updated {@link AnalyticsSummary} snapshots over SSE.
 */
@Service
@Slf4j
public class AnalyticsService {

    static final int MAX_RECENT = 500;

    private final ConcurrentLinkedDeque<ExamGradedEvent> events = new ConcurrentLinkedDeque<>();
    private final Map<String, Integer> gradeDistribution = new ConcurrentHashMap<>(
            Map.of("A", 0, "B", 0, "C", 0, "D", 0, "F", 0));
    private final CopyOnWriteArrayList<SseEmitter> emitters = new CopyOnWriteArrayList<>();

    public synchronized void recordEvent(ExamGradedEvent event) {
        if (event == null) {
            return;
        }
        events.addFirst(event);
        while (events.size() > MAX_RECENT) {
            events.pollLast();
        }

        String gradeKey = event.grade() != null ? event.grade().toUpperCase(Locale.ROOT) : "F";
        gradeDistribution.merge(gradeKey, 1, Integer::sum);

        AnalyticsSummary summary = getSummary();
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event().name("analytics").data(summary));
            } catch (IOException | IllegalStateException e) {
                emitters.remove(emitter);
            }
        }
        log.debug("Analytics updated: total={}, passRate={}%, avg={}%",
                summary.totalSubmissions(), summary.passRatePercent(), summary.averageScorePercent());
    }

    public SseEmitter subscribe() {
        SseEmitter emitter = new SseEmitter(0L);
        emitters.add(emitter);
        emitter.onCompletion(() -> emitters.remove(emitter));
        emitter.onTimeout(() -> emitters.remove(emitter));
        emitter.onError(e -> emitters.remove(emitter));
        try {
            emitter.send(SseEmitter.event().comment("connected"));
        } catch (Exception e) {
            emitters.remove(emitter);
        }
        return emitter;
    }

    @Scheduled(fixedRate = 15000)
    public void heartbeat() {
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event().comment("keep-alive"));
            } catch (Exception e) {
                emitters.remove(emitter);
            }
        }
    }

    public synchronized AnalyticsSummary getSummary() {
        if (events.isEmpty()) {
            return new AnalyticsSummary(
                    0, 0, 0, 0.0, 0.0, 0.0, 0.0,
                    new LinkedHashMap<>(gradeDistribution),
                    List.of(),
                    Instant.now()
            );
        }

        int total = events.size();
        int passed = 0;
        double sumPct = 0.0;
        double maxPct = Double.MIN_VALUE;
        double minPct = Double.MAX_VALUE;
        Map<Long, List<ExamGradedEvent>> byExam = new LinkedHashMap<>();

        for (ExamGradedEvent ev : events) {
            if (Boolean.TRUE.equals(ev.passed())) {
                passed++;
            }
            double pct = scorePercent(ev);
            sumPct += pct;
            maxPct = Math.max(maxPct, pct);
            minPct = Math.min(minPct, pct);
            if (ev.examId() != null) {
                byExam.computeIfAbsent(ev.examId(), k -> new ArrayList<>()).add(ev);
            }
        }

        List<ExamStat> perExam = byExam.entrySet().stream()
                .map(entry -> buildExamStat(entry.getKey(), entry.getValue()))
                .toList();

        return new AnalyticsSummary(
                total,
                passed,
                total - passed,
                round1((passed * 100.0) / total),
                round1(sumPct / total),
                round1(maxPct),
                round1(minPct),
                new LinkedHashMap<>(gradeDistribution),
                perExam,
                events.peekFirst().gradedAt() != null ? events.peekFirst().gradedAt() : Instant.now()
        );
    }

    public synchronized Optional<ExamStat> getExamStat(Long examId) {
        List<ExamGradedEvent> matching = events.stream()
                .filter(e -> Objects.equals(examId, e.examId()))
                .toList();
        if (matching.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(buildExamStat(examId, matching));
    }

    public synchronized List<ExamGradedEvent> getRecentEvents(int limit) {
        return events.stream().limit(Math.max(1, limit)).toList();
    }

    private ExamStat buildExamStat(Long examId, List<ExamGradedEvent> list) {
        int count = list.size();
        int passed = (int) list.stream().filter(e -> Boolean.TRUE.equals(e.passed())).count();
        double avgPct = list.stream().mapToDouble(this::scorePercent).average().orElse(0.0);
        return new ExamStat(examId, count, passed, round1(avgPct), round1((passed * 100.0) / count));
    }

    private double scorePercent(ExamGradedEvent ev) {
        if (ev.totalScore() == null || ev.maxScore() == null || ev.maxScore() <= 0) {
            return 0.0;
        }
        return (ev.totalScore() / ev.maxScore()) * 100.0;
    }

    private static double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }
}

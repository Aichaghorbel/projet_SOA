package com.educampus.analytics.model;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Aggregated real-time exam statistics computed from {@code exam.graded} Kafka events.
 */
public record AnalyticsSummary(
        int totalSubmissions,
        int passedCount,
        int failedCount,
        double passRatePercent,
        double averageScorePercent,
        double highestScorePercent,
        double lowestScorePercent,
        Map<String, Integer> gradeDistribution,
        List<ExamStat> perExam,
        Instant lastUpdatedAt
) {
    public record ExamStat(
            Long examId,
            int submissions,
            int passedCount,
            double averageScorePercent,
            double passRatePercent
    ) {}
}

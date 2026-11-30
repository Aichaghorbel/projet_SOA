package com.educampus.analytics.service;

import com.educampus.analytics.model.AnalyticsSummary;
import com.educampus.analytics.model.ExamGradedEvent;
import java.time.Instant;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AnalyticsServiceTest {

    @Test
    void recordsEventsAndComputesAggregates() {
        AnalyticsService service = new AnalyticsService();

        service.recordEvent(new ExamGradedEvent(1L, 1L, 101L, 8.0, 10.0, "B", true, Instant.now()));
        service.recordEvent(new ExamGradedEvent(2L, 2L, 101L, 4.0, 10.0, "F", false, Instant.now()));

        AnalyticsSummary summary = service.getSummary();
        assertThat(summary.totalSubmissions()).isEqualTo(2);
        assertThat(summary.passedCount()).isEqualTo(1);
        assertThat(summary.failedCount()).isEqualTo(1);
        assertThat(summary.passRatePercent()).isEqualTo(50.0);
        assertThat(summary.averageScorePercent()).isEqualTo(60.0);
        assertThat(summary.gradeDistribution().get("B")).isEqualTo(1);
        assertThat(summary.gradeDistribution().get("F")).isEqualTo(1);
    }
}

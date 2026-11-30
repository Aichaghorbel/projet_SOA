package com.educampus.analytics.controller;

import com.educampus.analytics.model.AnalyticsSummary;
import com.educampus.analytics.service.AnalyticsService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(AnalyticsController.class)
class AnalyticsControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private AnalyticsService analyticsService;

    @Test
    void summaryEndpointReturnsAggregatedStats() throws Exception {
        when(analyticsService.getSummary()).thenReturn(new AnalyticsSummary(
                3, 2, 1, 66.7, 73.3, 90.0, 40.0,
                Map.of("A", 1, "B", 1, "F", 1),
                List.of(),
                Instant.now()
        ));

        mockMvc.perform(get("/api/analytics/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalSubmissions").value(3))
                .andExpect(jsonPath("$.passRatePercent").value(66.7));
    }
}

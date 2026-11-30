package com.educampus.academic.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.educampus.academic.dto.CertificationRequestCreate;
import com.educampus.academic.dto.CertificationRequestResponse;
import com.educampus.academic.exception.InvalidCertificationTypeException;
import com.educampus.academic.exception.ResourceNotFoundException;
import com.educampus.academic.exception.UniversityAdministrationRejectedException;
import com.educampus.academic.exception.UniversityAdministrationUnavailableException;
import com.educampus.academic.service.CertificationRequestService;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/** Issue 19 - Traduction HTTP des resultats de l'integration SOAP. */
@WebMvcTest(CertificationController.class)
class CertificationControllerTest {

    private static final String URL = "/api/v1/certification-requests";
    private static final String BODY = "{\"studentId\":10,\"certificationType\":\"TRANSCRIPT\"}";

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private CertificationRequestService service;

    @Test
    @DisplayName("S1 - demande acceptee : 202 avec requestId et statut SUBMITTED")
    void submit_returns202() throws Exception {
        when(service.submit(any(CertificationRequestCreate.class))).thenReturn(
                new CertificationRequestResponse("REQ-1", 10L, "TRANSCRIPT", "SUBMITTED", OffsetDateTime.now()));

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.requestId").value("REQ-1"))
                .andExpect(jsonPath("$.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.submittedAt").exists());
    }

    @Test
    @DisplayName("F1 - SOAP Fault (inéligible / refus) : 422")
    void rejectedByAdministration_returns422() throws Exception {
        when(service.submit(any(CertificationRequestCreate.class))).thenThrow(
                new UniversityAdministrationRejectedException("Etudiant ETU1 inéligible : compte suspendu"));

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.status").value(422))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("compte suspendu")));
    }

    @Test
    @DisplayName("U1 - University Admin indisponible : 503")
    void administrationUnavailable_returns503() throws Exception {
        when(service.submit(any(CertificationRequestCreate.class))).thenThrow(
                new UniversityAdministrationUnavailableException(new RuntimeException("connexion refusee")));

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503));
    }

    @Test
    @DisplayName("E1 - etudiant inconnu d'Academic : 404")
    void unknownStudent_returns404() throws Exception {
        when(service.submit(any(CertificationRequestCreate.class)))
                .thenThrow(new ResourceNotFoundException("Étudiant", 10L));

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    @DisplayName("E2 - type de certification invalide : 400")
    void invalidCertificationType_returns400() throws Exception {
        when(service.submit(any(CertificationRequestCreate.class)))
                .thenThrow(new InvalidCertificationTypeException("NOPE"));

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"studentId\":10,\"certificationType\":\"NOPE\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("E3 - corps vide : 400 sans appel au service")
    void emptyBody_returns400() throws Exception {
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("E4 - studentId < 1 : 400 sans appel au service")
    void invalidStudentId_returns400() throws Exception {
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"studentId\":0,\"certificationType\":\"TRANSCRIPT\"}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }
}

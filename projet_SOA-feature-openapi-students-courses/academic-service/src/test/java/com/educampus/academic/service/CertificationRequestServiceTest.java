package com.educampus.academic.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.educampus.academic.dto.CertificationRequestCreate;
import com.educampus.academic.dto.CertificationRequestResponse;
import com.educampus.academic.entity.Student;
import com.educampus.academic.exception.InvalidCertificationTypeException;
import com.educampus.academic.exception.ResourceNotFoundException;
import com.educampus.academic.exception.UniversityAdministrationRejectedException;
import com.educampus.academic.exception.UniversityAdministrationUnavailableException;
import com.educampus.academic.repository.StudentRepository;
import com.educampus.academic.soap.UniversityAdministrationClient;
import com.educampus.academic.soap.generated.CertificationStatus;
import com.educampus.academic.soap.generated.CertificationType;
import com.educampus.academic.soap.generated.CheckEligibilityResponse;
import com.educampus.academic.soap.generated.StudentStatus;
import com.educampus.academic.soap.generated.SubmitCertificationResponse;
import java.util.Optional;
import javax.xml.datatype.DatatypeFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Issue 19 - Workflow de certification : CheckEligibility (SOAP) puis SubmitCertification (SOAP). */
@ExtendWith(MockitoExtension.class)
class CertificationRequestServiceTest {

    private static final String STUDENT_NUMBER = "ETU2025101";

    @Mock private StudentRepository studentRepository;
    @Mock private UniversityAdministrationClient client;

    @InjectMocks
    private CertificationRequestService service;

    private final String transcript = CertificationType.TRANSCRIPT.value();

    private CertificationRequestCreate request() {
        return new CertificationRequestCreate(10L, transcript);
    }

    private Student student() {
        Student s = new Student();
        s.setStudentNumber(STUDENT_NUMBER);
        return s;
    }

    private CheckEligibilityResponse eligible(boolean value) {
        CheckEligibilityResponse r = new CheckEligibilityResponse();
        r.setStudentId(STUDENT_NUMBER);
        r.setEligible(value);
        r.setStudentStatus(StudentStatus.ACTIVE);
        return r;
    }

    private SubmitCertificationResponse submitted() throws Exception {
        SubmitCertificationResponse r = new SubmitCertificationResponse();
        r.setRequestId("REQ-1");
        r.setStudentId(STUDENT_NUMBER);
        r.setStatus(CertificationStatus.SUBMITTED);
        r.setSubmittedAt(DatatypeFactory.newInstance().newXMLGregorianCalendar("2026-11-28T10:00:00+01:00"));
        return r;
    }

    @Test
    @DisplayName("S1 - etudiant eligible : verification puis soumission, avec le numero etudiant")
    void submit_success() throws Exception {
        when(studentRepository.findById(10L)).thenReturn(Optional.of(student()));
        when(client.checkEligibility(STUDENT_NUMBER, null)).thenReturn(eligible(true));
        when(client.submitCertification(STUDENT_NUMBER, CertificationType.TRANSCRIPT, null))
                .thenReturn(submitted());

        CertificationRequestResponse response = service.submit(request());

        assertThat(response.requestId()).isEqualTo("REQ-1");
        assertThat(response.studentId()).isEqualTo(10L);
        assertThat(response.certificationType()).isEqualTo(transcript);
        assertThat(response.status()).isEqualTo("SUBMITTED");
        assertThat(response.submittedAt()).isNotNull();

        InOrder order = inOrder(client);
        order.verify(client).checkEligibility(STUDENT_NUMBER, null);
        order.verify(client).submitCertification(STUDENT_NUMBER, CertificationType.TRANSCRIPT, null);
    }

    @Test
    @DisplayName("F1 - SOAP Fault d'inéligibilité : propagee, rien n'est soumis")
    void submit_ineligible_isRejectedAndNothingSubmitted() {
        when(studentRepository.findById(10L)).thenReturn(Optional.of(student()));
        when(client.checkEligibility(STUDENT_NUMBER, null)).thenThrow(
                new UniversityAdministrationRejectedException("Etudiant ETU2025101 inéligible : compte suspendu"));

        assertThatThrownBy(() -> service.submit(request()))
                .isInstanceOf(UniversityAdministrationRejectedException.class)
                .hasMessageContaining("compte suspendu");
        verify(client, never()).submitCertification(any(), any(), any());
    }

    @Test
    @DisplayName("F2 - reponse eligible=false : refus metier, rien n'est soumis")
    void submit_eligibleFalse_isRejected() {
        when(studentRepository.findById(10L)).thenReturn(Optional.of(student()));
        when(client.checkEligibility(STUDENT_NUMBER, null)).thenReturn(eligible(false));

        assertThatThrownBy(() -> service.submit(request()))
                .isInstanceOf(UniversityAdministrationRejectedException.class)
                .hasMessageContaining(STUDENT_NUMBER);
        verify(client, never()).submitCertification(any(), any(), any());
    }

    @Test
    @DisplayName("F3 - SOAP Fault sur SubmitCertification : propagee")
    void submit_faultOnSubmit_isPropagated() throws Exception {
        when(studentRepository.findById(10L)).thenReturn(Optional.of(student()));
        when(client.checkEligibility(STUDENT_NUMBER, null)).thenReturn(eligible(true));
        when(client.submitCertification(STUDENT_NUMBER, CertificationType.TRANSCRIPT, null)).thenThrow(
                new UniversityAdministrationRejectedException("demande deja en cours"));

        assertThatThrownBy(() -> service.submit(request()))
                .isInstanceOf(UniversityAdministrationRejectedException.class)
                .hasMessageContaining("deja en cours");
    }

    @Test
    @DisplayName("U1 - University Admin indisponible : propagee, rien n'est soumis")
    void submit_serviceUnavailable_isPropagated() {
        when(studentRepository.findById(10L)).thenReturn(Optional.of(student()));
        when(client.checkEligibility(STUDENT_NUMBER, null)).thenThrow(
                new UniversityAdministrationUnavailableException(new RuntimeException("connexion refusee")));

        assertThatThrownBy(() -> service.submit(request()))
                .isInstanceOf(UniversityAdministrationUnavailableException.class);
        verify(client, never()).submitCertification(any(), any(), any());
    }

    @Test
    @DisplayName("E1 - etudiant inconnu d'Academic : 404 avant tout appel SOAP")
    void submit_unknownStudent_noSoapCall() {
        when(studentRepository.findById(10L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.submit(request()))
                .isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(client);
    }

    @Test
    @DisplayName("E2 - type de certification invalide : 400 avant tout appel")
    void submit_invalidType_noCall() {
        CertificationRequestCreate bad = new CertificationRequestCreate(10L, "NOPE");

        assertThatThrownBy(() -> service.submit(bad))
                .isInstanceOf(InvalidCertificationTypeException.class);
        verifyNoInteractions(studentRepository, client);
    }
}

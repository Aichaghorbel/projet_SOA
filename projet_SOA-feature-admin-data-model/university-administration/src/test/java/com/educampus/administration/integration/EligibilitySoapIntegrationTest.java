package com.educampus.administration.integration;

import static org.junit.jupiter.api.Assertions.*;

import com.educampus.administration.generated.CheckEligibilityRequest;
import com.educampus.administration.generated.CheckEligibilityResponse;
import com.educampus.administration.generated.StudentStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.ResponseEntity;
import org.springframework.oxm.jaxb.Jaxb2Marshaller;
import org.springframework.ws.client.core.WebServiceTemplate;
import org.springframework.ws.soap.client.SoapFaultClientException;
import org.springframework.xml.transform.StringResult;
import org.springframework.xml.transform.StringSource;

/**
 * Issue 19 - Tests d'integration SOAP de CheckEligibility.
 *
 * Le service demarre reellement (port aleatoire) et est appele en HTTP/SOAP par un
 * WebServiceTemplate, exactement comme le fera le client d'Academic.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class EligibilitySoapIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate rest;

    private WebServiceTemplate soap;

    @BeforeEach
    void setUp() throws Exception {
        Jaxb2Marshaller marshaller = new Jaxb2Marshaller();
        marshaller.setContextPath("com.educampus.administration.generated");
        marshaller.afterPropertiesSet();

        soap = new WebServiceTemplate();
        soap.setMarshaller(marshaller);
        soap.setUnmarshaller(marshaller);
        soap.setDefaultUri("http://localhost:" + port + "/ws");
    }

    // ------------------------------------------------------------------ helpers

    private CheckEligibilityResponse check(String studentId, String academicYear) {
        CheckEligibilityRequest request = new CheckEligibilityRequest();
        request.setStudentId(studentId);
        request.setAcademicYear(academicYear);
        return (CheckEligibilityResponse) soap.marshalSendAndReceive(request);
    }

    /** Verifie qu'un SOAP Fault de type Client est recu et que sa faultstring contient le texte attendu. */
    private SoapFaultClientException assertClientFault(String studentId, String academicYear, String expectedText) {
        SoapFaultClientException fault = assertThrows(SoapFaultClientException.class,
                () -> check(studentId, academicYear));
        assertEquals("Client", fault.getFaultCode().getLocalPart(), "faultcode");
        assertNotNull(fault.getFaultStringOrReason());
        assertTrue(fault.getFaultStringOrReason().contains(expectedText),
                "faultstring attendue contenant '" + expectedText + "' mais etait : " + fault.getFaultStringOrReason());
        return fault;
    }

    // ------------------------------------------------------------ cas de succes

    @Test
    @DisplayName("S1 - etudiant ACTIVE => eligible=true")
    void activeStudent_isEligible() {
        CheckEligibilityResponse response = check("STU-001", "2026-2027");

        assertEquals("STU-001", response.getStudentId());
        assertTrue(response.isEligible());
        assertEquals(StudentStatus.ACTIVE, response.getStudentStatus());
        assertNotNull(response.getCheckedAt());
    }

    @Test
    @DisplayName("S2 - academicYear est optionnel")
    void academicYear_isOptional() {
        CheckEligibilityResponse response = check("STU-002", null);

        assertEquals("STU-002", response.getStudentId());
        assertTrue(response.isEligible());
    }

    // ------------------------------------------------- SOAP Fault : inéligibilité

    @ParameterizedTest(name = "F1 - {0} ({1}) => SOAP Fault inéligible")
    @CsvSource({
            "STU-SUSP, SUSPENDED, compte suspendu",
            "STU-WDR,  WITHDRAWN, etudiant retire",
            "STU-GRAD, GRADUATED, etudiant deja diplome"
    })
    void ineligibleStudent_returnsClientFault(String studentId, String status, String reason) {
        SoapFaultClientException fault = assertClientFault(studentId, "2026-2027", reason);
        assertTrue(fault.getFaultStringOrReason().contains(studentId));
    }

    // ----------------------------------------------- SOAP Fault : autres erreurs

    @Test
    @DisplayName("F2 - etudiant inconnu => SOAP Fault 'introuvable'")
    void unknownStudent_returnsClientFault() {
        assertClientFault("STU-9999", "2026-2027", "introuvable");
    }

    @Test
    @DisplayName("F3 - studentId vide => SOAP Fault requete invalide")
    void blankStudentId_returnsClientFault() {
        assertClientFault("", null, "studentId obligatoire");
    }

    @Test
    @DisplayName("F4 - studentId absent => SOAP Fault requete invalide")
    void missingStudentId_returnsClientFault() {
        assertClientFault(null, null, "studentId obligatoire");
    }

    @Test
    @DisplayName("F5 - academicYear au mauvais format => SOAP Fault requete invalide")
    void badAcademicYear_returnsClientFault() {
        assertClientFault("STU-001", "2026", "academicYear invalide");
    }


    // ------------------------------------------------------------------ contrat

    @Test
    @DisplayName("C1 - le WSDL est expose et declare CheckEligibility et SubmitCertification")
    void wsdl_isExposed() {
        ResponseEntity<String> response = rest.getForEntity("/ws/university-administration.wsdl", String.class);

        assertEquals(200, response.getStatusCode().value());
        assertNotNull(response.getBody());
        assertTrue(response.getBody().contains("CheckEligibility"));
        assertTrue(response.getBody().contains("SubmitCertification"));
    }
}

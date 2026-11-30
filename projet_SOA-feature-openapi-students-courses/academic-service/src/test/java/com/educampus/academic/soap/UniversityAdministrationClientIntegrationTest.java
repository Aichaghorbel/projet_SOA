package com.educampus.academic.soap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.educampus.academic.config.UniversityAdministrationConfig;
import com.educampus.academic.exception.UniversityAdministrationRejectedException;
import com.educampus.academic.exception.UniversityAdministrationUnavailableException;
import com.educampus.academic.soap.generated.CheckEligibilityResponse;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.oxm.jaxb.Jaxb2Marshaller;
import org.springframework.ws.client.core.WebServiceTemplate;

/**
 * Issue 19 - Tests d'integration du client SOAP d'Academic.
 *
 * Un faux University Administration (serveur HTTP du JDK) renvoie de vraies enveloppes SOAP 1.1,
 * dont les SOAP Fault au format emis par Spring-WS (HTTP 500 + faultcode Client).
 * Le vrai client (UniversityAdministrationClient + UniversityAdministrationConfig) est utilise
 * tel quel : marshalling JAXB, transport HTTP, timeouts, traduction des erreurs.
 * Aucun contexte Spring ni base de donnees n'est necessaire.
 */
class UniversityAdministrationClientIntegrationTest {

    private static final String NS = "http://educampus.com/soap/university-administration";
    private static final String ENVELOPE_START =
            "<SOAP-ENV:Envelope xmlns:SOAP-ENV=\"http://schemas.xmlsoap.org/soap/envelope/\">"
                    + "<SOAP-ENV:Header/><SOAP-ENV:Body>";
    private static final String ENVELOPE_END = "</SOAP-ENV:Body></SOAP-ENV:Envelope>";

    private HttpServer server;
    private int port;

    private volatile int httpStatus;
    private volatile String responseBody;
    private volatile long delayMs;
    private final AtomicReference<String> lastRequest = new AtomicReference<>();

    @BeforeEach
    void startFakeAdministration() throws IOException {
        delayMs = 0;
        server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.createContext("/ws", exchange -> {
            lastRequest.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (delayMs > 0) {
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/xml;charset=utf-8");
            exchange.sendResponseHeaders(httpStatus, bytes.length == 0 ? -1 : bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            } catch (IOException ignored) {
                // le client peut avoir coupe la connexion (test de timeout)
            }
        });
        server.start();
        port = server.getAddress().getPort();
    }

    @AfterEach
    void stopFakeAdministration() {
        server.stop(0);
    }

    // ------------------------------------------------------------------ helpers

    private UniversityAdministrationClient clientFor(int targetPort, int readTimeoutMs) throws Exception {
        UniversityAdministrationConfig config = new UniversityAdministrationConfig();
        Jaxb2Marshaller marshaller = config.universityAdministrationMarshaller();
        marshaller.afterPropertiesSet();
        WebServiceTemplate template = config.universityAdministrationTemplate(
                marshaller, "http://127.0.0.1:" + targetPort + "/ws", 500, readTimeoutMs);
        template.afterPropertiesSet();
        return new UniversityAdministrationClient(template);
    }

    private UniversityAdministrationClient client() throws Exception {
        return clientFor(port, 3000);
    }

    private void respondEligible(String studentId) {
        httpStatus = 200;
        responseBody = ENVELOPE_START
                + "<ns2:CheckEligibilityResponse xmlns:ns2=\"" + NS + "\">"
                + "<ns2:studentId>" + studentId + "</ns2:studentId>"
                + "<ns2:eligible>true</ns2:eligible>"
                + "<ns2:studentStatus>ACTIVE</ns2:studentStatus>"
                + "<ns2:checkedAt>2026-11-28T10:00:00+01:00</ns2:checkedAt>"
                + "</ns2:CheckEligibilityResponse>" + ENVELOPE_END;
    }

    /** Format exact d'un SOAP Fault 1.1 emis par University Administration (HTTP 500). */
    private void respondClientFault(String faultString) {
        httpStatus = 500;
        responseBody = ENVELOPE_START
                + "<SOAP-ENV:Fault><faultcode>SOAP-ENV:Client</faultcode>"
                + "<faultstring xml:lang=\"en\">" + faultString + "</faultstring></SOAP-ENV:Fault>"
                + ENVELOPE_END;
    }

    // ------------------------------------------------------------ cas de succes

    @Test
    @DisplayName("S1 - etudiant eligible : reponse lue, requete SOAP conforme au contrat")
    void checkEligibility_success() throws Exception {
        respondEligible("ETU2025101");

        CheckEligibilityResponse response = client().checkEligibility("ETU2025101", "2026-2027");

        assertThat(response.getStudentId()).isEqualTo("ETU2025101");
        assertThat(response.isEligible()).isTrue();
        assertThat(response.getStudentStatus().value()).isEqualTo("ACTIVE");
        assertThat(response.getCheckedAt()).isNotNull();

        String sent = lastRequest.get();
        assertThat(sent).contains("CheckEligibilityRequest").contains(NS);
        assertThat(sent).contains("ETU2025101").contains("2026-2027");
    }

    @Test
    @DisplayName("S2 - academicYear absent : l'element n'est pas envoye")
    void checkEligibility_withoutAcademicYear() throws Exception {
        respondEligible("ETU2025102");

        CheckEligibilityResponse response = client().checkEligibility("ETU2025102", null);

        assertThat(response.isEligible()).isTrue();
        assertThat(lastRequest.get()).contains("ETU2025102").doesNotContain("academicYear");
    }

    // ----------------------------------------------------------- SOAP Fault recue

    @Test
    @DisplayName("F1 - Fault 'inéligible' => UniversityAdministrationRejectedException")
    void ineligibleStudent_isRejected() throws Exception {
        respondClientFault("Etudiant STU-SUSP inéligible : compte suspendu");

        assertThatThrownBy(() -> client().checkEligibility("STU-SUSP", null))
                .isInstanceOf(UniversityAdministrationRejectedException.class)
                .hasMessageContaining("STU-SUSP")
                .hasMessageContaining("compte suspendu");
    }

    @Test
    @DisplayName("F2 - Fault 'introuvable' => UniversityAdministrationRejectedException")
    void unknownStudent_isRejected() throws Exception {
        respondClientFault("Etudiant introuvable : ETU0000");

        assertThatThrownBy(() -> client().checkEligibility("ETU0000", null))
                .isInstanceOf(UniversityAdministrationRejectedException.class)
                .hasMessageContaining("introuvable");
    }

    @Test
    @DisplayName("F3 - Fault 'requete invalide' => UniversityAdministrationRejectedException")
    void invalidRequest_isRejected() throws Exception {
        respondClientFault("studentId obligatoire");

        assertThatThrownBy(() -> client().checkEligibility("", null))
                .isInstanceOf(UniversityAdministrationRejectedException.class)
                .hasMessageContaining("studentId obligatoire");
    }

    // ------------------------------------------------- service indisponible (503)

    @Test
    @DisplayName("U1 - service arrete (connexion refusee) => UniversityAdministrationUnavailableException")
    void serviceDown_isUnavailable() throws Exception {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            closedPort = socket.getLocalPort();
        }
        UniversityAdministrationClient downClient = clientFor(closedPort, 1000);

        assertThatThrownBy(() -> downClient.checkEligibility("ETU2025101", null))
                .isInstanceOf(UniversityAdministrationUnavailableException.class);
    }

    @Test
    @DisplayName("U2 - delai depasse => UniversityAdministrationUnavailableException 'délai dépassé'")
    void slowService_timesOut() throws Exception {
        respondEligible("ETU2025101");
        delayMs = 1500;
        UniversityAdministrationClient impatientClient = clientFor(port, 300);

        assertThatThrownBy(() -> impatientClient.checkEligibility("ETU2025101", null))
                .isInstanceOf(UniversityAdministrationUnavailableException.class)
                .hasMessageContaining("délai dépassé");
    }

    @Test
    @DisplayName("U3 - HTTP 503 sans SOAP => UniversityAdministrationUnavailableException")
    void httpError_isUnavailable() throws Exception {
        httpStatus = 503;
        responseBody = "";

        assertThatThrownBy(() -> client().checkEligibility("ETU2025101", null))
                .isInstanceOf(UniversityAdministrationUnavailableException.class);
    }
}

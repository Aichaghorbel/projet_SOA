# Issue 19 — Scénarios de bout en bout Academic → University Admin

Prérequis : University Admin lancé (port 8083), Academic lancé (port 8081, base PostgreSQL),
`university-admin.url=http://localhost:8083/ws`.

Academic envoie le **numéro étudiant** (`studentNumber`) comme `studentId` SOAP.
Étudiants connus de University Admin : `ETU2025101`, `ETU2025102`, `STU-001`, `STU-002` (ACTIVE),
`STU-SUSP`, `STU-WDR`, `STU-GRAD` (inéligibles).

Appel testé : `POST /api/v1/certification-requests` avec `{"studentId": <id Academic>, "certificationType": "TRANSCRIPT"}`.

| ID | Étudiant (studentNumber) | Attendu côté University Admin | Attendu côté Academic |
|----|--------------------------|-------------------------------|------------------------|
| E1 | ETU2025101 (ACTIVE) | CheckEligibility `eligible=true`, puis SubmitCertification | 202/201 avec `status=SUBMITTED` |
| E2 | STU-SUSP | SOAP Fault « inéligible : compte suspendu » | 422, message de la Fault |
| E3 | STU-GRAD | SOAP Fault « inéligible : etudiant deja diplome » | 422 |
| E4 | numéro inconnu de University Admin | SOAP Fault « introuvable » | 422 |
| E5 | n'importe lequel, University Admin arrêté | connexion refusée | 503 |
| E6 | type de certification invalide | aucun appel SOAP | 400 |

Pour E2/E3, créer d'abord l'étudiant côté Academic :
`POST /api/v1/students` avec `studentNumber` = `STU-SUSP` (ou `STU-GRAD`), puis utiliser l'`id` renvoyé.

Les scénarios F1 à F3 et U1 à U3 de `UniversityAdministrationClientIntegrationTest` couvrent le même
comportement du client en test automatique.

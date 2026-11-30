# Issue 19 — Tests d'intégration SOAP (CheckEligibility)

## Côté University Admin (`EligibilitySoapIntegrationTest`)
Le service démarre (port aléatoire) et est appelé en vrai SOAP/HTTP par un `WebServiceTemplate`.
Données : `STU-001`, `STU-002`, `ETU2025101`, `ETU2025102` (ACTIVE) ; `STU-SUSP`, `STU-WDR`, `STU-GRAD` (inéligibles).

| ID | Entrée | Résultat attendu |
|----|--------|------------------|
| S1 | STU-001 / 2026-2027 | `eligible=true`, `studentStatus=ACTIVE`, `checkedAt` renseigné |
| S2 | STU-002 / (absent) | `eligible=true` |
| F1 | STU-SUSP, STU-WDR, STU-GRAD | SOAP Fault `Client` « Etudiant <id> inéligible : <raison> » |
| F2 | STU-9999 | SOAP Fault `Client` « Etudiant introuvable » |
| F3 / F4 | studentId vide / absent | SOAP Fault `Client` « studentId obligatoire » |
| F5 | STU-001 / 2026 | SOAP Fault `Client` « academicYear invalide » |
| C1 | GET `/ws/university-administration.wsdl` | 200, WSDL avec CheckEligibility et SubmitCertification |

Rejouable avec Zeep : `python scripts/soap_scenarios.py`.

## Côté Academic
| Classe de test | Ce qu'elle prouve |
|---|---|
| `UniversityAdministrationClientIntegrationTest` | Le vrai client SOAP envoie une requête conforme, lit la réponse, traduit une Fault en `...RejectedException` et une panne / un timeout / un HTTP 503 en `...UnavailableException` |
| `CertificationRequestServiceTest` | CheckEligibility est appelé avant SubmitCertification, avec le numéro étudiant ; rien n'est soumis si refus ou panne |
| `CertificationControllerTest` | 202 en succès, 422 (Fault), 503 (indisponible), 404, 400 |

## Comportement actuel à connaître
- Toute SOAP Fault devient **422** côté Academic (y compris « étudiant introuvable »).
- L'appel SOAP n'est fait que dans le workflow de certification (pas à l'inscription).

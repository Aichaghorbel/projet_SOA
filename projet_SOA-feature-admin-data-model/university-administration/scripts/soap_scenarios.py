"""Rejoue les scenarios CheckEligibility (succes + SOAP Fault) contre le service lance.
Prerequis : pip install zeep ; mvn spring-boot:run (port 8083).
"""
from zeep import Client
from zeep.exceptions import Fault

client = Client("http://localhost:8083/ws/university-administration.wsdl")

# (id, studentId, academicYear, resultat attendu)
SCENARIOS = [
    ("S1", "STU-001", "2026-2027", "OK"),
    ("S2", "STU-002", None, "OK"),
    ("F1a", "STU-SUSP", "2026-2027", "FAULT"),
    ("F1b", "STU-WDR", "2026-2027", "FAULT"),
    ("F1c", "STU-GRAD", "2026-2027", "FAULT"),
    ("F2", "STU-9999", "2026-2027", "FAULT"),
    ("F5", "STU-001", "2026", "FAULT"),
]

failed = 0
for sid, student, year, expected in SCENARIOS:
    try:
        r = client.service.CheckEligibility(studentId=student, academicYear=year)
        got = "OK"
        detail = f"eligible={r.eligible} status={r.studentStatus}"
    except Fault as f:
        got = "FAULT"
        detail = f"{f.code} | {f.message}"
    status = "PASS" if got == expected else "FAIL"
    failed += status == "FAIL"
    print(f"[{status}] {sid:<4} {student:<10} -> {got:<5} {detail}")

raise SystemExit(1 if failed else 0)

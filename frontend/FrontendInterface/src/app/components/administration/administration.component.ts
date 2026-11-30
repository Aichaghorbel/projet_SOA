import { Component, OnDestroy, OnInit } from '@angular/core';
import { forkJoin, of, Subject } from 'rxjs';
import { catchError, takeUntil } from 'rxjs/operators';
import { ApiService } from '../../core/services/api.service';
import { AuthService } from '../../core/services/auth.service';
import { Student, OfficialCertificateRequest } from '../../core/models';

@Component({
  selector: 'app-administration',
  templateUrl: './administration.component.html',
  styleUrls: ['./administration.component.css']
})
export class AdministrationComponent implements OnInit, OnDestroy {
  activeTab: 'eligibility' | 'requests' | 'preview-doc' | 'enrollments' = 'eligibility';

  students: Student[] = [];
  certificates: OfficialCertificateRequest[] = [];
  enrollments: any[] = [];
  results: any[] = [];
  resultForm: {
    enrollmentId: number | null; examId: number | null; grade: number;
    sessionType: 'NORMAL' | 'RATTRAPAGE'; comment: string;
  } = {
    enrollmentId: null, examId: null, grade: 0, sessionType: 'NORMAL', comment: ''
  };
  loading = false;
  error: string | null = null;

  searchQuery = '';
  searchedStudent: Student | null = null;
  isVerifying = false;
  verificationReport: any = null;
  verificationError: string | null = null;

  /** Garde-fous anti double-clic sur les écritures administratives. */
  submittingCertificate = false;
  savingResult = false;
  busyEnrollmentId: number | null = null;
  deletingEnrollmentId: number | null = null;
  deletingResultId: number | null = null;

  showNewRequestModal = false;
  newRequestForm = {
    studentCin: '',
    documentType: 'Certificat de Scolarité' as
      | 'Certificat de Scolarité'
      | 'Attestation de Réussite'
      | 'Relevé de Notes Officiel'
      | 'Attestation d\'Inscription',
    deliveryFormat: 'PDF Officiel avec Signature & Cachet' as
      | 'PDF Officiel avec Signature & Cachet'
      | 'Version Papier'
  };

  selectedCertificateForPreview: OfficialCertificateRequest | null = null;
  toastMessage: string | null = null;

  private readonly destroy$ = new Subject<void>();

  constructor(private apiService: ApiService, public authService: AuthService) {}

  ngOnInit(): void {
    this.loadData();
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  loadData(): void {
    this.loading = true;
    this.error = null;

    forkJoin({
      students: this.apiService.getStudents().pipe(catchError(() => of(null))),
      certificates: this.apiService.getCertificationRequests().pipe(catchError(() => of(null))),
      enrollments: this.apiService.getEnrollments().pipe(catchError(() => of(null))),
      results: this.apiService.getResults().pipe(catchError(() => of(null)))
    }).pipe(takeUntil(this.destroy$)).subscribe(results => {
      this.loading = false;
      if (results.students === null && results.certificates === null) {
        this.error = 'Données administratives indisponibles : vérifiez la connexion au gateway.';
      } else if (results.enrollments === null || results.results === null) {
        this.error = 'Inscriptions ou résultats momentanément indisponibles : réessayez.';
      }
      this.students = this.mapStudents(results.students);
      this.certificates = this.mapCertificates(results.certificates);
      this.enrollments = this.list(results.enrollments);
      this.results = this.list(results.results);
      if (!this.resultForm.enrollmentId && this.enrollments.length) {
        this.resultForm.enrollmentId = Number(this.enrollments[0].id);
      }
      if (!this.selectedCertificateForPreview && this.certificates.length > 0) {
        this.selectedCertificateForPreview = this.certificates[0];
      }
    });
  }

  private list(response: unknown): any[] {
    if (Array.isArray(response)) {
      return response;
    }
    if (response && typeof response === 'object') {
      const item = response as { content?: unknown };
      if (Array.isArray(item.content)) {
        return item.content;
      }
    }
    return [];
  }

  private mapStudents(response: unknown): Student[] {
    return this.list(response).map((st: any) => ({
      id: String(st.id ?? ''),
      matricule: st.studentNumber || `IIT-${st.id ?? ''}`,
      cin: st.studentNumber || '',
      firstName: st.firstName || '',
      lastName: st.lastName || '',
      email: st.email || '',
      phone: st.phone || '',
      branch: st.program || 'Non renseignée',
      level: String(st.level ?? ''),
      status: 'Inscrit',
      gpa: Number(st.gpa ?? 0),
      creditsAcquired: Number(st.creditsAcquired ?? 0),
      eligibilityStatus: 'VALIDE',
      photoUrl: ''
    }));
  }

  private certificationTypeLabel(type?: string): string {
    const labels: Record<string, string> = {
      ENROLLMENT_CERTIFICATE: 'Certificat de scolarité',
      TRANSCRIPT: 'Relevé de notes',
      SUCCESS_CERTIFICATE: 'Attestation de réussite',
      DEGREE_CERTIFICATE: 'Diplôme'
    };
    return labels[type || ''] || 'Certificat de scolarité';
  }

  private mapCertificates(response: unknown): OfficialCertificateRequest[] {
    return this.list(response).map((item: any) => {
      const mapped: any = {
        id: String(item.id ?? ''),
        referenceNumber: item.referenceNumber || String(item.requestId ?? item.id ?? ''),
        studentId: String(item.studentId ?? ''),
        studentName: item.studentName || 'Étudiant',
        studentCin: item.studentCin || '',
        matricule: item.matricule || item.studentNumber || '',
        branch: item.branch || item.program || '',
        level: String(item.level ?? ''),
        documentType: item.documentType || this.certificationTypeLabel(item.certificationType),
        dateRequested: item.dateRequested || item.createdAt || '',
        status: item.status || 'EN ATTENTE',
        academicYear: item.academicYear || '2026-2027',
        deliveryFormat: item.deliveryFormat || 'PDF Officiel avec Signature & Cachet',
        qrVerificationUrl: item.qrVerificationUrl || ''
      };
      return mapped as OfficialCertificateRequest;
    });
  }

  private mapDocumentTypeToCertificationType(documentType: string): string {
    const mapping: Record<string, string> = {
      'Certificat de Scolarité': 'ENROLLMENT_CERTIFICATE',
      'Attestation d\'Inscription': 'ENROLLMENT_CERTIFICATE',
      'Attestation de Réussite': 'SUCCESS_CERTIFICATE',
      'Relevé de Notes Officiel': 'TRANSCRIPT',
      'Diplôme': 'DEGREE_CERTIFICATE'
    };
    return mapping[documentType] || 'ENROLLMENT_CERTIFICATE';
  }

  runEligibilityCheck(query: string): void {
    this.isVerifying = true;
    this.verificationError = null;
    this.verificationReport = null;

    const normalized = query.trim().toLowerCase();
    const found = this.students.find(student =>
      student.matricule.toLowerCase() === normalized ||
      student.cin.toLowerCase() === normalized ||
      `${student.firstName} ${student.lastName}`.toLowerCase().includes(normalized)
    ) || null;

    this.searchedStudent = found;
    if (!found) {
      this.isVerifying = false;
      this.verificationError = 'Aucun étudiant ne correspond à cette recherche.';
      return;
    }

    const studentId = Number(found.id);
    if (!Number.isFinite(studentId) || studentId <= 0) {
      this.isVerifying = false;
      this.verificationError = 'Dossier étudiant invalide : identifiant introuvable.';
      return;
    }

    this.apiService.checkEligibility(studentId, '2026-2027').subscribe({
      next: response => {
        this.isVerifying = false;
        // Le contrat SOAP ne renvoie qu'un booléen global + un statut : on ne
        // fabrique pas de critères (frais, bibliothèque, discipline) inexistants.
        this.verificationReport = {
          cin: found.cin || found.matricule,
          matricule: response?.studentNumber || found.matricule,
          fullName: `${found.firstName} ${found.lastName}`,
          filiere: found.branch,
          eligible: Boolean(response?.eligible),
          soapStatus: response?.status || '—',
          creditsEarned: Number(found.creditsAcquired ?? 0),
          status: response?.eligible ? 'ELIGIBLE' : `NON_ELIGIBLE (${response?.status || ''})`,
          dateAudit: new Date().toLocaleDateString('fr-FR')
        };
      },
      error: error => {
        this.isVerifying = false;
        this.verificationError = this.readError(error, 'Vérification d\'éligibilité indisponible.');
      }
    });
  }

  previewDocument(certificate: OfficialCertificateRequest): void {
    this.selectedCertificateForPreview = certificate;
    this.activeTab = 'preview-doc';
  }

  openNewRequest(): void {
    this.showNewRequestModal = true;
  }

  closeNewRequest(): void {
    this.showNewRequestModal = false;
  }

  submitCertificateRequest(): void {
    if (this.submittingCertificate) return;
    const student = this.students.find(item => item.cin === this.newRequestForm.studentCin);
    if (!student) {
      this.showToast('Sélectionnez un étudiant dans la liste.');
      return;
    }
    const studentId = Number(student.id);
    if (!Number.isFinite(studentId) || studentId <= 0) {
      this.showToast('Dossier étudiant invalide : identifiant introuvable.');
      return;
    }

    const certificationType = this.mapDocumentTypeToCertificationType(this.newRequestForm.documentType);
    this.submittingCertificate = true;
    this.apiService.submitCertificationRequest(studentId, certificationType).subscribe({
      next: response => {
        this.submittingCertificate = false;
        this.showNewRequestModal = false;
        // La fiche affichée est relue depuis le registre réel du service SOAP,
        // jamais fabriquée côté navigateur.
        this.loadData();
        const reference = response?.requestId ?? response?.referenceNumber ?? '—';
        this.showToast(`Demande transmise via SOAP University Admin ! Référence : ${reference} (statut : ${response?.status ?? 'en attente'})`);
      },
      error: error => {
        this.submittingCertificate = false;
        this.showToast(this.readError(error, 'Impossible de transmettre la demande de certification.'));
      }
    });
  }

  printCertificate(): void {
    window.print();
  }

  // ---------- Pilotage des inscriptions et résultats (ACL ADMIN) ----------

  changeEnrollmentStatus(enrollment: any, status: string): void {
    if (this.busyEnrollmentId !== null) return;
    const id = Number(enrollment.id);
    this.busyEnrollmentId = id;
    this.apiService.updateEnrollmentStatus(id, status).subscribe({
      next: () => {
        this.busyEnrollmentId = null;
        this.showToast(`Inscription #${enrollment.id} -> ${status}`);
        this.loadData();
      },
      error: error => {
        this.busyEnrollmentId = null;
        this.showToast(this.readError(error, 'Changement de statut impossible.'));
        this.loadData();
      }
    });
  }

  deleteEnrollment(id: number): void {
    if (this.deletingEnrollmentId !== null) return;
    this.deletingEnrollmentId = id;
    this.apiService.deleteEnrollment(id).subscribe({
      next: () => {
        this.deletingEnrollmentId = null;
        this.showToast(`Inscription #${id} supprimée.`);
        this.loadData();
      },
      error: error => {
        this.deletingEnrollmentId = null;
        this.showToast(this.readError(error, 'Suppression impossible.'));
      }
    });
  }

  saveResult(): void {
    if (this.savingResult) return;
    const f = this.resultForm;
    if (!f.enrollmentId || !f.examId || f.grade < 0 || f.grade > 20) {
      this.showToast('Renseignez une inscription, un examen et une note entre 0 et 20.');
      return;
    }
    this.savingResult = true;
    this.apiService.createResult({
      enrollmentId: f.enrollmentId,
      examId: f.examId,
      grade: f.grade,
      sessionType: f.sessionType,
      status: 'PUBLISHED',
      comment: f.comment || undefined
    }).subscribe({
      next: () => {
        this.savingResult = false;
        this.showToast('Résultat publié via REST /api/v1/results.');
        f.comment = '';
        this.loadData();
      },
      error: error => {
        this.savingResult = false;
        this.showToast(this.readError(error, 'Publication du résultat impossible.'));
      }
    });
  }

  deleteResult(id: number): void {
    if (this.deletingResultId !== null) return;
    this.deletingResultId = id;
    this.apiService.deleteResult(id).subscribe({
      next: () => {
        this.deletingResultId = null;
        this.showToast(`Résultat #${id} supprimé.`);
        this.loadData();
      },
      error: error => {
        this.deletingResultId = null;
        this.showToast(this.readError(error, 'Suppression du résultat impossible.'));
      }
    });
  }

  /** Helper template : Angular ne connaît pas le global Number. */
  asNumber(value: unknown): number {
    const parsed = Number(value);
    return Number.isFinite(parsed) ? parsed : 0;
  }

  private readError(error: any, fallback: string): string {
    return error?.error?.message || error?.message || fallback;
  }

  showToast(message: string): void {
    this.toastMessage = message;
    setTimeout(() => {
      this.toastMessage = null;
    }, 4000);
  }
}

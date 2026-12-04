import { Component, OnDestroy, OnInit } from '@angular/core';
import { forkJoin, of, Subject } from 'rxjs';
import { catchError, map, switchMap, takeUntil } from 'rxjs/operators';
import { AuthService } from '../../core/services/auth.service';
import { ApiService } from '../../core/services/api.service';
import {
  Student, Course, GradeRecord, OfficialCertificateRequest, RoomReservation
} from '../../core/models';

@Component({
  selector: 'app-portal',
  templateUrl: './portal.component.html',
  styleUrls: ['./portal.component.css']
})
export class PortalComponent implements OnInit, OnDestroy {
  loading = false;
  error: string | null = null;

  students: Student[] = [];
  courses: Course[] = [];
  grades: GradeRecord[] = [];
  certificates: OfficialCertificateRequest[] = [];
  reservations: RoomReservation[] = [];

  /** Identité étudiante réelle (JWT -> /students/me) pour la demande d'attestation. */
  myStudentId: number | null = null;
  myStudentNumber: string | null = null;
  myStudentProfile: any = null;
  selectedCert: OfficialCertificateRequest | null = null;
  eligibility: any = null;
  eligibilityError: string | null = null;
  certType = 'ENROLLMENT_CERTIFICATE';
  certSubmitted: string | null = null;
  certError: string | null = null;
  submittingCertificate = false;

  private readonly destroy$ = new Subject<void>();

  constructor(public authService: AuthService, private apiService: ApiService) {}

  ngOnInit(): void {
    this.load();
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  get role(): 'admin' | 'teacher' | 'student' | null {
    return this.authService.role;
  }

  get username(): string {
    return this.authService.currentUser?.username || 'Utilisateur';
  }

  get initials(): string {
    return this.username.slice(0, 2).toUpperCase();
  }

  get rolesLabel(): string {
    const roles = this.authService.currentUser?.roles ?? [];
    return roles.length > 0 ? roles.join(' · ') : this.authService.roleLabel;
  }

  scrollToDocuments(): void {
    document.getElementById('mes-documents')?.scrollIntoView({ behavior: 'smooth' });
  }

  openCertPreview(cert: OfficialCertificateRequest): void {
    if (!this.isCertApproved(cert)) {
      return;
    }
    this.selectedCert = cert;
  }

  getCertDecision(cert: OfficialCertificateRequest): 'APPROVED' | 'REJECTED' | 'PENDING' {
    try {
      const map = JSON.parse(localStorage.getItem('educampus_cert_decisions') || '{}');
      return map[cert.referenceNumber || cert.id] || 'PENDING';
    } catch {
      return 'PENDING';
    }
  }

  isCertApproved(cert: OfficialCertificateRequest): boolean {
    return this.getCertDecision(cert) === 'APPROVED';
  }

  isCertRejected(cert: OfficialCertificateRequest): boolean {
    return this.getCertDecision(cert) === 'REJECTED';
  }

  certStatusLabel(cert: OfficialCertificateRequest): string {
    const d = this.getCertDecision(cert);
    if (d === 'APPROVED') return 'Validée';
    if (d === 'REJECTED') return 'Refusée';
    return 'En attente Admin';
  }

  closeCertPreview(): void {
    this.selectedCert = null;
  }

  printCert(): void {
    window.print();
  }

  get isSelectedCertTranscript(): boolean {
    const t = (this.selectedCert?.documentType || '').toLowerCase();
    return t.includes('relevé') || t.includes('releve') || t.includes('transcript');
  }

  get isSelectedCertSuccess(): boolean {
    const t = (this.selectedCert?.documentType || '').toLowerCase();
    return t.includes('réussite') || t.includes('reussite') || t.includes('diplôme') || t.includes('diplome');
  }

  get myAverage(): number | null {
    if (!this.grades.length) return null;
    const sum = this.grades.reduce((acc, g) => acc + Number(g.finalScore ?? 0), 0);
    return Math.round((sum / this.grades.length) * 100) / 100;
  }

  get myFormattedLevel(): string {
    const n = Number(this.myStudentProfile?.level);
    if (!Number.isFinite(n) || n <= 0) return '—';
    return n === 1 ? '1ère Année Ingénieur' : `${n}ème Année Ingénieur`;
  }

  get myDisplayName(): string {
    if (this.myStudentProfile) {
      const full = `${this.myStudentProfile.firstName || ''} ${this.myStudentProfile.lastName || ''}`.trim();
      if (full) return full;
    }
    return this.username;
  }

  get todayFormatted(): string {
    return new Date().toLocaleDateString('fr-FR');
  }

  load(): void {
    this.loading = true;
    this.error = null;

    // Comme pour l'académique : l'identité réelle est résolue avant de charger
    // « Mes résultats », afin de ne jamais afficher les notes des autres étudiants.
    const profile$ = this.role === 'student'
      ? this.apiService.getMyStudent().pipe(catchError(() => of(null)))
      : of(null);

    profile$.pipe(
      switchMap(profile => {
        const student: any = profile;
        this.myStudentProfile = student;
        this.myStudentId = student?.id ?? null;
        this.myStudentNumber = student?.studentNumber
          ?? this.authService.currentUser?.studentNumber ?? null;
        const studentId = this.myStudentId ?? undefined;
        return forkJoin({
          students: this.role === 'student' ? of(null) : this.apiService.getStudents().pipe(catchError(() => of(null))),
          courses: this.apiService.getCourses().pipe(catchError(() => of(null))),
          grades: this.apiService.getResults(studentId).pipe(catchError(() => of(null))),
          certificates: this.apiService.getCertificationRequests().pipe(catchError(() => of(null))),
          reservations: this.apiService.getReservations().pipe(catchError(() => of(null)))
        }).pipe(map(data => ({ ...data })));
      }),
      takeUntil(this.destroy$)
    ).subscribe(results => {
      this.loading = false;
      const relevant = this.role === 'student' ? [results.courses, results.grades] : [results.students, results.courses, results.grades];
      if (relevant.every(value => value === null)) {
        this.error = 'Impossible de charger votre espace. Vérifiez la connexion à l\'API Gateway.';
        return;
      }
      if (relevant.some(value => value === null)) {
        this.error = 'Certaines données n\'ont pas pu être chargées. Réessayez.';
      }
      this.students = this.mapStudents(results.students);
      this.courses = this.mapCourses(results.courses);
      this.grades = this.mapGrades(results.grades);
      this.certificates = this.mapCertificates(results.certificates)
        .filter(cert => this.role !== 'student'
          || !this.myStudentId
          || String(cert.studentId) === String(this.myStudentId));
      this.reservations = this.mapReservations(results.reservations);
      if (this.role === 'student' && this.myStudentId) {
        this.checkMyEligibility();
      }
    });
  }

  checkMyEligibility(): void {
    if (!this.myStudentId) {
      return;
    }
    this.eligibilityError = null;
    this.apiService.checkEligibility(this.myStudentId, '2026-2027').pipe(takeUntil(this.destroy$))
      .subscribe({
        next: response => this.eligibility = response,
        error: error => this.eligibilityError = this.readError(
          error, 'Éligibilité indisponible : service SOAP momentanément hors service.')
      });
  }

  submitMyCertificate(): void {
    if (this.submittingCertificate) return;
    if (!this.myStudentId) {
      this.certError = 'Votre dossier étudiant est indisponible. Reconnectez-vous.';
      return;
    }
    this.certError = null;
    this.certSubmitted = null;
    this.submittingCertificate = true;
    this.apiService.submitCertificationRequest(this.myStudentId, this.certType)
      .pipe(takeUntil(this.destroy$)).subscribe({
        next: response => {
          this.submittingCertificate = false;
          this.certSubmitted = `Demande ${response?.requestId ?? ''} transmise via SOAP (statut : ${response?.status ?? 'traitée'}).`;
          this.load();
        },
        error: error => {
          this.submittingCertificate = false;
          this.certError = this.readError(error, 'Impossible de transmettre la demande.');
        }
      });
  }

  private readError(error: any, fallback: string): string {
    return error?.error?.message || error?.message || fallback;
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
      matricule: st.studentNumber || `ETU-${st.id ?? ''}`,
      cin: st.studentNumber || '',
      firstName: st.firstName || '',
      lastName: st.lastName || '',
      email: st.email || '',
      phone: st.phone || '',
      branch: st.program || 'Non renseignée',
      level: String(st.level ?? ''),
      status: 'Inscrit',
      gpa: 0,
      creditsAcquired: 0,
      eligibilityStatus: 'VALIDE',
      photoUrl: ''
    }));
  }

  private mapCourses(response: unknown): Course[] {
    return this.list(response).map((c: any) => ({
      id: String(c.id ?? ''),
      code: c.code || '—',
      title: c.title || c.name || c.code || 'Cours',
      name: c.title || c.name || c.code || 'Cours',
      credits: Number(c.credits ?? 0),
      semester: c.semester || '—',
      teacher: c.instructor || c.teacher || 'Équipe pédagogique',
      professor: c.instructor || c.teacher || 'Équipe pédagogique',
      room: c.room || c.location || '—',
      department: c.department || '',
      enrolledCount: Number(c.enrolledCount ?? 0),
      maxCapacity: Number(c.capacity ?? c.maxCapacity ?? 0),
      description: c.description || '',
      scheduleTime: c.scheduleTime || c.schedule || ''
    }));
  }

  private mapGrades(response: unknown): GradeRecord[] {
    return this.list(response).map((r: any) => {
      const score = Number(r.grade ?? 0);
      const mapped: any = {
        id: String(r.id ?? ''),
        studentName: r.studentName || 'Étudiant',
        matricule: r.matricule || r.studentNumber || '',
        courseCode: `EXAM-${r.examId ?? r.id ?? ''}`,
        courseTitle: r.comment || r.courseTitle || `Évaluation (${r.source || 'AUTO'})`,
        examScore: score,
        dsScore: 0,
        finalScore: score,
        session: r.sessionType || 'Principale',
        status: score >= 10 ? 'Admis' : 'Rattrapage'
      };
      return mapped as GradeRecord;
    });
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
    return this.list(response).map((r: any) => {
      const mapped: any = {
        id: String(r.id ?? ''),
        referenceNumber: r.referenceNumber || String(r.requestId ?? r.id ?? ''),
        studentId: String(r.studentId ?? ''),
        studentName: r.studentName || 'Étudiant',
        studentCin: r.studentCin || '',
        matricule: r.matricule || r.studentNumber || '',
        branch: r.branch || r.program || '',
        level: String(r.level ?? ''),
        documentType: r.documentType || this.certificationTypeLabel(r.certificationType),
        dateRequested: r.dateRequested || r.createdAt || '',
        status: r.status || 'EN ATTENTE',
        academicYear: r.academicYear || '2026-2027',
        deliveryFormat: r.deliveryFormat || 'PDF Officiel avec Signature & Cachet',
        qrVerificationUrl: r.qrVerificationUrl || ''
      };
      return mapped as OfficialCertificateRequest;
    });
  }

  private mapReservations(response: unknown): RoomReservation[] {
    return this.list(response).map((r: any) => {
      const mapped: any = {
        id: String(r.id ?? ''),
        roomId: String(r.roomId ?? ''),
        roomName: r.roomName || r.room || `Salle ${r.roomId ?? ''}`,
        bookedBy: r.bookedBy || r.etudiantId || '—',
        role: r.role || 'Enseignant',
        purpose: r.purpose || r.examenSessionId || 'Réservation',
        date: r.date || String(r.startTime || '').slice(0, 10) || '',
        startTime: r.startTime || '',
        endTime: r.endTime || '',
        status: r.status || 'CONFIRME'
      };
      return mapped as RoomReservation;
    });
  }
}

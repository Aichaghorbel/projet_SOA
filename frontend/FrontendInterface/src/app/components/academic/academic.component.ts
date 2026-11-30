import { Component, OnDestroy, OnInit } from '@angular/core';
import { forkJoin, of, Subject } from 'rxjs';
import { catchError, map, switchMap, takeUntil } from 'rxjs/operators';
import { ApiService } from '../../core/services/api.service';
import { AuthService } from '../../core/services/auth.service';
import { Student, Course, TimetableEntry, GradeRecord } from '../../core/models';

const DAYS = ['Lundi', 'Mardi', 'Mercredi', 'Jeudi', 'Vendredi'] as const;

@Component({
  selector: 'app-academic',
  templateUrl: './academic.component.html',
  styleUrls: ['./academic.component.css']
})
export class AcademicComponent implements OnInit, OnDestroy {
  activeTab: 'students' | 'courses' | 'timetable' | 'grades' = 'students';

  students: Student[] = [];
  courses: Course[] = [];
  timetable: TimetableEntry[] = [];
  grades: GradeRecord[] = [];
  myEnrollments: any[] = [];
  myStudentId: number | null = null;
  myStudentNumber: string | null = null;

  loading = false;
  error: string | null = null;

  studentSearch = '';
  selectedBranch = 'ALL';
  selectedDay = 'ALL';
  selectedGroup = 'ALL';

  showAddStudentModal = false;
  selectedStudentForDetail: Student | null = null;
  notificationMessage: string | null = null;

  newStudentData: Partial<Student> = {
    matricule: '', firstName: '', lastName: '', cin: '', email: '', phone: '',
    branch: 'Génie Informatique (GI)', level: '3ème Année Ingénieur'
  };

  /** Une seule écriture à la fois : évite les doubles inscriptions / suppressions. */
  savingStudent = false;
  savingCourse = false;
  deletingCourseId: number | null = null;
  enrollmentCourseBusyId: number | null = null;
  allEnrollments: any[] = [];
  selectedCourseForEnrolledStudents: Course | null = null;

  showCourseModal = false;
  editingCourseId: number | null = null;
  newCourseData: {
    code: string; title: string; description: string; credits: number;
    semester: string; teacherName: string; capacity: number;
  } = {
    code: '', title: '', description: '', credits: 3,
    semester: 'S1', teacherName: '', capacity: 30
  };

  private readonly destroy$ = new Subject<void>();

  constructor(private apiService: ApiService, public authService: AuthService) {}

  ngOnInit(): void {
    if (this.isStudent) {
      this.activeTab = 'courses';
    }
    this.loadAcademicData();
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  get isStudent(): boolean {
    return this.authService.role === 'student';
  }

  get canManageStudents(): boolean {
    return this.authService.hasRole('ADMIN');
  }

  get canManageCourses(): boolean {
    return this.authService.hasRole('ADMIN', 'TEACHER');
  }

  loadAcademicData(): void {
    this.loading = true;
    this.error = null;

    // Le profil est chargé EN PRIMER : les résultats et les inscriptions de
    // l'étudiant doivent être filtrés avec son id réel dès le premier appel,
    // sinon « Mes résultats » affichait les notes de tous les étudiants.
    const profile$ = this.isStudent
      ? this.apiService.getMyStudent().pipe(catchError(() => of(null)))
      : of(null);

    profile$.pipe(
      switchMap(profile => {
        const student: any = profile;
        this.myStudentId = student?.id ?? null;
        this.myStudentNumber = student?.studentNumber
          ?? this.authService.currentUser?.studentNumber ?? null;
        const studentId = this.myStudentId ?? undefined;
        return forkJoin({
          students: this.isStudent ? of(null) : this.apiService.getStudents().pipe(catchError(() => of(null))),
          courses: this.apiService.getCourses().pipe(catchError(() => of(null))),
          results: this.apiService.getResults(studentId).pipe(catchError(() => of(null))),
          myEnrollments: this.isStudent
            ? this.apiService.getEnrollments(studentId).pipe(catchError(() => of(null)))
            : of(null),
          allEnrollments: !this.isStudent
            ? this.apiService.getEnrollments().pipe(catchError(() => of(null)))
            : of(null)
        }).pipe(map(data => ({ ...data })));
      }),
      takeUntil(this.destroy$)
    ).subscribe(results => {
      this.loading = false;
      const relevant = this.isStudent ? [results.courses, results.results] : [results.students, results.courses, results.results];
      const failures = relevant.filter(value => value === null).length;
      if (failures === relevant.length) {
        this.error = 'Données académiques indisponibles : vérifiez la connexion au gateway.';
      } else if (failures > 0) {
        this.error = 'Certaines données académiques n\'ont pas pu être chargées.';
      }

      this.myEnrollments = this.list(results.myEnrollments);
      this.allEnrollments = this.list(results.allEnrollments);
      this.students = this.mapStudents(results.students);
      this.courses = this.mapCourses(results.courses);
      this.grades = this.mapGrades(results.results);
      this.timetable = this.buildTimetable(this.courses);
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
      matricule: st.studentNumber || '—',
      cin: st.studentNumber || '—',
      firstName: st.firstName || '',
      lastName: st.lastName || '',
      email: st.email || '',
      phone: st.phone || '—',
      branch: st.program || 'Non renseignée',
      level: st.level ? `${st.level}ème Année Ingénieur` : '—',
      status: 'Inscrit',
      gpa: Number(st.gpa ?? 0),
      creditsAcquired: Number(st.creditsAcquired ?? 0),
      eligibilityStatus: 'VALIDE',
      photoUrl: ''
    }));
  }

  private mapCourses(response: unknown): Course[] {
    const enrolledCourseIds = new Set(this.myEnrollments.map(e => Number(e.courseId)));
    const scheduleMap = JSON.parse(localStorage.getItem('educampus_course_schedules') || '{}');

    return this.list(response).map((c: any) => {
      const courseId = Number(c.id);
      const actualCount = this.allEnrollments.filter(e => Number(e.courseId) === courseId).length;
      const scheduledInfo = scheduleMap[c.code];

      return {
        id: String(c.id ?? ''),
        code: c.code || '—',
        title: c.title || c.name || c.code || 'Cours',
        name: c.title || c.name || c.code || 'Cours',
        credits: Number(c.credits ?? 0),
        semester: c.semester || 'S1',
        teacher: c.teacherName || c.instructor || c.teacher || 'Équipe Pédagogique',
        professor: c.teacherName || c.instructor || c.teacher || 'Équipe Pédagogique',
        room: scheduledInfo?.room || c.room || c.location || 'Salle TBD',
        department: c.department || 'Génie Informatique',
        enrolledCount: actualCount > 0 ? actualCount : Number(c.enrolledCount ?? 0),
        maxCapacity: Number(c.capacity ?? c.maxCapacity ?? 0),
        isEnrolled: enrolledCourseIds.has(courseId),
        description: c.description || '',
        scheduleTime: scheduledInfo?.scheduleTime || c.scheduleTime || c.schedule || 'Non planifié'
      };
    });
  }

  private mapGrades(response: unknown): GradeRecord[] {
    return this.list(response).map((r: any) => {
      const score = Number(r.grade ?? 0);
      return {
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
      } as GradeRecord;
    });
  }

  private buildTimetable(courses: Course[]): TimetableEntry[] {
    const scheduleMap = JSON.parse(localStorage.getItem('educampus_course_schedules') || '{}');

    return courses.map(course => {
      const scheduledInfo = scheduleMap[course.code];
      const schedule = scheduledInfo?.scheduleTime || course.scheduleTime || course.schedule || '';
      const day = scheduledInfo?.day || DAYS.find(value => schedule.toLowerCase().includes(value.toLowerCase())) || 'Non planifié';

      return {
        id: course.id,
        day: day as TimetableEntry['day'],
        timeSlot: schedule || '—',
        courseCode: course.code,
        courseTitle: course.title || course.name || course.code,
        teacher: course.teacher || course.professor || 'Équipe Pédagogique',
        room: scheduledInfo?.room || course.room || 'Salle TBD',
        group: course.semester || 'Tous les groupes',
        type: 'Cours' as const,
        color: '#114388'
      };
    });
  }

  get filteredStudents(): Student[] {
    return this.students.filter(student => {
      const matchSearch = this.studentSearch === '' ||
        `${student.firstName} ${student.lastName}`.toLowerCase().includes(this.studentSearch.toLowerCase()) ||
        student.matricule.toLowerCase().includes(this.studentSearch.toLowerCase()) ||
        student.cin.includes(this.studentSearch);
      const matchBranch = this.selectedBranch === 'ALL' || student.branch.includes(this.selectedBranch);
      return matchSearch && matchBranch;
    });
  }

  get filteredTimetable(): TimetableEntry[] {
    return this.timetable.filter(item => {
      const matchDay = this.selectedDay === 'ALL' || item.day === this.selectedDay;
      const matchGroup = this.selectedGroup === 'ALL' ||
        item.group.includes(this.selectedGroup) || item.group.includes('Tous');
      return matchDay && matchGroup;
    });
  }

  /** Inscription réelle de l'étudiant connecté ( identité depuis le JWT ). */
  toggleEnroll(courseId: string): void {
    if (!this.isStudent) {
      this.showToast('Seul un étudiant peut s\'inscrire à un cours.')
      return;
    }
    if (!this.myStudentId) {
      this.showToast('Votre dossier étudiant est indisponible : reconnectez-vous.');
      return;
    }
    if (this.enrollmentCourseBusyId !== null) {
      return;
    }
    const numericCourseId = Number(courseId);
    this.enrollmentCourseBusyId = numericCourseId;
    const done = () => { this.enrollmentCourseBusyId = null; };
    const existing = this.myEnrollments.find(e => Number(e.courseId) === numericCourseId);
    if (existing && existing.status !== 'CANCELLED') {
      this.apiService.deleteEnrollment(Number(existing.id)).subscribe({
        next: () => {
          done();
          this.showToast('Inscription annulée (DELETE /api/v1/enrollments/{id}).');
          this.loadAcademicData();
        },
        error: error => {
          done();
          this.showToast(this.readError(error, 'Impossible d\'annuler l\'inscription.'));
        }
      });
      return;
    }
    this.apiService.createEnrollment(this.myStudentId, numericCourseId).subscribe({
      next: () => {
        done();
        this.showToast('Inscription enregistrée dans Academic Service (PostgreSQL).');
        this.loadAcademicData();
      },
      error: error => {
        done();
        this.showToast(this.readError(error, 'Impossible d\'enregistrer l\'inscription.'));
      }
    });
  }

  enrollmentStatus(courseId: string): string {
    const enrollment = this.myEnrollments.find(e => Number(e.courseId) === Number(courseId));
    return enrollment?.status || '';
  }

  // ---------- Gestion des cours (enseignant / administrateur) ----------

  openAddStudent(): void {
    this.showAddStudentModal = true;
  }

  closeAddStudent(): void {
    this.showAddStudentModal = false;
  }

  saveStudent(): void {
    if (this.savingStudent) return;
    const d = this.newStudentData;
    const studentNumber = (d.matricule || '').trim().toUpperCase();
    if (!d.firstName || !d.lastName) {
      this.showToast('Veuillez renseigner le prénom et le nom de l\'étudiant.');
      return;
    }
    if (!/^[A-Za-z0-9-]{4,20}$/.test(studentNumber)) {
      this.showToast('Numéro étudiant invalide : 4 à 20 lettres, chiffres ou tirets.');
      return;
    }
    const email = (d.email || '').trim();
    if (!email) {
      this.showToast('L\'email universitaire est obligatoire (aucune adresse inventée).');
      return;
    }
    const phone = (d.phone || '').trim();
    if (phone && !/^\+?[0-9 ]{8,20}$/.test(phone)) {
      this.showToast('Téléphone invalide (8 à 20 chiffres, + autorisé au début).');
      return;
    }
    const level = Number.parseInt(String(d.level ?? ''), 10);
    const payload = {
      studentNumber,
      firstName: d.firstName,
      lastName: d.lastName,
      email,
      phone: phone || undefined,
      program: d.branch,
      level: Number.isFinite(level) && level >= 1 && level <= 5 ? level : 3
    };
    this.savingStudent = true;
    this.apiService.createStudent(payload).subscribe({
      next: () => {
        this.savingStudent = false;
        this.showToast('Étudiant inscrit via Academic Service (PostgreSQL).');
        this.newStudentData = {
          matricule: '', firstName: '', lastName: '', cin: '', email: '', phone: '',
          branch: 'Génie Informatique (GI)', level: '3ème Année Ingénieur'
        };
        this.showAddStudentModal = false;
        this.loadAcademicData();
      },
      error: error => {
        this.savingStudent = false;
        this.showToast(this.readError(error, 'Impossible d\'inscrire l\'étudiant.'));
      }
    });
  }

  openCourseModal(course?: Course): void {
    this.editingCourseId = course ? Number(course.id) : null;
    this.newCourseData = course ? {
      code: course.code,
      title: course.title || course.name || '',
      description: course.description || '',
      credits: course.credits,
      semester: course.semester,
      teacherName: course.teacher || '',
      capacity: course.maxCapacity || 30
    } : {
      code: '', title: '', description: '', credits: 3,
      semester: 'S1', teacherName: '', capacity: 30
    };
    this.showCourseModal = true;
  }

  closeCourseModal(): void {
    this.showCourseModal = false;
    this.editingCourseId = null;
  }

  saveCourse(): void {
    if (this.savingCourse) return;
    const code = (this.newCourseData.code || '').trim().toUpperCase();
    const title = (this.newCourseData.title || '').trim();
    this.newCourseData.code = code;
    this.newCourseData.title = title;

    if (!code || !title) {
      this.showToast('Veuillez renseigner le code et le titre du cours.');
      return;
    }
    if (!/^[A-Za-z0-9_-]{2,20}$/.test(code)) {
      this.showToast('Code invalide (ex: PRO101, ALG-101, DB201).');
      return;
    }
    this.savingCourse = true;
    const call = this.editingCourseId
      ? this.apiService.updateCourse(this.editingCourseId, this.newCourseData)
      : this.apiService.createCourse(this.newCourseData);
    call.subscribe({
      next: () => {
        this.savingCourse = false;
        this.showToast(this.editingCourseId
          ? 'Cours modifié via REST /api/v1/courses.'
          : 'Cours créé via REST /api/v1/courses.');
        this.closeCourseModal();
        this.loadAcademicData();
      },
      error: error => {
        this.savingCourse = false;
        this.showToast(this.readError(error, 'Impossible d\'enregistrer le cours.'));
      }
    });
  }

  deleteCourse(course: Course): void {
    if (this.deletingCourseId !== null) return;
    this.deletingCourseId = Number(course.id);
    this.apiService.deleteCourse(this.deletingCourseId).subscribe({
      next: () => {
        this.deletingCourseId = null;
        this.showToast('Cours supprimé (REST DELETE).');
        this.loadAcademicData();
      },
      error: error => {
        this.deletingCourseId = null;
        this.showToast(this.readError(error, 'Impossible de supprimer le cours.'));
      }
    });
  }

  /** Helper template : Angular ne connaît pas le global Number. */
  asNumber(value: unknown): number {
    const parsed = Number(value);
    return Number.isFinite(parsed) ? parsed : 0;
  }

  viewStudent(student: Student): void {
    this.selectedStudentForDetail = student;
  }

  closeStudentDetail(): void {
    this.selectedStudentForDetail = null;
  }

  getEnrolledStudentsForCourse(courseId: string): Student[] {
    const cId = Number(courseId);
    const studentIds = new Set(
      this.allEnrollments
        .filter(e => Number(e.courseId) === cId)
        .map(e => String(e.studentId))
    );
    return this.students.filter(s => studentIds.has(String(s.id)));
  }

  openCourseStudents(course: Course): void {
    this.selectedCourseForEnrolledStudents = course;
  }

  closeCourseStudents(): void {
    this.selectedCourseForEnrolledStudents = null;
  }

  private readError(error: any, fallback: string): string {
    return error?.error?.message || error?.message || fallback;
  }

  showToast(message: string): void {
    this.notificationMessage = message;
    setTimeout(() => {
      this.notificationMessage = null;
    }, 3500);
  }
}

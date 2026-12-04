import { Component, OnDestroy, OnInit } from '@angular/core';
import { forkJoin, of } from 'rxjs';
import { catchError } from 'rxjs/operators';
import { ApiService } from '../../core/services/api.service';
import { AuthService } from '../../core/services/auth.service';
import { Room, RoomReservation, Exam, ExamQuestion, ExamSubmissionResult } from '../../core/models';

@Component({
  selector: 'app-smart-space',
  templateUrl: './smart-space.component.html',
  styleUrls: ['./smart-space.component.css']
})
export class SmartSpaceComponent implements OnInit, OnDestroy {
  activeTab: 'rooms' | 'exams' | 'prepare' | 'live-exam' | 'results' = 'rooms';

  rooms: Room[] = [];
  reservations: RoomReservation[] = [];
  exams: Exam[] = [];
  questions: ExamQuestion[] = [];
  sessions: any[] = [];
  courses: any[] = [];
  students: any[] = [];

  loadingRooms = false;
  loadingReservations = false;
  loadingQuestions = false;
  roomsError: string | null = null;
  reservationsError: string | null = null;
  questionsError: string | null = null;
  examSubmitError: string | null = null;

  selectedRoomType = 'ALL';
  selectedEquipment = 'ALL';

  showBookingModal = false;
  selectedRoomForBooking: Room | null = null;
  bookingForm = {
    purpose: '',
    courseCode: '',
    dayOfWeek: 'Lundi' as 'Lundi' | 'Mardi' | 'Mercredi' | 'Jeudi' | 'Vendredi' | 'Samedi',
    startTime: '14:00',
    endTime: '16:00',
    bookedBy: '',
    role: 'Enseignant' as 'Enseignant' | 'Administration' | 'Club Étudiant'
  };

  /** Gestion CRUD des salles (Admin uniquement). */
  showRoomModal = false;
  editingRoomId: number | null = null;
  savingRoom = false;
  deletingRoomId: number | null = null;
  roomForm = {
    name: '',
    capacity: 30,
    location: ''
  };

  /** Identité réelle : numéro étudiant du JWT -> /students/me. */
  selectedExamId: number | null = null;
  selectedSessionId: number | null = null;
  myStudentId: number | null = null;
  myStudentNumber: string | null = null;

  userAnswers: { [questionId: number]: number } = {};
  optionIdsByQuestion: { [questionId: number]: number[] } = {};
  currentQuestionIndex = 0;
  examSubmitted = false;
  examResult: ExamSubmissionResult | null = null;
  liveProgressMessage: string | null = null;

  /** Le chrono est calculé à partir de endsAt (serveur), jamais décrémenté localement. */
  examDeadline: string | null = null;
  remainingMs = 0;
  examTimerMinutes = 0;
  examTimerSeconds = 0;
  examExpired = false;
  timerInterval: any = null;

  /** Préparation d'examen par un enseignant (REST academic + gRPC SmartSpace). */
  examForm: {
    courseId: number | null; title: string; examDate: string;
    durationMin: number; roomId: number | null; maxGrade: number;
  } = {
      courseId: null, title: '', examDate: new Date().toISOString().slice(0, 10),
      durationMin: 60, roomId: null, maxGrade: 20
    };

  questionForm: {
    examId: number | null; questionNumber: number; type: 'MCQ' | 'SHORT_ANSWER';
    text: string; maxPoints: number; optionA: string; optionB: string; optionC: string;
    optionD: string; correctLetter: string; referenceAnswer: string;
  } = {
      examId: null, questionNumber: 1, type: 'MCQ', text: '', maxPoints: 2,
      optionA: '', optionB: '', optionC: '', optionD: '', correctLetter: 'A', referenceAnswer: ''
    };

  sessionForm: {
    examId: number | null; studentId: number | null; roomId: number | null;
    maxScore: number; durationMin: number;
  } = {
      examId: null, studentId: null, roomId: null, maxScore: 10, durationMin: 60
    };

  toastMessage: string | null = null;

  /** Garde les actions d'écriture contre les doubles-clics (400/409 répétés). */
  openingSessionId: number | null = null;
  savingExam = false;
  savingQuestion = false;
  savingSession = false;
  booking = false;
  deletingExamId: number | null = null;
  sessionsLoading = false;
  sessionsError: string | null = null;

  constructor(private apiService: ApiService, public authService: AuthService) { }

  ngOnInit(): void {
    if (this.isStudent) {
      this.activeTab = 'exams';
    } else {
      this.activeTab = 'rooms';
      this.loadRooms();
      this.loadReservations();
    }
    this.bookingForm.bookedBy = this.authService.currentUser?.username || '';
    if (this.canAccessExams) {
      this.loadExams();
      this.loadCoursesAndStudents();
      if (this.isStudent) {
        // Le profil étudiant est la source de vérité de l'identité (claim JWT -> /me).
        this.apiService.getMyStudent().pipe(catchError(() => of(null))).subscribe(profile => {
          this.myStudentId = profile?.id ?? null;
          this.myStudentNumber = profile?.studentNumber ?? this.authService.currentUser?.studentNumber ?? null;
          this.loadSessions();
        });
      } else {
        this.loadSessions();
      }
    } else {
      this.loadCoursesAndStudents();
    }
  }

  ngOnDestroy(): void {
    this.stopTimer();
  }

  get username(): string {
    return this.authService.currentUser?.username || 'Étudiant';
  }

  get isStudent(): boolean {
    return this.authService.role === 'student';
  }

  get isAdmin(): boolean {
    return this.authService.role === 'admin';
  }

  get isTeacher(): boolean {
    return this.authService.role === 'teacher';
  }

  get canPrepareExams(): boolean {
    return this.isTeacher;
  }

  get canAccessExams(): boolean {
    return !this.isAdmin;
  }

  isRoomReserved(roomId: string): boolean {
    return this.reservations.some(r => String(r.roomId) === String(roomId));
  }

  openAddRoom(): void {
    this.editingRoomId = null;
    this.roomForm = { name: '', capacity: 30, location: '' };
    this.showRoomModal = true;
  }

  openEditRoom(room: Room): void {
    this.editingRoomId = Number(room.id);
    this.roomForm = {
      name: room.name || '',
      capacity: Number(room.capacity || 30),
      location: room.floor || ''
    };
    this.showRoomModal = true;
  }

  closeRoomModal(): void {
    this.showRoomModal = false;
    this.editingRoomId = null;
  }

  saveRoom(): void {
    const name = this.roomForm.name.trim();
    const location = this.roomForm.location.trim();
    const capacity = Number(this.roomForm.capacity);
    if (!name) {
      this.showToast('Veuillez saisir le nom de la salle.');
      return;
    }
    if (!capacity || capacity < 1) {
      this.showToast('La capacité doit être supérieure à 0.');
      return;
    }
    this.savingRoom = true;
    const payload = { name, capacity, location: location || 'Campus IIT' };
    const req$ = this.editingRoomId
      ? this.apiService.updateRoom(this.editingRoomId, payload)
      : this.apiService.createRoom(payload);

    req$.subscribe({
      next: () => {
        this.savingRoom = false;
        this.showToast(this.editingRoomId ? `Salle "${name}" modifiée.` : `Salle "${name}" ajoutée.`);
        this.closeRoomModal();
        this.loadRooms();
      },
      error: err => {
        this.savingRoom = false;
        this.showToast(err?.error?.message || 'Erreur lors de l\'enregistrement de la salle.');
      }
    });
  }

  deleteRoom(room: Room): void {
    if (this.isRoomReserved(room.id)) {
      this.showToast(`Impossible de supprimer "${room.name}" : cette salle est actuellement réservée.`);
      return;
    }
    const id = Number(room.id);
    if (!id || this.deletingRoomId === id) {
      return;
    }
    if (!confirm(`Supprimer définitivement la salle "${room.name}" ?`)) {
      return;
    }
    this.deletingRoomId = id;
    this.apiService.deleteRoom(id).subscribe({
      next: () => {
        this.deletingRoomId = null;
        this.showToast(`Salle "${room.name}" supprimée.`);
        this.loadRooms();
      },
      error: err => {
        this.deletingRoomId = null;
        this.showToast(err?.error?.message || 'Impossible de supprimer cette salle.');
      }
    });
  }

  get selectedExam(): Exam | undefined {
    return this.exams.find(exam => Number(exam.id) === this.selectedExamId);
  }

  /** Sessions réellement ouvertes par un enseignant et encore dans le délai. */
  get openSessions(): any[] {
    return this.sessions.filter(session => this.isOpenSession(session));
  }

  get sessionsToOpen(): any[] {
    return this.sessions.filter(session => session.status === 'NOT_STARTED');
  }

  openSessionForExam(examId: number): any | undefined {
    return this.openSessions.find(session => Number(session.examId) === examId);
  }

  isOpenSession(session: any): boolean {
    if (!session || session.status !== 'IN_PROGRESS' || !session.endsAt) {
      return false;
    }
    const deadline = new Date(session.endsAt).getTime();
    return Number.isFinite(deadline) && deadline > Date.now();
  }

  loadRooms(): void {
    this.loadingRooms = true;
    this.roomsError = null;
    this.apiService.getRooms().subscribe({
      next: liveRooms => {
        this.loadingRooms = false;
        this.rooms = (Array.isArray(liveRooms) ? liveRooms : []).map((room: any) => ({
          id: String(room.id ?? ''),
          code: room.code || `RM-${room.id ?? ''}`,
          name: room.name || `Salle ${room.code ?? room.id ?? ''}`,
          // Le contrat gRPC Room n'expose pas de type : on ne l'invente pas.
          type: room.type || 'Non renseigné',
          capacity: Number(room.capacity ?? 0),
          floor: room.location || (room.building ? `${room.building} · Ét. ${room.floor ?? 0}` : 'Campus IIT'),
          equipment: room.equipments
            ? String(room.equipments).split(',').map(value => value.trim()) : [],
          status: room.active === false || room.isActive === false || room.available === false
            ? 'OCCUPE' : 'DISPONIBLE'
        }));
      },
      error: error => {
        this.loadingRooms = false;
        this.roomsError = this.readError(error, 'Impossible de charger les salles.');
      }
    });
  }

  loadReservations(): void {
    this.loadingReservations = true;
    this.reservationsError = null;
    this.apiService.getReservations().subscribe({
      next: items => {
        this.loadingReservations = false;
        this.reservations = items.map((item: any) => ({
          id: String(item.id ?? ''),
          roomId: String(item.roomId ?? ''),
          roomName: item.roomName || item.room || `Salle ${item.roomId ?? ''}`,
          bookedBy: item.bookedBy || item.etudiantId || '—',
          role: item.role || 'Enseignant',
          purpose: item.purpose || item.examenSessionId || 'Réservation',
          date: item.date || String(item.startTime || '').slice(0, 10),
          startTime: item.startTime || '',
          endTime: item.endTime || '',
          status: item.status || 'CONFIRME'
        }));
      },
      error: error => {
        this.loadingReservations = false;
        this.reservationsError = this.readError(error, 'Impossible de charger les réservations.');
      }
    });
  }

  /** Définitions d'examen : REST Academic Service (table exams). */
  loadExams(): void {
    this.apiService.getAcademicExams().pipe(catchError(() => of([]))).subscribe(items => {
      this.exams = items.map((item: any) => ({
        id: String(item.id ?? ''),
        code: `EX-${item.id ?? ''}`,
        title: item.title || 'Examen',
        courseCode: String(item.courseId ?? ''),
        date: item.examDate || '',
        startTime: '—',
        durationMinutes: Number(item.durationMin ?? 0),
        room: item.roomId ? `Salle ${item.roomId}` : 'Salle TBD',
        supervisor: 'Enseignant responsable',
        totalQuestions: 0,
        status: 'A_VENIR' as const,
        maxScore: Number(item.maxGrade ?? 20)
      }));
      if (!this.selectedExamId && this.exams.length > 0) {
        this.selectedExamId = Number(this.exams[0].id);
      }
      if (this.canPrepareExams && this.selectedExamId && this.questions.length === 0) {
        this.loadQuestions(this.selectedExamId);
      }
    });
  }

  loadSessions(): void {
    const filters = this.isStudent && this.myStudentId ? { studentId: this.myStudentId } : {};
    this.sessionsLoading = true;
    this.sessionsError = null;
    this.apiService.getExamSessions(filters).subscribe({
      next: items => {
        this.sessionsLoading = false;
        this.sessions = items || [];
      },
      error: error => {
        this.sessionsLoading = false;
        this.sessions = [];
        this.sessionsError = this.readError(error, 'Impossible de charger les sessions.');
      }
    });
  }

  loadCoursesAndStudents(): void {
    if (this.isStudent) {
      this.apiService.getCourses().pipe(catchError(() => of(null))).subscribe(courses => {
        this.courses = courses?.content || (Array.isArray(courses) ? courses : []);
      });
      return;
    }
    forkJoin({
      courses: this.apiService.getCourses().pipe(catchError(() => of(null))),
      students: this.apiService.getStudents().pipe(catchError(() => of(null)))
    }).subscribe(({ courses, students }) => {
      this.courses = courses?.content || (Array.isArray(courses) ? courses : []);
      this.students = students?.content || (Array.isArray(students) ? students : []);
      if (!this.examForm.courseId && this.courses.length) {
        this.examForm.courseId = Number(this.courses[0].id);
      }
      if (!this.sessionForm.studentId && this.students.length) {
        this.sessionForm.studentId = Number(this.students[0].id);
      }
    });
  }

  loadQuestions(examId: number): void {
    this.loadingQuestions = true;
    this.questionsError = null;
    this.apiService.getExamQuestions(examId).subscribe({
      next: liveQuestions => {
        this.loadingQuestions = false;
        const allQuestions = Array.isArray(liveQuestions) ? liveQuestions : [];
        // Propose toujours le prochain numéro libre : évite le 400 métier
        // « questionNumber already exists » quand on ajoute plusieurs questions.
        const maxNumber = allQuestions.reduce(
          (max: number, question: any) => Math.max(max, Number(question.questionNumber) || 0), 0);
        this.questionForm.questionNumber = maxNumber + 1;
        const mcqQuestions = allQuestions
          .filter((question: any) => Array.isArray(question.options) && question.options.length > 0);
        this.optionIdsByQuestion = {};
        this.questions = mcqQuestions.map((question: any, index: number) => {
          this.optionIdsByQuestion[question.id] = question.options.map((option: any) => Number(option.id));
          const correctIndex = Math.max(0, question.options.findIndex((option: any) => option.isCorrect === true));
          return {
            id: Number(question.id),
            text: question.text || '',
            options: question.options.map((option: any) =>
              `${option.optionLetter || '?'}. ${option.optionText || ''}`),
            correctAnswer: correctIndex,
            theme: `Question ${index + 1} · ${question.type || 'MCQ'}`,
            explanation: `Correction automatique SmartSpace (${question.maxPoints ?? 5} pts)`,
            maxPoints: Number(question.maxPoints ?? 0)
          };
        });
        if (this.currentQuestionIndex >= this.questions.length) {
          this.currentQuestionIndex = 0;
        }
      },
      error: error => {
        this.loadingQuestions = false;
        this.questions = [];
        this.questionsError = this.readError(error,
          `Aucune question publiée pour l'examen ${examId}. Préparez-les dans l'onglet « Préparer ».`);
      }
    });
  }

  selectExam(examId: number): void {
    this.selectedExamId = examId;
    this.userAnswers = {};
    this.currentQuestionIndex = 0;
    this.examSubmitted = false;
    this.examResult = null;
    this.examSubmitError = null;
    this.stopTimer();
    this.selectedSessionId = null;
    if (this.isStudent) {
      const open = this.openSessionForExam(examId);
      if (open) {
        this.selectedSessionId = Number(open.id);
        this.startTimer(open.endsAt);
      } else {
        this.showToast('Aucune session ouverte pour cet examen : attendez que l\'enseignant l\'ouvre.');
      }
    }
    this.loadQuestions(examId);
  }

  get filteredRooms(): Room[] {
    return this.rooms.filter(room => {
      const matchType = this.selectedRoomType === 'ALL' || room.type === this.selectedRoomType;
      const matchEquipment = this.selectedEquipment === 'ALL' ||
        room.equipment.some(equipment => equipment.includes(this.selectedEquipment));
      return matchType && matchEquipment;
    });
  }

  openBooking(room: Room): void {
    this.selectedRoomForBooking = room;
    if (this.courses.length && !this.bookingForm.courseCode) {
      this.bookingForm.courseCode = this.courses[0].code;
    }
    this.showBookingModal = true;
  }

  closeBooking(): void {
    this.showBookingModal = false;
    this.selectedRoomForBooking = null;
  }

  confirmBooking(): void {
    if (this.booking || !this.selectedRoomForBooking) return;
    const room = this.selectedRoomForBooking;
    const roomId = Number(room.id);
    if (!Number.isFinite(roomId) || roomId <= 0) {
      this.showToast('Salle invalide : rechargez la liste des salles.');
      return;
    }

    const selectedCourse = this.courses.find(c => c.code === this.bookingForm.courseCode);
    const courseTitle = selectedCourse ? (selectedCourse.title || selectedCourse.name || selectedCourse.code) : '';
    const purposeText = this.bookingForm.courseCode
      ? `${this.bookingForm.courseCode} - ${courseTitle || this.bookingForm.purpose || 'Cours'} (${this.bookingForm.dayOfWeek})`
      : (this.bookingForm.purpose || 'Réservation de salle');

    const today = new Date().toISOString().slice(0, 10);
    this.booking = true;
    this.apiService.createReservation({
      roomId,
      etudiantId: this.bookingForm.bookedBy,
      startTime: `${today}T${this.bookingForm.startTime}:00`,
      endTime: `${today}T${this.bookingForm.endTime}:00`,
      examenSessionId: this.selectedSessionId ? String(this.selectedSessionId) : ''
    }).subscribe({
      next: () => {
        this.booking = false;
        // Enregistrer la planification de cours associée à la salle
        if (this.bookingForm.courseCode) {
          const scheduleMap = JSON.parse(localStorage.getItem('educampus_course_schedules') || '{}');
          scheduleMap[this.bookingForm.courseCode] = {
            room: room.name || `Salle ${room.code}`,
            scheduleTime: `${this.bookingForm.dayOfWeek} ${this.bookingForm.startTime} - ${this.bookingForm.endTime}`,
            day: this.bookingForm.dayOfWeek
          };
          localStorage.setItem('educampus_course_schedules', JSON.stringify(scheduleMap));
        }

        this.rooms = this.rooms.map(item => item.id === room.id
          ? { ...item, status: 'OCCUPE', currentBooking: `${purposeText} - ${this.bookingForm.bookedBy}` }
          : item);
        this.showToast(`La salle ${room.name} a été réservée et planifiée pour ${this.bookingForm.courseCode || 'le cours'}.`);
        this.closeBooking();
        this.loadReservations();
      },
      error: error => {
        this.booking = false;
        this.showToast(this.readError(error, 'Impossible de réserver cette salle.'));
      }
    });
  }

  /**
   * L'étudiant ne crée PAS sa session : il ouvre une session préparée puis
   * ouverte par l'enseignant, avec une échéance calculée côté serveur.
   */
  startExamSession(): void {
    if (!this.isStudent) {
      this.showToast('La préparation et l\'ouverture des sessions sont réservées aux enseignants.');
      return;
    }
    if (!this.myStudentId) {
      this.showToast('Votre dossier étudiant est indisponible : reconnectez-vous.');
      return;
    }
    const session = this.sessions.find(item => Number(item.id) === this.selectedSessionId
      && this.isOpenSession(item)) || this.openSessions[0];
    if (!session) {
      this.showToast('Aucune session ouverte pour vous. L\'enseignant doit d\'abord préparer les questions puis ouvrir la session.');
      return;
    }

    this.selectedSessionId = Number(session.id);
    this.selectedExamId = Number(session.examId);
    this.userAnswers = {};
    this.optionIdsByQuestion = {};
    this.currentQuestionIndex = 0;
    this.examSubmitted = false;
    this.examResult = null;
    this.examSubmitError = null;
    this.examExpired = false;
    this.liveProgressMessage = null;
    this.activeTab = 'live-exam';
    this.loadQuestions(this.selectedExamId);
    this.startTimer(session.endsAt);
    this.showToast(`Session #${session.id} ouverte — ${session.durationMin || 60} min autorisées.`);
  }

  selectSession(sessionId: number): void {
    this.selectedSessionId = sessionId;
    const session = this.sessions.find(s => Number(s.id) === sessionId);
    if (session) {
      this.selectedExamId = Number(session.examId);
      this.loadQuestions(this.selectedExamId);
      if (this.isOpenSession(session)) {
        this.startTimer(session.endsAt);
      } else {
        this.stopTimer();
      }
    }
    this.showToast(`Session #${sessionId} sélectionnée.`);
  }

  selectAnswer(questionId: number, optionIndex: number): void {
    this.userAnswers[questionId] = optionIndex;
  }

  nextQuestion(): void {
    if (this.currentQuestionIndex < this.questions.length - 1) this.currentQuestionIndex++;
  }

  prevQuestion(): void {
    if (this.currentQuestionIndex > 0) this.currentQuestionIndex--;
  }

  /** Soumission réelle : la gateway vérifie le rôle, SmartSpace vérifie l'échéance. */
  submitExamNow(forced = false): void {
    if (!this.isStudent) {
      this.showToast('Seul l\'étudiant concerné peut soumettre cette épreuve.');
      return;
    }
    if (this.examSubmitted) {
      this.showToast('Cette épreuve a déjà été soumise : une seconde tentative serait refusée par le serveur.');
      return;
    }
    if (this.questions.length === 0) {
      this.showToast('Aucune question disponible : examen impossible.');
      return;
    }
    if (!this.selectedExamId || !this.selectedSessionId || !this.myStudentId) {
      this.showToast('Session invalide : choisissez une session ouverte.');
      return;
    }
    if (!forced && this.examExpired) {
      this.showToast('Le délai est écoulé : la soumission sera refusée par le serveur.');
      return;
    }
    if (!forced && Object.keys(this.userAnswers).length < this.questions.length &&
      !confirm('Vous n\'avez pas répondu à toutes les questions. Valider quand même ?')) {
      return;
    }

    this.stopTimer();
    this.examSubmitted = true;
    this.activeTab = 'results';
    this.examSubmitError = null;
    this.liveProgressMessage = 'Correction en streaming gRPC/SSE en cours...';

    const answers = Object.entries(this.userAnswers)
      .map(([questionId, optionIndex]) => {
        const numericQuestionId = Number(questionId);
        const optionIds = this.optionIdsByQuestion[numericQuestionId];
        const optionId = optionIds && optionIds[Number(optionIndex)]
          ? optionIds[Number(optionIndex)] : null;
        return optionId === null
          ? null
          : { questionId: numericQuestionId, selectedOptionId: optionId, textResponse: null };
      })
      .filter(answer => answer !== null) as Array<{
        questionId: number; selectedOptionId: number; textResponse: string | null;
      }>;

    this.apiService.streamSubmitExam(
      this.selectedSessionId, this.myStudentId, this.selectedExamId, answers
    ).subscribe({
      next: message => {
        if (message.event === 'progress') {
          this.liveProgressMessage = `Question ${message.data.questionNumber ?? ''} corrigée · Score ${message.data.pointsEarned ?? ''}`;
        } else if (message.event === 'completed') {
          const result = message.data;
          const maxScore = Number(result.maxScore ?? 0);
          const totalScore = Number(result.totalScore ?? 0);
          const percentage = maxScore > 0 ? Math.round((totalScore / maxScore) * 100) : 0;
          this.examResult = {
            examId: String(this.selectedExamId),
            examTitle: this.selectedExam?.title || 'Examen',
            studentName: this.myStudentNumber || this.username,
            matricule: this.myStudentNumber || this.username,
            totalQuestions: this.questions.length,
            correctAnswers: Math.round((totalScore / Math.max(1, maxScore)) * this.questions.length),
            score: Math.round((percentage / 100) * 20 * 10) / 10,
            percentage,
            status: result.passed ? 'Réussi' : 'Échoué',
            submittedAt: new Date().toLocaleTimeString('fr-FR')
          };
          this.liveProgressMessage = null;
          this.showToast(`Épreuve corrigée via gRPC + Kafka ! Note : ${totalScore}/${maxScore} (${result.grade})`);
          this.loadSessions();
          setTimeout(() => this.apiService.triggerNotificationsRefresh(), 800);
        }
      },
      error: error => {
        this.liveProgressMessage = null;
        // Ne jamais afficher « non soumis » comme certain : le serveur a pu
        // enregistrer la copie avant que le flux SSE ne tombe en panne.
        const detail = this.readError(error, 'la correction est momentanément indisponible.');
        this.examSubmitError = `Soumission non confirmée : ${detail}. Vérifiez vos résultats ou contactez l'enseignant avant toute nouvelle tentative.`;
        this.showToast(this.examSubmitError);
        this.loadSessions();
      }
    });
  }

  // ---------- Préparation (enseignant / admin) ----------

  saveAcademicExam(): void {
    if (this.savingExam) return;
    if (!this.examForm.courseId || !this.examForm.title.trim()) {
      this.showToast('Choisissez un cours et renseignez un titre.');
      return;
    }
    this.savingExam = true;
    this.apiService.createAcademicExam(this.examForm).subscribe({
      next: () => {
        this.savingExam = false;
        this.showToast('Examen créé via REST Academic Service.');
        this.examForm.title = '';
        this.loadExams();
      },
      error: error => {
        this.savingExam = false;
        this.showToast(this.readError(error, 'Impossible de créer l\'examen.'));
      }
    });
  }

  deleteAcademicExam(id: string): void {
    if (this.deletingExamId !== null) return;
    this.deletingExamId = Number(id);
    this.apiService.deleteAcademicExam(this.deletingExamId).subscribe({
      next: () => {
        this.deletingExamId = null;
        this.showToast('Définition d\'examen supprimée (REST DELETE).');
        this.loadExams();
      },
      error: error => {
        this.deletingExamId = null;
        this.showToast(this.readError(error, 'Impossible de supprimer l\'examen.'));
      }
    });
  }

  saveQuestion(): void {
    if (this.savingQuestion) return;
    const f = this.questionForm;
    if (!f.examId) {
      this.showToast('Choisissez d\'abord un examen.');
      return;
    }
    if (!f.text.trim()) {
      this.showToast('Saisissez un énoncé de question.');
      return;
    }
    if (!Number.isFinite(Number(f.maxPoints)) || Number(f.maxPoints) <= 0) {
      this.showToast('Le barème doit être strictement positif.');
      return;
    }
    const letters = ['A', 'B', 'C', 'D'] as const;
    const texts = [f.optionA, f.optionB, f.optionC, f.optionD];
    const options = f.type === 'MCQ'
      ? letters.map((letter, i) => ({
        optionLetter: letter,
        optionText: texts[i] || '',
        isCorrect: letter === f.correctLetter
      })).filter(option => option.optionText.trim().length > 0)
      : [];
    if (f.type === 'MCQ') {
      if (options.length < 2) {
        this.showToast('Une question QCM nécessite au moins deux propositions (A et B).');
        return;
      }
      if (!options.some(option => option.isCorrect)) {
        this.showToast('Sélectionnez la bonne réponse.');
        return;
      }
    } else if (!f.referenceAnswer.trim()) {
      this.showToast('Saisissez la réponse de référence.');
      return;
    }

    const payload = {
      examId: f.examId,
      questionNumber: f.questionNumber,
      type: f.type,
      text: f.text.trim(),
      maxPoints: Number(f.maxPoints),
      options,
      referenceAnswers: f.type === 'SHORT_ANSWER' && f.referenceAnswer.trim()
        ? [f.referenceAnswer.trim()] : []
    };
    this.savingQuestion = true;
    this.apiService.createExamQuestion(payload).subscribe({
      next: () => {
        this.savingQuestion = false;
        this.showToast(`Question n°${f.questionNumber} enregistrée dans SmartSpace (gRPC).`);
        f.text = ''; f.optionA = ''; f.optionB = ''; f.optionC = ''; f.optionD = '';
        f.referenceAnswer = '';
        this.loadQuestions(f.examId!);
      },
      error: error => {
        this.savingQuestion = false;
        this.showToast(this.readError(error, 'Impossible d\'enregistrer la question.'));
      }
    });
  }

  saveSession(): void {
    if (this.savingSession) return;
    if (!this.sessionForm.examId || !this.sessionForm.studentId) {
      this.showToast('Choisissez un examen et un étudiant.');
      return;
    }
    this.savingSession = true;
    this.apiService.createExamSession(this.sessionForm as any).subscribe({
      next: session => {
        this.savingSession = false;
        this.showToast(`Session #${session.id} créée. Ouvrez-la pour notifier l'étudiant.`);
        this.loadSessions();
      },
      error: error => {
        this.savingSession = false;
        this.showToast(this.readError(error, 'Impossible de créer la session.'));
      }
    });
  }

  /**
   * Ouvre une session préparée : Kafka -> notification étudiant + chrono serveur.
   * Le serveur refuse d'ouvrir un examen sans question (409 métier) : on vérifie
   * donc côté UI avant d'émettre la requête, et on désactive le boutant pendant
   * l'appel pour éviter les doubles-clics sur le bouton.
   */
  openSession(session: any): void {
    const sessionId = Number(session.id);
    const examId = Number(session.examId);
    if (!this.canPrepareExams || session.status !== 'NOT_STARTED') {
      this.showToast('Cette session ne peut plus être ouverte.');
      this.loadSessions();
      return;
    }
    if (this.openingSessionId !== null) {
      return;
    }
    this.openingSessionId = sessionId;

    this.apiService.getExamQuestions(examId).subscribe({
      next: questions => {
        if (!Array.isArray(questions) || questions.length === 0) {
          this.openingSessionId = null;
          this.selectedExamId = examId;
          this.activeTab = 'prepare';
          this.loadQuestions(examId);
          this.showToast(`Session #${sessionId} : ajoutez d'abord des questions à l'examen ${examId}.`);
          return;
        }
        this.apiService.openExamSession(sessionId, Number(session.durationMin) || 0).subscribe({
          next: opened => {
            this.openingSessionId = null;
            this.showToast(`Session #${opened.id} ouverte : fin prévue ${opened.endsAt}. Notification Kafka envoyée.`);
            this.loadSessions();
          },
          error: error => {
            this.openingSessionId = null;
            this.showToast(this.readError(error, 'Impossible d\'ouvrir la session.'));
            this.loadSessions();
          }
        });
      },
      error: error => {
        this.openingSessionId = null;
        this.showToast(this.readError(error, 'Impossible de vérifier les questions de l\'examen.'));
      }
    });
  }

  /** Recalcule le temps restant à partir de l'échéance serveur (jamais de décrément local). */
  startTimer(endsAt: string | null | undefined): void {
    this.stopTimer();
    if (!endsAt) {
      this.examDeadline = null;
      return;
    }
    this.examDeadline = endsAt;
    this.examExpired = false;
    this.updateRemaining();
    this.timerInterval = setInterval(() => {
      this.updateRemaining();
      if (this.remainingMs <= 0 && !this.examExpired) {
        this.examExpired = true;
        this.examSubmitError = 'Le temps imparti est écoulé : le serveur refusera toute soumission tardive.';
        this.showToast('Temps écoulé — soumission automatique pour vérification serveur.');
        this.submitExamNow(true);
      }
    }, 1000);
  }

  private updateRemaining(): void {
    const deadline = this.examDeadline ? new Date(this.examDeadline).getTime() : NaN;
    this.remainingMs = Number.isFinite(deadline) ? Math.max(0, deadline - Date.now()) : 0;
    this.examTimerMinutes = Math.floor(this.remainingMs / 60000);
    this.examTimerSeconds = Math.floor((this.remainingMs % 60000) / 1000);
  }

  stopTimer(): void {
    if (this.timerInterval) {
      clearInterval(this.timerInterval);
      this.timerInterval = null;
    }
  }

  /** Helper template : Angular ne connaît pas le global Number. */
  asNumber(value: unknown): number {
    const parsed = Number(value);
    return Number.isFinite(parsed) ? parsed : 0;
  }

  roomNumber(id: string): number {
    return this.asNumber(String(id).replace(/\D/g, ''));
  }

  formatDeadline(value: string | null | undefined): string {
    if (!value) return '—';
    const date = new Date(value);
    return Number.isFinite(date.getTime()) ? date.toLocaleString('fr-FR') : String(value);
  }

  /** Libellés lisibles pour les cartes de session (IDs réels, pas de mock). */
  sessionExamTitle(session: any): string {
    const exam = this.exams.find(item => Number(item.id) === Number(session.examId));
    return exam?.title || `Examen #${session.examId}`;
  }

  sessionStudentLabel(session: any): string {
    const student = this.students.find(item => Number(item.id) === Number(session.studentId));
    if (!student) return `Étudiant #${session.studentId}`;
    return `${student.firstName || ''} ${student.lastName || ''}`.trim() || student.studentNumber;
  }

  sessionStatusLabel(session: any): string {
    if (this.isOpenSession(session)) return 'OUVERTE';
    if (session.status === 'IN_PROGRESS') return 'ÉCHUE';
    return session.status || '—';
  }

  private readError(error: any, fallback: string): string {
    return error?.error?.message || error?.message || fallback;
  }

  showToast(message: string): void {
    this.toastMessage = message;
    setTimeout(() => { this.toastMessage = null; }, 3500);
  }
}

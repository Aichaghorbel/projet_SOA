import { Injectable, NgZone } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { BehaviorSubject, Observable } from 'rxjs';
import { map } from 'rxjs/operators';
import { AuthService } from './auth.service';

export interface NotificationItem {
  id: string;
  studentId: number;
  examSessionId: number;
  examId: number;
  grade: string;
  totalScore: number;
  maxScore: number;
  passed: boolean;
  message: string;
  receivedAt: string;
  type?: 'GRADED' | 'SESSION_OPENED';
}

export interface AnalyticsSummary {
  totalSubmissions: number;
  passedCount: number;
  failedCount: number;
  passRatePercent: number;
  averageScorePercent: number;
  highestScorePercent: number;
  lowestScorePercent: number;
  gradeDistribution: Record<string, number>;
  perExam: Array<{
    examId: number;
    submissions: number;
    passedCount: number;
    averageScorePercent: number;
    passRatePercent: number;
  }>;
  lastUpdatedAt: string;
}

export interface AuthResponse {
  accessToken: string;
  tokenType: string;
  expiresIn: number;
  roles: string[];
}

export interface ExamAnswer {
  questionId: number;
  selectedOptionId?: number | null;
  textResponse?: string | null;
}

export interface ReservationPayload {
  roomId: number;
  etudiantId: string;
  startTime: string;
  endTime: string;
  examenSessionId: string;
}

/**
 * Client HTTP unique de l'API Gateway. Aucune donnée simulée, aucun identifiant
 * codé en dur : le JWT est fourni par AuthService et posé par AuthInterceptor.
 */
@Injectable({
  providedIn: 'root'
})
export class ApiService {
  readonly gatewayUrl = 'http://localhost:8085';

  private readonly notificationsRefreshSubject = new BehaviorSubject<void>(undefined);
  readonly notificationsRefresh$ = this.notificationsRefreshSubject.asObservable();

  constructor(private http: HttpClient, private authService: AuthService, private zone: NgZone) { }

  triggerNotificationsRefresh(): void {
    this.notificationsRefreshSubject.next();
  }

  /** Normalise les réponses pageables ou tableaux renvoyées par les microservices. */
  private toArray<T>(response: unknown): T[] {
    if (Array.isArray(response)) {
      return response as T[];
    }
    if (response && typeof response === 'object') {
      const candidate = response as { content?: unknown; data?: unknown };
      if (Array.isArray(candidate.content)) {
        return candidate.content as T[];
      }
      if (Array.isArray(candidate.data)) {
        return candidate.data as T[];
      }
    }
    return [];
  }

  /** Connexion SSE avec le JWT transmis en query param (EventSource). */
  private stream<T>(path: string, eventName: string): Observable<T> {
    return new Observable<T>(observer => {
      const token = this.authService.token;
      if (!token) {
        observer.error(new Error('Session expirée, veuillez vous reconnecter.'));
        return;
      }
      const separator = path.includes('?') ? '&' : '?';
      const url = `${this.gatewayUrl}${path}${separator}token=${encodeURIComponent(token)}`;
      const source = new EventSource(url);

      source.addEventListener(eventName, (event: Event) => {
        this.zone.run(() => {
          try {
            observer.next(JSON.parse((event as MessageEvent).data) as T);
          } catch {
            observer.error(new Error('Données temps réel invalides.'));
            source.close();
          }
        });
      });

      source.onerror = () => {
        this.zone.run(() => {
          observer.error(new Error('Connexion temps réel interrompue.'));
          source.close();
        });
      };

      return () => source.close();
    });
  }

  // =========================================================================
  // Notification Service (Kafka Consumer -> REST + SSE)
  // =========================================================================

  getNotifications(limit = 20): Observable<NotificationItem[]> {
    return this.http.get<NotificationItem[]>(`${this.gatewayUrl}/api/notifications?limit=${limit}`);
  }

  streamNotifications(): Observable<NotificationItem> {
    return this.stream<NotificationItem>('/api/notifications/stream', 'notification');
  }

  // =========================================================================
  // Academic Service (PostgreSQL + SOAP University Admin)
  // =========================================================================

  /** Profil étudiant du JWT courant (identité injectée par la gateway). */
  getMyStudent(): Observable<any> {
    return this.http.get<any>(`${this.gatewayUrl}/api/v1/students/me`);
  }

  getStudents(): Observable<any> {
    return this.http.get<any>(`${this.gatewayUrl}/api/v1/students?page=0&size=50`);
  }

  createStudent(payload: {
    studentNumber: string;
    firstName: string;
    lastName: string;
    email: string;
    phone?: string;
    program?: string;
    level: number;
  }): Observable<any> {
    return this.http.post<any>(`${this.gatewayUrl}/api/v1/students`, payload);
  }

  /** Crée un compte dans auth-service sans remplacer le JWT de l'admin courant. */
  registerUserAccount(username: string, password: string, roles: string[] = ['STUDENT']): Observable<any> {
    return this.http.post<any>(`${this.gatewayUrl}/auth/register`, { username, password, roles });
  }

  deleteStudent(id: number): Observable<void> {
    return this.http.delete<void>(`${this.gatewayUrl}/api/v1/students/${id}`);
  }

  getCourses(): Observable<any> {
    return this.http.get<any>(`${this.gatewayUrl}/api/v1/courses?page=0&size=50`);
  }

  createCourse(payload: {
    code: string; title: string; description?: string; credits: number;
    semester: string; teacherName?: string; capacity?: number;
  }): Observable<any> {
    return this.http.post<any>(`${this.gatewayUrl}/api/v1/courses`, payload);
  }

  updateCourse(id: number, payload: any): Observable<any> {
    return this.http.put<any>(`${this.gatewayUrl}/api/v1/courses/${id}`, payload);
  }

  deleteCourse(id: number): Observable<any> {
    return this.http.delete<any>(`${this.gatewayUrl}/api/v1/courses/${id}`);
  }

  getResults(studentId?: number): Observable<any> {
    const query = studentId ? `?studentId=${studentId}&page=0&size=50` : '?page=0&size=50';
    return this.http.get<any>(`${this.gatewayUrl}/api/v1/results${query}`);
  }

  getEnrollments(studentId?: number): Observable<any[]> {
    const query = studentId ? `?studentId=${studentId}&size=100` : '?size=100';
    return this.http.get<unknown>(`${this.gatewayUrl}/api/v1/enrollments${query}`).pipe(
      map(response => this.toArray<any>(response))
    );
  }

  createEnrollment(studentId: number, courseId: number, academicYear = '2026-2027'): Observable<any> {
    return this.http.post<any>(`${this.gatewayUrl}/api/v1/enrollments`, { studentId, courseId, academicYear });
  }

  updateEnrollmentStatus(id: number, status: string): Observable<any> {
    return this.http.patch<any>(`${this.gatewayUrl}/api/v1/enrollments/${id}`, { status });
  }

  deleteEnrollment(id: number): Observable<any> {
    return this.http.delete<any>(`${this.gatewayUrl}/api/v1/enrollments/${id}`);
  }

  createResult(payload: {
    enrollmentId: number; examId: number; grade: number;
    sessionType: 'NORMAL' | 'RATTRAPAGE'; status?: 'DRAFT' | 'PUBLISHED'; comment?: string;
  }): Observable<any> {
    return this.http.post<any>(`${this.gatewayUrl}/api/v1/results`, payload);
  }

  deleteResult(id: number): Observable<any> {
    return this.http.delete<any>(`${this.gatewayUrl}/api/v1/results/${id}`);
  }

  // =========================================================================
  // Exam definitions (REST / academic-service) — préparation par l'enseignant
  // =========================================================================

  getAcademicExams(): Observable<any[]> {
    return this.http.get<unknown>(`${this.gatewayUrl}/api/v1/academic/exams`).pipe(
      map(response => this.toArray<any>(response))
    );
  }

  createAcademicExam(payload: any): Observable<any> {
    return this.http.post<any>(`${this.gatewayUrl}/api/v1/academic/exams`, payload);
  }

  updateAcademicExam(id: number, payload: any): Observable<any> {
    return this.http.put<any>(`${this.gatewayUrl}/api/v1/academic/exams/${id}`, payload);
  }

  deleteAcademicExam(id: number): Observable<any> {
    return this.http.delete<any>(`${this.gatewayUrl}/api/v1/academic/exams/${id}`);
  }

  // =========================================================================
  // Sessions et questions d'examen (SmartSpace — persistance gRPC)
  // =========================================================================

  getExamSessions(filters: { studentId?: number; examId?: number } = {}): Observable<any[]> {
    const params: string[] = [];
    if (filters.studentId) params.push(`studentId=${filters.studentId}`);
    if (filters.examId) params.push(`examId=${filters.examId}`);
    const query = params.length ? `?${params.join('&')}` : '';
    return this.http.get<unknown>(`${this.gatewayUrl}/api/v1/exams/sessions${query}`).pipe(
      map(response => this.toArray<any>(response))
    );
  }

  createExamSession(payload: {
    examId: number; studentId: number; roomId?: number | null; maxScore: number;
  }): Observable<any> {
    return this.http.post<any>(`${this.gatewayUrl}/api/v1/exams/sessions`, payload);
  }

  /** L'enseignant ouvre la session : le serveur calcule l'échéance et publie Kafka. */
  openExamSession(sessionId: number, durationMin?: number): Observable<any> {
    return this.http.post<any>(
      `${this.gatewayUrl}/api/v1/exams/sessions/${sessionId}/open`,
      durationMin && durationMin > 0 ? { durationMin } : {}
    );
  }

  createExamQuestion(payload: any): Observable<any> {
    return this.http.post<any>(`${this.gatewayUrl}/api/v1/exams/questions`, payload);
  }

  updateExamQuestion(questionId: number, payload: any): Observable<any> {
    return this.http.put<any>(`${this.gatewayUrl}/api/v1/exams/questions/${questionId}`, payload);
  }

  deleteExamQuestion(questionId: number): Observable<any> {
    return this.http.delete<any>(`${this.gatewayUrl}/api/v1/exams/questions/${questionId}`);
  }

  checkEligibility(studentId: number, academicYear?: string): Observable<any> {
    const query = academicYear ? `?academicYear=${encodeURIComponent(academicYear)}` : '';
    return this.http.get<any>(`${this.gatewayUrl}/api/v1/certification-requests/eligibility/${studentId}${query}`);
  }

  submitCertificationRequest(studentId: number, certificationType: string): Observable<any> {
    return this.http.post<any>(
      `${this.gatewayUrl}/api/v1/certification-requests`,
      { studentId, certificationType }
    );
  }

  getCertificationRequests(): Observable<any[]> {
    return this.http.get<unknown>(`${this.gatewayUrl}/api/v1/certification-requests`).pipe(
      map(response => this.toArray<any>(response))
    );
  }

  // =========================================================================
  // Analytics Service (Kafka Consumer -> REST + SSE)
  // =========================================================================

  getAnalyticsSummary(): Observable<AnalyticsSummary> {
    return this.http.get<AnalyticsSummary>(`${this.gatewayUrl}/api/analytics/summary`);
  }

  streamAnalytics(): Observable<AnalyticsSummary> {
    return this.stream<AnalyticsSummary>('/api/analytics/stream', 'analytics');
  }

  // =========================================================================
  // Smart Space & Exam Service (gRPC + REST Facade -> Kafka Producer)
  // =========================================================================

  getRooms(): Observable<any[]> {
    return this.http.get<any[]>(`${this.gatewayUrl}/api/rooms`);
  }

  createRoom(payload: { name: string; capacity: number; location: string }): Observable<any> {
    return this.http.post<any>(`${this.gatewayUrl}/api/rooms`, payload);
  }

  updateRoom(id: number, payload: { name: string; capacity: number; location: string }): Observable<any> {
    return this.http.put<any>(`${this.gatewayUrl}/api/rooms/${id}`, payload);
  }

  deleteRoom(id: number): Observable<void> {
    return this.http.delete<void>(`${this.gatewayUrl}/api/rooms/${id}`);
  }

  getReservations(): Observable<any[]> {
    return this.http.get<unknown>(`${this.gatewayUrl}/api/reservations`)
      .pipe(map(response => this.toArray<any>(response)));
  }

  getExamQuestions(examId: number): Observable<any[]> {
    return this.http.get<any[]>(`${this.gatewayUrl}/api/v1/exams/${examId}/questions`);
  }

  createReservation(payload: ReservationPayload): Observable<any> {
    return this.http.post<any>(`${this.gatewayUrl}/api/reservations`, payload);
  }

  submitExam(
    sessionId: number,
    studentId: number,
    examId: number,
    answers: ExamAnswer[]
  ): Observable<any> {
    return this.http.post<any>(
      `${this.gatewayUrl}/api/v1/exams/sessions/${sessionId}/submit?studentId=${studentId}&examId=${examId}`,
      answers
    );
  }

  /** Correction en streaming : la progression est renvoyée par le service SmartSpace. */
  streamSubmitExam(
    sessionId: number,
    studentId: number,
    examId: number,
    answers: ExamAnswer[]
  ): Observable<{ event: 'progress' | 'completed'; data: any }> {
    return new Observable(observer => {
      const token = this.authService.token;
      if (!token) {
        observer.error(new Error('Session expirée, veuillez vous reconnecter.'));
        return;
      }
      const controller = new AbortController();

      const readStream = async (): Promise<void> => {
        try {
          const response = await fetch(
            `${this.gatewayUrl}/api/v1/exams/sessions/${sessionId}/stream-submit?studentId=${studentId}&examId=${examId}&token=${encodeURIComponent(token)}`,
            {
              method: 'POST',
              headers: {
                Authorization: `Bearer ${token}`,
                'Content-Type': 'application/json',
                Accept: 'text/event-stream'
              },
              body: JSON.stringify(answers),
              signal: controller.signal
            }
          );
          if (!response.ok || !response.body) {
            throw new Error(`HTTP ${response.status}`);
          }
          const reader = response.body.getReader();
          const decoder = new TextDecoder();
          let buffer = '';
          let currentEvent: 'progress' | 'completed' | 'error' = 'progress';

          while (true) {
            const { value, done } = await reader.read();
            if (done) {
              break;
            }
            buffer += decoder.decode(value, { stream: true });
            const lines = buffer.split(/\r?\n/);
            buffer = lines.pop() || '';
            for (const line of lines) {
              if (line.startsWith('event:')) {
                const name = line.slice(6).trim();
                if (name === 'progress' || name === 'completed' || name === 'error') {
                  currentEvent = name;
                }
              } else if (line.startsWith('data:')) {
                const raw = line.slice(5).trim();
                if (raw) {
                  let payload: any;
                  try {
                    payload = JSON.parse(raw);
                  } catch {
                    observer.error(new Error('Réponse SSE invalide.'));
                    return;
                  }
                  if (currentEvent === 'error') {
                    observer.error(new Error(payload?.message || 'Erreur lors de la correction.'));
                    return;
                  }
                  observer.next({ event: currentEvent, data: payload });
                }
              }
            }
          }
          observer.complete();
        } catch (error) {
          if (!controller.signal.aborted) {
            observer.error(error);
          }
        }
      };

      void readStream();
      return () => controller.abort();
    });
  }
}

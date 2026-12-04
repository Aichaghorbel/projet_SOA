import { Component, OnDestroy, OnInit } from '@angular/core';
import { BehaviorSubject, EMPTY, forkJoin, of, retry, Subject, timer } from 'rxjs';
import { catchError, switchMap, takeUntil } from 'rxjs/operators';
import { ApiService, AnalyticsSummary, NotificationItem } from '../../core/services/api.service';
import { AuthService } from '../../core/services/auth.service';
import { Student, Course, Room } from '../../core/models';

interface RecentActivity {
  time: string;
  title: string;
  description: string;
  icon: string;
  colorClass: string;
}

@Component({
  selector: 'app-dashboard',
  templateUrl: './dashboard.component.html',
  styleUrls: ['./dashboard.component.css']
})
export class DashboardComponent implements OnInit, OnDestroy {
  students: Student[] = [];
  courses: Course[] = [];
  rooms: Room[] = [];
  recentActivities: RecentActivity[] = [];

  analytics: AnalyticsSummary = {
    totalSubmissions: 0,
    passedCount: 0,
    failedCount: 0,
    passRatePercent: 0,
    averageScorePercent: 0,
    highestScorePercent: 0,
    lowestScorePercent: 0,
    gradeDistribution: {},
    perExam: [],
    lastUpdatedAt: ''
  };

  loading = false;
  error: string | null = null;
  kafkaError: string | null = null;
  liveEventCount = 0;
  lastKafkaUpdate: string | null = null;

  myStudentId: number | null = null;
  myStudentNumber: string | null = null;
  myEnrollments: any[] = [];

  private readonly destroy$ = new Subject<void>();
  private readonly reconnect$ = new BehaviorSubject<void>(undefined);
  private readonly seenNotificationIds = new Set<string>();

  constructor(private apiService: ApiService, public authService: AuthService) { }

  get isStudent(): boolean {
    return this.authService.role === 'student';
  }

  get canManageAdmin(): boolean {
    return this.authService.hasRole('ADMIN');
  }

  ngOnInit(): void {
    this.load();
    this.subscribeKafkaStreams();
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
    this.reconnect$.complete();
  }

  get availableRoomsCount(): number {
    return this.rooms.filter(room => room.status === 'DISPONIBLE').length;
  }

  retry(): void {
    this.kafkaError = null;
    this.load();
    this.reconnect$.next();
  }

  load(): void {
    this.loading = true;
    this.error = null;

    if (this.isStudent) {
      this.apiService.getMyStudent().pipe(catchError(() => of(null))).subscribe(profile => {
        this.myStudentId = profile?.id ?? null;
        this.myStudentNumber = profile?.studentNumber ?? this.authService.currentUser?.studentNumber ?? null;
        const studentId = this.myStudentId ?? undefined;

        forkJoin({
          courses: this.apiService.getCourses().pipe(catchError(() => of(null))),
          myEnrollments: this.apiService.getEnrollments(studentId).pipe(catchError(() => of(null))),
          rooms: this.apiService.getRooms().pipe(catchError(() => of(null))),
          notifications: this.apiService.getNotifications(50).pipe(catchError(() => of(null))),
          analytics: this.apiService.getAnalyticsSummary().pipe(catchError(() => of(null)))
        }).pipe(takeUntil(this.destroy$)).subscribe(results => {
          this.loading = false;
          if (results.courses === null && results.rooms === null) {
            this.error = 'Tableau de bord indisponible : vérifiez la connexion au gateway.';
          }
          this.courses = this.mapCourses(results.courses);
          this.myEnrollments = this.list(results.myEnrollments);
          this.rooms = this.mapRooms(results.rooms);
          this.applyInitialKafkaState(results.notifications, results.analytics as AnalyticsSummary | null);
        });
      });
    } else {
      forkJoin({
        students: this.apiService.getStudents().pipe(catchError(() => of(null))),
        courses: this.apiService.getCourses().pipe(catchError(() => of(null))),
        rooms: this.apiService.getRooms().pipe(catchError(() => of(null))),
        notifications: this.apiService.getNotifications(50).pipe(catchError(() => of(null))),
        analytics: this.apiService.getAnalyticsSummary().pipe(catchError(() => of(null)))
      }).pipe(takeUntil(this.destroy$)).subscribe(results => {
        this.loading = false;
        const failures = Object.values(results).filter(value => value === null).length;
        if (failures === 5) {
          this.error = 'Tableau de bord indisponible : le gateway ou les microservices ne répondent pas.';
        } else if (failures > 0) {
          this.error = 'Certaines données n\'ont pas pu être chargées. Réessayez.';
        }

        this.students = this.mapStudents(results.students);
        this.courses = this.mapCourses(results.courses);
        this.rooms = this.mapRooms(results.rooms);
        this.applyInitialKafkaState(results.notifications, results.analytics as AnalyticsSummary | null);
      });
    }
  }

  private applyInitialKafkaState(notificationsResp: unknown, analytics: AnalyticsSummary | null): void {
    const notifItems = this.list(notificationsResp) as NotificationItem[];
    this.recentActivities = this.mapActivities(notifItems.slice(0, 6));
    notifItems.forEach(n => {
      if (n.id) {
        this.seenNotificationIds.add(n.id);
      }
    });

    if (analytics) {
      this.analytics = analytics;
    }

    const totalFromKafka = Math.max(this.seenNotificationIds.size, notifItems.length, analytics?.totalSubmissions ?? 0);
    if (totalFromKafka > this.liveEventCount) {
      this.liveEventCount = totalFromKafka;
    }

    const latestTs = notifItems[0]?.receivedAt
      || ((analytics && analytics.totalSubmissions > 0) ? analytics.lastUpdatedAt : null);
    if (latestTs) {
      this.lastKafkaUpdate = new Date(latestTs).toLocaleTimeString('fr-FR');
    }
  }

  private subscribeKafkaStreams(): void {
    this.reconnect$.pipe(
      switchMap(() => this.apiService.streamNotifications().pipe(
        retry({
          delay: (error, attempt) => {
            this.kafkaError = `${this.readError(error, 'Flux notifications SSE indisponible.')} Reconnexion ${attempt} dans 15 s.`;
            return timer(15000);
          }
        }),
        catchError(error => {
          this.kafkaError = this.readError(error, 'Flux notifications SSE indisponible.');
          return EMPTY;
        })
      )),
      takeUntil(this.destroy$)
    ).subscribe(item => this.onNotification(item));

    this.reconnect$.pipe(
      switchMap(() => this.apiService.streamAnalytics().pipe(
        retry({
          delay: (error, attempt) => {
            this.kafkaError = `${this.readError(error, 'Flux analytics SSE indisponible.')} Reconnexion ${attempt} dans 15 s.`;
            return timer(15000);
          }
        }),
        catchError(error => {
          this.kafkaError = this.readError(error, 'Flux analytics SSE indisponible.');
          return EMPTY;
        })
      )),
      takeUntil(this.destroy$)
    ).subscribe(summary => {
      this.analytics = summary;
      this.kafkaError = null;
      this.lastKafkaUpdate = new Date().toLocaleTimeString('fr-FR');
    });
  }

  private onNotification(item: NotificationItem): void {
    this.kafkaError = null;
    if (!item.id || !this.seenNotificationIds.has(item.id)) {
      if (item.id) {
        this.seenNotificationIds.add(item.id);
      }
      this.liveEventCount++;
    }
    this.lastKafkaUpdate = item.receivedAt
      ? new Date(item.receivedAt).toLocaleTimeString('fr-FR')
      : new Date().toLocaleTimeString('fr-FR');
    const activity: RecentActivity = {
      time: item.receivedAt
        ? new Date(item.receivedAt).toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit' })
        : this.lastKafkaUpdate,
      title: item.message || (item.type === 'SESSION_OPENED'
        ? 'Session ouverte par l\'enseignant'
        : `Examen #${item.examId ?? ''} corrigé`),
      description: item.type === 'SESSION_OPENED'
        ? 'Notification reçue via Kafka'
        : `${item.grade ?? ''} · ${item.totalScore ?? 0}/${item.maxScore ?? 0}`,
      icon: item.type === 'SESSION_OPENED'
        ? 'fa-door-open' : (item.passed ? 'fa-circle-check' : 'fa-triangle-exclamation'),
      colorClass: item.type === 'SESSION_OPENED' || item.passed ? 'icon-green' : 'icon-gold'
    };
    this.recentActivities = [activity, ...this.recentActivities].slice(0, 6);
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

  private mapRooms(response: unknown): Room[] {
    return this.list(response).map((r: any) => ({
      id: String(r.id ?? ''),
      code: r.code || `RM-${r.id ?? ''}`,
      name: r.name || `Salle ${r.code ?? r.id ?? ''}`,
      type: r.type || 'Non renseigné',
      capacity: Number(r.capacity ?? 0),
      floor: r.location || (r.building ? `${r.building} · Ét. ${r.floor ?? 0}` : 'Campus IIT'),
      equipment: r.equipments ? String(r.equipments).split(',').map(value => value.trim()) : [],
      status: r.isActive === false || r.available === false ? 'OCCUPE' : 'DISPONIBLE'
    }));
  }

  private mapActivities(response: unknown): RecentActivity[] {
    const items = (this.list(response) as NotificationItem[]);
    return items.map(item => ({
      time: item.receivedAt
        ? new Date(item.receivedAt).toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit' })
        : '—',
      title: item.message || (item.type === 'SESSION_OPENED'
        ? 'Session ouverte par l\'enseignant'
        : `Examen #${item.examId ?? ''} corrigé`),
      description: item.type === 'SESSION_OPENED'
        ? 'Notification enregistrée par notification-service'
        : `${item.grade ?? ''} · ${item.totalScore ?? 0}/${item.maxScore ?? 0}`,
      icon: item.type === 'SESSION_OPENED'
        ? 'fa-door-open' : (item.passed ? 'fa-circle-check' : 'fa-triangle-exclamation'),
      colorClass: item.type === 'SESSION_OPENED' || item.passed ? 'icon-green' : 'icon-gold'
    }));
  }

  private readError(error: any, fallback: string): string {
    return error?.error?.message || error?.message || fallback;
  }
}

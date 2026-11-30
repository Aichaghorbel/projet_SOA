import { Component, OnDestroy, OnInit } from '@angular/core';
import { EMPTY, interval, merge, of, retry, Subject, timer } from 'rxjs';
import { catchError, startWith, switchMap, takeUntil, tap } from 'rxjs/operators';
import { ApiService, NotificationItem } from '../../core/services/api.service';
import { AuthService } from '../../core/services/auth.service';

@Component({
  selector: 'app-notifications-bell',
  templateUrl: './notifications-bell.component.html',
  styleUrls: ['./notifications-bell.component.css']
})
export class NotificationsBellComponent implements OnInit, OnDestroy {
  notifications: NotificationItem[] = [];
  isOpen = false;
  liveConnected = false;
  loading = false;
  loadError: string | null = null;
  streamError: string | null = null;
  unreadCount = 0;
  lastSeenCount = 0;

  private readonly destroy$ = new Subject<void>();
  private myStudentId: number | null = null;

  constructor(private apiService: ApiService, private authService: AuthService) {}

  ngOnInit(): void {
    // La cloche n'est montee que pour une session authentifiee (voir navbar).
    // Ce garde evite tout appel /api/notifications sans JWT → 401 en console.
    if (!this.authService.isAuthenticated) {
      return;
    }

    // Un etudiant ne doit voir que ses propres notifications (ouverture de
    // session, resultats). Enseignants et administrateurs voient tout le flux.
    if (this.authService.role === 'student') {
      this.apiService.getMyStudent().pipe(catchError(() => of(null))).subscribe(profile => {
        this.myStudentId = profile?.id ?? null;
        this.startStreams();
      });
    } else {
      this.startStreams();
    }
  }

  private startStreams(): void {
    // Initial load + periodic sync every 15s + manual refresh
    merge(
      interval(15000).pipe(startWith(0)),
      this.apiService.notificationsRefresh$
    ).pipe(
      takeUntil(this.destroy$),
      switchMap(() => {
        this.loading = true;
        return this.apiService.getNotifications(15).pipe(
          tap(() => {
            this.loading = false;
            this.loadError = null;
            // Le polling REST n'est PAS le flux Kafka : il resynchronise seulement
            // le panneau toutes les 15 s. Le témoin « live » est piloté par le SSE.
          }),
          catchError(error => {
            this.loading = false;
            this.loadError = this.readError(error, 'Impossible de charger les notifications.');
            return EMPTY;
          })
        );
      })
    ).subscribe(items => {
      this.notifications = this.visibleNotifications(items || []);
      if (!this.isOpen && this.notifications.length > this.lastSeenCount) {
        this.unreadCount = this.notifications.length - this.lastSeenCount;
      }
      this.lastSeenCount = this.notifications.length;
    });

    // Real-time SSE push from Kafka -> notification-service.
    // Une coupure ne tue plus le flux : on se réabonne automatiquement.
    this.apiService.streamNotifications().pipe(
      takeUntil(this.destroy$),
      retry({ delay: (error, attempt) => {
        this.streamError = `${this.readError(error, 'Flux SSE indisponible.')} Nouvelle tentative ${attempt} dans 10 s.`;
        this.liveConnected = false;
        return timer(10000);
      } }),
      catchError(error => {
        this.streamError = this.readError(error, 'Flux SSE indisponible.');
        this.liveConnected = false;
        return EMPTY;
      })
    ).subscribe(item => {
      this.liveConnected = true;
      this.streamError = null;
      if (this.isVisible(item) && !this.notifications.some(n => n.id === item.id)) {
        this.notifications = [item, ...this.notifications].slice(0, 15);
        this.lastSeenCount = this.notifications.length;
        if (!this.isOpen) {
          this.unreadCount++;
        }
      }
    });
  }

  toggleDropdown(): void {
    this.isOpen = !this.isOpen;
    if (this.isOpen) {
      this.unreadCount = 0;
      this.lastSeenCount = this.notifications.length;
    }
  }

  refreshNow(): void {
    this.apiService.triggerNotificationsRefresh();
  }

  closeDropdown(): void {
    this.isOpen = false;
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  private visibleNotifications(items: NotificationItem[]): NotificationItem[] {
    return items.filter(item => this.isVisible(item)).slice(0, 15);
  }

  private isVisible(item: NotificationItem): boolean {
    if (this.authService.role !== 'student') {
      return true;
    }
    // Si le profil n'a pas pu être chargé, on n'affiche rien plutôt que les
    // notifications de tous les étudiants.
    return this.myStudentId !== null && item.studentId === this.myStudentId;
  }

  private readError(error: any, fallback: string): string {
    return error?.error?.message || error?.message || fallback;
  }
}

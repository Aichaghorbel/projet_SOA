import { Component, OnDestroy, OnInit } from '@angular/core';
import { NavigationEnd, Router } from '@angular/router';
import { Subject } from 'rxjs';
import { filter, takeUntil } from 'rxjs/operators';
import { AuthService } from '../../core/services/auth.service';

@Component({
  selector: 'app-navbar',
  templateUrl: './navbar.component.html',
  styleUrls: ['./navbar.component.css']
})
export class NavbarComponent implements OnInit, OnDestroy {
  pageTitle = 'Tableau de Bord';
  currentDate = new Date().toLocaleDateString('fr-FR', {
    weekday: 'long', day: 'numeric', month: 'long', year: 'numeric'
  });

  private readonly destroy$ = new Subject<void>();

  constructor(public authService: AuthService, private router: Router) {}

  ngOnInit(): void {
    this.updateTitle(this.router.url);
    this.router.events.pipe(
      filter((event): event is NavigationEnd => event instanceof NavigationEnd),
      takeUntil(this.destroy$)
    ).subscribe(event => this.updateTitle(event.urlAfterRedirects || event.url));
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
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

  logout(): void {
    this.authService.logout();
    void this.router.navigate(['/login']);
  }

  private updateTitle(url: string): void {
    if (url.includes('academic')) {
      this.pageTitle = 'Gestion Académique & Pédagogique';
    } else if (url.includes('smart-space')) {
      this.pageTitle = 'Espaces, Salles & Examens en Ligne';
    } else if (url.includes('administration')) {
      this.pageTitle = 'Administration Universitaire & Certifications';
    } else if (url.includes('portal')) {
      this.pageTitle = 'Mon Espace Personnel';
    } else if (url.includes('architecture')) {
      this.pageTitle = 'Architecture de la Plateforme';
    } else {
      this.pageTitle = 'Tableau de Bord';
    }
  }
}

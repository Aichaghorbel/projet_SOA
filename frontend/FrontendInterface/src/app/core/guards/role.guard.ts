import { Injectable } from '@angular/core';
import { ActivatedRouteSnapshot, CanActivate, Router, RouterStateSnapshot } from '@angular/router';
import { AuthService } from '../services/auth.service';

/**
 * Garde complémentaire pour les routes réservées (ex. : administration).
 * Configuration : { path: '...', canActivate: [AuthGuard, RoleGuard], data: { roles: ['ADMIN', 'TEACHER'] } }
 */
@Injectable({
  providedIn: 'root'
})
export class RoleGuard implements CanActivate {
  constructor(private authService: AuthService, private router: Router) {}

  canActivate(route: ActivatedRouteSnapshot, _state: RouterStateSnapshot): boolean {
    const allowedRoles = (route.data['roles'] as string[] | undefined) ?? [];
    if (!this.authService.isAuthenticated) {
      void this.router.navigate(['/login']);
      return false;
    }
    if (allowedRoles.length === 0 || this.authService.hasRole(...allowedRoles)) {
      return true;
    }
    void this.router.navigate(['/dashboard']);
    return false;
  }
}

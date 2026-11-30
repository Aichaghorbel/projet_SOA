import { Injectable } from '@angular/core';
import {
  HttpErrorResponse,
  HttpEvent,
  HttpHandler,
  HttpInterceptor,
  HttpRequest
} from '@angular/common/http';
import { Router } from '@angular/router';
import { Observable, throwError } from 'rxjs';
import { catchError } from 'rxjs/operators';
import { AuthService } from '../services/auth.service';

/**
 * Ajoute le JWT à toutes les requêtes gateway (sauf /auth/).
 * Seul un 401 (token absent/invalide/expiré) ferme la session : un 403 est
 * une simple règle métier/rôle et ne doit pas déconnecter l'utilisateur.
 */
@Injectable()
export class AuthInterceptor implements HttpInterceptor {
  constructor(private authService: AuthService, private router: Router) {}

  intercept(request: HttpRequest<unknown>, next: HttpHandler): Observable<HttpEvent<unknown>> {
    const isAuthRequest = request.url.includes('/auth/');
    let authenticatedRequest = request;

    if (!isAuthRequest && this.authService.token) {
      authenticatedRequest = request.clone({
        setHeaders: { Authorization: `Bearer ${this.authService.token}` }
      });
    }

    return next.handle(authenticatedRequest).pipe(
      catchError((error: HttpErrorResponse) => {
        if (!isAuthRequest && error.status === 401) {
          this.authService.logout();
          const currentUrl = this.router.url || '/dashboard';
          const returnUrl = currentUrl.startsWith('/login') || currentUrl.startsWith('/register')
            ? '/dashboard'
            : currentUrl;
          void this.router.navigate(['/login'], { queryParams: { returnUrl } });
        }
        return throwError(() => error);
      })
    );
  }
}

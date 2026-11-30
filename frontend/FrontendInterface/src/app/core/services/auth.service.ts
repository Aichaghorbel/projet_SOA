import { Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { BehaviorSubject, Observable, throwError } from 'rxjs';
import { catchError, tap } from 'rxjs/operators';
import type { AuthResponse } from './api.service';

export const TOKEN_STORAGE_KEY = 'educampus.token';

export interface AuthUser {
  username: string;
  roles: string[];
  /** Numéro étudiant rattaché au compte (claim JWT), ou undefined pour admin/teacher. */
  studentNumber?: string;
}

interface JwtPayload {
  sub?: string;
  roles?: string | string[];
  studentNumber?: string;
  exp?: number;
}

/**
 * Authentification réelle auprès de l'API Gateway (auth-service).
 * Le JWT est persisté dans localStorage, décodé pour connaître l'utilisateur
 * et ses rôles, et vérifié à chaque restauration de session.
 */
@Injectable({
  providedIn: 'root'
})
export class AuthService {
  private readonly gatewayUrl = 'http://localhost:8085';

  private tokenValue: string | null = null;
  private userValue: AuthUser | null = null;

  private readonly currentUserSubject = new BehaviorSubject<AuthUser | null>(null);
  private readonly authenticatedSubject = new BehaviorSubject<boolean>(false);

  readonly currentUser$ = this.currentUserSubject.asObservable();
  readonly isAuthenticated$ = this.authenticatedSubject.asObservable();

  constructor(private http: HttpClient) {
    this.restoreSession();
  }

  /** JWT brut, ou null si la session n'est pas authentifiée. */
  get token(): string | null {
    return this.tokenValue;
  }

  get isAuthenticated(): boolean {
    return this.authenticatedSubject.value && !this.isTokenExpired();
  }

  /** Vérifie l'exp du JWT à chaque navigation, pas seulement au rechargement. */
  isTokenExpired(): boolean {
    if (!this.tokenValue) {
      return false;
    }
    const payload = this.decodeJwt(this.tokenValue);
    if (!payload || typeof payload.exp !== 'number') {
      return false;
    }
    return payload.exp * 1000 <= Date.now();
  }

  get currentUser(): AuthUser | null {
    return this.userValue;
  }

  /** Rôle applicatif principal, déduit des autorités du JWT. */
  get role(): 'admin' | 'teacher' | 'student' | null {
    const roles = this.userValue?.roles ?? [];
    if (roles.includes('ADMIN')) {
      return 'admin';
    }
    if (roles.includes('TEACHER')) {
      return 'teacher';
    }
    if (roles.includes('STUDENT')) {
      return 'student';
    }
    return null;
  }

  get roleLabel(): string {
    switch (this.role) {
      case 'admin': return 'Administration';
      case 'teacher': return 'Enseignant';
      case 'student': return 'Étudiant';
      default: return 'Utilisateur';
    }
  }

  /** Vrai si l'utilisateur possède au moins l'un des rôles demandés. */
  hasRole(...roles: string[]): boolean {
    const expected = roles.map(role => this.normalizeRole(role));
    return (this.userValue?.roles ?? []).some(role => expected.includes(role));
  }

  login(username: string, password: string): Observable<AuthResponse> {
    return this.http.post<AuthResponse>(`${this.gatewayUrl}/auth/login`, { username, password }).pipe(
      tap(response => this.storeToken(response.accessToken)),
      catchError(error => throwError(() => error))
    );
  }

  /** Inscription puis connexion automatique avec le JWT renvoyé par auth-service. */
  register(username: string, password: string, roles: string[] = ['STUDENT']): Observable<AuthResponse> {
    return this.http.post<AuthResponse>(`${this.gatewayUrl}/auth/register`, { username, password, roles }).pipe(
      tap(response => this.storeToken(response.accessToken)),
      catchError(error => throwError(() => error))
    );
  }

  logout(): void {
    this.tokenValue = null;
    this.userValue = null;
    try {
      localStorage.removeItem(TOKEN_STORAGE_KEY);
    } catch {
      // stockage indisponible (navigation privée) : la session mémoire est quand même fermée
    }
    this.currentUserSubject.next(null);
    this.authenticatedSubject.next(false);
  }

  private restoreSession(): void {
    try {
      const stored = localStorage.getItem(TOKEN_STORAGE_KEY);
      if (stored) {
        this.applyToken(stored);
      }
    } catch {
      this.logout();
    }
  }

  private storeToken(token: string): void {
    if (!token) {
      throw new Error('Le service d\'authentification n\'a pas renvoyé de JWT.');
    }
    try {
      localStorage.setItem(TOKEN_STORAGE_KEY, token);
    } catch {
      // session mémoire uniquement si localStorage est bloqué
    }
    this.applyToken(token);
  }

  private applyToken(token: string): void {
    const payload = this.decodeJwt(token);
    if (!payload || !this.isValid(payload)) {
      this.logout();
      return;
    }
    const username = payload.sub || '';
    if (!username) {
      this.logout();
      return;
    }
    this.tokenValue = token;
    this.userValue = {
      username,
      roles: this.normalizeRoles(payload.roles),
      studentNumber: payload.studentNumber || undefined
    };
    this.currentUserSubject.next(this.userValue);
    this.authenticatedSubject.next(true);
  }

  private isValid(payload: JwtPayload): boolean {
    if (typeof payload.exp !== 'number') {
      return true;
    }
    return payload.exp * 1000 > Date.now();
  }

  private decodeJwt(token: string): JwtPayload | null {
    const segments = token.split('.');
    if (segments.length !== 3) {
      return null;
    }
    try {
      const base64 = segments[1].replace(/-/g, '+').replace(/_/g, '/');
      const padded = base64 + '='.repeat((4 - (base64.length % 4)) % 4);
      const binary = atob(padded);
      const bytes = new Uint8Array(binary.length);
      for (let i = 0; i < binary.length; i++) {
        bytes[i] = binary.charCodeAt(i);
      }
      return JSON.parse(new TextDecoder().decode(bytes)) as JwtPayload;
    } catch {
      return null;
    }
  }

  private normalizeRoles(roles?: string | string[]): string[] {
    if (!roles) {
      return [];
    }
    const list = Array.isArray(roles) ? roles : String(roles).split(',');
    return Array.from(new Set(list.map(role => this.normalizeRole(role)).filter(Boolean)));
  }

  private normalizeRole(role: string): string {
    return role.trim().toUpperCase().replace(/^ROLE_/, '');
  }
}

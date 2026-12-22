import { HttpClient } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { Observable, finalize, map, shareReplay, tap } from 'rxjs';
import { AuthResponse, Role, User } from './models';

const STORAGE_KEY = 'supportos.session';

interface Session {
  accessToken: string;
  refreshToken: string;
  user: User;
}

@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly http = inject(HttpClient);
  private readonly session = signal<Session | null>(this.load());
  /** One refresh at a time: requests that fail together wait for the same new token. */
  private refreshing$: Observable<string> | null = null;

  readonly user = computed(() => this.session()?.user ?? null);
  readonly isStaff = computed(() => {
    const role = this.user()?.role;
    return role === 'AGENT' || role === 'ADMIN';
  });

  accessToken(): string | null {
    return this.session()?.accessToken ?? null;
  }

  hasRole(...roles: Role[]): boolean {
    const role = this.user()?.role;
    return !!role && roles.includes(role);
  }

  login(email: string, password: string): Observable<User> {
    return this.http
      .post<AuthResponse>('/api/auth/login', { email, password })
      .pipe(map((r) => this.store(r)));
  }

  register(fullName: string, email: string, password: string): Observable<User> {
    return this.http
      .post<AuthResponse>('/api/auth/register', { fullName, email, password })
      .pipe(map((r) => this.store(r)));
  }

  /**
   * Exchanges the refresh token for a new pair. Concurrent callers share one request, because
   * the refresh token rotates: a second parallel refresh would use an already-spent token.
   */
  refresh(): Observable<string> {
    const current = this.session();
    if (!current) {
      throw new Error('No session to refresh');
    }
    if (!this.refreshing$) {
      this.refreshing$ = this.http
        .post<AuthResponse>('/api/auth/refresh', { refreshToken: current.refreshToken })
        .pipe(
          tap((r) => this.store(r)),
          map((r) => r.accessToken),
          finalize(() => (this.refreshing$ = null)),
          shareReplay({ bufferSize: 1, refCount: false }),
        );
    }
    return this.refreshing$;
  }

  logout(): void {
    const current = this.session();
    if (current) {
      // Best effort: revoke the refresh token on the server, then forget the session locally
      this.http.post('/api/auth/logout', { refreshToken: current.refreshToken }).subscribe({ error: () => {} });
    }
    this.clear();
  }

  clear(): void {
    this.session.set(null);
    localStorage.removeItem(STORAGE_KEY);
  }

  private store(r: AuthResponse): User {
    const session: Session = { accessToken: r.accessToken, refreshToken: r.refreshToken, user: r.user };
    this.session.set(session);
    localStorage.setItem(STORAGE_KEY, JSON.stringify(session));
    return r.user;
  }

  private load(): Session | null {
    try {
      const raw = localStorage.getItem(STORAGE_KEY);
      return raw ? (JSON.parse(raw) as Session) : null;
    } catch {
      return null;
    }
  }
}

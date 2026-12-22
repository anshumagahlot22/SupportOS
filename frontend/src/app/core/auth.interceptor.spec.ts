import { TestBed } from '@angular/core/testing';
import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter, Router } from '@angular/router';
import { authInterceptor } from './auth.interceptor';
import { AuthService } from './auth.service';

const session = (access: string, refresh: string) => ({
  accessToken: access,
  refreshToken: refresh,
  expiresInSeconds: 900,
  user: { id: 'u1', email: 'a@b.c', fullName: 'Priya', role: 'CUSTOMER' as const },
});

describe('authInterceptor', () => {
  let http: HttpClient;
  let backend: HttpTestingController;
  let auth: AuthService;

  beforeEach(() => {
    localStorage.clear();
    TestBed.configureTestingModule({
      providers: [provideRouter([]), provideHttpClient(withInterceptors([authInterceptor])), provideHttpClientTesting()],
    });
    http = TestBed.inject(HttpClient);
    backend = TestBed.inject(HttpTestingController);
    auth = TestBed.inject(AuthService);
    auth.login('a@b.c', 'secret123').subscribe();
    backend.expectOne('/api/auth/login').flush(session('access-1', 'refresh-1'));
  });

  afterEach(() => backend.verify());

  it('adds the bearer token to API calls only', () => {
    http.get('/api/tickets').subscribe();
    expect(backend.expectOne('/api/tickets').request.headers.get('Authorization')).toBe('Bearer access-1');
    http.get('/assets/x.json').subscribe();
    expect(backend.expectOne('/assets/x.json').request.headers.has('Authorization')).toBe(false);
  });

  it('refreshes once for parallel 401s and retries both requests with the new token', () => {
    const results: string[] = [];
    http.get<string>('/api/tickets').subscribe((r) => results.push(r));
    http.get<string>('/api/ai/agent/approvals').subscribe((r) => results.push(r));
    backend.expectOne('/api/tickets').flush(null, { status: 401, statusText: 'Unauthorized' });
    backend.expectOne('/api/ai/agent/approvals').flush(null, { status: 401, statusText: 'Unauthorized' });

    const refresh = backend.match('/api/auth/refresh');
    expect(refresh.length).toBe(1); // the rotating refresh token is spent only once
    expect(refresh[0].request.body).toEqual({ refreshToken: 'refresh-1' });
    refresh[0].flush(session('access-2', 'refresh-2'));

    const retried = [backend.expectOne('/api/tickets'), backend.expectOne('/api/ai/agent/approvals')];
    retried.forEach((r) => expect(r.request.headers.get('Authorization')).toBe('Bearer access-2'));
    retried.forEach((r, i) => r.flush(`ok-${i}`));
    expect(results).toEqual(['ok-0', 'ok-1']);
  });

  it('signs out and goes to sign-in when the refresh fails', () => {
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    let failed = false;
    http.get('/api/tickets').subscribe({ error: () => (failed = true) });
    backend.expectOne('/api/tickets').flush(null, { status: 401, statusText: 'Unauthorized' });
    backend.expectOne('/api/auth/refresh').flush(null, { status: 401, statusText: 'Unauthorized' });
    expect(failed).toBe(true);
    expect(auth.user()).toBeNull();
    expect(navigate).toHaveBeenCalledWith(['/login']);
  });

  it('does not try to refresh on other errors', () => {
    let status = 0;
    http.get('/api/tickets/x').subscribe({ error: (e) => (status = e.status) });
    backend.expectOne('/api/tickets/x').flush(null, { status: 403, statusText: 'Forbidden' });
    expect(status).toBe(403);
    backend.expectNone('/api/auth/refresh');
  });
});

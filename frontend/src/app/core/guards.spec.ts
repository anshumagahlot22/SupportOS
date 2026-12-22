import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ActivatedRouteSnapshot, provideRouter, Router, RouterStateSnapshot, UrlTree } from '@angular/router';
import { AuthService } from './auth.service';
import { roleGuard } from './guards';
import { Role } from './models';

function run(guard: ReturnType<typeof roleGuard>) {
  return TestBed.runInInjectionContext(() => guard({} as ActivatedRouteSnapshot, {} as RouterStateSnapshot));
}

describe('roleGuard', () => {
  beforeEach(() => {
    localStorage.clear();
    TestBed.configureTestingModule({ providers: [provideRouter([]), provideHttpClient(), provideHttpClientTesting()] });
  });

  function signInAs(role: Role) {
    TestBed.inject(AuthService).login('x@y.z', 'secret123').subscribe();
    TestBed.inject(HttpTestingController)
      .expectOne('/api/auth/login')
      .flush({ accessToken: 'a', refreshToken: 'r', expiresInSeconds: 900, user: { id: '1', email: 'x@y.z', fullName: 'X', role } });
  }

  const url = (result: unknown) => TestBed.inject(Router).serializeUrl(result as UrlTree);

  it('sends signed-out users to sign-in', () => {
    expect(url(run(roleGuard('AGENT')))).toBe('/login');
  });

  it('lets the right role in', () => {
    signInAs('AGENT');
    expect(run(roleGuard('AGENT', 'ADMIN'))).toBe(true);
  });

  it('sends a customer away from the console to the chat', () => {
    signInAs('CUSTOMER');
    expect(url(run(roleGuard('AGENT', 'ADMIN')))).toBe('/chat');
  });

  it('sends staff away from the customer chat to the console', () => {
    signInAs('ADMIN');
    expect(url(run(roleGuard('CUSTOMER')))).toBe('/console');
  });
});

import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { HttpErrorResponse } from '@angular/common/http';
import { HttpTestingController } from '@angular/common/http/testing';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthService } from './auth.service';
import {
  SESSION_KEY, TOKEN, aLoginResponse, authTestProviders, clearBrowserStorage, inFuture, inPast, seedSession,
} from '../../testing/auth-test-helpers';

describe('AuthService', () => {
  let http: HttpTestingController;
  let router: Router;
  let nav: ReturnType<typeof vi.spyOn>;

  const setup = (): AuthService => {
    TestBed.configureTestingModule({ providers: authTestProviders() });
    http = TestBed.inject(HttpTestingController);
    router = TestBed.inject(Router);
    nav = vi.spyOn(router, 'navigateByUrl');
    return TestBed.inject(AuthService);
  };
  const reload = (): AuthService => { TestBed.resetTestingModule(); return setup(); };

  beforeEach(() => clearBrowserStorage());
  afterEach(() => { vi.useRealTimers(); vi.restoreAllMocks(); clearBrowserStorage(); });

  describe('login', () => {
    // REQ-003 AC-2
    it('posts the username as typed and stores it lower-cased', () => {
      const auth = setup();
      let got: unknown;
      auth.login('ALICE', 'Passw0rd1').subscribe(s => (got = s));
      const req = http.expectOne('/api/auth/login');
      expect(req.request.method).toBe('POST');
      expect(req.request.body).toEqual({ username: 'ALICE', password: 'Passw0rd1' });
      expect(req.request.headers.has('Authorization')).toBe(false);
      req.flush(aLoginResponse());
      expect(got).toMatchObject({ username: 'alice', token: TOKEN });
      expect(auth.isLoggedIn()).toBe(true);
      expect(auth.username()).toBe('alice');
      expect(auth.session()?.roles).toEqual(['CUSTOMER']);
    });

    // REQ-003 AC-12
    it('writes exactly one sessionStorage key with four fields and nothing else anywhere', () => {
      const auth = setup();
      auth.login('alice', 'Passw0rd1').subscribe();
      http.expectOne('/api/auth/login').flush(aLoginResponse());
      expect(sessionStorage.length).toBe(1);
      const stored = JSON.parse(sessionStorage.getItem(SESSION_KEY)!);
      expect(Object.keys(stored).sort()).toEqual(['expiresAt', 'roles', 'token', 'username']);
      expect(JSON.stringify(stored)).not.toContain('Passw0rd1');
      expect(localStorage.length).toBe(0);
      expect(document.cookie).toBe('');
    });

    // REQ-003 AC-16
    it('increments epoch on login and on logout', () => {
      const auth = setup();
      const e0 = auth.epoch();
      auth.login('alice', 'Passw0rd1').subscribe();
      http.expectOne('/api/auth/login').flush(aLoginResponse());
      expect(auth.epoch()).toBeGreaterThan(e0);
      const e1 = auth.epoch();
      auth.logout();
      expect(auth.epoch()).toBeGreaterThan(e1);
    });

    // REQ-003 AC-3
    it('401 errors out without a session and without expiry handling', () => {
      const auth = setup();
      let err: unknown;
      auth.login('alice', 'wrong').subscribe({ error: e => (err = e) });
      http.expectOne('/api/auth/login').flush({ error: 'Invalid username or password' }, { status: 401, statusText: 'Unauthorized' });
      expect(err).toBeInstanceOf(HttpErrorResponse);
      expect(auth.session()).toBeNull();
      expect(sessionStorage.getItem(SESSION_KEY)).toBeNull();
      expect(nav).not.toHaveBeenCalled();
    });

    // REQ-003 AC-6
    it('times out after 10 s and does not retry', () => {
      vi.useFakeTimers();
      const auth = setup();
      let err: unknown;
      auth.login('alice', 'Passw0rd1').subscribe({ error: e => (err = e) });
      http.expectOne('/api/auth/login');
      vi.advanceTimersByTime(10_001);
      expect(err).toBeDefined();
      http.expectNone('/api/auth/login');
      expect(auth.session()).toBeNull();
    });

    // REQ-003 NFR recovery
    it('keeps the session in memory when sessionStorage throws', () => {
      vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => { throw new Error('quota'); });
      const auth = setup();
      auth.login('alice', 'Passw0rd1').subscribe();
      http.expectOne('/api/auth/login').flush(aLoginResponse());
      expect(auth.isLoggedIn()).toBe(true);
      expect(auth.tokenForRequest()).toBe(TOKEN);
    });
  });

  describe('register', () => {
    // REQ-003 AC-1
    it('registers without a token then logs in with the same username', () => {
      const auth = setup();
      let outcome: unknown;
      auth.register('carol', 'Passw0rd1').subscribe(o => (outcome = o));
      const reg = http.expectOne('/api/auth/register');
      expect(reg.request.method).toBe('POST');
      expect(reg.request.body).toEqual({ username: 'carol', password: 'Passw0rd1' });
      expect(reg.request.headers.has('Authorization')).toBe(false);
      reg.flush({ username: 'carol', roles: ['CUSTOMER'] }, { status: 201, statusText: 'Created' });
      const login = http.expectOne('/api/auth/login');
      expect(login.request.body).toEqual({ username: 'carol', password: 'Passw0rd1' });
      login.flush(aLoginResponse());
      expect(outcome).toBe('logged-in');
      expect(auth.username()).toBe('carol');
    });

    // REQ-003 AC-7
    it('maps a failed login after 201 to login-failed without a session', () => {
      const auth = setup();
      let outcome: unknown;
      auth.register('carol', 'Passw0rd1').subscribe(o => (outcome = o));
      http.expectOne('/api/auth/register').flush({ username: 'carol', roles: ['CUSTOMER'] }, { status: 201, statusText: 'Created' });
      http.expectOne('/api/auth/login').flush({ error: 'Service unavailable' }, { status: 503, statusText: 'Unavailable' });
      expect(outcome).toBe('login-failed');
      expect(auth.session()).toBeNull();
    });

    // REQ-003 AC-5
    it('propagates register errors and never calls login', () => {
      const auth = setup();
      let err: unknown;
      auth.register('alice', 'Passw0rd1').subscribe({ error: e => (err = e) });
      http.expectOne('/api/auth/register').flush({ error: 'Username already taken' }, { status: 409, statusText: 'Conflict' });
      expect((err as HttpErrorResponse).status).toBe(409);
      http.expectNone('/api/auth/login');
      expect(auth.session()).toBeNull();
    });
  });

  describe('restore on load', () => {
    // REQ-003 AC-12
    it('restores a valid stored session after reload', () => {
      const auth = setup();
      auth.login('alice', 'Passw0rd1').subscribe();
      http.expectOne('/api/auth/login').flush(aLoginResponse());
      const again = reload();
      expect(again.isLoggedIn()).toBe(true);
      expect(again.username()).toBe('alice');
      http.expectNone(() => true);
      expect(localStorage.length).toBe(0);
    });

    // REQ-003 AC-13
    it('removes an expired stored session', () => {
      seedSession({ expiresAt: inPast() });
      const auth = setup();
      expect(auth.isLoggedIn()).toBe(false);
      expect(auth.tokenForRequest()).toBeNull();
      expect(sessionStorage.getItem(SESSION_KEY)).toBeNull();
    });

    // REQ-003 AC-13 SEC-8
    it.each([
      ['not json', '{oops'],
      ['not an object', '"text"'],
      ['null', 'null'],
      ['empty token', JSON.stringify({ token: '', username: 'a', expiresAt: inFuture(), roles: [] })],
      ['token not a string', JSON.stringify({ token: 5, username: 'a', expiresAt: inFuture(), roles: [] })],
      ['token not three parts', JSON.stringify({ token: 'abc', username: 'a', expiresAt: inFuture(), roles: [] })],
      ['oversized token', JSON.stringify({ token: `${'a'.repeat(9000)}.b.c`, username: 'a', expiresAt: inFuture(), roles: [] })],
      ['username not a string', JSON.stringify({ token: TOKEN, username: 1, expiresAt: inFuture(), roles: [] })],
      ['expiresAt unparsable', JSON.stringify({ token: TOKEN, username: 'a', expiresAt: 'soon', roles: [] })],
      ['roles not an array', JSON.stringify({ token: TOKEN, username: 'a', expiresAt: inFuture(), roles: 'CUSTOMER' })],
      ['roles with non-strings', JSON.stringify({ token: TOKEN, username: 'a', expiresAt: inFuture(), roles: [1] })],
    ])('removes a malformed stored session: %s', (_name, raw) => {
      sessionStorage.setItem(SESSION_KEY, raw);
      const auth = setup();
      expect(auth.isLoggedIn()).toBe(false);
      expect(auth.tokenForRequest()).toBeNull();
      expect(sessionStorage.getItem(SESSION_KEY)).toBeNull();
    });

    // REQ-003 NFR recovery
    it('starts logged out when reading sessionStorage throws', () => {
      vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => { throw new Error('denied'); });
      const auth = setup();
      expect(auth.isLoggedIn()).toBe(false);
    });

    // REQ-003 NFR latency
    it('restores in under 100 ms with no request', () => {
      seedSession();
      const t0 = performance.now();
      const auth = setup();
      expect(auth.isLoggedIn()).toBe(true);
      expect(performance.now() - t0).toBeLessThan(100);
      http.expectNone(() => true);
    });
  });

  describe('tokenForRequest', () => {
    // REQ-003 AC-13 BR-4
    it('returns the token while valid and null once past expiresAt, without clearing', () => {
      vi.useFakeTimers({ toFake: ['Date'] });
      vi.setSystemTime(new Date('2026-12-11T10:00:00Z'));
      seedSession({ expiresAt: '2026-12-11T11:00:00Z' });
      const auth = setup();
      expect(auth.tokenForRequest()).toBe(TOKEN);
      vi.setSystemTime(new Date('2026-12-11T11:00:01Z'));
      expect(auth.tokenForRequest()).toBeNull();
      expect(auth.session()).not.toBeNull();
    });

    it('is null without a session', () => {
      expect(setup().tokenForRequest()).toBeNull();
    });
  });

  describe('logout', () => {
    // REQ-003 AC-15 BR-3
    it('clears memory and storage and does not navigate', () => {
      seedSession();
      const auth = setup();
      const e = auth.epoch();
      auth.logout();
      expect(auth.session()).toBeNull();
      expect(auth.isLoggedIn()).toBe(false);
      expect(auth.username()).toBeNull();
      expect(auth.tokenForRequest()).toBeNull();
      expect(auth.epoch()).toBeGreaterThan(e);
      expect(sessionStorage.getItem(SESSION_KEY)).toBeNull();
      expect(nav).not.toHaveBeenCalled();
    });

    // REQ-003 AC-15
    it('a reload after logout stays logged out', () => {
      seedSession();
      setup().logout();
      expect(reload().isLoggedIn()).toBe(false);
    });
  });

  describe('handleUnauthorized', () => {
    // REQ-003 AC-14
    it('is a no-op without a held session', () => {
      const auth = setup();
      const e = auth.epoch();
      auth.handleUnauthorized();
      expect(nav).not.toHaveBeenCalled();
      expect(auth.epoch()).toBe(e);
    });

    // REQ-003 AC-14 SEC-7
    it('clears the session and navigates once to /login keeping the page and marking expiry', async () => {
      seedSession();
      const auth = setup();
      await router.navigateByUrl('/');
      nav.mockClear();
      auth.handleUnauthorized();
      auth.handleUnauthorized();
      auth.handleUnauthorized();
      expect(auth.session()).toBeNull();
      expect(sessionStorage.getItem(SESSION_KEY)).toBeNull();
      expect(nav).toHaveBeenCalledTimes(1);
    });

    // REQ-003 AC-14
    it('lands on /login with returnUrl / and reason expired', async () => {
      seedSession();
      const auth = setup();
      await router.navigateByUrl('/');
      auth.handleUnauthorized();
      await new Promise(r => setTimeout(r, 0));
      const tree = router.parseUrl(router.url);
      expect(tree.root.children['primary'].segments.map(s => s.path)).toEqual(['login']);
      expect(tree.queryParams['returnUrl']).toBe('/');
      expect(tree.queryParams['reason']).toBe('expired');
    });
  });

  // REQ-003 SEC-8
  it('never writes to the console while logging in, failing and logging out', () => {
    const spies = (['log', 'info', 'warn', 'error', 'debug'] as const).map(m => vi.spyOn(console, m).mockImplementation(() => undefined));
    const auth = setup();
    auth.login('alice', 'wrong').subscribe({ error: () => undefined });
    http.expectOne('/api/auth/login').flush({ error: 'Invalid username or password' }, { status: 401, statusText: 'Unauthorized' });
    auth.login('alice', 'Passw0rd1').subscribe();
    http.expectOne('/api/auth/login').flush(aLoginResponse());
    auth.logout();
    spies.forEach(s => expect(s).not.toHaveBeenCalled());
  });
});

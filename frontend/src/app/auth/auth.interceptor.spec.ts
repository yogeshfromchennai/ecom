import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { HttpClient } from '@angular/common/http';
import { HttpTestingController } from '@angular/common/http/testing';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthService } from './auth.service';
import { SESSION_KEY, TOKEN, authTestProviders, clearBrowserStorage, seedSession } from '../../testing/auth-test-helpers';

describe('authInterceptor', () => {
  let client: HttpClient;
  let ctl: HttpTestingController;
  let auth: AuthService;
  let nav: ReturnType<typeof vi.spyOn>;

  const setup = () => {
    TestBed.configureTestingModule({ providers: authTestProviders() });
    client = TestBed.inject(HttpClient);
    ctl = TestBed.inject(HttpTestingController);
    nav = vi.spyOn(TestBed.inject(Router), 'navigateByUrl');
    auth = TestBed.inject(AuthService);
  };

  beforeEach(() => clearBrowserStorage());
  afterEach(() => { vi.restoreAllMocks(); clearBrowserStorage(); });

  describe('token attachment', () => {
    // REQ-003 AC-11
    it.each([
      ['GET', '/api/cart/me'],
      ['POST', '/api/cart/me/items'],
      ['DELETE', '/api/cart/me/items/3'],
      ['POST', '/api/orders/me/checkout'],
      ['GET', '/api/orders/me'],
      ['GET', '/api/products'],
    ])('adds the Bearer token to %s %s', (method, url) => {
      seedSession();
      setup();
      client.request(method, url, { body: method === 'POST' ? {} : undefined }).subscribe();
      const req = ctl.expectOne(url);
      expect(req.request.headers.get('Authorization')).toBe(`Bearer ${TOKEN}`);
    });

    // REQ-003 AC-11 BR-4 SEC-4
    it.each([
      '/api/auth/login',
      '/api/auth/register',
      '/api/auth/login?x=1',
      '//evil.example/api/x',
      'https://evil.example/api/x',
      'http://localhost/api/cart/me',
      '/apix',
      '/assets/logo.svg',
      '/index.html',
    ])('does not send the token to %s', url => {
      seedSession();
      setup();
      client.post(url, {}).subscribe({ error: () => undefined });
      const req = ctl.expectOne(url);
      expect(req.request.headers.has('Authorization')).toBe(false);
    });

    // REQ-003 AC-11
    it('sends no header without a session', () => {
      setup();
      client.get('/api/products').subscribe();
      expect(ctl.expectOne('/api/products').request.headers.has('Authorization')).toBe(false);
    });

    // REQ-003 AC-13 BR-4
    it('sends no token once the session is expired', () => {
      seedSession({ expiresAt: new Date(Date.now() + 50).toISOString() });
      setup();
      return new Promise<void>(resolve => setTimeout(resolve, 80)).then(() => {
        client.get('/api/cart/me').subscribe({ error: () => undefined });
        expect(ctl.expectOne('/api/cart/me').request.headers.has('Authorization')).toBe(false);
      });
    });
  });

  describe('401 handling', () => {
    // REQ-003 AC-14
    it('clears the session on 401, rethrows to the caller and does not replay', () => {
      seedSession();
      setup();
      let status = 0;
      client.get('/api/cart/me').subscribe({ error: e => (status = e.status) });
      ctl.expectOne('/api/cart/me').flush({ error: 'Unauthorized' }, { status: 401, statusText: 'Unauthorized' });
      expect(status).toBe(401);
      expect(auth.session()).toBeNull();
      expect(sessionStorage.getItem(SESSION_KEY)).toBeNull();
      ctl.verify();
    });

    // REQ-003 AC-14 SEC-7
    it('five parallel 401s cause one redirect and one logout', () => {
      seedSession();
      setup();
      const epoch = auth.epoch();
      const urls = ['/api/cart/me', '/api/orders/me', '/api/cart/me/items', '/api/orders/me/checkout', '/api/cart/me/items/1'];
      urls.forEach(u => client.get(u).subscribe({ error: () => undefined }));
      urls.forEach(u => ctl.expectOne(u).flush({ error: 'x' }, { status: 401, statusText: 'Unauthorized' }));
      expect(nav).toHaveBeenCalledTimes(1);
      expect(auth.epoch()).toBe(epoch + 1);
    });

    // REQ-003 AC-3
    it('a 401 from login or register never ends a held session', () => {
      seedSession();
      setup();
      client.post('/api/auth/login', {}).subscribe({ error: () => undefined });
      ctl.expectOne('/api/auth/login').flush({ error: 'Invalid username or password' }, { status: 401, statusText: 'Unauthorized' });
      expect(auth.isLoggedIn()).toBe(true);
      expect(nav).not.toHaveBeenCalled();
    });

    // REQ-003 AC-3
    it('a 401 without a session does not redirect', () => {
      setup();
      client.get('/api/cart/me').subscribe({ error: () => undefined });
      ctl.expectOne('/api/cart/me').flush({}, { status: 401, statusText: 'Unauthorized' });
      expect(nav).not.toHaveBeenCalled();
    });

    // REQ-003 AC-20
    it.each([400, 404, 409, 500, 502])('status %i keeps the session', status => {
      seedSession();
      setup();
      client.get('/api/cart/me').subscribe({ error: () => undefined });
      ctl.expectOne('/api/cart/me').flush({ error: 'nope' }, { status, statusText: 'x' });
      expect(auth.isLoggedIn()).toBe(true);
      expect(nav).not.toHaveBeenCalled();
    });

    // REQ-003 AC-13 AC-14: expired in memory means no token, API answers 401, session ends
    it('an expired held session sends no token and the 401 ends it', async () => {
      seedSession({ expiresAt: new Date(Date.now() + 50).toISOString() });
      setup();
      await new Promise(r => setTimeout(r, 80));
      client.get('/api/cart/me').subscribe({ error: () => undefined });
      const req = ctl.expectOne('/api/cart/me');
      expect(req.request.headers.has('Authorization')).toBe(false);
      req.flush({}, { status: 401, statusText: 'Unauthorized' });
      expect(auth.session()).toBeNull();
      expect(nav).toHaveBeenCalledTimes(1);
    });
  });
});

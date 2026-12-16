import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { HttpTestingController } from '@angular/common/http/testing';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { LoginComponent } from './login.component';
import { AuthService } from './auth.service';
import {
  BlankComponent, SESSION_KEY, aLoginResponse, authTestProviders, clearBrowserStorage, field, submitButton, textOf, type,
} from '../../testing/auth-test-helpers';

describe('LoginComponent', () => {
  let ctl: HttpTestingController;
  let router: Router;
  let auth: AuthService;
  let harness: RouterTestingHarness;
  let el: HTMLElement;

  const mount = async (url = '/login') => {
    TestBed.configureTestingModule({
      providers: authTestProviders([
        { path: '', component: BlankComponent },
        { path: 'login', component: LoginComponent },
        { path: 'register', component: BlankComponent },
      ]),
    });
    ctl = TestBed.inject(HttpTestingController);
    router = TestBed.inject(Router);
    auth = TestBed.inject(AuthService);
    harness = await RouterTestingHarness.create();
    await harness.navigateByUrl(url);
    el = harness.routeNativeElement as HTMLElement;
    harness.detectChanges();
  };
  const settle = async () => { await harness.fixture.whenStable(); harness.detectChanges(); };
  const fill = (u: string, p: string) => { type(field(el, 'Username'), u); type(field(el, 'Password'), p); harness.detectChanges(); };
  const submit = async () => { submitButton(el).click(); await settle(); };
  const alertText = () => textOf((el.querySelector('[role=alert]') as HTMLElement) ?? document.createElement('i'));

  beforeEach(() => clearBrowserStorage());
  afterEach(() => { vi.useRealTimers(); vi.restoreAllMocks(); clearBrowserStorage(); });

  // REQ-003 AC-4
  it('shows required messages for both empty fields and sends no request', async () => {
    await mount();
    await submit();
    expect(textOf(el)).toContain('Username is required');
    expect(textOf(el)).toContain('Password is required');
    ctl.expectNone('/api/auth/login');
  });

  // REQ-003 AC-4
  it('login only requires both fields: weak or odd credentials are sent as typed', async () => {
    await mount();
    fill('x', 'a');
    await submit();
    expect(ctl.expectOne('/api/auth/login').request.body).toEqual({ username: 'x', password: 'a' });
  });

  // REQ-003 AC-2
  it('logs in as ALICE: sends it as typed, session is alice, lands on /', async () => {
    await mount('/login?returnUrl=/');
    fill('ALICE', 'Passw0rd1');
    await submit();
    const req = ctl.expectOne('/api/auth/login');
    expect(req.request.body).toEqual({ username: 'ALICE', password: 'Passw0rd1' });
    expect(req.request.headers.has('Authorization')).toBe(false);
    req.flush(aLoginResponse());
    await settle();
    expect(auth.username()).toBe('alice');
    expect(router.url).toBe('/');
    expect(sessionStorage.getItem(SESSION_KEY)).not.toBeNull();
  });

  // REQ-003 AC-17
  it.each(['https://evil.example', '//evil.example', 'javascript:alert(1)', '/nope', '/login'])(
    'a crafted returnUrl %s lands on /', async target => {
      await mount(`/login?returnUrl=${encodeURIComponent(target)}`);
      fill('alice', 'Passw0rd1');
      await submit();
      ctl.expectOne('/api/auth/login').flush(aLoginResponse());
      await settle();
      expect(router.url).toBe('/');
    });

  // REQ-003 AC-3
  it('401 shows the fixed text, stays on /login, keeps the username and clears the password', async () => {
    await mount();
    fill('alice', 'wrong-pass1');
    await submit();
    ctl.expectOne('/api/auth/login').flush({ error: 'Invalid username or password' }, { status: 401, statusText: 'Unauthorized' });
    await settle();
    expect(alertText()).toContain('Invalid username or password');
    expect(router.url).toBe('/login');
    expect(auth.session()).toBeNull();
    expect(field(el, 'Username').value).toBe('alice');
    expect(field(el, 'Password').value).toBe('');
    expect(textOf(el)).not.toContain('session has expired');
  });

  // REQ-003 AC-6
  it.each([
    ['429', 429, { error: 'Too many requests' }, 'Too many requests'],
    ['503', 503, { error: 'Service unavailable' }, 'Service unavailable'],
    ['500 without error text', 500, {}, 'Backend error (500)'],
    ['502 with an HTML body', 502, '<html>Bad Gateway</html>', 'Backend error (502)'],
  ])('%s: shows the message, form usable, no retry', async (_n, status, body, shown) => {
    await mount();
    fill('alice', 'Passw0rd1');
    await submit();
    ctl.expectOne('/api/auth/login').flush(body, { status, statusText: 'x' });
    await settle();
    expect(alertText()).toContain(shown);
    expect(submitButton(el).getAttribute('aria-disabled')).not.toBe('true');
    ctl.expectNone('/api/auth/login');
    expect(auth.session()).toBeNull();
  });

  // REQ-003 AC-6
  it('no response at all shows Backend error (0)', async () => {
    await mount();
    fill('alice', 'Passw0rd1');
    await submit();
    ctl.expectOne('/api/auth/login').error(new ProgressEvent('error'), { status: 0, statusText: '' });
    await settle();
    expect(alertText()).toContain('Backend error (0)');
    expect(submitButton(el).getAttribute('aria-disabled')).not.toBe('true');
  });

  // REQ-003 AC-6
  it('a 10 s timeout shows Backend error (0) and the form is usable again', async () => {
    await mount();
    vi.useFakeTimers();
    fill('alice', 'Passw0rd1');
    submitButton(el).click();
    ctl.expectOne('/api/auth/login');
    vi.advanceTimersByTime(10_001);
    vi.useRealTimers();
    await settle();
    expect(alertText()).toContain('Backend error (0)');
    expect(submitButton(el).getAttribute('aria-disabled')).not.toBe('true');
    ctl.expectNone('/api/auth/login');
  });

  // REQ-003 AC-19
  it('double click and a second submit send one request and disable the button', async () => {
    await mount();
    fill('alice', 'Passw0rd1');
    const btn = submitButton(el);
    btn.click();
    btn.click();
    (el.querySelector('form') as HTMLFormElement).dispatchEvent(new Event('submit'));
    harness.detectChanges();
    expect(btn.getAttribute('aria-disabled')).toBe('true');
    expect(ctl.match('/api/auth/login').length).toBe(1);
  });

  // REQ-003 AC-14 AC-7
  it.each([
    ['expired', 'Your session has expired. Please log in again.'],
    ['registered', 'Account created. Please log in.'],
  ])('reason=%s shows its fixed notice', async (reason, text) => {
    await mount(`/login?reason=${reason}`);
    expect(textOf(el)).toContain(text);
    expect(el.querySelector('[role=status]')).not.toBeNull();
  });

  // REQ-003 SEC-5: reason is never echoed
  it('an unknown reason shows no notice and is not echoed', async () => {
    await mount('/login?reason=%3Cb%3Ehacked%3C%2Fb%3E');
    expect(textOf(el)).not.toContain('hacked');
    expect(el.querySelector('b')).toBeNull();
  });

  // REQ-003 SEC-5
  it('renders server HTML as text', async () => {
    await mount();
    fill('alice', 'Passw0rd1');
    await submit();
    ctl.expectOne('/api/auth/login').flush({ error: '<img src=x onerror=alert(1)>' }, { status: 400, statusText: 'Bad' });
    await settle();
    expect(el.querySelector('img')).toBeNull();
    expect(alertText()).toContain('<img');
  });

  // REQ-003 NFR usability
  it('sets autocomplete for password managers and keeps links to register and the shop', async () => {
    await mount();
    expect(field(el, 'Username').getAttribute('autocomplete')).toBe('username');
    expect(field(el, 'Password').getAttribute('autocomplete')).toBe('current-password');
    expect(field(el, 'Password').type).toBe('password');
    const hrefs = Array.from(el.querySelectorAll('a')).map(a => a.getAttribute('href'));
    expect(hrefs).toContain('/register');
    expect(hrefs).toContain('/');
  });

  // REQ-003 SEC-8
  it('never writes to the console', async () => {
    const spies = (['log', 'info', 'warn', 'error', 'debug'] as const).map(m => vi.spyOn(console, m).mockImplementation(() => undefined));
    await mount();
    fill('alice', 'Passw0rd1');
    await submit();
    ctl.expectOne('/api/auth/login').flush({ error: 'x' }, { status: 401, statusText: 'Unauthorized' });
    await settle();
    spies.forEach(s => expect(s).not.toHaveBeenCalled());
  });
});

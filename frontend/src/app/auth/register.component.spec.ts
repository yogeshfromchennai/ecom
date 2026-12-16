import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { HttpTestingController } from '@angular/common/http/testing';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { RegisterComponent } from './register.component';
import { LoginComponent } from './login.component';
import { AuthService } from './auth.service';
import {
  BlankComponent, aLoginResponse, authTestProviders, blur, clearBrowserStorage, field, submitButton, textOf, type,
} from '../../testing/auth-test-helpers';

const USERNAME_MSG = 'Username must be 3-32 characters: letters, digits, . _ -';
const PASSWORD_MSG = 'Password must be 8-72 characters and contain a letter and a digit';
const created = { status: 201, statusText: 'Created' };

describe('RegisterComponent', () => {
  let ctl: HttpTestingController;
  let router: Router;
  let auth: AuthService;
  let harness: RouterTestingHarness;
  let el: HTMLElement;

  const mount = async () => {
    TestBed.configureTestingModule({
      providers: authTestProviders([
        { path: '', component: BlankComponent },
        { path: 'login', component: LoginComponent },
        { path: 'register', component: RegisterComponent },
      ]),
    });
    ctl = TestBed.inject(HttpTestingController);
    router = TestBed.inject(Router);
    auth = TestBed.inject(AuthService);
    harness = await RouterTestingHarness.create();
    await harness.navigateByUrl('/register');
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
  it('empty fields show the required messages and send nothing', async () => {
    await mount();
    await submit();
    expect(textOf(el)).toContain('Username is required');
    expect(textOf(el)).toContain('Password is required');
    ctl.expectNone('/api/auth/register');
  });

  // REQ-003 AC-4 BR-6
  it.each([
    ['2 characters', 'ab'],
    ['33 characters', 'a'.repeat(33)],
    ['a space', 'bad name'],
    ['a symbol', 'bad@name'],
  ])('username with %s shows the format message and sends nothing', async (_n, username) => {
    await mount();
    fill(username, 'Passw0rd1');
    await submit();
    expect(textOf(el)).toContain(USERNAME_MSG);
    expect(textOf(el)).not.toContain(PASSWORD_MSG);
    ctl.expectNone('/api/auth/register');
  });

  // REQ-003 AC-4 BR-6
  it.each([
    ['7 characters', 'abcdef1'],
    ['73 characters', `${'a'.repeat(72)}1`],
    ['no digit', 'abcdefgh'],
    ['no letter', '12345678'],
  ])('password with %s shows the rule message and sends nothing', async (_n, password) => {
    await mount();
    fill('carol', password);
    await submit();
    expect(textOf(el)).toContain(PASSWORD_MSG);
    expect(textOf(el)).not.toContain(USERNAME_MSG);
    ctl.expectNone('/api/auth/register');
  });

  // REQ-003 AC-4: boundaries are accepted
  it.each([
    ['username 3 chars', 'abc', 'Passw0rd1'],
    ['username 32 chars', 'a'.repeat(32), 'Passw0rd1'],
    ['username with . _ -', 'a.b_c-d', 'Passw0rd1'],
    ['password 8 chars', 'carol', 'abcdefg1'],
    ['password 72 chars', 'carol', `${'a'.repeat(71)}1`],
  ])('accepts %s', async (_n, username, password) => {
    await mount();
    fill(username, password);
    await submit();
    expect(ctl.expectOne('/api/auth/register').request.body).toEqual({ username, password });
  });

  // REQ-003 AC-4: validate on blur, clear when valid
  it('shows a field message on blur and clears it once the value is valid', async () => {
    await mount();
    type(field(el, 'Username'), 'ab');
    blur(field(el, 'Username'));
    harness.detectChanges();
    expect(textOf(el)).toContain(USERNAME_MSG);
    expect(field(el, 'Username').getAttribute('aria-invalid')).toBe('true');
    type(field(el, 'Username'), 'abc');
    harness.detectChanges();
    expect(textOf(el)).not.toContain(USERNAME_MSG);
  });

  // REQ-003 AC-1
  it('registers, logs in without retyping, and lands on /', async () => {
    await mount();
    fill('carol', 'Passw0rd1');
    await submit();
    const reg = ctl.expectOne('/api/auth/register');
    expect(reg.request.headers.has('Authorization')).toBe(false);
    reg.flush({ username: 'carol', roles: ['CUSTOMER'] }, created);
    await settle();
    const login = ctl.expectOne('/api/auth/login');
    expect(login.request.body).toEqual({ username: 'carol', password: 'Passw0rd1' });
    login.flush(aLoginResponse());
    await settle();
    expect(auth.username()).toBe('carol');
    expect(router.url).toBe('/');
  });

  // REQ-003 AC-5
  it('409 shows the API text, stays on /register and is not logged in', async () => {
    await mount();
    fill('Alice', 'Passw0rd1');
    await submit();
    ctl.expectOne('/api/auth/register').flush({ error: 'Username already taken' }, { status: 409, statusText: 'Conflict' });
    await settle();
    expect(alertText()).toContain('Username already taken');
    expect(router.url).toBe('/register');
    expect(auth.session()).toBeNull();
    ctl.expectNone('/api/auth/login');
  });

  // REQ-003 AC-5
  it('400 shows the API text', async () => {
    await mount();
    fill('carol', 'Passw0rd1');
    await submit();
    ctl.expectOne('/api/auth/register').flush({ error: 'Password must be 8-72 characters and contain a letter and a digit' }, { status: 400, statusText: 'Bad' });
    await settle();
    expect(alertText()).toContain('Password must be 8-72');
    expect(auth.session()).toBeNull();
  });

  // REQ-003 AC-6
  it.each([
    ['429', 429, { error: 'Too many requests' }, 'Too many requests'],
    ['503', 503, { error: 'Service unavailable' }, 'Service unavailable'],
    ['500 without error text', 500, null, 'Backend error (500)'],
    ['502 with an HTML body', 502, '<html>Bad Gateway</html>', 'Backend error (502)'],
  ])('%s: shows the message, form usable, no retry', async (_n, status, body, shown) => {
    await mount();
    fill('carol', 'Passw0rd1');
    await submit();
    ctl.expectOne('/api/auth/register').flush(body, { status, statusText: 'x' });
    await settle();
    expect(alertText()).toContain(shown);
    expect(submitButton(el).getAttribute('aria-disabled')).not.toBe('true');
    ctl.expectNone('/api/auth/register');
  });

  // REQ-003 AC-6
  it('no response shows Backend error (0)', async () => {
    await mount();
    fill('carol', 'Passw0rd1');
    await submit();
    ctl.expectOne('/api/auth/register').error(new ProgressEvent('error'), { status: 0, statusText: '' });
    await settle();
    expect(alertText()).toContain('Backend error (0)');
  });

  // REQ-003 AC-7
  it('login failing after 201 goes to /login with the Account created notice', async () => {
    await mount();
    fill('carol', 'Passw0rd1');
    await submit();
    ctl.expectOne('/api/auth/register').flush({ username: 'carol', roles: ['CUSTOMER'] }, created);
    await settle();
    ctl.expectOne('/api/auth/login').flush({ error: 'Service unavailable' }, { status: 503, statusText: 'x' });
    await settle();
    expect(router.parseUrl(router.url).root.children['primary'].segments.map(s => s.path)).toEqual(['login']);
    expect(router.parseUrl(router.url).queryParams['reason']).toBe('registered');
    expect(textOf(harness.routeNativeElement as HTMLElement)).toContain('Account created. Please log in.');
    expect(auth.session()).toBeNull();
  });

  // REQ-003 AC-19
  it('double click sends one request and disables the button', async () => {
    await mount();
    fill('carol', 'Passw0rd1');
    const btn = submitButton(el);
    btn.click();
    btn.click();
    (el.querySelector('form') as HTMLFormElement).dispatchEvent(new Event('submit'));
    harness.detectChanges();
    expect(btn.getAttribute('aria-disabled')).toBe('true');
    expect(ctl.match('/api/auth/register').length).toBe(1);
  });

  // REQ-003 NFR usability
  it('sets autocomplete new-password and links back to login and the shop', async () => {
    await mount();
    expect(field(el, 'Username').getAttribute('autocomplete')).toBe('username');
    expect(field(el, 'Password').getAttribute('autocomplete')).toBe('new-password');
    const hrefs = Array.from(el.querySelectorAll('a')).map(a => a.getAttribute('href'));
    expect(hrefs).toContain('/login');
    expect(hrefs).toContain('/');
  });
});

import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { AppComponent } from './app.component';
import { AuthService } from './auth/auth.service';
import { BlankComponent, SESSION_KEY, authTestProviders, clearBrowserStorage, seedSession, textOf } from '../testing/auth-test-helpers';

// Header shell after REQ-003 (AppComponent characterization of the old behaviour lives in app.component.spec.ts, T1).
describe('AppComponent header (REQ-003)', () => {
  let el: HTMLElement;
  let router: Router;

  const mount = async (user?: string) => {
    if (user) { seedSession({ username: user }); }
    TestBed.configureTestingModule({
      providers: authTestProviders([
        { path: '', component: BlankComponent },
        { path: 'login', component: BlankComponent },
        { path: 'register', component: BlankComponent },
      ]),
    });
    router = TestBed.inject(Router);
    const fixture = TestBed.createComponent(AppComponent);
    await router.navigateByUrl('/');
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    el = fixture.nativeElement as HTMLElement;
    return fixture;
  };

  beforeEach(() => clearBrowserStorage());
  afterEach(() => clearBrowserStorage());

  // REQ-003 AC-8
  it('logged out: Log in and Sign up links, no Logout, no Shopper box', async () => {
    await mount();
    const hrefs = Array.from(el.querySelectorAll('header a')).map(a => a.getAttribute('href'));
    expect(hrefs).toContain('/login');
    expect(hrefs).toContain('/register');
    expect(textOf(el)).not.toMatch(/logout/i);
    expect(el.querySelector('header input')).toBeNull();
    expect(textOf(el)).not.toContain('Shopper');
  });

  // REQ-003 AC-2 BR-2
  it('logged in: shows the lower-cased username and a Logout button', async () => {
    await mount('alice');
    const header = el.querySelector('header') as HTMLElement;
    expect(textOf(header)).toContain('alice');
    const logout = Array.from(header.querySelectorAll('button')).find(b => /logout/i.test(b.textContent ?? ''));
    expect(logout).toBeDefined();
    expect(header.querySelector('a[href="/login"]')).toBeNull();
  });

  // REQ-003 AC-15 D3
  it('Logout clears storage, stays on / and shows the logged-out header', async () => {
    const fixture = await mount('alice');
    const logout = Array.from(el.querySelectorAll('header button')).find(b => /logout/i.test(b.textContent ?? '')) as HTMLButtonElement;
    logout.click();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(sessionStorage.getItem(SESSION_KEY)).toBeNull();
    expect(TestBed.inject(AuthService).isLoggedIn()).toBe(false);
    expect(router.url).toBe('/');
    expect(el.querySelector('header a[href="/login"]')).not.toBeNull();
    expect(textOf(el)).not.toMatch(/logout/i);
  });
});

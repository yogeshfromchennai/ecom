import { TestBed } from '@angular/core/testing';
import { ActivatedRouteSnapshot, RouterStateSnapshot, UrlTree } from '@angular/router';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { guestGuard } from './guest.guard';
import { authTestProviders, clearBrowserStorage, seedSession } from '../../testing/auth-test-helpers';

describe('guestGuard (REQ-003 AC-18)', () => {
  const run = () => TestBed.runInInjectionContext(() =>
    guestGuard({} as ActivatedRouteSnapshot, { url: '/login' } as RouterStateSnapshot));

  beforeEach(() => clearBrowserStorage());
  afterEach(() => clearBrowserStorage());

  // REQ-003 AC-18
  it('sends a logged-in user to /', () => {
    seedSession();
    TestBed.configureTestingModule({ providers: authTestProviders() });
    const result = run();
    expect(result).toBeInstanceOf(UrlTree);
    expect((result as UrlTree).toString()).toBe('/');
  });

  // REQ-003 AC-8 AC-9: logged-out users reach the auth screens
  it('lets a logged-out user in', () => {
    TestBed.configureTestingModule({ providers: authTestProviders() });
    expect(run()).toBe(true);
  });

  // REQ-003 AC-13
  it('lets in a user whose stored session expired', () => {
    seedSession({ expiresAt: new Date(Date.now() - 1000).toISOString() });
    TestBed.configureTestingModule({ providers: authTestProviders() });
    expect(run()).toBe(true);
  });
});

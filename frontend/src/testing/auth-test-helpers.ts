// Test support for REQ-003 (no product code). Builders and DOM helpers shared by the specs.
import { Component, Provider } from '@angular/core';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { Routes, provideRouter, withComponentInputBinding } from '@angular/router';
import { authInterceptor } from '../app/auth/auth.interceptor';

export const SESSION_KEY = 'shopkube.session';
export const TOKEN = 'aaa.bbb.ccc';

export interface StoredSession { token: string; username: string; expiresAt: string; roles: string[]; }

export const inFuture = (ms = 3_600_000): string => new Date(Date.now() + ms).toISOString();
export const inPast = (ms = 1000): string => new Date(Date.now() - ms).toISOString();

export const aSession = (o: Partial<StoredSession> = {}): StoredSession =>
  ({ token: TOKEN, username: 'alice', expiresAt: inFuture(), roles: ['CUSTOMER'], ...o });

export const aLoginResponse = (o: Partial<StoredSession> = {}) =>
  ({ token: TOKEN, expiresAt: inFuture(), roles: ['CUSTOMER'], ...o });

export const seedSession = (o: Partial<StoredSession> = {}): StoredSession => {
  const s = aSession(o);
  sessionStorage.setItem(SESSION_KEY, JSON.stringify(s));
  return s;
};

export const aProduct = (o = {}) => ({ id: 1, name: 'Widget', price: 9.99, stock: 5, emoji: 'W', ...o });
export const aCart = (items: { productId: number; name: string; qty: number; price: number }[] = []) => ({
  user: 'alice',
  items: items.map(i => ({ ...i, emoji: 'x', lineTotal: i.price * i.qty })),
  total: items.reduce((t, i) => t + i.price * i.qty, 0),
});
export const anOrder = (o = {}) => ({
  orderId: 7, user: 'alice', items: [], total: 9.99, status: 'CONFIRMED', createdAt: '2026-12-10T10:00:00Z', servedBy: 'pod-1', ...o,
});

@Component({ selector: 'test-blank', standalone: true, template: 'blank' })
export class BlankComponent {}

/** Providers that mirror main.ts: router with input binding, HttpClient with the auth interceptor, HTTP stubs. */
export const authTestProviders = (routes: Routes = [{ path: '', component: BlankComponent }, { path: 'login', component: BlankComponent }, { path: 'register', component: BlankComponent }]): Provider[] => [
  provideRouter(routes, withComponentInputBinding()),
  provideHttpClient(withInterceptors([authInterceptor])),
  provideHttpClientTesting(),
];

export const clearBrowserStorage = (): void => {
  sessionStorage.clear();
  localStorage.clear();
};

/** Find the input that a visible <label> names. */
export const field = (root: HTMLElement, label: RegExp | string): HTMLInputElement => {
  const labels = Array.from(root.querySelectorAll('label'));
  const l = labels.find(x => (typeof label === 'string' ? x.textContent?.trim() === label : label.test(x.textContent ?? '')));
  if (!l) throw new Error(`no label ${label}`);
  const id = l.getAttribute('for');
  const el = (id ? root.querySelector(`#${id}`) : l.querySelector('input')) as HTMLInputElement | null;
  if (!el) throw new Error(`no input for label ${label}`);
  return el;
};

export const type = (el: HTMLInputElement, value: string): void => {
  el.value = value;
  el.dispatchEvent(new Event('input', { bubbles: true }));
  el.dispatchEvent(new Event('change', { bubbles: true }));
};

export const blur = (el: HTMLElement): void => { el.dispatchEvent(new Event('blur', { bubbles: true })); };

export const submitButton = (root: HTMLElement): HTMLButtonElement =>
  root.querySelector('button[type=submit]') as HTMLButtonElement;

export const textOf = (root: HTMLElement): string => (root.textContent ?? '').replace(/\s+/g, ' ');

import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { HttpTestingController, TestRequest } from '@angular/common/http/testing';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ShopComponent } from './shop.component';
import { AuthService } from '../auth/auth.service';
import {
  BlankComponent, SESSION_KEY, aCart, aLoginResponse, aProduct, anOrder, authTestProviders, clearBrowserStorage, seedSession, textOf,
} from '../../testing/auth-test-helpers';

describe('ShopComponent', () => {
  let ctl: HttpTestingController;
  let router: Router;
  let auth: AuthService;
  let harness: RouterTestingHarness;
  let el: HTMLElement;

  const mount = async () => {
    TestBed.configureTestingModule({
      providers: authTestProviders([
        { path: '', component: ShopComponent },
        { path: 'login', component: BlankComponent },
        { path: 'register', component: BlankComponent },
      ]),
    });
    ctl = TestBed.inject(HttpTestingController);
    router = TestBed.inject(Router);
    auth = TestBed.inject(AuthService);
    harness = await RouterTestingHarness.create();
    await harness.navigateByUrl('/');
    el = harness.routeNativeElement as HTMLElement;
    harness.detectChanges();
  };
  const settle = async () => { await harness.fixture.whenStable(); harness.detectChanges(); };
  const flushIfOpen = (req: TestRequest, body: unknown, opts?: { status: number; statusText: string }) => {
    if (!req.cancelled) { req.flush(body as object, opts); }
  };
  /** Answer the three initial calls of a logged-in shop. */
  const loadShop = async (cart = aCart(), orders: unknown[] = [], products: unknown[] = [aProduct()]) => {
    ctl.expectOne('/api/products').flush(products);
    ctl.expectOne('/api/cart/me').flush(cart);
    ctl.expectOne('/api/orders/me').flush(orders);
    await settle();
  };
  const buttonByText = (re: RegExp) => Array.from(el.querySelectorAll('button')).find(b => re.test(b.textContent ?? ''))!;
  const err = (status: number) => ({ status, statusText: 'x' });

  beforeEach(() => clearBrowserStorage());
  afterEach(() => { vi.restoreAllMocks(); clearBrowserStorage(); });

  describe('logged out', () => {
    // REQ-003 AC-8 BR-1
    it('shows products and Log in links, and sends no cart or order request', async () => {
      await mount();
      ctl.expectOne('/api/products').flush([aProduct()]);
      await settle();
      expect(textOf(el)).toContain('Widget');
      expect(textOf(el)).toContain('Log in to see your cart');
      expect(textOf(el)).toContain('Log in to see your orders');
      const links = Array.from(el.querySelectorAll('aside a')).filter(a => a.getAttribute('href') === '/login');
      expect(links.length).toBe(2);
      ctl.expectNone(r => /\/api\/(cart|orders)/.test(r.url));
      ctl.verify();
    });

    // REQ-003 AC-9 BR-1
    it('Add to cart goes to /login?returnUrl=/ with no request and no auto-add', async () => {
      await mount();
      ctl.expectOne('/api/products').flush([aProduct()]);
      await settle();
      buttonByText(/add to cart/i).click();
      await settle();
      const tree = router.parseUrl(router.url);
      expect(tree.root.children['primary'].segments.map(s => s.path)).toEqual(['login']);
      expect(tree.queryParams['returnUrl']).toBe('/');
      ctl.expectNone(r => /\/api\/cart/.test(r.url));
      ctl.verify();
    });

    // REQ-003 AC-10
    it('has no Shopper input', async () => {
      await mount();
      ctl.expectOne('/api/products').flush([]);
      await settle();
      expect(el.querySelector('input')).toBeNull();
      expect(textOf(el)).not.toContain('Shopper');
    });
  });

  describe('logged in', () => {
    beforeEach(() => seedSession());

    // REQ-003 AC-1 AC-10
    it('loads the own cart and orders from the me routes with an empty state', async () => {
      await mount();
      await loadShop();
      expect(textOf(el)).toContain('Cart is empty.');
      expect(textOf(el)).toContain('No orders yet.');
      expect(textOf(el)).not.toContain('Shopper');
      expect(el.querySelector('input')).toBeNull();
    });

    // REQ-003 AC-2
    it('shows the cart items and orders', async () => {
      await mount();
      await loadShop(aCart([{ productId: 1, name: 'Widget', qty: 2, price: 5 }]), [anOrder()]);
      expect(textOf(el)).toContain('Widget × 2');
      expect(textOf(el)).toContain('#7');
    });

    // REQ-003 AC-10
    it('add posts to /api/cart/me/items and confirms', async () => {
      await mount();
      await loadShop();
      buttonByText(/add to cart/i).click();
      const req = ctl.expectOne('/api/cart/me/items');
      expect(req.request.method).toBe('POST');
      expect(req.request.body).toEqual({ productId: 1, qty: 1 });
      req.flush(aCart([{ productId: 1, name: 'Widget', qty: 1, price: 9.99 }]));
      await settle();
      expect(textOf(el)).toContain('Added Widget');
      expect(textOf(el)).toContain('Widget × 1');
    });

    // REQ-003 AC-10
    it('remove deletes /api/cart/me/items/{productId}', async () => {
      await mount();
      await loadShop(aCart([{ productId: 1, name: 'Widget', qty: 1, price: 9.99 }]));
      (el.querySelector('aside button.link') as HTMLButtonElement).click();
      const req = ctl.expectOne('/api/cart/me/items/1');
      expect(req.request.method).toBe('DELETE');
      req.flush(aCart());
      await settle();
      expect(textOf(el)).toContain('Cart is empty.');
    });

    // REQ-003 AC-10
    it('checkout posts /api/orders/me/checkout, confirms and refreshes', async () => {
      await mount();
      await loadShop(aCart([{ productId: 1, name: 'Widget', qty: 1, price: 9.99 }]));
      buttonByText(/checkout/i).click();
      const req = ctl.expectOne('/api/orders/me/checkout');
      expect(req.request.method).toBe('POST');
      req.flush(anOrder({ orderId: 12 }));
      await settle();
      expect(textOf(el)).toContain('Order #12 confirmed!');
      ctl.expectOne('/api/cart/me').flush(aCart());
      ctl.expectOne('/api/orders/me').flush([anOrder({ orderId: 12 })]);
      ctl.match('/api/products').forEach(r => r.flush([aProduct()]));
      await settle();
      expect(textOf(el)).toContain('#12');
    });

    // REQ-003 AC-20
    it.each([
      [400, { error: 'qty must be positive' }, 'qty must be positive'],
      [404, { error: 'product not found' }, 'product not found'],
      [409, { error: 'insufficient stock' }, 'insufficient stock'],
      [502, { error: 'cart unavailable' }, 'cart unavailable'],
      [502, '<html>Bad Gateway</html>', 'Backend error (502)'],
    ])('add failing with %i shows the text and keeps the session', async (status, body, shown) => {
      await mount();
      await loadShop();
      buttonByText(/add to cart/i).click();
      ctl.expectOne('/api/cart/me/items').flush(body, err(status));
      await settle();
      const msg = el.querySelector('.msg.err');
      expect(msg?.textContent).toContain(shown);
      expect(msg?.innerHTML).not.toContain('<html');
      expect(auth.isLoggedIn()).toBe(true);
      expect(sessionStorage.getItem(SESSION_KEY)).not.toBeNull();
      expect(router.url).toBe('/');
    });

    // REQ-003 AC-20 SEC-5
    it('renders server error HTML as text, cut to 200 characters', async () => {
      await mount();
      await loadShop();
      buttonByText(/add to cart/i).click();
      ctl.expectOne('/api/cart/me/items').flush({ error: `<img src=x onerror=alert(1)>${'y'.repeat(400)}` }, err(400));
      await settle();
      expect(el.querySelector('img')).toBeNull();
      expect((el.querySelector('.msg.err')?.textContent ?? '').trim().length).toBeLessThanOrEqual(200);
    });

    // REQ-003 NFR availability: auth outage does not affect shop calls
    it('shop calls work while auth-service answers 503', async () => {
      await mount();
      await loadShop();
      auth.login('x', 'y').subscribe({ error: () => undefined });
      ctl.expectOne('/api/auth/login').flush({ error: 'Service unavailable' }, err(503));
      buttonByText(/add to cart/i).click();
      ctl.expectOne('/api/cart/me/items').flush(aCart([{ productId: 1, name: 'Widget', qty: 1, price: 9.99 }]));
      await settle();
      expect(textOf(el)).toContain('Added Widget');
    });

    // REQ-003 AC-14
    it('a 401 on the cart clears the session and panels, redirects once and shows no replay', async () => {
      await mount();
      ctl.expectOne('/api/products').flush([aProduct()]);
      ctl.expectOne('/api/cart/me').flush({ error: 'Unauthorized' }, err(401));
      ctl.expectOne('/api/orders/me').flush({ error: 'Unauthorized' }, err(401));
      await settle();
      expect(auth.session()).toBeNull();
      expect(sessionStorage.getItem(SESSION_KEY)).toBeNull();
      const tree = router.parseUrl(router.url);
      expect(tree.root.children['primary'].segments.map(s => s.path)).toEqual(['login']);
      expect(tree.queryParams['reason']).toBe('expired');
      ctl.expectNone(r => /\/api\/(cart|orders)/.test(r.url));
    });

    // REQ-003 AC-15
    it('logout clears cart, orders and messages and shows the Log in links', async () => {
      await mount();
      await loadShop(aCart([{ productId: 1, name: 'Gadget', qty: 1, price: 3 }]), [anOrder({ orderId: 99 })]);
      buttonByText(/add to cart/i).click();
      ctl.expectOne('/api/cart/me/items').flush(aCart([{ productId: 1, name: 'Gadget', qty: 2, price: 3 }]));
      await settle();
      expect(el.querySelector('.msg')).not.toBeNull();
      auth.logout();
      await settle();
      expect(textOf(el)).not.toContain('Gadget');
      expect(textOf(el)).not.toContain('#99');
      expect(el.querySelector('.msg')).toBeNull();
      expect(textOf(el)).toContain('Log in to see your cart');
      expect(sessionStorage.getItem(SESSION_KEY)).toBeNull();
      ctl.expectNone(r => /\/api\/(cart|orders)/.test(r.url));
    });

    // REQ-003 AC-16
    it('discards a cart response that arrives after logout', async () => {
      await mount();
      ctl.expectOne('/api/products').flush([aProduct()]);
      const cartReq = ctl.expectOne('/api/cart/me');
      const ordersReq = ctl.expectOne('/api/orders/me');
      auth.logout();
      await settle();
      flushIfOpen(cartReq, aCart([{ productId: 1, name: 'AliceSecret', qty: 1, price: 3 }]));
      flushIfOpen(ordersReq, [anOrder({ orderId: 4242 })]);
      await settle();
      expect(textOf(el)).not.toContain('AliceSecret');
      expect(textOf(el)).not.toContain('4242');
    });

    // REQ-003 AC-16
    it('discards a late alice response after bob logs in', async () => {
      await mount();
      ctl.expectOne('/api/products').flush([aProduct()]);
      const aliceCart = ctl.expectOne('/api/cart/me');
      const aliceOrders = ctl.expectOne('/api/orders/me');
      auth.logout();
      await settle();
      auth.login('bob', 'Passw0rd1').subscribe();
      ctl.expectOne('/api/auth/login').flush(aLoginResponse());
      await settle();
      const bobCart = ctl.expectOne(r => r.url === '/api/cart/me' && !r.cancelled);
      const bobOrders = ctl.expectOne(r => r.url === '/api/orders/me' && !r.cancelled);
      flushIfOpen(aliceCart, aCart([{ productId: 1, name: 'AliceSecret', qty: 1, price: 3 }]));
      flushIfOpen(aliceOrders, [anOrder({ orderId: 4242 })]);
      bobCart.flush(aCart([{ productId: 1, name: 'BobItem', qty: 1, price: 3 }]));
      bobOrders.flush([]);
      ctl.match('/api/products').forEach(r => r.flush([aProduct()]));
      await settle();
      expect(textOf(el)).not.toContain('AliceSecret');
      expect(textOf(el)).not.toContain('4242');
      expect(textOf(el)).toContain('BobItem');
    });

    // REQ-003 AC-8: logging in later loads data
    it('loads cart and orders when a session appears', async () => {
      sessionStorage.clear();
      await mount();
      ctl.expectOne('/api/products').flush([aProduct()]);
      auth.login('alice', 'Passw0rd1').subscribe();
      ctl.expectOne('/api/auth/login').flush(aLoginResponse());
      await settle();
      ctl.expectOne('/api/cart/me').flush(aCart([{ productId: 1, name: 'Widget', qty: 1, price: 1 }]));
      ctl.expectOne('/api/orders/me').flush([]);
      await settle();
      expect(textOf(el)).toContain('Widget × 1');
    });
  });
});

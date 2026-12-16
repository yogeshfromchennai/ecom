import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { describe, expect, it, beforeEach } from 'vitest';
import { ShopService } from './shop.service';

describe('ShopService own-data routes (REQ-003 AC-10)', () => {
  let shop: ShopService;
  let ctl: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    shop = TestBed.inject(ShopService);
    ctl = TestBed.inject(HttpTestingController);
  });

  // REQ-003 AC-10
  it('GET /api/cart/me', () => {
    shop.cart().subscribe();
    expect(ctl.expectOne('/api/cart/me').request.method).toBe('GET');
  });

  // REQ-003 AC-10
  it('POST /api/cart/me/items with productId and qty 1', () => {
    shop.addToCart(3).subscribe();
    const req = ctl.expectOne('/api/cart/me/items');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ productId: 3, qty: 1 });
  });

  // REQ-003 AC-10
  it('DELETE /api/cart/me/items/{productId}', () => {
    shop.removeFromCart(3).subscribe();
    expect(ctl.expectOne('/api/cart/me/items/3').request.method).toBe('DELETE');
  });

  // REQ-003 AC-10
  it('POST /api/orders/me/checkout', () => {
    shop.checkout().subscribe();
    const req = ctl.expectOne('/api/orders/me/checkout');
    expect(req.request.method).toBe('POST');
  });

  // REQ-003 AC-10
  it('GET /api/orders/me', () => {
    shop.orders().subscribe();
    expect(ctl.expectOne('/api/orders/me').request.method).toBe('GET');
  });

  // REQ-003 AC-8 BR-1
  it('GET /api/products stays public', () => {
    shop.products().subscribe();
    expect(ctl.expectOne('/api/products').request.method).toBe('GET');
  });
});

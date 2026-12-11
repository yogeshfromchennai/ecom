import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';

export interface Product { id: number; name: string; price: number; stock: number; emoji: string; }
export interface CartItem { productId: number; name: string; emoji: string; price: number; qty: number; lineTotal: number; }
export interface Cart { user: string; items: CartItem[]; total: number; }
export interface Order { orderId: number; user: string; items: CartItem[]; total: number; status: string; createdAt: string; servedBy: string; }

/** Talks to the backend microservices through the nginx gateway at /api. */
@Injectable({ providedIn: 'root' })
export class ShopService {
  private http = inject(HttpClient);

  products(): Observable<Product[]> { return this.http.get<Product[]>('/api/products'); }

  cart(user: string): Observable<Cart> { return this.http.get<Cart>(`/api/cart/${enc(user)}`); }
  addToCart(user: string, productId: number): Observable<Cart> {
    return this.http.post<Cart>(`/api/cart/${enc(user)}/items`, { productId, qty: 1 });
  }
  removeFromCart(user: string, productId: number): Observable<Cart> {
    return this.http.delete<Cart>(`/api/cart/${enc(user)}/items/${productId}`);
  }

  orders(user: string): Observable<Order[]> { return this.http.get<Order[]>(`/api/orders/${enc(user)}`); }
  checkout(user: string): Observable<Order> { return this.http.post<Order>(`/api/orders/${enc(user)}/checkout`, {}); }
}

const enc = (s: string) => encodeURIComponent(s.trim() || 'guest');

import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { CurrencyPipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { HttpErrorResponse } from '@angular/common/http';
import { Cart, Order, Product, ShopService } from './shop.service';

@Component({
  selector: 'app-root',
  standalone: true,
  imports: [CurrencyPipe, FormsModule],
  templateUrl: './app.component.html',
  styleUrl: './app.component.css',
  changeDetection: ChangeDetectionStrategy.Eager,
})
export class AppComponent implements OnInit {
  private shop = inject(ShopService);

  user = 'alice';
  products = signal<Product[]>([]);
  cart = signal<Cart>({ user: '', items: [], total: 0 });
  orders = signal<Order[]>([]);
  message = signal<{ text: string; ok: boolean } | null>(null);

  ngOnInit(): void { this.refreshAll(); }

  refreshAll(): void {
    this.shop.products().subscribe({ next: p => this.products.set(p), error: e => this.fail(e) });
    this.refreshUser();
  }

  refreshUser(): void {
    this.shop.cart(this.user).subscribe({ next: c => this.cart.set(c), error: e => this.fail(e) });
    this.shop.orders(this.user).subscribe({ next: o => this.orders.set(o), error: e => this.fail(e) });
  }

  onUserChange(): void { this.message.set(null); this.refreshUser(); }

  add(p: Product): void {
    this.shop.addToCart(this.user, p.id).subscribe({
      next: c => { this.cart.set(c); this.say(`Added ${p.name}`, true); },
      error: e => this.fail(e),
    });
  }

  remove(productId: number): void {
    this.shop.removeFromCart(this.user, productId).subscribe({ next: c => this.cart.set(c), error: e => this.fail(e) });
  }

  checkout(): void {
    this.shop.checkout(this.user).subscribe({
      next: o => { this.say(`Order #${o.orderId} confirmed!`, true); this.refreshAll(); },
      error: e => { this.fail(e); this.refreshAll(); },
    });
  }

  private say(text: string, ok: boolean): void { this.message.set({ text, ok }); }
  private fail(e: HttpErrorResponse): void { this.say(e.error?.error ?? `Backend error (${e.status})`, false); }
}

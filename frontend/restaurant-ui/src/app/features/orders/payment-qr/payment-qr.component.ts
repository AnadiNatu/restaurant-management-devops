import { CommonModule } from "@angular/common";
import { Component, OnInit, inject, DestroyRef, signal, computed } from "@angular/core";
import { RouterLink, ActivatedRoute } from "@angular/router";
import { Subscription, timer, switchMap, catchError, EMPTY, takeWhile, tap } from "rxjs";
import { OrderResponse, PaymentQrResponse } from "../../../core/models/model";
import { OrderService, PaymentService } from "../../../core/services/api.service";
import { ToastService } from "../../../core/services/toast.service";
import { HttpErrorResponse } from "@angular/common/http";

const MAX_POLL_FAILURES = 5;

@Component({
  selector: 'app-payment-qr',
  standalone: true,
  imports: [CommonModule, RouterLink],
  templateUrl: './payment-qr.component.html',
  styleUrl: './payment-qr.component.css'
})
export class PaymentQrComponent implements OnInit {
    private route      = inject(ActivatedRoute);
  private orderSvc   = inject(OrderService);
  private paymentSvc = inject(PaymentService);
  private toast      = inject(ToastService);
  private destroyRef = inject(DestroyRef);

  orderId = Number(this.route.snapshot.paramMap.get('id'));

  loading     = signal(true);
  working     = signal(false);
  order       = signal<OrderResponse | null>(null);
  qr          = signal<PaymentQrResponse | null>(null);
  paid        = signal(false);
  expired     = signal(false);
  error       = signal<string | null>(null);
  secondsLeft = signal(0);

  countdown = computed(() => {
    const s = this.secondsLeft();
    return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
  });

  private pollSub?: Subscription;
  private tickSub?: Subscription;
  private pollFailures = 0;

  ngOnInit(): void {
    this.destroyRef.onDestroy(() => this.stopTimers());
    this.load();
  }

  load(): void {
    this.error.set(null);
    this.loading.set(true);
    this.orderSvc.getById(this.orderId).subscribe({
      next: order => {
        this.order.set(order);
        this.loading.set(false);
        if (order.status === 'PAID') { this.paid.set(true); return; }
        if (order.status === 'BILLED') { this.generateQr(); }
      },
      error: (err: HttpErrorResponse) => {
        this.loading.set(false);
        this.error.set(this.describe(err));
      }
    });
  }

  retry(): void {
    this.error.set(null);
    if (this.order()?.status === 'BILLED') {
      this.generateQr();
    } else {
      this.generateBillAndQr();
    }
  }

  generateBillAndQr(): void {
    this.error.set(null);
    this.working.set(true);
    this.orderSvc.generateBill(this.orderId).subscribe({
      next: () => {
        this.order.update(o => o ? { ...o, status: 'BILLED' as OrderResponse['status'] } : o);
        this.generateQr();
      },
      error: (err: HttpErrorResponse) => {
        this.working.set(false);
        this.error.set(this.describe(err));
      }
    });
  }

  generateQr(): void {
    this.error.set(null);
    this.working.set(true);
    this.expired.set(false);
    this.paymentSvc.createQr(this.orderId).subscribe({
      next: res => { this.working.set(false); this.applyQr(res); },
      error: (err: HttpErrorResponse) => {
        this.working.set(false);
        this.error.set(this.describe(err));
      }
    });
  }

  private describe(err: HttpErrorResponse): string {
    console.error('[PAYMENT QR]', err.status, err.url, err.error);
    if (err?.status === 403) {
      return 'You do not have permission to collect payments for this order.';
    }
    return err?.error?.message
      || `Request failed (HTTP ${err?.status ?? '?'}). Check the Network tab and the server log.`;
  }

  private applyQr(res: PaymentQrResponse): void {
    this.qr.set(res);
    if (res.status === 'PAID') { this.onPaid(); return; }
    this.startCountdown(res.expiresAt);
    this.startPolling();
  }

  private startCountdown(expiresAt: string): void {
    this.tickSub?.unsubscribe();
    const end = new Date(expiresAt).getTime();
    this.tickSub = timer(0, 1000).subscribe(() => {
      const left = Math.max(0, Math.floor((end - Date.now()) / 1000));
      this.secondsLeft.set(left);
      if (left === 0 && !this.paid()) { this.expired.set(true); }
    });
  }

  private startPolling(): void {
    this.pollSub?.unsubscribe();
    this.pollFailures = 0;

    this.pollSub = timer(3000, 3000).pipe(
      switchMap(() => this.paymentSvc.getStatus(this.orderId).pipe(
        tap(() => { this.pollFailures = 0; }),
        catchError((err: HttpErrorResponse) => {
          this.pollFailures++;
          if (err.status === 401 || err.status === 403 || this.pollFailures >= MAX_POLL_FAILURES) {
            this.error.set(this.describe(err));
            this.stopTimers();
          }
          return EMPTY;
        })
      )),
      takeWhile(s => s.paymentStatus === 'CREATED', true)
    ).subscribe(s => {
      if (s.paid) {
        this.onPaid();
      } else if (s.paymentStatus === 'EXPIRED' || s.paymentStatus === 'CANCELLED') {
        this.expired.set(true);
      }
    });
  }

  private onPaid(): void {
    if (this.paid()) return;
    this.paid.set(true);
    this.expired.set(false);
    this.error.set(null);
    this.stopTimers();
    this.order.update(o => o ? { ...o, status: 'PAID' as OrderResponse['status'] } : o);
    this.toast.success('Payment received. Order marked as PAID.');
  }

  private stopTimers(): void {
    this.pollSub?.unsubscribe();
    this.tickSub?.unsubscribe();
  }

}
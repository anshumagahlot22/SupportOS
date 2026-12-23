import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router } from '@angular/router';
import { AuthService } from '../../core/auth.service';
import { User } from '../../core/models';

@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  selector: 'app-login',
  imports: [ReactiveFormsModule],
  templateUrl: './login.component.html',
  styleUrl: './login.component.scss',
})
export class LoginComponent {
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly fb = inject(FormBuilder).nonNullable;

  readonly mode = signal<'signin' | 'register'>('signin');
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);

  readonly form = this.fb.group({
    fullName: [''],
    email: ['', [Validators.required, Validators.email]],
    password: ['', [Validators.required, Validators.minLength(8)]],
  });

  switchMode(mode: 'signin' | 'register'): void {
    this.mode.set(mode);
    this.error.set(null);
  }

  submit(): void {
    const { fullName, email, password } = this.form.getRawValue();
    if (this.form.invalid || (this.mode() === 'register' && !fullName.trim())) {
      this.form.markAllAsTouched();
      this.error.set('Fill in every field. Passwords have at least 8 characters.');
      return;
    }
    this.busy.set(true);
    this.error.set(null);
    const request = this.mode() === 'signin' ? this.auth.login(email, password) : this.auth.register(fullName.trim(), email, password);
    request.subscribe({
      next: (user: User) => this.router.navigate([user.role === 'CUSTOMER' ? '/chat' : '/console']),
      error: (e) => {
        this.busy.set(false);
        this.error.set(e?.status === 401 ? 'Wrong email or password.' : (e?.error?.message ?? 'Something went wrong. Try again.'));
      },
    });
  }
}

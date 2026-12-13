import { Injectable, inject, signal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { firstValueFrom } from 'rxjs';

export interface TeamInfo { id: number; code: string; name: string; active: boolean; }

export interface AuthState {
  authenticated: boolean;
  setupRequired: boolean;
  username: string | null;
  role: 'ADMIN' | 'USER' | 'TEST' | null;
  /** Manages teams and shared definitions; acts as the admin of the selected team. */
  superAdmin?: boolean;
  /** Every screen waits until a new password is set (first sign-in with a given password). */
  mustChangePassword?: boolean;
  team?: TeamInfo;
  memberId?: string;
  memberName?: string;
  csrfToken: string;
}

@Injectable({ providedIn: 'root' })
export class AuthService {
  passwordChanged = signal(false);
  private http = inject(HttpClient);
  readonly state = signal<AuthState | null>(null);
  readonly loaded = signal(false);
  readonly connectionError = signal('');

  async refresh(): Promise<void> {
    try {
      this.state.set(await firstValueFrom(this.http.get<AuthState>('/api/auth/session')));
      this.connectionError.set('');
    } catch {
      this.connectionError.set('SprintBoard servisine bağlanılamadı. Sayfayı yenileyin.');
    } finally { this.loaded.set(true); }
  }

  isAdmin(): boolean { return this.state()?.role === 'ADMIN'; }
  isSuperAdmin(): boolean { return !!this.state()?.superAdmin; }
  /** Test accounts only look around: no leave, overtime or capacity details and no own requests. */
  isTest(): boolean { return this.state()?.role === 'TEST'; }
  canWork(task: {assignments:{memberId:string}[]}): boolean {return this.isAdmin() || !this.isTest() && !!this.state()?.memberId && task.assignments.some(a=>a.memberId===this.state()?.memberId);}
  csrfToken(): string { return this.state()?.csrfToken || ''; }
}

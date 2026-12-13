import { Component, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AuthService } from './auth.service';

@Component({
  selector: 'app-auth',
  standalone: true,
  imports: [FormsModule],
  template: `
    <main class="auth-page">
      <div class="auth-brand"><span class="brand-mark">S</span><span><strong>SprintBoard</strong><small>SPRINT YÖNETİMİ</small></span></div>
      <section class="auth-card">
          <span class="eyebrow">GÜVENLİ GİRİŞ</span><h1>SprintBoard’a giriş yap</h1>
          @if (auth.passwordChanged()) { <p class="notice" role="status">Şifreniz değiştirildi. Tüm oturumlarınız kapatıldı; yeni şifrenizle giriş yapın.</p> }
          <p>Sprintleri, ekibi ve raporları görüntülemek için hesabınla oturum aç.</p>
          <form class="form-grid" action="/login" method="post" ngNoForm (submit)="signingIn = true">
            <input type="hidden" name="_csrf" [value]="auth.csrfToken()">
            <label class="field">Kullanıcı adı<input name="username" autocomplete="username" required autofocus></label>
            <label class="field">Şifre<input name="password" type="password" autocomplete="current-password" required></label>
            <button class="btn primary auth-submit" type="submit" [attr.aria-busy]="signingIn">{{ signingIn ? 'Giriş yapılıyor…' : 'Giriş yap' }}</button>
          </form>
          @if (loginFailed) { <p class="auth-error" role="alert">Kullanıcı adı veya şifre hatalı.</p> }
        @if (error) { <p class="auth-error" role="alert">{{ error }}</p> }
      </section>
      <p class="auth-footer">Yerel kurulum · Veriler bu bilgisayarda saklanır</p>
    </main>
  `,
})
export class AuthComponent {
  auth = inject(AuthService);
  signingIn = false;
  error = '';
  get loginFailed(): boolean { return window.location.hash.includes('error=1'); }
}

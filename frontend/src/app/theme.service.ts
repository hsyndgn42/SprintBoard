import { Injectable, signal } from '@angular/core';

export type Theme = 'light' | 'dark';
const KEY = 'sb-theme';

/**
 * The first paint already has the right theme because index.html applies it before
 * Angular starts; this service only keeps the toggle and the stored choice in sync.
 * Until someone picks a theme, the operating system preference is followed live.
 */
@Injectable({ providedIn: 'root' })
export class ThemeService {
  private media = window.matchMedia('(prefers-color-scheme: dark)');
  readonly theme = signal<Theme>(this.initial());

  constructor() {
    this.apply(this.theme());
    this.media.addEventListener('change', event => { if (!this.stored()) this.set(event.matches ? 'dark' : 'light', false); });
  }

  toggle(): void { this.set(this.theme() === 'dark' ? 'light' : 'dark', true); }

  private set(theme: Theme, remember: boolean): void {
    if (remember) { try { localStorage.setItem(KEY, theme); } catch { /* Private mode: the choice lasts for this page only. */ } }
    this.theme.set(theme);
    this.apply(theme);
  }
  private stored(): Theme | null {
    try { const value = localStorage.getItem(KEY); return value === 'dark' || value === 'light' ? value : null; } catch { return null; }
  }
  private initial(): Theme { return this.stored() ?? (this.media.matches ? 'dark' : 'light'); }
  private apply(theme: Theme): void {
    document.documentElement.dataset['theme'] = theme;
    document.querySelector('meta[name="theme-color"]')?.setAttribute('content', theme === 'dark' ? '#161e29' : '#f3f6fb');
  }
}

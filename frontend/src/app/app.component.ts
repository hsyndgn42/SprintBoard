import { ChangeDetectorRef, Component, HostListener, OnDestroy, OnInit, inject, effect } from '@angular/core';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { ApiService } from './api.service';
import { AuthService } from './auth.service';
import { AuthComponent } from './auth.component';
import { PasswordChangeComponent } from './password-change.component';
import { SbToastHostComponent } from './shared/sb-toast';
import { SbBreadcrumbComponent } from './shared/sb-breadcrumb.component';
import { SbApprovalBellComponent } from './shared/sb-approval-bell.component';
import { ThemeService } from './theme.service';

@Component({
  selector: 'app-root',
  standalone: true,
  imports: [RouterOutlet, RouterLink, RouterLinkActive, AuthComponent, PasswordChangeComponent, SbToastHostComponent, SbBreadcrumbComponent, SbApprovalBellComponent],
  template: `
    @if (!auth.loaded()) {
      <div class="loading auth-loading">SprintBoard açılıyor…</div>
    } @else if (auth.connectionError()) {
      <div class="auth-page"><div class="card empty"><strong>Bağlantı kurulamadı</strong>{{ auth.connectionError() }}<br><button class="btn" (click)="auth.refresh()">Tekrar dene</button></div></div>
    } @else if (!auth.state()?.authenticated) {
      <app-auth></app-auth>
    } @else if (auth.state()?.mustChangePassword) {
      <app-password-change [forced]="true"></app-password-change>
    } @else {
    <button class="skip-link" type="button" [attr.inert]="narrow && menuOpen ? '' : null" (click)="focusMain()">Ana içeriğe geç</button>
    <div class="app-shell" [class.viewer-mode]="!auth.isAdmin()">
      <aside class="sidebar" id="primary-navigation" aria-label="Ana gezinme" [class.open]="menuOpen" [attr.inert]="narrow && !menuOpen ? '' : null" [attr.role]="narrow && menuOpen ? 'dialog' : null" [attr.aria-modal]="narrow && menuOpen ? 'true' : null">
        <button class="nav-close btn small" type="button" (click)="closeMenu()" aria-label="Menüyü kapat">Kapat ×</button>
        <a class="brand" routerLink="/overview" aria-label="SprintBoard genel bakışına dön" title="Genel bakışa dön" (click)="closeMenu(true)"><span class="brand-mark">S</span><span><strong>SprintBoard</strong><small>SPRINT YÖNETİMİ</small></span></a>
        <nav>
          @for (group of navGroups; track group.title) {
            <div class="nav-group"><div class="nav-caption">{{ group.title }}</div>
              @for (item of group.items; track item.path) {
                @if ((item.path !== '/settings' || auth.isAdmin()) && (item.path !== '/teams' || auth.isSuperAdmin()) && !(auth.isTest() && (item.path === '/leaves' || item.path === '/overtime' || item.path === '/worklog'))) {
                <a class="nav-link" [routerLink]="item.path" routerLinkActive="active" ariaCurrentWhenActive="page" [routerLinkActiveOptions]="{exact: item.path === '/overview'}" (click)="closeMenu(true)">
                  <span class="nav-icon" aria-hidden="true">{{ item.icon }}</span><span>{{ item.label }}</span>
                </a>
                }
              }
            </div>
          }
        </nav>
      </aside>
      <button type="button" class="sidebar-backdrop" aria-label="Menüyü kapat" tabindex="-1" [class.visible]="menuOpen" (click)="closeMenu()"></button>
      <div class="page-shell" [attr.inert]="narrow && menuOpen ? '' : null">
        <header class="topbar">
          <button type="button" class="mobile-menu icon-button" aria-label="Menüyü aç" aria-controls="primary-navigation" [attr.aria-expanded]="menuOpen" (click)="openMenu()">☰</button>
          <div class="topbar-title"><sb-breadcrumb></sb-breadcrumb><strong>{{ currentTitle }}</strong></div>
          <span class="topbar-spacer"></span><button type="button" class="btn small theme-toggle" (click)="theme.toggle()" [attr.aria-label]="theme.theme()==='dark' ? 'Açık temaya geç' : 'Koyu temaya geç'" [title]="theme.theme()==='dark' ? 'Açık tema' : 'Koyu tema'">@if (theme.theme()==='dark') {<svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><circle cx="12" cy="12" r="4"/><path d="M12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4"/></svg>} @else {<svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M20 14.5A8 8 0 0 1 9.5 4a8 8 0 1 0 10.5 10.5z"/></svg>}</button>@if (auth.isAdmin()) { <sb-approval-bell></sb-approval-bell> }@if (auth.isSuperAdmin()) {<label class="team-switch" title="Çalışılan ekip"><span class="sr-only">Çalışılan ekip</span><select [value]="auth.state()?.team?.id" (change)="switchTeam($event)" [disabled]="switching">@for (team of teams; track team.id) {<option [value]="team.id" [selected]="team.id === auth.state()?.team?.id">{{ team.name }}</option>}</select></label>}<div class="session-identity"><strong>{{ auth.state()?.username }}</strong><small>{{ auth.isSuperAdmin() ? 'Süper yönetici' : auth.isAdmin() ? 'Yönetici' : auth.isTest() ? 'Test · salt okunur' : auth.state()?.memberId ? 'Takım üyesi' : 'Salt okunur kullanıcı' }}</small></div><app-password-change></app-password-change>
          <form action="/logout" method="post"><input type="hidden" name="_csrf" [value]="auth.csrfToken()"><button class="btn small" type="submit">Çıkış</button></form>
        </header>
        <main id="main-content" class="main-content" tabindex="-1"><router-outlet></router-outlet></main>
      </div>
    </div>
    <sb-toast-host></sb-toast-host>
    }
  `,
})
export class AppComponent implements OnInit, OnDestroy {
  api=inject(ApiService);
  constructor(){effect(()=>{const s=this.auth.state();if(s?.authenticated&&!s.mustChangePassword){void this.api.get('/settings').catch(()=>{});if(s.superAdmin)void this.loadTeams();}else this.api.teamName.set('SprintBoard');});}
  teams:{id:number;name:string;active:boolean}[]=[];
  switching=false;
  private async loadTeams(){try{this.teams=(await this.api.get<{id:number;name:string;active:boolean}[]>('/super/teams')).filter(t=>t.active);this.cdr.markForCheck();}catch{this.teams=[];}}
  /** Every page holds the previous team's data, so a full reload is the simplest correct switch. */
  @HostListener('window:sprintboard:teams-changed') teamsChanged(){if(this.auth.isSuperAdmin())void this.loadTeams();}
  async switchTeam(event:Event){
    const id=Number((event.target as HTMLSelectElement).value);if(!id||id===this.auth.state()?.team?.id)return;
    this.switching=true;
    try{await this.api.post('/super/selected-team',{teamId:id});window.location.reload();}
    catch{this.switching=false;this.cdr.markForCheck();}
  }
  private router = inject(Router);
  auth = inject(AuthService);
  theme = inject(ThemeService);
  private cdr=inject(ChangeDetectorRef);
  private breakpoint=window.matchMedia('(max-width:800px)');
  narrow=this.breakpoint.matches;
  private resize=()=>{this.narrow=this.breakpoint.matches;if(!this.narrow)this.closeMenu();this.cdr.markForCheck();};
  ngOnInit(): void { this.breakpoint.addEventListener('change',this.resize);void this.auth.refresh(); }
  ngOnDestroy(){this.breakpoint.removeEventListener('change',this.resize);if(this.menuOpen)document.body.style.overflow=this.previousOverflow;}
  get initials(): string { return (this.auth.state()?.username || 'U').slice(0, 2).toUpperCase(); }
  menuOpen = false;
  private previousOverflow='';
  openMenu(){if(!this.narrow)return;this.previousOverflow=document.body.style.overflow;document.body.style.overflow='hidden';this.menuOpen=true;this.cdr.detectChanges();document.querySelector<HTMLElement>('.nav-close')?.focus();}
  closeMenu(navigating=false){if(!this.menuOpen)return;this.menuOpen=false;document.body.style.overflow=this.previousOverflow;this.cdr.detectChanges();queueMicrotask(()=>{(navigating?document.getElementById('main-content'):document.querySelector<HTMLElement>('.mobile-menu'))?.focus({preventScroll:true});});}
  @HostListener('document:keydown',['$event']) menuKey(event:KeyboardEvent){
    if(!this.narrow||!this.menuOpen)return;
    if(event.key==='Escape'){event.preventDefault();this.closeMenu();}
    if(event.key==='Tab'){
      const controls=Array.from(document.querySelectorAll<HTMLElement>('#primary-navigation button,#primary-navigation a[href]')).filter(e=>e.getClientRects().length>0);
      const first=controls[0],last=controls.at(-1);
      if(event.shiftKey&&document.activeElement===first){event.preventDefault();last?.focus();}
      else if(!event.shiftKey&&document.activeElement===last){event.preventDefault();first?.focus();}
    }
  }
  focusMain(): void { document.getElementById('main-content')?.focus(); }
  navGroups = [
    { title: 'ÜRÜN', items: [
      { path: '/overview', label: 'Genel bakış', icon: '⌂' }, { path: '/roadmap', label: 'Roadmap', icon: '◇' },
      { path: '/backlog', label: 'Backlog', icon: '≡' }, { path: '/sprints', label: 'Sprintler', icon: '▣' },
      { path: '/retro', label: 'Retro', icon: '↺' },
    ] },
    { title: 'EKİP OPERASYONU', items: [
      { path: '/team', label: 'Takım', icon: '●' }, { path: '/leaves', label: 'İzinler', icon: '◷' },
      { path: '/overtime', label: 'Fazla mesai', icon: '◴' }, { path: '/worklog', label: 'Worklog', icon: '⏱' },
    ] },
    { title: 'İÇGÖRÜLER', items: [{ path: '/reports', label: 'Raporlar', icon: '↗' }] },
    { title: 'YÖNETİM', items: [{ path: '/settings', label: 'Ayarlar', icon: '⚙' }, { path: '/teams', label: 'Ekipler', icon: '◫' }] },
  ];
  get currentTitle(): string {
    const segment = this.router.url.split('?')[0].split('/')[1] || 'overview';
    return this.navGroups.flatMap(group => group.items).find(item => item.path === `/${segment}`)?.label || 'Genel bakış';
  }
}

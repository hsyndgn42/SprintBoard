import { ChangeDetectorRef, Component, OnInit, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ApiService } from '../api.service';
import { AuthService } from '../auth.service';

/** Lets the top bar's team switcher pick up created, renamed or deactivated teams. */
export const TEAMS_CHANGED='sprintboard:teams-changed';
interface TeamRow { id: number; code: string; name: string; active: boolean; createdAt: string; users: number; members: number; po: string }

/** Super admin only: every team, its PO and whether it is active. Team data itself is edited inside the team. */
@Component({selector:'app-teams',standalone:true,imports:[FormsModule],template:`
<section class="page-head"><div><span class="eyebrow">SÜPER YÖNETİCİ</span><h1>Ekipler</h1><p>Her ekibin verisi, kullanıcıları ve entegrasyon ayarları ayrıdır. Bir ekipte çalışmak için üst çubuktaki ekip seçiciyi kullanın.</p></div></section>
@if(!auth.isSuperAdmin()){<p class="notice warn" role="alert">Bu sayfa yalnız süper yöneticiye açıktır.</p>} @else {
<section class="card card-pad">
  <h2>Yeni ekip</h2>
  <p class="data-note">Ekip, PO hesabıyla birlikte açılır. PO ilk girişte şifresini değiştirir, ardından üyeleri, kullanıcıları ve entegrasyonları kendisi tanımlar.</p>
  <form class="team-form" (ngSubmit)="create()">
    <label class="field">Ekip kodu<input name="code" [(ngModel)]="draft.code" required maxlength="40" placeholder="ORN: PAYMENT" (input)="draft.code=draft.code.toUpperCase()"><small>Büyük harf, rakam, - ve _ (sonradan değişmez)</small></label>
    <label class="field">Ekip adı<input name="name" [(ngModel)]="draft.name" required maxlength="120"></label>
    <label class="field">PO kullanıcı adı<input name="poUsername" [(ngModel)]="draft.poUsername" required maxlength="80" autocomplete="off"></label>
    <label class="field">PO geçici şifresi<input name="poPassword" type="password" [(ngModel)]="draft.poPassword" required minlength="12" maxlength="72" autocomplete="new-password"><small>En az 12 karakter</small></label>
    <button class="btn primary team-submit" type="submit" [disabled]="busy">Ekibi oluştur</button>
  </form>
  @if(message){<p class="notice" role="status">{{ message }}</p>}
  @if(error){<p class="notice warn" role="alert">{{ error }}</p>}
</section>
<section class="card card-pad teams-list">
  <h2>Ekip listesi</h2>
  @if(loading){<p role="status">Ekipler yükleniyor…</p>} @else {
  <table class="data-table"><thead><tr><th>Kod</th><th>Ad</th><th>PO</th><th>Kullanıcı</th><th>Aktif üye</th><th>Durum</th><th></th></tr></thead><tbody>
    @for(team of teams;track team.id){
      <tr [class.muted]="!team.active">
        <td>{{ team.code }}</td>
        <td>@if(editing===team.id){<input [(ngModel)]="editName" [name]="'name'+team.id" maxlength="120" aria-label="Ekip adı">} @else {{{ team.name }}}</td>
        <td>{{ team.po || '—' }}</td><td>{{ team.users }}</td><td>{{ team.members }}</td>
        <td><span class="status" [class.done]="team.active" [class.undone]="!team.active">{{ team.active ? 'Aktif' : 'Pasif' }}</span>@if(team.id===auth.state()?.team?.id){ <small>· seçili</small>}</td>
        <td><div class="row-actions">
          @if(editing===team.id){<button class="btn small primary" [disabled]="busy" (click)="rename(team)">Kaydet</button><button class="btn small" (click)="editing=0">Vazgeç</button>}
          @else {<button class="btn small" [disabled]="busy" (click)="editing=team.id;editName=team.name">Adı değiştir</button>
          <button class="btn small" [disabled]="busy" (click)="toggle(team)">{{ team.active ? 'Pasife al' : 'Aktifleştir' }}</button>}
        </div></td>
      </tr>
    } @empty {<tr><td colspan="7">Ekip yok.</td></tr>}
  </tbody></table>
  <p class="data-note">Pasif ekibin kullanıcıları giriş yapamaz, Jira/Slack işleri durur; veriler silinmez ve ekip tekrar aktifleştirilebilir.</p>
  }
</section>
}`,styles:[`:host{display:block}.card{margin-top:18px}.team-form{display:grid;grid-template-columns:repeat(auto-fit,minmax(200px,1fr));gap:12px;align-items:start}.team-submit{grid-column:1/-1;justify-self:start}.data-table{width:100%;border-collapse:collapse}.data-table th,.data-table td{text-align:left;padding:10px 8px;border-bottom:1px solid #e5ebf5;vertical-align:middle}.data-table small{color:#687b94}.row-actions{display:flex;gap:6px;flex-wrap:wrap;justify-content:flex-end}tr.muted td{color:#8a9ab0}`]})
export class TeamsComponent implements OnInit {
  auth=inject(AuthService);private api=inject(ApiService);private cdr=inject(ChangeDetectorRef);
  teams:TeamRow[]=[];loading=false;busy=false;error='';message='';editing=0;editName='';
  draft={code:'',name:'',poUsername:'',poPassword:''};
  ngOnInit(){if(this.auth.isSuperAdmin())void this.load();}
  async load(){this.loading=true;try{this.teams=await this.api.get<TeamRow[]>('/super/teams');}catch(e){this.error=String(e);}finally{this.loading=false;this.cdr.markForCheck();}}
  private async run(work:()=>Promise<unknown>,done:string){
    if(this.busy)return;this.busy=true;this.error='';this.message='';
    try{await work();this.message=done;await this.load();window.dispatchEvent(new Event(TEAMS_CHANGED));}
    catch(e){this.error=e instanceof Error?e.message:String(e);}
    finally{this.busy=false;this.cdr.markForCheck();}
  }
  create(){const d=this.draft;return this.run(async()=>{await this.api.post('/super/teams',d);this.draft={code:'',name:'',poUsername:'',poPassword:''};},`${d.name} ekibi oluşturuldu. PO ilk girişte şifresini değiştirecek.`);}
  rename(team:TeamRow){return this.run(async()=>{await this.api.put('/super/teams/'+team.id,{name:this.editName});this.editing=0;},'Ekip adı güncellendi.');}
  toggle(team:TeamRow){
    if(team.active&&!confirm(`${team.name} pasife alınsın mı? Kullanıcıları oturumdan çıkar ve giriş yapamaz; veriler korunur.`))return;
    return this.run(()=>this.api.put('/super/teams/'+team.id,{active:!team.active}),team.active?'Ekip pasife alındı.':'Ekip aktifleştirildi.');
  }
}

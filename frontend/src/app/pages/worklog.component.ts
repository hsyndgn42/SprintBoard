import {Component,ChangeDetectorRef,inject,OnInit,OnDestroy} from '@angular/core';
import {FormsModule} from '@angular/forms';
import {ApiService,SprintSummary,formatDate} from '../api.service';
import {AuthService} from '../auth.service';
interface TokenStatus {configured:boolean;jiraName?:string;displayName?:string;updatedAt?:string}
interface PlanRow {taskId:string;title:string;issueKey:string;routine:boolean;cells:Record<string,number>;unplacedHours:number}
interface Entry {id:string;taskId:string;title:string;issueKey:string;day:string;hours:number;status:string;error:string}
interface Plan {sprintId:string;sprintName:string;hoursPerDay:number;days:string[];rows:PlanRow[];skipped:{taskId:string;title:string;reason:string}[];plannedHours:number;unplacedHours:number;entries:Entry[];loggedElsewhere?:Record<string,number>;tempoWarning?:string}
@Component({selector:'app-worklog',standalone:true,imports:[FormsModule],styles:[`
 .wl-table{overflow-x:auto} table{border-collapse:collapse;width:100%;font-size:13px} th,td{border-bottom:1px solid var(--line,#e5e9f0);padding:6px 8px;text-align:right;white-space:nowrap}
 th:first-child,td:first-child{text-align:left;white-space:normal;min-width:220px} tfoot td{font-weight:600} .muted-cell{color:#9aa5b4}
 .wl-stats{display:flex;gap:18px;flex-wrap:wrap;margin:8px 0 12px} .wl-stats strong{display:block;font-size:20px}
`],template:`
<div class="page-head"><div><span class="eyebrow">EKİP OPERASYONU</span><h1>Worklog</h1><p>Sprintteki işlerinizi gün gün Jira'ya kendi adınıza tek seferde girin.</p></div></div>
@if(!auth.state()?.memberId){<p class="notice warn">Worklog için hesabınızın bir takım üyesine bağlı olması gerekiyor. Yöneticiyle görüşün.</p>}@else{
<section class="card card-pad" style="margin-bottom:18px"><span class="eyebrow">JIRA TOKENI</span>
 @if(token?.configured){<p>Token kayıtlı: <strong>{{token?.displayName||token?.jiraName}}</strong> ({{token?.jiraName}}) · {{time(token?.updatedAt)}}</p>}
 @else{<p class="data-note">Jira'da profil → <em>Personal Access Tokens</em> bölümünden bir token oluşturup buraya yapıştırın. Token şifreli saklanır ve yalnızca sizin worklog'larınızı göndermek için kullanılır.</p>}
 <div class="toolbar"><input type="password" aria-label="Jira kişisel erişim tokenı" autocomplete="off" [(ngModel)]="newToken" [placeholder]="token?.configured?'Yenilemek için yeni tokenı yapıştırın':'Jira kişisel erişim tokenı'" [disabled]="busy" style="min-width:320px">
 <button class="btn primary" [disabled]="busy||!newToken.trim()" (click)="saveToken()">{{token?.configured?'Tokenı yenile':'Tokenı kaydet'}}</button>
 @if(token?.configured){<button class="btn" [disabled]="busy" (click)="deleteToken()">Tokenı sil</button>}</div>
</section>
<section class="card card-pad"><span class="eyebrow">SPRINT WORKLOG</span>
 <div class="toolbar"><label class="field">Sprint<select aria-label="Worklog sprinti" [(ngModel)]="sprintId" (ngModelChange)="loadPlan()" [disabled]="busy">@for(s of sprints;track s.id){<option [value]="s.id">{{s.name}} · {{formatDate(s.start)}}–{{formatDate(s.end)}}</option>}</select></label>
 <button class="btn small" [disabled]="busy||loading" (click)="loadPlan()">Yenile</button></div>
 @if(plan){
 <div class="wl-stats"><div><small>Gönderilecek</small><strong>{{plan.plannedHours}} sa</strong></div><div><small>Gönderildi</small><strong>{{count('SENT')}} kayıt</strong></div><div><small>Sırada</small><strong>{{count('PENDING')+count('SENDING')}} kayıt</strong></div><div><small>Hatalı</small><strong>{{count('FAILED')}} kayıt</strong></div></div>
 <p class="data-note">Çalışma günleri hafta sonu, resmi tatil ve izinleriniz düşülerek günde {{plan.hoursPerDay}} saate kadar doldurulur. BAU işleri (toplantı vb.) her güne eşit yayılır, diğer işler sırayla yerleşir. Daha önce gönderilen veya sıradaki saatler tekrar planlanmaz; Tempo'ya başka yoldan girdiğiniz saatler de günden düşülür.</p>
 @if(plan.tempoWarning){<p class="notice warn">{{plan.tempoWarning}}</p>}
 @if(plan.unplacedHours>0){<p class="notice warn">Atanan eforun {{plan.unplacedHours}} saati sprintin çalışma günlerine sığmadı ve gönderilmeyecek.</p>}
 @for(s of plan.skipped;track s.taskId){<p class="notice warn">{{s.title}}: {{s.reason}}; bu iş için worklog girilemez.</p>}
 @if(plan.rows.length&&plan.plannedHours>0){<div class="wl-table"><table><thead><tr><th>İş</th>@for(d of plan.days;track d){<th>{{dayLabel(d)}}</th>}<th>Toplam</th></tr></thead><tbody>
 @for(r of plan.rows;track r.taskId){<tr><td><strong>{{r.issueKey}}</strong> {{r.title}}</td>@for(d of plan.days;track d){<td [class.muted-cell]="!r.cells[d]">{{r.cells[d]||'–'}}</td>}<td>{{rowTotal(r)}}</td></tr>}
 @if(elsewhereTotal()>0){<tr class="wl-elsewhere"><td>Tempo'da zaten girilmiş</td>@for(d of plan.days;track d){<td [class.muted-cell]="!plan.loggedElsewhere?.[d]">{{plan.loggedElsewhere?.[d]||'–'}}</td>}<td>{{elsewhereTotal()}}</td></tr>}
 </tbody><tfoot><tr><td>Gün toplamı</td>@for(d of plan.days;track d){<td>{{dayTotal(d)}}</td>}<td>{{plan.plannedHours}}</td></tr></tfoot></table></div>
 <div class="toolbar" style="margin-top:12px"><button class="btn primary" [disabled]="busy||!token?.configured" (click)="submit()">Worklog gir</button>@if(!token?.configured){<span class="data-note">Önce tokenınızı kaydedin.</span>}</div>}
 @else if(!plan.entries.length){<p class="muted">Bu sprintte size atanmış, Jira kaydı olan iş bulunamadı.</p>}
 @else{<p class="inline-success">Bu sprintin tüm saatleri gönderildi veya sırada.</p>}
 @if(count('FAILED')){<div class="toolbar"><button class="btn" [disabled]="busy" (click)="retry()">Hatalıları tekrar dene</button><button class="btn" [disabled]="busy" (click)="cancel()">Gönderilmeyenleri iptal et</button></div>
  @for(e of failed;track e.id){<p class="notice warn">{{e.issueKey}} · {{dayLabel(e.day)}} · {{e.hours}} sa: {{e.error}}</p>}}
 @else if(count('PENDING')){<div class="toolbar"><button class="btn" [disabled]="busy" (click)="cancel()">Sıradakileri iptal et</button></div>}
 }
 @if(error){<p class="notice warn" role="alert">{{error}}</p>}@if(message){<p class="inline-success" role="status">{{message}}</p>}
</section>}
`})
export class WorklogComponent implements OnInit,OnDestroy {
 private api=inject(ApiService);private cdr=inject(ChangeDetectorRef);private timer?:ReturnType<typeof setInterval>;private destroyed=false;
 auth=inject(AuthService);formatDate=formatDate;
 token:TokenStatus|null=null;newToken='';sprints:SprintSummary[]=[];sprintId='';plan:Plan|null=null;busy=false;loading=false;error='';message='';
 get failed(){return this.plan?.entries.filter(e=>e.status==='FAILED')||[];}
 count(status:string){return this.plan?.entries.filter(e=>e.status===status).length||0;}
 rowTotal(r:PlanRow){return Object.values(r.cells).reduce((a,b)=>a+b,0);}
 dayTotal(d:string){return this.plan?.rows.reduce((a,r)=>a+(r.cells[d]||0),0)||0;}
 elsewhereTotal(){return Object.values(this.plan?.loggedElsewhere||{}).reduce((a,h)=>a+h,0);}
 dayLabel(d:string){return new Date(d+'T00:00:00').toLocaleDateString('tr-TR',{day:'2-digit',month:'2-digit',weekday:'short'});}
 time(s?:string){return s?new Date(s).toLocaleString('tr-TR'):'';}
 refresh(){if(!this.destroyed)this.cdr.detectChanges();}
 async ngOnInit(){
  if(!this.auth.state()?.memberId)return;
  try{
   const [token,sprints]=await Promise.all([this.api.get<TokenStatus>('/self/jira-token'),this.api.get<SprintSummary[]>('/sprints')]);
   this.token=token;this.sprints=[...sprints].sort((a,b)=>(b.start||'').localeCompare(a.start||''));
   this.sprintId=(this.sprints.find(s=>s.status==='active')||this.sprints[0])?.id||'';
   await this.loadPlan();
  }catch(e){this.error=String(e);}finally{this.refresh();}
  // While worklogs are being sent the counters move every second or so.
  this.timer=setInterval(()=>{if(!document.hidden&&!this.busy&&(this.count('PENDING')||this.count('SENDING')))void this.loadPlan();},3000);
 }
 ngOnDestroy(){this.destroyed=true;clearInterval(this.timer);}
 async loadPlan(){
  if(!this.sprintId||this.loading)return;this.loading=true;
  try{this.plan=await this.api.get<Plan>('/self/worklog/plan?sprintId='+encodeURIComponent(this.sprintId));}catch(e){this.error=String(e);}finally{this.loading=false;this.refresh();}
 }
 private async run(action:()=>Promise<string>){
  if(this.busy)return;this.busy=true;this.error='';this.message='';this.refresh();
  try{this.message=await action();}catch(e){this.error=String(e);}finally{this.busy=false;await this.loadPlan();this.refresh();}
 }
 saveToken(){return this.run(async()=>{this.token=await this.api.put<TokenStatus>('/self/jira-token',{token:this.newToken.trim()});this.newToken='';return 'Token doğrulandı ve kaydedildi.';});}
 deleteToken(){return this.run(async()=>{await this.api.delete('/self/jira-token');this.token={configured:false};return 'Token silindi.';});}
 submit(){return this.run(async()=>{const r=await this.api.post<{queued:number;hours:number}>('/self/worklog/submit',{sprintId:this.sprintId});return r.queued+' worklog ('+r.hours+' saat) sıraya alındı; birkaç dakika içinde Jira’ya gönderilecek.';});}
 retry(){return this.run(async()=>{const r=await this.api.post<{requeued:number}>('/self/worklog/retry',{sprintId:this.sprintId});return r.requeued+' kayıt tekrar sıraya alındı.';});}
 cancel(){return this.run(async()=>{const r=await this.api.post<{cancelled:number}>('/self/worklog/cancel',{sprintId:this.sprintId});return r.cancelled+' kayıt iptal edildi.';});}
}

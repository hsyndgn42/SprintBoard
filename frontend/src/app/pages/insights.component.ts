import {OvertimeTrendComponent} from './overtime-trend.component';
import {FutureWorkloadComponent} from './future-workload.component';
import { ListPagerComponent } from '../list-pager.component';
import {SlackSettingsComponent} from './slack-settings.component';
import {JiraSettingsComponent} from './jira-settings.component';
import {ConfluenceSettingsComponent} from './confluence-settings.component';
import {ScopeReportComponent} from './scope-report.component';
import {ScopeFigureComponent} from './scope-figure.component';
import type {DeliveryReport, DeliverySprint} from './delivery-report.model';
import {DELIVERY_METHODOLOGY, RATE_NOTE, SIZE_NOTE, buildDeliveryReport, intakeFigure, percent, sizeFigure, trendFigure} from './delivery-report.model';
import { ReportHtmlExportComponent } from './report-html-export.component';
import { CapacityTrendComponent } from './capacity-trend.component';
import { WorkSettingsComponent } from './work-settings.component';
import { ModalAccessibilityDirective } from '../modal-accessibility.directive';
import { ChangeDetectorRef, Component, OnInit, inject, signal } from '@angular/core';
import {downloadText,sprintReportCsv,memberReportCsv,workTypeReportCsv} from './share-export';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { FormsModule } from '@angular/forms';
import { MemberContextComponent } from './member-context.component';
import { RoadmapReportComponent } from './roadmap-report.component';
import { DefectReportComponent } from './defect-report.component';
import { SubtypeSettingsComponent } from './subtype-settings.component';
import { BackupComponent } from './backup.component';
import { AccountsComponent } from './accounts.component';
import { ApiService, BauTemplate, CalendarDay, MemberReportRow, ProductSettings, ReportRow, TaskCategory, TaskSubtype, TeamMember, WorkTypeReportRow, formatDate } from '../api.service';
import { AuthService } from '../auth.service';
import { SbToastService } from '../shared/sb-toast';

import {activeMemberSummaries,MemberReportSummary} from './member-report.model';
import {MemberBarsComponent} from './member-bars.component';
import { SbStateComponent } from '../shared/sb-state.component';
import { SbDonutComponent, SbStackComponent, Slice, Segment } from './report-charts';
import { TASK_CATEGORIES, TASK_CATEGORY_COLORS, taskCategoryLabel, taskSubtypeLabel } from '../task-taxonomy';

interface WorkTypeSummary {
  taskCategory: TaskCategory; taskCount: number; effortHours: number; done: number; undone: number; color: string;
}

interface WorkSubtypeSummary {
  taskSubtype: TaskSubtype; taskCount: number; effortHours: number; done: number; undone: number;
}

@Component({
  standalone: true,
  imports: [FutureWorkloadComponent, OvertimeTrendComponent, ScopeReportComponent, ScopeFigureComponent,ReportHtmlExportComponent, RouterLink, FormsModule, DefectReportComponent, MemberContextComponent, RoadmapReportComponent, CapacityTrendComponent, SbStateComponent, SbDonutComponent, SbStackComponent, MemberBarsComponent],
  host: {'class':'reports-page'},
  templateUrl: './reports.component.html',
  styleUrls: ['./reports.component.css','./report-design.css'],
})
export class ReportsComponent implements OnInit {
  overtimeReady=signal(false);scopeReady=signal(false);
  futureReady=signal(false);
  readonly tabs=[
 {id:'delivery',label:'Sprint teslimatı',hint:'Sonuç ve teslimat trendi',index:'01'},
 {id:'capacity',label:'Kapasite ve plan',hint:'Çekirdek ekip ve support',index:'02'},
 {id:'future',label:'Gelecek iş yükü',hint:'Havuz, gelecek plan ve teslimat kapasitesi',index:'10'},
 {id:'roadmap',label:'Roadmap eforu',hint:'Proje bazında dağılım',index:'03'},
 {id:'types',label:'İş tipleri',hint:'DEV, TEST, BAU ve diğerleri',index:'04'},
 {id:'defects',label:'Defect analizi',hint:'Test, prod ve çözüm durumu',index:'05'},
 {id:'scope',label:'Kapsam değişimi',hint:'Eklenen ve çıkarılan işler',index:'06'},
 {id:'overtime',label:'Mesai',hint:'Plan, gerçekleşen ve izin',index:'07'},
 {id:'members',label:'Kişi dağılımı',hint:'Atamalar ve teslim edilenler',index:'08'},
 {id:'context',label:'Katılım ve izin',hint:'Kişi kapasitesi ve X destek',index:'09'}
 ];
  activeTab='delivery';
  selectTab(id:string){this.activeTab=id;this.cdr.detectChanges();}
  tabKey(event:KeyboardEvent){
    if(!['ArrowLeft','ArrowRight','Home','End'].includes(event.key))return;
    event.preventDefault();
    const current=this.tabs.findIndex(t=>t.id===this.activeTab);
    const next=event.key==='Home'?0:event.key==='End'?this.tabs.length-1:(current+(event.key==='ArrowRight'?1:-1)+this.tabs.length)%this.tabs.length;
    this.selectTab(this.tabs[next].id);
    const selected=(event.currentTarget as HTMLElement).querySelector<HTMLElement>('[aria-selected="true"]');
    selected?.focus({preventScroll:true});
    selected?.scrollIntoView({block:'nearest',inline:'nearest'});
  }
  trendReady=signal(false);
  roadmapReady=signal(false);
  loading=true;defectReady=signal(false);viewTime=new Intl.DateTimeFormat('tr-TR',{dateStyle:'medium',timeStyle:'short'}).format(new Date());
  get memberPeriod(){return this.rows.find(r=>r.id===this.selectedSprint)?.name||'Tüm tamamlanan sprintler';}
  get typePeriod(){const s=this.typeSprintOptions.find(r=>r.id===this.selectedTypeSprint);return s?s.name+' / '+s.status:'Tüm sprintler (aktif, planlanan ve tamamlanan)';}
  get activeTabLabel(){return this.tabs.find(t=>t.id===this.activeTab)?.label||'';}
  // Each tab answers a different question over a different slice, so the
  // scope line is resolved per tab rather than once for the page.
  get activeScope(){
    switch(this.activeTab){
      case 'delivery': return 'Tüm tamamlanan sprintler (' + this.rows.length + ')';
      case 'members': return this.memberScope;
      case 'context': return this.contextScope;
      case 'types': return this.typePeriod;
      default: return 'Bölüm kendi filtre kapsamını kullanır';
    }
  }  get memberSortLabel(){return ({tasks:'İş sayısı',effort:'Efor',delivery:'Done oranı',name:'İsim'} as Record<string,string>)[this.memberSort];}
  get contextScope(){return this.memberPeriod+' · Aktif ekip üyeleri'+(this.memberQuery?' · '+this.memberQuery:'');}
  get memberScope(){return this.contextScope+' · Sıralama: '+this.memberSortLabel;}
  exportCsv(kind:'sprints'|'members'|'types'){if(this.loading||this.error)return;const text=kind==='members'?memberReportCsv(this.memberSummary,this.settings,this.memberScope):kind==='types'?workTypeReportCsv(this.filteredWorkTypeRows):sprintReportCsv(this.rows,this.settings);const file='sprintboard-'+kind+'.csv';downloadText(text,'text/csv;charset=utf-8',file);this.toast.success(file+' indirildi.');}
  private toast = inject(SbToastService);
  private api = inject(ApiService);
  private cdr = inject(ChangeDetectorRef);
  rows: ReportRow[] = [];
  memberRows: MemberReportRow[] = [];
  reportTeam: TeamMember[] = [];
  workTypeRows: WorkTypeReportRow[] = [];
  settings: ProductSettings = { estimationMode: 'SIZE_AND_HOURS', hoursPerDay: 8 };
  selectedSprint = '';
  selectedTypeSprint = '';
  memberQuery = '';
  memberSort = 'tasks';
  error = '';
  formatDate = formatDate;
  get detailCategories(): TaskCategory[] { return (['BAU','TEST','DEFECT','DEV','DESIGN','ANALYZE'] as TaskCategory[]).filter(c=>['BAU','TEST','DEFECT'].includes(c)||this.filteredWorkTypeRows.some(r=>r.taskCategory===c&&!!r.taskSubtype)); }
  categoryLabel = taskCategoryLabel;
  subtypeLabel = taskSubtypeLabel;
  get totalDone(): number { return this.rows.reduce((sum, row) => sum + row.done, 0); }
  get totalUndone(): number { return this.rows.reduce((sum, row) => sum + row.undone, 0); }
  get chartRows(): ReportRow[] { return [...this.rows].filter(row => row.deliveryRate !== null).sort((a, b) => a.number - b.number); }
  get recentChartRows(): ReportRow[] { return [...this.rows].sort((a,b) => a.number-b.number).slice(-8); }
  get averageDelivery(): number | null { const total = this.rows.reduce((sum,row) => sum + row.tasks,0); return total ? Math.round(this.totalDone * 100 / total) : null; }
  get deliveryTrendPoints(): string { return this.chartRows.map((row, index) => `${this.chartX(index)},${this.chartY(row.deliveryRate)}`).join(' '); }

  // --- Charts and verdicts -------------------------------------------------
  // Each tab opens with one sentence drawn from its own numbers, so the reader
  // is told what happened instead of being handed figures to interpret.
  private esc(value:string){return value.replace(/[&<>"]/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c]!));}
  private nf(n:number){return new Intl.NumberFormat('tr-TR',{maximumFractionDigits:1}).format(n);}

  // The delivery report is rebuilt from rows on demand; nothing is cached so a
  // filter change can never leave one section reading a different sprint set.
  readonly teamName=this.api.teamName;
  readonly sizeNote=SIZE_NOTE;
  readonly rateNote=RATE_NOTE;
  readonly deliveryMethodology=DELIVERY_METHODOLOGY;
  private deliveryCache:{rows:ReportRow[];mode:string;report:DeliveryReport}|null=null;
  get delivery(): DeliveryReport {
    if(!this.deliveryCache||this.deliveryCache.rows!==this.rows||this.deliveryCache.mode!==this.settings.estimationMode)
      this.deliveryCache={rows:this.rows,mode:this.settings.estimationMode,report:buildDeliveryReport(this.rows,this.settings)};
    return this.deliveryCache.report;
  }
  get deliveryTrend(){return trendFigure(this.delivery);}
  get deliveryIntake(){return intakeFigure(this.delivery);}
  get deliverySize(){return sizeFigure(this.delivery);}
  get deliveryPeriod(){const s=this.delivery.sprints;return s.length?formatDate(s[s.length-1].end)+' – '+formatDate(s[0].end):'—';}
  pct(value:number|null){return percent(value);}
  sizeChipLabel(row:DeliverySprint){return row.sizes.map(s=>s.label+' '+s.count).join(', ');}



  get memberResults(){return this.memberSummary.map(m=>({key:m.memberId,label:m.memberName,note:m.taskCount?this.nf(m.effortHours)+' sa plan · '+m.supportTaskCount+' X destek':'Bu dönemde atama yok',segments:[
    {label:'Done',value:m.done,fill:'#1f8a70'},{label:'Undone',value:m.undone,fill:'#c95e57'},{label:'Diğer',value:m.other,fill:'#5e83bd'}]}));}
  get memberEffortBars(){return this.memberSummary.map(m=>({key:m.memberId,label:m.memberName,note:m.taskCount+' iş ataması',segments:[{label:'Planlanan efor',value:m.effortHours,fill:'#526fb4'}]}));}
  get memberResultSlices():Slice[]{const rows=this.memberSummary;return [
    {label:'Done',value:rows.reduce((s,m)=>s+m.done,0),fill:'#1f8a70'},
    {label:'Undone',value:rows.reduce((s,m)=>s+m.undone,0),fill:'#c95e57'},
    {label:'Diğer',value:rows.reduce((s,m)=>s+m.other,0),fill:'#5e83bd'}];}
  get memberVerdict(): string {
    const people=this.memberSummary;
    if(!people.length)return 'Seçili kapsamda aktif ekip üyesi yok.';
    if(!this.memberTaskTotal)return people.length+' aktif ekip üyesinin seçili dönemde atama kaydı yok.';
    const busiest=[...people].sort((a,b)=>b.taskCount-a.taskCount)[0];
    const average=people.length?this.memberTaskTotal/people.length:0;
    let text=people.length+' kişiye '+this.memberTaskTotal+' iş ve <b>'+this.nf(this.memberEffortTotal)+' saat</b> plan düştü; Done oranı <b>%'+this.memberDoneRate+'</b>.';
    text+=' Kişi başına ortalama '+this.nf(Math.round(average*10)/10)+' iş var';
    if(busiest&&people.length>1)text+=', en çok iş '+this.esc(busiest.memberName)+'\u2019de ('+busiest.taskCount+').';
    else text+='.';
    const undone=people.reduce((n,p)=>n+p.undone,0);
    if(undone>0)text+=' Toplam <b class="over">'+undone+' iş</b> Undone kaldı.';
    return text;
  }

  get typeSlices(): Slice[] { return [...this.workTypeSummary].sort((a,b)=>b.effortHours-a.effortHours)
    .map(r=>({label:this.categoryLabel(r.taskCategory),value:r.effortHours,fill:r.color,note:r.taskCount+' iş · '+r.done+' Done'})); }
  get subtypeStacks(){ return this.detailCategories.map(category=>({key:category,label:this.breakdownTitle(category),
    segments:this.subtypeSummary(category).map((r,i)=>({label:this.subtypeLabel(r.taskSubtype),value:r.taskCount,fill:this.tone(this.categoryColor(category),i)} as Segment))}))
    .filter(r=>r.segments.length>0); }
  /** Subtypes share their category's hue; later slices step lighter so the row stays readable. */
  private tone(hex:string,i:number){ const step=Math.min(i,4)*0.16; const n=parseInt(hex.slice(1),16);
    const mix=(c:number)=>Math.round(c+(235-c)*step).toString(16).padStart(2,'0');
    return '#'+mix(n>>16&255)+mix(n>>8&255)+mix(n&255); }
  get typeVerdict(): string {
    const rows=this.workTypeSummary;
    if(!rows.length)return 'Seçili dönemde iş tipi kaydı yok.';
    const top=[...rows].sort((a,b)=>b.effortHours-a.effortHours)[0];
    const effort=this.taxonomyEffortTotal;
    let text=this.esc(this.typePeriod)+' kapsamında '+this.taxonomyTaskTotal+' iş ve <b>'+this.nf(effort)+' saat</b> plan var.';
    if(top&&effort>0)text+=' Eforun en büyük payı '+this.esc(this.categoryLabel(top.taskCategory))+' (%'+Math.round(top.effortHours*100/effort)+').';
    const bau=rows.find(r=>r.taskCategory==='BAU'),defect=rows.find(r=>r.taskCategory==='DEFECT');
    const unplanned=(bau?.effortHours||0)+(defect?.effortHours||0);
    if(unplanned>0&&effort>0)text+=' BAU ve defect birlikte eforun <b'+''+'>%'+Math.round(unplanned*100/effort)+'</b>\u2019ini alıyor.';
    text+=' Done oranı %'+this.taxonomyDoneRate+'.';
    return text;
  }

  get memberSummary():MemberReportSummary[]{return activeMemberSummaries(this.memberRows,this.reportTeam,this.selectedSprint,this.memberQuery,this.memberSort);}
  get contextMembers(){return this.memberSummary.map(m=>({id:m.memberId,name:m.memberName}));}
  get contextRows():MemberReportRow[]{const ids=new Set(this.memberSummary.map(m=>m.memberId));return this.memberRows.filter(r=>(!this.selectedSprint||r.sprintId===this.selectedSprint)&&ids.has(r.memberId));}
  get memberTaskTotal(): number { return this.memberSummary.reduce((sum, row) => sum + row.taskCount, 0); }
  get memberEffortTotal(): number { return this.memberSummary.reduce((sum, row) => sum + row.effortHours, 0); }
  get memberDoneRate(): number { const done = this.memberSummary.reduce((sum, row) => sum + row.done, 0); const total = this.memberSummary.reduce((sum, row) => sum + row.taskCount, 0); return total ? Math.round(done * 100 / total) : 0; }
  get filteredWorkTypeRows(): WorkTypeReportRow[] { return this.workTypeRows.filter(row => !this.selectedTypeSprint || row.sprintId === this.selectedTypeSprint); }
  get typeSprintOptions(): { id: string; name: string; status: string; number: number }[] {
    const sprints = new Map<string, { id: string; name: string; status: string; number: number }>();
    for (const row of this.workTypeRows) sprints.set(row.sprintId, { id: row.sprintId, name: row.sprintName, status: row.sprintStatus === 'completed' ? 'Tamamlandı' : row.sprintStatus === 'active' ? 'Aktif' : 'Planlandı', number: row.sprintNumber });
    return [...sprints.values()].sort((a, b) => b.number - a.number);
  }
  get workTypeSummary(): WorkTypeSummary[] {
    const summaries = new Map<TaskCategory, WorkTypeSummary>();
    for (const row of this.filteredWorkTypeRows) {
      const current = summaries.get(row.taskCategory) || { taskCategory: row.taskCategory, taskCount: 0, effortHours: 0, done: 0, undone: 0, color: TASK_CATEGORY_COLORS[row.taskCategory] };
      current.taskCount += row.taskCount; current.effortHours += row.effortHours; current.done += row.done; current.undone += row.undone; summaries.set(row.taskCategory, current);
    }
    const order = [...TASK_CATEGORIES.map(item => item.value), 'OTHER' as TaskCategory];
    return [...summaries.values()].sort((a, b) => order.indexOf(a.taskCategory) - order.indexOf(b.taskCategory));
  }
  get taxonomyTaskTotal(): number { return this.workTypeSummary.reduce((sum, row) => sum + row.taskCount, 0); }
  get taxonomyEffortTotal(): number { return this.workTypeSummary.reduce((sum, row) => sum + row.effortHours, 0); }
  get taxonomyDoneRate(): number { const done = this.workTypeSummary.reduce((sum, row) => sum + row.done, 0); return this.taxonomyTaskTotal ? Math.round(done * 100 / this.taxonomyTaskTotal) : 0; }
  get workTypeGradient(): string {
    if (!this.taxonomyTaskTotal) return '#e8eef7';
    let cursor = 0; const stops: string[] = [];
    for (const row of this.workTypeSummary) { const end = cursor + row.taskCount * 100 / this.taxonomyTaskTotal; stops.push(`${row.color} ${cursor}% ${end}%`); cursor = end; }
    return `conic-gradient(${stops.join(',')})`;
  }
  get workTypeAriaLabel(): string { return this.workTypeSummary.map(row => `${taskCategoryLabel(row.taskCategory)} ${row.taskCount} iş`).join(', '); }
  categoryShare(row: WorkTypeSummary): number { return this.taxonomyTaskTotal ? Math.round(row.taskCount * 100 / this.taxonomyTaskTotal) : 0; }
  categoryColor(category: TaskCategory): string { return TASK_CATEGORY_COLORS[category]; }
  categoryTaskCount(category: TaskCategory): number { return this.workTypeSummary.find(row => row.taskCategory === category)?.taskCount || 0; }
  subtypeSummary(category: TaskCategory): WorkSubtypeSummary[] {
    const summaries = new Map<TaskSubtype, WorkSubtypeSummary>();
    for (const row of this.filteredWorkTypeRows.filter(item => item.taskCategory === category)) {
      const current = summaries.get(row.taskSubtype) || { taskSubtype: row.taskSubtype, taskCount: 0, effortHours: 0, done: 0, undone: 0 };
      current.taskCount += row.taskCount; current.effortHours += row.effortHours; current.done += row.done; current.undone += row.undone; summaries.set(row.taskSubtype, current);
    }
    return [...summaries.values()].sort((a, b) => b.taskCount - a.taskCount);
  }
  subtypeBarWidth(category: TaskCategory, count: number): number { const max = Math.max(...this.subtypeSummary(category).map(row => row.taskCount), 1); return Math.max(4, count * 100 / max); }
  subtypeDoneRate(row: WorkSubtypeSummary): number { return row.taskCount ? Math.round(row.done * 100 / row.taskCount) : 0; }
  breakdownTitle(category: TaskCategory): string { return category === 'BAU' ? 'Operasyon kırılımı' : category === 'TEST' ? 'Test kapsamı' : category === 'DEFECT' ? 'Defect kaynağı' : 'İş kırılımı'; }
  async ngOnInit(): Promise<void> { await this.load(); }

  /**
   * True when the person report is narrowed by the reader, so an empty table
   * means "filtered out" rather than "no data exists". The two situations
   * need different wording and different next actions.
   */
  memberFiltersActive(): boolean {
    return !!this.selectedSprint || !!this.memberQuery.trim();
  }

  /** Resets only the person-report filters; loaded data is untouched. */
  clearMemberFilters(): void {
    this.selectedSprint = '';
    this.memberQuery = '';
    this.cdr.detectChanges();
  }

  /**
   * Extracted from ngOnInit so a failed load can be retried in place instead
   * of forcing a full page reload. The request sequence is unchanged.
   */
  async load(): Promise<void> {
    this.loading = true;
    this.error = '';
    this.cdr.detectChanges();
    try { [this.rows, this.memberRows, this.workTypeRows, this.settings, this.reportTeam] = await Promise.all([this.api.get<ReportRow[]>('/reports'), this.api.get<MemberReportRow[]>('/reports/members'), this.api.get<WorkTypeReportRow[]>('/reports/work-types'), this.api.get<ProductSettings>('/settings'), this.api.get<TeamMember[]>('/team')]); } catch (error) { this.error = String(error); } finally { this.loading=false;this.cdr.detectChanges(); }
  }
  chartX(index: number): number { return this.chartRows.length <= 1 ? 370 : 50 + index * 640 / (this.chartRows.length - 1); }
  chartY(rate: number | null): number { return 196 - Math.max(0, Math.min(100, rate ?? 0)) * 1.6; }
  sizeSegment(row: ReportRow, value: number): number { const total = row.sizeXSmall + row.sizeSmall + row.sizeMedium + row.sizeLarge + row.sizeXLarge; return total ? value * 100 / total : 0; }
  pointVolume(row: ReportRow): number { const max = Math.max(...this.recentChartRows.map(item => item.storyPointsTotal), 1); return row.storyPointsTotal * 100 / max; }
  memberVolume(member: MemberReportSummary): number { const max = Math.max(...this.memberSummary.map(item => item.taskCount), 1); return Math.max(2, member.taskCount * 100 / max); }
  memberResult(member: MemberReportSummary, value: number): number { return member.taskCount ? value * 100 / member.taskCount : 0; }
  deliveryRate(row: { done: number; taskCount: number }): number { return row.taskCount ? Math.round(row.done * 100 / row.taskCount) : 0; }
  sizeText(row: { sizeXSmall: number; sizeSmall: number; sizeMedium: number; sizeLarge: number; sizeXLarge: number }): string { return `X-Small ${row.sizeXSmall}, Small ${row.sizeSmall}, Medium ${row.sizeMedium}, Large ${row.sizeLarge}, X-Large ${row.sizeXLarge}`; }
  initials(name: string): string { return name.split(/\s+/).slice(0, 2).map(part => part[0]).join('').toLocaleUpperCase('tr-TR'); }
  roleLabel(value: string): string { return ({ DEVELOPER: 'Developer', TESTER: 'Tester', DESIGNER: 'Designer', ARCHITECT: 'Architect', ANALYST: 'Analyst' } as Record<string, string>)[value] || value; }
  engagementLabel(value: string): string { return value === 'SUPPORT' ? 'Support' : value === 'FORMER' ? 'Eski ekip' : 'Çekirdek ekip'; }
  print(): void { if(!this.loading&&!this.error&&this.defectReady()&&this.roadmapReady()&&this.trendReady()&&this.scopeReady()&&this.overtimeReady()&&this.futureReady())window.print(); }
}

const SETTINGS_TABS = ['team', 'delivery', 'integrations', 'admin'] as const;
type SettingsTab = typeof SETTINGS_TABS[number];

@Component({
  standalone: true,
  imports: [ListPagerComponent, SlackSettingsComponent, JiraSettingsComponent, ConfluenceSettingsComponent, ModalAccessibilityDirective, FormsModule, RouterLink, BackupComponent, SubtypeSettingsComponent, AccountsComponent, WorkSettingsComponent, SbStateComponent],
  template: `
    <div class="page-head"><div><span class="eyebrow">YÖNETİM</span><h1>Ayarlar</h1><p>Sprint varsayılanları, erişim hesapları, tahmin yöntemi, takvim ve yedekleme.</p></div></div>
    <nav class="subtabs" aria-label="Ayar kategorileri">
      <a [routerLink]="[]" [queryParams]="{tab:'team'}" [class.active]="tab==='team'">Ekip ve takvim</a>
      <a [routerLink]="[]" [queryParams]="{tab:'delivery'}" [class.active]="tab==='delivery'">Sprint ve tahmin</a>
      <a [routerLink]="[]" [queryParams]="{tab:'integrations'}" [class.active]="tab==='integrations'">Entegrasyonlar</a>
      <a [routerLink]="[]" [queryParams]="{tab:'admin'}" [class.active]="tab==='admin'">Yönetim ve veri</a>
    </nav>
    @if (loading) {
      <sb-state variant="loading" title="Ayarlar yükleniyor" message="Ekip, tahmin ve entegrasyon ayarları hazırlanıyor." />
    } @else {
    @if (tab==='team') { <section class="settings-group" id="settings-team" tabindex="-1" aria-labelledby="settings-team-heading">
      <div class="settings-group-head"><span class="eyebrow">EKİP</span><h2 id="settings-team-heading">Ekip ve çalışma takvimi</h2><p>Günlük çalışma saati, çalışma haftası ve çalışılmayan günler. Bu ayarlar kapasite hesaplamalarının girdisidir.</p></div>
    <section class="settings-section"><div class="settings-section-head"><h3>Ekip ve çalışma düzeni</h3><small>Günlük saat ve çalışma haftası</small></div><app-work-settings #workSettings /></section>
    <section class="settings-section"><div class="settings-section-head"><h3>Çalışma takvimi</h3><small>Tatiller ve çalışılmayan günler</small></div><section class="card card-pad" style="margin-top:18px"><div class="section-head"><div><span class="eyebrow">ÇALIŞMA TAKVİMİ</span><h2>Çalışılmayan günler</h2></div><span class="muted">{{ calendarVisible.length }} / {{ days.length }} kayıt</span></div>
      <p class="data-note">Tüm kayıtlar tam gün çalışılmayan gün olarak uygulanır. Resmî yarım günler (arifeler ve 28 Ekim) ekip kararıyla tam gündür. Çalışma düzeninde zaten kapalı günler tekrar düşülmez; aynı tarihteki tatiller bir kez sayılır. İzin ve mesai hakedişinden düşülmez.</p>
      <div class="form-grid two calendar-controls"><label class="field">Takvim yılı<select [(ngModel)]="calendarYear"><option value="">Tüm yıllar</option>@for(year of calendarYears;track year){<option [value]="year">{{ year }}</option>}</select></label><label class="field">Kapsam filtresi<select [(ngModel)]="calendarScope"><option value="">Tüm kayıtlar</option><option value="official">Resmî tatiller</option><option value="team">Tüm ekip</option>@for(member of members;track member.id){<option [value]="member.id">{{ member.name }}</option>}</select></label></div>
      @if(auth.isSuperAdmin()){<div class="page-actions calendar-import"><button class="btn" [disabled]="saving" (click)="importHolidays(2027)">2027 tatillerini tamamla</button><button class="btn" [disabled]="saving" (click)="importHolidays(2028)">2028 tatillerini tamamla</button></div>
      <p class="data-note">Resmî tatiller tüm ekiplerde ortaktır. Eksik günler eklenir; mevcut kayıtlar değiştirilmez. Kaynak: <a href="https://vakithesaplama.diyanet.gov.tr/icerik.php?icerik=159" target="_blank" rel="noopener noreferrer">Diyanet 2027</a> · <a href="https://vakithesaplama.diyanet.gov.tr/icerik.php?icerik=193" target="_blank" rel="noopener noreferrer">Diyanet 2028</a>. Sonradan ilan edilebilecek idari izinler dahil değildir.</p>}
      @else {<p class="data-note">Resmî tatiller tüm ekiplerde ortaktır ve süper yönetici tarafından girilir. Buraya yalnız ekibinize özel çalışılmayan günleri ekleyin.</p>}
      @if(calendarMessage){<p class="inline-success" role="status">{{ calendarMessage }}</p>}
      <p class="data-note">{{ calendarWeekdayCount }} hafta içi kaydı · {{ calendarVisible.length-calendarWeekdayCount }} hafta sonu kaydı. Kişinin sprint tarihleri, katılımı ve kapsamına göre kapasiteye uygulanır.</p>
      <form class="form-grid calendar-form" (ngSubmit)="addDay()"><label class="field">Tarih<input type="date" name="date" [(ngModel)]="draft.date" required></label>
        <label class="field">Açıklama<input name="title" [(ngModel)]="draft.title" required maxlength="180" placeholder="Resmî tatil / ekip günü"></label>
        <label class="field">Kapsam<select name="memberId" [(ngModel)]="draft.memberId" [disabled]="draft.official"><option value="">Tüm ekip</option>@for (member of members; track member.id) { <option [value]="member.id">{{ member.name }}</option> }</select></label>
        @if(auth.isSuperAdmin()){<label class="check-field"><input type="checkbox" name="official" [(ngModel)]="draft.official" (change)="draft.memberId=''"> Resmî tatil (tüm ekipler)</label>}
        <button class="btn primary" type="submit" [disabled]="saving">Gün ekle</button></form>
      <app-list-pager #calendarPager [items]="calendarVisible" label="Takvim" />@if (calendarVisible.length) { <div class="list" style="margin-top:18px">@for (day of calendarPager.rows; track day.id) { <div class="list-row"><span><strong>{{ formatDate(day.date) }}</strong><small>{{ day.title }}</small></span><span class="status" [class.done]="day.official">{{ day.official ? 'Resmî tatil' : day.memberName || 'Tüm ekip' }}</span></div> }</div> }
    </section>
    @if (error) { <p class="notice warn" role="alert">{{ error }}</p> }
    </section>
    </section> }
    @if (tab==='delivery') { <section class="settings-group" id="settings-delivery" tabindex="-1" aria-labelledby="settings-delivery-heading">
      <div class="settings-group-head"><span class="eyebrow">TESLİMAT</span><h2 id="settings-delivery-heading">Sprint, tahmin ve iş türleri</h2><p>Yeni sprintlerin nasıl kurulacağını ve işlerin nasıl tahmin edileceğini belirler. Değişiklikler geçmiş sprintleri etkilemez.</p></div>
    <section class="settings-section"><div class="settings-section-head"><h3>Tahmin yöntemi</h3><small>Size / Story Point ve efor</small></div><div class="settings-primary">
      <section class="card card-pad"><span class="eyebrow">TAHMİN YÖNTEMİ</span><h2>Göreli tahmin + efor</h2>
        <p class="muted">Kapasite ve kişi atamaları her iki yöntemde de saat/gün ile hesaplanır. Size veya Story Point yalnız işin göreli büyüklüğünü anlatır.</p>
        <div class="choice-list"><label><input type="radio" name="estimateMode" value="SIZE_AND_HOURS" [(ngModel)]="settings.estimationMode"><span><strong>Size + efor</strong><small>Ekip standardı. Small, Medium, Large veya X-Large; yanında kişi bazlı saat.</small></span></label>
          <label><input type="radio" name="estimateMode" value="POINTS_AND_HOURS" [(ngModel)]="settings.estimationMode"><span><strong>Story Point + efor</strong><small>Göreli tahmin Story Point, kapasite ve atama yine saat ile izlenir.</small></span></label></div>
        <button class="btn primary" [disabled]="saving" (click)="saveSettings()">Tahmin yöntemini kaydet</button>
        @if (savedMessage) { <p class="inline-success" role="status">{{ savedMessage }}</p> }
      </section>

    </div></section>
    <section class="settings-section"><div class="settings-section-head"><h3>BAU varsayılanları</h3><small>Sprint iş şablonları</small></div>
    <section class="card card-pad" style="margin:18px 0"><div class="section-head"><div><span class="eyebrow">SPRİNT VARSAYILANLARI</span><h2>BAU iş şablonları</h2></div><button class="btn primary" (click)="openTemplate()">+ BAU işi ekle</button></div>
      <p class="data-note">Etkin şablonlar yeni sprint oluşturulduğunda, sprint adıyla ayrı backlog ve görev kayıtlarına dönüşür. Buradaki değişiklikler geçmiş veya mevcut sprint görevlerini değiştirmez. On Leave izin kayıtlarından görünür; kapasitede yalnız bir kez düşülür.</p>
      <app-list-pager #bauPager [items]="templates" label="BAU şablonları" /><div class="list" style="margin-top:14px">@for (template of bauPager.rows; track template.id) { <div class="list-row"><span><strong>{{ template.title }}</strong><small>{{ template.mode === 'LEAVE' ? 'İzinlerden türetilir · 0 saat görev eforu' : template.mode === 'CORE' ? 'Çekirdek ekip · kişi başı ' + template.daysPerMember + ' gün' : 'Elle atama · 0 saat başlangıç' }}</small></span>
        <span class="page-actions"><span class="status" [class.done]="template.active">{{ template.active ? 'Etkin' : 'Pasif' }}</span><button class="btn small" (click)="openTemplate(template)">Düzenle</button></span></div> }</div>
      @if (templateMessage) { <p class="inline-success" role="status">{{ templateMessage }}</p> }
    </section>
    </section>
    <section class="settings-section"><div class="settings-section-head"><h3>İş türleri</h3><small>Alt kırılım yönetimi</small></div><app-subtype-settings #subtypeSettings /></section>
    </section> }
    @if (tab==='integrations') { <section class="settings-group" id="settings-integrations" tabindex="-1" aria-labelledby="settings-integrations-heading">
      <div class="settings-group-head"><span class="eyebrow">ENTEGRASYON</span><h2 id="settings-integrations-heading">Bağlı servisler</h2><p>Dış servis bağlantıları ve bu servislere gönderilen mesaj şablonları.</p></div>
    <section class="settings-section"><div class="settings-section-head"><h3>Slack entegrasyonu</h3><small>Kanallar, bağlantı ve mesaj şablonları</small></div>@defer (on idle) { <app-slack-settings /> } @placeholder { <section class="card card-pad" style="margin:18px 0"><h2>Slack</h2><p>Entegrasyon ayarları yükleniyor…</p></section> }
    </section>
    <section class="settings-section"><div class="settings-section-head"><h3>Jira entegrasyonu</h3><small>Sunucu, proje ve defect sorgusu</small></div>@defer (on idle) { <app-jira-settings /> } @placeholder { <section class="card card-pad" style="margin:18px 0"><h2>Jira</h2><p>Entegrasyon ayarları yükleniyor…</p></section> }
    </section>
    <section class="settings-section"><div class="settings-section-head"><h3>Confluence (wiki)</h3><small>Sprint planı ve Backlog yayınlama</small></div>@defer (on idle) { <app-confluence-settings /> } @placeholder { <section class="card card-pad" style="margin:18px 0"><h2>Confluence</h2><p>Entegrasyon ayarları yükleniyor…</p></section> }
    </section>
    </section> }
    @if (tab==='admin') { <section class="settings-group danger-zone" id="settings-admin" tabindex="-1" aria-labelledby="settings-admin-heading">
      <div class="settings-group-head"><span class="eyebrow">YÖNETİM</span><h2 id="settings-admin-heading">Kullanıcılar ve veri güvenliği</h2><p>Erişim hesapları ile yedekleme. Geri yükleme mevcut verinin üzerine yazar; bu bölümdeki işlemler geri alınamaz.</p></div>
    <section class="settings-section"><div class="settings-section-head"><h3>Kullanıcılar ve erişim</h3><small>Hesaplar ve işlem geçmişi</small></div><app-accounts /></section>
    <section class="settings-section"><div class="settings-section-head"><h3>Yedekleme ve veri güvenliği</h3><small>Son durum, zamanlama ve geri yükleme</small></div>
    <app-backup (restored)="load()" />
    </section>
    </section> }
    }

    @if (templateOpen) { <div class="modal-layer"><form class="modal" (ngSubmit)="saveTemplate()"><header><h2>{{ editingTemplateId ? 'BAU işini düzenle' : 'BAU işi ekle' }}</h2><p>Değişiklik yalnız daha sonra oluşturulan sprintlere uygulanır.</p></header>
      <div class="modal-body form-grid"><label class="field">İş adı<input name="bauTitle" [(ngModel)]="templateDraft.title" required maxlength="120" placeholder="Örn. Operasyon desteği"></label>
        <label class="field">Atama kuralı<select name="bauMode" [ngModel]="templateDraft.mode" (ngModelChange)="setTemplateMode($event)" [disabled]="editingTemplateId === 'bau-leave'">
          @if (editingTemplateId === 'bau-leave') { <option value="LEAVE">İzinlerden türet</option> }
          <option value="CORE">Tüm çekirdek ekibe kişi başı efor</option><option value="MANUAL">Elle atama (0 saat)</option></select></label>
        @if (templateDraft.mode === 'CORE') { <label class="field">Kişi başı gün<input name="bauDays" type="number" min="0.5" max="20" step="0.5" [(ngModel)]="templateDraft.daysPerMember" required><small>Support ve Architect hariç. Günler yeni sprintin başlangıcına uygun günlük saatle çarpılır.</small></label> }
        @if (editingTemplateId) { <label class="field"><span>Yeni sprintlerde kullan</span><span><input type="checkbox" name="bauActive" [(ngModel)]="templateDraft.active"> Etkin</span></label> }
      @if (error) { <p class="notice warn" role="alert">{{ error }}</p> }</div><footer><button data-modal-dismiss type="button" class="btn" (click)="closeTemplate()">Vazgeç</button><button type="submit" class="btn primary" [disabled]="saving">Kaydet</button></footer></form></div> }
  `,
})
export class SettingsComponent implements OnInit {
  loading=true;
  tab: SettingsTab = 'team';

  private api = inject(ApiService);
  private cdr = inject(ChangeDetectorRef);
  auth = inject(AuthService);
  settings: ProductSettings = { estimationMode: 'SIZE_AND_HOURS', hoursPerDay: 8 };
  templates: BauTemplate[] = [];
  templateOpen = false;
  closeTemplate(): void { this.templateOpen=false; this.cdr.detectChanges(); }
  editingTemplateId: string | null = null;
  templateDraft: { title: string; mode: 'CORE' | 'MANUAL' | 'LEAVE'; daysPerMember: number; active: boolean } = { title: '', mode: 'MANUAL', daysPerMember: 0, active: true };
  templateMessage = '';
  savedMessage = '';
  calendarYear = '2027';
  calendarScope = '';
  calendarMessage = '';
  get calendarYears(){return [...new Set(['2027','2028',...this.days.map(d=>d.date.slice(0,4))])].sort();}
  get calendarVisible(){return this.days.filter(d=>(!this.calendarYear||d.date.startsWith(this.calendarYear+'-'))&&(!this.calendarScope||(this.calendarScope==='team'?!d.memberId:this.calendarScope==='official'?!!d.official:d.memberId===this.calendarScope))).sort((a,b)=>a.date.localeCompare(b.date)||a.title.localeCompare(b.title,'tr'));}
  get calendarWeekdayCount(){return this.calendarVisible.filter(d=>![0,6].includes(new Date(d.date+'T12:00:00').getDay())).length;}
  async importHolidays(year:number):Promise<void>{if(this.saving)return;this.saving=true;this.error='';this.calendarMessage='';try{const r=await this.api.post<{added:number;existing:number}>('/calendar/turkey-holidays/'+year,{});await this.load();this.calendarYear=String(year);this.calendarScope='team';this.calendarMessage=year+': '+r.added+' gün eklendi, '+r.existing+' gün zaten kayıtlı. Yarım günler tam gün uygulandı.';}catch(error){this.error=String(error);}finally{this.saving=false;this.cdr.detectChanges();}}
  days: CalendarDay[] = [];
  members: TeamMember[] = [];
  draft = { date: '', title: '', memberId: '', official: false };
  saving = false;
  error = '';
  formatDate = formatDate;
  private route = inject(ActivatedRoute);
  async ngOnInit(): Promise<void> {
    // The tab lives in the URL so a refresh, a bookmark or a shared link all
    // land on the same settings category instead of resetting to the first one.
    this.route.queryParamMap.subscribe(params => {
      const requested = params.get('tab') as SettingsTab;
      this.tab = SETTINGS_TABS.includes(requested) ? requested : 'team';
      this.cdr.detectChanges();
    });
    await this.load();
  }
  async load(): Promise<void> { this.loading=true; try { [this.days, this.members, this.settings, this.templates] = await Promise.all([this.api.get<CalendarDay[]>('/calendar'), this.api.get<TeamMember[]>('/team'), this.api.get<ProductSettings>('/settings'), this.api.get<BauTemplate[]>('/bau-templates')]); this.error = ''; } catch (error) { this.error = String(error); } finally { this.loading=false; this.cdr.detectChanges(); } }
  openTemplate(template?: BauTemplate): void { this.editingTemplateId = template?.id || null; this.templateDraft = template ? { title: template.title, mode: template.mode, daysPerMember: template.daysPerMember, active: template.active } : { title: '', mode: 'MANUAL', daysPerMember: 0, active: true }; this.templateMessage = ''; this.templateOpen = true; this.cdr.detectChanges(); }
  setTemplateMode(mode: 'CORE' | 'MANUAL' | 'LEAVE'): void { this.templateDraft.mode = mode; this.templateDraft.daysPerMember = mode === 'CORE' ? 2 : 0; this.cdr.detectChanges(); }
  async saveTemplate(): Promise<void> { this.saving = true; this.error = ''; this.templateMessage = ''; try { if (this.editingTemplateId) await this.api.put(`/bau-templates/${encodeURIComponent(this.editingTemplateId)}`, this.templateDraft); else await this.api.post('/bau-templates', this.templateDraft); this.templateOpen = false; await this.load(); this.templateMessage = 'BAU şablonu kaydedildi. Yeni sprintlerde kullanılacak.'; } catch (error) { this.error = String(error); } finally { this.saving = false; this.cdr.detectChanges(); } }
  async saveSettings(): Promise<void> { if(this.loading||this.saving)return; this.saving = true; this.error = ''; this.savedMessage = ''; try { this.settings = await this.api.put<ProductSettings>('/settings', { estimationMode: this.settings.estimationMode }); this.savedMessage = 'Tahmin yöntemi kaydedildi.'; } catch (error) { this.error = String(error); } finally { this.saving = false; this.cdr.detectChanges(); } }
  async addDay(): Promise<void> { this.saving = true; try { await this.api.post('/calendar', this.draft); this.calendarYear=this.draft.date.slice(0,4);this.calendarScope=''; this.draft = { date: '', title: '', memberId: '', official: false }; await this.load(); } catch (error) { this.error = String(error); } finally { this.saving = false; this.cdr.detectChanges(); } }
}

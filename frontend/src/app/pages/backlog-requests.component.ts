import {Component,ChangeDetectorRef,inject,OnInit,OnDestroy,output} from '@angular/core';
import {FormsModule} from '@angular/forms';
import {FoldDirective} from '../fold.directive';
import {ApiService,ProductSettings,RoadmapItem} from '../api.service';
import {AuthService} from '../auth.service';
import {SubtypeOption} from '../task-taxonomy';
interface BacklogRequest {id:string;requester:string;requesterName:string;title:string;description:string;taskCategory:string;roadmapId:string;roadmapTitle:string;createdAt:string;status:string;decidedAt:string;decidedBy:string;decisionNote:string;backlogId:string}
interface Page {items:BacklogRequest[];total:number;pending:number}
@Component({selector:'app-backlog-requests',standalone:true,imports:[FormsModule,FoldDirective],templateUrl:'./backlog-requests.component.html',styleUrl:'./slack-backlog-inbox.component.css'})
export class BacklogRequestsComponent implements OnInit,OnDestroy {
 private api=inject(ApiService);private cdr=inject(ChangeDetectorRef);private timer?:ReturnType<typeof setInterval>;private destroyed=false;
 auth=inject(AuthService);changed=output<void>();openItem=output<string>();
 data:Page={items:[],total:0,pending:0};filter='PENDING';page=0;selected:BacklogRequest|null=null;settings:ProductSettings|null=null;roadmap:RoadmapItem[]=[];subtypes:SubtypeOption[]=[];
 categories=['DEV','DESIGN','ANALYZE','TEST','BAU'];busy=false;loading=false;error='';message='';
 formOpen=false;draft={requestId:'',title:'',description:'',taskCategory:'DEV',roadmapId:''};
 title='';description='';category='DEV';subtype='';size='';points:number|null=null;hours=0;roadmapId='';note='';
 get admin(){return this.auth.isAdmin();}
 get pages(){return Math.ceil(this.data.total/20);}
 get options(){return this.subtypes.filter(s=>s.category===this.category&&s.active&&s.code!=='LEAVE');}
 get draftReady(){return !!this.draft.title.trim()&&!!this.draft.description.trim();}
 get ready(){return this.title.trim()&&this.description.trim()&&Number.isFinite(this.hours)&&this.hours>=0&&this.hours<=10000&&(!['TEST','BAU'].includes(this.category)||this.subtype)&&(this.settings?.estimationMode==='POINTS_AND_HOURS'?Number.isFinite(this.points)&&Number(this.points)>0:!!this.size);}
 label(s:string){return ({PENDING:'Admin onayı bekliyor',APPROVED:'Onaylandı',REJECTED:'Reddedildi'} as Record<string,string>)[s]||s;}
 time(s:string){return s?new Date(s).toLocaleString('tr-TR'):'';}
 refresh(){if(!this.destroyed)this.cdr.detectChanges();}
 async ngOnInit(){await this.load();if(!this.destroyed&&this.admin)this.timer=setInterval(()=>{if(!document.hidden&&!this.busy&&!this.selected)void this.load();},15000);}
 ngOnDestroy(){this.destroyed=true;clearInterval(this.timer);}
 changeFilter(){this.page=0;this.selected=null;void this.load();}
 categoryChanged(){this.subtype='';this.refresh();}
 async load(){
  if(this.loading||this.busy)return;this.loading=true;const page=this.page,filter=this.filter;
  try{
   const [data,roadmap]=await Promise.all([this.api.get<Page>('/self/backlog-requests?filter='+filter+'&page='+page),this.api.get<RoadmapItem[]>('/roadmap')]);
   // Sizing options only matter to the admin who turns a request into a backlog item.
   if(this.admin&&!this.settings){const [settings,subtypes]=await Promise.all([this.api.get<ProductSettings>('/settings'),this.api.get<SubtypeOption[]>('/task-subtypes')]);this.settings=settings;this.subtypes=subtypes;}
   if(page===this.page&&filter===this.filter){this.data=data;this.roadmap=roadmap;this.page=Math.min(this.page,Math.max(0,Math.ceil(data.total/20)-1));}
  }catch(e){this.error=String(e);}finally{this.loading=false;this.refresh();if(page!==this.page||filter!==this.filter)void this.load();}
 }
 openForm(){this.error='';this.message='';this.draft={requestId:crypto.randomUUID(),title:'',description:'',taskCategory:'DEV',roadmapId:''};this.formOpen=true;this.refresh();}
 async submit(){
  if(this.busy||!this.draftReady)return;this.busy=true;this.error='';this.message='';this.refresh();
  try{await this.api.post('/self/backlog-requests',this.draft);this.formOpen=false;this.filter='PENDING';this.page=0;this.message='Talebiniz yöneticinin onayına gönderildi.';}
  catch(e){this.error=String(e);}finally{this.busy=false;await this.load();this.refresh();}
 }
 toggle(p:BacklogRequest){
  if(this.busy)return;
  if(this.selected?.id===p.id){this.selected=null;}
  else{this.selected=p;this.title=p.title;this.description=p.description;this.category=p.taskCategory;this.subtype='';this.size='';this.points=null;this.hours=0;this.roadmapId=p.roadmapId;this.note='';this.error='';}
  this.refresh();
 }
 async decide(action:string){
  if(this.busy||!this.selected)return;this.busy=true;this.error='';this.message='';this.refresh();
  try{await this.api.post('/admin/backlog-requests/'+encodeURIComponent(this.selected.id)+'/decision',{action,title:this.title,description:this.description,taskCategory:this.category,taskSubtype:this.subtype,size:this.size,storyPoints:this.points,estimatedHours:this.hours,roadmapId:this.roadmapId,note:this.note});
   this.selected=null;this.message=action==='APPROVE'?'Talep onaylandı; backlog havuzunda yeni iş oluşturuldu.':'Talep reddedildi; iş oluşturulmadı.';this.changed.emit();}
  catch(e){this.error=String(e);}finally{this.busy=false;await this.load();this.refresh();}
 }
}

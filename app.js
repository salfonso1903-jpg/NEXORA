const createClient = window.supabase?.createClient;
if (!createClient) throw new Error('Supabase istemcisi yüklenemedi.');

const SUPABASE_URL='https://uziefomdqnwdbbgudklt.supabase.co';
const SUPABASE_PUBLISHABLE_KEY='sb_publishable_ohN6XXu2lI2S41yF-fH4Rw_s02h3qPR';
const supabase=createClient(SUPABASE_URL,SUPABASE_PUBLISHABLE_KEY);
const $=s=>document.querySelector(s);
let user=null,org=null,tasks=[],agents=[],workflows=[],decisions=[],filter='all';
const statusText={todo:'Bekliyor',in_progress:'Devam ediyor',blocked:'Engellendi',done:'Tamamlandı',cancelled:'İptal'};
const esc=v=>String(v??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
function toast(m){const e=$('#toast');e.textContent=m;e.classList.add('show');setTimeout(()=>e.classList.remove('show'),2800)}
function busy(f,on){const b=f.querySelector('[type=submit]');if(b){b.disabled=on;b.dataset.label??=b.textContent;b.textContent=on?'Bekleyin…':b.dataset.label}}
function showAuth(m=''){ $('#authGate').hidden=false;$('#workspaceGate').hidden=true;$('#appShell').hidden=true;$('#authMessage').textContent=m}
function showWorkspace(m=''){ $('#authGate').hidden=true;$('#workspaceGate').hidden=false;$('#appShell').hidden=true;$('#workspaceMessage').textContent=m}
function showApp(){ $('#authGate').hidden=true;$('#workspaceGate').hidden=true;$('#appShell').hidden=false}
async function loadWorkspace(){
 if(!user)return showAuth();
 try{
  // Prefer the owner relationship so a freshly provisioned workspace is found immediately.
  const {data:owned,error:ownerError}=await supabase.from('organizations').select('id,name').eq('owner_user_id',user.id).order('created_at',{ascending:true}).limit(1);
  if(ownerError)throw ownerError;
  if(owned?.length){org=owned[0];showApp();await refreshAll();return}
  const {data:members,error}=await supabase.from('organization_members').select('organization_id,role').eq('user_id',user.id);
  if(error)throw error;
  if(!members?.length)return showWorkspace('Başlamak için şirketinin çalışma alanını oluştur.');
  const {data:orgs,error:e}=await supabase.from('organizations').select('id,name').in('id',members.map(x=>x.organization_id));
  if(e)throw e;
  if(!orgs?.length)return showWorkspace('Şirket bilgisi alınamadı.');
  org=orgs[0];showApp();await refreshAll();
 }catch(error){
  console.error('NEXORA workspace load failed',error);
  if(org)showApp();else showAuth('Çalışma alanı yüklenemedi: '+(error?.message||'Bağlantıyı yenileyip tekrar dene.'));
 }
}
async function refreshAll(){await Promise.all([loadTasks(),loadAgents(),loadWorkflows(),loadDecisions(),loadEvidence()]);renderAnalytics();renderPulse()}
async function loadTasks(){const {data,error}=await supabase.from('tasks').select('id,title,status,priority,assigned_to,due_at,created_at,updated_at').eq('organization_id',org.id).order('created_at',{ascending:false}).limit(250);if(error)return toast('Görevler yüklenemedi: '+error.message);tasks=data||[];renderTasks()}
function taskRows(rows,all=false){return rows.map(t=>'<tr><td><b>'+esc(t.title)+'</b></td><td>'+(t.assigned_to===user.id?'Bana atandı':'Atama bekliyor')+'</td>'+(all?'<td>'+esc(t.priority)+'</td>':'')+'<td><span class="status '+(t.status==='done'?'done':t.status==='in_progress'?'progress':'pending')+'">'+esc(statusText[t.status]||t.status)+'</span></td>'+(all?'<td><button class="text-btn" data-advance="'+t.id+'">Durumu ilerlet</button></td>':'<td>'+new Date(t.created_at).toLocaleDateString('tr-TR')+'</td>')+'</tr>').join('')}
function renderTasks(){
 const recent=$('#recentTasks'),all=$('#allTasks');if(!recent||!all)return;
 recent.innerHTML=tasks.length?taskRows(tasks.slice(0,6)):'<tr><td colspan="4">Henüz görev yok.</td></tr>';
 const rows=filter==='all'?tasks:tasks.filter(t=>filter==='active'?t.status==='in_progress':filter==='pending'?['todo','blocked'].includes(t.status):t.status==='done');
 all.innerHTML=rows.length?taskRows(rows,true):'<tr><td colspan="5">Görev bulunamadı.</td></tr>';
 $('#navTaskCount').textContent=tasks.filter(t=>!['done','cancelled'].includes(t.status)).length;
 $('#statActive').textContent=tasks.filter(t=>t.status==='in_progress').length;
 $('#statPending').textContent=tasks.filter(t=>['todo','blocked'].includes(t.status)).length;
 $('#statVerified').textContent=tasks.filter(t=>t.status==='done').length;
 $('#statFlows').textContent=workflows.filter(w=>w.status==='active').length;
 document.querySelectorAll('[data-advance]').forEach(b=>b.onclick=()=>advanceTask(b.dataset.advance));
}
async function advanceTask(id){const t=tasks.find(x=>x.id===id);if(!t)return;const next=t.status==='todo'||t.status==='blocked'?'in_progress':t.status==='in_progress'?'done':t.status;const {error}=await supabase.from('tasks').update({status:next,updated_at:new Date().toISOString()}).eq('id',id).eq('organization_id',org.id);if(error)return toast(error.message);if(next==='done')await supabase.from('evidence_records').insert({organization_id:org.id,task_id:id,submitted_by:user.id,evidence_type:'system_log',title:t.title+' tamamlanma kaydı',content:'Görev NEXORA üzerinden tamamlandı.',metadata:{status:'done'}});await loadTasks();toast('Görev güncellendi.')}
async function loadAgents(){const {data,error}=await supabase.from('ai_agents').select('id,name,purpose,status,created_at').eq('organization_id',org.id).order('created_at',{ascending:false});if(error)return;agents=data||[];$('#agentList').innerHTML=agents.length?agents.map(a=>'<div class="record-row"><div><b>'+esc(a.name)+'</b><small>'+esc(a.purpose||'Rol tanımı')+'</small></div><button class="secondary-btn" data-agent="'+a.id+'">'+(a.status==='active'?'Duraklat':'Etkinleştir')+'</button></div>').join(''):'<p>Henüz dijital çalışan yok.</p>';document.querySelectorAll('[data-agent]').forEach(b=>b.onclick=async()=>{const a=agents.find(x=>x.id===b.dataset.agent);const {error}=await supabase.from('ai_agents').update({status:a.status==='active'?'paused':'active'}).eq('id',a.id).eq('organization_id',org.id);if(error)return toast(error.message);loadAgents()})}
async function loadWorkflows(){const {data,error}=await supabase.from('workflows').select('id,name,status,created_at').eq('organization_id',org.id).order('created_at',{ascending:false});if(error)return;workflows=data||[];$('#workflowList').innerHTML=workflows.length?workflows.map(w=>'<div class="record-row"><div><b>'+esc(w.name)+'</b><small>'+esc(w.status)+'</small></div><button class="secondary-btn" data-flow="'+w.id+'">'+(w.status==='active'?'Duraklat':'Etkinleştir')+'</button></div>').join(''):'<p>Henüz iş akışı yok.</p>';document.querySelectorAll('[data-flow]').forEach(b=>b.onclick=async()=>{const w=workflows.find(x=>x.id===b.dataset.flow);const {error}=await supabase.from('workflows').update({status:w.status==='active'?'paused':'active'}).eq('id',w.id).eq('organization_id',org.id);if(error)return toast(error.message);loadWorkflows()})}
async function loadDecisions(){const {data,error}=await supabase.from('decision_trials').select('id,title,status,forecast,created_at').eq('organization_id',org.id).order('created_at',{ascending:false}).limit(30);if(error)return;decisions=data||[];$('#decisionHistory').innerHTML=decisions.length?decisions.map(d=>'<div class="record-row"><div><b>'+esc(d.title)+'</b><small>'+esc(d.status)+' · '+new Date(d.created_at).toLocaleDateString('tr-TR')+'</small></div><span class="status pending">Kayıtlı</span></div>').join(''):'<p>Henüz karar simülasyonu yok.</p>'}
async function loadEvidence(){const {data,error}=await supabase.from('evidence_records').select('id,title,evidence_type,content,content_hash,created_at').eq('organization_id',org.id).order('created_at',{ascending:false}).limit(100);if(error)return;$('#proofRecords').innerHTML=data?.length?data.map(x=>'<div class="record-row"><div><b>'+esc(x.title)+'</b><small>'+esc(x.evidence_type)+' · '+new Date(x.created_at).toLocaleString('tr-TR')+' · '+esc((x.content||'').slice(0,100))+'</small></div><span class="status done">Kayıtlı</span></div>').join(''):'<p>Henüz kanıt kaydı yok.</p>'}
function renderAnalytics(){
 const details=$('#workspaceDetails');if(details)details.innerHTML='<div class="record-row"><div><b>'+esc(org?.name||'NEXORA')+'</b><small>Çalışma alanı</small></div><span class="status done">Bağlı</span></div><div class="record-row"><div><b>'+esc(user?.email||'')+'</b><small>Oturum hesabı</small></div></div>';const open=tasks.filter(t=>!['done','cancelled'].includes(t.status));const done=tasks.filter(t=>t.status==='done').length;const denominator=tasks.filter(t=>t.status!=='cancelled').length;$('#analyticsOpen').textContent=open.length;$('#analyticsOverdue').textContent=open.filter(t=>t.due_at&&new Date(t.due_at)<new Date()).length;$('#analyticsBlocked').textContent=open.filter(t=>t.status==='blocked').length;$('#analyticsCompletion').textContent=(denominator?Math.round(done/denominator*100):0)+'%';$('#analyticsBreakdown').innerHTML=['todo','in_progress','blocked','done','cancelled'].map(s=>'<div class="record-row"><b>'+statusText[s]+'</b><span>'+tasks.filter(t=>t.status===s).length+'</span></div>').join('')}
function renderPulse(){const overdue=tasks.filter(t=>!['done','cancelled'].includes(t.status)&&t.due_at&&new Date(t.due_at)<new Date());const blocked=tasks.filter(t=>t.status==='blocked');const items=[...overdue.map(t=>'Geciken görev: '+t.title),...blocked.map(t=>'Engellenen görev: '+t.title)];$('#pulseFindings').innerHTML=items.length?items.map(x=>'<div class="pulse-item">'+esc(x)+'</div>').join(''):'<p>Şu anda kayıtlı görevlerde belirgin bir risk görünmüyor.</p>'}
function showView(v){document.querySelectorAll('.view').forEach(x=>x.classList.toggle('active',x.id==='view-'+v));document.querySelectorAll('.nav-item').forEach(x=>x.classList.toggle('active',x.dataset.view===v));const labels={overview:'Genel Bakış',tasks:'Görev Merkezi',agents:'Dijital Çalışanlar',decisions:'Karar Simülatörü',proof:'Kanıt Defteri',flows:'İş Akışları',analytics:'Analizler',integrations:'Entegrasyonlar',settings:'Ayarlar'};$('#crumbName').textContent=labels[v]||v;$('#pageTitle').textContent=labels[v]||v;$('#pageSub').textContent=labels[v]+' · NEXORA çalışma alanı';$('#sidebar').classList.remove('open')}
document.querySelectorAll('.nav-item').forEach(b=>b.addEventListener('click',()=>showView(b.dataset.view)));
document.querySelectorAll('[data-goto]').forEach(b=>b.addEventListener('click',e=>{e.preventDefault();showView(b.dataset.goto)}));
document.querySelectorAll('.tab').forEach(b=>b.addEventListener('click',()=>{filter=b.dataset.filter;document.querySelectorAll('.tab').forEach(x=>x.classList.toggle('active',x===b));renderTasks()}));
function openModal(){$('#modal').classList.add('open')}function closeModal(){$('#modal').classList.remove('open')}window.openModal=openModal;
$('#newTaskBtn').onclick=openModal;$('#newTaskBtnAlt').onclick=openModal;$('#closeModal').onclick=closeModal;$('#cancelModal').onclick=closeModal;$('#modal').onclick=e=>{if(e.target.id==='modal')closeModal()};
$('#mobileMenu').onclick=()=>$('#sidebar').classList.toggle('open');
$('#exportReportBtn').onclick=()=>{const cols=['title','status','priority','due_at','created_at'];const q=v=>'\"'+String(v??'').replace(/\"/g,'\"\"')+'\"';const csv=[cols.join(','),...tasks.map(t=>cols.map(k=>q(t[k])).join(','))].join('\\r\\n');const url=URL.createObjectURL(new Blob(['\\ufeff',csv],{type:'text/csv;charset=utf-8'}));const a=document.createElement('a');a.href=url;a.download='nexora-tasks.csv';a.click();URL.revokeObjectURL(url)};
$('#authMode').onchange=()=>{const signup=$('#authMode').value==='signup';$('#authNameWrap').hidden=!signup;$('#authSubmit').textContent=signup?'Hesap oluştur':'Giriş yap'};
$('#authForm').addEventListener('submit',async e=>{
 e.preventDefault();
 const form=e.currentTarget;
 const email=$('#authEmail').value.trim();
 const password=$('#authPassword').value;
 const signup=$('#authMode').value==='signup';
 $('#authMessage').textContent='';
 busy(form,true);
 try{
  const request=signup
   ? supabase.auth.signUp({email,password,options:{emailRedirectTo:window.location.origin,data:{display_name:$('#authName').value.trim()||email.split('@')[0]}}})
   : supabase.auth.signInWithPassword({email,password});
  const result=await Promise.race([
   request,
   new Promise((_,reject)=>setTimeout(()=>reject(new Error('Bağlantı zaman aşımına uğradı. İnternet bağlantını kontrol edip tekrar dene.')),20000))
  ]);
  if(result.error) throw result.error;
  if(signup&&!result.data.session){
   $('#authMessage').textContent='Hesabın oluşturuldu. E-postanı doğrula, ardından giriş yap.';$('#resendConfirm').hidden=false;
   return;
  }
  user=result.data.user;
  await loadWorkspace();
 }catch(error){
  $('#authMessage').textContent=error?.message||'İşlem tamamlanamadı. Tekrar dene.';if(/not confirmed|email not confirmed/i.test(error?.message||''))$('#resendConfirm').hidden=false;
 }finally{
  busy(form,false);
 }
});
$('#resendConfirm').addEventListener('click',async()=>{
 const email=$('#authEmail').value.trim();
 if(!email){$('#authMessage').textContent='Önce e-posta adresini yaz.';return}
 const button=$('#resendConfirm');button.disabled=true;button.textContent='Gönderiliyor…';
 try{
  const {error}=await supabase.auth.resend({type:'signup',email,options:{emailRedirectTo:window.location.origin}});
  if(error)throw error;
  $('#authMessage').textContent='Yeni doğrulama e-postası gönderildi. Gelen kutunu ve spam klasörünü kontrol et.';
 }catch(error){$('#authMessage').textContent=error?.message||'E-posta gönderilemedi.'}
 finally{button.disabled=false;button.textContent='Doğrulama e-postasını yeniden gönder'}
});
$('#workspaceForm').addEventListener('submit',async e=>{e.preventDefault();busy(e.currentTarget,true);const {data:o,error}=await supabase.from('organizations').insert({name:$('#companyName').value.trim(),owner_user_id:user.id}).select('id,name').single();if(error){busy(e.currentTarget,false);return $('#workspaceMessage').textContent=error.message}const {error:me}=await supabase.from('organization_members').insert({organization_id:o.id,user_id:user.id,role:'owner'});busy(e.currentTarget,false);if(me)return $('#workspaceMessage').textContent=me.message;org=o;showApp();await refreshAll()});
$('#taskForm').addEventListener('submit',async e=>{e.preventDefault();const due=$('#taskDueAt').value;const {error}=await supabase.from('tasks').insert({organization_id:org.id,title:$('#taskName').value.trim(),description:$('#taskDescription').value.trim(),priority:({'Normal':'normal','Yüksek':'high','Kritik':'urgent'})[$('#taskPriority').value],assigned_to:$('#taskOwner').value==='self'?user.id:null,due_at:due?new Date(due).toISOString():null,created_by:user.id});if(error)return toast(error.message);e.target.reset();closeModal();await loadTasks();showView('tasks');toast('Görev kaydedildi')});
$('#agentForm').addEventListener('submit',async e=>{e.preventDefault();const {error}=await supabase.from('ai_agents').insert({organization_id:org.id,name:$('#agentName').value.trim(),purpose:$('#agentRole').value.trim(),status:'draft',created_by:user.id});if(error)return toast(error.message);e.target.reset();await loadAgents();toast('Çalışan profili oluşturuldu')});
$('#workflowForm').addEventListener('submit',async e=>{e.preventDefault();const {error}=await supabase.from('workflows').insert({organization_id:org.id,name:$('#workflowName').value.trim(),status:'draft',definition:{steps:[]},created_by:user.id});if(error)return toast(error.message);e.target.reset();await loadWorkflows();toast('İş akışı oluşturuldu')});
$('#decisionForm').addEventListener('submit',async e=>{e.preventDefault();const title=$('#decisionTitle').value.trim(),boost=Number($('#capacityBoost').value)||0,stress=Number($('#stressLoad').value)||0;const baseline=Math.min(100,Math.max(0,tasks.filter(t=>t.status==='blocked').length*15+tasks.filter(t=>t.due_at&&new Date(t.due_at)<new Date()&&!['done','cancelled'].includes(t.status)).length*8));const proposed=Math.max(0,baseline-Math.round(boost*.3));const stressed=Math.min(100,baseline+Math.round(stress*.35));const forecast={baseline:{score:baseline},proposed:{score:proposed},stress:{score:stressed},model:'NEXORA heuristic v1'};$('#decisionResult').innerHTML='<div class="decision-cards"><div class="decision-card"><b>Mevcut</b><strong>'+baseline+'/100</strong></div><div class="decision-card recommended"><b>Önerilen</b><strong>'+proposed+'/100</strong></div><div class="decision-card"><b>Stres</b><strong>'+stressed+'/100</strong></div></div><p>Bu değerler sezgisel senaryo puanlarıdır; kesin tahmin değildir.</p>';const {error}=await supabase.from('decision_trials').insert({organization_id:org.id,created_by:user.id,title,decision_context:$('#decisionContext').value,baseline,proposed_scenario:{capacity_boost_percent:boost},stress_scenario:{workload_increase_percent:stress},forecast,confidence_label:'heuristic',status:'simulated'});if(error)return toast('Hesaplandı ancak kaydedilemedi: '+error.message);await loadDecisions();toast('Senaryo kaydedildi')});
$('#evidenceForm').addEventListener('submit',async e=>{e.preventDefault();const file=$('#evidenceFile').files[0];let path=null;if(file){if(file.size>6*1024*1024)return toast('Dosya 6 MB sınırını aşamaz');path=org.id+'/'+user.id+'/'+crypto.randomUUID()+'-'+file.name.replace(/[^a-zA-Z0-9._-]/g,'_');const {error}=await supabase.storage.from('nexora-evidence').upload(path,file);if(error)return toast(error.message)}const {error}=await supabase.from('evidence_records').insert({organization_id:org.id,submitted_by:user.id,evidence_type:file?'file':'note',title:$('#evidenceTitle').value.trim(),content:$('#evidenceContent').value.trim(),storage_path:path,metadata:{file_name:file?.name||null}});if(error)return toast(error.message);e.target.reset();await loadEvidence();toast('Kanıt kaydedildi')});
$('#aiForm').addEventListener('submit',async e=>{e.preventDefault();const answer=$('#aiAnswer'),button=e.currentTarget.querySelector('button');button.disabled=true;answer.hidden=false;answer.textContent='Yanıt hazırlanıyor…';const {data,error}=await supabase.functions.invoke('nexora-assistant',{body:{organization_id:org.id,message:$('#aiPrompt').value.trim()}});button.disabled=false;answer.textContent=error?(data?.error||error.message):(data?.answer||'Yanıt alınamadı')});
async function signOut(){await supabase.auth.signOut();user=null;org=null;showAuth('Oturum kapatıldı')}$('#signOutBtn').onclick=signOut;$('#signOutSettings').onclick=signOut;
supabase.auth.onAuthStateChange((event,session)=>{if(session?.user){user=session.user}else if(event==='SIGNED_OUT'||!session){user=null;org=null;showAuth()}});
const {data:{session}}=await supabase.auth.getSession();if(session?.user){user=session.user;await loadWorkspace()}else showAuth();

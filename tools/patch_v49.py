from pathlib import Path
root=Path('.')
htmlp=root/'app/src/main/assets/index.html'
s=htmlp.read_text(encoding='utf-8')

def replace(old,new,count=1):
    global s
    n=s.count(old)
    if n!=count:
        raise SystemExit(f'Expected {count}, found {n}: {old[:120]}')
    s=s.replace(old,new)

replace('<title>Küllerin Yemini — Android v4.8</title>','<title>Küllerin Yemini — Android v4.9</title>')
replace("localStorage.setItem('arena3d48',raw)","localStorage.setItem('arena3d49',raw)")
replace("const keys=['arena3d48','arena3d47'","const keys=['arena3d49','arena3d48','arena3d47'")
replace("version:48,meshes:","version:49,meshes:")
replace("version:48,rebelStage","version:49,rebelStage",2)
replace("S(.65,.67,.70)))),face,2);","S(.54,.59,.57)))),face,2);")
replace("S(.44*scale,.52*scale,.43*scale))),skin,2);","S(.39*scale,.46*scale,.39*scale))),skin,2);")
replace("S(.455*scale,.255*scale,.44*scale))),hair,9);","S(.39*scale,.205*scale,.38*scale))),hair,9);")
replace("cameraDist=6.8,cameraResolvedDist=6.8","cameraDist=5.8,cameraResolvedDist=5.8")
replace("cameraYaw=0;cameraDist=6.8;cameraResolvedDist=6.8;player.x=0;player.z=7","cameraYaw=0;cameraDist=5.8;cameraResolvedDist=5.8;player.x=0;player.z=7")
replace("Number(d.cameraDist))):6.8","Number(d.cameraDist))):5.8")
replace("let target=[player.x,1.0,player.z],camH=worldZone==='city'?4.0:worldZone==='villa'?3.8:worldZone==='hinterland'?4.4:3.55;","let target=[player.x,1.0,player.z],camH=worldZone==='city'?3.25:worldZone==='villa'?3.05:worldZone==='hinterland'?3.65:2.85;")
replace("const wanted=Math.max(3.0,Math.min(13,Number(requested)||6.8));","const wanted=Math.max(4.2,Math.min(12,Number(requested)||5.8));")
replace("cameraDist=zone==='city'?8.5:zone==='villa'?7.8:zone==='hinterland'?9.5:6.8","cameraDist=zone==='city'?7.2:zone==='villa'?6.8:zone==='hinterland'?8.0:5.8")
replace("Math.max(5.0,Math.min(13,Number(d.cameraDist)))","Math.max(4.2,Math.min(12,Number(d.cameraDist)))",2)
replace("cameraDist=Math.max(5.5,Math.min(13,cameraDist+Math.sign(e.deltaY)*.65))","cameraDist=Math.max(4.2,Math.min(12,cameraDist+Math.sign(e.deltaY)*.65))")
replace("const wanted=mobile?(memoryGB>=6?1024:512):1024;","const wanted=mobile?(memoryGB>=4?1024:512):2048;")
replace("const w=canvas.clientWidth,h=canvas.clientHeight,dpr=Math.min((navigator.maxTouchPoints>0?1.2:1.5),window.devicePixelRatio||1)*adaptiveRenderScale;","const w=canvas.clientWidth,h=canvas.clientHeight,dpr=Math.min((navigator.maxTouchPoints>0?1.45:1.85),window.devicePixelRatio||1)*adaptiveRenderScale;")
replace("{id:'ultra',label:'ULTRA',min:1.0,max:1.25,stepDown:.08,stepUp:.025}","{id:'ultra',label:'ULTRA',min:1.0,max:1.45,stepDown:.08,stepUp:.025}")
replace("localStorage.getItem('arena_quality_mode_v48')","localStorage.getItem('arena_quality_mode_v49')")
replace("localStorage.setItem('arena_quality_mode_v48',qualityMode.id)","localStorage.setItem('arena_quality_mode_v49',qualityMode.id)")

replace("function drawHumanoidNPC(x,z,phase,robe,skin=[.53,.36,.27],hair=[.16,.10,.07],kind='citizen',scale=1){\n const step=Math.sin(phase)*.20,root=mul(T(x,0,z),RY(Math.sin(phase*.12)*.08));", "function drawHumanoidNPC(x,z,phase,robe,skin=[.53,.36,.27],hair=[.16,.10,.07],kind='citizen',scale=1,facing=0){\n const step=Math.sin(phase)*.20,root=mul(T(x,0,z),RY(facing+Math.sin(phase*.12)*.08));")
replace("draw(meshes.torso,mul(root,mul(T(0,1.0*scale,0),S(.78*scale,1.0*scale,.88*scale))),robe,3);", "draw(meshes.torso,mul(root,mul(T(0,1.0*scale,0),S(.78*scale,1.0*scale,.88*scale))),kind==='gladiator'?skin:robe,kind==='gladiator'?2:3);")

anchor="function drawPedestrian(x,z,phase,robe){let palette=robe||C.cloth;drawHumanoidNPC(x,z,phase,palette,[.50,.34,.25],[.12,.075,.05],'citizen',.82);}\n"
if s.count(anchor)!=1: raise SystemExit('Pedestrian anchor missing')
addition=r'''function drawPedestrian(x,z,phase,robe){let palette=robe||C.cloth;drawHumanoidNPC(x,z,phase,palette,[.50,.34,.25],[.12,.075,.05],'citizen',.82);}
function drawLudusSparringNPC(x,z,phase,variant=0){
 const yaw=Math.atan2(player.x-x,player.z-z),cycle=elapsed*1.45+phase,slash=Math.sin(cycle*.82+variant)*.30;
 const robes=[[.34,.12,.075],[.16,.23,.26],[.39,.27,.13]];
 const skins=[[.57,.38,.28],[.43,.28,.21],[.62,.42,.30]];
 const hairs=[[.10,.065,.045],[.19,.12,.08],[.28,.17,.10]];
 const root=mul(T(x,0,z),RY(yaw));
 drawHumanoidNPC(x,z,phase,robes[variant%3],skins[variant%3],hairs[variant%3],'gladiator',1.02,yaw);
 const shield=part(root,[-.48,1.14,-.28],[.05,0,-.12],[.36,.48,.075]);
 draw(meshes.sphere,shield,[.30,.16,.085],7);
 draw(meshes.cyl,part(root,[-.48,1.14,-.355],[Math.PI/2,0,0],[.095,.10,.095]),C.gold,4);
 for(let k=-1;k<=1;k++)draw(meshes.box,part(root,[-.48+k*.22,1.14,-.356],[0,0,0],[.025,.84,.022]),C.gold,4);
 const sword=part(root,[.50+slash*.14,1.10,-.24],[.16,0,-.16+slash],[.075,.075,.075]);
 draw(meshes.cyl,mul(sword,mul(T(0,-.12,0),S(1,2.2,1))),[.23,.13,.075],7);
 draw(meshes.cyl,mul(sword,mul(T(0,.02,0),S(1.7,.18,1.7))),C.gold,4);
 draw(meshes.blade,mul(sword,mul(T(0,.62,0),S(.64,.78,.64))),[.47,.29,.16],7);
 draw(meshes.sphere,part(root,[.36,1.34,-.16],[0,0,-.14],[.18,.13,.16]),[.42,.40,.34],1);
 draw(meshes.box,part(root,[.48,.91,-.25],[0,0,slash*.55],[.18,.24,.16]),[.24,.15,.10],8);
 for(let j=0;j<3;j++)draw(meshes.box,part(root,[-.20+j*.20,.60,-.02],[0,0,Math.sin(cycle+j)*.05],[.12,.30,.07]),j%2?robes[variant%3]:[.22,.12,.075],8);
}
'''
s=s.replace(anchor,addition)

anchor2="if(kind==='dominus'||kind==='lanista')draw(meshes.cyl,mul(root,mul(T(0,2.13*scale,0),S(.025*scale,.30*scale,.025*scale))),C.gold,4);\n}"
if s.count(anchor2)!=1: raise SystemExit('NPC detail insertion anchor missing')
detail=r'''if(kind==='dominus'||kind==='lanista')draw(meshes.cyl,mul(root,mul(T(0,2.13*scale,0),S(.025*scale,.30*scale,.025*scale))),C.gold,4);
 const nearDetail=Math.hypot(x-player.x,z-player.z)<18;
 if(nearDetail){
  for(const side of [-1,1]){
   draw(meshes.faceSphere,mul(root,mul(T(side*.076*scale,1.887*scale,-.207*scale),S(.024*scale,.020*scale,.012*scale))),[.34,.22,.15],2);
   draw(meshes.faceSphere,mul(root,mul(T(side*.076*scale,1.884*scale,-.221*scale),S(.010*scale,.012*scale,.008*scale))),[.055,.035,.025],9);
   draw(meshes.muscle,part(root,[side*.078*scale,1.918*scale,-.192*scale],[0,0,-side*.08],[.055*scale,.014*scale,.020*scale]),hair,9);
   draw(meshes.faceSphere,mul(root,mul(T(side*.16*scale,1.80*scale,-.15*scale),S(.075*scale,.085*scale,.07*scale))),skin,2);
  }
  draw(meshes.nose,mul(root,mul(T(0,1.82*scale,-.235*scale),S(.32*scale,.24*scale,.37*scale))),skin,2);
  draw(meshes.faceSphere,mul(root,mul(T(0,1.71*scale,-.218*scale),S(.105*scale,.030*scale,.025*scale))),[.30,.13,.11],9);
  if(['gladiator','rival','cassian','dominus','lanista'].includes(kind)){
   draw(meshes.muscle,part(root,[0,1.48*scale,-.19*scale],[0,0,0],[.32*scale,.095*scale,.07*scale]),skin,2);
   for(let row=0;row<3;row++)for(const side of [-1,1])draw(meshes.sphere,mul(root,mul(T(side*.085*scale,(1.22-row*.105)*scale,-.245*scale),S(.075*scale,.045*scale,.027*scale))),skin,2);
   for(const side of [-1,1]){
    draw(meshes.sphere,mul(root,mul(T(side*.18*scale,1.37*scale,-.205*scale),S(.17*scale,.13*scale,.065*scale))),skin,2);
    draw(meshes.box,part(root,[side*.39*scale,1.28*scale,-.015*scale],[0,0,side*.08],[.12*scale,.30*scale,.16*scale]),[.30,.19,.12],8);
    draw(meshes.box,part(root,[side*.14*scale,.93*scale,-.27*scale],[0,0,side*.07],[.11*scale,.20*scale,.035*scale]),C.gold,4);
    draw(meshes.box,part(root,[side*.20*scale,.19*scale,-.12*scale],[0,0,0],[.23*scale,.10*scale,.34*scale]),[.20,.13,.09],7);
   }
   draw(meshes.box,part(root,[0,.97*scale,-.285*scale],[0,0,0],[.52*scale,.065*scale,.035*scale]),C.gold,4);
   for(let riv=-2;riv<=2;riv++)draw(meshes.sphere,mul(root,mul(T(riv*.10*scale,.97*scale,-.315*scale),S(.018*scale,.018*scale,.012*scale))),C.gold,4);
   for(let row=0;row<3;row++)draw(meshes.box,part(root,[0,.47*scale,-.025*scale],[0,0,0],[.70*scale,.035*scale,.38*scale]),[.24,.14,.085],8);
  }else{
   for(let side of [-1,1])for(let k=0;k<2;k++)draw(meshes.box,part(root,[side*(.11+k*.07)*scale,(1.23-k*.13)*scale,-.225*scale],[0,0,side*.08],[.025*scale,.42*scale,.018*scale]),[.52,.39,.27],3);
   draw(meshes.box,part(root,[0,.55*scale,-.02*scale],[0,0,0],[.66*scale,.06*scale,.38*scale]),C.gold,4);
  }
 }
}'''
s=s.replace(anchor2,detail)

anchor3="draw(meshes.cyl,mul(T(0,-.015,0),S(18,.08,18)),C.sand,5);for(let i=-5;i<=5;i++){block(i*1.45,.02,9,.92,.08,.22,C.stone2);block(i*1.45,.02,-9,.92,.08,.22,C.stone2);}"
replace(anchor3,anchor3+"\n // Three worn drill rings and chalked footwork lanes cut into the training sand.\n for(const r of [2.6,3.3,4.0])draw(meshes.ring,mul(T(0,.035,0),S(r,1,r)),[.38,.29,.19],5);\n for(let i=0;i<16;i++){const a=i*Math.PI/8;block(Math.cos(a)*3.45,.038,Math.sin(a)*3.45,.48,.018,.035,[.69,.56,.39],a,5);}")
replace("for(let i=0;i<3;i++){let x=-3.5+i*3.5,z=2+Math.sin(elapsed*.45+i)*1.4;drawPedestrian(x,z,elapsed*4+i*2,[C.cloth,C.blue,C.red][i]);}","for(let i=0;i<3;i++){let x=-3.5+i*3.5,z=2+Math.sin(elapsed*.45+i)*1.2;drawLudusSparringNPC(x,z,elapsed*1.1+i*1.8,i);}")
s=s.replace('ÇEVRİMDIŞI SÜRÜM v4.8','ÇEVRİMDIŞI SÜRÜM v4.9 · GELİŞTİRİLMİŞ GLADYATÖR MODELLERİ').replace('ÇEVRİMDIŞI SÜRÜM v3.1','ÇEVRİMDIŞI SÜRÜM v4.9 · GELİŞTİRİLMİŞ GLADYATÖR MODELLERİ')
replace('v3.1: v3.0 düşme animasyonu ve darbe fiziği korunur.','v4.9: Yakın kamera, gelişmiş yüz/giysi ayrıntıları ve silahlı talim animasyonları.')
s=s.replace('version:48','version:49')
s=s.replace("saveKey:'arena3d46'","saveKey:'arena3d49'")
htmlp.write_text(s,encoding='utf-8')

p=root/'app/build.gradle'
t=p.read_text(encoding='utf-8').replace('versionCode 48','versionCode 49').replace("versionName '4.8'","versionName '4.9'")
p.write_text(t,encoding='utf-8')
p=root/'app/src/main/assets/sw.js'
t=p.read_text(encoding='utf-8').replace('kuller-arena-v48-offline','kuller-arena-v49-offline')
p.write_text(t,encoding='utf-8')
p=root/'tools/check_game.py'
t=p.read_text(encoding='utf-8').replace('versionCode 48','versionCode 49').replace("versionName '4.8'","versionName '4.9'").replace('kuller-arena-v48-offline','kuller-arena-v49-offline').replace("localStorage.setItem('arena3d48',raw)","localStorage.setItem('arena3d49',raw)").replace('Android v4.8 / PWA v48','Android v4.9 / PWA v49')
p.write_text(t,encoding='utf-8')
for name in ['README_TR.md','TEST_RAPORU_v4_7_TR.txt','BUILD_NOTES_TR.txt']:
 p=root/name
 if p.exists():
  t=p.read_text(encoding='utf-8')
  t+='\n\nv4.9: Yetişkin karakter oranları iyileştirildi; yakın NPC yüzleri ve gladyatör ekipmanları ayrıntılandırıldı; Ludus merkezine halka işaretli talim zemini ve kılıç-kalkanlı hareketli talimciler eklendi; kamera omuz hizasına yaklaştırıldı; yüksek kalite çizim/texture limiti güncellendi.\n'
  p.write_text(t,encoding='utf-8')
print('patched v4.9')

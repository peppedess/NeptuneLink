// WebUi.h — pagina web (telefono e PC) servita dalla XIAO.
#pragma once
#include <Arduino.h>

static const char INDEX_HTML[] PROGMEM = R"HTML(<!doctype html>
<html lang="it"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<meta name="theme-color" content="#14161a">
<title>Neptune 3 Pro</title>
<style>
:root{--bg:#14161a;--card:#1d2026;--line:#2b2f37;--tx:#e8eaed;--mut:#9aa0a6;--acc:#4f9cf9;--ok:#3ecf8e;--warn:#f5a623;--bad:#ff5d5d}
*{box-sizing:border-box}body{margin:0;font:15px/1.4 system-ui,-apple-system,Segoe UI,Roboto,sans-serif;background:var(--bg);color:var(--tx)}
header{display:flex;align-items:center;justify-content:space-between;padding:14px 16px;position:sticky;top:0;background:var(--bg);z-index:2;border-bottom:1px solid var(--line)}
h1{font-size:17px;margin:0}.pill{font-size:12px;padding:3px 10px;border-radius:99px;background:var(--line);color:var(--mut)}
.pill.on{background:#1f3b2e;color:var(--ok)}.pill.pr{background:#1c2d47;color:var(--acc)}.pill.pa{background:#3d2f17;color:var(--warn)}
main{max-width:760px;margin:auto;padding:12px;display:grid;gap:12px}
.card{background:var(--card);border:1px solid var(--line);border-radius:16px;padding:14px}
.card h2{font-size:13px;text-transform:uppercase;letter-spacing:.06em;color:var(--mut);margin:0 0 10px}
.temps{display:grid;grid-template-columns:1fr 1fr;gap:10px}.t b{font-size:28px;font-weight:600}.t span{color:var(--mut)}
.row{display:flex;gap:8px;flex-wrap:wrap;align-items:center}
button,.btn{appearance:none;border:0;border-radius:12px;padding:10px 14px;font:inherit;font-weight:600;background:var(--line);color:var(--tx);cursor:pointer}
button.p{background:var(--acc);color:#fff}button.w{background:var(--warn);color:#111}button.d{background:var(--bad);color:#fff}
button:disabled{opacity:.4}
.bar{height:10px;border-radius:99px;background:var(--line);overflow:hidden;margin:10px 0 6px}.bar i{display:block;height:100%;background:var(--acc);width:0;transition:width .5s}
.mut{color:var(--mut);font-size:13px}
ul{list-style:none;margin:0;padding:0}li{display:flex;align-items:center;gap:8px;padding:10px 0;border-top:1px solid var(--line)}li:first-child{border-top:0}
li .n{flex:1;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
#log{height:220px;overflow:auto;background:#0f1115;border-radius:10px;padding:8px;font:12px/1.45 ui-monospace,Menlo,Consolas,monospace;white-space:pre-wrap;color:#c9d1d9}
input[type=text]{flex:1;min-width:0;background:#0f1115;border:1px solid var(--line);color:var(--tx);border-radius:10px;padding:10px;font:inherit}
.drop{display:block;cursor:pointer;border:2px dashed var(--line);border-radius:14px;padding:18px;text-align:center;color:var(--mut)}
.drop.hi{border-color:var(--acc);color:var(--acc)}
</style></head><body>
<header><h1>Neptune 3 Pro</h1><span id="st" class="pill">…</span></header>
<main>
<section class="card"><h2>Temperature</h2>
<div class="temps"><div class="t">Ugello<br><b id="tn">–</b> <span id="tnt"></span></div><div class="t">Piatto<br><b id="tb">–</b> <span id="tbt"></span></div></div>
<div class="row" style="margin-top:12px">
<button onclick="pre(200,60)">PLA 200/60</button><button onclick="pre(230,70)">PETG 230/70</button><button onclick="pre(0,0)">Spegni</button></div></section>

<section class="card" id="jobc"><h2>Stampa</h2>
<div id="job" class="mut">Nessuna stampa in corso</div>
<div class="bar"><i id="pb"></i></div>
<div class="mut" id="jinfo"></div>
<div class="row" style="margin-top:10px">
<button class="w" id="bpa" onclick="act('pause')">Pausa</button>
<button class="p" id="bre" onclick="act('resume')">Riprendi</button>
<button class="d" id="bca" onclick="if(confirm('Annullare la stampa?'))act('cancel')">Annulla</button></div></section>

<section class="card"><h2>File</h2>
<label class="drop" id="drop">Tocca per scegliere un .gcode o trascinalo qui
<input type="file" id="fi" accept=".gcode,.gco,.g,.gz" hidden></label>
<div class="mut" id="up" style="margin-top:8px"></div>
<ul id="files" style="margin-top:8px"></ul>
<div class="mut" id="fs"></div></section>

<section class="card"><h2>Comandi</h2>
<div class="row"><button onclick="cmd('G28')">Home</button><button onclick="cmd('M84')">Motori off</button>
<button onclick="cmd('M106 S255')">Ventola on</button><button onclick="cmd('M107')">Ventola off</button>
<button class="d" onclick="if(confirm('Arresto di emergenza? Poi andrà riavviata la stampante.'))api('/api/emergency',{method:'POST'})">STOP</button></div>
<div class="row" style="margin-top:10px"><input type="text" id="gc" placeholder="G-code, es. M503" onkeydown="if(event.key=='Enter')send()"><button class="p" onclick="send()">Invia</button></div>
<div id="log" style="margin-top:10px"></div></section>

<section class="card"><h2>Sistema</h2><div class="mut" id="sys"></div>
<div class="row" style="margin-top:8px"><a class="btn" href="/update">Aggiorna firmware</a><a class="btn" href="/wifi">Wi-Fi</a></div></section>
</main>
<script>
const $=id=>document.getElementById(id);let logSeq=0,state='',cur='';
async function api(u,o){const r=await fetch(u,o);if(!r.ok)throw new Error(await r.text());return r.headers.get('content-type')?.includes('json')?r.json():r.text()}
function fmtT(s){const h=Math.floor(s/3600),m=Math.floor(s%3600/60);return(h?h+'h ':'')+m+'m'}
function kb(b){return b>1048576?(b/1048576).toFixed(1)+' MB':Math.round(b/1024)+' KB'}
async function poll(){try{const s=await api('/api/status');state=s.state;
const L={offline:['Stampante non collegata',''],idle:['Pronta','on'],printing:['In stampa','pr'],paused:['In pausa','pa']};
$('st').textContent=L[s.state][0];$('st').className='pill '+L[s.state][1];
$('tn').textContent=s.tn.toFixed(0)+'°';$('tnt').textContent=s.tnt>0?'→ '+s.tnt.toFixed(0)+'°':'';
$('tb').textContent=s.tb.toFixed(0)+'°';$('tbt').textContent=s.tbt>0?'→ '+s.tbt.toFixed(0)+'°':'';
const act=s.state=='printing'||s.state=='paused';$('job').textContent=act?s.file:'Nessuna stampa in corso';cur=act?s.file:'';
$('pb').style.width=(act?s.progress:0)+'%';
let eta='';if(act&&s.remaining>=0){eta=' · mancano ~'+fmtT(s.remaining)}else if(act){eta=' · stima in corso…'}
$('jinfo').textContent=act?s.progress.toFixed(1)+'% · '+fmtT(s.elapsed)+eta:'';
$('bpa').disabled=s.state!='printing';$('bre').disabled=s.state!='paused';$('bca').disabled=!act;
$('sys').textContent=(s.usb||'USB: nessun dispositivo')+' · '+s.ip+' · RSSI '+s.rssi+' dBm · fw '+s.fw;
const lg=await api('/api/log?since='+logSeq);if(lg.lines.length){const el=$('log');const atBottom=el.scrollTop+el.clientHeight>=el.scrollHeight-20;
el.textContent+=lg.lines.join('\n')+'\n';if(el.textContent.length>40000)el.textContent=el.textContent.slice(-30000);if(atBottom)el.scrollTop=el.scrollHeight}
logSeq=lg.next;}catch(e){$('st').textContent='Disconnesso';$('st').className='pill'}}
async function files(){const f=await api('/api/files');const ul=$('files');ul.innerHTML='';
f.files.sort((a,b)=>b.t-a.t).forEach(x=>{const li=document.createElement('li');
li.innerHTML='<span class="n"></span><span class="mut">'+kb(x.size)+'</span><button class="p">Stampa</button><button>✕</button>';
li.querySelector('.n').textContent=x.name;const[bp,bd]=li.querySelectorAll('button');
bp.onclick=async()=>{if(state!='idle'){alert('La stampante non è pronta');return}if(confirm('Stampare '+x.name+'?')){try{await api('/api/print?f='+encodeURIComponent(x.name),{method:'POST'});poll()}catch(e){alert(e.message)}}};
bd.onclick=async()=>{if(confirm('Eliminare '+x.name+'?')){try{await api('/api/delete?f='+encodeURIComponent(x.name),{method:'POST'});files()}catch(e){alert(e.message)}}};ul.appendChild(li)});
$('fs').textContent='Spazio: '+kb(f.used)+' usati su '+kb(f.total)+' (i file sono salvati compressi)'}
async function upload(file){const up=$('up');let body=file,name=file.name.replace(/\.gz$/i,'');
try{if(!/\.gz$/i.test(file.name)&&'CompressionStream'in window){up.textContent='Compressione…';
body=await new Response(file.stream().pipeThrough(new CompressionStream('gzip'))).blob()}
const fd=new FormData();fd.append('file',body,name);
await new Promise((ok,ko)=>{const x=new XMLHttpRequest();x.open('POST','/api/upload');
x.upload.onprogress=e=>{if(e.lengthComputable)up.textContent='Caricamento '+Math.round(e.loaded*100/e.total)+'% ('+kb(e.loaded)+')'};
x.onload=()=>x.status<300?ok():ko(new Error(x.responseText||x.status));x.onerror=()=>ko(new Error('errore di rete'));x.send(fd)});
up.textContent='✔ '+name+' caricato ('+kb(file.size)+' → '+kb(body.size)+')';files()}catch(e){up.textContent='✖ '+e.message}}
$('fi').onchange=e=>{if(e.target.files[0])upload(e.target.files[0]);e.target.value=''};
const d=$('drop');['dragover','dragenter'].forEach(t=>d.addEventListener(t,e=>{e.preventDefault();d.classList.add('hi')}));
['dragleave','drop'].forEach(t=>d.addEventListener(t,e=>{e.preventDefault();d.classList.remove('hi')}));
d.addEventListener('drop',e=>{if(e.dataTransfer.files[0])upload(e.dataTransfer.files[0])});
function cmd(c){return api('/api/cmd',{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},body:'g='+encodeURIComponent(c)})}
function send(){const v=$('gc').value.trim();if(v){cmd(v);$('gc').value=''}}
function pre(n,b){cmd('M104 S'+n);cmd('M140 S'+b)}
async function act(a){try{await api('/api/'+a,{method:'POST'});poll()}catch(e){alert(e.message)}}
poll();files();setInterval(poll,2000);
</script></body></html>)HTML";

static const char UPDATE_HTML[] PROGMEM = R"HTML(<!doctype html><html lang="it"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>Aggiorna firmware</title>
<style>body{font:16px system-ui;background:#14161a;color:#e8eaed;max-width:520px;margin:auto;padding:20px}
button{padding:12px 18px;border:0;border-radius:12px;background:#4f9cf9;color:#fff;font:inherit;font-weight:600}a{color:#4f9cf9}</style></head><body>
<h2>Aggiorna firmware</h2><p>Scegli il file <b>NeptuneLink.ino.bin</b> (non il merged).</p>
<input type="file" id="f" accept=".bin"><p><button onclick="go()">Carica</button></p><p id="s"></p><p><a href="/">← indietro</a></p>
<script>function go(){const f=document.getElementById('f').files[0];if(!f)return;const fd=new FormData();fd.append('fw',f);
const x=new XMLHttpRequest();x.open('POST','/update');x.upload.onprogress=e=>s.textContent=Math.round(e.loaded*100/e.total)+'%';
x.onload=()=>{s.textContent=x.responseText;if(x.status==200)setTimeout(()=>location='/',8000)};x.send(fd)}</script></body></html>)HTML";

static const char WIFI_HTML[] PROGMEM = R"HTML(<!doctype html><html lang="it"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>Wi-Fi</title>
<style>body{font:16px system-ui;background:#14161a;color:#e8eaed;max-width:520px;margin:auto;padding:20px}
input,select{width:100%;padding:12px;margin:6px 0 14px;border-radius:10px;border:1px solid #2b2f37;background:#0f1115;color:#e8eaed;font:inherit}
button{padding:12px 18px;border:0;border-radius:12px;background:#4f9cf9;color:#fff;font:inherit;font-weight:600}</style></head><body>
<h2>Wi-Fi di casa</h2><form method="post" action="/wifi">
<label>Rete</label><input name="s" list="nets" required><datalist id="nets">%NETS%</datalist>
<label>Password</label><input name="p" type="password">
<button>Salva e riavvia</button></form></body></html>)HTML";

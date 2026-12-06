(function(){
var d=document;
// 用新键：旧版每次加载都会写 "theme"，无法区分手动选择与自动写入，
// 会导致老用户永远固定在某个主题、不跟随系统
var KEY="theme-pref";
function readStored(){try{return localStorage.getItem(KEY)}catch(e){return null}}
var mq=window.matchMedia?window.matchMedia("(prefers-color-scheme: dark)"):null;
// 没有手动选择时跟随系统（实时读取 localStorage 防止跨脚本不同步）
function resolve(){var s=readStored();return s==="dark"||s==="light"?s:(mq&&mq.matches?"dark":"light")}
d.documentElement.setAttribute("data-theme",resolve());

var css=':root{color-scheme:light;--page-start:#f5f5f0;--page-end:#e8e4dc;--text:#1f2937;--heading:#111827;--muted:#6b7280;--quiet:#9ca3af;--surface:rgba(255,255,255,.8);--surface-hover:rgba(255,255,255,.9);--surface-soft:#f3f4f6;--surface-soft-hover:#e5e7eb;--border:rgba(0,0,0,.06);--border-strong:#e5e7eb;--icon:#2c2c2c;--shadow:rgba(0,0,0,.15);--toggle-bg:rgba(255,255,255,.72);--toggle-border:rgba(0,0,0,.08);--toggle-icon:#2c2c2c;--input-bg:rgba(255,255,255,.56);--modal-bg:#fff;--danger-soft:rgba(220,38,38,.14)}[data-theme=dark]{color-scheme:dark;--page-start:#111315;--page-end:#22201b;--text:#e8e2d8;--heading:#fff8ec;--muted:#b9b0a2;--quiet:#8f877d;--surface:rgba(35,35,32,.76);--surface-hover:rgba(45,44,39,.88);--surface-soft:#2d2c27;--surface-soft-hover:#3a382f;--border:rgba(255,248,236,.12);--border-strong:rgba(255,248,236,.13);--icon:#f0e7d8;--shadow:rgba(0,0,0,.35);--toggle-bg:rgba(35,35,32,.76);--toggle-border:rgba(255,248,236,.14);--toggle-icon:#f0e7d8;--input-bg:rgba(22,22,20,.55);--modal-bg:#24231f;--danger-soft:rgba(127,29,29,.22)}html,body{transition:background .55s ease,color .35s ease}body{background:linear-gradient(135deg,var(--page-start),var(--page-end))!important;color:var(--text)!important}.theme-toggle{position:fixed;top:22px;right:22px;z-index:80;width:42px;height:42px;border-radius:999px;border:1px solid var(--toggle-border);background:var(--toggle-bg);color:var(--toggle-icon);display:flex;align-items:center;justify-content:center;box-shadow:0 10px 30px rgba(0,0,0,.08);backdrop-filter:blur(12px);cursor:pointer;transition:background .45s ease,border-color .45s ease,color .35s ease,box-shadow .3s ease,transform .25s ease}.theme-toggle:hover{transform:translateY(-1px);box-shadow:0 14px 34px var(--shadow)}.theme-toggle:active{transform:translateY(0) scale(.96)}.theme-toggle svg{position:absolute;width:20px;height:20px;stroke:currentColor;transition:opacity .32s ease,transform .45s cubic-bezier(.22,1,.36,1)}.theme-toggle .sun{opacity:1;transform:rotate(0deg) scale(1)}.theme-toggle .moon{opacity:0;transform:rotate(-70deg) scale(.45)}[data-theme=dark] .theme-toggle .sun{opacity:0;transform:rotate(70deg) scale(.45)}[data-theme=dark] .theme-toggle .moon{opacity:1;transform:rotate(0deg) scale(1)}.card,.panel,.notice-bar,.bg-white{background:var(--surface)!important;border-color:var(--border)!important;transition:background .45s ease,border-color .45s ease,color .35s ease,box-shadow .3s ease}.modal{background:var(--modal-bg)!important;border-color:var(--border)!important;transition:background .45s ease,border-color .45s ease,color .35s ease,box-shadow .3s ease}.card:hover{background:var(--surface-hover)!important}.bg-white\\/95,.bg-white\\/90,.bg-white\\/80,.bg-white\\/50,.bg-white\\/40,.bg-white\\/30{background:var(--surface)!important}.bg-gray-50,.bg-gray-100,.hover\\:bg-gray-50:hover,.hover\\:bg-gray-100:hover,.group:hover .group-hover\\:bg-gray-200{background:var(--surface-soft)!important}.border-gray-100,.border-gray-200,.border-gray-300{border-color:var(--border-strong)!important}.text-gray-900,.text-gray-800,.text-gray-700{color:var(--heading)!important}.text-gray-600,.text-gray-500{color:var(--muted)!important}.text-gray-400,.text-gray-300{color:var(--quiet)!important}input,textarea,select{background:var(--input-bg)!important;border-color:var(--border-strong)!important;color:var(--text)!important;transition:background .45s ease,border-color .45s ease,color .35s ease}input::placeholder,textarea::placeholder{color:var(--quiet)!important}.btn-primary{background:#2c2c2c!important;color:#f5f5f0!important;transition:background .3s ease,color .35s ease,box-shadow .3s ease,transform .3s ease}[data-theme=dark] .btn-primary{background:#f0e7d8!important;color:#171717!important}[data-theme=dark] .btn-primary:hover:not(:disabled){background:#fff8ec!important}.btn-secondary{background:transparent!important;border-color:var(--border-strong)!important;color:var(--muted)!important}.fullscreen-overlay{background:linear-gradient(135deg,var(--page-start),var(--page-end))!important}.fs-header,.fs-footer{background:var(--surface)!important;border-color:var(--border-strong)!important}.fs-editor textarea{background:var(--input-bg)!important;border-color:var(--border)!important;color:var(--text)!important}.notice-title{color:var(--heading)!important}.notice-text{color:var(--muted)!important}footer,header{transition:background .45s ease,border-color .45s ease,color .35s ease}footer{background:var(--surface)!important;border-color:var(--border-strong)!important}a{transition:color .35s ease,background .35s ease,border-color .35s ease}.top-actions .theme-toggle{position:relative;top:auto;right:auto;z-index:auto;width:38px;height:38px;box-shadow:none}.top-actions .theme-toggle:hover{box-shadow:none}.layout,.main{background:linear-gradient(135deg,var(--page-start),var(--page-end))!important}.topbar{background:var(--surface)!important;border-color:var(--border-strong)!important}.page-title,.panel-title,.card-v,.m-title{color:var(--heading)!important}.page-desc,.muted,.card-k,.m-meta,.hint{color:var(--muted)!important}.input,.textarea,.select-btn{background:var(--input-bg)!important;border-color:var(--border-strong)!important;color:var(--text)!important}.select-menu{background:var(--modal-bg)!important;border-color:var(--border-strong)!important}.select-item{color:var(--text)!important}.select-item:hover,.select-item.active{background:var(--surface-soft)!important}.table th{background:var(--surface-soft)!important;color:var(--muted)!important}.table td{border-color:var(--border-strong)!important;color:var(--text)!important}.table tr:hover td{background:var(--surface-hover)!important}.pager,.panel-head,.modal-head,.modal-foot,.m-card{border-color:var(--border-strong)!important}.toast{background:var(--modal-bg)!important;color:var(--text)!important}.letter-content{color:var(--text)!important}.progress-bar{background:var(--surface-soft)!important}.progress-fill{background:var(--icon)!important}@media(max-width:640px){.theme-toggle{top:14px;right:14px;width:38px;height:38px}.theme-toggle svg{width:18px;height:18px}}';
var isStationery=d.documentElement.hasAttribute("data-stationery");
if(!isStationery){
  var style=d.createElement("style");
  style.setAttribute("data-theme-style","true");
  style.textContent=css;
  (d.head||d.documentElement).appendChild(style);
}

function apply(theme,persist){
  d.documentElement.setAttribute("data-theme",theme);
  if(persist){try{localStorage.setItem(KEY,theme)}catch(e){}}
  var label=theme==="dark"?"切换浅色主题":"切换深色主题";
  var modeText=theme==="dark"?"深色纸面":"浅色纸面";
  d.querySelectorAll("[data-theme-toggle]").forEach(function(btn){
    btn.setAttribute("aria-label",label);
    var lbl=btn.querySelector("[data-theme-label]");
    if(lbl)lbl.textContent=modeText;
  });
}
function bindToggle(btn){
  if(!btn||btn.getAttribute("data-theme-bound")==="1")return;
  btn.setAttribute("data-theme-bound","1");
  btn.addEventListener("click",function(){apply(d.documentElement.getAttribute("data-theme")==="dark"?"light":"dark",true)});
}
// 跟随系统：仅在用户没有手动选择过主题时生效
function onSystemChange(){var s=readStored();if(s!=="dark"&&s!=="light")apply(mq&&mq.matches?"dark":"light",false)}
if(mq){if(mq.addEventListener)mq.addEventListener("change",onSystemChange);else if(mq.addListener)mq.addListener(onSystemChange)}
function makeButton(){
  var btn=d.createElement("button");
  btn.className="theme-toggle";
  btn.type="button";
  btn.title="切换主题";
  btn.setAttribute("data-theme-toggle","");
  btn.innerHTML='<svg class="sun" viewBox="0 0 24 24" fill="none"><circle cx="12" cy="12" r="4" stroke-width="1.8"/><path d="M12 2.75v2.1M12 19.15v2.1M4.38 4.38l1.48 1.48M18.14 18.14l1.48 1.48M2.75 12h2.1M19.15 12h2.1M4.38 19.62l1.48-1.48M18.14 5.86l1.48-1.48" stroke-width="1.8" stroke-linecap="round"/></svg><svg class="moon" viewBox="0 0 24 24" fill="none"><path d="M20.15 14.56A7.7 7.7 0 019.44 3.85a8.1 8.1 0 1010.71 10.71z" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"/></svg>';
  bindToggle(btn);
  return btn;
}
function mount(){
  var existingList=d.querySelectorAll("[data-theme-toggle]");
  var existing=existingList.length?existingList[0]:null;
  var topActions=d.querySelector(".top-actions");
  var isAdmin=location.pathname.indexOf("/admin")===0;
  if(existing&&topActions&&!topActions.contains(existing))topActions.insertBefore(existing,topActions.firstChild);
  if(existing){
    existingList.forEach(bindToggle);
    apply(resolve(),false);
    return;
  }
  if(isAdmin&&!topActions){
    apply(resolve(),false);
    return;
  }
  var btn=makeButton();
  if(topActions)topActions.insertBefore(btn,topActions.firstChild);
  else d.body.insertBefore(btn,d.body.firstChild);
  apply(resolve(),false);
}
window.__themeMount=mount;
function startAdminObserver(){
  if(location.pathname.indexOf("/admin")!==0)return;
  var tries=0;
  var timer=setInterval(function(){
    tries++;
    mount();
    var topActions=d.querySelector(".top-actions");
    var btn=d.querySelector("[data-theme-toggle]");
    if((topActions&&btn&&topActions.contains(btn))||tries>60)clearInterval(timer);
  },100);
  if(d.body){
    var obs=new MutationObserver(function(){mount()});
    obs.observe(d.body,{childList:true,subtree:true});
    setTimeout(function(){obs.disconnect()},7000);
  }
}
if(d.readyState==="loading")d.addEventListener("DOMContentLoaded",function(){mount();startAdminObserver()});
else{mount();startAdminObserver()}
})();

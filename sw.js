// Caches the app shell so VioraPlayer opens offline; video streams always go to the network.
const CACHE='vioraplay-v58';
const SHELL=['./','index.html','config.js','manifest.webmanifest','icon.svg','https://cdn.jsdelivr.net/npm/hls.js@1.5.17/dist/hls.min.js'];
self.addEventListener('install',e=>{e.waitUntil(caches.open(CACHE).then(c=>c.addAll(SHELL)).then(()=>self.skipWaiting()))});
self.addEventListener('activate',e=>{e.waitUntil(caches.keys().then(ks=>Promise.all(ks.filter(k=>k!==CACHE).map(k=>caches.delete(k)))).then(()=>self.clients.claim()))});
self.addEventListener('fetch',e=>{
  const u=new URL(e.request.url);
  if(e.request.method!=='GET')return;
  const shell=SHELL.some(s=>u.href===new URL(s,self.registration.scope).href);
  if(!shell)return;
  // Network first, fall back to cache.
  e.respondWith(fetch(e.request).then(r=>{const c=r.clone();caches.open(CACHE).then(x=>x.put(e.request,c));return r}).catch(()=>caches.match(e.request)));
});

// Servidor da prova: a página do app em /antes/ e /novo/, um provedor de mentira e o registro dos toques.
// Uso: node server.mjs <dist antes> <dist novo> [porta]
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';

const [antes, novo, port = '8099'] = process.argv.slice(2);
if (!novo) process.exit(0); // o npm test passa por aqui sem os argumentos
const base = `http://127.0.0.1:${port}`;
const now = Math.floor(Date.now() / 1000);
const cats = [{ category_id: '1', category_name: 'Drama' }];
const vods = Array.from({ length: 40 }, (_, i) => ({ stream_id: 100 + i, name: `Filme ${i + 1}`, stream_icon: `${base}/img/${i}`, category_id: '1', added: now - i * 9000, rating: 7, container_extension: 'mp4' }));
const sers = Array.from({ length: 40 }, (_, i) => ({ series_id: 500 + i, name: `Série ${i + 1}`, cover: `${base}/img/${i + 50}`, category_id: '1', last_modified: now - i * 8000, rating: 7, backdrop_path: [`${base}/wide/${i}`] }));
const api = (a) =>
  ({
    get_vod_categories: cats, get_series_categories: cats, get_live_categories: cats, get_vod_streams: vods, get_series: sers, get_live_streams: [],
    get_vod_info: { info: { plot: 'Sinopse.', backdrop_path: [`${base}/wide/9`] } }, get_series_info: { info: { plot: 'Sinopse.' }, episodes: {} },
  })[a] || { user_info: { auth: 1, exp_date: now + 86400 * 90, max_connections: 3 } };
const person = { myList: ['movie:101', 'movie:103', 'series:500', 'series:502'], history: {}, ratings: {}, favs: [], pins: [], hidden: [], art: {} };

// Entra como Caio, abre a aba pedida (?aba=) e conta ao servidor cada toque e quando o menu abre e fecha.
const probe = `(() => {
  const q = new URLSearchParams(location.search);
  localStorage.clear();
  localStorage.setItem('holos.account', JSON.stringify({ server: '${base}', user: 'u', pass: 'p', exp: Date.now() / 1000 + 86400 * 90, maxConn: 3 }));
  localStorage.setItem('holos.p.caio', '${JSON.stringify(person)}');
  const log = (m) => navigator.sendBeacon('/log', q.get('caso') + ' | ' + Math.round(performance.now()) + ' ' + m);
  for (const t of ['touchstart', 'touchend', 'touchcancel', 'click', 'contextmenu'])
    window.addEventListener(t, (e) => log(t + ' em ' + (e.target.className || e.target.tagName)), true);
  let menu = false;
  const step = { who: 0, tab: 0 };
  setInterval(() => {
    const on = !!document.querySelector('.sheet-bg:not(.leaving)');
    if (on !== menu) log((menu = on) ? 'MENU ABRIU' : 'MENU FECHOU');
    const who = [...document.querySelectorAll('.who-item')].find((b) => /Caio/.test(b.textContent));
    if (who && !step.who) return (step.who = 1), who.click();
    if (!step.tab && q.get('aba') && document.querySelector('.hero')) {
      const b = [...document.querySelectorAll('nav button, .tabs button')].find((x) => (x.getAttribute('aria-label') || x.textContent).trim() === q.get('aba'));
      if (b) (step.tab = 1), b.click();
    }
    if (document.querySelector(q.get('aba') ? '.captioned .card' : '.hero') && !step.ok) (step.ok = 1), log('PRONTO');
  }, 30);
})()`;
const svg = (w, h, n) => `<svg xmlns="http://www.w3.org/2000/svg" width="${w}" height="${h}"><rect width="100%" height="100%" fill="hsl(${(n * 47) % 360} 50% 35%)"/></svg>`;
const types = { '.js': 'text/javascript', '.css': 'text/css', '.html': 'text/html', '.svg': 'image/svg+xml', '.woff2': 'font/woff2' };

http
  .createServer((req, res) => {
    const u = new URL(req.url, base);
    const send = (type, body) => (res.writeHead(200, { 'content-type': type, 'access-control-allow-origin': '*' }), res.end(body));
    if (u.pathname === '/log') {
      let b = '';
      req.on('data', (d) => (b += d));
      return req.on('end', () => (console.log(b), res.writeHead(204).end()));
    }
    if (u.pathname.endsWith('player_api.php')) return send('application/json', JSON.stringify(api(u.searchParams.get('action'))));
    const img = /^\/(img|wide)\/(\d+)/.exec(u.pathname);
    if (img) return send('image/svg+xml', img[1] === 'img' ? svg(400, 600, +img[2]) : svg(1280, 720, +img[2]));
    const m = /^\/(antes|novo)\/(.*)$/.exec(u.pathname);
    const f = m && path.join(m[1] === 'antes' ? antes : novo, m[2] || 'index.html');
    if (!f || !fs.existsSync(f)) return res.writeHead(404).end();
    let body = fs.readFileSync(f);
    if (f.endsWith('index.html')) body = String(body).replace('<head>', `<head><script>${probe}</script>`);
    send(types[path.extname(f)] || 'application/octet-stream', body);
  })
  .listen(+port, '127.0.0.1');

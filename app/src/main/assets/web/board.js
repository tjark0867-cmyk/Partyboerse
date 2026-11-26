/* Partybörse – Spielbrett */
'use strict';

const $ = (id) => document.getElementById(id);
const stage = $('stage');
let S = null; // öffentlicher Zustand
let tileEls = null; // id → Element
let lastStates = {};
let lastPrices = {};
let celebrate = null; // { until, html }
let tickerKey = '';
let tickerX = 0;
let tickerW = 0;
let lastFrame = performance.now();
let lobbyQrUrl = '';

// ---------- Skalierung ----------
function fit() {
  const s = Math.min(window.innerWidth / 1920, window.innerHeight / 1080);
  const x = (window.innerWidth - 1920 * s) / 2;
  const y = (window.innerHeight - 1080 * s) / 2;
  stage.style.setProperty('--fit', `translate(${x}px, ${y}px) scale(${s})`);
}
window.addEventListener('resize', fit);
fit();

// ---------- Ton ----------
const soundBtn = $('sound');
function updateSoundBtn() {
  // Browser spielen Ton erst nach einem Tipp/Klick ab → bis dahin ein deutlicher Knopf, danach weg
  soundBtn.className = Sound.unlocked() ? 'hidden' : '';
  soundBtn.textContent = 'Ton an – einmal tippen';
}
soundBtn.addEventListener('click', () => {
  Sound.unlock();
  Sound.setMuted(false);
  setTimeout(() => {
    Sound.play.pop();
    updateSoundBtn();
  }, 80);
});
document.addEventListener('pointerdown', () => {
  if (!Sound.unlocked()) Sound.unlock();
  setTimeout(updateSoundBtn, 100);
});
setTimeout(updateSoundBtn, 500);

// ---------- Verbindung ----------
PB.connect(() => ({ t: 'hello', role: 'board' }));
PB.on('state', (m) => {
  S = m.pub;
  render();
});
PB.on('fx', (m) => m.list.forEach(fx));

// ---------- Effekte ----------
function fx(f) {
  switch (f.kind) {
    case 'bell':
    case 'start':
    case 'closing':
      Sound.play.bell();
      break;
    case 'flip':
      Sound.play.flip();
      spotlight();
      break;
    case 'eil':
      Sound.play.eil();
      eil(f.text.replace(/^EIL:\s*/, ''), false);
      break;
    case 'crash':
      Sound.play.crash();
      stage.classList.remove('shake');
      void stage.offsetWidth;
      stage.classList.add('shake');
      eil(`Alle JA-Kurse in „${f.category}“ fallen um 20 Punkte!`, true, 'CRASH');
      break;
    case 'vote':
      Sound.play.vote();
      break;
    case 'buzzer':
      Sound.play.buzzer();
      break;
    case 'resolve': {
      const winners = (f.winners || []).slice(0, 8);
      if (f.happened) {
        Sound.play.cash();
        setTimeout(() => Sound.play.cash(), 350);
        celebrate = {
          until: performance.now() + 7000,
          html: `<div class="dim"></div><div class="coins">${coins(26)}</div><div class="card gold"><div class="kicker">PASSIERT!</div><div class="big">${esc(f.text)}</div>
            ${winners.length ? `<div class="winners">${winners.map((w) => `<span><b>+${fmt(w.amount)}</b>${esc(w.name)}</span>`).join('')}</div>` : '<div class="sub">Niemand hatte JA-Aktien – schade!</div>'}</div>`,
        };
      } else {
        Sound.play.buzzer();
        celebrate = {
          until: performance.now() + 5000,
          html: `<div class="dim"></div><div class="card grey"><div class="kicker">NICHT PASSIERT</div><div class="big">${esc(f.text)}</div>
            ${winners.length ? `<div class="winners">${winners.map((w) => `<span><b>+${fmt(w.amount)}</b>${esc(w.name)}</span>`).join('')}</div>` : ''}</div>`,
        };
      }
      renderPopup();
      break;
    }
    case 'drum':
      Sound.play.drum();
      break;
    case 'reveal':
      if (f.right) Sound.play.cash();
      else Sound.play.buzzer();
      break;
    case 'ended':
      Sound.play.win();
      break;
    case 'join':
      Sound.play.pop();
      break;
    case 'trade':
      flash(f.tile, f.delta);
      break;
    default:
  }
}

function coins(n) {
  let s = '';
  for (let i = 0; i < n; i++) {
    s += `<i class="coin" style="left:${Math.random() * 100}%;animation-duration:${2.2 + Math.random() * 2.2}s;animation-delay:${Math.random() * 1.6}s"></i>`;
  }
  return s;
}

function spotlight() {
  const el = $('spot');
  el.classList.remove('go');
  void el.offsetWidth;
  el.classList.add('go');
}

let eilTimer = null;
function eil(text, crash, label = 'EIL') {
  const box = $('eil');
  box.innerHTML = `<div class="eil-bar ${crash ? 'crash' : ''}"><div class="k">${label}</div><div class="m">${esc(text)}</div></div>`;
  requestAnimationFrame(() => requestAnimationFrame(() => box.firstChild.classList.add('show')));
  clearTimeout(eilTimer);
  eilTimer = setTimeout(() => box.firstChild && box.firstChild.classList.remove('show'), 7000);
}

function flash(id, delta) {
  const el = tileEls && tileEls[id];
  if (!el || !delta) return;
  el.classList.remove('flash-up', 'flash-down');
  void el.offsetWidth;
  el.classList.add(delta > 0 ? 'flash-up' : 'flash-down');
}

// ---------- Darstellung ----------
function render() {
  if (!S) return;
  renderTop();
  renderGrid();
  renderSide();
  renderTickerContent();
  renderPopup();
  renderOverlay();
}

function renderTop() {
  const now = PB.now();
  let status = '';
  let hot = false;
  if (S.phase === 'running') {
    if (S.paused) status = 'PAUSE';
    else if (S.picker) {
      status = `<b>${esc(S.picker.name)}</b> wählt · ${mmss(S.picker.deadline - now)}`;
      hot = true;
    } else if (S.tiles.some((t) => t.state === 'hidden')) status = `Nächste Glocke in <b>${mmss(S.nextBellAt - now)}</b>`;
    else status = 'Alle Kacheln sind offen';
  } else if (S.phase === 'lobby') status = 'Gleich geht es los';
  else if (S.phase === 'closed') status = 'Handel geschlossen';
  else if (S.phase.startsWith('finale')) status = 'Finale Wette';
  else if (S.phase === 'ended') status = 'Endstand';
  let clock = '';
  if (S.phase === 'running') {
    const toClose = S.closeAt - (S.paused ? S.pausedAt : now);
    clock = `<div class="clock"><div class="k">Schlussglocke in</div><div class="v tnum">${mmss(toClose)}</div></div>`;
  }
  const join = S.joinUrl && S.phase === 'running'
    ? `<div class="join-hint">Später dabei? Code scannen</div><div class="mini-qr"><img src="/qr.svg?u=${encodeURIComponent(S.joinUrl)}" alt=""></div>`
    : '';
  setHtml($('top'), `<div><div class="logo">PARTYBÖRSE</div><div class="party">${esc(S.party)}</div></div>
    <div class="center"><div class="status ${hot ? 'hot' : ''}">${status}</div></div>
    <div class="right">${clock}${join}</div>`);
}

function renderGrid() {
  const grid = $('grid');
  if (!S.tiles.length) {
    setHtml(grid, '');
    tileEls = null;
    return;
  }
  const first = !tileEls;
  if (first) {
    tileEls = {};
    let html = '';
    S.categories.forEach((c) => (html += `<div class="cat ${c.id === 'eure' ? 'custom' : ''}">${esc(c.name)}</div>`));
    grid.innerHTML = html;
    grid._html = null;
    // Reihenfolge: Zeile für Zeile, Spalte für Spalte
    for (let r = 0; r < 5; r++) {
      for (let c = 0; c < 5; c++) {
        const t = S.tiles.find((x) => x.col === c && x.row === r);
        const el = document.createElement('div');
        el.className = 'tile instant';
        el.innerHTML = `<div class="inner"><div class="face front"><div class="val">${t.value}</div></div><div class="face back"></div></div>`;
        grid.appendChild(el);
        tileEls[t.id] = el;
      }
    }
    requestAnimationFrame(() => requestAnimationFrame(() => Object.values(tileEls).forEach((e) => e.classList.remove('instant'))));
  }
  const now = PB.now();
  for (const t of S.tiles) {
    const el = tileEls[t.id];
    if (!el) continue;
    const revealed = t.state !== 'hidden';
    el.classList.toggle('revealed', revealed);
    el.classList.toggle('pickable', S.phase === 'running' && !!S.picker && t.state === 'hidden');
    el.classList.toggle('hidden-closed', t.state === 'hidden' && S.phase !== 'running' && S.phase !== 'lobby');
    ['voting', 'happened', 'not_happened', 'cancelled'].forEach((k) => el.classList.toggle(k, t.state === k));
    if (!revealed) continue;
    setHtml(el.querySelector('.back'), backHtml(t, now));
    lastStates[t.id] = t.state;
    lastPrices[t.id] = t.price;
  }
}

function backHtml(t, now) {
  const badge = t.special === 'double' ? '<div class="badge double">2×</div>' : t.special === 'crash' ? '<div class="badge crash">CRASH</div>' : '';
  if (t.state === 'happened') return `${badge}<div class="txt">${esc(t.text)}</div><div class="stamp">PASSIERT ✓</div>`;
  if (t.state === 'not_happened') return `<div class="txt">${esc(t.text)}</div><div class="stamp">NICHT PASSIERT</div>`;
  if (t.state === 'cancelled') return `<div class="txt">${esc(t.text)}</div><div class="stamp">GESTRICHEN</div>`;
  const first = t.firstBuyUntil > now ? Math.max(0, (t.firstBuyUntil - now) / 15000) : 0;
  return `${badge}<div class="txt">${esc(t.text)}</div>
    <div class="row"><div class="price">${t.price}<small>%</small></div>${deltaHtml(t.delta)}${spark(t.history, 96, 34)}</div>
    ${first > 0 ? `<div class="first"><i style="width:${(first * 100).toFixed(1)}%"></i></div>` : ''}`;
}

function renderSide() {
  const ps = S.players;
  const compact = ps.length > 12;
  const rows = ps
    .map((p, i) => {
      const mv = p.move > 0 ? `<span class="delta up">▲${p.move}</span>` : p.move < 0 ? `<span class="delta down">▼${-p.move}</span>` : '';
      return `<div class="rk ${i === 0 ? 'first' : ''} ${p.connected ? '' : 'off'} ${compact ? 'compact' : ''}">
        <div class="n">${p.rank}</div><div class="dot" style="background:${pcolor(p.color)}"></div><div class="nm">${esc(p.name)}</div>
        <div class="w tnum">${fmt(S.phase === 'ended' || S.phase === 'finale_reveal' ? p.cash : p.wealth)}</div><div class="mv">${mv}</div></div>`;
    })
    .join('');
  setHtml($('rank'), `<h3>RANGLISTE</h3>${rows || '<div class="nw">Noch keine Spieler</div>'}`);
  const news = S.news.slice(0, 6);
  setHtml($('feed'), `<h3>LIVE</h3>${news.map((n) => `<div class="nw ${n.kind}"><span class="t">${timeOf(n.t)}</span>${esc(n.text)}</div>`).join('')}`);
}

function timeOf(t) {
  const d = new Date(t);
  return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`;
}

// ---------- Laufband ----------
function renderTickerContent() {
  const open = S.tiles.filter((t) => t.state === 'open' || t.state === 'voting');
  const items = open.map((t) => `<span class="it">${esc(t.text)} <span class="p">${t.price}</span>${deltaHtml(t.delta)}</span>`);
  const key = items.join('');
  if (key === tickerKey) return;
  tickerKey = key;
  const run = $('run');
  if (!items.length) {
    run.innerHTML = `<span class="empty">${S.phase === 'running' ? 'Noch keine Aktie an der Börse – gleich läutet die Glocke' : 'Partybörse – die Börse über euren Abend'}</span>`;
    tickerW = 0;
    tickerX = 0;
    run.style.transform = 'translateX(0)';
    return;
  }
  run.innerHTML = key + key; // doppelt für nahtlosen Lauf
  tickerW = run.scrollWidth / 2;
}

function frame(t) {
  const dt = Math.min(100, t - lastFrame);
  lastFrame = t;
  if (tickerW > 0) {
    tickerX -= dt * 0.09;
    if (-tickerX >= tickerW) tickerX += tickerW;
    $('run').style.transform = `translateX(${tickerX}px)`;
  }
  requestAnimationFrame(frame);
}
requestAnimationFrame(frame);

// ---------- Popups ----------
function renderPopup() {
  const box = $('popup');
  if (!S) return;
  const now = PB.now();
  if (celebrate && performance.now() < celebrate.until) {
    if (box._html !== celebrate.html) setHtml(box, celebrate.html);
    return;
  }
  celebrate = null;
  if (S.phase !== 'running') return setHtml(box, '');
  const vote = S.votes[0];
  if (vote) {
    const left = vote.endsAt - now;
    const frac = Math.max(0, Math.min(1, left / (S.settings.voteSeconds * 1000)));
    const html = vote.needsHost
      ? `<div class="dim"></div><div class="card vote"><div class="kicker">GLEICHSTAND</div><div class="big">„${esc(vote.text)}“</div><div class="sub">Der Gastgeber entscheidet</div></div>`
      : `<div class="dim"></div><div class="card vote"><div class="kicker">ABSTIMMUNG</div><div class="big">Ist „${esc(vote.text)}“ passiert?</div>
        <div class="sub">gemeldet von ${esc(vote.reporter)} · ${vote.cast} von ${vote.eligible} haben abgestimmt</div>
        <div class="timer tnum">${Math.max(0, Math.ceil(left / 1000))}</div><div class="bar"><i style="width:${(frac * 100).toFixed(1)}%"></i></div></div>`;
    return setHtml(box, html);
  }
  if (S.picker) {
    return setHtml(box, `<div class="picker-banner"><span class="k">BÖRSENGLOCKE</span><span class="who">${esc(S.picker.name)} wählt eine Kachel</span><span class="t tnum">${mmss(S.picker.deadline - now)}</span></div>`);
  }
  setHtml(box, '');
}

// ---------- Phasen-Overlays ----------
function renderOverlay() {
  const box = $('overlay');
  if (S.phase === 'lobby') return setHtml(box, lobbyHtml());
  if (S.phase === 'running' && S.paused) return setHtml(box, `<div class="pause"><div class="k">PAUSE</div><div class="s">Der Handel ruht – gleich geht's weiter</div></div>`);
  if (S.phase === 'closed') {
    return setHtml(box, `<div class="full"><div class="kicker">SCHLUSSGLOCKE</div><div class="q">Der Handel ist geschlossen!</div>
      <div class="sub">Offene Ereignisse sind nicht passiert – NEIN hat ausgezahlt.<br>Gleich kommt die <b style="color:var(--gold)">Finale Wette</b>.</div>${miniRanking()}</div>`);
  }
  if (S.phase === 'finale_bet' || S.phase === 'finale_wait') {
    const f = S.finale;
    return setHtml(box, `<div class="full"><div class="kicker">FINALE WETTE</div><div class="q">${esc(f.question)}</div>
      <div class="answers">${f.answers.map((a) => `<div>${esc(a)}</div>`).join('')}</div>
      <div class="sub">${S.phase === 'finale_bet' ? `Setzt geheim auf eurem Handy – <b style="color:#fff">${f.betCount} von ${S.players.length}</b> haben gewettet` : 'Alle Wetten sind gesetzt. Wer liegt richtig?'}</div></div>`);
  }
  if (S.phase === 'finale_reveal') {
    const f = S.finale;
    const last = f.revealed[f.revealed.length - 1];
    const card = last
      ? `<div class="reveal-card" key="${last.id}"><div class="nm" style="color:${pcolor(last.color)}">${esc(last.name)}</div>
        <div class="bet">${last.choice < 0 ? 'hat nicht gewettet' : `setzt ${pt(last.amount)} auf „${esc(f.answers[last.choice])}“`}</div>
        <div class="res ${last.choice < 0 ? '' : last.right ? 'right' : 'wrong'}">${last.choice < 0 ? '±0' : last.right ? `+${fmt(last.amount)}` : `−${fmt(last.amount)}`}</div>
        <div class="bet">jetzt ${pt(last.cash)}</div></div>`
      : '<div class="sub">Trommelwirbel …</div>';
    return setHtml(box, `<div class="full"><div class="kicker">AUFLÖSUNG</div><div class="q" style="font-size:44px;margin-bottom:24px">${esc(f.question)}</div>
      <div class="answers">${f.answers.map((a, i) => `<div class="${i === f.correct ? 'right' : ''}">${esc(a)}</div>`).join('')}</div>${card}
      <div class="reveal-list">${f.revealed.slice(0, -1).map((r) => `<span>${esc(r.name)}: ${pt(r.cash)}</span>`).join('')}</div></div>`);
  }
  if (S.phase === 'ended' && S.results) return setHtml(box, endHtml());
  setHtml(box, '');
}

function miniRanking() {
  return `<div class="bigrank">${S.players
    .slice(0, 16)
    .map((p) => `<div class="${p.rank === 1 ? 'top' : ''}"><span class="n">${p.rank}</span><i style="background:${pcolor(p.color)}"></i><span class="nm">${esc(p.name)}</span><span class="c tnum">${fmt(p.cash)}</span></div>`)
    .join('')}</div>`;
}

function lobbyHtml() {
  if (S.joinUrl) lobbyQrUrl = S.joinUrl;
  const players = S.players
    .slice()
    .sort((a, b) => a.name.localeCompare(b.name))
    .map((p) => `<span class="chip ${p.connected ? '' : 'off'}"><i style="background:${pcolor(p.color)}"></i>${esc(p.name)}</span>`)
    .join('');
  const qr = lobbyQrUrl
    ? `<div class="qrbox"><div class="qr"><img src="/qr.svg?u=${encodeURIComponent(lobbyQrUrl)}" alt="QR-Code"></div>
      <div class="how"><b>1.</b> Handy-Kamera auf den Code<br><b>2.</b> Namen eingeben<br><b>3.</b> Mitzocken!<div style="margin-top:22px">Party-Code</div><div class="code">${esc(S.code)}</div></div></div>
      <div class="url">oder im Browser: <b>${esc(lobbyQrUrl)}</b></div>`
    : `<div class="warn">Kein WLAN gefunden. Schalte am Gastgeber-Handy WLAN oder den Hotspot ein.</div>`;
  return `<div class="lobby"><div><div class="logo">PARTY<br>BÖRSE</div><div class="tag">Die Börse über euren Abend · ${esc(S.party)}</div>${qr}</div>
    <div><h2>Dabei: <span>${S.players.length}</span> / 16</h2><div class="chips">${players || '<span class="chip off">Noch niemand – scannt den Code!</span>'}</div>
    <div class="wait">${S.players.length < 3 ? `Noch mindestens ${3 - S.players.length} Spieler, dann kann es losgehen.` : 'Der Gastgeber startet gleich die Börse …'}</div></div></div>`;
}

function endHtml() {
  const r = S.results.ranking;
  const pod = [r[1], r[0], r[2]]
    .map((p, i) => {
      if (!p) return '<div class="pod"></div>';
      const place = [2, 1, 3][i];
      const h = [220, 290, 170][i];
      return `<div class="pod p${place}"><div class="who" style="color:${pcolor(p.color)}">${esc(p.name)}</div><div class="cash">${pt(p.cash)}</div><div class="block" style="height:${h}px">${place}</div></div>`;
    })
    .join('');
  const awards = S.results.awards.map((a) => `<div class="award"><div class="t">${esc(a.title)}</div><div class="n">${esc(a.name)}</div><div class="d">${esc(a.detail)}</div></div>`).join('');
  const rest = r.slice(3).map((p) => `<span>${p.rank}. ${esc(p.name)} · ${pt(p.cash)}</span>`).join('');
  return `<div class="full"><div class="kicker">ENDSTAND</div><div class="podium">${pod}</div><div class="awards">${awards}</div><div class="rest">${rest}</div></div>`;
}

// Countdowns flüssig halten
setInterval(() => {
  if (!S) return;
  renderTop();
  renderPopup();
  if (tileEls) {
    const now = PB.now();
    for (const t of S.tiles) if ((t.state === 'open' || t.state === 'voting') && t.firstBuyUntil > now - 1000) setHtml(tileEls[t.id].querySelector('.back'), backHtml(t, now));
  }
}, 250);

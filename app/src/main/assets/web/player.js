/* Partybörse – Spieler-Handy */
'use strict';

const $ = (id) => document.getElementById(id);
const TKEY = 'pb-token@' + location.host;
const params = new URLSearchParams(location.search);
let urlCode = (params.get('code') || '').toUpperCase();
let token = null;
try {
  token = localStorage.getItem(TKEY);
} catch {
  /* privat */
}

let S = null; // öffentlicher Zustand
let ME = null; // eigener Zustand
let helloDone = false;
let needJoin = false;
let kicked = false;
let tab = 'markt';
let sheet = null; // { tile, yes, buy, n, quote }
let confirmReport = null; // tile id
let screenKey = '';
let seenVotes = new Set();
let wasPicker = false;
let betChoice = -1;
let betAmount = 0;
let betTouched = false;
let customRow = 1;
let busy = false;

// ---------- Verbindung ----------
PB.connect(() => ({ t: 'hello', role: 'player', token }));
PB.on('hello', (m) => {
  helloDone = true;
  needJoin = !!m.needJoin;
  if (m.needJoin) {
    token = null;
    try {
      localStorage.removeItem(TKEY);
    } catch {
      /* egal */
    }
  }
  render();
});
PB.on('joined', (m) => {
  token = m.token;
  try {
    localStorage.setItem(TKEY, token);
  } catch {
    /* egal */
  }
  needJoin = false;
  render();
});
PB.on('kicked', () => {
  kicked = true;
  token = null;
  try {
    localStorage.removeItem(TKEY);
  } catch {
    /* egal */
  }
  render();
});
PB.on('state', (m) => {
  S = m.pub;
  ME = m.me || null;
  if (!urlCode && S.code) urlCode = S.code;
  noticeChanges();
  render();
  if (sheet) requote();
});
PB.on('fx', (m) => m.list.forEach(fx));

function fx(f) {
  if (!ME) return;
  if (f.kind === 'resolve') {
    const mine = (f.winners || []).find((w) => w.id === ME.id);
    if (mine) {
      toast(`<b>+${fmt(mine.amount)} PT</b> · „${esc(f.text)}“ ${f.happened ? 'ist passiert' : 'ist nicht passiert'}!`, 'gold');
      vibrate([60, 40, 60, 40, 120]);
    } else if (ME.positions.some((p) => p.tile === f.tile)) {
      toast(`„${esc(f.text)}“ ${f.happened ? 'ist passiert' : 'ist nicht passiert'} – diesmal kein Gewinn`, 'bad');
    }
  } else if (f.kind === 'eil') {
    toast(esc(f.text), 'bad');
  } else if (f.kind === 'crash') {
    toast(`BÖRSENCRASH in „${esc(f.category)}“!`, 'bad');
    vibrate([200, 80, 200]);
  } else if (f.kind === 'flip' && f.special === 'double') {
    toast('Doppel-Dividende entdeckt: zahlt 200 PT pro Aktie!', 'gold');
  } else if (f.kind === 'reveal' && f.id === ME.id) {
    vibrate(f.right ? [60, 40, 160] : [300]);
  } else if (f.kind === 'closing') {
    vibrate([200, 100, 200]);
  }
}

function noticeChanges() {
  if (!S || !ME) return;
  for (const v of S.votes) {
    if (!seenVotes.has(v.id)) {
      seenVotes.add(v.id);
      if (v.reporterId !== ME.id) vibrate([120, 60, 120]);
    }
  }
  const picker = S.picker && S.picker.id === ME.id;
  if (picker && !wasPicker) vibrate([80, 50, 80, 50, 250]);
  wasPicker = picker;
}

// ---------- Hilfen ----------
const tileById = (id) => S && S.tiles.find((t) => t.id === id);
const catName = (id) => (S.categories.find((c) => c.id === id) || {}).name || '';
const myPos = (id) => (ME ? ME.positions.find((p) => p.tile === id) : null);
const myRank = () => (S && ME ? (S.players.find((p) => p.id === ME.id) || {}).rank : '');

async function act(msg, okText) {
  if (busy) return null;
  busy = true;
  const r = await PB.req(msg);
  busy = false;
  if (r.type === 'error') {
    toast(esc(r.msg), 'bad');
    return null;
  }
  if (okText) toast(okText, 'good');
  return r;
}

// ---------- Darstellung ----------
function render() {
  renderHead();
  renderMain();
  renderTabs();
  renderLayer();
}

function renderHead() {
  const head = $('head');
  if (!ME || !S) return setHtml(head, '');
  const r = myRank();
  const now = PB.now();
  let status = '';
  if (S.phase === 'running') {
    if (S.paused) status = '<span>Pause – Handel ruht</span>';
    else if (S.picker) status = `<span><b>${esc(S.picker.name)}</b> wählt eine Kachel · ${mmss(S.picker.deadline - now)}</span>`;
    else status = `<span>Nächste Glocke in <b>${mmss(S.nextBellAt - now)}</b></span>`;
    status += `<span>Schluss in <b>${mmss(S.closeAt - (S.paused ? S.pausedAt : now))}</b></span>`;
  } else if (S.phase === 'lobby') status = '<span>Warte auf den Start</span>';
  setHtml(head, `<div class="head"><div class="in"><div class="logo">PARTY<br>BÖRSE</div>
    <div class="me"><div class="k">Konto</div><div class="v tnum">${fmt(ME.cash)}</div></div>
    <div class="me"><div class="k">Vermögen</div><div class="v gold tnum">${fmt(ME.wealth)}</div></div>
    ${S.phase !== 'lobby' && r ? `<div class="rankpill">#${r}</div>` : ''}</div>
    ${status ? `<div class="status-line">${status}</div>` : ''}</div>`);
}

function renderMain() {
  const main = $('main');
  if (kicked) return screen('kicked', () => `<div class="hero"><div class="logo">PARTY<br>BÖRSE</div></div><div class="box"><h2>Du wurdest entfernt</h2><p>Der Gastgeber hat dich aus der Party genommen. Du kannst mit einem neuen Namen wieder beitreten.</p><button class="btn gold block big" onclick="location.reload()">Neu beitreten</button></div>`);
  if (!helloDone) return screen('connecting', () => `<div class="hero"><div class="logo">PARTY<br>BÖRSE</div><div class="tag">Verbinde …</div></div>`);
  if (needJoin || !ME) return joinScreen();
  if (!S) return;
  if (S.phase === 'lobby') return lobbyScreen();
  if (S.phase === 'running') return gameScreen();
  if (S.phase === 'closed') return screen('closed', () => closedHtml(), true);
  if (S.phase === 'finale_bet') return betScreen();
  if (S.phase === 'finale_wait' || S.phase === 'finale_reveal') return screen('reveal', () => revealHtml(), true);
  if (S.phase === 'ended') return screen('ended', () => endHtml(), true);
}

/** Bildschirm mit festem Gerüst: nur neu aufbauen, wenn sich der Bildschirm ändert (oder dynamisch ist) */
function screen(key, build, dynamic = false) {
  const main = $('main');
  if (screenKey !== key || dynamic) {
    screenKey = key;
    setHtml(main, build());
  }
}

// --- Beitreten ---
function joinScreen() {
  if (screenKey === 'join') return;
  screenKey = 'join';
  setHtml(
    $('main'),
    `<div class="hero"><div class="logo">PARTY<br>BÖRSE</div><div class="tag">Die Börse über euren Abend</div></div>
    <div class="box"><h2>Mitspielen</h2>
      <label class="lbl" for="name">Dein Name</label>
      <input class="in" id="name" maxlength="16" autocomplete="nickname" placeholder="z. B. Lisa" />
      <div id="codeRow" ${urlCode ? 'hidden' : ''}><label class="lbl" for="code">Party-Code</label><input class="in" id="code" maxlength="4" placeholder="ABCD" style="text-transform:uppercase" value="${esc(urlCode)}" /></div>
      <div class="err" id="joinErr"></div>
      <button class="btn gold block big" id="joinBtn">Los geht's</button>
      <p class="muted" style="margin-top:12px">Kein Konto, keine App – nur dein Name. Du bekommst Partytaler und handelst mit Aktien auf Dinge, die heute Abend passieren.</p>
    </div>`,
  );
  const go = async () => {
    const name = $('name').value.trim();
    const code = (urlCode || $('code').value || '').trim().toUpperCase();
    if (!name) return ($('joinErr').textContent = 'Bitte gib deinen Namen ein');
    $('joinBtn').disabled = true;
    const r = await PB.req({ t: 'join', name, code });
    $('joinBtn').disabled = false;
    if (r.type === 'error') {
      $('joinErr').textContent = r.msg;
      if (/Code/.test(r.msg)) $('codeRow').hidden = false;
    }
  };
  $('joinBtn').onclick = go;
  $('name').onkeydown = (e) => e.key === 'Enter' && go();
  setTimeout(() => $('name') && $('name').focus(), 200);
}

// --- Lobby ---
function lobbyScreen() {
  if (screenKey !== 'lobby') {
    screenKey = 'lobby';
    setHtml(
      $('main'),
      `<div class="box"><h2>Du bist dabei, ${esc(ME.name)}!</h2><p>Gleich startet der Gastgeber die Börse. Du bekommst <b>${pt(S.settings.startCapital)}</b> Startkapital.</p>
        <div id="lobbyPlayers" style="margin-top:12px"></div></div>
      <div class="box"><h2>Eigene Ereignisse</h2>
        <p class="muted">Bis zu 3 Dinge, die heute passieren könnten – sie landen in der Spalte „Eure Ereignisse“, wenn der Gastgeber sie freigibt.</p>
        <input class="in" id="ctext" maxlength="90" placeholder="z. B. Tom tanzt auf dem Tisch" style="margin-top:10px" />
        <label class="lbl">Wie wahrscheinlich?</label>
        <div class="seg" id="crow">${ROW_LABELS.map((l, i) => `<button data-r="${i}" class="${i === customRow ? 'on' : ''}">${l}</button>`).join('')}</div>
        <div class="err" id="cerr"></div>
        <button class="btn gold block" id="csend">Einreichen</button>
        <div id="mycustoms" style="margin-top:10px"></div></div>
      <div class="box"><h2>So geht's</h2>
        <p>Auf dem Brett liegen Ereignisse über euren Abend. Wird eins aufgedeckt, kannst du <b>JA</b>- oder <b>NEIN</b>-Aktien kaufen. Der Kurs zeigt, wie wahrscheinlich die Gruppe es gerade findet.</p>
        <p>Passiert es wirklich, drückt jemand <b>„Ist passiert!“</b> und alle stimmen ab. Jede richtige Aktie zahlt <b>100 PT</b>. Bei der Schlussglocke zahlen die NEIN-Aktien aller offenen Ereignisse.</p></div>`,
    );
    $('crow').onclick = (e) => {
      const b = e.target.closest('button');
      if (!b) return;
      customRow = +b.dataset.r;
      [...$('crow').children].forEach((x) => x.classList.toggle('on', +x.dataset.r === customRow));
    };
    $('csend').onclick = async () => {
      const text = $('ctext').value.trim();
      const r = await PB.req({ t: 'custom', text, row: customRow });
      if (r.type === 'error') $('cerr').textContent = r.msg;
      else {
        $('cerr').textContent = '';
        $('ctext').value = '';
        toast('Eingereicht – der Gastgeber schaut drüber', 'good');
      }
    };
  }
  setHtml(
    $('lobbyPlayers'),
    `<div class="chips-m">${S.players.map((p) => `<span class="chip-m ${p.connected ? '' : 'off'}"><i style="background:${pcolor(p.color)}"></i>${esc(p.name)}</span>`).join('')}</div>`,
  );
  const status = { pending: 'wartet', approved: 'angenommen', rejected: 'abgelehnt' };
  setHtml(
    $('mycustoms'),
    ME.customs
      .map(
        (c) => `<div class="cust"><div class="tx">${esc(c.text)}<div class="muted">${ROW_LABELS[c.row]}</div></div><span class="st ${c.status}">${status[c.status]}</span>
        <button class="btn small ghost" data-del="${c.id}">✕</button></div>`,
      )
      .join(''),
  );
  $('mycustoms').onclick = async (e) => {
    const b = e.target.closest('[data-del]');
    if (b) await act({ t: 'customDelete', id: b.dataset.del });
  };
}

// --- Spiel ---
function gameScreen() {
  screenKey = 'game';
  const now = PB.now();
  let html = '';
  if (S.paused) html += '<div class="banner pause">Pause – der Handel ruht gerade</div>';
  if (S.picker && S.picker.id === ME.id) html += `<div class="banner pick">Du bist dran! Wähle eine Kachel</div>`;
  if (tab === 'markt') html += marketHtml(now);
  else if (tab === 'depot') html += depotHtml();
  else html += boardHtml();
  setHtml($('main'), html);
  fillCards(now);
}

function marketHtml(now) {
  const open = S.tiles.filter((t) => t.state === 'open' || t.state === 'voting').sort((a, b) => b.openedAt - a.openedAt);
  if (!open.length) {
    return `<div class="box empty"><div class="big">Gleich geht's los</div>Noch ist keine Aktie an der Börse.<br>Bei der nächsten Börsenglocke wird eine Kachel aufgedeckt.</div>`;
  }
  // Nur Platzhalter – die Karten werden einzeln gefüllt (fillCards), damit Taps nicht verloren gehen
  return open.map((t) => `<div id="card-${t.id}"></div>`).join('');
}

function fillCards(now) {
  if (tab !== 'markt' || S.phase !== 'running') return;
  for (const t of S.tiles) {
    const el = document.getElementById('card-' + t.id);
    if (el) setHtml(el, stockHtml(t, now, !el._html));
  }
}

function stockHtml(t, now, firstFill) {
  const p = myPos(t.id);
  const insider = ME.subjectOf.includes(t.id);
  const first = t.firstBuyUntil > now && t.openedById !== ME.id;
  const voting = t.state === 'voting';
  const locked = insider || first || voting || S.paused;
  const tags = `${t.special === 'double' ? '<span class="tag double">2× Dividende</span>' : ''}${t.special === 'crash' ? '<span class="tag crash">Crash</span>' : ''}`;
  let note = '';
  if (voting) note = '<div class="note">Abstimmung läuft – Handel kurz eingefroren</div>';
  else if (insider) note = '<div class="note">Du kommst hier vor – kein Handel für dich. Die anderen dürfen dich aber provozieren!</div>';
  else if (first) note = `<div class="note">Erstkaufrecht: ${esc(t.openedBy)} darf noch ${Math.ceil((t.firstBuyUntil - now) / 1000)} Sek. allein kaufen</div>`;
  const pills = p
    ? `<div class="mine">${p.yes ? `<span class="pill yes">${p.yes} JA</span>` : ''}${p.no ? `<span class="pill no">${p.no} NEIN</span>` : ''}
      <span class="pill">Wert ${fmt(p.value)}</span><span class="pill pnl ${p.pnl > 0 ? 'up' : p.pnl < 0 ? 'down' : ''}">${signed(p.pnl)}</span></div>`
    : '';
  const fresh = firstFill && now - t.openedAt < 8000 ? 'fresh' : '';
  return `<div class="stock ${voting ? 'voting' : ''} ${fresh}" id="s-${t.id}">
    <div class="meta"><span>${esc(catName(t.category))}</span><span class="v">${t.value}</span>${tags}</div>
    <div class="text">${esc(t.text)}</div>
    <div class="line"><div class="price">${t.price}<small>%</small></div>${deltaHtml(t.delta)}${spark(t.history, 120, 36)}</div>
    ${pills}${note}
    <div class="acts"><button class="btn yes" ${locked ? 'disabled' : ''} onclick="openSheet('${t.id}', true, true)">JA kaufen <small>${t.price}</small></button>
      <button class="btn no" ${locked ? 'disabled' : ''} onclick="openSheet('${t.id}', false, true)">NEIN kaufen <small>${100 - t.price}</small></button></div>
    <button class="btn warn small report" ${voting || S.paused ? 'disabled' : ''} onclick="askReport('${t.id}')">Ist passiert!</button>
    ${first ? `<div class="first" style="width:${((t.firstBuyUntil - now) / (S.settings.firstBuySeconds * 10)).toFixed(1)}%"></div>` : ''}</div>`;
}

function depotHtml() {
  let html = '<div class="box"><h2>Dein Depot</h2>';
  html += `<p class="muted">Konto ${pt(ME.cash)} · Aktien ${pt(ME.wealth - ME.cash)} · Start ${pt(ME.startCash)} · ${ME.hits} Treffer</p>`;
  if (!ME.positions.length) html += '<p class="muted" style="margin-top:12px">Noch keine Aktien. Schau in den Markt!</p>';
  for (const p of ME.positions) {
    const t = tileById(p.tile);
    if (!t) continue;
    const frozen = t.state === 'voting' || S.paused || S.phase !== 'running';
    html += `<div class="pos"><div class="tx">${esc(t.text)}</div>
      <div class="ln">${p.yes ? `<span class="pill yes">${p.yes} JA</span>` : ''}${p.no ? `<span class="pill no">${p.no} NEIN</span>` : ''}
      <span class="pill">Kurs ${t.price}</span><span class="pill">Wert ${fmt(p.value)}</span><span class="pill pnl ${p.pnl > 0 ? 'up' : p.pnl < 0 ? 'down' : ''}">${signed(p.pnl)}</span></div>
      <div class="sells">${p.yes ? `<button class="btn small" ${frozen ? 'disabled' : ''} onclick="openSheet('${t.id}', true, false)">JA verkaufen</button>` : ''}
      ${p.no ? `<button class="btn small" ${frozen ? 'disabled' : ''} onclick="openSheet('${t.id}', false, false)">NEIN verkaufen</button>` : ''}</div></div>`;
  }
  html += '</div>';
  if (ME.settled.length) {
    html += '<div class="box"><h2>Abgerechnet</h2>';
    for (const s of ME.settled) {
      const label = s.cancelled ? 'gestrichen – Einsatz zurück' : s.happened ? 'passiert' : 'nicht passiert';
      html += `<div class="hist"><div>„${esc(s.text)}“<div class="muted">${label} · Gewinn ${signed(s.profit)}</div></div><div class="a ${s.amount > 0 ? 'up' : 'flat'}">+${fmt(s.amount)}</div></div>`;
    }
    html += '</div>';
  }
  html += `<div class="box"><h2>Rangliste</h2>${rankList()}</div>`;
  return html;
}

function rankList(byCash) {
  return S.players
    .map((p) => `<div class="rl ${p.id === ME.id ? 'me' : ''}"><div class="n">${p.rank}</div><div class="d" style="background:${pcolor(p.color)}"></div><div>${esc(p.name)}</div><div class="w tnum">${fmt(byCash ? p.cash : p.wealth)}</div></div>`)
    .join('');
}

function miniBoard(pickable) {
  let html = `<div class="mini ${pickable ? 'pick' : ''}">`;
  S.categories.forEach((c) => (html += `<div class="c">${esc(c.name)}</div>`));
  for (let r = 0; r < 5; r++) {
    for (let c = 0; c < 5; c++) {
      const t = S.tiles.find((x) => x.col === c && x.row === r);
      if (!t) continue;
      const label = t.state === 'hidden' ? t.value : t.state === 'open' || t.state === 'voting' ? t.price : t.state === 'happened' ? '✓' : '–';
      const click = pickable && t.state === 'hidden' ? `onclick="pickTile('${t.id}')"` : t.state === 'open' || t.state === 'voting' ? `onclick="jumpTo('${t.id}')"` : '';
      html += `<div class="t ${t.state}" ${click}>${label}${t.state === 'open' || t.state === 'voting' ? '<small>Kurs</small>' : ''}</div>`;
    }
  }
  return html + '</div>';
}

function boardHtml() {
  return `<div class="box"><h2>Das Brett</h2>${miniBoard(false)}<p class="muted" style="margin-top:10px">Zahl = Wert der verdeckten Kachel (höher = seltener). Offene Kacheln zeigen den Kurs – antippen springt zur Aktie.</p></div>`;
}

window.jumpTo = (id) => {
  tab = 'markt';
  render();
  setTimeout(() => {
    const el = document.getElementById('s-' + id);
    if (el) el.scrollIntoView({ behavior: 'smooth', block: 'center' });
  }, 50);
};

window.pickTile = async (id) => {
  const r = await act({ t: 'pick', tile: id });
  if (r) Sound.play.pop();
};

// --- Kaufen / Verkaufen ---
window.openSheet = (tile, yes, buy) => {
  sheet = { tile, yes, buy, n: buy ? 1 : 1, quote: null };
  const p = myPos(tile);
  if (!buy && p) sheet.n = yes ? p.yes : p.no;
  renderLayer();
  requote(true);
};

let quoteTimer = null;
function requote(now) {
  clearTimeout(quoteTimer);
  quoteTimer = setTimeout(
    async () => {
      if (!sheet) return;
      const s = sheet;
      const r = await PB.req({ t: 'quote', tile: s.tile, buy: s.buy, yes: s.yes, n: s.n });
      if (sheet !== s) return;
      s.quote = r;
      renderLayer();
    },
    now ? 0 : 150,
  );
}

function sheetMax() {
  const p = myPos(sheet.tile);
  const have = p ? (sheet.yes ? p.yes : p.no) : 0;
  return sheet.buy ? Math.max(0, S.settings.maxShares - have) : have;
}

window.setQty = (n) => {
  if (!sheet) return;
  sheet.n = Math.max(1, Math.min(sheetMax() || 1, n));
  renderLayer();
  requote();
};

window.closeSheet = () => {
  sheet = null;
  renderLayer();
};

window.confirmTrade = async () => {
  if (!sheet) return;
  const s = sheet;
  const r = await act({ t: 'trade', tile: s.tile, buy: s.buy, yes: s.yes, n: s.n });
  if (!r) return;
  Sound.play.cash();
  vibrate(30);
  toast(`${s.buy ? 'Gekauft' : 'Verkauft'}: ${s.n} ${s.yes ? 'JA' : 'NEIN'}`, 'good');
  sheet = null;
  renderLayer();
};

function sheetHtml() {
  const t = tileById(sheet.tile);
  if (!t || !(t.state === 'open' || t.state === 'voting')) {
    sheet = null;
    return '';
  }
  const max = sheetMax();
  const q = sheet.quote;
  let quote = '<span class="muted">Preis wird berechnet …</span>';
  if (q && q.type === 'error') quote = `<span style="color:#ffb3bd">${esc(q.msg)}</span>`;
  else if (q && q.amount !== undefined) {
    quote = sheet.buy
      ? `Kostet <b>${fmt(q.amount)}</b> PT · Kurs danach ${q.priceAfter}${q.afford ? '' : '<div style="color:#ffb3bd;margin-top:4px">Nicht genug Partytaler</div>'}`
      : `Bringt <b>${fmt(q.amount)}</b> PT · Kurs danach ${q.priceAfter}`;
  }
  const win = (t.special === 'double' ? 200 : 100) * sheet.n;
  const ok = q && q.type === 'quote' && q.amount !== undefined && (q.afford || !sheet.buy);
  return `<div class="sheet-bg" onclick="if(event.target===this)closeSheet()"><div class="sheet">
    <h3 class="${sheet.yes ? 'yes' : 'no'}">${sheet.yes ? 'JA' : 'NEIN'} ${sheet.buy ? 'kaufen' : 'verkaufen'}</h3>
    <div class="what">„${esc(t.text)}“ · Kurs ${t.price}</div>
    <div class="qty"><button class="pm" onclick="setQty(${sheet.n - 1})">−</button><div class="n tnum">${sheet.n}</div><button class="pm" onclick="setQty(${sheet.n + 1})">+</button></div>
    <div class="row3" style="margin-bottom:12px">${[1, 5, 10].map((n) => `<button class="btn small" ${n > max ? 'disabled' : ''} onclick="setQty(${n})">${n}</button>`).join('')}</div>
    <div class="quote">${quote}${sheet.buy ? `<div class="muted" style="margin-top:4px">${sheet.yes ? 'Passiert es' : 'Passiert es nicht'}, bekommst du ${pt(win)}</div>` : ''}</div>
    <div class="row2"><button class="btn" onclick="closeSheet()">Abbrechen</button><button class="btn ${sheet.yes ? 'yes' : 'no'}" ${ok ? '' : 'disabled'} onclick="confirmTrade()">${sheet.buy ? 'Kaufen' : 'Verkaufen'}</button></div>
    ${max === 0 ? '<p class="muted" style="text-align:center">Du hast hier schon das Maximum.</p>' : ''}
  </div></div>`;
}

// --- Melden ---
window.askReport = (id) => {
  confirmReport = id;
  renderLayer();
};
window.cancelReport = () => {
  confirmReport = null;
  renderLayer();
};
window.doReport = async () => {
  const id = confirmReport;
  confirmReport = null;
  renderLayer();
  const r = await act({ t: 'report', tile: id });
  if (r) Sound.play.vote();
};

// --- Abstimmen ---
window.vote = async (id, yes) => {
  const r = await act({ t: 'vote', vote: id, yes });
  if (r) vibrate(20);
};

// ---------- Ebene über allem (Wählen, Abstimmen, Bestätigen, Kaufen) ----------
let layerKey = '';
/** Gleiche Ebene wie eben → ohne Einblend-Animation neu zeichnen (sonst flackert es bei jedem Update) */
function layerHtml(key, html) {
  const anim = key !== layerKey;
  layerKey = key;
  setHtml($('layer'), anim ? html : html.replace(/class="(modal-bg|sheet-bg)/, 'class="$1 noanim'));
}

function renderLayer() {
  const layer = $('layer');
  if (!S || !ME) {
    layerKey = '';
    return setHtml(layer, '');
  }
  const now = PB.now();
  if (S.phase === 'running' && !S.paused && S.picker && S.picker.id === ME.id) {
    layerHtml(
      'pick',
      `<div class="modal-bg"><div class="modal"><div class="kicker">BÖRSENGLOCKE</div><div class="q">Du bist dran! Wähle eine Kachel.</div>
      <div class="s">Du bekommst ${S.settings.firstBuySeconds} Sekunden Erstkaufrecht. Höhere Werte = seltenere Ereignisse.</div>
      <div class="cd tnum" id="cd"></div>${miniBoard(true)}</div></div>`,
    );
    return countdown(S.picker.deadline - now, true);
  }
  if (S.phase === 'running') {
    const v = S.votes.find((x) => x.reporterId !== ME.id && !x.needsHost && ME.myVotes[x.id] === undefined);
    if (v) {
      layerHtml(
        'vote:' + v.id,
        `<div class="modal-bg"><div class="modal vote"><div class="kicker">ABSTIMMUNG</div><div class="q">Ist „${esc(v.text)}“ passiert?</div>
        <div class="s">gemeldet von ${esc(v.reporter)} · ${v.cast} von ${v.eligible} haben abgestimmt</div>
        <div class="cd tnum" id="cd"></div>
        <div class="row2"><button class="btn no big" onclick="vote('${v.id}', false)">Nein</button><button class="btn yes big" onclick="vote('${v.id}', true)">Ja, passiert!</button></div>
        <p class="muted" style="margin-top:12px">Sei ehrlich – sonst ist es kein Spaß.</p></div></div>`,
      );
      return countdown(v.endsAt - now, false);
    }
  }
  if (confirmReport) {
    const t = tileById(confirmReport);
    if (t) {
      return layerHtml(
        'report:' + t.id,
        `<div class="modal-bg"><div class="modal"><div class="kicker">MELDEN</div><div class="q">Ist „${esc(t.text)}“ wirklich passiert?</div>
        <div class="s">Die anderen stimmen ab. Lehnt die Mehrheit ab, zahlst du ${S.settings.penalty} PT Strafe.</div>
        <div class="row2"><button class="btn" onclick="cancelReport()">Abbrechen</button><button class="btn warn" onclick="doReport()">Melden</button></div></div></div>`,
      );
    }
    confirmReport = null;
  }
  if (sheet && S.phase === 'running') return layerHtml(`sheet:${sheet.tile}:${sheet.yes}:${sheet.buy}`, sheetHtml());
  sheet = null;
  layerKey = '';
  setHtml(layer, '');
}

function countdown(ms, clock) {
  const el = document.getElementById('cd');
  if (el) el.textContent = clock ? mmss(ms) : String(Math.max(0, Math.ceil(ms / 1000)));
}

// ---------- Tabs ----------
function renderTabs() {
  const tabs = $('tabs');
  const show = ME && S && S.phase === 'running' && !needJoin && !kicked;
  tabs.hidden = !show;
  if (!show) return;
  const open = S.tiles.filter((t) => t.state === 'open' || t.state === 'voting').length;
  const icon = {
    markt: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><path d="M3 17l6-6 4 4 8-8"/><path d="M15 7h6v6"/></svg>',
    depot: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><rect x="3" y="6" width="18" height="14" rx="2"/><path d="M8 6V4h8v2"/><path d="M3 12h18"/></svg>',
    brett: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2"><rect x="3" y="3" width="7" height="7"/><rect x="14" y="3" width="7" height="7"/><rect x="3" y="14" width="7" height="7"/><rect x="14" y="14" width="7" height="7"/></svg>',
  };
  const b = (k, label, extra = '') => `<button class="${tab === k ? 'on' : ''}" onclick="setTab('${k}')">${icon[k]}<span>${label}${extra}</span></button>`;
  setHtml(tabs, `<div class="in">${b('markt', 'Markt', open ? `<span class="dotn">${open}</span>` : '')}${b('depot', 'Depot')}${b('brett', 'Brett')}</div>`);
}
window.setTab = (k) => {
  tab = k;
  window.scrollTo({ top: 0 });
  render();
};

// --- Schluss & Finale ---
function closedHtml() {
  return `<div class="box" style="text-align:center"><h2>Schlussglocke!</h2><p>Der Handel ist geschlossen. Offene Ereignisse sind nicht passiert – NEIN hat ausgezahlt.</p>
    <div class="bigamount">${pt(ME.cash)}</div><p class="muted">Platz ${myRank()} von ${S.players.length}</p>
    <p style="margin-top:12px">Gleich kommt die <b>Finale Wette</b>: Dort kannst du einen Teil deines Vermögens auf eine letzte Frage setzen.</p></div>
    <div class="box"><h2>Rangliste</h2>${rankList(true)}</div>`;
}

function betScreen() {
  const f = S.finale;
  const key = 'bet:' + f.question + '|' + f.answers.join('|');
  if (screenKey !== key) {
    screenKey = key;
    if (ME.finalBet) {
      betChoice = ME.finalBet.choice;
      betAmount = ME.finalBet.amount;
    } else {
      betChoice = -1;
      betAmount = Math.round(ME.cash / 4);
    }
    betTouched = false;
    setHtml(
      $('main'),
      `<div class="box"><h2>Finale Wette</h2><div style="font-size:22px;font-weight:800;line-height:1.3">${esc(f.question)}</div>
      <div class="answers-m" id="answers"></div>
      <label class="lbl">Dein Einsatz (geheim)</label><div class="bigamount tnum" id="amt"></div>
      <input type="range" id="slider" min="0" max="${ME.cash}" step="10" value="${betAmount}" />
      <div class="row3" style="margin:8px 0 14px"><button class="btn small" data-f="0">0</button><button class="btn small" data-f="0.5">Hälfte</button><button class="btn small" data-f="1">Alles</button></div>
      <p class="muted">Richtig: Einsatz verdoppelt. Falsch: Einsatz weg.</p>
      <div class="err" id="betErr"></div><button class="btn gold block big" id="betBtn"></button><div id="betState" class="muted" style="text-align:center;margin-top:10px"></div></div>`,
    );
    $('slider').oninput = (e) => {
      betAmount = +e.target.value;
      betTouched = true;
      updateBet();
    };
    document.querySelectorAll('[data-f]').forEach((b) => {
      b.onclick = () => {
        betAmount = Math.floor(ME.cash * +b.dataset.f);
        $('slider').value = betAmount;
        betTouched = true;
        updateBet();
      };
    });
    $('answers').onclick = (e) => {
      const b = e.target.closest('button');
      if (!b) return;
      betChoice = +b.dataset.i;
      betTouched = true;
      updateBet();
    };
    $('betBtn').onclick = async () => {
      if (betChoice < 0) return ($('betErr').textContent = 'Bitte eine Antwort wählen');
      $('betErr').textContent = '';
      const r = await act({ t: 'bet', choice: betChoice, amount: betAmount });
      if (r) {
        betTouched = false;
        toast('Wette gespeichert – du kannst sie bis zum Schluss ändern', 'good');
      }
    };
  }
  updateBet();
}

function updateBet() {
  const f = S.finale;
  if (!$('answers')) return;
  betAmount = Math.min(betAmount, ME.cash);
  setHtml($('answers'), f.answers.map((a, i) => `<button data-i="${i}" class="${i === betChoice ? 'on' : ''}">${esc(a)}</button>`).join(''));
  $('amt').textContent = pt(betAmount);
  $('betBtn').textContent = ME.finalBet ? 'Wette ändern' : 'Wette abgeben';
  setHtml($('betState'), ME.finalBet ? `Deine Wette: <b>${pt(ME.finalBet.amount)}</b> auf „${esc(f.answers[ME.finalBet.choice])}“${betTouched ? ' (noch nicht geändert)' : ''}` : 'Noch keine Wette abgegeben');
}

function revealHtml() {
  const f = S.finale;
  const mine = ME.finalBet;
  let html = `<div class="box"><h2>${S.phase === 'finale_wait' ? 'Alle Wetten sind gesetzt' : 'Auflösung'}</h2>
    <div style="font-size:20px;font-weight:800;line-height:1.3">${esc(f.question)}</div>
    <div class="answers-m">${f.answers.map((a, i) => `<button class="${f.correct === i ? 'right' : mine && mine.choice === i ? 'on' : ''}" disabled>${esc(a)}</button>`).join('')}</div>
    <p class="muted">${mine ? `Du hast ${pt(mine.amount)} auf „${esc(f.answers[mine.choice])}“ gesetzt.` : 'Du hast nicht gewettet.'}</p></div>`;
  if (f.revealed && f.revealed.length) {
    html += `<div class="box"><h2>Aufgedeckt</h2>${f.revealed
      .map((r) => `<div class="hist"><div><b>${esc(r.name)}</b><div class="muted">${r.choice < 0 ? 'keine Wette' : `${pt(r.amount)} auf „${esc(f.answers[r.choice])}“`}</div></div><div class="a ${r.right ? 'up' : 'flat'}">${pt(r.cash)}</div></div>`)
      .join('')}</div>`;
  }
  return html;
}

function endHtml() {
  const res = S.results || { ranking: [], awards: [] };
  const me = res.ranking.find((r) => r.id === ME.id);
  return `<div class="box" style="text-align:center"><h2>Endstand</h2>${me ? `<div style="font-family:var(--display);font-size:64px">#${me.rank}</div><div class="bigamount">${pt(me.cash)}</div>` : ''}
    <p class="muted">Gestartet mit ${pt(ME.startCash)}</p></div>
    ${res.awards.length ? `<div class="box"><h2>Auszeichnungen</h2>${res.awards.map((a) => `<div class="award-m"><div class="t">${esc(a.title)}</div><div class="n">${esc(a.name)}</div><div class="d">${esc(a.detail)}</div></div>`).join('')}</div>` : ''}
    <div class="box"><h2>Rangliste</h2>${res.ranking.map((p) => `<div class="rl ${p.id === ME.id ? 'me' : ''}"><div class="n">${p.rank}</div><div class="d" style="background:${pcolor(p.color)}"></div><div>${esc(p.name)}</div><div class="w tnum">${fmt(p.cash)}</div></div>`).join('')}</div>`;
}

// Countdowns
setInterval(() => {
  if (!S || !ME) return;
  renderHead();
  if (S.phase === 'running') {
    gameScreen();
    renderLayer();
  }
}, 500);

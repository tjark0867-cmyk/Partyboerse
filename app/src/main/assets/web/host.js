/* Partybörse – Gastgeber */
'use strict';

const $ = (id) => document.getElementById(id);
const key = new URLSearchParams(location.search).get('key') || '';
let S = null;
let H = null;
let denied = false;
let screenKey = '';
let dialog = null; // { title, text, input, ok, onOk }
let finaleDraft = null; // { question, answers[] }
let settingsDirty = false;

PB.connect(() => ({ t: 'hello', role: 'host', key }));
PB.on('hello', (m) => {
  denied = m.ok === false;
  render();
});
PB.on('state', (m) => {
  S = m.pub;
  H = m.host || null;
  render();
});
PB.on('fx', (m) => {
  for (const f of m.list) {
    if (f.kind === 'vote' || f.kind === 'tie') vibrate([100, 60, 100]);
    if (f.kind === 'custom') toast(`Neues eigenes Ereignis von ${esc(f.by)}`, '');
  }
});

async function act(msg, okText) {
  const r = await PB.req(msg);
  if (r.type === 'error') {
    toast(esc(r.msg), 'bad');
    return null;
  }
  if (okText) toast(okText, 'good');
  return r;
}
window.act = act;

// ---------- Dialoge (eigene, funktionieren auch in der App) ----------
function ask(title, text, okLabel, onOk, input) {
  dialog = { title, text, okLabel, onOk, input };
  renderLayer();
  if (input !== undefined) setTimeout(() => $('dlgIn') && ($('dlgIn').focus(), $('dlgIn').select()), 50);
}
window.dlgOk = () => {
  const d = dialog;
  const v = $('dlgIn') ? $('dlgIn').value : undefined;
  dialog = null;
  renderLayer();
  if (d) d.onOk(v);
};
window.dlgCancel = () => {
  dialog = null;
  renderLayer();
};
function renderLayer() {
  setHtml(
    $('layer'),
    dialog
      ? `<div class="modal-bg"><div class="modal"><div class="kicker">${esc(dialog.title)}</div><div class="q" style="font-size:19px">${dialog.text}</div>
        ${dialog.input !== undefined ? `<input class="in" id="dlgIn" maxlength="16" value="${esc(dialog.input)}" style="margin-top:10px" />` : ''}
        <div class="row2"><button class="btn" onclick="dlgCancel()">Abbrechen</button><button class="btn gold" onclick="dlgOk()">${esc(dialog.okLabel)}</button></div></div></div>`
      : '',
  );
}

// ---------- Aktionen ----------
window.openBoard = () => {
  location.href = '/board';
};
window.playToo = () => {
  if (!S || !S.joinUrl) return toast('Kein WLAN – Mitspielen geht erst mit Netzwerk', 'bad');
  if (window.Android && window.Android.openExternal) window.Android.openExternal(S.joinUrl);
  else window.open(S.joinUrl, '_blank');
};
window.renamePlayer = (id, name) => ask('Umbenennen', `Neuer Name für ${esc(name)}:`, 'Speichern', (v) => act({ t: 'h.rename', player: id, name: v }), name);
window.kickPlayer = (id, name) => ask('Entfernen', `${esc(name)} aus der Party nehmen? Seine Aktien verfallen.`, 'Entfernen', () => act({ t: 'h.kick', player: id }, `${name} entfernt`));
window.resolveTile = (id, happened, text) =>
  ask(happened ? 'Passiert' : 'Nicht passiert', `„${esc(text)}“ als <b>${happened ? 'PASSIERT' : 'NICHT PASSIERT'}</b> abrechnen?`, 'Abrechnen', () => act({ t: 'h.resolve', tile: id, happened }));
window.cancelTile = (id, text) => ask('Streichen', `„${esc(text)}“ streichen? Alle bekommen ihren Einsatz zurück.`, 'Streichen', () => act({ t: 'h.cancel', tile: id }));
window.closeTrading = () => ask('Schlussglocke', 'Handel jetzt schließen? Alle offenen Ereignisse gelten dann als nicht passiert.', 'Schließen', () => act({ t: 'h.close' }));
window.resetParty = () => ask('Neue Party', 'Neue Party mit denselben Spielern starten? Der aktuelle Endstand wird gelöscht.', 'Neue Party', () => act({ t: 'h.reset' }));
window.skipFinale = () => ask('Ohne Finale', 'Ohne Finale Wette direkt zum Endstand?', 'Zum Endstand', () => act({ t: 'h.skipFinale' }));

window.saveSettings = async () => {
  const r = await act(
    {
      t: 'h.settings',
      partyName: $('sParty').value,
      startCapital: +$('sCap').value,
      durationMin: +$('sDur').value,
      bellMin: +$('sBell').value,
      closeBeforeMin: +$('sClose').value,
      liquidity: +$('sLiq').value,
      family: $('sFam').checked,
    },
    'Einstellungen gespeichert',
  );
  if (r) settingsDirty = false;
};

// ---------- Darstellung ----------
function render() {
  if (denied) {
    screenKey = 'denied';
    return setHtml($('main'), '<div class="box"><h2>Kein Zugriff</h2><p>Diese Seite gehört dem Gastgeber. Öffne sie über die Partybörse-App.</p></div>');
  }
  if (!S) return;
  $('hparty').textContent = S.party;
  if (S.phase === 'lobby') return lobby();
  if (S.phase === 'running') return running();
  if (S.phase === 'closed') return finaleSetup();
  if (S.phase === 'finale_bet') return betting();
  if (S.phase === 'finale_wait') return answer();
  if (S.phase === 'finale_reveal') return reveal();
  if (S.phase === 'ended') return ended();
}

function inviteBox() {
  const net = (H && H.net) || [];
  const boardUrl = S.joinUrl ? S.joinUrl.replace(/\/join\?.*$/, '/board') : '';
  return `<div class="box"><h2>Einladen</h2>
    ${S.joinUrl
      ? `<div class="hq"><img src="/qr.svg?u=${encodeURIComponent(S.joinUrl)}" alt="QR"><div><div class="muted">Gäste scannen den Code oder öffnen:</div><div class="url">${esc(S.joinUrl)}</div><div class="muted" style="margin-top:6px">Party-Code <b style="color:#fff">${esc(S.code)}</b></div></div></div>
        <p class="muted" style="margin-top:10px">Brett auf Fernseher oder Laptop: <b style="color:#fff">${esc(boardUrl)}</b> im Browser öffnen.</p>`
      : '<p style="color:#ffb3bd;font-weight:700">Kein WLAN gefunden. Schalte WLAN oder den Hotspot ein – der Code erscheint dann automatisch.</p>'}
    ${net.length > 1 ? `<div class="muted" style="margin-top:10px">Netzwerk wählen:</div><div class="netb">${net.map((n) => `<button class="btn small ${S.joinUrl.includes('//' + n.ip + ':') ? 'gold' : ''}" onclick="act({t:'h.net',ip:'${n.ip}'})">${esc(n.label)}</button>`).join('')}</div>` : ''}
    <div class="row2" style="margin-top:12px"><button class="btn" onclick="openBoard()">Brett hier zeigen</button><button class="btn" onclick="playToo()">Selbst mitspielen</button></div></div>`;
}

function playersBox(showWealth) {
  return `<div class="box"><h2>Spieler (${S.players.length})</h2>${S.players.length ? '' : '<p class="muted">Noch niemand da.</p>'}
    ${S.players
      .map(
        (p) => `<div class="pl ${p.connected ? '' : 'off'}"><i style="background:${pcolor(p.color)}"></i><div class="nm">${esc(p.name)}${p.connected ? '' : ' <span class="muted">(offline)</span>'}</div>
        ${showWealth ? `<div class="w tnum">${fmt(p.wealth)}</div>` : ''}
        <button class="btn small" onclick="renamePlayer('${p.id}', '${esc(p.name).replace(/'/g, '&#39;')}')">Name</button>
        <button class="btn small" onclick="kickPlayer('${p.id}', '${esc(p.name).replace(/'/g, '&#39;')}')">✕</button></div>`,
      )
      .join('')}</div>`;
}

function lobby() {
  const st = S.settings;
  if (screenKey !== 'lobby') {
    screenKey = 'lobby';
    setHtml(
      $('main'),
      `<div id="lInvite"></div><div id="lPlayers"></div><div id="lCustoms"></div>
      <div class="box"><h2>Einstellungen</h2>
        <label class="lbl">Name der Party</label><input class="in" id="sParty" maxlength="40" value="${esc(S.party)}">
        <div class="row2"><div><label class="lbl">Startkapital (PT)</label><input class="in" id="sCap" type="number" min="100" step="100" value="${st.startCapital}"></div>
        <div><label class="lbl">Spieldauer (Min.)</label><input class="in" id="sDur" type="number" min="20" step="10" value="${st.durationMin}"></div></div>
        <div class="row2"><div><label class="lbl">Neue Kachel alle (Min.)</label><input class="in" id="sBell" type="number" min="1" value="${st.bellMin}"></div>
        <div><label class="lbl">Schlussglocke vor Ende (Min.)</label><input class="in" id="sClose" type="number" min="2" value="${st.closeBeforeMin}"></div></div>
        <label class="lbl">Kurs-Empfindlichkeit: <span id="liqV"></span></label>
        <input type="range" id="sLiq" min="8" max="60" step="1" value="${st.liquidity}">
        <p class="muted">Links = Kurse springen stark, rechts = Kurse bewegen sich träge. Standard 20: 10 Aktien bewegen den Kurs um etwa 12 Punkte.</p>
        <label class="sw">Familienmodus (ohne Alkohol- und Flirt-Ereignisse)<input type="checkbox" id="sFam" ${st.family ? 'checked' : ''}></label>
        <button class="btn gold block" style="margin-top:14px" onclick="saveSettings()">Einstellungen speichern</button></div>
      <div id="lStart"></div>`,
    );
    const liq = () => ($('liqV').textContent = $('sLiq').value);
    $('sLiq').oninput = liq;
    liq();
  }
  setHtml($('lInvite'), inviteBox());
  setHtml($('lPlayers'), playersBox(false));
  const customs = (H && H.customs) || [];
  const label = { pending: 'wartet', approved: 'angenommen', rejected: 'abgelehnt' };
  setHtml(
    $('lCustoms'),
    `<div class="box"><h2>Eigene Ereignisse</h2>${customs.length ? '' : '<p class="muted">Spieler können in der Lobby eigene Ereignisse einreichen. Sie erscheinen hier zum Freigeben.</p>'}
    ${customs
      .map(
        (c) => `<div class="cust"><div class="tx">${esc(c.text)}<div class="muted">von ${esc(c.by)} · ${ROW_LABELS[c.row]}</div></div><span class="st ${c.status}">${label[c.status]}</span>
        <button class="btn small yes" onclick="act({t:'h.approve',id:'${c.id}',ok:true})">✓</button><button class="btn small no" onclick="act({t:'h.approve',id:'${c.id}',ok:false})">✕</button></div>`,
      )
      .join('')}</div>`,
  );
  const n = S.players.length;
  setHtml(
    $('lStart'),
    `<div class="box"><button class="btn gold block big" ${n < 3 ? 'disabled' : ''} onclick="act({t:'h.start'})">Börse eröffnen!</button>
    <p class="muted" style="text-align:center">${n < 3 ? `Noch ${3 - n} Spieler nötig (mindestens 3).` : `${n} Spieler · Dauer ${S.settings.durationMin} Min. · Startkapital ${pt(S.settings.startCapital)}`}</p></div>`,
  );
}

function running() {
  if (screenKey !== 'running') {
    screenKey = 'running';
    setHtml($('main'), '<div id="rStatus"></div><div id="rVotes"></div><div id="rOpen"></div><div id="rPlayers"></div><div id="rDone"></div>');
  }
  const open = S.tiles.filter((t) => t.state === 'open' || t.state === 'voting');
  const done = S.tiles.filter((t) => ['happened', 'not_happened', 'cancelled'].includes(t.state));
  const hidden = S.tiles.filter((t) => t.state === 'hidden').length;
  const closeVal = S.paused ? mmss(S.closeAt - S.pausedAt) : `<span data-until="${S.closeAt}"></span>`;
  const bellVal = S.paused ? '–' : S.picker ? `<span data-until="${S.picker.deadline}"></span>` : hidden ? `<span data-until="${S.nextBellAt}"></span>` : 'alle offen';
  setHtml(
    $('rStatus'),
    `<div class="box"><h2>Börse läuft</h2><div class="kv">
    <div><div class="k">Schlussglocke in</div><div class="v tnum">${closeVal}</div></div>
    <div><div class="k">${S.picker ? `${esc(S.picker.name)} wählt` : 'Nächste Glocke'}</div><div class="v tnum">${bellVal}</div></div></div>
    <div class="row3" style="margin-top:12px"><button class="btn" ${S.picker || !hidden || S.paused ? 'disabled' : ''} onclick="act({t:'h.bell'})">Glocke jetzt</button>
    <button class="btn ${S.paused ? 'gold' : ''}" onclick="act({t:'h.pause',on:${!S.paused}})">${S.paused ? 'Weiter' : 'Pause'}</button>
    <button class="btn warn" onclick="closeTrading()">Schluss</button></div>
    <div class="row2" style="margin-top:8px"><button class="btn small" onclick="openBoard()">Brett hier zeigen</button><button class="btn small" onclick="playToo()">Selbst mitspielen</button></div></div>`,
  );
  setHtml(
    $('rVotes'),
    S.votes.length
      ? `<div class="box" style="border-color:var(--orange)"><h2 style="color:var(--orange)">Abstimmungen</h2>${S.votes
          .map(
            (v) => `<div class="tl"><div class="tx">„${esc(v.text)}“</div><div class="muted">${v.needsHost ? '<b style="color:var(--orange)">Gleichstand – du entscheidest</b>' : `gemeldet von ${esc(v.reporter)} · ${v.cast}/${v.eligible} Stimmen · noch <span data-until="${v.endsAt}" data-fmt="s"></span> Sek.`}</div>
            <div class="bt"><button class="btn small yes" onclick="act({t:'h.decide',vote:'${v.id}',yes:true})">Passiert</button><button class="btn small no" onclick="act({t:'h.decide',vote:'${v.id}',yes:false})">Nicht passiert</button></div></div>`,
          )
          .join('')}</div>`
      : '',
  );
  setHtml(
    $('rOpen'),
    `<div class="box"><h2>An der Börse (${open.length})</h2>${open.length ? '' : '<p class="muted">Noch keine Aktie offen.</p>'}${open
      .map((t) => {
        const tx = esc(t.text).replace(/'/g, '&#39;');
        return `<div class="tl"><div class="tx">${esc(t.text)}</div><div class="muted">Kurs ${t.price} · ${t.value}${t.special === 'double' ? ' · 2× Dividende' : ''}${t.state === 'voting' ? ' · Abstimmung läuft' : ''}</div>
        <div class="bt"><button class="btn small yes" onclick="resolveTile('${t.id}', true, '${tx}')">Passiert</button><button class="btn small no" onclick="resolveTile('${t.id}', false, '${tx}')">Nicht passiert</button><button class="btn small" onclick="cancelTile('${t.id}', '${tx}')">Streichen</button></div></div>`;
      })
      .join('')}<p class="muted" style="margin-top:10px">Noch ${hidden} verdeckte Kacheln. Streichen nur, wenn ein Ereignis nicht mehr passieren kann (z. B. die Person ist gegangen).</p></div>`,
  );
  setHtml($('rPlayers'), playersBox(true));
  setHtml(
    $('rDone'),
    done.length
      ? `<div class="box"><h2>Entschieden (${done.length})</h2>${done
          .map((t) => `<div class="hist"><div>${esc(t.text)}</div><div class="a ${t.state === 'happened' ? 'up' : 'flat'}" style="font-size:15px">${t.state === 'happened' ? 'passiert' : t.state === 'cancelled' ? 'gestrichen' : 'nicht'}</div></div>`)
          .join('')}</div>`
      : '',
  );
  tickCountdowns();
}

const SUGGEST = [
  { q: 'Wer geht als Letztes nach Hause?', players: true },
  { q: 'Wer schläft als Erstes ein?', players: true },
  { q: 'Wer hat heute die meisten Fotos gemacht?', players: true },
  { q: 'Läuft vor Mitternacht noch ein Schlager?', a: ['Ja', 'Nein'] },
  { q: 'Wie viele Leute sind um 2 Uhr noch wach?', a: ['0–2', '3–5', '6–9', '10 oder mehr'] },
];

function finaleSetup() {
  if (!finaleDraft) finaleDraft = { question: '', answers: ['', ''] };
  if (screenKey !== 'finale') {
    screenKey = 'finale';
    drawFinale();
  }
}

function drawFinale() {
  const d = finaleDraft;
  setHtml(
    $('main'),
    `<div class="box"><h2>Schlussglocke!</h2><p>Der Handel ist zu. Jetzt kommt die <b>Finale Wette</b>: Stell eine letzte Frage über den Abend – alle setzen geheim einen Teil ihres Vermögens.</p></div>
    <div class="box"><h2>Vorschläge</h2><div class="seg">${SUGGEST.map((s, i) => `<button onclick="suggest(${i})">${esc(s.q)}</button>`).join('')}</div></div>
    <div class="box"><h2>Deine Frage</h2><input class="in" id="fq" maxlength="120" placeholder="z. B. Wer geht als Letztes nach Hause?" value="${esc(d.question)}">
    <label class="lbl">Antworten (2–6)</label><div id="fa">${d.answers.map((a, i) => `<div class="ans"><input class="in" data-i="${i}" maxlength="40" value="${esc(a)}" placeholder="Antwort ${i + 1}"><button class="btn small" onclick="delAns(${i})">✕</button></div>`).join('')}</div>
    <button class="btn small" style="margin-top:8px" ${d.answers.length >= 6 ? 'disabled' : ''} onclick="addAns()">+ Antwort</button>
    <button class="btn gold block big" style="margin-top:14px" onclick="startFinale()">Finale Wette starten</button>
    <button class="btn ghost block" style="margin-top:6px" onclick="skipFinale()">Ohne Finale zum Endstand</button></div>`,
  );
  $('fq').oninput = (e) => (finaleDraft.question = e.target.value);
  $('fa').oninput = (e) => {
    if (e.target.dataset.i !== undefined) finaleDraft.answers[+e.target.dataset.i] = e.target.value;
  };
}
window.suggest = (i) => {
  const s = SUGGEST[i];
  const names = S.players.map((p) => p.name).slice(0, 6);
  finaleDraft = { question: s.q, answers: s.players ? names : s.a.slice() };
  drawFinale();
};
window.addAns = () => {
  finaleDraft.answers.push('');
  drawFinale();
};
window.delAns = (i) => {
  if (finaleDraft.answers.length <= 2) return;
  finaleDraft.answers.splice(i, 1);
  drawFinale();
};
window.startFinale = () => act({ t: 'h.question', question: finaleDraft.question, answers: finaleDraft.answers.filter((a) => a.trim()) });

function betting() {
  screenKey = 'bet';
  const bets = (H && H.bets) || [];
  setHtml(
    $('main'),
    `<div class="box"><h2>Finale Wette läuft</h2><div style="font-size:20px;font-weight:800">${esc(S.finale.question)}</div>
    <p class="muted">${S.finale.betCount} von ${S.players.length} haben gewettet</p>
    ${bets.map((b) => `<div class="pl"><div class="nm">${esc(b.name)}</div><span class="st ${b.placed ? 'approved' : 'pending'}">${b.placed ? 'gewettet' : 'wartet'}</span></div>`).join('')}
    <button class="btn gold block big" style="margin-top:14px" onclick="act({t:'h.closeBets'})">Wetten schließen</button></div>`,
  );
}

function answer() {
  screenKey = 'answer';
  setHtml(
    $('main'),
    `<div class="box"><h2>Was ist die richtige Antwort?</h2><div style="font-size:20px;font-weight:800">${esc(S.finale.question)}</div>
    <p class="muted">Trag sie ein, sobald sie feststeht – dann wird Spieler für Spieler aufgedeckt, vom letzten zum ersten Platz.</p>
    <div class="answers-m">${S.finale.answers.map((a, i) => `<button onclick="act({t:'h.answer',index:${i}})">${esc(a)}</button>`).join('')}</div></div>`,
  );
}

function reveal() {
  screenKey = 'reveal';
  const f = S.finale;
  setHtml(
    $('main'),
    `<div class="box"><h2>Auflösung</h2><p>${f.revealed.length} von ${f.total} aufgedeckt</p>
    <button class="btn gold block big" onclick="act({t:'h.reveal'})">${f.revealed.length >= f.total ? 'Zum Endstand' : 'Nächste Person aufdecken'}</button>
    <label class="sw">Automatisch alle 5 Sekunden<input type="checkbox" ${f.auto ? 'checked' : ''} onchange="act({t:'h.auto',on:this.checked})"></label>
    ${f.revealed.map((r) => `<div class="hist"><div><b>${esc(r.name)}</b></div><div class="a ${r.right ? 'up' : 'flat'}">${pt(r.cash)}</div></div>`).join('')}</div>`,
  );
}

function ended() {
  screenKey = 'ended';
  const res = S.results || { ranking: [], awards: [] };
  setHtml(
    $('main'),
    `<div class="box"><h2>Endstand</h2>${res.ranking.map((p) => `<div class="rl"><div class="n">${p.rank}</div><div class="d" style="background:${pcolor(p.color)}"></div><div>${esc(p.name)}</div><div class="w tnum">${fmt(p.cash)}</div></div>`).join('')}</div>
    ${res.awards.map((a) => `<div class="award-m"><div class="t">${esc(a.title)}</div><div class="n">${esc(a.name)}</div><div class="d">${esc(a.detail)}</div></div>`).join('')}
    <div class="box"><button class="btn gold block big" onclick="resetParty()">Neue Party starten</button><p class="muted" style="text-align:center">Gleiche Spieler, neues Brett.</p></div>`,
  );
}

setInterval(tickCountdowns, 500);

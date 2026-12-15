// Scooch admin portal. Plain ES module, no build step. Talks to /admin on the same server; in the
// Umbrel app, Umbrel's login has already let the user in. The admin phone app opens the same page
// under /app/portal/, where a cookie from the app lets it in and phones can't be managed.
const IN_APP = location.pathname.startsWith('/app/'), API = IN_APP ? '/app/admin' : '/admin';
const $ = (s, el = document) => el.querySelector(s);
const main = $('#main'), dlg = $('#dlg');
const LOOKS = ['Straight up', 'Pop', 'Noir', 'Golden', 'Disco']; // booth app: print/Looks.kt
const PRODUCTS = { TwinCards: 'Twin Cards', Postcard: 'Postcard', DigitalOnly: 'Digital only' };
const MODES = { Normal: 'Normal', DigitalOnlyToday: 'Digital only today', BackSoon: 'Back soon' };
const PROBLEMS = { // booth app: staffText() in hw/Hardware.kt
  out_of_paper: 'Out of paper', out_of_ribbon: 'Out of ribbon', wrong_media: 'Wrong paper loaded', ribbon_error: 'Ribbon problem, reload the ribbon',
  cover_open: 'Printer door open', no_scrap_box: 'Scrap box missing', paper_jam: 'Paper jam', hardware_fault: 'Printer fault, power cycle it',
  offline: 'Not answering, check power and cable',
};
const OUTCOMES = { ok: 'Done', print_failed: 'Print failed', camera_failed: 'Camera failed', abandoned: 'Not finished (restart)' };
const ZONES = ['Australia/Sydney', 'Australia/Melbourne', 'Australia/Brisbane', 'Australia/Adelaide', 'Australia/Darwin', 'Australia/Perth', 'Australia/Hobart', 'Pacific/Auckland'];
const LOW = 20; // prints left; same mark as the print agent

// ---------------------------------------------------------------- helpers

/** html`…` escapes every value; nest html`` results (or arrays of them) to build pages. */
class Safe { constructor(s) { this.s = s; } toString() { return this.s; } }
const esc = (v) => v instanceof Safe ? v.s : Array.isArray(v) ? v.map(esc).join('') : v == null || v === false ? '' :
  String(v).replace(/[&<>"']/g, (c) => `&#${c.charCodeAt(0)};`);
const html = (parts, ...vals) => new Safe(parts.reduce((out, p, i) => out + p + (i < vals.length ? esc(vals[i]) : ''), ''));

async function api(method, path, body) {
  let r;
  try {
    r = await fetch(API + path, {
      method, headers: { 'x-scooch': '1', ...(body ? { 'content-type': 'application/json' } : {}) }, body: body && JSON.stringify(body), redirect: 'manual',
    });
  } catch { throw new Error('Can’t reach the server.'); }
  if (r.type === 'opaqueredirect' || r.status === 401) throw new Error(IN_APP ? 'Close this page and open it again from the app.' : 'Your Umbrel login has expired. Reload this page.');
  const data = await r.json().catch(() => null);
  if (!r.ok) throw new Error(data?.message ?? `The server answered ${r.status}.`);
  return data;
}

const money = (c) => `$${(c / 100).toFixed(2)}`;
const cents = (s) => { const n = Math.round(Number(String(s).replace('$', '')) * 100); if (!Number.isFinite(n) || n < 0) throw new Error('Type prices like 5.00.'); return n; };
const fmt = (d, tz, opts) => new Intl.DateTimeFormat('en-AU', { timeZone: tz || undefined, ...opts }).format(new Date(d));
const when = (d, tz) => fmt(d, tz, { weekday: 'short', day: 'numeric', month: 'short', hour: 'numeric', minute: '2-digit' });
const day = (d, tz) => fmt(d, tz, { day: 'numeric', month: 'short', year: 'numeric' });
function ago(d) {
  const s = Math.max(0, Math.round((Date.now() + skew - new Date(d)) / 1000));
  if (s < 60) return `${s} s ago`;
  const m = Math.floor(s / 60), h = Math.floor(m / 60);
  return m < 60 ? `${m} min ago` : h < 48 ? `${h} h ${m % 60} min ago` : `${Math.floor(h / 24)} days ago`;
}
/** "2026-12-18T18:00" typed in the venue's time zone → ISO UTC. */
function zoned(local, tz) {
  const want = Date.parse(local + 'Z');
  if (!Number.isFinite(want)) throw new Error('Fill in the date and time.');
  let t = want;
  for (let i = 0; i < 2; i++) {
    const p = Object.fromEntries(new Intl.DateTimeFormat('en-GB', { timeZone: tz, hourCycle: 'h23', year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' }).formatToParts(t).map((x) => [x.type, x.value]));
    t += want - Date.parse(`${p.year}-${p.month}-${p.day}T${p.hour}:${p.minute}Z`);
  }
  return new Date(t).toISOString();
}

let toastTimer;
function toast(msg, bad) {
  const t = $('#toast'); t.textContent = msg; t.className = 'on' + (bad ? ' bad' : '');
  clearTimeout(toastTimer); toastTimer = setTimeout(() => { t.className = ''; }, bad ? 6000 : 3000);
}
const mark = (st, text) => html`<span class="s ${st}"><i class="g"><b>${{ ok: '✓', warn: '!', bad: '✕', off: '–' }[st]}</b></i>${text}</span>`;

/** Runs a form's save: disables its button, shows errors in its .err line. */
function onSubmit(form, fn) {
  form.addEventListener('submit', async (e) => {
    e.preventDefault();
    const btn = $('button[type=submit]', form), err = $('.err', form);
    btn.disabled = true; if (err) err.textContent = '';
    try { await fn(new FormData(form)); } catch (x) { if (err) err.textContent = x.message; else toast(x.message, true); }
    btn.disabled = false;
  });
}

// ---------------------------------------------------------------- booth state in words

let skew = 0, status = {}, booths = [], venues = [];

function problemText(p) { return p ? PROBLEMS[p] ?? (p.startsWith('print agent') ? 'Print box not answering' : p) : ''; }

/** Overall state, most urgent first: what's wrong, in a sentence, with the next step. */
function judge(b) {
  const prob = problemText(b.printer_problem);
  if (!b.last_seen_at) return b.live_keys
    ? { st: 'off', head: 'Connected, not heard from yet', say: 'Its first report should arrive within a minute.' }
    : { st: 'off', head: 'Not connected yet', say: 'Make a connection code and type it on the tablet.' };
  if (!b.live_keys) return { st: 'bad', head: 'Cut off', say: 'Its key no longer works. Make a connection code to bring it back.' };
  if (!b.online) return { st: 'off', head: 'Offline', say: `Last seen ${ago(b.last_seen_at)}. Check the tablet has power and Wi-Fi. The figures below are the last it sent.` };
  if (['needs_staff', 'fault', 'offline'].includes(b.printer_state))
    return { st: 'bad', head: prob || (b.printer_state === 'offline' ? 'Printer offline' : 'Printer needs staff'), say: 'It is selling digital only until the printer is fixed.' };
  if (b.media_left != null && b.media_left <= LOW) return { st: 'warn', head: 'Paper low', say: `${b.media_left} prints left on the roll. Get a new roll there soon.` };
  if (b.battery_pct != null && b.battery_pct < 30) return { st: 'warn', head: 'Battery low', say: 'Check the tablet is plugged in and charging.' };
  return { st: 'ok', head: 'All good', say: 'Nothing to do.' };
}
const conn = (b) => !b.last_seen_at ? mark('off', 'Never seen') : b.online ? mark('ok', 'Online') : mark('off', 'Offline');
function printer(b) {
  if (!b.printer_state || b.printer_state === 'unknown') return mark('off', 'Not known');
  const [st, text] = { ready: ['ok', 'Ready'], busy: ['ok', 'Printing'], needs_staff: ['bad', 'Needs staff'], fault: ['bad', 'Fault'], offline: ['bad', 'Offline'] }[b.printer_state] ?? ['off', b.printer_state];
  return mark(b.online ? st : 'off', text);
}
function paper(b) {
  if (b.media_left == null) return html`<span class="off">–</span>`;
  const st = !b.online ? 'off' : b.media_left <= 0 ? 'bad' : b.media_left <= LOW ? 'warn' : 'ok';
  const bar = b.media_total ? html`<span class="${st}"><span class="pb"><i style="width:${Math.min(100, b.media_left / b.media_total * 100)}%"></i></span></span>` : '';
  return html`<span class="nw">${bar}<b>${b.media_left}</b>${b.media_total ? ` of ${b.media_total}` : ''}</span>`;
}
const key = (b) => b.live_keys ? mark('ok', 'Live') : b.last_seen_at ? mark('bad', 'Cut off') : mark('off', 'None');
const disk = (b) => b.free_disk_mb == null ? '–' : `${(b.free_disk_mb / 1024).toFixed(1)} GB`;
const battery = (b) => b.battery_pct == null ? '–' : html`<span class="${b.battery_pct < 30 ? 'warn' : ''}">${b.battery_pct}%</span>`;
const kiosk = (b) => b.kiosk == null ? '–' : b.kiosk ? 'On' : 'Off';
const venueOptions = (sel) => html`<option value="">No venue</option>${venues.map((v) => html`<option value="${v.id}"${new Safe(v.id === sel ? ' selected' : '')}>${v.name}</option>`)}`;

// ---------------------------------------------------------------- pages

function fleetPage() {
  const rank = { bad: 0, off: 1, warn: 2, ok: 3 };
  const rows = booths.map((b) => ({ b, j: judge(b) })).sort((x, y) => rank[x.j.st] - rank[y.j.st] || x.b.name.localeCompare(y.b.name));
  const n = booths.length, waiting = booths.reduce((s, b) => s + (b.pending_uploads ?? 0), 0), need = rows.filter((r) => r.j.st !== 'ok').length;
  main.innerHTML = html`
    <div class="top"><h1>Booths</h1><p>${n} ${n === 1 ? 'booth' : 'booths'} · ${booths.filter((b) => b.online).length} online · ${need ? `${need} to look at` : 'all good'}${waiting ? ` · photos of ${waiting} sessions waiting to upload` : ''}</p>
      <span class="sp"></span><button class="btn pri" id="add">Add a booth</button></div>
    ${n ? html`<div class="pn fleet"><h3>All booths <small>Sorted: needs attention first</small></h3><div class="tw"><table>
      <thead><tr><th>Booth</th><th>Connection</th><th>Printer</th><th>Paper</th><th>Mode</th><th>Kiosk</th><th>Battery</th><th>Free disk</th><th title="Sessions whose photos are still on the tablet">Waiting</th><th>App</th><th>Key</th></tr></thead>
      <tbody>${rows.map(({ b, j }) => html`<tr class="row t-${j.st}" data-id="${b.id}">
        <td><a href="#/booths/${b.id}">${b.name}</a><div class="id">${b.id}</div>${j.st === 'ok' ? '' : html`<div class="${j.st}"><b>${j.head}</b></div>`}</td>
        <td data-l="Connection">${conn(b)}<div class="sub2 nw">${b.last_seen_at ? `seen ${ago(b.last_seen_at)}` : ''}</div></td>
        <td data-l="Printer">${printer(b)}<div class="sub2">${problemText(b.printer_problem)}</div></td>
        <td data-l="Paper">${paper(b)}</td><td data-l="Mode">${MODES[b.mode] ?? '–'}</td><td data-l="Kiosk">${kiosk(b)}</td>
        <td data-l="Battery">${battery(b)}</td><td data-l="Free disk" class="nw">${disk(b)}</td><td data-l="Waiting">${b.pending_uploads ?? '–'}</td>
        <td data-l="App">${b.app_version ?? '–'}</td><td data-l="Key">${key(b)}</td></tr>`)}</tbody></table></div></div>`
      : html`<div class="pn"><p class="empty">No booths yet. Add one to get its connection code.</p></div>`}`;
  $('#add').onclick = addBooth;
  for (const tr of main.querySelectorAll('tr.row')) tr.onclick = () => { location.hash = `#/booths/${tr.dataset.id}`; };
}

function boothLive(b, beats) {
  const j = judge(b), tz = b.venue_timezone;
  return html`
    <div class="ban ${j.st}">${mark(j.st, j.head)}${j.say}</div>
    <div class="pn"><h3>Health <small>${b.last_seen_at ? `${b.online ? 'Updated' : 'Last known, from'} ${ago(b.last_seen_at)}` : 'No report yet'}</small></h3><div class="bd"><dl>
      ${[['Connection', conn(b)], ['Printer', html`${printer(b)}<div class="sub2">${problemText(b.printer_problem)}</div>`], ['Paper left', paper(b)], ['Mode', MODES[b.mode] ?? '–'], ['Kiosk lock', kiosk(b)],
        ['Battery', battery(b)], ['Free disk', disk(b)], ['Sessions waiting', b.pending_uploads ?? '–'], ['App version', b.app_version ?? '–'], ['Key', key(b)], ['Tablet', b.device ? `${b.device.model}, Android ${b.device.androidVersion}` : '–']]
        .map(([k, v]) => html`<div><dt>${k}</dt><dd>${v}</dd></div>`)}</dl></div></div>
    <div class="pn"><h3>Recent sessions <small>${tz ? `Times in ${tz.split('/').pop().replace('_', ' ')}` : 'Your local time'}</small></h3>${b.sessions.length ? html`<div class="tw"><table>
      <thead><tr><th>Time</th><th>Product</th><th>Look</th><th class="r">Paid</th><th>Sheets</th><th>Outcome</th></tr></thead>
      <tbody>${b.sessions.map((s) => html`<tr><td class="nw">${when(s.started_at, tz)}<div class="id">${s.id}</div></td><td>${PRODUCTS[s.product] ?? s.product}</td><td>${LOOKS[s.look] ?? s.look}</td>
        <td class="r">${s.free_event ? 'Free' : money(s.paid_cents + s.extras_paid_cents)}</td><td>${s.sheets_printed}</td>
        <td>${s.outcome && s.outcome !== 'ok' ? html`<b class="bad">${OUTCOMES[s.outcome] ?? s.outcome}</b>` : s.closed_at ? 'Done' : 'In progress'}${s.refunded_cents ? html`<b class="bad"> · ${money(s.refunded_cents)} refunded</b>` : ''}${s.extra_copies ? ` · ${s.extra_copies} extra` : ''}</td></tr>`)}</tbody></table></div>`
      : html`<p class="empty">No sessions yet.</p>`}</div>
    <div class="pn"><h3>Recent heartbeats</h3>${beats.length ? html`<div class="tw"><table><thead><tr><th>Time</th><th>Printer</th><th>Paper</th><th>Battery</th><th>Waiting</th></tr></thead>
      <tbody>${beats.slice(0, 8).map((h) => html`<tr><td class="nw">${fmt(h.received_at, tz, { hour: 'numeric', minute: '2-digit', second: '2-digit' })}</td><td>${h.body.printer.state.replace('_', ' ')}${h.body.printer.problem ? `: ${problemText(h.body.printer.problem)}` : ''}</td><td>${h.body.printer.mediaLeft ?? '–'}</td><td>${h.body.batteryPct == null ? '–' : `${h.body.batteryPct}%`}</td><td>${h.body.pendingUploads}</td></tr>`)}</tbody></table></div>`
      : html`<p class="empty">None yet.</p>`}</div>`;
}
const loadBooth = (id) => Promise.all([api('GET', `/booths/${id}`), api('GET', `/booths/${id}/heartbeats`)]);

async function boothPage(id) {
  const at = location.hash, [b, beats] = await loadBooth(id);
  if (location.hash !== at) return;
  main.innerHTML = html`
    <div class="top"><a class="sub2" href="#/booths">Booths /</a><h1>${b.name}</h1><span class="id">${b.id}</span><span class="sp"></span><button class="btn pri" id="code">Make a connection code</button></div>
    <div class="g2"><div id="live">${boothLive(b, beats)}</div><div>
      <div class="pn"><h3>Name and venue</h3><form class="bd" id="f-name"><label for="bn">Booth name</label><input id="bn" name="name" required maxlength="60" value="${b.name}">
        <label for="bv">Venue</label><select id="bv" name="venueId">${venueOptions(b.venue_id)}</select><p class="hint">Moving a booth keeps its id, sessions and history.</p><button class="btn" type="submit">Save</button><p class="err"></p>
        <div class="hist"><b>History</b>${[...b.history].reverse().map((h) => html`<br>${h.name}, ${h.to_at ? `${day(h.from_at)} to ${day(h.to_at)}` : `since ${day(h.from_at)}`}`)}</div></form></div>
      <div class="pn"><h3>Staff PIN</h3><form class="bd" id="f-pin"><label for="pin">New PIN</label><input id="pin" name="pin" inputmode="numeric" autocomplete="off" pattern="[0-9]{4,8}" title="4 to 8 digits" placeholder="4 to 8 digits" required>
        <p class="hint">${b.pin_set ? 'A PIN is set here.' : 'No PIN set here, so the tablet uses its own.'} Not 2580. The booth picks a new one up at its next sync.</p><button class="btn" type="submit">Set PIN</button><p class="err"></p></form></div>
      <div class="pn"><h3>Cut this booth off</h3><div class="bd"><p class="hint">Stops the booth’s key straight away. Use if a tablet is lost or stolen.</p><button class="btn dng" id="cut"${new Safe(b.live_keys ? '' : ' disabled')}>${b.live_keys ? 'Cut it off…' : 'No live key'}</button></div></div>
    </div></div>`;
  $('#code').onclick = () => b.live_keys ? confirmCode(b) : codeDialog(b.id, b.name);
  $('#cut').onclick = () => confirmCut(b);
  onSubmit($('#f-name'), async (f) => {
    await api('PATCH', `/booths/${id}`, { name: f.get('name').trim(), venueId: f.get('venueId') || null });
    toast('Saved. The booth picks it up at its next sync.'); await refresh(); await route();
  });
  onSubmit($('#f-pin'), async (f) => { await api('PATCH', `/booths/${id}`, { operatorPin: f.get('pin') }); toast('PIN set.'); await route(); });
}

async function venuesPage(id) {
  const v = venues.find((x) => x.id === id) ?? venues[0], at = location.hash;
  const [events, promos, std] = await Promise.all([v ? api('GET', `/events?venueId=${v.id}`) : [], api('GET', '/promo-codes'), api('GET', '/prices/default')]);
  if (location.hash !== at) return;
  const p = v?.prices ?? std, now = Date.now() + skew;
  const gives = (c) => c.kind === 'free' ? 'Free session' : c.kind === 'percent' ? `${c.value}% off` : `${money(c.value)} off`;
  const priceRow = (label, name, c) => html`<tr><td><label for="p-${name}" style="margin:0;color:inherit;font-size:inherit">${label}</label></td><td class="r nw">$ <input class="sm" id="p-${name}" name="${name}" inputmode="decimal" required value="${(c / 100).toFixed(2)}"></td></tr>`;
  const colours = Object.entries(v?.colours ?? {});
  main.innerHTML = html`
    <div class="top"><h1>Venues and prices</h1><p>${venues.length} ${venues.length === 1 ? 'venue' : 'venues'}</p><span class="sp"></span><button class="btn" id="addv">Add a venue</button></div>
    <div class="vt">${venues.map((x) => html`<a href="#/venues/${x.id}" class="${x === v ? 'on' : ''}">${x.name}</a>`)}</div>
    ${v ? html`<div class="g2 eq"><div>
      <div class="pn"><h3>Details <small>${v.org_name}</small></h3><form class="bd" id="f-v"><label for="vn">Name</label><input id="vn" name="name" required maxlength="60" value="${v.name}"><label for="vg">Tagline</label><input id="vg" name="tagline" maxlength="80" value="${v.tagline}">
        <label for="vz">Time zone</label><select id="vz" name="timezone">${[...new Set([...ZONES, v.timezone])].map((z) => html`<option${new Safe(z === v.timezone ? ' selected' : '')}>${z}</option>`)}</select>
        ${colours.length ? html`<label>Colours</label><div>${colours.map(([k, c]) => html`<input type="color" name="colour:${k}" value="${c}" title="${k}" aria-label="${k}">`)}</div>` : ''}
        <label class="ck"><input type="checkbox" name="whiteLabel"${new Safe(v.white_label ? ' checked' : '')}>White-label (no “by Scooch” mark)</label>
        <label for="vr">Keep guest photos for (days)</label><input class="sm" id="vr" name="retentionDays" type="number" min="1" max="3650" required value="${v.retention_days}">
        <p class="hint">A change applies to photos uploaded from then on. ${v.booths} ${v.booths === 1 ? 'booth' : 'booths'} at this venue.</p><button class="btn pri" type="submit">Save details</button><p class="err"></p></form></div></div><div>
      <div class="pn"><h3>Prices <small>${v.prices ? 'AUD' : 'AUD · standard prices, not changed for this venue'}</small></h3><form id="f-p"><table><tbody>
        ${priceRow('Twin Cards', 'twinCards', p.twin_cards)}${priceRow('Postcard', 'postcard', p.postcard)}${priceRow('Digital only', 'digitalOnly', p.digital_only)}${priceRow('Extra copy', 'extraCopy', p.extra_copy)}
        </tbody></table><div class="bd" style="border-top:1px solid var(--ln)"><button class="btn pri" type="submit">Save prices</button> <span class="sub2">Booths pick up new prices at their next sync.</span><p class="err"></p></div></form></div>
      <div class="pn"><h3>Events <button class="btn sm" id="adde">Add an event</button></h3>${events.length ? html`<table><tbody>${events.map((e) => {
        const over = new Date(e.ends_at) <= now, running = !over && new Date(e.starts_at) <= now;
        return html`<tr><td><b>${e.name}</b><div class="sub2">${when(e.starts_at, v.timezone)} to ${when(e.ends_at, v.timezone)}</div></td><td class="r"><span class="pill ${e.free_event ? 'free' : ''}">${e.free_event ? 'Free · host pays' : 'Guests pay'}</span></td>
          <td class="r nw">${over ? html`<span class="sub2">Over</span>` : html`<button class="btn sm" data-end="${e.id}" data-name="${e.name}" data-running="${running ? 1 : ''}">${running ? 'End now' : 'Remove'}</button>`}</td></tr>`; })}</tbody></table>` : html`<p class="empty">No events at this venue.</p>`}</div>
      <div class="pn"><h3>Promo codes <button class="btn sm" id="addp">Add a code</button></h3>${promos.length ? html`<div class="tw"><table><thead><tr><th>Code</th><th>Gives</th><th>Where</th><th>Used</th><th>Expires</th><th></th></tr></thead><tbody>
        ${promos.map((c) => html`<tr><td class="id"><b>${c.code}</b></td><td>${gives(c)}</td><td>${c.venue_id ? venues.find((x) => x.id === c.venue_id)?.name : 'All venues'}</td><td>${c.uses}${c.max_uses ? ` of ${c.max_uses}` : ''}</td><td>${c.expires_at ? day(c.expires_at) : 'Never'}</td><td class="r">${c.uses ? '' : html`<button class="btn sm" data-promo="${c.id}" data-name="${c.code}">Remove</button>`}</td></tr>`)}</tbody></table></div>` : html`<p class="empty">No codes yet.</p>`}
        <p class="bd sub2" style="border-top:1px solid var(--ln)">Booths can’t take codes yet. That comes with payments (Stage 5).</p></div>
    </div></div>` : html`<div class="pn"><p class="empty">No venues yet. Add one to set its prices.</p></div>`}`;
  $('#addv').onclick = addVenue;
  if (!v) return;
  $('#adde').onclick = () => addEvent(v);
  $('#addp').onclick = () => addPromo(v);
  onSubmit($('#f-v'), async (f) => {
    await api('PATCH', `/venues/${v.id}`, {
      name: f.get('name').trim(), tagline: f.get('tagline').trim() || null, timezone: f.get('timezone'), whiteLabel: f.has('whiteLabel'), retentionDays: Number(f.get('retentionDays')),
      ...(colours.length ? { colours: Object.fromEntries(colours.map(([k]) => [k, f.get(`colour:${k}`)])) } : {}),
    });
    toast('Details saved.'); await refresh(); await route();
  });
  onSubmit($('#f-p'), async (f) => {
    await api('PUT', `/venues/${v.id}/prices`, { ...Object.fromEntries(['twinCards', 'postcard', 'digitalOnly', 'extraCopy'].map((k) => [k, cents(f.get(k))])), maxExtraCopies: p.max_extra_copies });
    toast('Prices saved.'); await refresh(); await route();
  });
  for (const btn of main.querySelectorAll('[data-end]')) btn.onclick = () => confirmDialog(
    btn.dataset.running ? `End ${btn.dataset.name} now?` : `Remove ${btn.dataset.name}?`, btn.dataset.running ? 'Booths at this venue go back to normal prices at their next sync.' : 'It hasn’t started, so nothing else is lost.',
    btn.dataset.running ? 'End now' : 'Remove', async () => { await api('DELETE', `/events/${btn.dataset.end}`); await route(); });
  for (const btn of main.querySelectorAll('[data-promo]')) btn.onclick = () => confirmDialog(`Remove ${btn.dataset.name}?`, 'Nobody has used it yet.', 'Remove', async () => { await api('DELETE', `/promo-codes/${btn.dataset.promo}`); await route(); });
}

function backupWords(b) {
  return {
    off: ['warn', 'Not set up', 'Everything is on this one server. If it is lost, so are your sales records and guest photos.'],
    waiting: ['off', 'Waiting for the first backup', 'It starts within 10 minutes of set-up.'],
    running: ['ok', 'Backing up now', 'This can take a few minutes.'],
    ok: b.error ? ['warn', 'Last try failed', `${b.refused ? '' : 'It tries again every hour. '}The NAS still has the copy from ${ago(b.lastSuccess)}.`] : ['ok', 'Backed up', 'Encrypted, and checked on the NAS.'],
    late: ['bad', 'No backup on the NAS for two days', b.lastSuccess ? `The last good copy is from ${when(b.lastSuccess)}.` : 'No copy has reached it yet.'],
  }[b.state];
}
function backupsPage() {
  const b = status.backup, [st, head, say] = backupWords(b);
  const size = b.bytes == null ? '–' : b.bytes < 1e9 ? `${(b.bytes / 1e6).toFixed(1)} MB` : `${(b.bytes / 1e9).toFixed(1)} GB`;
  main.innerHTML = html`
    <div class="top"><h1>Backups</h1><p>Every night at 2:45 am</p><span class="sp"></span>${b.state === 'off' ? '' : html`<button class="btn pri" id="bk"${new Safe(b.state === 'running' ? ' disabled' : '')}>Back up now</button>`}</div>
    <div class="ban ${st}">${mark(st, head)}${say}</div>
    ${b.error ? html`<div class="pn"><h3>What went wrong</h3><p class="bd">${b.error}</p></div>` : ''}
    ${b.state === 'off' ? html`<div class="pn"><h3>Set it up</h3><p class="bd">It needs a folder on the NAS and a short set-up in a terminal. The steps are in infra/README.md, under Backups.</p></div>` : html`
    <div class="pn"><h3>Latest</h3><div class="bd"><dl>${[['On the NAS', b.lastSuccess ? when(b.lastSuccess) : 'Not yet'], ['On this server', b.lastLocal ? when(b.lastLocal) : 'Not yet'], ['Photos', b.photos ?? '–'], ['Size', size], ['Folder', b.folder ?? '–']].map(([k, v]) => html`<div><dt>${k}</dt><dd>${v}</dd></div>`)}</dl></div></div>`}
    <div class="pn"><h3>What is kept</h3><div class="bd"><p>Database: daily for 2 weeks, weekly for 2 months, monthly for a year.</p><p>Guest photos: gone from backups 14 days after they are deleted here.</p><p class="hint">Backups open only with the backup key you saved in your password manager.</p></div></div>`;
  if ($('#bk')) $('#bk').onclick = async () => { try { await api('POST', '/backup/run'); toast('Backup started.'); await refresh(); backupsPage(); } catch (e) { toast(e.message, true); } };
}

// ---------------------------------------------------------------- photos ("Session roll", review/stage4-photos)

// Clear of the status colours, the pink accent and the lime button. A booth's place in the order
// booths were added (`seq`) picks its colour for life; after eight they repeat as a hollow badge.
const BOOTH_COLOURS = [['#1f6fd1', '#fff'], ['#94308f', '#fff'], ['#5fd0c5', '#15121f'], ['#27306f', '#fff'], ['#b7a3fb', '#15121f'], ['#0a7c99', '#fff'], ['#7cc8f2', '#15121f'], ['#6d3fd4', '#fff']];
const RANGES = { 1: 'Today', 7: 'Last 7 days', 0: 'Everything kept' };
const shots = { range: 7, days: 2, sel: new Set(), sessions: null, samples: [], more: false, raw: '', at: 0, asked: 0 };
const plural = (n, w) => `${n} ${w}${n === 1 ? '' : 's'}`;
const now = () => new Date(Date.now() + skew);
const clock = (d, tz) => fmt(d, tz, { hour: 'numeric', minute: '2-digit' });
const dayOf = (d) => new Date(d).toDateString(); // days are the viewer's, so one panel is one day for every booth
const shortDay = (d) => fmt(d, null, { weekday: 'short', day: 'numeric', month: 'short' });
function daysBack(n) { const d = now(); d.setHours(0, 0, 0, 0); d.setDate(d.getDate() - n); return d; }
const dayTitle = (d) => `${dayOf(d) === dayOf(now()) ? 'Today · ' : dayOf(d) === dayOf(daysBack(1)) ? 'Yesterday · ' : ''}${shortDay(d)}`;

const boothOf = (s) => s.booth ?? booths.find((b) => b.id === s.booth_id) ?? { id: s.booth_id, name: s.booth_id, seq: 1 };
const boothColour = (b) => { const [c, f] = BOOTH_COLOURS[(b.seq - 1) % 8]; return `--bc:${c};--bf:${f}`; };
const badge = (b) => html`<i class="bb${b.seq > 8 ? ' ho' : ''}" style="${boothColour(b)}">${b.name.match(/^Booth (\d{1,3})\b/i)?.[1] ?? b.name.match(/^(S)ample (\d)/)?.slice(1).join('') ?? b.seq}</i>`;
const photoUrl = (s, p, size) => `${API}/${s.booth ? 'samples' : 'photos'}/${p.id}/${size}`; // only samples carry their own booth
const boothTag = (b) => html`<span class="bt">${badge(b)}<span>${b.name}</span></span>`;
const missing = (s) => Math.max(0, (s.expected ?? 0) - (s.arrived ?? 0));
const photoCount = (ss) => ss.reduce((n, s) => n + s.photos.length, 0);
function kindName(s, p) {
  if (p.kind !== 'pose') return p.kind === 'gif' ? 'GIF' : s.product === 'TwinCards' ? 'Print card' : 'Print';
  return `Pose ${p.pose}`;
}
const tile = (s, p, act, cur) => html`<button class="t${p.kind === 'sheet' && s.product === 'Postcard' ? ' pc' : ''}${cur ? ' cur' : ''}" data-act="${act}:${p.id}"${new Safe(cur ? ' aria-current="true"' : '')} aria-label="${kindName(s, p)}, ${boothOf(s).name}, ${shortDay(s.at)} ${clock(s.at)}"><img src="${photoUrl(s, p, 'thumb')}" alt="" loading="lazy">${p.kind === 'gif' ? html`<em>GIF</em>` : ''}</button>`;
const gaps = (s) => Array.from({ length: missing(s) }, () => html`<span class="t wait" title="Not uploaded yet"></span>`);

async function loadPhotos() {
  const ask = ++shots.asked;
  const r = await api('GET', '/photos' + (shots.range ? `?since=${daysBack(shots.range - 1).toISOString()}` : ''));
  if (ask !== shots.asked) return false; // a newer request is on its way
  const raw = JSON.stringify(r), changed = raw !== shots.raw;
  Object.assign(shots, { raw, sessions: r.sessions, samples: r.samples, more: r.more, at: Date.now() });
  return changed;
}

/** What the filter and the "show earlier" button let through right now. */
function visibleSessions() {
  const list = shots.sessions.filter((s) => !shots.sel.size || shots.sel.has(s.booth_id));
  const days = [...new Set(list.map((s) => dayOf(s.at)))], open = days.slice(0, shots.days);
  return { list, days: open.map((d) => list.filter((s) => dayOf(s.at) === d)), next: days[shots.days] };
}

function sessionRow(s) {
  const b = boothOf(s), w = missing(s);
  return html`<div class="sr" style="${boothColour(b)}"><div class="me"><b class="tm">${clock(s.at)}</b>${boothTag(b)}<span class="sub2">${[PRODUCTS[s.product], s.event_name].filter(Boolean).join(' · ')}</span>${w ? mark('off', `${s.arrived} of ${s.expected} uploaded`) : ''}</div>
    <div class="st">${s.photos.map((p) => tile(s, p, 'open'))}${gaps(s)}</div></div>`;
}
/** Example shoots, below the real ones and never counted with them. */
const shownSamples = () => shots.sel.size ? [] : shots.samples;

function photosPage() {
  const { list, days, next } = visibleSessions(), n = shots.sessions.length, wait = list.reduce((k, s) => k + missing(s), 0);
  const perBooth = (b) => shots.sessions.filter((s) => s.booth_id === b.id).length;
  const ordered = [...booths].sort((a, b) => a.seq - b.seq);
  const late = ordered.filter((b) => b.last_seen_at && !b.online && b.pending_uploads > 0 && (!shots.sel.size || shots.sel.has(b.id)));
  const wider = shots.range === 1 ? 7 : 0;
  const widen = html`<button class="btn" data-act="range:${wider}">Show ${RANGES[wider].toLowerCase()}</button>`;
  const focus = document.activeElement?.dataset?.act;
  main.innerHTML = html`
    <div class="top"><h1>Photos</h1><p>${list.length ? `${RANGES[shots.range]} · ${plural(list.length, 'session')} · ${plural(photoCount(list), 'photo')}${wait ? ` · ${wait} still to upload` : ''}` : 'Guest photos from every booth, newest first'}</p><span class="sp"></span>
      <label class="rg">Show <select id="range">${[1, 7, 0].map((r) => html`<option value="${r}"${new Safe(r === shots.range ? ' selected' : '')}>${RANGES[r]}</option>`)}</select></label></div>
    ${booths.length < 2 ? '' : html`<div class="fb" role="group" aria-label="Filter by booth"><button class="chip all" aria-pressed="${!shots.sel.size}" data-act="all">All booths <small>${n}</small></button>${ordered.map((b) =>
      html`<button class="chip${shots.sel.size && !shots.sel.has(b.id) ? ' un' : ''}" aria-pressed="${shots.sel.has(b.id)}" data-act="booth:${b.id}">${badge(b)}<span>${b.name}</span><small>${perBooth(b)}</small></button>`)}</div>`}
    ${late.map((b) => html`<div class="ban off">${mark('off', `${b.name} is offline`)}Last seen ${ago(b.last_seen_at)}. Photos of ${plural(b.pending_uploads, 'session')} will arrive when it is back online.</div>`)}
    ${days.map((ss) => html`<div class="pn"><h3>${dayTitle(ss[0].at)} <small>${plural(ss.length, 'session')} · ${plural(photoCount(ss), 'photo')}</small></h3>${ss.map(sessionRow)}</div>`)}
    ${next ? html`<p class="more"><button class="btn" data-act="more">Show earlier: ${shortDay(next)}</button></p>`
      : !list.length ? html`<div class="pn"><div class="none"><b>${!n && !shots.range ? 'No photos yet' : `No photos ${shots.sel.size ? 'from the booths you picked ' : ''}${{ 1: 'today', 7: 'in the last 7 days', 0: 'on the server' }[shots.range]}`}</b>${shots.range ? html`There may be older ones.<br>${widen}` : 'Photos appear here as each booth uploads them, then delete themselves when the venue’s keep-for days are up.'}</div></div>`
      : shots.range ? html`<p class="more">That is everything from ${shots.range === 1 ? 'today' : 'the last 7 days'}. ${widen}</p>`
      : html`<p class="more">${shots.more ? `Showing the newest ${plural(n, 'session')}. Older ones are still kept.` : 'That is every photo on the server. They delete themselves when the venue’s keep-for days are up.'}</p>`}
    ${shownSamples().length ? html`<div class="pn"><h3>Sample shoots <small>Invented people, to show the layout. Not counted above.</small></h3>${shownSamples().map(sessionRow)}</div>` : ''}`;
  $('#range').onchange = (e) => setRange(+e.target.value);
  if (focus) main.querySelector(`[data-act="${CSS.escape(focus)}"]`)?.focus({ preventScroll: true });
}
async function setRange(r) {
  Object.assign(shots, { range: r, days: firstDays() });
  try { await loadPhotos(); } catch (e) { toast(e.message, true); }
  if (here()[0] === 'photos') photosPage();
}
const firstDays = () => innerWidth <= 760 ? 1 : 2; // phones start with today only

main.addEventListener('click', (e) => {
  const [act, id] = e.target.closest('[data-act]')?.dataset.act.split(':') ?? [];
  if (act === 'open') return openPhoto(id);
  if (act === 'range') return setRange(+id);
  if (act === 'all') shots.sel.clear();
  else if (act === 'booth') { if (!shots.sel.delete(id)) shots.sel.add(id); if (shots.sel.size === booths.length) shots.sel.clear(); }
  else if (act === 'more') shots.days++;
  else return;
  photosPage();
});
// A photo that can't load has usually just reached its delete date.
for (const el of [main, $('#lb')]) el.addEventListener('error', (e) => { if (e.target.matches?.('.t img, .big')) e.target.parentElement.classList.add('gone'); }, true);

const lb = $('#lb');
let roll = [], at = 0; // every photo on the page, in order, and the one that is open
function openPhoto(id) {
  roll = [...visibleSessions().days.flat(), ...shownSamples()].flatMap((s) => s.photos.map((p) => ({ s, p })));
  at = Math.max(0, roll.findIndex((x) => x.p.id === id));
  drawPhoto(); lb.showModal(); $('[data-act=close]', lb).focus();
}
function drawPhoto(focus) {
  const { s, p } = roll[at], b = boothOf(s), w = missing(s), left = Math.ceil((new Date(p.delete_after) - now()) / 864e5);
  const inDays = left <= 0 ? 'within the hour' : left === 1 ? 'within a day' : `in ${left} days`;
  const here = Intl.DateTimeFormat().resolvedOptions().timeZone, venueTime = s.timezone && clock(s.at, s.timezone) !== clock(s.at) ? `${clock(s.at, s.timezone)} at the venue` : '';
  lb.setAttribute('aria-label', `${kindName(s, p)}, ${b.name}`);
  lb.innerHTML = html`<div class="lbst"><img class="big" src="${photoUrl(s, p, 'large')}" alt="${kindName(s, p)} from ${b.name}, ${shortDay(s.at)} ${clock(s.at)}">
      <button class="nv pv" data-act="prev" aria-label="Previous photo"${new Safe(at ? '' : ' disabled')}>←</button><button class="nv nx" data-act="next" aria-label="Next photo"${new Safe(at < roll.length - 1 ? '' : ' disabled')}>→</button><span class="ct">${at + 1} of ${roll.length}</span></div>
    <div class="lbsd" style="${boothColour(b)}"><div class="hdr"><h2>${kindName(s, p)}</h2><button class="btn sm" data-act="close">Close ✕</button></div>
      <dl>${[['Booth', boothTag(b)], ['Venue', s.venue_name ?? '–'], ['Taken', html`${day(s.at)}, ${clock(s.at)}<span class="sub2">${venueTime || here.replace('_', ' ')}</span>`], ['Product', PRODUCTS[s.product] ?? '–'], s.event_name && ['Event', s.event_name],
        s.booth ? ['Sample', 'Not a real shoot'] : ['Deletes', html`${left <= 3 ? mark('warn', day(p.delete_after)) : day(p.delete_after)}<span class="sub2">${inDays}</span>`]].filter(Boolean).map(([k, v]) => html`<dt>${k}</dt><dd>${v}</dd>`)}</dl>
      <h4>This session · ${plural(s.photos.length, 'photo')}</h4><div class="fs">${s.photos.map((x) => tile(s, x, 'go', x === p))}${gaps(s)}</div>
      ${w ? html`<p class="sub2">${plural(w, 'photo')} not uploaded yet.</p>` : ''}<p class="hint keys">← → move between photos. Esc closes.</p></div>`;
  if (focus) ($(`[data-act="${focus}"]:not(:disabled)`, lb) ?? $('[data-act=close]', lb)).focus();
}
function step(d, focus) { if (roll[at + d]) { at += d; drawPhoto(focus); } }
lb.addEventListener('click', (e) => {
  const act = e.target.closest('[data-act]')?.dataset.act;
  if (act === 'close' || e.target === lb) lb.close();
  else if (act === 'prev') step(-1, act);
  else if (act === 'next') step(1, act);
  else if (act?.startsWith('go:')) { at = roll.findIndex((x) => x.p.id === act.slice(3)); drawPhoto(act); }
});
lb.addEventListener('keydown', (e) => { const d = { ArrowLeft: -1, ArrowRight: 1 }[e.key]; if (d) { e.preventDefault(); step(d, d < 0 ? 'prev' : 'next'); } });
lb.addEventListener('close', () => {
  if (lb.open) return; // this event comes late: another photo may already be open
  lb.innerHTML = ''; // stops a GIF, and lets go of the photo
  if (here()[0] === 'photos') main.querySelector(`[data-act="open:${roll[at].p.id}"]`)?.focus();
});

// ---------------------------------------------------------------- phones (the admin app's keys)

async function phonesPage() {
  const at = location.hash, phones = await api('GET', '/phones');
  if (location.hash !== at) return;
  const row = (p) => html`<tr><td><b>${p.name}</b><div class="sub2">${p.device ? `${p.device.model}, Android ${p.device.androidVersion}, app ${p.device.appVersion}` : ''}</div></td>
    <td>${p.revoked_at ? mark('off', 'Cut off') : mark('ok', 'Signed in')}<div class="sub2 nw">${p.revoked_at ? day(p.revoked_at) : p.last_used_at ? `used ${ago(p.last_used_at)}` : ''}</div></td>
    <td class="r">${p.revoked_at ? '' : html`<button class="btn sm dng" data-phone="${p.id}" data-name="${p.name}">Cut off…</button>`}</td></tr>`;
  main.innerHTML = html`
    <div class="top"><h1>Phones</h1><p>Phones signed in to the Scooch Admin app</p><span class="sp"></span><button class="btn pri" id="addph">Add a phone</button></div>
    <div class="pn">${phones.length ? html`<table><tbody>${phones.map(row)}</tbody></table>` : html`<p class="empty">No phones yet. Add one to get its one-time code.</p>`}</div>
    <p class="sub2">A signed-in phone can do everything here except add or cut off phones. If one is lost, cut it off.</p>`;
  $('#addph').onclick = addPhone;
  for (const b of main.querySelectorAll('[data-phone]')) b.onclick = () => confirmDialog(`Cut off ${b.dataset.name}?`, 'It stops working straight away. To bring it back, add it again with a new code.', 'Cut it off',
    async () => { await api('POST', `/phones/${b.dataset.phone}/revoke`); toast(`${b.dataset.name} is cut off.`); await route(); });
}
const addPhone = () => formDialog('Add a phone', 'You get a one-time code to type in the Scooch Admin app.', html`<label for="ph">What to call it</label><input id="ph" name="name" required maxlength="40" placeholder="My phone">`, 'Make a code', async (f) => {
  const name = f.get('name').trim(), c = await api('POST', '/phones/code', { name });
  open(html`<h2>Sign-in code for ${name}</h2><p>Open Scooch Admin on the phone. Type this server’s address, then this code.</p><div class="adr">${/^https:/.test(status.boothServerUrl ?? '') ? status.boothServerUrl : location.origin}</div><div class="code">${c.code}</div>
    <p class="ctr">Works once. Valid until ${when(c.expiresAt)}.</p><p class="hint">${/^https:/.test(status.boothServerUrl ?? '') ? 'This address works anywhere the phone has internet.' : 'This address may only work on the server’s own network.'}</p>
    <div class="acts"><button class="btn pri" data-close>Done</button></div>`);
});

// ---------------------------------------------------------------- dialogs

function open(content) {
  dlg.innerHTML = content;
  for (const b of dlg.querySelectorAll('[data-close]')) b.onclick = () => dlg.close();
  if (!dlg.open) dlg.showModal();
}
function formDialog(title, intro, fields, button, save) {
  open(html`<h2>${title}</h2><p>${intro}</p><form>${fields}<p class="err"></p><div class="acts"><button class="btn" type="button" data-close>Cancel</button><button class="btn pri" type="submit">${button}</button></div></form>`);
  onSubmit($('form', dlg), save);
}
function confirmDialog(title, text, button, go) {
  open(html`<h2>${title}</h2><p>${text}</p><form><p class="err"></p><div class="acts"><button class="btn" type="button" data-close>Cancel</button><button class="btn dngf" type="submit">${button}</button></div></form>`);
  onSubmit($('form', dlg), async () => { await go(); dlg.close(); });
}
const confirmCut = (b) => confirmDialog(`Cut off ${b.name}?`,
  'Its key stops working straight away, so it can no longer sync. Sessions and photos already here are kept. To bring it back, make a new connection code and type it on the tablet.',
  'Cut it off', async () => { await api('POST', `/booths/${b.id}/revoke`); toast(`${b.name} is cut off.`); await refresh(); await route(); });

function confirmCode(b) {
  open(html`<h2>${b.name} is already connected</h2><p>You only need a code to connect a different tablet, or to reconnect this one. When the code is used, the tablet connected now is cut off.</p>
    <div class="acts"><button class="btn" data-close>Cancel</button><button class="btn pri" id="go">Make a code anyway</button></div>`);
  $('#go').onclick = () => codeDialog(b.id, b.name);
}

async function codeDialog(id, name) {
  let c;
  try { c = await api('POST', `/booths/${id}/enrolment-code`); } catch (e) { dlg.close(); toast(e.message, true); return; }
  const addr = status.boothServerUrl ?? location.origin;
  open(html`<h2>Connection code for ${name}</h2><p>On the tablet: tap the top-left corner 5 times, enter the staff PIN, and find <b>Server</b>. Type this address and code, then tap Connect.</p>
    <div class="adr">${addr}</div><div class="code">${c.code}</div><p class="ctr">Works once. Valid until ${when(c.expiresAt)}.</p>
    <div class="acts"><button class="btn" id="chg">Change address…</button><span class="sp"></span><button class="btn pri" data-close>Done</button></div>`);
  $('#chg').onclick = () => addressDialog();
}
function addressDialog() {
  formDialog('Address tablets use', 'The address booths type to reach this server. Use the server’s number on the venue network: names ending in .local often don’t work on Android. The code you just made still works.',
    html`<label for="u">Server address</label><input id="u" name="url" required value="${status.boothServerUrl ?? location.origin}">`, 'Save address',
    async (f) => { status.boothServerUrl = (await api('PUT', '/settings/booth-server-url', { url: f.get('url').trim() })).boothServerUrl; dlg.close(); toast('Address saved.'); foot(); });
}
function addBooth() {
  formDialog('Add a booth', 'Give it a name and a venue. You get its connection code next.', html`<label for="an">Booth name</label><input id="an" name="name" required maxlength="60" placeholder="Booth 2 · Venue name"><label for="av">Venue</label><select id="av" name="venueId">${venueOptions(venues[0]?.id)}</select>`,
    'Add booth and make code', async (f) => {
      const b = await api('POST', '/booths', { name: f.get('name').trim(), venueId: f.get('venueId') || null });
      await refresh(); location.hash = `#/booths/${b.id}`; await codeDialog(b.id, b.name);
    });
}
async function addVenue() {
  let orgs;
  try { orgs = await api('GET', '/orgs'); } catch (e) { toast(e.message, true); return; }
  formDialog('Add a venue', 'It starts with the standard prices. You can change them on its page.', html`<label for="nn">Venue name</label><input id="nn" name="name" required maxlength="60"><label for="ng">Tagline (optional)</label><input id="ng" name="tagline" maxlength="80">
    <label for="nz">Time zone</label><select id="nz" name="timezone">${ZONES.map((z) => html`<option>${z}</option>`)}</select>
    <label for="no">Organisation</label><select id="no" name="orgId">${orgs.map((o) => html`<option value="${o.id}">${o.name}</option>`)}<option value="">New organisation…</option></select>
    <label for="nw">New organisation’s name (only if you picked “New”)</label><input id="nw" name="org" maxlength="100">`, 'Add venue', async (f) => {
    let orgId = f.get('orgId');
    if (!orgId) { if (!f.get('org').trim()) throw new Error('Type the new organisation’s name.'); orgId = (await api('POST', '/orgs', { name: f.get('org').trim(), kind: 'venue' })).id; }
    const v = await api('POST', '/venues', { orgId, name: f.get('name').trim(), tagline: f.get('tagline').trim() || null, timezone: f.get('timezone') });
    dlg.close(); await refresh(); location.hash = `#/venues/${v.id}`;
  });
}
const addEvent = (v) => formDialog('Add an event', `Times are in ${v.name}’s time zone (${v.timezone}).`, html`<label for="en">Event name</label><input id="en" name="name" required maxlength="80">
  <label for="es">Starts</label><input id="es" name="from" type="datetime-local" required><label for="ee">Ends</label><input id="ee" name="to" type="datetime-local" required><label class="ck"><input type="checkbox" name="free">Free for guests (the host pays)</label>`, 'Add event', async (f) => {
  const startsAt = zoned(f.get('from'), v.timezone), endsAt = zoned(f.get('to'), v.timezone);
  if (endsAt <= startsAt) throw new Error('The event has to end after it starts.');
  await api('POST', '/events', { venueId: v.id, name: f.get('name').trim(), startsAt, endsAt, freeEvent: f.has('free') }); dlg.close(); await route();
});
const addPromo = (v) => formDialog('Add a promo code', 'Capital letters and numbers, 4 to 20 long.', html`<label for="pc">Code</label><input id="pc" name="code" required maxlength="20"><label for="pk">Gives</label><select id="pk" name="kind"><option value="free">Free session</option><option value="percent">Percent off</option><option value="cents">Dollars off</option></select>
  <label for="pv">How much off (percent or dollars)</label><input id="pv" name="value" inputmode="decimal"><label for="pw">Where</label><select id="pw" name="venueId"><option value="${v.id}">${v.name}</option><option value="">All venues</option></select>
  <label for="pm">Most uses (blank = no limit)</label><input id="pm" name="maxUses" type="number" min="1"><label for="pe">Last day (blank = never expires)</label><input id="pe" name="expires" type="date">`, 'Add code', async (f) => {
  const kind = f.get('kind'), code = f.get('code').trim().toUpperCase();
  if (!/^[A-Z0-9]{4,20}$/.test(code)) throw new Error('Use 4 to 20 letters and numbers.');
  const value = kind === 'free' ? 0 : kind === 'cents' ? cents(f.get('value')) : Number(f.get('value'));
  if (kind !== 'free' && !(value > 0 && Number.isInteger(value) && (kind === 'cents' || value <= 100))) throw new Error('Type how much off.');
  await api('POST', '/promo-codes', { venueId: f.get('venueId') || null, code, kind, value, maxUses: f.get('maxUses') ? Number(f.get('maxUses')) : null, expiresAt: f.get('expires') ? zoned(`${f.get('expires')}T23:59`, v.timezone) : null });
  dlg.close(); await route();
});

// ---------------------------------------------------------------- routing and refresh

async function refresh() {
  [status, booths, venues] = await Promise.all([api('GET', '/status'), api('GET', '/booths'), api('GET', '/venues')]);
  skew = new Date(status.time) - Date.now();
  $('#n-booths').textContent = booths.length; $('#n-venues').textContent = venues.length;
  const [bst] = backupWords(status.backup); $('#n-backup').innerHTML = bst === 'ok' ? '' : html`<b class="${bst}">!</b>`;
  foot();
}
function foot() {
  $('#foot').innerHTML = html`Server OK · ${status.version}<br>Tablets use<br><a href="#" id="addr" title="Change">${status.boothServerUrl ?? `${location.origin} (not set)`}</a>`;
  $('#addr').onclick = (e) => { e.preventDefault(); addressDialog(); };
}
const here = () => location.hash.replace(/^#\/?/, '').split('/');
async function route() {
  const [page, id] = here();
  for (const a of document.querySelectorAll('[data-nav]')) a.classList.toggle('on', a.dataset.nav === (page || 'booths'));
  try {
    if (page === 'venues') await venuesPage(id);
    else if (page === 'backups') backupsPage();
    else if (page === 'phones' && !IN_APP) await phonesPage();
    else if (page === 'photos') { shots.days = firstDays(); await loadPhotos(); if (here()[0] === 'photos') photosPage(); }
    else if (page === 'booths' && id) await boothPage(id);
    else fleetPage();
  } catch (e) { main.innerHTML = html`<div class="ban bad">${mark('bad', 'That didn’t load')}${e.message}</div>`; }
}
/** Every 15 s: update health only. Forms are never redrawn while someone may be typing. */
async function tick() {
  if (document.hidden) return;
  try {
    await refresh();
    const [page, id] = here();
    if (page === 'booths' && id) {
      const [b, beats] = await loadBooth(id);
      if (here()[1] === id && $('#live')) $('#live').innerHTML = boothLive(b, beats);
    } else if (page === 'backups') backupsPage();
    else if (page === 'phones') { if (!dlg.open) await phonesPage(); }
    else if (page === 'photos') { // once a minute, and only redrawn when something arrived or was deleted
      if (!lb.open && shots.sessions && Date.now() - shots.at > 55_000 && await loadPhotos() && here()[0] === 'photos' && !lb.open) photosPage();
    }
    else if (page !== 'venues') fleetPage();
  } catch (e) { $('#foot').innerHTML = html`<b class="bad">${e.message}</b>`; }
}
if (IN_APP) $('[data-nav=phones]').remove();
addEventListener('hashchange', () => { if (here()[0] !== 'booths') dlg.close(); lb.close(); scrollTo(0, 0); route(); });
setInterval(tick, 15_000);
document.addEventListener('visibilitychange', tick);
try { await refresh(); await route(); } catch (e) { main.innerHTML = html`<div class="ban bad">${mark('bad', 'Can’t load')}${e.message}</div>`; }

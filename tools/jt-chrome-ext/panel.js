// Bảng điều khiển: đăng nhập adh, lấy file từ tab J&T đã đăng nhập, xem trước, và chỉ nhập khi bạn xác nhận.
import { AdhClient } from './lib/adh-client.js';
import * as jt from './lib/jt-page.js';
import {
  DEFAULT_ADH_URL, JT_ORIGIN, JT_ORDERS_URL, JT_MAX_ROWS, SETTLEMENT_FILE,
  fmtVnDate, fromIsoDay, splitRange, halveRange, basename, base64ToBytes, sleep,
} from './lib/util.js';

const $ = (id) => document.getElementById(id);
let client = null;
let cancelled = false;
let pending = null; // { kind: 'orders' | 'settlement', preview }
let settle = { files: [], timer: null, watch: null, tabId: null, seen: new Set() };

function log(msg) {
  const line = `[${new Date().toLocaleTimeString('vi-VN')}] ${msg}`;
  $('log').textContent += line + '\n';
  $('log').scrollTop = $('log').scrollHeight;
}
function fail(e) {
  log(`LỖI: ${e.message}`);
  setStatus('orders-advice', e.message, true);
}
function setStatus(id, msg, bad = false) {
  $(id).textContent = msg;
  $(id).classList.toggle('bad', bad);
}
function setBusy(busy) {
  for (const id of ['orders-check', 'orders-run', 'settle-start', 'settle-upload']) $(id).disabled = busy;
  $('orders-cancel').hidden = !busy;
  // Nút xác nhận chỉ bật khi đang có bản xem trước hợp lệ và không bận việc khác.
  const valid = pending?.preview.cards.find((c) => /hợp lệ/.test(c.label))?.value ?? 0;
  $('confirm').disabled = busy || !pending || !pending.preview.canCommit || valid === 0;
}
function checkCancel() { if (cancelled) throw new Error('Đã dừng theo yêu cầu.'); }

// ---------- adh: địa chỉ và đăng nhập ----------

async function adhUrl() {
  const { adhUrl: u } = await chrome.storage.local.get('adhUrl');
  return u || DEFAULT_ADH_URL;
}

async function refreshSession() {
  client = new AdhClient(await adhUrl());
  $('adh-url').value = client.base;
  try {
    const ok = await client.isLoggedIn();
    $('login-form').hidden = ok;
    $('logged-in').hidden = !ok;
    $('work').hidden = !ok;
    setStatus('adh-status', ok ? 'Đã đăng nhập adh.' : 'Chưa đăng nhập adh.');
    if (ok) loadAdvice();
  } catch (e) {
    $('work').hidden = true;
    setStatus('adh-status', `Không nối được adh (${e.message}). Kiểm tra địa chỉ và mạng.`, true);
  }
}

$('adh-url-save').addEventListener('click', async () => {
  try {
    const u = new URL($('adh-url').value.trim());
    const origins = [`${u.origin}/*`];
    if (!(await chrome.permissions.contains({ origins })) && !(await chrome.permissions.request({ origins }))) {
      throw new Error('Bạn chưa cấp quyền truy cập địa chỉ này.');
    }
    await chrome.storage.local.set({ adhUrl: u.origin });
    log(`Đã lưu địa chỉ adh: ${u.origin}`);
    await refreshSession();
  } catch (e) { setStatus('adh-status', e.message, true); }
});

$('login-form').addEventListener('submit', async (ev) => {
  ev.preventDefault();
  try {
    await client.login($('username').value.trim(), $('password').value);
    $('password').value = '';
    log('Đã đăng nhập adh.');
    await refreshSession();
  } catch (e) {
    $('password').value = '';
    setStatus('adh-status', e.message, true);
  }
});

$('logout').addEventListener('click', async () => {
  try { await client.logout(); } catch (e) { log(`Đăng xuất: ${e.message}`); }
  pending = null;
  await refreshSession();
});

for (const tab of document.querySelectorAll('.tab')) {
  tab.addEventListener('click', () => {
    for (const t of document.querySelectorAll('.tab')) t.classList.toggle('active', t === tab);
    $('tab-orders').hidden = tab.dataset.tab !== 'orders';
    $('tab-settlement').hidden = tab.dataset.tab !== 'settlement';
    if (tab.dataset.tab === 'settlement') loadSettleAdvice();
  });
}

// ---------- tab J&T ----------

async function run(tabId, func, args = []) {
  const [r] = await chrome.scripting.executeScript({ target: { tabId }, world: 'MAIN', func, args });
  return r?.result;
}

async function waitTabComplete(tabId) {
  for (let i = 0; i < 60; i++) {
    const t = await chrome.tabs.get(tabId);
    if (t.status === 'complete') return;
    await sleep(500);
  }
}

/** Tìm tab J&T đang mở (ưu tiên trang đơn hàng); nếu chưa có thì mở trang đơn hàng. */
async function jtTab({ needOrders }) {
  const tabs = await chrome.tabs.query({ url: `${JT_ORIGIN}/*` });
  let tab = tabs.find((t) => t.url.includes('/orderTable')) ?? tabs[0];
  if (!tab) {
    log('Chưa có tab J&T, mở trang đơn hàng. Nếu thấy trang đăng nhập, hãy tự đăng nhập rồi bấm lại.');
    tab = await chrome.tabs.create({ url: JT_ORDERS_URL, active: true });
    await waitTabComplete(tab.id);
  } else if (needOrders && !tab.url.includes('/orderTable')) {
    await chrome.tabs.update(tab.id, { url: JT_ORDERS_URL });
    await waitTabComplete(tab.id);
  }
  return tab.id;
}

async function ordersPageReady(tabId) {
  for (let i = 0; i < 40; i++) {
    const s = await run(tabId, jt.jtState);
    if (s.loginPage) throw new Error('J&T đang ở trang đăng nhập. Hãy đăng nhập J&T trong tab đó (kể cả OTP) rồi bấm lại.');
    if (s.hasFilter) {
      if (s.filterLabel && !/Thời gian tạo/.test(s.filterLabel)) {
        throw new Error(`Bộ lọc ngày của J&T đang là "${s.filterLabel}", không phải "Thời gian tạo". Hãy đổi lại rồi bấm lại.`);
      }
      return s;
    }
    await sleep(750);
  }
  throw new Error('Không thấy bộ lọc ngày trên trang đơn hàng J&T (giao diện có thể đã đổi).');
}

/** Chờ J&T hiện đúng khoảng ngày và số đơn ổn định. Không tự đặt được thì nhờ bạn chọn tay. */
async function readStable(tabId, from, to) {
  const f = fmtVnDate(from); const t = fmtVnDate(to);
  const soft = Date.now() + 20000; const hard = Date.now() + 180000;
  let warned = false; let last = null;
  for (;;) {
    checkCancel();
    await sleep(800);
    const s = await run(tabId, jt.jtState);
    if (s.loginPage) throw new Error('J&T đã đưa về trang đăng nhập. Hãy đăng nhập lại rồi chạy lại.');
    const ok = s.d0 === f && s.d1 === t && s.count !== null;
    if (ok && last && last.count === s.count) return s;
    last = ok ? s : null;
    if (!warned && Date.now() > soft) {
      warned = true;
      log(`Chưa tự đặt được ngày hoặc số đơn. Hãy chọn tay "Thời gian tạo" ${f} đến ${t} rồi bấm Tìm kiếm trong tab J&T. Đang chờ tối đa 3 phút.`);
      await chrome.tabs.update(tabId, { active: true });
    }
    if (Date.now() > hard) throw new Error('Hết thời gian chờ J&T hiện kết quả tìm kiếm.');
  }
}

// ---------- tải file về ----------

function watchDownloads() {
  const items = [];
  const on = (it) => items.push(it);
  chrome.downloads.onCreated.addListener(on);
  const ours = (i) => /jtexpress\.vn/.test(i.finalUrl || i.url || '');
  return {
    items,
    ours,
    stop: () => chrome.downloads.onCreated.removeListener(on),
    /** Xóa các file J&T đã rơi xuống thư mục Tải xuống (chứa dữ liệu khách), chỉ các file do lần này tạo ra. */
    async cleanup() {
      chrome.downloads.onCreated.removeListener(on);
      await sleep(2500);
      for (const i of items.filter(ours)) {
        try { await chrome.downloads.cancel(i.id); } catch { /* đã xong */ }
        try { await chrome.downloads.removeFile(i.id); } catch { /* không còn file */ }
        try { await chrome.downloads.erase({ id: i.id }); } catch { /* bỏ qua */ }
      }
    },
  };
}

async function fetchBytes(url) {
  const r = await fetch(url, { credentials: 'include' });
  if (!r.ok) throw new Error(`Tải lại file từ J&T lỗi (mã ${r.status}).`);
  return new Uint8Array(await r.arrayBuffer());
}

async function exportOne(tabId, count, from, to) {
  await run(tabId, jt.jtInstall);
  await run(tabId, jt.jtDrain); // bỏ file cũ còn sót
  const watch = watchDownloads();
  try {
    const r = await run(tabId, jt.jtExport, [count]);
    if (!r.ok) throw new Error(`${r.reason} Dừng để tránh xuất thiếu.`);
    log(`Đã bấm "${r.label}", đang chờ file...`);
    const started = Date.now();
    const name = `jt_${fmtVnDate(from).replaceAll('/', '-')}_${fmtVnDate(to).replaceAll('/', '-')}.xlsx`;
    for (;;) {
      checkCancel();
      await sleep(700);
      const got = await run(tabId, jt.jtDrain);
      if (got.length) return { name, bytes: base64ToBytes(got[got.length - 1].b64) };
      const httpItem = Date.now() - started > 5000 ? watch.items.find((i) => /^https?:/.test(i.finalUrl || i.url)) : null;
      if (httpItem) return { name, bytes: await fetchBytes(httpItem.finalUrl || httpItem.url) };
      if (Date.now() - started > 120000) throw new Error('J&T không trả file trong 2 phút.');
    }
  } finally {
    await watch.cleanup();
  }
}

async function exportRange(tabId, from, to, files) {
  checkCancel();
  const f = fmtVnDate(from); const t = fmtVnDate(to);
  log(`J&T: lọc ${f} đến ${t}...`);
  await run(tabId, jt.jtSetDates, [f, t]);
  await sleep(300);
  await run(tabId, jt.jtSearch);
  await sleep(2500);
  const s = await readStable(tabId, from, to);
  if (s.filterLabel && !/Thời gian tạo/.test(s.filterLabel)) throw new Error(`Bộ lọc ngày đang là "${s.filterLabel}", không phải "Thời gian tạo".`);
  log(`J&T: ${f} đến ${t} có ${s.count} đơn.`);
  if (s.count === 0) return;
  if (s.count > JT_MAX_ROWS) {
    const halves = halveRange(from, to);
    if (!halves) throw new Error(`Riêng ngày ${f} đã có ${s.count} đơn, vượt ${JT_MAX_ROWS} đơn mỗi lần xuất của J&T.`);
    log(`Vượt ${JT_MAX_ROWS} đơn, chia đôi khoảng ngày.`);
    for (const h of halves) await exportRange(tabId, h.from, h.to, files);
    return;
  }
  files.push(await exportOne(tabId, s.count, from, to));
  log(`Đã lấy file ${f} đến ${t} (${files.at(-1).bytes.length} byte).`);
}

// ---------- xem trước và xác nhận ----------

function showPreview(kind, preview) {
  pending = { kind, preview };
  $('preview-cards').replaceChildren(...preview.cards.map((c) => {
    const d = document.createElement('div');
    d.className = `c${/lỗi|chưa có/i.test(c.label) && c.value > 0 ? ' warn' : ''}`;
    const b = document.createElement('b'); b.textContent = String(c.value);
    d.append(b, c.label);
    return d;
  }));
  $('preview-notices').replaceChildren(...preview.notices.filter(Boolean).map((n) => {
    const d = document.createElement('div'); d.className = 'notice'; d.textContent = n; return d;
  }));
  const valid = preview.cards.find((c) => /hợp lệ/.test(c.label))?.value ?? 0;
  $('confirm').disabled = !preview.canCommit || valid === 0;
  $('preview').hidden = false;
  // setBusy(false) ở cuối thao tác sẽ tính lại nút xác nhận theo bản xem trước này.
  $('result').hidden = true;
  $('preview').scrollIntoView({ behavior: 'smooth' });
  log(valid === 0 ? 'Không có dòng hợp lệ nào, không thể nhập.' : 'Đã xem trước. Kiểm tra số liệu rồi bấm "Xác nhận nhập vào adh".');
}

function showResult(lines) {
  $('result').replaceChildren(...lines.map((l) => { const p = document.createElement('p'); p.textContent = l; return p; }));
  $('result').hidden = false;
  $('preview').hidden = true;
  pending = null;
}

$('discard').addEventListener('click', () => {
  pending = null;
  $('confirm').disabled = true;
  $('preview').hidden = true;
  log('Đã hủy, chưa lưu gì vào adh.');
});

$('confirm').addEventListener('click', async () => {
  if (!pending) return;
  setBusy(true);
  try {
    if (pending.kind === 'orders') {
      const r = await client.commitOrders(pending.preview);
      log(`Đã nhập xong đơn hàng: ${r.url}`);
      showResult(['Đã nhập xong đơn hàng vào adh.', ...r.cards.map((c) => `${c.label}: ${c.value}`)]);
    } else {
      const msg = await client.commitSettlement(pending.preview);
      log(`Đã nhập xong đối soát. ${msg}`);
      showResult(['Đã nhập xong file đối soát.', msg]);
      settle.files = [];
      renderSettleFiles();
    }
  } catch (e) { fail(e); } finally { setBusy(false); updateSettleButtons(); }
});

// ---------- tab Đơn hàng ----------

async function loadAdvice() {
  try {
    const a = await client.jtAdvice();
    setStatus('orders-advice', a.hasData
      ? `adh gợi ý xuất: ${a.ranges.map((r) => `${fmtVnDate(r.from)} đến ${fmtVnDate(r.to)}`).join('; ')}.`
      : 'adh chưa có đơn J&T nào: hãy tự chọn khoảng ngày bắt đầu bán qua J&T ở mục bên dưới.');
  } catch (e) { setStatus('orders-advice', e.message, true); }
}

$('orders-check').addEventListener('click', async () => {
  setBusy(true);
  try {
    await loadAdvice();
    const tabs = await chrome.tabs.query({ url: `${JT_ORIGIN}/*` });
    log(tabs.length ? `Thấy ${tabs.length} tab J&T đang mở.` : 'Chưa thấy tab J&T nào; lúc chạy extension sẽ mở trang đơn hàng.');
  } catch (e) { fail(e); } finally { setBusy(false); }
});

$('orders-cancel').addEventListener('click', () => { cancelled = true; log('Đang dừng...'); });

$('orders-run').addEventListener('click', async () => {
  cancelled = false;
  pending = null;
  $('preview').hidden = true; $('result').hidden = true;
  setBusy(true);
  const files = [];
  try {
    let ranges;
    if ($('from').value) {
      const from = fromIsoDay($('from').value);
      const to = $('to').value ? fromIsoDay($('to').value) : new Date();
      ranges = splitRange(from, to);
      log(`Dùng khoảng ngày bạn chọn: ${fmtVnDate(from)} đến ${fmtVnDate(to)}.`);
    } else {
      const a = await client.jtAdvice();
      if (!a.hasData) throw new Error('adh chưa có đơn J&T nào nên chưa biết xuất từ ngày nào. Hãy tự chọn khoảng ngày ở mục "Tự chọn khoảng ngày".');
      ranges = a.ranges.flatMap((r) => splitRange(r.from, r.to));
      log(`adh gợi ý ${ranges.length} khoảng.`);
    }
    const tabId = await jtTab({ needOrders: true });
    await ordersPageReady(tabId);
    for (const r of ranges) await exportRange(tabId, r.from, r.to, files);
    if (!files.length) { log('J&T không có đơn nào trong khoảng này, không cần nhập gì.'); return; }
    log(`Tải ${files.length} file lên adh (chỉ xem trước, chưa lưu gì)...`);
    showPreview('orders', await client.uploadOrders(files));
  } catch (e) { fail(e); } finally {
    files.length = 0; // bỏ dữ liệu khách khỏi bộ nhớ
    setBusy(false);
    updateSettleButtons();
  }
});

// ---------- tab Đối soát ----------

async function loadSettleAdvice() {
  try {
    const a = await client.settlementAdvice();
    setStatus('settle-advice', a.latestEnd
      ? `adh đã có đối soát tới hết ngày ${a.latestEnd}; hãy tải các kỳ sau ngày đó.`
      : 'adh chưa có kỳ đối soát nào; hãy tải các kỳ từ ngày bắt đầu gửi hàng qua J&T.');
  } catch (e) { setStatus('settle-advice', e.message, true); }
}

function renderSettleFiles() {
  $('settle-files').replaceChildren(...settle.files.map((f) => {
    const li = document.createElement('li'); li.textContent = `${f.name} (${f.bytes.length} byte)`; return li;
  }));
}
function updateSettleButtons() {
  $('settle-upload').disabled = !settle.files.length || !!settle.timer;
  $('settle-stop').hidden = !settle.timer;
  $('settle-start').hidden = !!settle.timer;
}

function addSettleFile(name, bytes) {
  const base = basename(name);
  if (!SETTLEMENT_FILE.test(base)) { log(`Bỏ qua file tải về "${base}" (không phải file đối soát).`); return; }
  if (settle.files.some((f) => f.name === base)) return;
  settle.files.push({ name: base, bytes });
  log(`Đã nhận ${base} (${bytes.length} byte).`);
  renderSettleFiles();
}

async function pollSettle() {
  try {
    for (const g of await run(settle.tabId, jt.jtDrain)) addSettleFile(g.name, base64ToBytes(g.b64));
    for (const it of settle.watch.items) {
      if (settle.seen.has(it.id) || !/^https?:/.test(it.finalUrl || it.url)) continue;
      const [d] = await chrome.downloads.search({ id: it.id });
      if (!d || !d.filename) continue;
      settle.seen.add(it.id);
      if (SETTLEMENT_FILE.test(basename(d.filename))) addSettleFile(d.filename, await fetchBytes(d.finalUrl || d.url));
    }
  } catch (e) { log(`Nhận file: ${e.message}`); }
}

$('settle-start').addEventListener('click', async () => {
  try {
    settle.tabId = await jtTab({ needOrders: false });
    await run(settle.tabId, jt.jtInstall);
    settle.watch = watchDownloads();
    settle.seen = new Set();
    settle.timer = setInterval(pollSettle, 1500);
    log('Đang nhận file đối soát. Hãy vào J&T: Dòng tiền > Lịch sử đối soát và bấm "Tải về" ở từng kỳ.');
    await chrome.tabs.update(settle.tabId, { active: true });
  } catch (e) { fail(e); }
  updateSettleButtons();
});

$('settle-stop').addEventListener('click', async () => {
  clearInterval(settle.timer); settle.timer = null;
  await pollSettle();
  await settle.watch?.cleanup();
  log(`Đã dừng nhận file. Có ${settle.files.length} file đối soát.`);
  updateSettleButtons();
});

$('settle-upload').addEventListener('click', async () => {
  setBusy(true);
  try {
    log(`Tải ${settle.files.length} file đối soát lên adh (chỉ xem trước, chưa lưu gì)...`);
    showPreview('settlement', await client.uploadSettlement(settle.files));
  } catch (e) { fail(e); } finally { setBusy(false); updateSettleButtons(); }
});

updateSettleButtons();
refreshSession();

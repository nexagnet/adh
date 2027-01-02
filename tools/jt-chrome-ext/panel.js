// Bảng điều khiển: đăng nhập adh, lấy file từ tab J&T đã đăng nhập, xem trước, và chỉ nhập khi bạn xác nhận.
import { AdhClient } from './lib/adh-client.js';
import * as jt from './lib/jt-page.js';
import * as jtl from './lib/jt-login.js';
import * as gm from './lib/gmail.js';
import { awaitJtOutcome, waitForNewOtp } from './lib/otp-flow.js';
import {
  DEFAULT_ADH_URL, JT_ORIGIN, JT_ORDERS_URL, JT_CASHFLOW_URL, JT_MAX_ROWS, SETTLE_DEFAULT_FROM, SETTLE_BATCH_FILES, SETTLEMENT_FILE, DEFAULT_GMAIL_QUERY, DEFAULT_DAILY_TIME, gmailSearchUrl, gmailAccountState,
  fmtVnDate, fromIsoDay, toIsoDay, splitRange, splitRangeOverlap, periodsMissing, halveRange, basename, base64ToBytes, sleep, retryDelayMs, pickNewOtp, autoCommitVerdict, nextRunAt,
  JtLoggedOut, JtTabLeft, tabLeftMessage, pickNewExportRow, vnStamp, retryAfterLogout, retryTabsBusy, TabsBusy,
} from './lib/util.js';

const AUTO = new URLSearchParams(location.search).get('auto') === '1';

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
  for (const id of ['orders-check', 'orders-run', 'settle-start', 'settle-upload', 'settle-auto']) $(id).disabled = busy;
  $('orders-cancel').hidden = !busy;
  $('settle-auto-cancel').hidden = !busy;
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
    const u = $('username').value.trim(); const p = $('password').value;
    await client.login(u, p);
    if ($('remember-adh').checked) await chrome.storage.local.set({ adhUser: u, adhPass: p });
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
  try {
    const [r] = await chrome.scripting.executeScript({ target: { tabId }, world: 'MAIN', func, args });
    return r?.result;
  } catch (e) {
    if (/No tab with id/i.test(e.message)) throw new Error('Tab J&T (hoặc Gmail) đã bị đóng giữa chừng. Giữ tab mở rồi bấm lại.');
    if (/Cannot access contents of url/i.test(e.message)) throw new JtTabLeft('Tab đang làm việc đã chuyển sang một trang khác (không phải J&T hoặc Gmail) nên extension dừng, không xin thêm quyền. Đóng các tab lạ, để tab ở yên rồi chạy lại.');
    throw e;
  }
}

/** Như run(), nhưng trước mỗi lần đọc kiểm tab còn ở J&T. Tab đã sang trang khác thì dừng và nói rõ đang ở tên miền nào. */
async function runJt(tabId, func, args = []) {
  let t;
  try { t = await chrome.tabs.get(tabId); } catch { throw new Error('Tab J&T đã bị đóng giữa chừng. Giữ tab mở rồi bấm lại.'); }
  const url = t.pendingUrl || t.url || '';
  if (!url.startsWith(`${JT_ORIGIN}/`)) throw new JtTabLeft(tabLeftMessage(url));
  return run(tabId, func, args);
}

/** Mọi thao tác ĐỔI tab đi qua đây: trình duyệt đang bận (người dùng kéo tab) thì chờ rồi thử lại, không làm hỏng cả lần chạy. */
const tabs = Object.fromEntries(['create', 'update', 'reload', 'remove']
  .map((name) => [name, (...args) => retryTabsBusy(() => chrome.tabs[name](...args))]));

/** Đưa tab lên trước cho người xem. Trình duyệt bận mãi thì thôi (đã có thông báo và nhật ký), không dừng việc đang làm. */
async function showTab(tabId) {
  try { return await tabs.update(tabId, { active: true }); } catch (e) {
    if (e instanceof TabsBusy) return null;
    throw e;
  }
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
  const open = await chrome.tabs.query({ url: `${JT_ORIGIN}/*` });
  let tab = open.find((t) => t.url.includes('/orderTable')) ?? open[0];
  if (!tab) {
    log('Chưa có tab J&T, mở trang đơn hàng. Nếu thấy trang đăng nhập, hãy tự đăng nhập rồi bấm lại.');
    tab = await tabs.create({ url: JT_ORDERS_URL, active: true });
    await waitTabComplete(tab.id);
  } else if (needOrders && !tab.url.includes('/orderTable')) {
    await tabs.update(tab.id, { url: JT_ORDERS_URL });
    await waitTabComplete(tab.id);
  }
  return tab.id;
}

async function ordersPageReady(tabId) {
  for (let i = 0; i < 40; i++) {
    const s = await runJt(tabId, jt.jtState);
    if (s.loginPage) throw new JtLoggedOut('J&T đang ở trang đăng nhập. Hãy đăng nhập J&T trong tab đó (kể cả OTP) rồi bấm lại.');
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
    const s = await runJt(tabId, jt.jtState);
    if (s.loginPage) throw new JtLoggedOut('J&T đã đưa về trang đăng nhập. Hãy đăng nhập lại rồi chạy lại.');
    const ok = s.d0 === f && s.d1 === t && s.count !== null;
    if (ok && last && last.count === s.count) return s;
    last = ok ? s : null;
    if (!warned && Date.now() > soft) {
      warned = true;
      log(`Chưa tự đặt được ngày hoặc số đơn. Hãy chọn tay "Thời gian tạo" ${f} đến ${t} rồi bấm Tra cứu trong tab J&T. Đang chờ tối đa 3 phút.`);
      await showTab(tabId);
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

/**
 * Lấy file xuất đơn hàng. Từ 02/01/2027 J&T xuất theo hai bước: "Tải xuống (N)" chỉ gửi yêu cầu, file làm xong
 * hiện ở "Trung tâm tải xuống" và phải bấm "Tải về". Extension bấm đúng dòng MỚI (giờ chưa có trước khi bấm),
 * chặn việc tải thật và lấy file ngay trong trang J&T (link có chữ ký, chỉ đọc, không ghi ra nhật ký).
 */
async function exportOne(tabId, count, from, to) {
  await runJt(tabId, jt.jtInstall, [true]); // true: file bắt được không rơi xuống thư mục Tải xuống
  await runJt(tabId, jt.jtDrain); // bỏ file cũ còn sót
  const name = `jt_${fmtVnDate(from).replaceAll('/', '-')}_${fmtVnDate(to).replaceAll('/', '-')}.xlsx`;
  const centerRows = async () => (await runJt(tabId, jt.jtDownloadCenterState)).rows;
  /** Đọc bảng khi đã tải xong và hai lần đọc liền nhau giống nhau (tránh chụp "trước khi bấm" lúc bảng còn trống). */
  const settledRows = async () => {
    let last = '';
    for (let i = 0; i < 16; i++) {
      const st = await runJt(tabId, jt.jtDownloadCenterState);
      const key = JSON.stringify(st.rows.map((r) => [r.time, r.status]));
      if (st.open && !st.loading && key === last) return st.rows;
      last = key;
      await sleep(500);
    }
    return centerRows();
  };
  try {
    const opened = await runJt(tabId, jt.jtOpenDownloadCenter);
    if (!opened.ok) throw new Error(opened.reason);
    const before = new Set((await settledRows()).map((r) => r.time));
    const notBefore = vnStamp(new Date(), 3 * 60 * 1000); // dòng mới phải tạo sau lúc này (lệch đồng hồ tối đa 3 phút)
    await runJt(tabId, jt.jtCloseDownloadCenter); // ngăn mở thì che nút Tải xuống
    await sleep(600);
    const r = await runJt(tabId, jt.jtExport, [count]);
    if (!r.ok) throw new Error(`${r.reason} Dừng để tránh xuất thiếu.`);
    log(`Đã bấm "${r.label}", chờ J&T làm file ở Trung tâm tải xuống...`);
    await sleep(1500);
    const box = await runJt(tabId, jt.jtDismissExportBox);
    if (box.box) log(`J&T báo: "${box.text}" (đã bấm "${box.clicked}").`);
    const open2 = await runJt(tabId, jt.jtOpenDownloadCenter);
    if (!open2.ok) throw new Error(open2.reason);
    const started = Date.now();
    let row = null;
    for (;;) {
      checkCancel();
      row = pickNewExportRow(await centerRows(), before, notBefore);
      if (row?.status === 'failed') throw new Error(`J&T báo lỗi khi làm file xuất đơn (dòng ${row.time}). Hãy thử lại sau ít phút.`);
      if (row?.status === 'done' && row.canDownload) break;
      if (Date.now() - started > 240000) throw new Error(row ? 'J&T làm file quá 4 phút chưa xong.' : 'Không thấy dòng xuất đơn mới trong Trung tâm tải xuống.');
      await runJt(tabId, jt.jtRefreshDownloads);
      await sleep(3000);
    }
    log(`File J&T đã sẵn sàng (${row.time}), bấm "Tải về".`);
    // Trang J&T xin link file bằng một lời gọi rồi MỚI tạo thẻ a và click, nên phải giữ bộ bắt link bật suốt lúc chờ, tắt sau khi xong.
    await runJt(tabId, jt.jtArmLinks, [true]);
    const clicked = await runJt(tabId, jt.jtDownloadCenterDownload, [row.time]);
    if (!clicked) throw new Error(`Không bấm được nút "Tải về" của dòng ${row.time}.`);
    const got0 = Date.now();
    for (;;) {
      checkCancel();
      await sleep(700);
      const got = await runJt(tabId, jt.jtDrain);
      const bad = got.find((g) => g.blockedHost || g.error);
      if (bad?.blockedHost) throw new Error(`J&T đưa link file ở tên miền ${bad.blockedHost} (không phải jtexpress.vn). Extension không tự tải, dừng để bạn kiểm tra.`);
      if (bad) throw new Error(bad.error);
      const ok = got.filter((g) => g.b64);
      if (ok.length) return { name, bytes: base64ToBytes(ok[ok.length - 1].b64) };
      if (Date.now() - got0 > 60000) throw new Error('Bấm "Tải về" nhưng J&T không đưa file trong 1 phút.');
    }
  } finally {
    await runJt(tabId, jt.jtArmLinks, [false]).catch(() => {});
    await runJt(tabId, jt.jtCloseDownloadCenter).catch(() => {});
  }
}

async function exportRange(tabId, from, to, files) {
  checkCancel();
  const f = fmtVnDate(from); const t = fmtVnDate(to);
  log(`J&T: lọc ${f} đến ${t}...`);
  await runJt(tabId, jt.jtSetDates, [f, t]);
  await sleep(300);
  await runJt(tabId, jt.jtSearch);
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
      const preview = pending.preview;
      const msg = await client.commitSettlement(preview);
      log(`Đã nhập xong đối soát. ${msg}`);
      showResult(['Đã nhập xong file đối soát.', msg]);
      dropUploaded(preview);
      settleRemainderHint();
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
    const open = await chrome.tabs.query({ url: `${JT_ORIGIN}/*` });
    log(open.length ? `Thấy ${open.length} tab J&T đang mở.` : 'Chưa thấy tab J&T nào; lúc chạy extension sẽ mở trang đơn hàng.');
  } catch (e) { fail(e); } finally { setBusy(false); }
});

$('orders-cancel').addEventListener('click', () => { cancelled = true; log('Đang dừng...'); });

/** Lấy file đơn từ J&T theo khoảng adh gợi ý (hoặc khoảng tự chọn) và tải lên adh để xem trước. null nếu không có đơn. */
async function syncOrders({ ensureLogin = false, useManualRange = true } = {}) {
  const files = [];
  try {
    let ranges;
    if (useManualRange && $('from').value) {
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
    if (ensureLogin) await ensureJtLogin(tabId);
    // Phiên từ hôm trước vẫn hiện trang đơn hàng, J&T chỉ đá ra khi tra cứu: đăng nhập lại rồi làm lại khoảng đó.
    const relogin = ensureLogin ? async () => {
      log('J&T vừa đăng xuất phiên cũ, đăng nhập lại...');
      await ensureJtLogin(tabId);
    } : null;
    for (const r of ranges) {
      const done = files.length;
      await retryAfterLogout(async () => {
        files.length = done; // bỏ file dở của lần bị đá ra, tránh trùng
        await ordersPageReady(tabId);
        await exportRange(tabId, r.from, r.to, files);
      }, relogin);
    }
    if (!files.length) { log('J&T không có đơn nào trong khoảng này, không cần nhập gì.'); return null; }
    log(`Tải ${files.length} file lên adh (chỉ xem trước, chưa lưu gì)...`);
    return await client.uploadOrders(files);
  } finally {
    files.length = 0; // bỏ dữ liệu khách khỏi bộ nhớ
  }
}

$('orders-run').addEventListener('click', async () => {
  cancelled = false;
  pending = null;
  $('preview').hidden = true; $('result').hidden = true;
  setBusy(true);
  try {
    const preview = await syncOrders({ ensureLogin: !!(await loadCfg()).jtUser });
    if (preview) showPreview('orders', preview);
  } catch (e) { fail(e); } finally {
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
    await showTab(settle.tabId);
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

/** Tải lô đầu (SETTLE_BATCH_FILES file) của hàng đợi lên adh, chỉ xem trước. */
async function uploadNextSettleBatch() {
  const batch = settle.files.slice(0, SETTLE_BATCH_FILES);
  log(`Tải ${batch.length} file đối soát lên adh (chỉ xem trước, chưa lưu gì)...`);
  const preview = await client.uploadSettlement(batch);
  preview.batchNames = batch.map((f) => f.name);
  return preview;
}

/** Bỏ khỏi hàng đợi các file thuộc lô đã nhập xong. */
function dropUploaded(preview) {
  const done = new Set(preview?.batchNames ?? []);
  settle.files = settle.files.filter((f) => !done.has(f.name));
  renderSettleFiles();
}

function settleRemainderHint() {
  if (settle.files.length) log(`Còn ${settle.files.length} file chưa nhập: bấm "Tải lên và xem trước" để nhập tiếp.`);
}

$('settle-upload').addEventListener('click', async () => {
  setBusy(true);
  try {
    showPreview('settlement', await uploadNextSettleBatch());
  } catch (e) { fail(e); } finally { setBusy(false); updateSettleButtons(); }
});

// ---------- tự lấy đối soát từ J&T (dùng tab J&T đã đăng nhập; không đăng nhập hộ) ----------

const ymd = (d) => [d.getFullYear(), d.getMonth() + 1, d.getDate()];

/** J&T đòi đăng nhập, OTP hay captcha: đưa tab lên trước, báo người, DỪNG. Extension không đăng nhập hộ, không né, không giải. */
async function stopForHuman(tabId, why) {
  const tab = await tabs.update(tabId, { active: true }).catch(() => null);
  if (tab?.windowId) await chrome.windows.update(tab.windowId, { focused: true }).catch(() => {});
  notify('ADH: cần bạn xử lý J&T', why);
  throw new NeedsHuman(why);
}

/** Đưa tab J&T tới trang Dòng tiền đã đăng nhập sẵn. Gặp trang đăng nhập/OTP/captcha thì dừng. */
async function cashflowReady(tabId) {
  const tab = await chrome.tabs.get(tabId);
  if (!(tab.url || '').startsWith(JT_CASHFLOW_URL)) {
    await tabs.update(tabId, { url: JT_CASHFLOW_URL });
    await waitTabComplete(tabId);
  }
  for (let i = 0; i < 40; i++) {
    checkCancel();
    let s;
    try { s = await run(tabId, jt.jtCashState); } catch (e) {
      if (/đã bị đóng/i.test(e.message)) throw e;
      await sleep(750); continue; // tab đang chuyển trang
    }
    if (s.loginPage) await stopForHuman(tabId, 'J&T đang ở trang đăng nhập. Hãy tự đăng nhập J&T trong tab đó (kể cả OTP/captcha) rồi bấm lại.');
    if (s.hasTable && !s.loading) return;
    if (!s.hasTable) {
      const d = await run(tabId, jtl.jtDetect).catch(() => null);
      if (d && ['login', 'otp', 'captcha'].includes(d.state)) {
        await stopForHuman(tabId, `J&T đang đòi ${d.state === 'captcha' ? 'captcha' : d.state === 'otp' ? 'mã OTP' : 'đăng nhập'}. Hãy tự xử lý trong tab J&T rồi bấm lại (extension không đăng nhập hộ, không giải captcha).`);
      }
    }
    await sleep(750);
  }
  throw new NeedsHuman('Không thấy bảng "Lịch sử đối soát" trên trang Dòng tiền của J&T (giao diện có thể đã đổi, hoặc trang chưa tải xong).');
}

class TableStuck extends Error {}

/** Chờ bảng kỳ đối soát ngừng tải và đứng yên (hai lần đọc liền nhau giống nhau). Chờ tối đa khoảng 90 giây; quá thì ném TableStuck. */
async function periodTableStable(tabId) {
  await sleep(1500);
  let prev = null;
  for (let i = 0; i < 130; i++) {
    checkCancel();
    const s = await run(tabId, jt.jtCashState);
    if (s.loginPage) await stopForHuman(tabId, 'J&T đã đưa về trang đăng nhập giữa chừng. Hãy đăng nhập lại rồi bấm lại.');
    if (!s.loading && prev !== null && JSON.stringify(prev) === JSON.stringify(s.codes)) return s;
    prev = s.loading ? null : s.codes;
    await sleep(700);
  }
  throw new TableStuck('Bảng kỳ đối soát của J&T không ngừng tải.');
}

/** Tải lại trang Dòng tiền của J&T (vẫn là phiên đã đăng nhập) và cài lại bộ bắt file. */
async function reloadCashflow(tabId) {
  await tabs.update(tabId, { url: JT_CASHFLOW_URL });
  await waitTabComplete(tabId);
  await cashflowReady(tabId);
  await run(tabId, jt.jtInstall, [true]);
}

/** Một lượt tra cứu khoảng ngày: chọn chu kỳ rồi đọc mọi trang của bảng. */
async function periodCodesOnce(tabId, win) {
  const f = fmtVnDate(win.from); const t = fmtVnDate(win.to);
  const r = await run(tabId, jt.jtPickPeriodRange, [ymd(win.from), ymd(win.to)]);
  if (!r?.ok) throw new Error(`Chọn chu kỳ ${f} đến ${t} trên J&T không được: ${r?.reason ?? 'không rõ lý do'}`);
  const codes = [];
  for (let page = 0; page < 30; page++) {
    const s = await periodTableStable(tabId);
    codes.push(...s.codes);
    if (!s.hasNext) break;
    await run(tabId, jt.jtPeriodNextPage);
  }
  return codes;
}

/**
 * Các mã kỳ J&T liệt kê cho khoảng ngày này (đủ mọi trang). J&T đôi lúc tải rất chậm: nếu bảng không ngừng tải thì nghỉ rồi
 * thử lại (lần 2 chọn lại chu kỳ, lần 3 và 4 tải lại trang Dòng tiền), tối đa 4 lần; chỉ khi cả 4 lần đều hỏng mới báo lỗi.
 */
async function periodCodesIn(tabId, win) {
  const MAX = 4;
  for (let attempt = 1; ; attempt++) {
    try {
      return await periodCodesOnce(tabId, win);
    } catch (e) {
      if (e instanceof TableStuck && attempt >= MAX) {
        e.message += ' Đã thử 4 lần. Các file đã lấy được vẫn được giữ; chờ ít phút rồi bấm lại để tiếp tục từ chỗ dở.';
      }
      if (!(e instanceof TableStuck) || attempt >= MAX) throw e;
      const wait = retryDelayMs(attempt);
      log(`J&T tải chậm (lần ${attempt}/${MAX}), nghỉ ${wait / 1000} giây rồi thử lại${attempt >= 2 ? ' sau khi tải lại trang Dòng tiền' : ''}...`);
      await sleep(wait);
      checkCancel();
      if (attempt >= 2) await reloadCashflow(tabId);
    }
  }
}

/** Bấm "Tải về" của một kỳ và nhận file từ bộ bắt file (không lưu xuống đĩa). */
async function downloadPeriod(tabId, code) {
  await run(tabId, jt.jtDrain); // bỏ file còn sót của kỳ trước
  if (!(await run(tabId, jt.jtPeriodDownload, [code]))) throw new Error(`Không thấy nút Tải về của kỳ ${code} trên J&T.`);
  const started = Date.now();
  for (;;) {
    checkCancel();
    await sleep(500);
    const got = await run(tabId, jt.jtDrain);
    const hit = got.find((g) => basename(g.name) === `${code}.xlsx`); // chỉ nhận đúng file của kỳ này
    if (hit) return base64ToBytes(hit.b64);
    if (Date.now() - started > 45000) throw new Error(`J&T không trả file kỳ ${code} trong 45 giây.`);
  }
}

/**
 * Lấy các file đối soát adh còn thiếu từ J&T vào hàng đợi settle.files. Chỉ ĐỌC trên J&T (chọn khoảng, Tra cứu, Tải về).
 * Trả { found, fetched, failed } để báo người dùng.
 */
async function fetchSettlementFiles({ from, to }) {
  const advice = await client.settlementAdvice();
  const force = $('settle-force').checked;
  const have = force ? new Set() : new Set(advice.codes);
  // đã lấy được ở lần chạy trước mà chưa gửi lên adh (bảng điều khiển còn mở): không tải lại
  const queued = settle.files.map((f) => basename(f.name).replace(/\.xlsx$/i, ''));
  if (queued.length) log(`Đã có sẵn ${queued.length} file lấy từ lần chạy trước, tiếp tục từ chỗ dở, không tải lại.`);
  log(`adh đã có ${advice.codes.length} kỳ đối soát${advice.latestEnd ? ` (tới hết ngày ${advice.latestEnd})` : ''}.${force ? ' Đã tích "Nhập lại": lấy lại cả các kỳ đó (kỳ cũ được thay bằng bản mới).' : ''}`);
  const tabId = await jtTab({ needOrders: false });
  await cashflowReady(tabId);
  await run(tabId, jt.jtInstall, [true]); // file bắt được không rơi xuống thư mục Tải xuống
  const watch = watchDownloads();
  const seen = new Set();
  const failed = [];
  let found = 0; let fetched = 0;
  try {
    const wins = splitRangeOverlap(from, to);
    log(`Tra cứu ${wins.length} khoảng ngày trên J&T (mỗi khoảng tối đa 28 ngày, gối nhau 4 ngày).`);
    for (const [i, win] of wins.entries()) {
      checkCancel();
      if (i > 0) await sleep(2000); // nghỉ giữa hai lần tra cứu để J&T không bị dồn yêu cầu
      const codes = await periodCodesIn(tabId, win);
      const need = periodsMissing(codes, new Set([...have, ...seen, ...queued]));
      codes.forEach((c) => seen.add(c));
      found += need.length;
      log(`Khoảng ${i + 1}/${wins.length} (${fmtVnDate(win.from)} đến ${fmtVnDate(win.to)}): J&T có ${codes.length} kỳ, adh còn thiếu ${need.length}.`);
      for (const code of need) {
        let done = false;
        for (let attempt = 1; attempt <= 2 && !done; attempt++) {
          try {
            const bytes = await downloadPeriod(tabId, code);
            settle.files.push({ name: `${code}.xlsx`, bytes });
            fetched++;
            renderSettleFiles();
            done = true;
            await sleep(800);
          } catch (e) {
            if (e instanceof NeedsHuman || /đã dừng|đã bị đóng/i.test(e.message)) throw e;
            if (attempt < 2) {
              log(`Kỳ ${code}: ${e.message} Thử lại sau ${retryDelayMs(1) / 1000} giây...`);
              await sleep(retryDelayMs(1));
            } else {
              failed.push(code);
              log(`Bỏ qua kỳ ${code}: ${e.message}`);
            }
          }
        }
      }
    }
  } finally {
    await run(tabId, jt.jtInstall, [false]).catch(() => {});
    await watch.cleanup();
  }
  return { found, fetched, failed };
}

$('settle-auto-cancel').addEventListener('click', () => { cancelled = true; log('Đang dừng...'); });

$('settle-auto').addEventListener('click', async () => {
  cancelled = false;
  pending = null;
  $('preview').hidden = true; $('result').hidden = true;
  setBusy(true);
  try {
    const from = fromIsoDay($('settle-from').value);
    const to = $('settle-to').value ? fromIsoDay($('settle-to').value) : new Date();
    log(`Tự lấy đối soát J&T từ ${fmtVnDate(from)} đến ${fmtVnDate(to)}.`);
    const r = await fetchSettlementFiles({ from, to });
    log(`Xong phần lấy file: ${r.fetched} file mới${r.failed.length ? `, ${r.failed.length} kỳ lỗi (${r.failed.join(', ')})` : ''}.`);
    if (!settle.files.length) {
      showResult([r.found ? 'Không lấy được file nào từ J&T, xem nhật ký.' : 'adh đã có đủ các kỳ đối soát trong khoảng này, không cần nhập thêm.']);
      return;
    }
    const auto = $('settle-auto-commit').checked;
    const totals = { files: 0, upgraded: 0, recalculated: 0 };
    while (settle.files.length) {
      const preview = await uploadNextSettleBatch();
      log(`Bản xem trước: ${preview.upgraded} đơn sẽ được đổi thành Giao thành công theo đối soát.`);
      const verdict = autoCommitVerdict(preview);
      if (!auto || !verdict.ok) {
        showPreview('settlement', preview);
        if (auto) log(`Chưa tự nhập: ${verdict.reason} Hãy xem bản xem trước và xác nhận tay.`);
        return;
      }
      const msg = await client.commitSettlement(preview);
      log(`Đã tự nhập ${preview.batchNames.length} file. ${msg}`);
      totals.files += preview.batchNames.length;
      totals.upgraded += preview.upgraded;
      totals.recalculated += Number((/tính lại (\d[\d.,]*) khách/.exec(msg) ?? [])[1]?.replace(/[.,]/g, '') ?? 0);
      dropUploaded(preview);
    }
    showResult([`Đã nhập ${totals.files} file đối soát.`, `${totals.upgraded} đơn được đổi thành Giao thành công, adh tính lại ${totals.recalculated} khách.`]);
  } catch (e) { fail(e); } finally { setBusy(false); updateSettleButtons(); }
});

$('settle-from').value = SETTLE_DEFAULT_FROM;
$('settle-to').value = toIsoDay(new Date());

// ---------- cài đặt: tài khoản J&T, Gmail, lịch hằng ngày ----------

const ALARM = 'adh-daily-sync';

class NeedsHuman extends Error {}

async function loadCfg() {
  const c = await chrome.storage.local.get(['adhUser', 'adhPass', 'jtUser', 'jtPass', 'gmailQuery', 'gmailAccount', 'dailyEnabled', 'dailyTime', 'lastRun']);
  return { ...c, gmailQuery: c.gmailQuery || DEFAULT_GMAIL_QUERY, dailyTime: c.dailyTime || DEFAULT_DAILY_TIME };
}

function describeLastRun(l) {
  if (!l) return 'Chưa có lần chạy tự động nào.';
  const label = { ok: 'Thành công', attention: 'Cần bạn xem', error: 'Lỗi' }[l.status] || l.status;
  return `Lần chạy gần nhất ${new Date(l.at).toLocaleString('vi-VN')}: ${label}. ${l.message}`;
}

async function renderCfg() {
  const c = await loadCfg();
  $('jt-user').value = c.jtUser || '';
  $('jt-pass').placeholder = c.jtPass ? '(đã lưu mật khẩu; để trống để giữ nguyên)' : 'Mật khẩu J&T';
  $('gmail-query').value = c.gmailQuery;
  $('gmail-account').value = c.gmailAccount || '';
  $('daily-enabled').checked = !!c.dailyEnabled;
  $('daily-time').value = c.dailyTime;
  setStatus('auto-status', describeLastRun(c.lastRun), c.lastRun?.status === 'error');
}

async function applySchedule(enabled, time) {
  await chrome.alarms.clear(ALARM);
  if (enabled) chrome.alarms.create(ALARM, { when: nextRunAt(time), periodInMinutes: 1440 });
}

$('auto-save').addEventListener('click', async () => {
  try {
    const old = await loadCfg();
    const set = {
      jtUser: $('jt-user').value.trim(),
      gmailQuery: $('gmail-query').value.trim() || DEFAULT_GMAIL_QUERY,
      gmailAccount: $('gmail-account').value.trim(),
      dailyEnabled: $('daily-enabled').checked,
      dailyTime: $('daily-time').value || DEFAULT_DAILY_TIME,
    };
    if ($('jt-pass').value) set.jtPass = $('jt-pass').value;
    if (set.dailyEnabled) {
      if (!set.jtUser || !(set.jtPass || old.jtPass)) throw new Error('Chạy hằng ngày cần lưu tài khoản và mật khẩu J&T.');
      if (!old.adhUser || !old.adhPass) throw new Error('Chạy hằng ngày cần lưu tài khoản adh: đăng xuất adh, rồi đăng nhập lại với ô "Nhớ tài khoản" được tích.');
    }
    await applySchedule(set.dailyEnabled, set.dailyTime);
    await chrome.storage.local.set(set);
    $('jt-pass').value = '';
    await renderCfg();
    log(set.dailyEnabled ? `Đã lưu. Lịch hằng ngày lúc ${set.dailyTime} (Chrome phải đang mở).` : 'Đã lưu cài đặt. Lịch hằng ngày đang tắt.');
  } catch (e) { setStatus('auto-status', e.message, true); }
});

$('auto-clear').addEventListener('click', async () => {
  await chrome.storage.local.remove(['adhUser', 'adhPass', 'jtUser', 'jtPass', 'gmailAccount']);
  await chrome.storage.local.set({ dailyEnabled: false });
  await applySchedule(false);
  await renderCfg();
  log('Đã xóa tài khoản adh và J&T đã lưu, và tắt lịch hằng ngày.');
});

// ---------- tự đăng nhập J&T (OTP từ Gmail) ----------

async function gmailOpen(account, query) {
  const url = gmailSearchUrl(account, query);
  // Luôn mở tab Gmail riêng (không chiếm tab Gmail bạn đang dùng) và đóng lại khi xong.
  const t = await tabs.create({ url, active: false });
  await waitTabComplete(t.id);
  return { tabId: t.id, created: true };
}

/**
 * Đưa tab lên trước trong lúc đọc rồi trả lại tab đang xem. Gmail ở tab nền có khi rất lâu mới vẽ danh sách thư,
 * trong khi mã OTP của J&T chỉ sống 90 giây.
 */
async function whileVisible(tabId, work) {
  const { windowId } = await chrome.tabs.get(tabId);
  const [before] = await chrome.tabs.query({ active: true, windowId });
  await showTab(tabId); // không đưa lên trước được thì vẫn đọc ở tab nền (chậm hơn), còn hơn bỏ Gmail
  try {
    return await work();
  } finally {
    if (before && before.id !== tabId) await tabs.update(before.id, { active: true }).catch(() => {});
  }
}

/** Mở Gmail ở trang tìm thư OTP của J&T và chụp danh sách thư hiện có (TRƯỚC khi J&T gửi OTP). */
const GMAIL_NOT_SIGNED_IN = 'Gmail chưa đăng nhập trong Chrome này (Google đưa về trang đăng nhập). Hãy đăng nhập Gmail, đúng tài khoản nhận OTP của J&T và là tài khoản đầu tiên trong Chrome, rồi chạy lại.';

const gmailWrongAccount = (account) => `Không mở được hộp thư ${account} (nơi J&T gửi OTP). Hãy đăng nhập thêm tài khoản Gmail này trong trình duyệt rồi chạy lại, hoặc sửa ô "Gmail nhận OTP".`;

/** Trả 'match' khi tab đang đúng hộp thư (hoặc chưa biết email), 'unknown' khi Gmail chưa tải xong. */
async function gmailCheckSignedIn(tabId, account) {
  const t = await chrome.tabs.get(tabId);
  if (!/^https:\/\/mail\.google\.com\/mail\//.test(t.url || '')) throw new NeedsHuman(account ? gmailWrongAccount(account) : GMAIL_NOT_SIGNED_IN);
  if (!account) return 'match';
  const state = gmailAccountState(t.title, account);
  if (state === 'other') throw new NeedsHuman(gmailWrongAccount(account));
  return state;
}

async function gmailBegin(account, query) {
  const g = await gmailOpen(account, query);
  try {
    let snapshot = [];
    let state = 'unknown';
    await whileVisible(g.tabId, async () => {
      for (let i = 0; i < 20; i++) {
        await sleep(1000);
        state = await gmailCheckSignedIn(g.tabId, account);
        if (state !== 'match') continue; // chưa chắc đúng hộp thư thì chưa đọc gì
        snapshot = await run(g.tabId, gm.gmailSnapshot) ?? [];
        if (snapshot.length) break;
      }
    });
    if (state !== 'match') throw new NeedsHuman(gmailWrongAccount(account));
    return { ...g, account, query, snapshot };
  } catch (e) {
    await tabs.remove(g.tabId).catch(() => {});
    if (e instanceof NeedsHuman) throw e;
    if (/Cannot access|permission/i.test(e.message)) throw new NeedsHuman(GMAIL_NOT_SIGNED_IN);
    throw e;
  }
}

/** Nhìn tab J&T khi đang chờ OTP. Tab đang chuyển trang thì chạy script có thể lỗi tạm: coi là 'loading', không làm hỏng vòng chờ. */
async function jtDetectSafe(tabId) {
  try { return await run(tabId, jtl.jtDetect); } catch (e) {
    if (/đã bị đóng/i.test(e.message)) throw e;
    return { state: 'loading', inputs: [] };
  }
}

/**
 * Chờ thư OTP mới (tối đa 2 phút). Chỉ lấy dãy số OTP, không giữ hay ghi nội dung thư.
 * Giữa các lần tải lại Gmail luôn nhìn tab J&T: J&T đã qua bước OTP thì dừng ngay (không tải lại Gmail nữa).
 */
async function gmailWaitOtp(g, tried, jtTabId) {
  return whileVisible(g.tabId, () => waitForNewOtp({
    jtState: async () => (await jtDetectSafe(jtTabId)).state,
    reload: async () => { await tabs.reload(g.tabId); await waitTabComplete(g.tabId); },
    readNewCode: async () => {
      if (await gmailCheckSignedIn(g.tabId, g.account) !== 'match') return { ready: false };
      const r = await run(g.tabId, gm.gmailNewRows, [g.snapshot]);
      if (!r?.rowsFound) return { ready: false };
      return { ready: true, code: pickNewOtp(r.fresh, tried) };
    },
    sleep, now: Date.now, cancel: checkCancel,
  }));
}

/** J&T hiện captcha: báo người, đưa tab lên trước và CHỜ người tự trượt (tối đa 5 phút). Extension không giải captcha. */
async function waitHumanCaptcha(tabId) {
  const tab = await showTab(tabId);
  if (tab?.windowId) await chrome.windows.update(tab.windowId, { focused: true }).catch(() => {});
  log('J&T hiện captcha trượt ghép hình. Hãy tự trượt trong tab J&T; extension đang chờ tối đa 5 phút rồi tự chạy tiếp.');
  notify('ADH: cần bạn trượt captcha J&T', 'Hãy trượt ghép hình trong tab J&T; extension sẽ tự chạy tiếp.');
  const deadline = Date.now() + 5 * 60 * 1000;
  while (Date.now() < deadline) {
    checkCancel();
    await sleep(2000);
    const s = await run(tabId, jtl.jtDetect);
    if (!s.hasCaptcha || s.state === 'orders') {
      log('Captcha đã được bạn xử lý, chạy tiếp.');
      await sleep(1500);
      return;
    }
  }
  throw new NeedsHuman('Chờ quá 5 phút mà captcha J&T chưa được trượt. Hãy trượt tay rồi chạy lại.');
}

/** Đang đăng nhập J&T thì ghi nhớ email nhận OTP cho lần sau (chỉ khi ô "Gmail nhận OTP" còn trống). */
async function rememberJtEmail(tabId) {
  const { gmailAccount } = await chrome.storage.local.get('gmailAccount');
  if (gmailAccount) return;
  const email = await run(tabId, jtl.jtAccountEmail).catch(() => null);
  if (!email) return;
  await chrome.storage.local.set({ gmailAccount: email });
  $('gmail-account').value = email;
  log('Đã ghi nhớ Gmail nhận OTP theo tài khoản J&T đang đăng nhập (xem ô "Gmail nhận OTP").');
}

/** Đưa tab J&T tới trạng thái đã đăng nhập. Gặp captcha hay cần người thì ném NeedsHuman (không né, không giải). */
async function ensureJtLogin(tabId) {
  const cfg = await loadCfg();
  if (!cfg.gmailAccount) log('Chưa biết Gmail nhận OTP: sẽ tìm trong tài khoản Gmail đầu tiên. Nếu J&T gửi về hộp thư khác, điền ô "Gmail nhận OTP" rồi lưu.');
  const triedOtp = new Set();
  let gmail = null; let gmailFailed = null; let loginTried = 0; let otpTried = 0; let loading = 0; let navTried = 0;
  try {
    for (let step = 0; step < 60; step++) {
      checkCancel();
      const s = await run(tabId, jtl.jtDetect);
      if (s.state === 'orders') { await rememberJtEmail(tabId); return; }
      if (s.state === 'captcha' || (s.state === 'login' && s.hasCaptcha && loginTried > 0)) {
        await waitHumanCaptcha(tabId); // chờ bạn tự trượt; không né, không giải
        // Sau captcha J&T cần vài giây mới hiện hộp OTP: chờ, đừng bấm đăng nhập lại ngay (sẽ ra captcha mới).
        for (let i = 0; i < 10 && (await run(tabId, jtl.jtDetect)).state === 'login'; i++) {
          checkCancel();
          await sleep(1000);
        }
        continue;
      }
      if (s.state === 'login') {
        if (!cfg.jtUser || !cfg.jtPass) throw new NeedsHuman('J&T cần đăng nhập nhưng chưa lưu tài khoản J&T trong extension.');
        if (loginTried >= 3) throw new NeedsHuman('Đăng nhập J&T chưa qua sau 3 lần (có thể sai mật khẩu đã lưu). Hãy kiểm tra tài khoản J&T đã lưu.');
        // Chụp danh sách thư Gmail TRƯỚC khi đăng nhập (để nhận ra thư OTP mới). Gmail lỗi thì chỉ cảnh báo:
        // nhiều khi J&T không hỏi OTP (đã xác thực OTP trong ngày), chỉ dừng nếu J&T thật sự hỏi OTP.
        if (!gmail && !gmailFailed) {
          try { gmail = await gmailBegin(cfg.gmailAccount, cfg.gmailQuery); } catch (e) {
            gmailFailed = e;
            log(`Chưa đọc được Gmail (${e.message}). Vẫn đăng nhập J&T; chỉ cần Gmail nếu J&T hỏi OTP.`);
          }
        }
        log('Đăng nhập J&T bằng tài khoản đã lưu...');
        const r = await run(tabId, jtl.jtFillLogin, [cfg.jtUser, cfg.jtPass]);
        if (!r.ok) throw new NeedsHuman(r.reason);
        loginTried++; loading = 0;
        await sleep(4000);
        continue;
      }
      if (s.state === 'otp') {
        if (otpTried >= 2) throw new NeedsHuman('Mã OTP chưa được J&T chấp nhận sau 2 lần. Hãy xem tab J&T.');
        if (!gmail) {
          // Lần trước chỉ vì trình duyệt bận thì mở lại; lỗi thật (sai hộp thư, chưa đăng nhập) thì báo luôn.
          if (gmailFailed && !(gmailFailed instanceof TabsBusy)) throw gmailFailed;
          if (gmailFailed) log('J&T hỏi OTP, mở lại Gmail (lần trước trình duyệt đang bận).');
          gmail = await gmailBegin(cfg.gmailAccount, cfg.gmailQuery);
        }
        log(triedOtp.size
          ? 'J&T vẫn ở bước OTP sau khi đã điền mã; xem Gmail có mã mới hơn không (J&T đã qua bước này thì dừng ngay).'
          : `J&T yêu cầu OTP, đang chờ thư mã mới trong Gmail... (ô nhập trên trang: ${JSON.stringify(s.inputs)})`);
        const w = await gmailWaitOtp(gmail, triedOtp, tabId);
        if (w.moved) {
          log(`J&T đã qua bước OTP (trạng thái: ${w.moved}) sau ${Math.round(w.waitedMs / 1000)} giây, không cần đọc Gmail nữa.`);
          continue;
        }
        if (!w.code) {
          // Hết giờ chờ: nhìn lại J&T lần cuối trước khi báo lỗi, vì J&T có thể đã đăng nhập xong trong lúc chờ.
          const last = await jtDetectSafe(tabId);
          if (last.state !== 'otp') { log(`Hết giờ chờ thư nhưng J&T đã qua bước OTP (trạng thái: ${last.state}), chạy tiếp.`); continue; }
          throw new NeedsHuman(triedOtp.size
            ? `J&T vẫn hiện hộp OTP sau khi điền mã, và Gmail không có mã mới (đã tải lại Gmail ${w.reloads} lần trong ${Math.round(w.waitedMs / 1000)} giây). Hãy xem tab J&T.`
            : `Không thấy thư OTP mới trong Gmail sau ${Math.round(w.waitedMs / 1000)} giây (tải lại ${w.reloads} lần). Kiểm tra ô "Tìm thư OTP" và Gmail đã đăng nhập.`);
        }
        log(`Thấy mã OTP mới trong Gmail sau ${Math.round(w.waitedMs / 1000)} giây (tải lại Gmail ${w.reloads} lần). Điền vào J&T.`);
        triedOtp.add(w.code);
        const r = await run(tabId, jtl.jtFillOtp, [w.code]);
        if (!r.ok) throw new NeedsHuman(r.reason);
        otpTried++; loading = 0;
        // Chờ J&T xử lý mã (có khi mất vài chục giây) trước khi tính là "bị từ chối".
        const o = await awaitJtOutcome({ detect: () => jtDetectSafe(tabId), sleep, now: Date.now });
        const secs = Math.round(o.waitedMs / 1000);
        if (o.outcome === 'accepted') log(`J&T đã nhận mã OTP sau ${secs} giây (trạng thái: ${o.state}).`);
        else if (o.outcome === 'rejected') log(`J&T báo mã OTP sai hoặc hết hạn (sau ${secs} giây), sẽ tìm mã mới.`);
        else log(`J&T chưa phản hồi sau ${secs} giây kể từ lúc điền mã OTP; vẫn chờ, đồng thời xem Gmail có mã mới không.`);
        continue;
      }
      // Đăng nhập xong J&T đưa về /dashboard (không có ô ngày): đã đăng nhập nhưng chưa ở trang đơn hàng thì tự chuyển sang đó.
      if (++loading >= (navTried ? 6 : 3) && navTried < 2 && !/login|otp|captcha/i.test(s.path)) {
        navTried++; loading = 0;
        log(`Đã đăng nhập J&T (đang ở ${s.path}), chuyển sang trang đơn hàng...`);
        await tabs.update(tabId, { url: JT_ORDERS_URL });
        await sleep(3000);
        continue;
      }
      if (loading === 8) log(`Chưa nhận ra trang J&T (đường dẫn ${s.path}). Ô nhập: ${JSON.stringify(s.inputs)}; nút: ${JSON.stringify(s.buttons)}`);
      await sleep(1500);
    }
    throw new NeedsHuman('Không đăng nhập J&T xong trong thời gian chờ; hãy xem tab J&T.');
  } finally {
    if (gmail?.created) await tabs.remove(gmail.tabId).catch(() => {});
  }
}

// ---------- chế độ tự động ----------

function notify(title, message) {
  chrome.notifications.create({ type: 'basic', iconUrl: 'icons/icon128.png', title, message });
}

async function finishAuto(status, message, { closeOnOk }) {
  await chrome.storage.local.set({ lastRun: { at: Date.now(), status, message } });
  log(`${{ ok: 'XONG', attention: 'CẦN BẠN XEM', error: 'LỖI' }[status]}: ${message}`);
  notify(status === 'ok' ? 'ADH: đồng bộ J&T xong' : 'ADH: đồng bộ J&T cần bạn', message);
  await renderCfg();
  if (status === 'ok' && closeOnOk) {
    await sleep(8000);
    const me = await chrome.tabs.getCurrent();
    if (me) await tabs.remove(me.id);
  }
}

async function runAuto({ closeOnOk }) {
  cancelled = false;
  const cfg = await loadCfg();
  if (closeOnOk && cfg.lastRun?.status === 'ok' && Date.now() - cfg.lastRun.at < 6 * 3600 * 1000) {
    log('Đã đồng bộ thành công trong 6 giờ qua, bỏ qua lần chạy này.');
    return;
  }
  setBusy(true);
  log('Chế độ tự động bắt đầu.');
  try {
    if (!(await client.isLoggedIn())) {
      if (!cfg.adhUser || !cfg.adhPass) throw new NeedsHuman('Chưa lưu tài khoản adh cho chế độ tự động.');
      await client.login(cfg.adhUser, cfg.adhPass);
      log('Đã đăng nhập adh bằng tài khoản đã lưu.');
      await refreshSession();
    }
    const preview = await syncOrders({ ensureLogin: true, useManualRange: false });
    if (!preview) { await finishAuto('ok', 'J&T không có đơn mới cần nhập.', { closeOnOk }); return; }
    const verdict = autoCommitVerdict(preview);
    if (!verdict.ok) {
      showPreview('orders', preview);
      await showTab((await chrome.tabs.getCurrent()).id);
      await finishAuto('attention', `Bản xem trước chưa sạch nên chưa nhập: ${verdict.reason} Hãy xem và xác nhận tay.`, { closeOnOk });
      return;
    }
    const r = await client.commitOrders(preview);
    const summary = r.cards.map((c) => `${c.label}: ${c.value}`).join(', ');
    await finishAuto('ok', `Đã nhập đơn J&T vào adh${summary ? ` (${summary})` : ''}.`, { closeOnOk });
  } catch (e) {
    await finishAuto(e instanceof NeedsHuman ? 'attention' : 'error', e.message, { closeOnOk });
  } finally {
    setBusy(false);
    updateSettleButtons();
  }
}

$('auto-test').addEventListener('click', () => runAuto({ closeOnOk: false }));

updateSettleButtons();
renderCfg();
refreshSession().then(() => { if (AUTO) runAuto({ closeOnOk: true }); });

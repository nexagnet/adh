// Bảng điều khiển: đăng nhập adh, lấy file đơn từ tab TikTok Seller Center đã đăng nhập, bỏ cột người mua, xem trước, và chỉ nhập khi bạn xác nhận.
import { AdhClient } from './lib/adh-client.js';
import * as seller from './lib/seller-page.js';
import { readXlsx } from './lib/xlsx.js';
import {
  DEFAULT_ADH_URL, SELLER_ORIGIN, SELLER_ORDERS_URL, DEFAULT_DAILY_TIME, NeedsHuman, retryTabsBusy,
  sleep, base64ToBytes, nextRunAt, compactDay, isZip, decodeUtf8, parseCsv, toCsv, stripToNeeded, autoCommitVerdict,
} from './lib/util.js';

const AUTO = new URLSearchParams(location.search).get('auto') === '1';
const ALARM = 'adh-tiktok-daily';
const FILE_WAIT_MS = 6 * 60 * 1000;
const HUMAN_WAIT_MS = 5 * 60 * 1000;

const $ = (id) => document.getElementById(id);
let client = null;
let cancelled = false;
let pending = null; // { preview }

function log(msg) {
  const line = `[${new Date().toLocaleTimeString('vi-VN')}] ${msg}`;
  $('log').textContent += line + '\n';
  $('log').scrollTop = $('log').scrollHeight;
}
function setStatus(id, msg, bad = false) {
  $(id).textContent = msg;
  $(id).classList.toggle('bad', bad);
}
function fail(e) {
  log(`LỖI: ${e.message}`);
  setStatus('advice', e.message, true);
}
function setBusy(busy) {
  $('run').disabled = busy;
  $('auto-test').disabled = busy;
  $('cancel').hidden = !busy;
  const valid = pending?.preview.cards.find((c) => /hợp lệ/.test(c.label))?.value ?? 0;
  $('confirm').disabled = busy || !pending || !pending.preview.canCommit || valid === 0;
}
function checkCancel() { if (cancelled) throw new Error('Đã dừng theo yêu cầu.'); }
function notify(title, message) {
  chrome.notifications.create({ type: 'basic', iconUrl: 'icons/icon128.png', title, message });
}

// ---------- cài đặt đã lưu ----------

async function loadCfg() {
  const c = await chrome.storage.local.get(['adhUrl', 'adhUser', 'adhPass', 'dailyEnabled', 'dailyTime', 'autoclick', 'lastRun']);
  return { dailyTime: DEFAULT_DAILY_TIME, autoclick: true, ...c };
}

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

async function loadAdvice() {
  try {
    const recent = await client.recent();
    setStatus('advice', recent.length
      ? `Lần nhập TikTok gần nhất vào adh: ${recent[0].at}, ${recent[0].rows} dòng hàng.`
      : 'adh chưa nhập file TikTok nào.');
  } catch (e) { setStatus('advice', e.message, true); }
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

// ---------- tab TikTok Seller Center ----------

async function run(tabId, func, args = []) {
  try {
    const [r] = await chrome.scripting.executeScript({ target: { tabId }, world: 'MAIN', func, args });
    return r?.result;
  } catch (e) {
    if (/No tab with id/i.test(e.message)) throw new Error('Tab TikTok đã bị đóng giữa chừng. Giữ tab mở rồi bấm lại.');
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

/** Tìm tab Seller Center đang mở (ưu tiên trang đơn hàng); chưa có thì mở trang đơn hàng. */
async function sellerTab() {
  const tabs = await chrome.tabs.query({ url: `${SELLER_ORIGIN}/*` });
  let tab = tabs.find((t) => /^https:\/\/[^/]+\/order/.test(t.url)) ?? tabs[0];
  if (!tab) {
    log('Chưa có tab TikTok Seller Center, mở trang Đơn hàng. Nếu thấy trang đăng nhập, hãy tự đăng nhập (extension chờ bạn).');
    tab = await retryTabsBusy(() => chrome.tabs.create({ url: SELLER_ORDERS_URL, active: AUTO ? false : true }));
    await waitTabComplete(tab.id);
  }
  return tab.id;
}

async function focusTab(tabId) {
  // Đưa tab lên chỉ là tiện cho người dùng: không được làm hỏng cả lần chạy nếu Chrome đang bận (kéo thả tab).
  try {
    const tab = await retryTabsBusy(() => chrome.tabs.update(tabId, { active: true }));
    if (tab?.windowId) await retryTabsBusy(() => chrome.windows.update(tab.windowId, { focused: true })).catch(() => {});
  } catch (e) { log(`Chưa đưa được tab TikTok lên trước (${e.message}). Bạn tự bấm vào tab TikTok nhé.`); }
}

const WHY = {
  captcha: 'TikTok hiện captcha (kéo ghép hình). Hãy tự xử lý trong tab TikTok',
  login: 'TikTok đang ở trang đăng nhập. Hãy tự đăng nhập (kể cả mã xác minh) trong tab TikTok',
  verify: 'TikTok đang hỏi mã xác minh. Hãy tự nhập trong tab TikTok',
};

/** Đang cần người (đăng nhập, captcha, xác minh): đưa tab lên trước, báo, CHỜ tối đa 5 phút. Extension không đăng nhập hộ, không né, không giải. */
async function waitHuman(tabId, kind) {
  await focusTab(tabId);
  log(`${WHY[kind]}; extension chờ tối đa 5 phút rồi tự chạy tiếp.`);
  notify('ADH: cần bạn xử lý TikTok', `${WHY[kind]}; extension sẽ tự chạy tiếp.`);
  const deadline = Date.now() + HUMAN_WAIT_MS;
  while (Date.now() < deadline) {
    checkCancel();
    await sleep(2000);
    const s = await run(tabId, seller.sellerState);
    if (s.kind === 'orders') { log('Đã xử lý xong, chạy tiếp.'); await sleep(1500); return; }
  }
  throw new NeedsHuman(`Chờ quá 5 phút mà TikTok chưa xong bước cần bạn (${WHY[kind].split('.')[0].toLowerCase()}). Hãy xử lý rồi chạy lại.`);
}

/** Đưa tab tới trang Đơn hàng đã đăng nhập. */
async function sellerReady(tabId) {
  let navigated = false;
  for (let i = 0; i < 45; i++) {
    checkCancel();
    const s = await run(tabId, seller.sellerState);
    if (s.kind === 'orders') return s;
    if (WHY[s.kind]) { await waitHuman(tabId, s.kind); continue; }
    if (i === 6 && !navigated && !/\/order/.test(s.url)) {
      navigated = true;
      log(`Đang ở ${s.url}, chuyển sang trang Đơn hàng...`);
      await retryTabsBusy(() => chrome.tabs.update(tabId, { url: SELLER_ORDERS_URL }));
      await waitTabComplete(tabId);
    }
    await sleep(2000);
  }
  const s = await run(tabId, seller.sellerState);
  log(`Không nhận ra trang TikTok (${s.url}). Các nút đang thấy: ${JSON.stringify(s.buttons)}`);
  throw new NeedsHuman('Không nhận ra trang Đơn hàng của TikTok (giao diện có thể đã đổi). Mở trang Đơn hàng trong tab TikTok rồi chạy lại.');
}

// ---------- lấy file ----------

const FILE_LIKE = /\.(csv|xlsx|xls)([?&#]|$)/i;

function watchDownloads() {
  const items = [];
  const on = (it) => items.push(it);
  chrome.downloads.onCreated.addListener(on);
  const adhOrigin = client.origin;
  const ours = (i) => {
    const u = i.finalUrl || i.url || '';
    return !u.startsWith(adhOrigin) && (FILE_LIKE.test(u) || FILE_LIKE.test(i.filename || '') || /csv|spreadsheet|excel/i.test(i.mime || '') || /^https:\/\/[^/]*tiktok/i.test(u));
  };
  return {
    items,
    ours,
    /** Xóa các file đơn đã rơi xuống thư mục Tải xuống (chứa dữ liệu người mua), chỉ các file do lần này tạo ra. */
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

/** Lấy file đơn từ Seller Center: tự bấm Xuất/Tải xuống (tùy chọn) hoặc chờ bạn tự bấm; trả { name, bytes }. */
async function exportOrders(tabId, { autoclick }) {
  await run(tabId, seller.sellerInstall);
  await run(tabId, seller.sellerDrain); // bỏ file cũ còn sót
  const watch = watchDownloads();
  const startedAt = Date.now();
  try {
    if (autoclick) {
      // Hộp thoại xuất mặc định là "Đơn hàng đã lọc" theo tab đang mở (ví dụ "Chờ vận chuyển", có thể 0 đơn): chuyển sang tab "Tất cả" trước.
      const t = await run(tabId, seller.sellerClick, ['select-all-tab']);
      if (t.ok) { log(`Đã chọn thẻ "${t.label}" để xuất tất cả đơn, không chỉ đơn của tab đang mở.`); await sleep(3000); }
      else log(`Không thấy thẻ "Tất cả" (${t.reason}). Nút đang thấy: ${JSON.stringify(t.labels)}. Sẽ xuất theo tab đang mở.`);
      const o = await run(tabId, seller.sellerClick, ['open-export']);
      if (o.ok) {
        log(`Đã bấm "${o.label}" trên trang Đơn hàng.`);
        await sleep(3000);
        const scope = await run(tabId, seller.sellerExportScope);
        log(`Phạm vi xuất trong hộp thoại: ${scope.selected.length ? scope.selected.join('; ') : `(không biết lựa chọn nào đang chọn; thấy: ${scope.options?.join(' | ') || 'không có'})`}.`);
        if (scope.zero) {
          await focusTab(tabId);
          throw new NeedsHuman('Hộp thoại xuất báo 0 đơn (bộ lọc đang trống) nên TikTok sẽ không tạo file mới. Đổi sang tab "Tất cả" hoặc chọn khoảng ngày có đơn rồi chạy lại. Extension không lấy file cũ trong lịch sử xuất.');
        }
        const c = await run(tabId, seller.sellerClick, ['confirm-export']);
        if (c.ok) log(`Đã bấm "${c.label}" trong hộp thoại xuất.`);
        else log(`Chưa tự bấm được nút xác nhận (${c.reason}). Nút đang thấy: ${JSON.stringify(c.labels)}. Nếu hộp thoại đang mở, hãy tự chọn khoảng ngày và bấm Xuất; extension chờ file.`);
      } else {
        log(`Không tự bấm được nút Xuất (${o.reason}). Nút đang thấy: ${JSON.stringify(o.labels)}.`);
        if (AUTO) { await focusTab(tabId); throw new NeedsHuman('Không thấy nút Xuất trên trang Đơn hàng của TikTok (giao diện có thể đã đổi). Hãy xem tab TikTok.'); }
        log('Hãy tự bấm Xuất (và Tải xuống nếu có) trong tab TikTok; extension chờ file.');
        await focusTab(tabId);
      }
    } else {
      log('Hãy tự bấm Xuất (và Tải xuống nếu có) trong tab TikTok; extension chờ file.');
      await focusTab(tabId);
    }
    const name = `tiktok_${compactDay(new Date())}.csv`;
    let downloadClicks = 0; let lastClick = 0; let warned = false; let stray = 0;
    for (;;) {
      checkCancel();
      await sleep(1000);
      // Link tải của TikTok chỉ dùng được MỘT lần: bộ bắt trong tab TikTok tự tải nó một lần và giữ file trong bộ nhớ.
      const got = await run(tabId, seller.sellerDrain);
      if (got.files.length) {
        const f = got.files.at(-1);
        log(`TikTok đã trả file${f.name ? ` "${f.name}"` : ''} (${f.size} byte), đang đọc...`);
        return { name: f.name || name, bytes: base64ToBytes(f.b64) };
      }
      if (got.errors.length) throw new NeedsHuman(`TikTok không cho tải file xuất (${got.errors[0]}). Hãy thử lại; nếu vẫn lỗi, tải tay rồi nhập ở trang Nhập đơn TikTok của adh.`);
      // Có file rơi xuống thư mục Tải xuống mà bộ bắt không thấy: TikTok tải theo cách khác. Không lấy lại được (link một lần), chỉ xóa file.
      if (watch.items.some((i) => watch.ours(i))) stray++;
      if (stray >= 5 && !got.pending) throw new NeedsHuman('TikTok tải file theo cách extension không bắt được (file đã bị xóa khỏi thư mục Tải xuống). Hãy báo để chỉnh extension, hoặc tải tay rồi nhập ở trang Nhập đơn TikTok của adh.');
      const elapsed = Date.now() - startedAt;
      // File xuất xong hiện ở lịch xuất trong hộp thoại; chỉ bấm "Tải xuống" của dòng VỪA xuất (giờ trong tên file từ lúc bắt đầu), không bao giờ file cũ.
      if (autoclick && elapsed > 8000 && Date.now() - lastClick > 10000 && downloadClicks < 6 && !got.pending) {
        lastClick = Date.now();
        const d = await run(tabId, seller.sellerClick, ['download', startedAt]);
        if (d.ok) { downloadClicks++; log(`Đã bấm "Tải xuống" của file vừa xuất.`); }
      }
      if (AUTO && !warned && elapsed > 90000) {
        warned = true;
        await focusTab(tabId);
        notify('ADH: TikTok chưa trả file đơn', 'Hãy xem tab TikTok: có thể cần bạn chọn khoảng ngày hoặc bấm Xuất.');
      }
      if (elapsed > FILE_WAIT_MS) {
        const s = await run(tabId, seller.sellerState);
        log(`Hết thời gian chờ file. Nút đang thấy: ${JSON.stringify(s.buttons)}`);
        throw new NeedsHuman('TikTok không tạo file đơn mới trong 6 phút (bộ lọc có thể đang 0 đơn). Hãy xem tab TikTok. Extension không lấy file cũ trong lịch sử xuất.');
      }
    }
  } finally {
    await watch.cleanup();
  }
}

/** Bytes file TikTok -> CSV chỉ còn bốn cột adh cần. Không đọc được thì dừng, KHÔNG gửi file gốc cho adh. */
async function stripBuyerColumns(bytes) {
  let rows;
  try {
    rows = isZip(bytes) ? await readXlsx(bytes) : parseCsv(decodeUtf8(bytes));
  } catch (e) {
    throw new NeedsHuman(`Không đọc được file TikTok để bỏ cột người mua (${e.message}). Chưa gửi gì cho adh; hãy tải file tay rồi nhập ở trang Nhập đơn TikTok của adh.`);
  }
  const s = stripToNeeded(rows);
  log(`Đã bỏ cột người mua: chỉ giữ ${s.columns.join(', ')} (${s.rows.length - 1} dòng${s.dropped ? `, bỏ ${s.dropped} dòng chú thích` : ''}).`);
  return { csv: toCsv(s.rows), count: s.rows.length - 1 };
}

/** Lấy file, bỏ cột người mua, tải lên adh (chưa lưu gì), trả bản xem trước; null nếu file không có dòng nào. */
async function syncOrders({ autoclick }) {
  const tabId = await sellerTab();
  await sellerReady(tabId);
  let bytes = null;
  try {
    const f = await exportOrders(tabId, { autoclick });
    bytes = f.bytes;
    const { csv, count } = await stripBuyerColumns(bytes);
    if (count === 0) { log('File TikTok không có dòng đơn nào.'); return null; }
    log(`Tải ${count} dòng hàng lên adh (chỉ xem trước, chưa lưu gì)...`);
    return await client.uploadTikTok(`tiktok_${compactDay(new Date())}.csv`, csv);
  } finally {
    bytes = null; // bỏ dữ liệu người mua khỏi bộ nhớ
  }
}

// ---------- xem trước và xác nhận ----------

function showPreview(preview) {
  pending = { preview };
  $('preview-cards').replaceChildren(...preview.cards.map((c) => {
    const d = document.createElement('div');
    d.className = `c${/chưa có đơn/i.test(c.label) && c.value > 0 ? ' warn' : ''}`;
    const b = document.createElement('b'); b.textContent = String(c.value);
    d.append(b, c.label);
    return d;
  }));
  $('preview-notices').replaceChildren(...preview.notices.filter((n) => n.text).map((n) => {
    const d = document.createElement('div'); d.className = 'notice'; d.textContent = n.text; return d;
  }));
  const valid = preview.cards.find((c) => /hợp lệ/.test(c.label))?.value ?? 0;
  $('confirm').disabled = !preview.canCommit || valid === 0;
  $('preview').hidden = false;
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
    const r = await client.commitTikTok(pending.preview);
    log(`Đã nhập xong đơn TikTok: ${r.url}`);
    showResult(['Đã nhập xong đơn TikTok vào adh.', r.message || 'Vào trang Nhóm hàng của adh để gán nhóm cho sản phẩm mới.']);
  } catch (e) { fail(e); } finally { setBusy(false); }
});

$('cancel').addEventListener('click', () => { cancelled = true; log('Đang dừng...'); });

$('run').addEventListener('click', async () => {
  cancelled = false;
  pending = null;
  $('preview').hidden = true; $('result').hidden = true;
  setBusy(true);
  try {
    const preview = await syncOrders({ autoclick: $('autoclick').checked });
    if (preview) showPreview(preview);
  } catch (e) { fail(e); } finally { setBusy(false); }
});

// ---------- lịch tự động ----------

function describeLastRun(l) {
  if (!l) return 'Chưa có lần chạy tự động nào.';
  const label = { ok: 'Thành công', attention: 'Cần bạn xem', error: 'Lỗi' }[l.status] || l.status;
  return `Lần chạy gần nhất ${new Date(l.at).toLocaleString('vi-VN')}: ${label}. ${l.message}`;
}

async function renderCfg() {
  const c = await loadCfg();
  $('autoclick').checked = c.autoclick;
  $('daily-enabled').checked = !!c.dailyEnabled;
  $('daily-time').value = c.dailyTime;
  setStatus('auto-status', describeLastRun(c.lastRun), c.lastRun?.status === 'error');
}

async function applySchedule(enabled, time) {
  await chrome.alarms.clear(ALARM);
  if (enabled) chrome.alarms.create(ALARM, { when: nextRunAt(time), periodInMinutes: 1440 });
}

$('autoclick').addEventListener('change', () => chrome.storage.local.set({ autoclick: $('autoclick').checked }));

$('auto-save').addEventListener('click', async () => {
  try {
    const old = await loadCfg();
    const set = {
      autoclick: $('autoclick').checked,
      dailyEnabled: $('daily-enabled').checked,
      dailyTime: $('daily-time').value || DEFAULT_DAILY_TIME,
    };
    if (set.dailyEnabled) {
      if (!old.adhUser || !old.adhPass) throw new Error('Chạy hằng ngày cần lưu tài khoản adh: đăng xuất adh, rồi đăng nhập lại với ô "Nhớ tài khoản" được tích.');
      if (!set.autoclick) throw new Error('Chạy hằng ngày cần tích "Tự bấm nút Xuất / Tải xuống giúp tôi" (không có ai bấm tay lúc tự chạy).');
    }
    await applySchedule(set.dailyEnabled, set.dailyTime);
    await chrome.storage.local.set(set);
    await renderCfg();
    log(set.dailyEnabled ? `Đã lưu. Lịch hằng ngày lúc ${set.dailyTime} (Chrome phải đang mở).` : 'Đã lưu cài đặt. Lịch hằng ngày đang tắt.');
  } catch (e) { setStatus('auto-status', e.message, true); }
});

$('auto-clear').addEventListener('click', async () => {
  await chrome.storage.local.remove(['adhUser', 'adhPass']);
  await chrome.storage.local.set({ dailyEnabled: false });
  await applySchedule(false);
  await renderCfg();
  log('Đã xóa tài khoản adh đã lưu và tắt lịch hằng ngày.');
});

async function finishAuto(status, message, { closeOnOk }) {
  await chrome.storage.local.set({ lastRun: { at: Date.now(), status, message } });
  log(`${{ ok: 'XONG', attention: 'CẦN BẠN XEM', error: 'LỖI' }[status]}: ${message}`);
  notify(status === 'ok' ? 'ADH: đồng bộ TikTok xong' : 'ADH: đồng bộ TikTok cần bạn', message);
  await renderCfg();
  if (status === 'ok' && closeOnOk) {
    await sleep(8000);
    const me = await chrome.tabs.getCurrent();
    if (me) await chrome.tabs.remove(me.id);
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
    const preview = await syncOrders({ autoclick: true });
    if (!preview) { await finishAuto('ok', 'TikTok không có đơn nào cần nhập.', { closeOnOk }); return; }
    const verdict = autoCommitVerdict(preview);
    if (!verdict.ok) {
      showPreview(preview);
      await chrome.tabs.update((await chrome.tabs.getCurrent()).id, { active: true });
      await finishAuto('attention', `Bản xem trước chưa sạch nên chưa nhập: ${verdict.reason} Hãy xem và xác nhận tay.`, { closeOnOk });
      return;
    }
    const r = await client.commitTikTok(preview);
    const summary = preview.cards.map((c) => `${c.label}: ${c.value}`).join(', ');
    log(`Đã nhập: ${r.url}`);
    await finishAuto('ok', `Đã nhập đơn TikTok vào adh (${summary}).`, { closeOnOk });
  } catch (e) {
    await finishAuto(e instanceof NeedsHuman ? 'attention' : 'error', e.message, { closeOnOk });
  } finally {
    setBusy(false);
  }
}

$('auto-test').addEventListener('click', () => runAuto({ closeOnOk: false }));

renderCfg();
refreshSession().then(() => { if (AUTO) runAuto({ closeOnOk: true }); });

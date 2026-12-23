// Worker "adh-backup-gateway": nhận bản sao lưu của adh và hub (hộp thư chung) đã mã hóa bằng age và giám sát hằng giờ.
// Quy tắc cứng: chỉ nhận tệp đúng tên và đúng dấu hiệu age (không bao giờ nhận bản chưa mã hóa),
// không có đường đọc nội dung bản sao lưu qua mạng, bucket không công khai.
const NAME_RE = /^(adh|hub)-\d{8}-\d{6}\.sql\.gz\.age$/;
const AGE_MAGIC = 'age-encryption.org/v1';
const STATUS_KEY = 'status/last.json';

function json(obj, status = 200) {
  return new Response(JSON.stringify(obj), { status, headers: { 'content-type': 'application/json; charset=utf-8' } });
}

// So sánh thời gian không đổi để không lộ token qua độ trễ.
function safeEqual(a, b) {
  const x = new TextEncoder().encode(a);
  const y = new TextEncoder().encode(b);
  let diff = x.length ^ y.length;
  for (let i = 0; i < Math.max(x.length, y.length); i++) diff |= (x[i] ?? 0) ^ (y[i] ?? 0);
  return diff === 0;
}

function authorized(request, env) {
  if (!env.UPLOAD_TOKEN || env.UPLOAD_TOKEN.length < 24) return false;
  const h = request.headers.get('authorization') || '';
  return h.startsWith('Bearer ') && safeEqual(h.slice(7), env.UPLOAD_TOKEN);
}

export async function handleRequest(request, env) {
  const url = new URL(request.url);
  if (!authorized(request, env)) return json({ error: 'unauthorized' }, 401);

  if (request.method === 'PUT' && url.pathname.startsWith('/upload/')) {
    const name = decodeURIComponent(url.pathname.slice('/upload/'.length));
    if (!NAME_RE.test(name)) return json({ error: 'ten tep khong hop le' }, 400);
    const max = Number(env.MAX_BYTES || 52428800);
    const declared = Number(request.headers.get('content-length') || 0);
    if (!declared || declared > max) return json({ error: 'kich thuoc khong hop le' }, 413);
    const body = await request.arrayBuffer();
    if (body.byteLength === 0 || body.byteLength > max) return json({ error: 'kich thuoc khong hop le' }, 413);
    const head = new TextDecoder().decode(body.slice(0, AGE_MAGIC.length));
    if (head !== AGE_MAGIC) return json({ error: 'khong phai tep age (chua ma hoa)' }, 422);
    await env.BACKUP.put(name, body, { customMetadata: { uploadedAt: new Date().toISOString() } });
    return json({ ok: true, name, bytes: body.byteLength });
  }

  if (request.method === 'GET' && url.pathname === '/status') {
    const last = await env.BACKUP.get(STATUS_KEY);
    return json(last ? JSON.parse(await last.text()) : { note: 'chua co lan kiem tra nao' });
  }
  return json({ error: 'not found' }, 404);
}

export async function listBackups(env, project = 'adh') {
  const out = [];
  let cursor;
  do {
    const page = await env.BACKUP.list({ prefix: `${project}-`, cursor });
    for (const o of page.objects) if (NAME_RE.test(o.key)) out.push({ key: o.key, size: o.size, uploaded: new Date(o.uploaded) });
    cursor = page.truncated ? page.cursor : undefined;
  } while (cursor);
  return out.sort((a, b) => a.uploaded - b.uploaded);
}

/** Bản đầu tiên của mỗi tháng, theo ngày trong tên tệp. backups đã xếp cũ trước. */
function firstOfMonth(backups) {
  const seen = new Set();
  return backups.filter(({ key }) => {
    const month = /-(\d{6})\d{2}-/.exec(key)[1];
    if (seen.has(month)) return false;
    seen.add(month);
    return true;
  });
}

/** Gửi một cảnh báo, tối đa ba lần. Trả null khi kênh đã nhận, không thì trả lý do (không bao giờ kèm địa chỉ kênh). */
async function sendAlert(url, message, fetchFn, sleep) {
  if (!url) return 'chua dat ALERT_WEBHOOK_URL';
  let error;
  for (let attempt = 1; attempt <= 3; attempt++) {
    if (attempt > 1) await sleep(5000);
    try {
      // Không đi theo chuyển hướng: POST bị 301/302 sẽ thành GET, kênh trả 200 mà không nhận tin nào.
      const res = await fetchFn(url, {
        method: 'POST', headers: { 'content-type': 'text/plain; charset=utf-8' }, body: message, redirect: 'manual', signal: AbortSignal.timeout(10000),
      });
      await res.body?.cancel();
      if (res.ok) return null;
      error = `gui canh bao that bai: HTTP ${res.status}`;
      if (res.status !== 429 && res.status < 500) break; // cấu hình sai thì thử lại ngay cũng vô ích
    } catch {
      error = 'gui canh bao that bai: khong ket noi duoc';
    }
  }
  return error;
}

const wait = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

export async function runChecks(env, now = new Date(), fetchFn = fetch, sleep = wait) {
  const maxAgeMs = Number(env.MAX_AGE_HOURS || 30) * 3600e3;
  const problems = [];

  // Mỗi dự án kiểm riêng: bản mới của adh không được che việc hub ngừng sao lưu.
  const projects = [];
  for (const name of (env.PROJECTS || 'adh').split(',')) {
    const backups = await listBackups(env, name);
    const latest = backups.at(-1);
    if (!latest) problems.push(`Chua co ban sao luu ${name} nao tren R2.`);
    else if (now - latest.uploaded > maxAgeMs) {
      problems.push(`Ban sao luu ${name} moi nhat da ${Math.round((now - latest.uploaded) / 3600e3)} gio tuoi (${latest.key}).`);
    }
    projects.push({ name, backups, latest });
  }

  let health = 'khong kiem tra';
  if (env.HEALTH_URL) {
    try {
      const res = await fetchFn(env.HEALTH_URL, { redirect: 'manual', signal: AbortSignal.timeout(10000) });
      health = `HTTP ${res.status}`;
      if (res.status >= 500) problems.push(`adh tra ${health}.`);
    } catch (e) {
      health = 'khong ket noi duoc';
      problems.push('Khong ket noi duoc toi adh (qua han 10 giay hoac loi mang).');
    }
  }

  // Dọn bản cũ: mỗi dự án giữ ít nhất MIN_KEEP bản mới nhất, xóa bản quá RETENTION_DAYS ngày.
  // Dự án trong MONTHLY_PROJECTS còn giữ bản đầu tiên của mỗi tháng trong MONTHLY_DAYS ngày: hub tự xóa tin sau 90 ngày,
  // nên các bản tháng này là kho lưu trữ tin cũ. Hết hạn thì cũng xóa, không giữ mãi dữ liệu khách.
  const keepMin = Number(env.MIN_KEEP || 5);
  const cutoff = now - Number(env.RETENTION_DAYS || 30) * 86400e3;
  const monthlyCutoff = now - Number(env.MONTHLY_DAYS || 365) * 86400e3;
  const monthlyProjects = (env.MONTHLY_PROJECTS || '').split(',');
  const deletable = projects.flatMap(({ name, backups }) => {
    const monthly = new Set(monthlyProjects.includes(name) ? firstOfMonth(backups) : []);
    return backups.slice(0, Math.max(0, backups.length - keepMin)).filter((b) => b.uploaded < (monthly.has(b) ? monthlyCutoff : cutoff));
  });
  for (const b of deletable) await env.BACKUP.delete(b.key);

  const prevObj = await env.BACKUP.get(STATUS_KEY);
  const prev = prevObj ? JSON.parse(await prevObj.text()) : null;
  const ok = problems.length === 0;
  const status = {
    checkedAt: now.toISOString(), ok, problems, health,
    latestBackups: projects.map(({ name, latest }) => ({ project: name, key: latest?.key ?? null, size: latest?.size ?? 0, uploaded: latest?.uploaded.toISOString() ?? null })),
    backupCount: projects.reduce((n, p) => n + p.backups.length, 0) - deletable.length, deleted: deletable.map((b) => b.key),
    lastAlertAt: prev?.lastAlertAt ?? null,
  };

  // Báo khi chuyển từ ổn sang lỗi, nhắc lại sau 6 giờ nếu vẫn lỗi, và báo khi hồi phục.
  // Tin chưa tới nơi (alertPending) thì giờ sau gửi lại; chỉ tính là đã báo khi kênh nhận thật.
  const sixHours = 6 * 3600e3;
  const wasOk = prev ? prev.ok : true;
  const pending = Boolean(prev?.alertPending);
  let message = null;
  if (!ok && (wasOk || pending || !prev?.lastAlertAt || now - new Date(prev.lastAlertAt) > sixHours)) message = 'adh CANH BAO: ' + problems.join(' ');
  else if (ok && (!wasOk || pending)) message = 'adh da on tro lai.';
  if (message) {
    console.log(message);
    const error = await sendAlert(env.ALERT_WEBHOOK_URL, message, fetchFn, sleep);
    if (error) {
      status.alertError = error;
      status.alertPending = true;
      console.log(error);
    } else status.lastAlertAt = now.toISOString();
  }
  await env.BACKUP.put(STATUS_KEY, JSON.stringify(status));
  return status;
}

export default {
  fetch: (request, env) => handleRequest(request, env),
  scheduled: (_event, env, ctx) => { ctx.waitUntil(runChecks(env)); },
};

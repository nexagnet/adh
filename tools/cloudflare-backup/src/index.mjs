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

export async function runChecks(env, now = new Date(), fetchFn = fetch) {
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
  const keepMin = Number(env.MIN_KEEP || 5);
  const cutoff = now - Number(env.RETENTION_DAYS || 30) * 86400e3;
  const deletable = projects.flatMap(({ backups }) => backups.slice(0, Math.max(0, backups.length - keepMin)).filter((b) => b.uploaded < cutoff));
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
  const sixHours = 6 * 3600e3;
  const wasOk = prev ? prev.ok : true;
  let message = null;
  if (!ok && (wasOk || !prev?.lastAlertAt || now - new Date(prev.lastAlertAt) > sixHours)) message = 'adh CANH BAO: ' + problems.join(' ');
  else if (ok && !wasOk) message = 'adh da on tro lai.';
  if (message) {
    status.lastAlertAt = now.toISOString();
    if (env.ALERT_WEBHOOK_URL) {
      try { await fetchFn(env.ALERT_WEBHOOK_URL, { method: 'POST', headers: { 'content-type': 'text/plain; charset=utf-8' }, body: message }); }
      catch (e) { status.alertError = 'gui canh bao that bai'; }
    } else status.alertError = 'chua dat ALERT_WEBHOOK_URL';
    console.log(message);
  }
  await env.BACKUP.put(STATUS_KEY, JSON.stringify(status));
  return status;
}

export default {
  fetch: (request, env) => handleRequest(request, env),
  scheduled: (_event, env, ctx) => { ctx.waitUntil(runChecks(env)); },
};

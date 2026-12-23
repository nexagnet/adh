// Đẩy MỘT BẢN SAO tin chữ (khách nhắn tới, và tin chính tài khoản gửi đi) sang hộp thư chung (dự án hub), song song với đường Adh vẫn đọc. TẮT mặc định.
// Chỉ chuyển bản sao: không gửi gì cho Zalo, không đổi bộ đệm tin của Adh, không bao giờ làm hỏng việc nhận tin (mọi lỗi dừng ở đây).
// Nội dung tin, mã Zalo và khóa không vào log. Hàng chờ có trần, ghi đĩa ĐÃ MÃ HÓA để khởi động lại không mất tin.
// Gửi lại ở đây là gửi lại cho HUB (hub chống trùng theo mã tin), không phải gửi lại tin cho khách.

import { createHmac } from 'node:crypto';
import { existsSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import { encryptJson, decryptJson } from './session-store.mjs';

export const HUB_TEXT_MAX = 5000; // cùng trần 500 tin giữ hàng chờ dưới vài MB: vùng nhớ của cầu nối chỉ 80 MB
const BATCH = 50;
const RETRY_MS = [5000, 15000, 60000, 300000]; // khoảng chờ CỐ ĐỊNH, đứng ở mức cuối tới khi hub nhận lại

/** Chữ ký hub kiểm: HMAC-SHA256 của "giây" + "." + thân yêu cầu, dạng thập lục phân thường. */
export function hubSignature(secret, timestamp, body) {
  return createHmac('sha256', secret).update(`${timestamp}.`).update(body).digest('hex');
}

export class HubPusher {
  constructor({ url, secret, account, file = null, key = null, max = 500, ttlMs = 7 * 24 * 3600 * 1000, timeoutMs = 10000, retryMs = RETRY_MS, now = () => Date.now(), fetchFn = fetch, log = () => {} }) {
    this.endpoint = `${url.replace(/\/+$/, '')}/api/ingest/messages`;
    this.secret = secret;
    this.account = account;
    this.file = file && key ? file : null;
    this.key = key;
    this.max = max;
    this.ttlMs = ttlMs;
    this.timeoutMs = timeoutMs;
    this.retryMs = retryMs;
    this.now = now;
    this.fetchFn = fetchFn;
    this.log = log;
    this.items = [];
    this.failures = 0;
    this.batch = BATCH;
    this.timer = null;
    this.sending = false;
    this.lastProblem = null;
    this.load();
  }

  load() {
    if (!this.file || !existsSync(this.file)) return;
    try {
      const o = decryptJson(this.key, readFileSync(this.file, 'utf8'));
      if (Array.isArray(o?.items)) {
        this.items = o.items.filter((e) => typeof e?.id === 'string' && typeof e.uid === 'string' && typeof e.text === 'string' && Number.isFinite(e.at));
      }
    } catch {
      this.log('hàng chờ hộp thư chung hỏng: bắt đầu trống');
    }
  }

  save() {
    if (!this.file) return;
    try {
      const tmp = `${this.file}.tmp`;
      writeFileSync(tmp, encryptJson(this.key, { items: this.items }), { mode: 0o600 });
      renameSync(tmp, this.file);
    } catch {
      // không ghi được thì vẫn giữ trong bộ nhớ
    }
  }

  /** Bắt đầu gửi phần còn lại của lần chạy trước. */
  start() {
    if (this.items.length > 0) this.schedule(0);
  }

  /** Nhận bản sao một tin. Không bao giờ ném lỗi và không chờ mạng. */
  push({ id, uid, text, out = false }) {
    try {
      const at = this.now();
      this.items.push({ id: String(id), uid: String(uid), text: String(text).slice(0, HUB_TEXT_MAX), at, ...(out ? { out: true } : {}) });
      const before = this.items.length;
      this.items = this.items.filter((e) => e.at >= at - this.ttlMs);
      // Tràn thì bỏ tin gửi đi cũ nhất trước: tin khách nhắn tới quan trọng hơn.
      while (this.items.length > this.max) this.items.splice(Math.max(0, this.items.findIndex((e) => e.out)), 1);
      if (this.items.length < before) this.log(`hộp thư chung: bỏ ${before - this.items.length} tin cũ trong hàng chờ`);
      this.save();
      if (!this.timer && !this.sending) this.schedule(0);
    } catch {
      this.log('hộp thư chung: không xếp được tin vào hàng chờ');
    }
  }

  schedule(ms) {
    if (this.timer) clearTimeout(this.timer);
    this.timer = setTimeout(() => {
      this.timer = null;
      this.flush();
    }, ms);
    this.timer.unref?.();
  }

  /** Gửi một lô. Được nhận thì bỏ khỏi hàng chờ, còn lại chờ rồi thử lại theo khoảng cố định. */
  async flush() {
    if (this.sending || this.items.length === 0) return;
    this.sending = true;
    const lot = this.items.slice(0, this.batch);
    let problem = null;
    try {
      problem = await this.send(lot);
    } catch (e) {
      problem = e?.name === 'TimeoutError' ? 'TIMEOUT' : 'NETWORK';
    }
    this.sending = false;
    if (problem === 'HTTP_400' || problem === 'HTTP_413') {
      // Hub chê nội dung lô: chia nhỏ để một tin hỏng không chặn các tin khác; còn một tin mà vẫn chê thì bỏ tin đó (Adh vẫn có tin này).
      if (lot.length > 1) {
        this.batch = Math.max(1, Math.floor(lot.length / 2));
        this.schedule(0);
        return;
      }
      this.log(`hộp thư chung: bỏ một tin hub không nhận (${problem})`);
      problem = null;
    }
    if (problem) {
      const wait = this.retryMs[Math.min(this.failures, this.retryMs.length - 1)];
      this.failures += 1;
      if (problem !== this.lastProblem) this.log(`hộp thư chung: chưa đẩy được (${problem}), sẽ thử lại`);
      this.lastProblem = problem;
      this.schedule(wait);
      return;
    }
    const done = new Set(lot);
    this.items = this.items.filter((e) => !done.has(e));
    this.save();
    if (this.lastProblem) this.log('hộp thư chung: đã đẩy lại được');
    this.lastProblem = null;
    this.failures = 0;
    if (this.items.length === 0) this.batch = BATCH;
    else this.schedule(0);
  }

  /** Trả null khi hub đã nhận, ngược lại là mã lỗi ngắn (không có nội dung phản hồi). */
  async send(lot) {
    const body = JSON.stringify({
      account: { platform: 'zalo', key: this.account },
      messages: lot.map((e) => ({ externalId: e.id, [e.out ? 'to' : 'from']: { externalId: e.uid }, direction: e.out ? 'out' : 'in', kind: 'text', text: e.text, sentAt: new Date(e.at).toISOString() })),
    });
    const ts = String(Math.floor(this.now() / 1000));
    const res = await this.fetchFn(this.endpoint, {
      method: 'POST',
      headers: { 'content-type': 'application/json', 'x-hub-timestamp': ts, 'x-hub-signature': hubSignature(this.secret, ts, body) },
      body,
      redirect: 'error', // không theo chuyển hướng: nội dung tin chỉ đi tới đúng địa chỉ đã khai báo
      signal: AbortSignal.timeout(this.timeoutMs),
    });
    await res.body?.cancel?.();
    return res.status === 200 ? null : `HTTP_${res.status}`;
  }

  stop() {
    if (this.timer) clearTimeout(this.timer);
    this.timer = null;
  }
}

// Người bấm "Đồng bộ tin cũ" ở trang hộp thư (hub); bộ nối tự hỏi hub theo nhịp CỐ ĐỊNH (hub không gọi vào bộ nối) rồi chạy MỘT lần đồng bộ.
// Lỗi thì báo hub và dừng, không tự chạy lại. Không đụng cầu dao, hạn mức hay việc gửi tin.
import { existsSync, readFileSync } from 'node:fs';
import { HUB_TEXT_MAX, hubSignature } from './hub-push.mjs';
import { PhoneSyncError, syncFromPhone } from './phone-sync.mjs';
import { loadZproto } from './zproto.mjs';

const POLL_MS = 20000;
const LOT = 50;
const RETRY_MS = [2000, 10000, 30000];
const DAY_MS = 24 * 3600 * 1000;
const MAX_DAYS = 90;

export class PhoneSyncRunner {
  constructor({ url, secret, account, bridge, wasmFile, now = () => Date.now(), fetchFn = fetch, retryMs = RETRY_MS, load = loadZproto, sync = syncFromPhone, log = () => {} }) {
    Object.assign(this, { secret, account, bridge, wasmFile, now, fetchFn, retryMs, load, sync, log });
    this.base = `${url.replace(/\/+$/, '')}/api/ingest`;
    this.running = false;
    this.timer = null;
  }

  start() {
    this.timer = setInterval(() => this.tick(), POLL_MS);
    this.timer.unref?.();
  }

  stop() {
    clearInterval(this.timer);
  }

  async post(path, payload) {
    const body = JSON.stringify({ account: { platform: 'zalo', key: this.account }, ...payload });
    const ts = String(Math.floor(this.now() / 1000));
    return this.fetchFn(`${this.base}/${path}`, {
      method: 'POST',
      headers: { 'content-type': 'application/json', 'x-hub-timestamp': ts, 'x-hub-signature': hubSignature(this.secret, ts, body) },
      body,
      redirect: 'error',
      signal: AbortSignal.timeout(10000),
    });
  }

  /** Gửi tới khi hub nhận, thử lại vài lần theo khoảng cố định (hub chống trùng theo mã tin). */
  async deliver(path, payload) {
    for (let i = 0; ; i++) {
      let status = 0;
      try {
        const res = await this.post(path, payload);
        await res.body?.cancel?.();
        status = res.status;
      } catch {
        // đứt mạng: như một lần chưa nhận
      }
      if (status === 200) return;
      if ((status >= 400 && status < 500) || i >= this.retryMs.length) throw new PhoneSyncError('HUB_KHONG_NHAN');
      await new Promise((r) => setTimeout(r, this.retryMs[i]));
    }
  }

  /** Một nhịp hỏi hub. Không bao giờ ném lỗi. Bộ nối chưa nghe được Zalo thì không nhận việc. */
  async tick() {
    if (this.running || !this.bridge.canPhoneSync()) return;
    this.running = true;
    try {
      const res = await this.post('phone-sync/next', {});
      if (res.status === 200) await this.run(await res.json());
      else await res.body?.cancel?.();
    } catch {
      // hub chưa trả lời: nhịp sau hỏi lại
    } finally {
      this.running = false;
    }
  }

  async run(job) {
    if (!Number.isSafeInteger(job?.id)) return;
    let last = null;
    let received = 0;
    let channel = null;
    const report = (o) => this.deliver('phone-sync/status', { id: job.id, received, ...o });
    this.log('đồng bộ tin cũ: bắt đầu');
    try {
      if (!existsSync(this.wasmFile)) throw new PhoneSyncError('THIEU_THU_VIEN');
      const zproto = await this.load(readFileSync(this.wasmFile));
      const to = this.now();
      const from = to - Math.min(Math.max(1, Number(job.days) || 1), MAX_DAYS) * DAY_MS;
      const source = this.bridge.openPhoneSync();
      channel = source.channel;
      const out = await this.sync({
        channel, zproto, from, to,
        toUids: source.toUids,
        allowed: (uid) => this.bridge.invited(uid),
        onStatus: (status) => {
          if (status === last) return;
          last = status;
          report({ status }).catch(() => {}); // chỉ để hiện trên trang: hub lỡ một lần cũng không sao
        },
        onMessages: async (messages) => {
          for (let i = 0; i < messages.length; i += LOT) {
            const lot = messages.slice(i, i + LOT);
            await this.deliver('messages', {
              history: true,
              messages: lot.map((m) => ({ externalId: m.id, ...(m.own ? { to: { externalId: m.uid }, direction: 'out' } : { from: { externalId: m.uid }, direction: 'in' }), kind: 'text', text: m.text.slice(0, HUB_TEXT_MAX), sentAt: new Date(m.at).toISOString() })),
            });
            received += lot.length;
          }
        },
      });
      await report({ status: 'done', chats: out.chats });
      this.log(`đồng bộ tin cũ: xong, ${out.chats} cuộc trò chuyện, ${out.messages} tin`);
    } catch (e) {
      const code = e instanceof PhoneSyncError ? e.code : 'LOI_LA';
      this.log(`đồng bộ tin cũ: dừng (${code})`);
      await report({ status: 'failed', error: code }).catch(() => {});
    } finally {
      channel?.close();
    }
  }
}

// Đồng bộ tin nhắn RIÊNG cũ từ điện thoại sang hộp thư chung (23/12/2026, chủ dự án yêu cầu "làm đồng bộ từ điện thoại"). TẮT mặc định.
// Làm đúng việc Zalo Web làm khi bấm "Đồng bộ tin nhắn": gửi yêu cầu qua kết nối nghe đang sống, NGƯỜI giữ điện thoại phải bấm "Đồng bộ ngay",
// điện thoại tải lên các gói tin đã mã hóa, bộ nối tải về và giải mã. CHỈ ĐỌC: không gửi tin cho ai, không đăng nhập thêm.
// Zalo từ chối (ví dụ vì địa chỉ máy chủ ở nước ngoài) thì báo lỗi và dừng: KHÔNG proxy, KHÔNG đổi địa chỉ, KHÔNG tự thử lại.
// Chỉ xin tin của người mà chính bộ nối đã mời; không ghi nội dung, mã Zalo hay khóa vào log hoặc đĩa.
// Giao thức chuyển từ ChatbotX (https://github.com/ChatbotXIO/ChatbotX, integrations/zalo-personal, giấy phép MIT,
// Copyright (c) 2024-present AhaChat LLC).

import { randomBytes, webcrypto } from 'node:crypto';
import zlib from 'node:zlib';

const CMD = Object.freeze({ request: 590, dispose: 591, wakeUp: 592 });
const CONTROL_CMD = 601;
const REPLY_CMDS = new Set(Object.values(CMD));
const MOBILE = 0; // điện thoại, nơi nhận yêu cầu
const NO_LIMIT = 2_147_483_647;
const DISPOSE = Object.freeze({ cancel: 0, success: 1, error: 2 });
const BATCH_KEYED = 2; // gói đầu của mỗi phiên, mang khóa
const BATCH_MESSAGE = 1;
const STATUS_ERROR = { 6: 'TU_CHOI', 7: 'TU_CHOI', 8: 'DIEN_THOAI_BAN', 9: 'DIEN_THOAI_HET_CHO', 10: 'DIEN_THOAI_DANG_XUAT' };
export const CHATS_PER_REQUEST = 30; // trần của chính Zalo Web
// Vùng nhớ của cầu nối nhỏ (container 160 MB) và cầu nối còn việc gửi tin: gói quá lớn thì dừng đồng bộ, không để cả cầu nối sập.
const MAX_FILE = 12 * 1024 * 1024;
const MAX_CHUNK = 24 * 1024 * 1024;
export const TIMEOUTS = Object.freeze({ confirmMs: 5 * 60 * 1000, batchMs: 60 * 1000, idleMs: 3 * 60 * 1000 });

export class PhoneSyncError extends Error {
  constructor(code) {
    super(code);
    this.name = 'PhoneSyncError';
    this.code = code;
  }
}

const isObj = (v) => typeof v === 'object' && v !== null && !Array.isArray(v);
const maybeJson = (v) => {
  if (typeof v !== 'string') return v;
  try {
    return JSON.parse(v);
  } catch {
    return v;
  }
};

// ---------- đọc khung tin của kết nối nghe ----------

/** Giải mã phần dữ liệu một khung (thư viện zca-js không xuất hàm này ra ngoài). */
export async function decodeFrame(parsed, cipherKey) {
  if (typeof parsed?.data !== 'string' || ![0, 1, 2, 3].includes(parsed.encrypt)) throw new Error('khung lạ');
  if (parsed.encrypt === 0) return JSON.parse(parsed.data);
  let buf = Buffer.from(parsed.encrypt === 1 ? parsed.data : decodeURIComponent(parsed.data), 'base64');
  if (parsed.encrypt !== 1) {
    if (!cipherKey || buf.length < 48) throw new Error('thiếu khóa');
    const key = await webcrypto.subtle.importKey('raw', Buffer.from(cipherKey, 'base64'), 'AES-GCM', false, ['decrypt']);
    buf = Buffer.from(await webcrypto.subtle.decrypt({ name: 'AES-GCM', iv: buf.subarray(0, 16), tagLength: 128, additionalData: buf.subarray(16, 32) }, key, buf.subarray(32)));
  }
  return JSON.parse((parsed.encrypt === 3 ? buf : zlib.unzipSync(buf, { maxOutputLength: MAX_CHUNK })).toString('utf8'));
}

/** Các lớp "data" lồng nhau của một câu trả lời, ngoài cùng trước. */
function layers(decoded) {
  const out = [];
  let cur = maybeJson(decoded);
  for (let i = 0; i < 4 && isObj(cur); i++) {
    out.push(cur);
    cur = maybeJson(cur.data);
  }
  return out;
}

/**
 * Kênh đồng bộ trên MỘT kết nối nghe đang sống: gửi lệnh đồng bộ, ghép câu trả lời, chuyển sự kiện của điện thoại. Kết nối đứt thì hủy.
 * Chỉ đọc đúng các khung của việc đồng bộ, khung khác bỏ qua.
 */
export function openChannel(listener) {
  const ws = listener?.ws;
  if (!ws) throw new PhoneSyncError('MAT_KET_NOI');
  const pending = new Map();
  let onEvent = () => {};
  let onClosed = () => {};
  let closed = false;
  let seq = 0;

  const onFrame = async (ev) => {
    const data = ev?.data;
    if (!Buffer.isBuffer(data) || data.length <= 4 || data[0] !== 1) return;
    const cmd = data.readUInt16LE(1);
    const control = cmd === CONTROL_CMD && data[3] === 0;
    if (!control && !REPLY_CMDS.has(cmd)) return;
    let ls;
    try {
      ls = layers(await decodeFrame(JSON.parse(data.subarray(4).toString('utf8')), listener.cipherKey));
    } catch {
      return; // khung không đọc được: phiên sẽ tự hết hạn chờ
    }
    if (closed) return;
    if (control) {
      const controls = ls.find((l) => Array.isArray(l.controls))?.controls ?? [];
      for (const c of controls) {
        if (c?.content?.act_type !== 'transfer_sync2') continue;
        const d = maybeJson(c.content.data);
        onEvent(String(c.content.act ?? ''), isObj(d) ? d : {});
      }
      return;
    }
    const reqId = ls.map((l) => l.reqId).find((v) => typeof v === 'string');
    const same = [...pending].filter(([, p]) => p.cmd === cmd);
    const key = pending.has(reqId) ? reqId : same.length === 1 ? same[0][0] : null;
    if (key === null) return;
    const p = pending.get(key);
    pending.delete(key);
    clearTimeout(p.timer);
    p.resolve(ls.map((l) => Number(l.error_code)).find((c) => Number.isInteger(c) && c !== 0) ?? 0); // lỗi có thể nằm ở lớp trong
  };
  const close = () => {
    if (closed) return;
    closed = true;
    ws.removeEventListener('message', onFrame);
    ws.removeEventListener('close', close);
    for (const p of pending.values()) {
      clearTimeout(p.timer);
      p.reject(new PhoneSyncError('MAT_KET_NOI'));
    }
    pending.clear();
    onClosed();
  };
  ws.addEventListener('message', onFrame);
  ws.addEventListener('close', close);

  return {
    /** Trả mã lỗi của Zalo (0 là nhận). Chỗ DUY NHẤT gửi lệnh qua kết nối nghe, chỉ ba lệnh đồng bộ ở trên. */
    request(cmd, data, timeoutMs) {
      return new Promise((resolve, reject) => {
        if (closed || !REPLY_CMDS.has(cmd)) {
          reject(new PhoneSyncError('MAT_KET_NOI'));
          return;
        }
        const reqId = `adh_${cmd}_${Date.now()}_${++seq}`;
        const timer = setTimeout(() => {
          pending.delete(reqId);
          reject(new PhoneSyncError('ZALO_KHONG_TRA_LOI'));
        }, timeoutMs);
        pending.set(reqId, { cmd, resolve, reject, timer });
        try {
          listener.sendWs({ version: 1, cmd, subCmd: 0, data: { ...data, reqId } }, false);
        } catch {
          pending.delete(reqId);
          clearTimeout(timer);
          reject(new PhoneSyncError('MAT_KET_NOI'));
        }
      });
    },
    set onEvent(fn) {
      onEvent = fn;
    },
    set onClosed(fn) {
      onClosed = fn;
    },
    get closed() {
      return closed;
    },
    close,
  };
}

// ---------- tải và giải mã gói tin ----------

/** Gói chỉ được tải từ máy chủ tệp của Zalo, https, không theo chuyển hướng, có trần dung lượng. */
export async function downloadBatch(url, fetchFn = fetch, log = () => {}) {
  let u;
  try {
    u = new URL(url);
  } catch {
    throw new PhoneSyncError('GOI_TIN_LOI');
  }
  if (u.protocol !== 'https:' || u.port !== '' || u.username || !/(^|\.)(zadn\.vn|zdn\.vn|zalo\.me|zaloapp\.com|dlfl\.vn|dlmd\.me)$/.test(u.hostname)) {
    log(`đồng bộ tin cũ: máy chủ tệp lạ ${u.hostname.split('.').slice(-2).join('.')}`);
    throw new PhoneSyncError('MAY_CHU_TEP_LA');
  }
  try {
    const res = await fetchFn(u, { redirect: 'error', signal: AbortSignal.timeout(60000) });
    if (!res.ok || !res.body) throw new PhoneSyncError('TAI_GOI_LOI');
    const parts = [];
    let size = 0;
    for await (const part of res.body) {
      size += part.length;
      if (size > MAX_FILE) throw new PhoneSyncError('GOI_QUA_LON');
      parts.push(part);
    }
    return Buffer.concat(parts);
  } catch (e) {
    throw e instanceof PhoneSyncError ? e : new PhoneSyncError('TAI_GOI_LOI');
  }
}

/** Giải mã gói tin của một phiên; giữ khóa phiên mà gói đầu mang theo. */
export class BatchDecoder {
  constructor(zproto, identity, ephemeral) {
    this.zproto = zproto;
    this.identity = identity;
    this.ephemeral = ephemeral;
    this.record = null;
  }

  /** Lần lượt từng khối đã giải mã và giải nén (không giữ tất cả trong bộ nhớ cùng lúc). */
  *payloads(file, batchType) {
    let at = 0;
    while (at < file.length) {
      const end = at + 4 <= file.length ? at + 4 + file.readUInt32LE(at) : Infinity;
      if (end > file.length) throw new PhoneSyncError('GOI_TIN_LOI');
      const chunk = file.subarray(at + 4, end);
      at = end;
      let plain;
      if (batchType === BATCH_KEYED) {
        const d = this.zproto.decryptMetadata({ ciphertext: chunk, identity: this.identity, ephemeralPrivate: this.ephemeral.privateKey });
        this.record = d.sessionRecord;
        plain = d.plaintext;
      } else if (batchType === BATCH_MESSAGE && this.record) {
        plain = this.zproto.decryptMessage(chunk, this.record);
      } else {
        throw new PhoneSyncError('GOI_TIN_LOI');
      }
      if (plain.length > 0) yield zlib.zstdDecompressSync(plain, { maxOutputLength: MAX_CHUNK });
    }
  }
}

// ---------- đọc protobuf (chỉ các trường cần dùng) ----------

function varint(buf, at) {
  let value = 0n;
  let shift = 0n;
  for (let i = at; i < buf.length && shift < 70n; i++) {
    value |= BigInt(buf[i] & 0x7f) << shift;
    if ((buf[i] & 0x80) === 0) return [value, i + 1];
    shift += 7n;
  }
  throw new PhoneSyncError('GOI_TIN_LOI');
}

/** Các trường của một thông điệp: mảng [số trường, giá trị]; số là BigInt, chuỗi và thông điệp con là Buffer. */
function fields(buf) {
  const out = [];
  let at = 0;
  while (at < buf.length) {
    let tag;
    [tag, at] = varint(buf, at);
    const wire = Number(tag & 7n);
    if (wire === 0) {
      let v;
      [v, at] = varint(buf, at);
      out.push([Number(tag >> 3n), v]);
    } else if (wire === 2) {
      let len;
      [len, at] = varint(buf, at);
      const end = at + Number(len);
      if (end > buf.length) throw new PhoneSyncError('GOI_TIN_LOI');
      out.push([Number(tag >> 3n), buf.subarray(at, end)]);
      at = end;
    } else if (wire === 1 || wire === 5) {
      at += wire === 1 ? 8 : 4;
    } else {
      throw new PhoneSyncError('GOI_TIN_LOI');
    }
  }
  return out;
}
const last = (fs, n) => fs.findLast(([k]) => k === n)?.[1];
const str = (fs, n) => {
  const v = last(fs, n);
  return v === undefined ? '' : Buffer.isBuffer(v) ? v.toString('utf8') : BigInt.asUintN(64, v).toString();
};
const num = (fs, n) => {
  const v = last(fs, n);
  return typeof v === 'bigint' ? Number(BigInt.asIntN(64, v)) : 0;
};
const subs = (fs, n) => fs.filter(([k, v]) => k === n && Buffer.isBuffer(v)).map(([, v]) => fields(v));

export function readConversations(payload) {
  return subs(fields(payload), 2).map((c) => ({ id: str(c, 1), oneOne: num(c, 2) === 1, lastTs: num(c, 4) }));
}

/** Chỉ tin CHỮ (loại 0). Tin thu hồi, ảnh, nhãn dán, ghi âm... bị bỏ ngay ở đây. */
export function readTexts(payload) {
  const out = [];
  for (const [n, raw] of fields(payload)) {
    if (n !== 2 || !Buffer.isBuffer(raw)) continue;
    const part = fields(raw);
    const messages = [];
    for (const [k, v] of part) {
      if (k !== 2 || !Buffer.isBuffer(v)) continue;
      const m = fields(v);
      if (num(m, 4) !== 0) continue;
      const meta = last(m, 8);
      const attach = Buffer.isBuffer(meta) ? subs(fields(meta), 1)[0] : undefined;
      const text = attach && str(attach, 3) === 'rtf' && str(attach, 5) ? str(attach, 5) : str(m, 7);
      messages.push({ sender: str(m, 1), ts: num(m, 5), id: str(m, 6), text });
    }
    out.push({ id: str(part, 1), messages });
  }
  return out;
}

// ---------- một phiên hỏi điện thoại ----------

/** Hỏi điện thoại một lần, chờ người bấm đồng ý, nhận hết các gói đúng thứ tự. Lỗi nào cũng kết thúc phiên và ném PhoneSyncError. */
export function runSession({ channel, zproto, identity, index, type, queries, onStatus = () => {}, onPayload, timeouts = TIMEOUTS, download = downloadBatch }) {
  // Mã phiên chỉ cần không đoán được và không trùng.
  const syncId = randomBytes(16).toString('hex');
  const ephemeral = zproto.generateKeyPair();
  const decoder = new BatchDecoder(zproto, identity, ephemeral);
  const b64 = (x) => Buffer.from(x).toString('base64');

  return new Promise((resolve, reject) => {
    const waiting = new Map();
    let next = 0;
    let lastIdx = null;
    let busy = false;
    let settled = false;
    let timer = null;

    const finish = (error) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      channel.onEvent = () => {};
      channel.onClosed = () => {};
      if (!channel.closed) {
        channel.request(CMD.dispose, { data: { syncId, toDevice: MOBILE, reason: error ? DISPOSE.error : DISPOSE.success } }, 3000).catch(() => {});
      }
      if (error) reject(error instanceof PhoneSyncError ? error : new PhoneSyncError('GOI_TIN_LOI'));
      else resolve();
    };
    // Chỉ đếm lúc điện thoại im lặng; thời gian bộ nối tải và ghi gói không tính.
    const wait = (ms, code) => {
      clearTimeout(timer);
      timer = setTimeout(() => {
        if (!busy) finish(new PhoneSyncError(code));
      }, ms);
    };
    const drain = async () => {
      if (busy || settled) return;
      busy = true;
      try {
        while (!settled && waiting.has(next)) {
          const batch = waiting.get(next);
          if (batch.err) throw new PhoneSyncError('DIEN_THOAI_BAO_LOI');
          const file = await download(batch.url);
          for (const payload of decoder.payloads(file, batch.type)) {
            if (settled) return;
            await onPayload(payload);
          }
          waiting.delete(next);
          next += 1;
        }
        if (lastIdx !== null && next > lastIdx) finish(null);
      } catch (e) {
        finish(e);
      } finally {
        busy = false;
      }
      if (!settled) wait(timeouts.batchMs, 'DIEN_THOAI_IM_LANG');
      if (!settled && waiting.has(next)) drain();
    };

    channel.onClosed = () => finish(new PhoneSyncError('MAT_KET_NOI'));
    channel.onEvent = (act, d) => {
      if (settled) return;
      // Mã phiên của điện thoại: có mà khác thì là của lần khác, bỏ qua.
      if (d.syncId && d.syncId !== syncId) return;
      if (act === 'transfer_error') {
        finish(new PhoneSyncError('DIEN_THOAI_BAO_LOI'));
      } else if (act === 'transfer_status') {
        const s = Number(d.status);
        if (STATUS_ERROR[s]) finish(new PhoneSyncError(STATUS_ERROR[s]));
        else if (s === 3) {
          onStatus('waiting_phone');
          wait(timeouts.confirmMs, 'HET_GIO_CHO_BAM');
        } else if (s === 4 || s === 5 || s === 1) {
          onStatus('receiving');
          wait(timeouts.batchMs, 'DIEN_THOAI_IM_LANG');
        } else if (s === 2) {
          channel.request(CMD.wakeUp, { syncId, toDevice: MOBILE }, 3000).catch(() => {});
          wait(timeouts.idleMs, 'DIEN_THOAI_IM_LANG');
        }
      } else if (act === 'upload_batch' && d.syncId === syncId) {
        const idx = Number(d.idx);
        if (!Number.isInteger(idx) || idx < next || waiting.has(idx)) return;
        waiting.set(idx, { url: String(d.msgUrl ?? ''), type: Number(d.batchType), err: Number(d.err) || 0 });
        if (d.isLast === true || d.isLast === 1) lastIdx = idx;
        onStatus('receiving');
        wait(timeouts.batchMs, 'DIEN_THOAI_IM_LANG');
        drain();
      }
    };

    if (channel.closed) {
      finish(new PhoneSyncError('MAT_KET_NOI'));
      return;
    }
    onStatus('waiting_phone');
    wait(timeouts.confirmMs, 'HET_GIO_CHO_BAM');
    channel.request(CMD.request, {
      data: {
        syncId, syncType: 0, ek: b64(ephemeral.publicKey), ik: b64(identity.publicKey), toDevice: MOBILE,
        deviceName: 'Hộp thư ADH', // tên hiện trên điện thoại: nói thật là hệ thống của shop
        req: { type, priority: 1, queries, batchSize: 2000 }, ver: 1, ussidx: index,
      },
    }, 10000).then((code) => {
      if (code !== 0) finish(new PhoneSyncError(`ZALO_TU_CHOI_${code}`));
    }, finish);
  });
}

// ---------- cả một lần đồng bộ ----------

/**
 * @param {object} o
 * @param {(ids: string[]) => Promise<Map<string, string>>} o.toUids mã toàn cục của điện thoại sang mã Zalo bộ nối dùng
 * @param {(uid: string) => boolean} o.allowed chỉ người bộ nối đã mời
 * @param {(messages: Array<{id: string, uid: string, text: string, at: number, own: boolean}>) => Promise<void>} o.onMessages
 */
export async function syncFromPhone({ channel, zproto, from, to, toUids, allowed, onStatus = () => {}, onMessages, timeouts, download }) {
  const identity = zproto.generateKeyPair();
  let index = 0;
  const session = (type, queries, onPayload) => runSession({ channel, zproto, identity, index: ++index, type, queries, onStatus, onPayload, timeouts, download });

  const found = new Set();
  await session('conversation', [{ partition: '', from, to, limit: NO_LIMIT }], async (p) => {
    for (const c of readConversations(p)) if (c.oneOne && c.id && c.lastTs >= from) found.add(c.id);
  });
  const uids = await toUids([...found]);
  const chats = [...found].filter((id) => uids.has(id) && allowed(uids.get(id)));

  let messages = 0;
  for (let i = 0; i < chats.length; i += CHATS_PER_REQUEST) {
    const lot = new Set(chats.slice(i, i + CHATS_PER_REQUEST));
    await session('message', [...lot].map((id) => ({ partition: `oneone/${id}`, from, to, limit: NO_LIMIT })), async (p) => {
      const out = [];
      for (const part of readTexts(p)) {
        const peer = part.id.startsWith('oneone/') ? part.id.slice(7) : '';
        if (!lot.has(peer)) continue;
        for (const m of part.messages) {
          // Cuộc trò chuyện 1-1: không phải khách gửi thì là tài khoản shop gửi (chủ dự án duyệt lấy cả hai chiều, 23/12/2026).
          if (m.sender === '' || !/^[1-9]\d{0,31}$/.test(m.id) || m.text.trim() === '' || m.ts < from || m.ts > to) continue;
          out.push({ id: m.id, uid: uids.get(peer), text: m.text.trim(), at: m.ts, own: m.sender !== peer });
        }
      }
      if (out.length > 0) await onMessages(out);
      messages += out.length;
    });
  }
  return { chats: chats.length, messages };
}

// Chạy MỘT lần khi bật đồng bộ tin cũ: node src/fetch-zproto.mjs
// Lấy thư viện mã hóa đồng bộ của Zalo Web từ bản chép ghim đúng một commit của ChatbotX (MIT), kiểm mã băm rồi ghi vào thư mục dữ liệu.
import { existsSync, mkdirSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { isZproto } from './zproto.mjs';

const SOURCE = 'https://raw.githubusercontent.com/ChatbotXIO/ChatbotX/fae4c999eace2c3dbca1a7dbf45847ba33144346/integrations/zalo-personal/src/runtime/phone-sync/zproto-wasm.ts';
const dir = process.env.BRIDGE_DATA_DIR ?? '/data';
const file = path.join(dir, 'zproto.wasm');

if (existsSync(file) && isZproto(readFileSync(file))) {
  console.log('Đã có sẵn, đúng bản.');
} else {
  const res = await fetch(SOURCE, { redirect: 'error', signal: AbortSignal.timeout(30000) });
  if (!res.ok) throw new Error(`không tải được (${res.status})`);
  const b64 = /ZPROTO_WASM_BASE64\s*=\s*"([A-Za-z0-9+/=]+)"/.exec(await res.text())?.[1];
  const bytes = Buffer.from(b64 ?? '', 'base64');
  if (!isZproto(bytes)) throw new Error('tệp tải về không đúng mã băm: không ghi gì');
  mkdirSync(dir, { recursive: true, mode: 0o700 });
  writeFileSync(`${file}.tmp`, bytes, { mode: 0o600 });
  renameSync(`${file}.tmp`, file);
  console.log('Đã tải và kiểm mã băm.');
}

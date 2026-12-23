// Điểm khởi động của dịch vụ cầu nối.
import { mkdirSync } from 'node:fs';
import path from 'node:path';
import { loadConfig, ConfigError } from './config.mjs';
import { Bridge } from './bridge.mjs';
import { EventBuffer, InboxBuffer } from './events.mjs';
import { AddLedger, MessageLedger } from './guard.mjs';
import { SessionStore } from './session-store.mjs';
import { createServer } from './server.mjs';
import { HubPusher } from './hub-push.mjs';
import { PhoneSyncRunner } from './phone-sync-runner.mjs';
import { FakeAdapter } from './fake-adapter.mjs';

// Nhật ký chỉ có thông điệp ngắn, KHÔNG có uid, số điện thoại hay tên.
const log = (msg) => console.log(JSON.stringify({ t: new Date().toISOString(), msg }));

let config;
try {
  config = loadConfig();
} catch (e) {
  if (e instanceof ConfigError) {
    console.error(`Cầu nối không khởi động: ${e.message}`);
    process.exit(1);
  }
  throw e;
}

mkdirSync(config.dataDir, { recursive: true, mode: 0o700 });
let adapter;
if (config.mode === 'fake') {
  adapter = new FakeAdapter({ ownId: config.accountId || '1000', autoScanMs: 4000 });
  log('CHẾ ĐỘ GIẢ: không nối Zalo thật');
} else {
  const { ZcaAdapter } = await import('./zca-adapter.mjs');
  adapter = new ZcaAdapter();
}

let hub = null;
if (config.hub) {
  hub = new HubPusher({ ...config.hub, file: path.join(config.dataDir, 'hub-outbox.enc'), key: config.sessionKey, log });
  hub.start();
  log(config.inboxEnabled ? 'đẩy bản sao tin đến sang hộp thư chung: BẬT' : 'đẩy sang hộp thư chung cần bật BRIDGE_INBOX_ENABLED: hiện không có tin nào');
} else if (config.hubProblem) {
  log(`đẩy sang hộp thư chung: TẮT vì ${config.hubProblem}`);
}

const bridge = new Bridge({
  config,
  adapter,
  store: new SessionStore(path.join(config.dataDir, 'session.enc'), config.sessionKey),
  ledger: new AddLedger(path.join(config.dataDir, 'adds.json')),
  msgLedger: new MessageLedger(path.join(config.dataDir, 'messages.json'), config.sessionKey),
  friendLedger: new MessageLedger(path.join(config.dataDir, 'friend-requests.json'), config.sessionKey),
  undoLedger: new MessageLedger(path.join(config.dataDir, 'friend-undo.json'), config.sessionKey),
  acceptLedger: new MessageLedger(path.join(config.dataDir, 'friend-accept.json'), config.sessionKey),
  groupLedger: new AddLedger(path.join(config.dataDir, 'group-creates.json')),
  events: new EventBuffer(),
  inbox: new InboxBuffer({ file: path.join(config.dataDir, 'inbox.enc'), key: config.sessionKey }),
  hub,
  log,
});
log(config.sendController === 'none' ? 'quyền gửi: BRIDGE_SEND_CONTROLLER sai, KHÔNG hệ thống nào được gửi' : `quyền gửi: ${config.sendController}`);
await bridge.start();
let phoneSync = null;
if (config.phoneSyncEnabled && config.hub && config.mode === 'zca') {
  phoneSync = new PhoneSyncRunner({ ...config.hub, bridge, wasmFile: path.join(config.dataDir, 'zproto.wasm'), log });
  phoneSync.start();
  log('đồng bộ tin cũ từ điện thoại: BẬT, chờ người bấm ở hộp thư');
}
setInterval(() => {
  const line = bridge.rxReport();
  if (line) log(line);
}, 60_000).unref();
const server = createServer({ bridge, config, fake: config.mode === 'fake' ? adapter : null });
server.listen(config.port, config.host, () => log(`nghe ở cổng ${config.port}, trạng thái ${bridge.status().state}`));

// Lỗi không bắt được: chỉ ghi tên lỗi (nội dung lỗi có thể chứa dữ liệu), rồi thoát; trạng thái đã lưu ra đĩa nên bật lại vẫn an toàn.
for (const ev of ['uncaughtException', 'unhandledRejection']) {
  process.on(ev, (e) => {
    log(`lỗi không bắt được (${ev}): ${typeof e?.name === 'string' ? e.name.replace(/[^A-Za-z0-9]/g, '') : 'Error'}`);
    process.exit(1);
  });
}

for (const sig of ['SIGTERM', 'SIGINT']) {
  process.on(sig, () => {
    bridge.adapter.stopListening();
    hub?.stop();
    phoneSync?.stop();
    server.close(() => process.exit(0));
  });
}

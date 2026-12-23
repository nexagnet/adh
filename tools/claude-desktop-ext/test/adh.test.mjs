import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { InMemoryTransport } from '@modelcontextprotocol/sdk/inMemory.js';
import { TOOLS, baseUrl, read } from '../src/adh.mjs';
import { createServer } from '../src/server.mjs';

const token = 'adh_ro_' + 'a'.repeat(43);
const url = 'https://adh.example';

async function connect(fetch, over = {}) {
  const server = createServer({ url, token, fetch, ...over });
  const client = new Client({ name: 'test', version: '1' });
  const [a, b] = InMemoryTransport.createLinkedPair();
  await Promise.all([server.connect(a), client.connect(b)]);
  return client;
}

test('bốn công cụ, đều chỉ đọc, khớp manifest', async () => {
  const { tools } = await (await connect()).listTools();
  const manifest = JSON.parse(readFileSync(new URL('../manifest.json', import.meta.url)));
  assert.deepEqual(tools.map((t) => t.name), manifest.tools.map((t) => t.name));
  assert.ok(tools.every((t) => t.annotations.readOnlyHint === true));
});

test('mỗi công cụ chỉ GET đúng đường dẫn của nó, không theo chuyển hướng', async () => {
  const calls = [];
  const client = await connect(async (u, o) => {
    calls.push([u, o.method, o.redirect, o.headers.Authorization, o.body]);
    return new Response('{"tongKhach":12}');
  });
  for (const t of TOOLS) {
    const r = await client.callTool({ name: t.name, arguments: {} });
    assert.equal(r.content[0].text, '{"tongKhach":12}');
  }
  assert.deepEqual(calls, TOOLS.map((t) => [`${url}/api/ro/v1${t.path}`, 'GET', 'error', `Bearer ${token}`, undefined]));
});

test('chỉ nhận https và mã đúng dạng', async () => {
  assert.equal(baseUrl(' https://adh.example/customers '), 'https://adh.example');
  assert.throws(() => baseUrl('http://adh.example'), /https/);
  assert.throws(() => baseUrl(''), /chưa đúng/);
  let called = false;
  await assert.rejects(read('/about', { url, token: 'matkhau', fetch: () => (called = true) }), /adh_ro_/);
  assert.equal(called, false);
});

test('lỗi được nói bằng tiếng Việt và không lộ mã', async () => {
  for (const [status, words] of [[401, /tạo mã mới/], [404, /đang tắt/], [429, /đợi một phút/], [500, /lỗi 500/]]) {
    const client = await connect(async () => new Response('x', { status }));
    const r = await client.callTool({ name: 'adh_tong_quan', arguments: {} });
    assert.equal(r.isError, true);
    assert.match(r.content[0].text, words);
  }
  const client = await connect(async () => { throw new Error('ECONNREFUSED ' + token); });
  const r = await client.callTool({ name: 'adh_tong_quan', arguments: {} });
  assert.match(r.content[0].text, /Không nối được/);
  assert.ok(!r.content[0].text.includes(token));
});

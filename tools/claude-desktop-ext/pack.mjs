// Đóng gói đúng ba tệp cần chạy vào dist/adh-tro-ly.mcpb.
import { cpSync, mkdirSync, mkdtempSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const stage = mkdtempSync(join(tmpdir(), 'adh-mcpb-'));
for (const f of ['manifest.json', 'icon.png', 'server']) cpSync(f, join(stage, f), { recursive: true });
mkdirSync('dist', { recursive: true });
execFileSync('npx', ['--yes', '@anthropic-ai/mcpb@2.1.2', 'pack', stage, 'dist/adh-tro-ly.mcpb'], { stdio: 'inherit' });

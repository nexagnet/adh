import { McpServer } from '@modelcontextprotocol/sdk/server/mcp.js';
import { TOOLS, read } from './adh.mjs';

export function createServer(config) {
  const server = new McpServer(
    { name: 'adh-tro-ly', version: '1.0.0' },
    {
      instructions:
        'Số liệu tổng của adh, chỉ đọc. Trả lời bằng tiếng Việt, nói rõ giờ lấy số (layLuc). Không có số thì nói không có, không đoán. Không gửi tin hay đổi được gì trong adh.',
    },
  );
  for (const tool of TOOLS) {
    server.registerTool(
      tool.name,
      {
        title: tool.title,
        description: tool.description,
        annotations: { readOnlyHint: true, destructiveHint: false, idempotentHint: true, openWorldHint: false },
      },
      async () => {
        try {
          return { content: [{ type: 'text', text: await read(tool.path, config) }] };
        } catch (e) {
          return { isError: true, content: [{ type: 'text', text: e.message }] };
        }
      },
    );
  }
  return server;
}

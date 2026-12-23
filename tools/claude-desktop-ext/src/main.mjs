import { StdioServerTransport } from '@modelcontextprotocol/sdk/server/stdio.js';
import { createServer } from './server.mjs';

createServer({ url: process.env.ADH_URL, token: process.env.ADH_TOKEN }).connect(new StdioServerTransport());

#!/usr/bin/env node
// Starts the front end's MCP server: officecloud-vite-mcp <folder>

import { existsSync } from 'node:fs';
import { join, resolve } from 'node:path';

import { serve } from '../mcp.js';

const folder = process.argv[2];
if (!folder || !existsSync(join(folder, 'package.json'))) {
  console.error("Name the front end's folder, holding its package.json: officecloud-vite-mcp <folder>");
  process.exit(2);
}
serve(resolve(folder));

import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { existsSync, mkdirSync, mkdtempSync, rmSync, symlinkSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { createInterface } from 'node:readline';
import { after, test } from 'node:test';
import { fileURLToPath } from 'node:url';

import { DEFINITION_PATH } from '../index.js';

const PLUGIN = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const COMMAND = join(PLUGIN, 'bin', 'officecloud-vite-mcp.js');

const folders = [];
after(() => folders.forEach((folder) => rmSync(folder, { recursive: true, force: true })));

/**
 * A small front end, using the plugin's own installed packages, so nothing is installed.
 */
function frontEnd({ plugin = true, main = 'document.body.append("Front end");', scripts } = {}) {
  const root = mkdtempSync(join(tmpdir(), 'officecloud-vite-mcp-'));
  folders.push(root);
  writeFileSync(join(root, 'package.json'), JSON.stringify({ name: 'shop-front', private: true, type: 'module', scripts }));
  writeFileSync(join(root, 'index.html'), '<!doctype html><html><body><script type="module" src="/main.js"></script></body></html>');
  writeFileSync(join(root, 'main.js'), main);
  const plugins = plugin ? `[officecloud()]` : '[]';
  writeFileSync(
    join(root, 'vite.config.js'),
    `import officecloud from ${JSON.stringify(join(PLUGIN, 'index.js'))};\nexport default { logLevel: 'silent', plugins: ${plugins} };\n`
  );
  symlinkSync(join(PLUGIN, 'node_modules'), join(root, 'node_modules'), 'dir');
  return root;
}

/**
 * Starts the server as OfficeBuild does, a child over stdio, and talks to it.
 */
async function connect(folder, env = process.env) {
  const child = spawn(process.execPath, [COMMAND, folder], { stdio: ['pipe', 'pipe', 'inherit'], env });
  const waiting = new Map();
  const notes = [];
  createInterface({ input: child.stdout }).on('line', (line) => {
    const message = JSON.parse(line);
    if (message.method === 'notifications/progress') {
      notes.push(message.params);
    } else if (waiting.has(message.id)) {
      waiting.get(message.id)(message);
      waiting.delete(message.id);
    }
  });
  let next = 0;
  const request = (method, params) =>
    new Promise((answer) => {
      const id = ++next;
      waiting.set(id, answer);
      child.stdin.write(`${JSON.stringify({ jsonrpc: '2.0', id, method, params })}\n`);
    });
  const initialized = await request('initialize', {
    protocolVersion: '2025-06-18',
    capabilities: {},
    clientInfo: { name: 'test', version: '1' }
  });
  child.stdin.write(`${JSON.stringify({ jsonrpc: '2.0', method: 'notifications/initialized' })}\n`);
  return {
    initialized,
    notes,
    request,
    call: async (name) => (await request('tools/call', { name, arguments: {}, _meta: { progressToken: 'p' } })).result,
    close: () => child.kill()
  };
}

test('offers the agreement of every component server', async () => {
  const server = await connect(frontEnd());
  try {
    assert.equal(server.initialized.result.protocolVersion, '2025-06-18');
    assert.deepEqual(server.initialized.result.capabilities, { tools: {} });
    const listed = await server.request('tools/list', {});
    assert.deepEqual(listed.result.tools.map((tool) => tool.name), ['officecloud_build', 'officecloud_test']);
  } finally {
    server.close();
  }
});

test('builds the front end, saying where its files are, with progress', async () => {
  const folder = frontEnd();
  const server = await connect(folder);
  try {
    const result = await server.call('officecloud_build');
    assert.equal(result.isError, false, result.content[0].text);
    assert.equal(result.structuredContent.files, join(folder, 'dist'));
    assert.ok(existsSync(join(folder, 'dist', 'index.html')));
    assert.ok(existsSync(join(folder, 'dist', DEFINITION_PATH)), 'Carries its definition');
    assert.ok(server.notes.some((note) => note.progressToken === 'p' && /Vite/.test(note.message)), 'Progress was given');
  } finally {
    server.close();
  }
});

test('a front end without the plugin is not ready to deploy', async () => {
  const server = await connect(frontEnd({ plugin: false }));
  try {
    const result = await server.call('officecloud_build');
    assert.equal(result.isError, true);
    assert.match(result.content[0].text, /officecloud\(\)/);
  } finally {
    server.close();
  }
});

test('a front end that does not build fails with its output', async () => {
  const server = await connect(frontEnd({ main: 'this is not javascript (' }));
  try {
    const result = await server.call('officecloud_build');
    assert.equal(result.isError, true);
    assert.match(result.content[0].text, /^Building the front end failed/);
  } finally {
    server.close();
  }
});

test('runs the front end tests, passing with none', async () => {
  const none = await connect(frontEnd());
  try {
    const result = await none.call('officecloud_test');
    assert.equal(result.isError, false);
    assert.match(result.content[0].text, /no tests/);
  } finally {
    none.close();
  }
  const passing = await connect(frontEnd({ scripts: { test: 'node -e "process.exit(0)"' } }));
  try {
    assert.equal((await passing.call('officecloud_test')).isError, false);
  } finally {
    passing.close();
  }
  const failing = await connect(frontEnd({ scripts: { test: 'node -e "console.log(\'one failed\'); process.exit(1)"' } }));
  try {
    const result = await failing.call('officecloud_test');
    assert.equal(result.isError, true);
    assert.match(result.content[0].text, /one failed/);
  } finally {
    failing.close();
  }
});

test('installs again the packages of an install stopped part way', async () => {
  const root = mkdtempSync(join(tmpdir(), 'officecloud-vite-mcp-'));
  folders.push(root);
  mkdirSync(join(root, 'greeting'));
  writeFileSync(join(root, 'greeting', 'package.json'), JSON.stringify({ name: 'greeting', version: '1.0.0' }));
  writeFileSync(
    join(root, 'package.json'),
    JSON.stringify({ name: 'shop-front', private: true, dependencies: { greeting: 'link:./greeting' }, scripts: { test: 'node -e "process.exit(0)"' } })
  );
  // What an install stopped part way leaves
  mkdirSync(join(root, 'node_modules', '.pnpm'), { recursive: true });
  const server = await connect(root);
  try {
    const result = await server.call('officecloud_test');
    assert.equal(result.isError, false, result.content[0].text);
    assert.ok(server.notes.some((note) => /Installing/.test(note.message)), 'Installed again');
    assert.ok(existsSync(join(root, 'node_modules', '.modules.yaml')), 'Install finished');
  } finally {
    server.close();
  }
});

test('says plainly when pnpm is not installed', async () => {
  const server = await connect(frontEnd(), { ...process.env, PATH: dirname(process.execPath) });
  try {
    const result = await server.call('officecloud_build');
    assert.equal(result.isError, true);
    assert.match(result.content[0].text, /pnpm is not installed/);
  } finally {
    server.close();
  }
});

test('an unknown tool is refused', async () => {
  const server = await connect(frontEnd());
  try {
    const answer = await server.request('tools/call', { name: 'deploy', arguments: {} });
    assert.equal(answer.error.code, -32602);
  } finally {
    server.close();
  }
});

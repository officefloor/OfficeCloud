/*
 * The front end's MCP server, for OfficeBuild to build and test a front end
 * that uses this plugin.
 *
 *   officecloud-vite-mcp <folder>, the command bin/officecloud-vite-mcp.js, installed
 *   where the application is built, such as in OfficeAssistant's image
 *
 * OfficeBuild starts it as a child, named in the application's officecloud.json,
 * and keeps the agreement every component's server keeps:
 *
 *   officecloud_build  Builds the front end for deploying with Vite, and says
 *                      where the built files are
 *   officecloud_test   Runs the front end's own tests, its test script
 *
 * Packages are installed and scripts run with pnpm, which runs no package's
 * install scripts unless the front end allows them, and keeps each package to
 * the dependencies it declares.
 *
 * It speaks MCP over stdio, as newline delimited JSON RPC, with no dependencies.
 * Commands run only in the folder it was given. Their output is kept, never
 * sent anywhere but the answer, and reported as progress while they run.
 */

import { spawn } from 'node:child_process';
import { existsSync, readFileSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { createInterface } from 'node:readline';

import { DEFINITION_PATH } from './index.js';

/** Protocol versions understood, newest first. */
export const PROTOCOL_VERSIONS = ['2025-06-18', '2025-03-26', '2024-11-05'];

/** Lines of a failed command's output given in its answer. */
const FAILURE_LINES = 40;

/** Least time between two progress notifications of a command's output. */
const PROGRESS_INTERVAL_MS = 1000;

export const TOOLS = [
  {
    name: 'officecloud_build',
    title: 'Build the front end',
    description: 'Builds the front end for deploying with Vite, installing its packages first when it has none, and says where the built files are.',
    inputSchema: { type: 'object', properties: {} }
  },
  {
    name: 'officecloud_test',
    title: 'Test the front end',
    description: "Runs the front end's own tests, its test script. A front end with no test script passes.",
    inputSchema: { type: 'object', properties: {} }
  }
];

/**
 * Reads the front end's package.json, or an empty one.
 */
function readPackage(folder) {
  const file = join(folder, 'package.json');
  return existsSync(file) ? JSON.parse(readFileSync(file, 'utf8')) : {};
}

/**
 * Runs a command in the folder, reporting its output as progress, and answers
 * whether it passed with its output.
 */
function run(folder, command, args, progress) {
  return new Promise((done) => {
    const output = [];
    let last = 0;
    const child = spawn(command, args, { cwd: folder, env: process.env, stdio: ['ignore', 'pipe', 'pipe'] });
    const take = (chunk) => {
      for (const line of chunk.toString('utf8').split(/\r?\n/)) {
        if (line.trim()) {
          output.push(line);
          const now = Date.now();
          if (now - last >= PROGRESS_INTERVAL_MS) {
            last = now;
            progress(line.trim());
          }
        }
      }
    };
    child.stdout.on('data', take);
    child.stderr.on('data', take);
    child.on('error', (error) =>
      done({
        passed: false,
        output: [...output, error.code === 'ENOENT' ? `${command} is not installed` : `${command} could not start: ${error.message}`]
      })
    );
    child.on('close', (code) => done({ passed: code === 0, output }));
  });
}

function text(message, isError = false, structured) {
  const result = { content: [{ type: 'text', text: message }], isError };
  if (structured) {
    result.structuredContent = structured;
  }
  return result;
}

function failure(what, output) {
  return text(`${what} failed:\n${output.slice(-FAILURE_LINES).join('\n')}`, true);
}

/**
 * Installs the front end's packages, when it has some and they are not yet installed.
 */
async function install(folder, progress) {
  const described = readPackage(folder);
  const needs = Object.keys({ ...described.dependencies, ...described.devDependencies }).length > 0;
  // pnpm writes .modules.yaml when an install finishes, so one stopped part way is installed again
  if (!needs || existsSync(join(folder, 'node_modules', '.modules.yaml'))) {
    return null;
  }
  progress('Installing the front end\'s packages');
  // A lock file is followed exactly, so the packages installed are those reviewed
  const locked = existsSync(join(folder, 'pnpm-lock.yaml'));
  const installed = await run(folder, 'pnpm', ['install', locked ? '--frozen-lockfile' : '--no-frozen-lockfile'], progress);
  return installed.passed ? null : failure('Installing the front end\'s packages', installed.output);
}

export async function buildFrontEnd(folder, progress) {
  const failed = await install(folder, progress);
  if (failed) {
    return failed;
  }
  progress('Building the front end with Vite');
  const built = await run(folder, 'pnpm', ['exec', 'vite', 'build'], progress);
  if (!built.passed) {
    return failure('Building the front end', built.output);
  }
  const files = join(folder, 'dist');
  if (!existsSync(join(files, DEFINITION_PATH))) {
    return text(
      `The front end built, but carries no ${DEFINITION_PATH}. Add officecloud() to the plugins in its vite.config.`,
      true
    );
  }
  return text(`Built the front end into ${files}`, false, { files });
}

export async function testFrontEnd(folder, progress) {
  if (!readPackage(folder).scripts?.test) {
    return text('The front end has no tests of its own, so there was nothing to run');
  }
  const failed = await install(folder, progress);
  if (failed) {
    return failed;
  }
  progress('Testing the front end');
  const tested = await run(folder, 'pnpm', ['test'], progress);
  return tested.passed ? text("The front end's tests passed") : failure("The front end's tests", tested.output);
}

/**
 * Serves MCP over the given streams, for the front end in the folder.
 */
export function serve(folder, input = process.stdin, output = process.stdout) {
  const send = (message) => output.write(`${JSON.stringify(message)}\n`);
  const reply = (id, result) => send({ jsonrpc: '2.0', id, result });
  const error = (id, code, message) => send({ jsonrpc: '2.0', id, error: { code, message } });

  const handle = async (message) => {
    const { id, method, params } = message;
    switch (method) {
      case 'initialize': {
        const asked = params?.protocolVersion;
        reply(id, {
          protocolVersion: PROTOCOL_VERSIONS.includes(asked) ? asked : PROTOCOL_VERSIONS[0],
          capabilities: { tools: {} },
          serverInfo: { name: 'officecloud-vite-mcp', version: '1.0.0' }
        });
        return;
      }
      case 'ping':
        reply(id, {});
        return;
      case 'tools/list':
        reply(id, { tools: TOOLS });
        return;
      case 'tools/call': {
        const token = params?._meta?.progressToken;
        let count = 0;
        const progress = (note) => {
          if (token !== undefined) {
            send({ jsonrpc: '2.0', method: 'notifications/progress', params: { progressToken: token, progress: ++count, message: note } });
          }
        };
        try {
          if (params?.name === 'officecloud_build') {
            reply(id, await buildFrontEnd(folder, progress));
          } else if (params?.name === 'officecloud_test') {
            reply(id, await testFrontEnd(folder, progress));
          } else {
            error(id, -32602, `There is no tool ${params?.name}`);
          }
        } catch (failed) {
          reply(id, text(`The front end's tool failed: ${failed.message}`, true));
        }
        return;
      }
      default:
        if (id !== undefined) {
          error(id, -32601, `Method not found: ${method}`);
        }
    }
  };

  const lines = createInterface({ input });
  lines.on('line', (line) => {
    if (!line.trim()) {
      return;
    }
    let message;
    try {
      message = JSON.parse(line);
    } catch {
      error(null, -32700, 'Parse error');
      return;
    }
    void handle(message);
  });
  return lines;
}

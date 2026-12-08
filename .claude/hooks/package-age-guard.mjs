#!/usr/bin/env node
// Claude Code PreToolUse hook: refuse npm/npx commands that could pull a package version
// published less than MIN_DAYS ago, unless npm itself is enforcing a minimum release age.
//
// Why: supply-chain attacks usually ship a poisoned release that is caught and pulled within
// days. Waiting a week before taking a new version avoids most of them. Dependabot applies the
// same rule through `cooldown` in .github/dependabot.yml; this hook covers installs that Claude
// runs by hand.
//
// How: npm (11.16+) has a native `min-release-age` setting, in days, that applies to every
// package it resolves, transitive ones included. So the hook does not look versions up itself.
// It allows an install-like npm command only when npm will enforce the age gate:
//   - the command passes --min-release-age=N (N >= MIN_DAYS), or
//   - npm's effective config in the working directory has min-release-age >= MIN_DAYS
//     (e.g. the dashboard's .npmrc).
// Lockfile installs (`npm ci`, bare `npm install`) are always allowed: they fetch only the
// versions the lockfile already pins.
//
// Override for an urgent security fix: run the command yourself, or pass --min-release-age=0
// and say why. The hook allows an explicit flag of any value but warns below MIN_DAYS.
//
// Checked in (.claude/hooks/) and registered in .claude/settings.json, so it runs for anyone
// using Claude Code in this repo. Needs Node, which npm needs anyway.

import { execFileSync } from 'node:child_process';
import { readFileSync } from 'node:fs';

const MIN_DAYS = 7;

const INSTALL_SUBCOMMANDS = new Set([
  'install', 'i', 'in', 'ins', 'inst', 'insta', 'instal', 'isnt', 'isnta', 'isntal', 'isntall',
  'add', 'update', 'up', 'upgrade', 'udpate', 'exec', 'x', 'install-test', 'it', 'install-ci-test',
]);
// Subcommands that only read the lockfile, never resolve new versions.
const LOCKFILE_ONLY = new Set(['ci', 'clean-install', 'install-clean', 'isntall-clean', 'ic']);

function readStdin() {
  try {
    return readFileSync(0, 'utf8');
  } catch {
    return '';
  }
}

function deny(reason) {
  process.stdout.write(
    JSON.stringify({
      hookSpecificOutput: {
        hookEventName: 'PreToolUse',
        permissionDecision: 'deny',
        permissionDecisionReason: reason,
      },
    }),
  );
  process.exit(0);
}

// Split a shell command into simple commands on ; && || | and newlines, then into words.
// Good enough for the commands Claude writes; quoting is honoured for spaces only.
function segments(command) {
  return command
    .split(/&&|\|\||[;|\n]/)
    .map((s) => (s.match(/"[^"]*"|'[^']*'|\S+/g) || []).map((w) => w.replace(/^["']|["']$/g, '')))
    .filter((words) => words.length > 0);
}

function flagAge(words) {
  for (let k = 0; k < words.length; k++) {
    const m = words[k].match(/^--min-release-age(?:=(\d+))?$/);
    if (m) return Number(m[1] ?? words[k + 1]);
  }
  return null;
}

let configuredAge;
function npmConfiguredAge(cwd) {
  if (configuredAge !== undefined) return configuredAge;
  try {
    const out = execFileSync('npm', ['config', 'get', 'min-release-age'], {
      cwd,
      encoding: 'utf8',
      shell: process.platform === 'win32',
      timeout: 15000,
    }).trim();
    configuredAge = /^\d+$/.test(out) ? Number(out) : null;
  } catch {
    configuredAge = null;
  }
  return configuredAge;
}

let input;
try {
  input = JSON.parse(readStdin() || '{}');
} catch {
  process.exit(0);
}
const command = input?.tool_input?.command;
if (typeof command !== 'string' || !/\b(npm|npx)\b/.test(command)) process.exit(0);
const cwd = input.cwd || process.cwd();

for (const words of segments(command)) {
  // Skip leading env assignments and wrappers such as `rtk`.
  let i = 0;
  while (i < words.length && (/^\w+=/.test(words[i]) || words[i] === 'rtk')) i++;
  const tool = (words[i] || '').replace(/\.(cmd|exe)$/i, '').split(/[\\/]/).pop();
  if (tool !== 'npm' && tool !== 'npx') continue;

  const rest = words.slice(i + 1);
  const positional = rest.filter((w) => !w.startsWith('-'));
  let needsGate;
  if (tool === 'npx') {
    needsGate = true; // may download the package it runs
  } else {
    const sub = positional[0];
    if (!sub || LOCKFILE_ONLY.has(sub) || !INSTALL_SUBCOMMANDS.has(sub)) continue;
    const pkgs = positional.slice(1);
    const global = rest.includes('-g') || rest.includes('--global');
    // Bare `npm install` follows the lockfile; bare `npm update` re-resolves everything.
    needsGate = pkgs.length > 0 || global || ['update', 'up', 'upgrade', 'udpate'].includes(sub)
      || ['exec', 'x'].includes(sub);
  }
  if (!needsGate) continue;

  const flag = flagAge(rest);
  if (flag !== null) {
    if (flag < MIN_DAYS) {
      process.stderr.write(
        `package-age-guard: --min-release-age=${flag} is below the ${MIN_DAYS}-day policy; allowed because it was passed explicitly.\n`,
      );
    }
    continue;
  }
  const configured = npmConfiguredAge(cwd);
  if (configured !== null && configured >= MIN_DAYS) continue;

  deny(
    `package-age-guard: this ${tool} command can install package versions newer than ${MIN_DAYS} days ` +
      `(supply-chain cooldown). Re-run it with --min-release-age=${MIN_DAYS} so npm refuses fresh releases, ` +
      `or set min-release-age=${MIN_DAYS} in the project's .npmrc. For an urgent security fix, ask the user ` +
      `to approve --min-release-age=0 explicitly. Needs npm 11.16 or newer.`,
  );
}
process.exit(0);

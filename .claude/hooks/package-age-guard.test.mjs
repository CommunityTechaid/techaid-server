// Table test for package-age-guard.mjs: node .claude/hooks/package-age-guard.test.mjs
// Runs the hook as Claude Code would (JSON on stdin) against two scratch directories: one with no
// npm age config and one whose .npmrc sets min-release-age=7. Exits 1 on any mismatch.
import { execFileSync } from 'node:child_process';
import { mkdtempSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
const hook = join(dirname(fileURLToPath(import.meta.url)), 'package-age-guard.mjs');
const plain = mkdtempSync(join(tmpdir(), 'age-guard-plain-'));
writeFileSync(join(plain, '.npmrc'), 'min-release-age=0\n');
const gated = mkdtempSync(join(tmpdir(), 'age-guard-gated-'));
writeFileSync(join(gated, '.npmrc'), 'min-release-age=7\n');
const N = 'n' + 'pm', X = 'n' + 'px';
const cases = [
  // [command, cwd, expectDeny]
  [`${N} install left-pad`, plain, true],
  [`${N} i -D left-pad`, plain, true],
  [`${N} install --min-release-age=7 left-pad`, plain, false],
  [`${N} install left-pad --min-release-age 7`, plain, false],
  [`${N} ci`, plain, false],
  [`${N} install`, plain, false],
  [`cd x && ${N} update`, plain, true],
  [`${X} some-tool`, plain, true],
  [`${N} run build`, plain, false],
  [`git status`, plain, false],
  [`rtk ${N} install foo`, plain, true],
  [`FOO=1 ${N} install foo`, plain, true],
  [`/usr/bin/${N} install foo`, plain, true],
  [`C:\\nodejs\\${N}.cmd install foo`, plain, true],
  [`${N} install "left-pad"`, plain, true],
  // false positives that must pass
  [`echo "run ${N} install foo"`, plain, false],
  [`git commit -m '${N} install foo'`, plain, false],
  [`cat > f.md <<'EOF'\nrefuses ${N}/${X} installs\n${N} install foo\nEOF\necho done`, plain, false],
  [`python - <<EOF\nprint("${N} install x")\nEOF`, plain, false],
  [`grep -n "${N}/${X}" file`, plain, false],
  [`echo hi # ${N}/${X} installs`, plain, false],
  // heredoc followed by a real command still checked
  [`cat > f <<'EOF'\ntext\nEOF\n${N} install foo`, plain, true],
  // gated project config
  [`${X} playwright test`, gated, false],
  [`${N} install left-pad`, gated, false],
];
let bad = 0;
for (const [cmd, cwd, expectDeny] of cases) {
  const out = execFileSync('node', [hook], { input: JSON.stringify({ tool_input: { command: cmd }, cwd }), encoding: 'utf8' });
  const denied = out.includes('"deny"');
  const ok = denied === expectDeny;
  if (!ok) bad++;
  console.log(`${ok ? 'ok  ' : 'FAIL'} deny=${denied} ${JSON.stringify(cmd)}`);
}
console.log(bad ? `${bad} FAILED` : 'all passed');
process.exit(bad ? 1 : 0);

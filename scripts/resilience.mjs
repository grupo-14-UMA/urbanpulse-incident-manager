// Stops each dependency of the system with load running, and checks that it degrades as DD-001 (section 7.4) says
// and recovers without losing anything. Usage and report: docs/benchmarks/resilience.md.
import { execFile } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { fileURLToPath } from 'node:url';
import { promisify } from 'node:util';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const outageSeconds = positiveNumber('OUTAGE_SECONDS', 60);
const reportsPerSecond = positiveNumber('REPORTS_PER_SECOND', 2);
// Leaves the containers and their data at the end, and the next run with KEEP=1 uses them.
const keep = process.env.KEEP === '1';
const warmSeconds = 10;
// With everything running, an entry and a context must arrive within seconds.
const normalDelayMs = 10_000;
const recoveryLimitMs = positiveNumber('RECOVERY_SECONDS', 180) * 1000;
const startLimitMs = 120_000;
// Prometheus scrapes every 15 s, and the backend counts the pending events every 15 s.
const metricDelayMs = 45_000;

const ports = {
  DB_PORT: 35432, AUDIT_DB_PORT_HOST: 35433, CONTEXT_DB_PORT: 35434, SERVER_PORT: 38080, MANAGEMENT_PANEL_PORT: 38081,
  RABBITMQ_PORT: 35672, RABBITMQ_MANAGEMENT_PORT: 35673, REDIS_PORT: 36379, PROMETHEUS_PORT: 39090,
};
const baseUrl = `http://localhost:${ports.MANAGEMENT_PANEL_PORT}`;
const photo = readFileSync(resolve(root, 'load-tests/fixtures/photo.jpg'));
const credentials = { password: 'urbanpulse-dev' };

const routes = [
  { service: 'backend', path: '/api/incidents?size=1', role: 'operator' },
  { service: 'backend', path: '/api/dashboard/indicators', role: 'operator' },
  { service: 'context', path: '/api/context/datasets', role: 'operator' },
  { service: 'audit', path: '/api/audit/entries?size=1', role: 'auditor' },
];

// log and metric: how the failure is seen. The line must appear, and the value must be higher than before the outage.
const cases = {
  audit: {
    expected: 'Las operaciones no lo notan; `/api/audit/` responde 503; los eventos esperan en la cola',
    log: { service: 'panel', label: '503 sin `requestId`', matches: line => unavailableRoute(line, '/api/audit/') },
    metric: { label: '`probe_success` = 0', query: '1 - probe_success{instance=~".*audit.*"}' },
    recovered: since => auditedUntil(since),
  },
  context: {
    expected: 'Las operaciones no lo notan; `/api/context/` responde 503; los eventos esperan en la cola',
    log: { service: 'panel', label: '503 sin `requestId`', matches: line => unavailableRoute(line, '/api/context/') },
    metric: { label: '`probe_success` = 0', query: '1 - probe_success{instance=~".*context.*"}' },
    delaysContexts: true,
    recovered: () => contextsFinished(),
  },
  rabbitmq: {
    expected: 'Las operaciones no lo notan; los eventos esperan en el outbox',
    log: { service: 'backend', label: '`Event publishing failed`', matches: line => line.message === 'Event publishing failed' },
    metric: { label: '`outbox_pending`', query: 'outbox_pending' },
    delaysContexts: true,
    recovered: async since => await auditedUntil(since) && contextsFinished(),
  },
  redis: {
    expected: 'Las operaciones no lo notan; los indicadores se calculan y el tiempo se pide sin caché',
    log: { service: 'context', label: '`Weather cache failed`', matches: line => line.message === 'Weather cache failed' },
    metric: { label: '`context_weather_cache_total{result="error"}`', query: 'context_weather_cache_total{result="error"}' },
    // Redis starts empty: a key means that the services write to it again.
    recovered: async () => Number(await redis('dbsize')) > 0,
  },
  openweathermap: {
    expected: 'El registro no lo nota; el contexto queda `PENDING` y termina sin tiempo (`PARTIAL`) o con él (`COMPLETE`)',
    log: { service: 'context', label: '`Weather request failed`', matches: line => line.message === 'Weather request failed' },
    metric: { label: '`context_weather_calls_total` con error', query: 'sum(context_weather_calls_total{result!="success"})' },
    // Cached weather would hide the outage.
    afterStop: () => redis('flushall'),
    allowPartial: true,
    recovered: async () => {
      const report = await submitReport();
      return Boolean(await until(async () => (await contextOf(report.incidentId)) === 'COMPLETE', 5_000));
    },
  },
  cloudinary: {
    expected: 'Registrar y validar no lo notan; subir una foto responde 503',
    log: { service: 'backend', label: '`Request rejected` con 503', matches: line => line.message === 'Request rejected' && Number(line.status) === 503 },
    metric: { label: '`photos_upload_total` con error', query: 'sum(photos_upload_total{result!="stored"})' },
    photosFail: true,
    recovered: async () => (await uploadPhoto(await submitReport())).status === 201,
  },
};

let tokens = {};
let failures = [];
/** What the load did in the current case. */
let load;

function positiveNumber(name, fallback) {
  const value = Number(process.env[name] || fallback);
  if (!Number.isFinite(value) || value <= 0) throw new Error(`${name} must be a positive number`);
  return value;
}

function check(ok, message) {
  if (!ok) {
    failures.push(message);
    console.log(`  FAIL  ${message}`);
  }
  return ok;
}

async function compose(...args) {
  const { stdout } = await promisify(execFile)('docker', ['compose', '-p', 'urbanpulse-resilience',
    '-f', 'docker-compose.yml', '-f', 'docker-compose.resilience.yml', '--env-file', '.env.example',
    '--profile', 'observability', ...args],
  { cwd: root, env: { ...process.env, ...ports }, maxBuffer: 256 * 1024 * 1024 });
  return stdout.trim();
}

const redis = command => compose('exec', '-T', 'redis', 'sh', '-c', `REDISCLI_AUTH=$REDIS_PASSWORD redis-cli ${command}`);

async function rows(service, sql) {
  const output = await compose('exec', '-T', service, 'sh', '-c',
    'psql -v ON_ERROR_STOP=1 -XAt -F " " -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "$1"', 'sh', sql);
  return output === '' ? [] : output.split('\n').map(row => row.split(' '));
}

/** Waits until the condition holds. Returns the milliseconds it took, or null after the limit. */
async function until(condition, limitMs) {
  const startedAt = performance.now();
  for (;;) {
    if (await condition()) return performance.now() - startedAt || 1;
    if (performance.now() - startedAt > limitMs) return null;
    await sleep(500);
  }
}

// Requests: everything goes through Nginx, like the clients.

async function request(method, path, role, body) {
  const json = body !== undefined && !(body instanceof FormData);
  const startedAt = performance.now();
  try {
    const response = await fetch(baseUrl + path, {
      method,
      headers: { ...(tokens[role] && { Authorization: `Bearer ${tokens[role]}` }), ...(json && { 'Content-Type': 'application/json' }) },
      body: json ? JSON.stringify(body) : body,
      signal: AbortSignal.timeout(20_000),
    });
    const text = await response.text();
    return { status: response.status, text, ms: performance.now() - startedAt };
  }
  catch (error) {
    return { status: 0, text: String(error), ms: performance.now() - startedAt };
  }
}

async function requireOk(pending, expected, what) {
  const response = await pending;
  if (response.status !== expected) throw new Error(`${what}: ${response.status} ${response.text}`);
  return JSON.parse(response.text);
}

async function logIn() {
  const citizen = { name: 'Ciudadano de prueba', email: 'ciudadano.resiliencia@urbanpulse.test', ...credentials };
  const registered = await request('POST', '/api/auth/register', null, citizen);
  // 409: the account of an earlier run with KEEP=1.
  if (![201, 409].includes(registered.status)) throw new Error(`register: ${registered.status} ${registered.text}`);
  const emails = { citizen: citizen.email, operator: 'operador@urbanpulse.test', auditor: 'auditor@urbanpulse.test' };
  for (const [role, email] of Object.entries(emails)) {
    tokens[role] = (await requireOk(request('POST', '/api/auth/login', null, { email, ...credentials }), 200, 'login')).token;
  }
}

/** Anywhere in Málaga, so that few reports share the weather of a cell. */
const newReport = () => ({
  title: 'Incidencia de la prueba de resiliencia',
  description: 'Registrada con una dependencia caída.',
  latitude: 36.66 + Math.random() * 0.09,
  longitude: -4.56 + Math.random() * 0.2,
  categoryId: 1,
});

async function submitReport() {
  const report = await requireOk(request('POST', '/api/reports', 'citizen', newReport()), 201, 'report');
  load?.incidents.add(report.incidentId);
  return report;
}

const validate = incidentId => request('POST', `/api/incidents/${incidentId}/validate`, 'operator');

function uploadPhoto(report) {
  const form = new FormData();
  form.append('photos', new Blob([photo], { type: 'image/jpeg' }), 'photo.jpg');
  return request('POST', `/api/reports/${report.id}/photos`, 'citizen', form);
}

/** The status of the context, or null if it does not exist or the service does not answer. */
async function contextOf(incidentId) {
  const response = await request('GET', `/api/context/incidents/${incidentId}`, 'operator');
  return response.status === 200 ? JSON.parse(response.text).status : null;
}

// Load: a citizen registers, an operator validates and one in five reports gets a photo.

function startLoad() {
  const current = { incidents: new Set(), operations: [], running: new Set(), phase: 'before' };
  let sent = 0;
  const note = (operation, phase, expected, response) => {
    current.operations.push({ operation, phase, ok: response.status === expected, ...response });
    return response.status === expected;
  };
  const flow = async withPhoto => {
    // The phase in which each request starts.
    let phase = current.phase;
    const reported = await request('POST', '/api/reports', 'citizen', newReport());
    if (!note('report', phase, 201, reported)) return;
    const report = JSON.parse(reported.text);
    current.incidents.add(report.incidentId);
    phase = current.phase;
    note('validate', phase, 200, await validate(report.incidentId));
    if (withPhoto) {
      phase = current.phase;
      note('photo', phase, 201, await uploadPhoto(report));
    }
  };
  const timer = setInterval(() => {
    const running = flow(sent++ % 5 === 0).finally(() => current.running.delete(running));
    current.running.add(running);
  }, 1000 / reportsPerSecond);
  current.stop = async () => {
    clearInterval(timer);
    await Promise.all(current.running);
  };
  return current;
}

// Checks.

/** Every event of the outbox against the entries, by id and instant. */
async function compareAudit(occurredUntil) {
  const events = await rows('db', `SELECT "id", extract(epoch FROM "occurred_at") FROM "OutboxEvent"${
    occurredUntil ? ` WHERE "occurred_at" <= '${occurredUntil.toISOString()}'` : ''}`);
  const entries = new Map();
  for (const [eventId, instant] of await rows('db-audit', 'SELECT event_id, extract(epoch FROM occurred_at) FROM audit_entry')) {
    entries.set(eventId, [...(entries.get(eventId) ?? []), instant]);
  }
  const found = events.map(([id, instant]) => ({ instant, entries: entries.get(id) ?? [] }));
  return {
    events: events.length,
    missing: found.filter(event => event.entries.length === 0).length,
    repeated: found.filter(event => event.entries.length > 1).length,
    moved: found.filter(event => event.entries.some(instant => instant !== event.instant)).length,
  };
}

const auditedUntil = async instant => (await compareAudit(instant)).missing === 0;

async function contextStatuses(incidents) {
  const stored = new Map(await rows('db-context', 'SELECT incident_id, status FROM incident_context'));
  const counts = { missing: 0, PENDING: 0, PARTIAL: 0, COMPLETE: 0 };
  for (const incident of incidents) counts[stored.get(incident) ?? 'missing']++;
  return counts;
}

const allFinished = counts => counts.missing + counts.PENDING === 0;

/** The incidents registered until the component came back. */
const contextsFinished = async () => allFinished(await contextStatuses(load.beforeRecovery));

function unavailableRoute(line, prefix) {
  return line.status === 503 && line.path.startsWith(prefix) && line.requestId === '';
}

async function logLines(since, { service, matches }) {
  const output = await compose('logs', '--no-log-prefix', '--since', since.toISOString(), service);
  return output.split('\n').filter(text => {
    try {
      return matches(JSON.parse(text));
    }
    catch {
      return false;
    }
  }).length;
}

async function prometheus(query) {
  const response = await fetch(`http://localhost:${ports.PROMETHEUS_PORT}/api/v1/query?query=${encodeURIComponent(query)}`);
  const result = (await response.json()).data.result;
  return Math.max(0, ...result.map(series => Number(series.value[1])));
}

async function checkRoutes(stopped) {
  await Promise.all(routes.map(async route => {
    const expected = route.service === stopped ? 503 : 200;
    const response = await request('GET', route.path, route.role);
    check(response.status === expected, `${route.path}: expected ${expected}, got ${response.status}`);
  }));
}

/** With everything running: a validation reaches the audit log and a new report gets its context. */
async function checkWorking() {
  const report = await submitReport();
  await requireOk(validate(report.incidentId), 200, 'validate');
  const audited = await until(async () => {
    const response = await request('GET', `/api/audit/entries?incidentId=${report.incidentId}&type=IncidentStatusChanged`, 'auditor');
    return response.status === 200 && JSON.parse(response.text).items.some(entry => entry.after?.status === 'VALIDATED');
  }, normalDelayMs);
  check(audited !== null, 'the validation is not in GET /api/audit/entries');
  const enriched = await until(async () => (await contextOf(report.incidentId)) === 'COMPLETE', normalDelayMs);
  check(enriched !== null, 'the new report has no complete context');
  await checkRoutes(null);
}

// Phases of the load: before, stopping, during, recovering and after. A photo may be stored until the component has stopped.
const photosMayFail = ['stopping', 'during', 'recovering'];

function checkOperations(definition) {
  const summary = {};
  for (const { operation, phase, ok, status, text, ms } of load.operations) {
    const group = summary[`${operation} ${phase}`] ??= { total: 0, failed: 0, maxMs: 0 };
    group.total++;
    group.maxMs = Math.max(group.maxMs, Math.round(ms));
    if (ok) continue;
    group.failed++;
    const allowed = definition.photosFail && operation === 'photo' && photosMayFail.includes(phase) && status === 503;
    check(allowed, `${operation} ${phase}: ${status} ${text.slice(0, 200)}`);
  }
  for (const operation of ['report', 'validate', 'photo']) {
    check(summary[`${operation} during`]?.total > 0, `no ${operation} was sent during the outage`);
  }
  if (definition.photosFail) {
    const photos = summary['photo during'];
    check(photos?.failed === photos?.total, 'a photo was stored without Cloudinary');
  }
  return summary;
}

async function runCase(name) {
  const definition = cases[name];
  failures = [];
  console.log(`\n${name}`);
  load = startLoad();
  const result = { name, expected: definition.expected };
  let stopped = false;
  try {
    await checkWorking();
    await sleep(warmSeconds * 1000);

    const metricBefore = await prometheus(definition.metric.query);
    const stoppedAt = new Date();
    load.phase = 'stopping';
    stopped = true;
    await compose('stop', name);
    load.phase = 'during';
    await definition.afterStop?.();
    const downAt = performance.now();
    while (performance.now() - downAt < outageSeconds * 1000) {
      await checkRoutes(name);
      await sleep(5_000);
    }
    result.waiting = (await compareAudit()).missing;
    result.contexts = await contextStatuses(load.incidents);
    if (!definition.delaysContexts) {
      // The newest reports may still be on their way.
      const settled = [...load.incidents].slice(0, -Math.ceil(reportsPerSecond * normalDelayMs / 1000));
      check((await contextStatuses(settled)).missing === 0, 'an incident has no context at all');
    }
    const shown = await until(async () => await prometheus(definition.metric.query) > metricBefore, metricDelayMs);
    check(shown !== null, `Prometheus does not show the outage: ${definition.metric.query}`);

    load.beforeRecovery = new Set(load.incidents);
    const startedAt = new Date();
    load.phase = 'recovering';
    await compose('start', name);
    stopped = false;
    const waited = await until(() => definition.recovered(startedAt), recoveryLimitMs);
    check(waited !== null, `not recovered after ${recoveryLimitMs / 1000} s`);
    result.recoverySeconds = waited === null ? null : (Date.now() - startedAt) / 1000;
    load.phase = 'after';
    result.logLines = await logLines(stoppedAt, definition.log);
    check(result.logLines > 0, `no log line of ${definition.log.service} shows the outage`);

    await checkWorking();
  }
  catch (error) {
    check(false, error.message);
  }
  try {
    // After an error, the next cases need it too.
    if (stopped) await compose('start', name);
    await load.stop();
    await checkNothingLost(definition, result);
  }
  catch (error) {
    check(false, error.message);
  }
  result.operations = checkOperations(definition);
  result.failures = failures;
  console.log(`  ${JSON.stringify(result)}`);
  return result;
}

async function checkNothingLost(definition, result) {
  await until(async () => await auditedUntil() && allFinished(await contextStatuses(load.incidents)), recoveryLimitMs);
  result.audit = await compareAudit();
  for (const problem of ['missing', 'repeated', 'moved']) {
    check(result.audit[problem] === 0, `${result.audit[problem]} events of the outbox are ${problem} in the audit log`);
  }
  result.finalContexts = await contextStatuses(load.incidents);
  check(allFinished(result.finalContexts), `contexts not finished: ${JSON.stringify(result.finalContexts)}`);
  check(definition.allowPartial || result.finalContexts.PARTIAL === 0, `${result.finalContexts.PARTIAL} contexts have no weather`);
  const queues = (await compose('exec', '-T', 'rabbitmq', 'rabbitmqctl', '-q', '--no-table-headers', 'list_queues', 'name', 'messages'))
    .split('\n').map(row => row.split('\t'));
  const dead = queues.filter(([queue, messages]) => queue.endsWith('.dlq') && Number(messages) > 0);
  check(dead.length === 0, `dead-lettered events: ${dead.join(' ')}`);
}

function table(results) {
  const lines = results.map(result => {
    const { operations, audit, finalContexts, contexts } = result;
    const count = (operation, field) => operations[`${operation} during`]?.[field] ?? 0;
    const happened = [
      `${count('report', 'total')} reportes y ${count('validate', 'total')} validaciones durante la caída, ${count('report', 'failed') + count('validate', 'failed')} fallidos`,
      `${count('photo', 'total')} fotos, ${count('photo', 'failed')} con error`,
      `al acabar la caída, ${result.waiting ?? '?'} eventos sin auditar y ${contexts ? contexts.missing + contexts.PENDING : '?'} incidencias sin contexto terminado`,
      `al final, ${audit?.missing ?? '?'} de ${audit?.events ?? '?'} eventos sin auditar y contextos ${finalContexts?.COMPLETE ?? '?'} \`COMPLETE\` y ${finalContexts?.PARTIAL ?? '?'} \`PARTIAL\``,
    ].join('; ');
    const recovery = result.recoverySeconds == null ? 'No' : `${result.recoverySeconds.toFixed(0)} s`;
    const { log, metric } = cases[result.name];
    const seen = `Log de \`${log.service}\`: ${log.label} (${result.logLines ?? 0} líneas). Métrica: ${metric.label}`;
    return `| ${result.name} | ${result.expected} | ${happened} | ${seen} | ${recovery} | ${result.failures.length === 0 ? 'Sí' : 'No'} |`;
  });
  return ['| Caso | Qué se esperaba | Qué pasó | Cómo se ve | Recuperación | Cumple |', '| --- | --- | --- | --- | ---: | --- |', ...lines].join('\n');
}

async function commit() {
  const git = async (...args) => (await promisify(execFile)('git', args, { cwd: root })).stdout.trim();
  const changed = await git('status', '--porcelain', '--', 'src', 'scripts', 'docker-compose.yml', 'docker-compose.resilience.yml');
  return await git('rev-parse', '--short', 'HEAD') + (changed ? ' with uncommitted changes' : '');
}

async function main() {
  const selected = process.argv.length > 2 ? process.argv.slice(2) : Object.keys(cases);
  const unknown = selected.filter(name => !(name in cases));
  if (unknown.length > 0) throw new Error(`Unknown case: ${unknown.join(', ')}; expected ${Object.keys(cases).join(', ')}`);
  const clean = () => compose('down', '--volumes', '--remove-orphans');
  process.once('SIGINT', () => {
    console.log('\nInterrupted');
    (keep ? Promise.resolve() : clean()).finally(() => process.exit(130));
  });
  const measured = await commit();
  console.log(`Commit ${measured}, outages of ${outageSeconds} s, ${reportsPerSecond} reports/s`);
  const results = [];
  try {
    if (!keep) await clean();
    await compose('up', '-d', '--build', '--wait', 'backend', 'context', 'audit', 'rabbitmq', 'redis', 'panel',
      'openweathermap', 'cloudinary', 'prometheus', 'blackbox-exporter');
    await logIn();
    // The context service consumes events once it has tried to download the open datasets.
    const first = await submitReport();
    if (await until(async () => (await contextOf(first.incidentId)) === 'COMPLETE', startLimitMs) === null) {
      throw new Error('The context service does not process events');
    }
    for (const name of selected) results.push(await runCase(name));
  }
  finally {
    if (keep) console.log('\nKEEP=1: the containers of urbanpulse-resilience are still running');
    else await clean();
  }
  console.log(`\nCommit ${measured}\n\n${table(results)}\n`);
  const failed = results.filter(result => result.failures.length > 0);
  for (const { name, failures: messages } of failed) console.log(`${name}:\n${messages.map(message => `  - ${message}`).join('\n')}`);
  process.exitCode = failed.length > 0 ? 1 : 0;
}

await main();

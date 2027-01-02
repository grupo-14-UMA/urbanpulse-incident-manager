import http from 'k6/http';
import { Counter, Rate, Trend } from 'k6/metrics';
import { api, auth, centres, get, login, measured, post, summary, url, viewport } from './lib/harness.js';

// Experiment 3: urban incident spike. Heavy rain in Málaga: many citizens register incidents in a few
// flood-prone areas while the operators keep reading the map.
//   readers: constant rate of map readings during the 8 minutes.
//   rain:    starts after 1 minute, goes up in 30 s, holds for 2 minutes and goes down in 30 s.
// The 4 minutes after the rain show whether the service recovers.
const warmup = __ENV.WARMUP === '1';
// The default rates come from experiment 2: at 20 requests/s, its highest rate without dropped
// iterations, 12 are map readings and 1 is a registration.
const readRate = positiveInteger('READ_RATE', 10);
const registerRate = positiveInteger('REGISTER_RATE', 2);
// Seconds of each minute of the experiment. The short mode compresses it without changing its shape.
const minute = positiveInteger('MINUTE_SECONDS', 60);
const seconds = minutes => Math.max(1, Math.round(minutes * minute));
const rainStart = seconds(1), ramp = seconds(0.5), hold = seconds(2), total = seconds(8);
const maxActors = 200;

// Campanillas and Churriana, in the lowlands of the Guadalhorce, and El Palo, crossed by streams.
const floodedAreas = [centres[11], centres[10], centres[7]];
const floodCategories = ['limpieza', 'tráfico y semáforos', 'otros'];
const floodTitles = ['Alcantarilla obstruida por la lluvia', 'Calle inundada', 'Tráfico cortado por el agua'];

const phases = ['before', 'rain_up', 'rain_hold', 'rain_down', 'after'];
const operations = ['map', 'register'];
const phaseMetrics = {};
for (const phase of phases) {
  for (const operation of operations) {
    if (operation === 'register' && ['before', 'after'].includes(phase)) continue;
    const name = `exp3_${phase}_${operation}`;
    phaseMetrics[`${phase}|${operation}`] = {
      duration: new Trend(`${name}_duration`, true),
      requests: new Counter(`${name}_requests`),
      errors: new Rate(`${name}_errors`),
    };
  }
}

function positiveInteger(name, fallback) {
  const value = Number(__ENV[name] || fallback);
  if (!Number.isInteger(value) || value < 1) throw new Error(`${name} must be a positive integer`);
  return value;
}

// Enough VUs to keep the rate with answers of 5 s, and up to 20 s before dropping iterations.
function allocation(rate) {
  const preAllocatedVUs = Math.min(maxActors, Math.max(10, rate * 5));
  return { preAllocatedVUs, maxVUs: Math.min(maxActors, Math.max(preAllocatedVUs, rate * 20)) };
}

const scenarios = warmup ? {
  readers: { executor: 'constant-arrival-rate', exec: 'readMap', rate: readRate, timeUnit: '1s',
    duration: __ENV.DURATION || '30s', ...allocation(readRate) },
  rain: { executor: 'constant-arrival-rate', exec: 'registerIncident', rate: registerRate, timeUnit: '1s',
    duration: __ENV.DURATION || '30s', ...allocation(registerRate) },
} : {
  readers: { executor: 'constant-arrival-rate', exec: 'readMap', rate: readRate, timeUnit: '1s',
    duration: `${total}s`, ...allocation(readRate) },
  rain: { executor: 'ramping-arrival-rate', exec: 'registerIncident', startTime: `${rainStart}s`,
    startRate: 0, timeUnit: '1s', ...allocation(registerRate),
    stages: [
      { duration: `${ramp}s`, target: registerRate },
      { duration: `${hold}s`, target: registerRate },
      { duration: `${ramp}s`, target: 0 },
    ] },
};

export const options = {
  summaryTrendStats: ['avg', 'min', 'med', 'max', 'p(90)', 'p(95)', 'p(99)'],
  setupTimeout: '3m',
  scenarios,
  tags: { experiment: 'exp3', size: __ENV.SIZE || '1m', repetition: __ENV.REPETITION || '1',
    rate: `${readRate}-${registerRate}`,
    commit: __ENV.GIT_COMMIT || 'unknown' },
  thresholds: warmup ? {} : {
    'http_req_failed{stage:measured}': ['rate<0.01'],
    'checks{stage:measured}': ['rate>0.99'],
    // RQ03 and RQ01 of the DD-001.
    'http_req_duration{name:/api/incidents/map,stage:measured,expected_response:true}': ['p(95)<1000'],
    [`http_req_duration{name:${api.register},stage:measured,expected_response:true}`]: ['p(95)<500'],
    dropped_iterations: ['count==0'],
    // k6 only writes a tagged sub-metric to the summary when it has a threshold: these always pass.
    'dropped_iterations{scenario:readers}': ['count>=0'],
    'dropped_iterations{scenario:rain}': ['count>=0'],
  },
};

export function setup() {
  const actors = (role, count) => Array.from({ length: count },
    (_, i) => login(`${role}.bench.${String(i + 1).padStart(3, '0')}@urbanpulse.test`));
  const operators = actors('operador', allocation(readRate).preAllocatedVUs);
  const citizens = actors('ciudadano', allocation(registerRate).preAllocatedVUs);
  const response = http.get(url('/api/categories'), { headers: auth(operators[0]), tags: { name: '/api/categories', stage: 'setup' } });
  const categoryIds = floodCategories.map(name => response.json().find(category => category.name === name)?.id);
  if (categoryIds.includes(undefined)) throw new Error('A category of the flood incidents is missing');
  return { operators, citizens, categoryIds, startedAt: Date.now() };
}

function currentPhase(startedAt) {
  const elapsed = (Date.now() - startedAt) / 1000;
  if (elapsed < rainStart) return 'before';
  if (elapsed < rainStart + ramp) return 'rain_up';
  if (elapsed < rainStart + ramp + hold) return 'rain_hold';
  if (elapsed < rainStart + 2 * ramp + hold) return 'rain_down';
  return 'after';
}

function record(operation, phase, response, expected, route) {
  measured(response, expected, route, { operation, load_stage: phase });
  if (warmup) return;
  // The first or the last registration can fall just outside the rain: the boundary is the clock of k6.
  const metrics = phaseMetrics[`${phase}|${operation}`]
    || phaseMetrics[`${phase === 'before' ? 'rain_up' : 'rain_down'}|${operation}`];
  const ok = response.status === expected;
  if (ok) metrics.duration.add(response.timings.duration);
  metrics.requests.add(1);
  metrics.errors.add(!ok);
}

export function readMap(state) {
  const route = '/api/incidents/map';
  const phase = currentPhase(state.startedAt);
  const response = get(`${route}?${viewport(__VU, __ITER)}`, state.operators[__VU % state.operators.length], route,
    { operation: 'map', load_stage: phase });
  record('map', phase, response, 200, route);
}

export function registerIncident(state) {
  const phase = currentPhase(state.startedAt);
  const kind = (__VU + __ITER) % floodTitles.length;
  const [lat, lon] = floodedAreas[(__VU * 7 + __ITER) % floodedAreas.length];
  const body = JSON.stringify({
    title: floodTitles[kind],
    description: 'Incidencia sintética registrada durante el pico de lluvia.',
    latitude: lat + (Math.random() - 0.5) * 0.01, longitude: lon + (Math.random() - 0.5) * 0.01,
    categoryId: state.categoryIds[kind],
  });
  const response = post(api.register, state.citizens[__VU % state.citizens.length], body, api.register,
    'application/json', { operation: 'register', load_stage: phase });
  record('register', phase, response, 201, api.register);
}

export function handleSummary(data) {
  const files = summary(data, {
    measurementDurationMs: total * 1000,
    rates: { readsPerSecond: readRate, registrationsPerSecond: registerRate },
    phaseSeconds: { before: rainStart, rain_up: ramp, rain_hold: hold, rain_down: ramp,
      after: total - rainStart - 2 * ramp - hold },
  });
  return warmup ? files : { ...files, stdout: phaseTable(data) };
}

function phaseTable(data) {
  const number = value => (Number.isFinite(value) ? value.toFixed(1) : '-').padStart(9);
  const rows = Object.keys(phaseMetrics).map(key => {
    const [phase, operation] = key.split('|');
    const values = suffix => data.metrics[`exp3_${phase}_${operation}_${suffix}`]?.values ?? {};
    return phase.padEnd(10) + operation.padEnd(9) + number(values('requests').count ?? 0) + number(values('duration').med)
      + number(values('duration')['p(95)']) + number(values('duration')['p(99)']) + number(values('errors').rate * 100);
  });
  const dropped = scenario => data.metrics[`dropped_iterations{scenario:${scenario}}`]?.values.count ?? 0;
  return `\nphase     operation requests   p50 ms   p95 ms   p99 ms  errors %\n${rows.join('\n')}\n`
    + `dropped iterations: readers ${dropped('readers')}, rain ${dropped('rain')}\n`;
}

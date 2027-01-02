import http from 'k6/http';
import { check } from 'k6';
import { Counter, Rate, Trend } from 'k6/metrics';
import { api, apiName, auth, centres, login, outcome, url, viewport } from './lib/harness.js';

const variant = __ENV.VARIANT || '2a';
const rate = Number(__ENV.RATE || 25);
const warmup = __ENV.WARMUP === '1';
const operationWeights = [
  ['map', 60], ['list', 15], ['detail', 10], ['mine', 5], ['assigned', 5], ['create', 5],
];
const maxActors = 200;
const size = __ENV.SIZE || '1m';
const incidentCount = ({ '1k': 1_000, '10k': 10_000, '100k': 100_000, '1m': 1_000_000 })[size];
if (!incidentCount) throw new Error(`Unknown SIZE: ${size}`);
const syntheticCitizenCount = Math.min(1_000, Math.ceil(incidentCount / 1_000));
const requests = new Counter('exp2_requests');
const requestDuration = new Trend('exp2_request_duration', true);
const requestErrors = new Rate('exp2_request_errors');
const stageOperations = variant === '2a'
  ? ['10-vus', '25-vus', '50-vus', '100-vus']
  : variant === '2b'
    ? [`rate-${rate}-iter-s`]
    : ['rate-10-to-50', 'rate-50-to-150', 'rate-150-to-300'];
const metricsByPair = new Map();
for (const stage of stageOperations) {
  for (const [operation] of operationWeights) {
    const key = `${stage}|${operation}`;
    const metricStage = stage.replaceAll('-', '_');
    metricsByPair.set(key, {
      requests: new Counter(`exp2_${metricStage}_${operation}_requests`),
      duration: new Trend(`exp2_${metricStage}_${operation}_duration`, true),
      errors: new Rate(`exp2_${metricStage}_${operation}_errors`),
    });
  }
}

function arrivalVUs(targetRate) {
  const preAllocatedVUs = Math.min(maxActors, Math.max(10, targetRate));
  return { preAllocatedVUs, maxVUs: Math.min(maxActors, Math.max(preAllocatedVUs, targetRate * 2)) };
}

function scenarioFor(variantName) {
  if (warmup) return {
    warmup: { executor: 'constant-vus', vus: 10, duration: __ENV.DURATION || '30s' },
  };
  if (variantName === '2a') return {
    saturation: {
      executor: 'ramping-vus',
      startVUs: 0,
      stages: [
        { duration: '30s', target: 10 }, { duration: '2m', target: 10 },
        { duration: '30s', target: 25 }, { duration: '2m', target: 25 },
        { duration: '30s', target: 50 }, { duration: '2m', target: 50 },
        { duration: '30s', target: 100 }, { duration: '2m', target: 100 },
        { duration: '30s', target: 0 },
      ],
      gracefulRampDown: '30s',
      tags: { variant: '2a' },
    },
  };
  if (variantName === '2b') {
    if (!Number.isInteger(rate) || rate < 10 || rate > 200) throw new Error('RATE must be an integer from 10 to 200');
    const allocation = arrivalVUs(rate);
    return {
      capacity: {
        executor: 'constant-arrival-rate', rate, timeUnit: '1s', duration: __ENV.DURATION || '2m',
        ...allocation, tags: { variant: '2b', rate: String(rate) },
      },
    };
  }
  if (variantName === '2c') {
    const allocation = arrivalVUs(100);
    return {
      exploratory: {
        executor: 'ramping-arrival-rate',
        startRate: 10,
        timeUnit: '1s',
        stages: [
          { duration: '1m', target: 50 },
          { duration: '1m', target: 150 },
          { duration: '1m', target: 300 },
        ],
        ...allocation,
        tags: { variant: '2c' },
      },
    };
  }
  throw new Error(`Unknown VARIANT: ${variantName}; expected 2a, 2b or 2c`);
}

const scenario = scenarioFor(variant);
const rampingVusStages = [
  { label: '10-vus', start: 30, end: 150 },
  { label: '25-vus', start: 180, end: 300 },
  { label: '50-vus', start: 330, end: 450 },
  { label: '100-vus', start: 480, end: 600 },
];

function phaseTag(startedAt) {
  if (warmup) return 'warmup';
  const seconds = (Date.now() - startedAt) / 1000;
  if (variant === '2a') {
    const active = rampingVusStages.find(stage => seconds >= stage.start && seconds < stage.end);
    return active?.label || (seconds < 30 ? 'ramp-to-10' : seconds < 180 ? 'ramp-to-25' : seconds < 330 ? 'ramp-to-50' : seconds < 480 ? 'ramp-to-100' : 'ramp-down');
  }
  if (variant === '2b') return `rate-${rate}-iter-s`;
  if (seconds < 60) return 'rate-10-to-50';
  if (seconds < 120) return 'rate-50-to-150';
  if (seconds < 180) return 'rate-150-to-300';
  return 'ramp-down';
}

export const options = {
  summaryTrendStats: ['avg', 'min', 'med', 'max', 'p(95)', 'p(99)'],
  scenarios: scenario,
  tags: {
    experiment: 'exp2', size, repetition: __ENV.REPETITION || '1',
    commit: __ENV.GIT_COMMIT || 'unknown', variant, ...(variant === '2b' ? { rate: String(rate) } : {}),
  },
  thresholds: warmup ? {} : {
    'http_req_failed{stage:measured}': ['rate<0.01'],
    'checks{stage:measured}': ['rate>0.99'],
    'http_req_duration{name:/api/incidents/map,stage:measured,expected_response:true}': ['p(95)<5000'],
    ...(variant === '2a' ? {} : { dropped_iterations: ['count==0'] }),
  },
};

function setupGet(route, token, template = route) {
  const response = http.get(url(route), {
    headers: auth(token), tags: { name: template, stage: 'setup', experiment: 'exp2' },
  });
  if (!check(response, { [`setup ${template}: 200`]: r => r.status === 200 }, { stage: 'setup' })) {
    throw new Error(`${template}: setup returned ${response.status}`);
  }
  return response.json();
}

export function setup() {
  const actorCount = warmup ? 10 : variant === '2a' ? 100 : variant === '2b'
    ? arrivalVUs(rate).preAllocatedVUs : arrivalVUs(100).preAllocatedVUs;
  const operators = [], technicians = [], citizens = [];
  for (let i = 1; i <= actorCount; i++) {
    operators.push(login(`operador.bench.${String(i).padStart(3, '0')}@urbanpulse.test`));
    technicians.push(login(`tecnico.bench.${String(i).padStart(3, '0')}@urbanpulse.test`));
    const syntheticNumber = ((i - 1) % syntheticCitizenCount) + 1;
    citizens.push(login(`ciudadano.sintetico.${String(syntheticNumber).padStart(6, '0')}@urbanpulse.test`));
  }
  const categories = setupGet('/api/categories', operators[0]);
  const firstPage = setupGet('/api/incidents?size=100&sortBy=createdAt&sortDirection=desc', operators[0], '/api/incidents');
  if (!Array.isArray(firstPage.incidents) || firstPage.incidents.length === 0) {
    throw new Error('The benchmark dataset must contain incidents for the detail operation');
  }
  return {
    operators, technicians, citizens,
    incidentIds: firstPage.incidents.map(incident => incident.id),
    categoryIds: categories.map(category => category.id),
    startedAt: Date.now(),
  };
}

function chooseOperation() {
  const selected = Math.random() * 100;
  let cumulative = 0;
  for (const [operation, weight] of operationWeights) {
    cumulative += weight;
    if (selected < cumulative) return operation;
  }
  return 'create';
}

function request(operation, state) {
  const index = (__VU - 1) % state.operators.length;
  const categoryId = state.categoryIds[(__VU + __ITER) % state.categoryIds.length];
  const phase = phaseTag(state.startedAt);
  const tags = { load_stage: phase, operation };
  const [lat, lon] = centres[(__VU * 17 + __ITER) % centres.length];
  let response, route, expected = 200;

  switch (operation) {
    case 'map':
      route = '/api/incidents/map';
      response = http.get(url(`${route}?${viewport(__VU, __ITER)}`), {
        headers: auth(state.operators[index]), tags: { ...tags, name: route, stage: 'measured' },
      });
      break;
    case 'list':
      route = '/api/incidents';
      response = http.get(url(`${route}?status=VALIDATED&categoryId=${categoryId}&createdAfter=2000-01-01T00%3A00%3A00Z&createdBefore=2100-01-01T00%3A00%3A00Z&sortBy=createdAt&sortDirection=desc&size=20`), {
        headers: auth(state.operators[index]), tags: { ...tags, name: route, stage: 'measured' },
      });
      break;
    case 'detail': {
      route = '/api/incidents/{id}';
      const id = state.incidentIds[(__VU + __ITER) % state.incidentIds.length];
      response = http.get(url(`/api/incidents/${id}`), {
        headers: auth(state.operators[index]), tags: { ...tags, name: route, stage: 'measured' },
      });
      break;
    }
    case 'mine':
      route = api.mine;
      response = http.get(url(`${route}?page=0&size=20`), {
        headers: auth(state.citizens[index]), tags: { ...tags, name: route, stage: 'measured' },
      });
      break;
    case 'assigned':
      route = '/api/incidents/assigned';
      response = http.get(url('/api/incidents/assigned?page=0&size=20'), {
        headers: auth(state.technicians[index]), tags: { ...tags, name: route, stage: 'measured' },
      });
      break;
    case 'create': {
      route = api.register; expected = 201;
      const jitter = ((__VU * 997 + __ITER * 37) % 1000) / 1000000;
      const payload = JSON.stringify({
        title: `Exp2 ${__ENV.REPETITION || '1'}-${__VU}-${__ITER}`,
        description: 'Incidencia sintética creada durante el experimento de saturación.',
        latitude: lat + jitter, longitude: lon - jitter, categoryId,
      });
      response = http.post(url(route), payload, {
        headers: { ...auth(state.citizens[index]), 'Content-Type': 'application/json' },
        tags: { ...tags, name: route, stage: 'measured' },
      });
      break;
    }
  }

  const ok = check(response, { [`${operation}: ${expected}`]: result => result.status === expected }, { ...tags, stage: 'measured' });
  const pairMetrics = metricsByPair.get(`${phase}|${operation}`);
  requests.add(1, tags);
  // A failed request can take 0 ms, and would look like a fast one.
  if (ok) requestDuration.add(response.timings.duration, tags);
  requestErrors.add(!ok, tags);
  if (pairMetrics) {
    pairMetrics.requests.add(1);
    if (ok) pairMetrics.duration.add(response.timings.duration);
    pairMetrics.errors.add(!ok);
  }
}

export default function (state) {
  request(chooseOperation(), state);
}

export function handleSummary(data) {
  if (warmup) return {};
  const variantName = __ENV.VARIANT || '2a';
  const rateSuffix = variantName === '2b' ? `-rate-${rate}` : '';
  const run = __ENV.REPETITION || '1';
  const output = `/results/exp2/${size}/${variantName}${rateSuffix}/run-${run}`;
  const allocation = variantName === '2b' ? arrivalVUs(rate) : variantName === '2c' ? arrivalVUs(100) : null;
  const scenarioConfig = variantName === '2b'
    ? { rateIterationsPerSecond: rate, timeUnit: '1s', duration: __ENV.DURATION || '2m', ...allocation }
    : variantName === '2c'
      ? { startRate: 10, stages: [{ duration: '1m', target: 50 }, { duration: '1m', target: 150 }, { duration: '1m', target: 300 }], ...allocation }
      : { executor: 'ramping-vus', holds: [10, 25, 50, 100].map(vus => ({ vus, duration: '2m' })), rampBetweenStages: '30s' };
  const { suffix, thresholdsMet } = outcome(data);
  const result = {
    experiment: 'exp2', variant: variantName, ...(variantName === '2b' ? { rate } : {}),
    size, api: apiName, repetition: run, commit: __ENV.GIT_COMMIT || 'unknown',
    startedAt: new Date().toISOString(), proposedOperationMix: Object.fromEntries(operationWeights),
    scenarioConfig, thresholdsMet,
    limits: { backend: { cpus: 2, memory: '2g' }, db: { cpus: 2, memory: '2g' } },
    metrics: data.metrics, state: data.state,
  };
  return {
    [`${output}/summary.json${suffix}`]: JSON.stringify(result, null, 2),
    [`${output}/summary.html`]: htmlReport(result),
  };
}

function htmlReport(result) {
  const metrics = Object.entries(result.metrics).map(([name, metric]) =>
    `<tr><td>${escapeHtml(name)}</td><td><pre>${escapeHtml(JSON.stringify(metric.values, null, 2))}</pre></td></tr>`).join('');
  return `<!doctype html><meta charset="utf-8"><title>Exp2 ${escapeHtml(result.variant)}</title>` +
    `<h1>Experimento 2: saturación (${escapeHtml(result.variant)})</h1>` +
    `<p>Commit ${escapeHtml(result.commit)}; dataset ${result.size}; repetición ${result.repetition}</p>` +
    `<p>Mezcla propuesta, no medida como tráfico real: ${escapeHtml(JSON.stringify(result.proposedOperationMix))}</p>` +
    `<table><thead><tr><th>Métrica</th><th>Resumen</th></tr></thead><tbody>${metrics}</tbody></table>`;
}

function escapeHtml(value) {
  return String(value).replace(/[&<>"']/g, character => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[character]);
}

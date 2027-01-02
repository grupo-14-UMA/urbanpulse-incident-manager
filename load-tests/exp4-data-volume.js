import { sleep } from 'k6';
import { Trend } from 'k6/metrics';
import { api, get, login, measured, payload, post, summary, viewport } from './lib/harness.js';

// Experiment 4: influence of data volume. Same queries on 1k, 10k, 100k and 1M incidents.
// OPERATION: map (random viewports at 3 zoom levels), list (filtered, sorted, first page),
// cursor (follows nextCursor for CURSOR_PAGES pages, then starts again), create (as in experiment 1,
// to measure what an index costs on writes).
const operation = __ENV.OPERATION;
const warmup = __ENV.WARMUP === '1';
const operations = ['map', 'list', 'cursor', 'create'];
if (!operations.includes(operation)) throw new Error(`Unknown operation: ${operation}`);
const vus = Number(__ENV.VUS || 10);
const duration = __ENV.DURATION || '2m';
const depths = ['01', '02-05', '06-10', '11-20', '21+'];
const cursorPages = Number(__ENV.CURSOR_PAGES || 25);
if (!['1k', '10k', '100k', '1m'].includes(__ENV.SIZE || '1m')) throw new Error(`Unknown SIZE: ${__ENV.SIZE}`);

export const options = {
  summaryTrendStats: ['avg', 'min', 'med', 'max', 'p(90)', 'p(95)', 'p(99)'],
  scenarios: { [operation]: { executor: 'constant-vus', vus, duration } },
  tags: { experiment: __ENV.EXPERIMENT || 'exp4', size: __ENV.SIZE || '1m', variant: __ENV.VARIANT || 'current',
    repetition: __ENV.REPETITION || '1', commit: __ENV.GIT_COMMIT || 'unknown' },
  thresholds: warmup ? {} : {
    'http_req_failed{stage:measured}': ['rate<0.01'],
    'checks{stage:measured}': ['rate>0.99'],
    // k6 only writes a tagged sub-metric to the summary when it has a threshold: these always pass.
    ...(operation === 'cursor' ? Object.fromEntries(depths.map(depth => [`bench_cursor_depth_duration{depth:${depth}}`, ['max>=0']])) : {}),
  },
};

// Latency of the cursor pages by depth, to check it stays flat deep in the result set.
const cursorDepth = new Trend('bench_cursor_depth_duration', true);
const depthBucket = page => (page <= 1 ? '01' : page <= 5 ? '02-05' : page <= 10 ? '06-10' : page <= 20 ? '11-20' : '21+');

export function setup() {
  if (vus > 200) throw new Error('VUS cannot exceed the 200 seeded benchmark actors per role');
  const role = operation === 'create' ? 'ciudadano' : 'operador';
  const actors = [];
  for (let i = 1; i <= vus; i++) actors.push(login(`${role}.bench.${String(i).padStart(3, '0')}@urbanpulse.test`));
  return { actors, now: Date.now() };
}

// Same filters as scripts/bench/explain.sh: VALIDATED, one Categoría, created 7 to 180 days ago.
function filters(state, vu, iteration) {
  const categoryId = ((vu + iteration) % 5) + 1;
  const after = new Date(state.now - 180 * 86400000).toISOString();
  const before = new Date(state.now - 7 * 86400000).toISOString();
  return `status=VALIDATED&categoryId=${categoryId}&createdAfter=${encodeURIComponent(after)}`
    + `&createdBefore=${encodeURIComponent(before)}&sortBy=createdAt&sortDirection=desc&size=20`;
}

let cursor = null;
let page = 0;

export default function (state) {
  const actor = state.actors[__VU - 1];
  let response, route;
  switch (operation) {
    case 'map':
      route = '/api/incidents/map';
      response = get(`${route}?${viewport(__VU, __ITER)}`, actor, route);
      break;
    case 'list':
      route = '/api/incidents';
      response = get(`${route}?${filters(state, __VU, __ITER)}`, actor, route);
      break;
    case 'create':
      route = api.register;
      response = post(route, actor, payload(__VU, __ITER));
      break;
    case 'cursor': {
      route = '/api/incidents';
      page += 1;
      const query = `status=VALIDATED&sortBy=createdAt&sortDirection=desc&size=20${cursor ? `&cursor=${encodeURIComponent(cursor)}` : ''}`;
      response = get(`${route}?${query}`, actor, route);
      if (response.status === 200) cursorDepth.add(response.timings.duration, { depth: depthBucket(page) });
      const body = response.status === 200 ? response.json() : null;
      cursor = body && body.hasMore && page < cursorPages ? body.nextCursor : null;
      if (!cursor) page = 0;
      break;
    }
  }
  measured(response, operation === 'create' ? 201 : 200, route);
  sleep(1);
}

export function handleSummary(data) { return summary(data); }

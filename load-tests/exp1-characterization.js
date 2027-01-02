import http from 'k6/http';
import { check, sleep } from 'k6';
import { api, apiName, auth, get, login, measured, payload, post, summary, url, viewport } from './lib/harness.js';

const operation = __ENV.OPERATION;
const warmup = __ENV.WARMUP === '1';
const operations = ['map', 'list', 'assigned', 'mine', 'detail', 'create', 'validate', 'photos', 'login', 'indicators'];
if (!operations.includes(operation)) throw new Error(`Unknown operation: ${operation}`);
if (operation === 'indicators' && apiName === 'incidents') throw new Error('The measured version has no indicators');
const vus = Number(__ENV.VUS || 10);
const duration = __ENV.DURATION || '2m';
const durationSeconds = (() => {
  const match = duration.match(/^(\d+)(ms|s|m|h)$/);
  if (!match) throw new Error(`Unsupported DURATION: ${duration}`);
  return Number(match[1]) * ({ ms: 0.001, s: 1, m: 60, h: 3600 })[match[2]];
})();
const maxIterationsPerVu = Math.ceil(durationSeconds) + 1;
const incidentCount = ({ '1k': 1_000, '10k': 10_000, '100k': 100_000, '1m': 1_000_000 })[__ENV.SIZE || '1m'];
if (!incidentCount) throw new Error(`Unknown SIZE: ${__ENV.SIZE}`);
const syntheticCitizenCount = Math.min(1_000, Math.ceil(incidentCount / 1_000));
export const options = {
  summaryTrendStats: ['avg', 'min', 'med', 'max', 'p(90)', 'p(95)', 'p(99)'],
  scenarios: { [operation]: { executor: 'constant-vus', vus, duration } },
  tags: { experiment: __ENV.EXPERIMENT || 'exp1', size: __ENV.SIZE || '1m',
    repetition: __ENV.REPETITION || '1', commit: __ENV.GIT_COMMIT || 'unknown' },
  thresholds: warmup ? {} : {
    'http_req_failed{stage:measured}': ['rate<0.01'],
    'checks{stage:measured}': ['rate>0.99'],
    ...(operation === 'map' ? { 'http_req_duration{name:/api/incidents/map,stage:measured,expected_response:true}': ['p(95)<5000'] } : {}),
  },
};

const jpeg = operation === 'photos' ? open('./fixtures/photo.jpg', 'b') : null;

function setupGet(route, token, template = route) {
  const response = http.get(url(route), { headers: auth(token), tags: { name: template, stage: 'setup' } });
  if (!check(response, { [`setup ${template}: 200`]: r => r.status === 200 }, { stage: 'setup' })) throw new Error(`${template}: ${response.status}`);
  return response.json();
}

export function setup() {
  const citizens = [], operators = [], technicians = [];
  if (vus > 200) throw new Error('VUS cannot exceed the 200 seeded benchmark actors per role');
  if (['mine', 'photos'].includes(operation)) {
    const tokensByCitizen = new Map();
    for (let i = 0; i < vus; i++) {
      const citizenNumber = (i % syntheticCitizenCount) + 1;
      if (!tokensByCitizen.has(citizenNumber)) {
        tokensByCitizen.set(citizenNumber, login(`ciudadano.sintetico.${String(citizenNumber).padStart(6, '0')}@urbanpulse.test`));
      }
      citizens.push(tokensByCitizen.get(citizenNumber));
    }
  } else if (operation === 'create') {
    for (let i = 1; i <= vus; i++) citizens.push(login(`ciudadano.bench.${String(i).padStart(3, '0')}@urbanpulse.test`));
  }
  if (['map', 'list', 'detail', 'validate', 'indicators'].includes(operation)) {
    for (let i = 1; i <= vus; i++) operators.push(login(`operador.bench.${String(i).padStart(3, '0')}@urbanpulse.test`));
  }
  if (operation === 'assigned') {
    for (let i = 1; i <= vus; i++) technicians.push(login(`tecnico.bench.${String(i).padStart(3, '0')}@urbanpulse.test`));
  }
  const state = { citizens, operators, technicians };
  if (operation === 'validate') {
    state.validateIds = [];
    const requiredIds = vus * maxIterationsPerVu;
    let cursor = null;
    while (state.validateIds.length < requiredIds) {
      const page = setupGet(`/api/incidents?status=REPORTED&size=100&sortBy=createdAt&sortDirection=asc${cursor ? `&cursor=${encodeURIComponent(cursor)}` : ''}`,
        operators[0], '/api/incidents');
      state.validateIds.push(...page.incidents.map(item => item.id));
      if (!page.hasMore) break;
      cursor = page.nextCursor;
    }
    if (state.validateIds.length < requiredIds) throw new Error(`Insufficient REPORTED incidents: need ${requiredIds} for ${duration} at ${vus} VUs, found ${state.validateIds.length}`);
  }
  if (operation === 'photos') {
    const vuCitizens = Array.from({ length: vus }, (_, i) => (i % syntheticCitizenCount) + 1);
    const incidentsPerVu = Math.ceil(maxIterationsPerVu / 3);
    const vusPerCitizen = new Map();
    for (const citizenNumber of vuCitizens) vusPerCitizen.set(citizenNumber, (vusPerCitizen.get(citizenNumber) || 0) + 1);
    const idsByCitizen = new Map();
    for (const [citizenNumber, vuCount] of vusPerCitizen) {
      const ids = [];
      const requiredIds = vuCount * incidentsPerVu;
      // A report admits few photos: the warm-up uses older reports than the measurement.
      let page = warmup ? 10 : 0, hasMore = true;
      while (ids.length < requiredIds && hasMore) {
        const result = setupGet(`${api.mine}?page=${page++}&size=50`, citizens[vuCitizens.indexOf(citizenNumber)], api.mine);
        ids.push(...result[api.mineItems].map(item => item.id));
        hasMore = result.hasMore;
      }
      if (ids.length < requiredIds) throw new Error(`Insufficient own items for citizen ${citizenNumber}: need ${requiredIds} disjoint IDs for ${duration} at ${vus} VUs, found ${ids.length}`);
      idsByCitizen.set(citizenNumber, ids);
    }
    const usedPerCitizen = new Map();
    state.photoIds = vuCitizens.map(citizenNumber => {
      const offset = usedPerCitizen.get(citizenNumber) || 0;
      usedPerCitizen.set(citizenNumber, offset + 1);
      const start = offset * incidentsPerVu;
      return idsByCitizen.get(citizenNumber).slice(start, start + incidentsPerVu);
    });
  }
  if (operation === 'detail') {
    const page = setupGet('/api/incidents?size=100&sortBy=createdAt&sortDirection=asc', operators[0], '/api/incidents');
    state.detailIds = page.incidents.map(item => item.id);
  }
  return state;
}

export default function (state) {
  const index = __VU - 1;
  const citizen = state.citizens[index];
  const operator = state.operators[index];
  const technician = state.technicians[index];
  let response, route, expected = 200;
  switch (operation) {
    case 'map':
      route = '/api/incidents/map';
      response = get(`${route}?${viewport(__VU, __ITER)}`, operator, route);
      break;
    case 'list':
      route = '/api/incidents';
      response = get(`${route}?status=VALIDATED&sortBy=createdAt&sortDirection=desc&size=20`, operator, route);
      break;
    case 'assigned':
      route = '/api/incidents/assigned';
      response = get(`${route}?page=0&size=20`, technician, route);
      break;
    case 'mine':
      route = api.mine;
      response = get(`${route}?page=0&size=20`, citizen, route);
      break;
    case 'detail':
      route = '/api/incidents/{id}';
      response = get(`/api/incidents/${state.detailIds[(__VU * 17 + __ITER) % state.detailIds.length]}`, operator, route);
      break;
    case 'create':
      route = api.register; expected = 201;
      response = post(route, citizen, payload(__VU, __ITER), route);
      break;
    case 'validate': {
      route = '/api/incidents/{id}/validate';
      const id = state.validateIds[index * maxIterationsPerVu + __ITER];
      if (!id) throw new Error('Validation pool exhausted');
      response = post(`/api/incidents/${id}/validate`, operator, '{}', route);
      break;
    }
    case 'photos': {
      route = api.photos; expected = 201;
      const id = state.photoIds[index][Math.floor(__ITER / 3)];
      if (!id) throw new Error('Photo pool exhausted');
      const body = { photos: http.file(jpeg, 'photo.jpg', 'image/jpeg') };
      response = http.post(url(route.replace('{id}', id)), body,
        { headers: auth(citizen), tags: { name: route, stage: 'measured' } });
      break;
    }
    case 'indicators':
      route = '/api/dashboard/indicators';
      response = get(route, operator, route);
      break;
    case 'login':
      route = '/api/auth/login';
      response = http.post(url(route), JSON.stringify({ email: `ciudadano.bench.${String(__VU).padStart(3, '0')}@urbanpulse.test`, password: 'urbanpulse-dev' }),
        { headers: { 'Content-Type': 'application/json' }, tags: { name: route, stage: 'measured' } });
      break;
  }
  measured(response, expected, route);
  sleep(1);
}

export function handleSummary(data) { return summary(data); }

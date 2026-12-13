import http from 'k6/http';
import { check, sleep } from 'k6';
import { auth, get, login, measured, payload, post, summary, url, viewport } from './lib/harness.js';

const operation = __ENV.OPERATION;
const operations = ['map', 'list', 'assigned', 'mine', 'detail', 'create', 'validate', 'photos', 'login'];
if (!operations.includes(operation)) throw new Error(`Unknown operation: ${operation}`);
const vus = Number(__ENV.VUS || 10);
const duration = __ENV.DURATION || '2m';
export const options = {
  summaryTrendStats: ['avg', 'min', 'med', 'max', 'p(90)', 'p(95)', 'p(99)'],
  scenarios: { [operation]: { executor: 'constant-vus', vus, duration } },
  tags: { experiment: __ENV.EXPERIMENT || 'exp1', size: __ENV.SIZE || '1m',
    repetition: __ENV.REPETITION || '1', commit: __ENV.GIT_COMMIT || 'unknown' },
  thresholds: {
    'http_req_failed{stage:measured}': ['rate<0.01'],
    'checks{stage:measured}': ['rate>0.99'],
    ...(operation === 'map' ? { 'http_req_duration{name:/api/incidents/map,stage:measured}': ['p(95)<5000'] } : {}),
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
  for (let i = 1; i <= vus; i++) {
    citizens.push(login(`ciudadano.sintetico.${String(i).padStart(6, '0')}@urbanpulse.test`));
    operators.push(login(`operador.bench.${String(i).padStart(2, '0')}@urbanpulse.test`));
    technicians.push(login(`tecnico.bench.${String(i).padStart(2, '0')}@urbanpulse.test`));
  }
  const state = { citizens, operators, technicians };
  if (operation === 'validate') {
    state.validateIds = [];
    let cursor = null;
    while (state.validateIds.length < vus * 180) {
      const page = setupGet(`/api/incidents?status=REPORTED&size=100&sortBy=createdAt&sortDirection=asc${cursor ? `&cursor=${encodeURIComponent(cursor)}` : ''}`,
        operators[0], '/api/incidents');
      state.validateIds.push(...page.incidents.map(item => item.id));
      if (!page.hasMore) break;
      cursor = page.nextCursor;
    }
    if (state.validateIds.length < vus * 180) throw new Error('Insufficient REPORTED incidents for disjoint validation');
  }
  if (operation === 'photos') {
    state.photoIds = [];
    for (let i = 0; i < vus; i++) {
      const ids = [];
      for (let page = 0; page < 4; page++) {
        const result = setupGet(`/api/incidents/mine?page=${page}&size=50`, citizens[i], '/api/incidents/mine');
        ids.push(...result.incidents.map(item => item.id));
        if (!result.hasMore) break;
      }
      if (ids.length < 180) throw new Error(`Insufficient owned incidents for citizen ${i + 1}`);
      state.photoIds.push(ids);
    }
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
      route = '/api/incidents/mine';
      response = get(`${route}?page=0&size=20`, citizen, route);
      break;
    case 'detail':
      route = '/api/incidents/{id}';
      response = get(`/api/incidents/${state.detailIds[(__VU * 17 + __ITER) % state.detailIds.length]}`, operator, route);
      break;
    case 'create':
      route = '/api/incidents'; expected = 201;
      response = post(route, citizen, payload(__VU, __ITER), route);
      break;
    case 'validate': {
      route = '/api/incidents/{id}/validate';
      const id = state.validateIds[index * 180 + __ITER];
      if (!id) throw new Error('Validation pool exhausted');
      response = post(`/api/incidents/${id}/validate`, operator, '{}', route);
      break;
    }
    case 'photos': {
      route = '/api/incidents/{id}/photos'; expected = 201;
      const id = state.photoIds[index][__ITER];
      if (!id) throw new Error('Photo pool exhausted');
      const body = { photos: http.file(jpeg, 'photo.jpg', 'image/jpeg') };
      response = http.post(url(`/api/incidents/${id}/photos`), body,
        { headers: auth(citizen), tags: { name: route, stage: 'measured' } });
      break;
    }
    case 'login':
      route = '/api/auth/login';
      response = http.post(url(route), JSON.stringify({ email: `ciudadano.sintetico.${String(__VU).padStart(6, '0')}@urbanpulse.test`, password: 'urbanpulse-dev' }),
        { headers: { 'Content-Type': 'application/json' }, tags: { name: route, stage: 'measured' } });
      break;
  }
  measured(response, expected, route);
  sleep(1);
}

export { summary as handleSummary };

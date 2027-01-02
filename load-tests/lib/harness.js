import http from 'k6/http';
import { check } from 'k6';
import { Counter, Rate, Trend } from 'k6/metrics';

export const duration = new Trend('bench_duration', true);
export const requests = new Counter('bench_requests');
export const errors = new Rate('bench_errors');
export const centres = [
  [36.7214, -4.4214], [36.7113, -4.4258], [36.7025, -4.4296],
  [36.6948, -4.4480], [36.7168, -4.4744], [36.7375, -4.4215],
  [36.7310, -4.4340], [36.7225, -4.3560], [36.7212, -4.3830],
  [36.7355, -4.4810], [36.6658, -4.4910], [36.6720, -4.5570],
  [36.7250, -4.4290],
];
// How the measured version registers an incident: with a report (the final architecture) or directly (v0.3.0).
const apis = {
  reports: { register: '/api/reports', mine: '/api/reports/mine', mineItems: 'reports', photos: '/api/reports/{id}/photos' },
  incidents: { register: '/api/incidents', mine: '/api/incidents/mine', mineItems: 'incidents', photos: '/api/incidents/{id}/photos' },
};
export const apiName = __ENV.API || 'reports';
export const api = apis[apiName];
if (!api) throw new Error(`Unknown API: ${apiName}; expected reports or incidents`);
const base = __ENV.BASE_URL || 'http://backend:8080';
const password = __ENV.BENCH_PASSWORD || 'urbanpulse-dev';

export function url(route) { return `${base}${route}`; }
export function auth(token) { return { Authorization: `Bearer ${token}` }; }
export function login(email) {
  const response = http.post(url('/api/auth/login'), JSON.stringify({ email, password }), {
    headers: { 'Content-Type': 'application/json' }, tags: { name: '/api/auth/login', stage: 'setup' },
  });
  if (!check(response, { 'login: 200': r => r.status === 200 }, { stage: 'setup' })) throw new Error(`Login failed: ${email}: ${response.status}`);
  return response.json('token');
}
export function measured(response, expected, route, extraTags = {}) {
  const tags = { ...extraTags, stage: 'measured', name: route };
  const ok = check(response, { [`${route}: ${expected}`]: r => r.status === expected }, tags);
  // A failed request can take 0 ms, and would look like a fast one.
  if (ok) duration.add(response.timings.duration, { ...extraTags, name: route });
  requests.add(1, { ...extraTags, name: route });
  errors.add(!ok, { ...extraTags, name: route });
}
export function get(route, token, template = route, extraTags = {}) {
  return http.get(url(route), { headers: auth(token), tags: { ...extraTags, name: template, stage: 'measured' } });
}
export function post(route, token, body, template = route, contentType = 'application/json', extraTags = {}) {
  return http.post(url(route), body, { headers: { ...auth(token), 'Content-Type': contentType },
    tags: { ...extraTags, name: template, stage: 'measured' } });
}
export function viewport(vu, iteration) {
  const [lat, lon] = centres[(vu * 17 + iteration) % centres.length];
  const span = [0.003, 0.008, 0.015][iteration % 3];
  return `west=${lon - span}&south=${lat - span}&east=${lon + span}&north=${lat + span}`;
}
export function payload(vu, iteration) {
  const [lat, lon] = centres[(vu + iteration) % centres.length];
  const jitter = ((vu * 997 + iteration * 37) % 1000) / 1000000;
  return JSON.stringify({ title: `Benchmark ${vu}-${iteration}-${__ENV.REPETITION}`,
    description: 'Incidencia sintética para medir la API', latitude: lat + jitter,
    longitude: lon - jitter, categoryId: (iteration % 5) + 1 });
}
// What scripts/bench needs to know of a run. k6 also writes the summary of an interrupted one: run.sh removes
// .partial from a finished one. With .failed it is measured again: too many requests failed, for example because
// the backend went down. Not meeting a latency threshold is a valid result.
export function outcome(data) {
  // The checks also see an answer without error that is not the expected one.
  const failedRate = Math.max(data.metrics['http_req_failed{stage:measured}']?.values.rate ?? 1,
    1 - (data.metrics['checks{stage:measured}']?.values.rate ?? 0));
  const thresholds = Object.values(data.metrics).flatMap(metric => Object.values(metric.thresholds ?? {}));
  return { suffix: failedRate > 0.01 ? '.failed' : '.partial', thresholdsMet: thresholds.every(threshold => threshold.ok) };
}
export function summary(data, extra = {}) {
  if (__ENV.WARMUP === '1') return {};
  const sizeDirectory = __ENV.VARIANT ? `${__ENV.SIZE}-${__ENV.VARIANT}` : __ENV.SIZE;
  const { suffix, thresholdsMet } = outcome(data);
  const path = `/results/${__ENV.EXPERIMENT}/${sizeDirectory}/${__ENV.REPETITION}/${__ENV.OPERATION}.json${suffix}`;
  const duration = __ENV.DURATION || '2m';
  const match = duration.match(/^(\d+)(ms|s|m|h)$/);
  if (!match) throw new Error(`Unsupported DURATION: ${duration}`);
  const measurementDurationMs = Number(match[1]) * ({ ms: 1, s: 1000, m: 60000, h: 3600000 })[match[2]];
  return { [path]: JSON.stringify({ experiment: __ENV.EXPERIMENT, size: __ENV.SIZE,
    repetition: __ENV.REPETITION, commit: __ENV.GIT_COMMIT, operation: __ENV.OPERATION, api: apiName,
    measurementDurationMs, thresholdsMet,
    limits: { backend: { cpus: 2, memory: '2g' }, db: { cpus: 2, memory: '2g' } },
    ...extra, metrics: data.metrics, state: data.state }, null, 2) };
}

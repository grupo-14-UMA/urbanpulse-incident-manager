import { readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';

// Usage: node scripts/bench/report.mjs [results directory], for example docs/benchmarks/results/final
const root = resolve(process.argv[2] ?? 'docs/benchmarks/results', 'exp1/1m');
const runs = readdirSync(root, { withFileTypes: true }).filter(x => x.isDirectory() && /^\d+$/.test(x.name))
  .map(x => Number(x.name)).sort((a, b) => a - b).slice(0, 3);
if (runs.length !== 3) throw new Error('Exactly three completed repetitions are required');
const readSummary = (run, operation) => JSON.parse(readFileSync(resolve(root, String(run), `${operation}.json`), 'utf8'));
// The version that registers incidents with reports has other routes, and indicators.
const reports = readSummary(runs[0], 'map').api === 'reports';
const routes = {
  map: 'GET /api/incidents/map',
  list: 'GET /api/incidents',
  assigned: 'GET /api/incidents/assigned',
  mine: reports ? 'GET /api/reports/mine' : 'GET /api/incidents/mine',
  detail: 'GET /api/incidents/{id}',
  create: reports ? 'POST /api/reports' : 'POST /api/incidents',
  validate: 'POST /api/incidents/{id}/validate',
  photos: reports ? 'POST /api/reports/{id}/photos' : 'POST /api/incidents/{id}/photos',
  login: 'POST /api/auth/login',
  ...(reports ? { indicators: 'GET /api/dashboard/indicators' } : {}),
};
const operations = Object.keys(routes);
const format = (values, unit = '') => {
  const mean = values.reduce((a, b) => a + b, 0) / values.length;
  return `${mean.toFixed(2)}${unit} (${Math.min(...values).toFixed(2)}–${Math.max(...values).toFixed(2)}${unit})`;
};
const rows = operations.map(operation => {
  const summaries = runs.map(run => readSummary(run, operation));
  const metric = name => summaries.map(s => s.metrics[name]?.values ?? (() => { throw new Error(`Missing ${name}`); })());
  const latencies = metric('bench_duration');
  const errors = metric('bench_errors');
  const requestsPerSecond = summaries.map(s => s.metrics.bench_requests.values.count / ((s.measurementDurationMs ?? 120000) / 1000));
  return `| ${routes[operation]} | ${format(latencies.map(x => x.med))} | ${format(latencies.map(x => x['p(95)']))} | ${format(latencies.map(x => x['p(99)']))} | ${format(requestsPerSecond)} | ${format(errors.map(x => x.rate * 100), '%')} |`;
});
const allSummaries = operations.flatMap(operation => runs.map(run => readSummary(run, operation)));
const commits = [...new Set(allSummaries.map(s => s.commit))].join(', ');
const limits = allSummaries[0].limits;
writeFileSync(resolve(root, '..', 'README.md'), `# Experimento 1: caracterización de la API\n\n` +
  `Tres repeticiones por operación sobre 1M incidencias, 10 VUs, 2 minutos y una pausa de 1 s por iteración. ` +
  `Commit: \`${commits}\`. Límites por contenedor: backend ${limits.backend.cpus} CPU y ${limits.backend.memory}; db ${limits.db.cpus} CPU y ${limits.db.memory}. ` +
  `Cada celda muestra la media y el intervalo mínimo–máximo de las tres repeticiones. Latencias en ms. peticiones/s divide las peticiones medidas por la duración configurada del escenario y excluye setup.\n\n` +
  `| Operación | p50 | p95 | p99 | peticiones/s | errores |\n| --- | ---: | ---: | ---: | ---: | ---: |\n` +
  rows.join('\n') + '\n');

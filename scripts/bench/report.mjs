import { readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';

const root = resolve('docs/benchmarks/results/exp1/1m');
const operations = ['map', 'list', 'assigned', 'mine', 'detail', 'create', 'validate', 'photos', 'login'];
const routes = ['/api/incidents/map', '/api/incidents', '/api/incidents/assigned', '/api/incidents/mine',
  '/api/incidents/{id}', 'POST /api/incidents', '/api/incidents/{id}/validate',
  '/api/incidents/{id}/photos', '/api/auth/login'];
const runs = readdirSync(root, { withFileTypes: true }).filter(x => x.isDirectory() && /^\d+$/.test(x.name))
  .map(x => Number(x.name)).sort((a, b) => a - b).slice(0, 3);
if (runs.length !== 3) throw new Error('Exactly three completed repetitions are required');
const format = (values, unit = '') => {
  const mean = values.reduce((a, b) => a + b, 0) / values.length;
  return `${mean.toFixed(2)}${unit} (${Math.min(...values).toFixed(2)}–${Math.max(...values).toFixed(2)}${unit})`;
};
const rows = operations.map((operation, i) => {
  const summaries = runs.map(run => JSON.parse(readFileSync(resolve(root, String(run), `${operation}.json`), 'utf8')));
  const metric = name => summaries.map(s => s.metrics[name]?.values ?? (() => { throw new Error(`Missing ${name}`); })());
  const latencies = metric('bench_duration');
  const errors = metric('bench_errors');
  const requestsPerSecond = summaries.map(s => s.metrics.bench_requests.values.count / ((s.measurementDurationMs ?? 120000) / 1000));
  return `| ${operation === 'create' || operation === 'validate' || operation === 'photos' || operation === 'login' ? 'POST ' : 'GET '}${routes[i].replace(/^POST /, '')} | ${format(latencies.map(x => x.med))} | ${format(latencies.map(x => x['p(95)']))} | ${format(latencies.map(x => x['p(99)']))} | ${format(requestsPerSecond)} | ${format(errors.map(x => x.rate * 100), '%')} |`;
});
const allSummaries = operations.flatMap(operation => runs.map(run => JSON.parse(readFileSync(resolve(root, String(run), `${operation}.json`), 'utf8'))));
const commits = [...new Set(allSummaries.map(s => s.commit))].join(', ');
const limits = allSummaries[0].limits;
writeFileSync(resolve(root, '..', 'README.md'), `# Experimento 1: caracterización de la API\n\n` +
  `Tres repeticiones por operación sobre 1M incidencias, 10 VUs, 2 minutos y una pausa de 1 s por iteración. ` +
  `Commit: \`${commits}\`. Límites por contenedor: backend ${limits.backend.cpus} CPU y ${limits.backend.memory}; db ${limits.db.cpus} CPU y ${limits.db.memory}. ` +
  `Cada celda muestra la media y el intervalo mínimo–máximo de las tres repeticiones. Latencias en ms. peticiones/s divide las peticiones medidas por la duración configurada del escenario y excluye setup.\n\n` +
  `| Operación | p50 | p95 | p99 | peticiones/s | errores |\n| --- | ---: | ---: | ---: | ---: | ---: |\n` +
  rows.join('\n') + '\n');

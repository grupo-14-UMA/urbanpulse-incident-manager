import { existsSync, readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';

const root = resolve('docs/benchmarks/results/exp2/1m');
const configurations = readdirSync(root, { withFileTypes: true })
  .filter(entry => entry.isDirectory())
  .map(entry => entry.name)
  .sort((left, right) => left.localeCompare(right, undefined, { numeric: true }));

if (configurations.length === 0) throw new Error('No experiment 2 results found');

function readRuns(configuration) {
  const directory = resolve(root, configuration);
  const runs = readdirSync(directory, { withFileTypes: true })
    .filter(entry => entry.isDirectory() && /^run-\d+$/.test(entry.name))
    .map(entry => Number(entry.name.slice(4)))
    .sort((left, right) => left - right)
    .slice(0, 3);
  if (runs.length !== 3) throw new Error(`${configuration} needs exactly three completed repetitions`);
  return runs.map(run => {
    const file = resolve(directory, `run-${run}`, 'summary.json');
    if (!existsSync(file)) throw new Error(`Missing ${file}`);
    return JSON.parse(readFileSync(file, 'utf8'));
  });
}

function phaseNames(config, run) {
  if (config === '2a') return [
    ['10-vus', 120], ['25-vus', 120], ['50-vus', 120], ['100-vus', 120],
  ];
  if (config.startsWith('2b-rate-')) return [[`rate-${config.slice('2b-rate-'.length)}-iter-s`, 120]];
  return [['rate-10-to-50', 60], ['rate-50-to-150', 60], ['rate-150-to-300', 60]];
}

const format = value => Number.isFinite(value) ? value.toFixed(2) : 'n/a';
const range = values => `${format(values.reduce((sum, value) => sum + value, 0) / values.length)} (${format(Math.min(...values))}–${format(Math.max(...values))})`;
const allConfigurations = [];
const runDetails = [];

for (const configuration of configurations) {
  const runs = readRuns(configuration);
  const variant = runs[0].variant;
  const phases = phaseNames(variant, runs[0]);
  const operations = ['map', 'list', 'detail', 'mine', 'assigned', 'create'];
  const rows = [];
  const capacities = [];

  for (const [phase, phaseSeconds] of phases) {
    for (const operation of operations) {
      const measures = runs.map(run => {
        const prefix = `exp2_${phase.replaceAll('-', '_')}_${operation}`;
        const latency = run.metrics[`${prefix}_duration`]?.values;
        const errors = run.metrics[`${prefix}_errors`]?.values;
        const count = run.metrics[`${prefix}_requests`]?.values;
        if (!latency || !errors || !count) throw new Error(`Missing ${phase}/${operation} metrics in ${configuration}`);
        return {
          p50: latency.med,
          p95: latency['p(95)'],
          p99: latency['p(99)'],
          requestsPerSecond: count.count / phaseSeconds,
          errorRate: errors.rate * 100,
          count: count.count,
        };
      });
      rows.push(`| ${phase} | ${operation} | ${range(measures.map(value => value.p50))} | ${range(measures.map(value => value.p95))} | ${range(measures.map(value => value.p99))} | ${range(measures.map(value => value.requestsPerSecond))} | ${range(measures.map(value => value.errorRate))}% |`);
    }
    const routeCounts = runs.map(run => operations.reduce((sum, operation) => {
      const count = run.metrics[`exp2_${phase.replaceAll('-', '_')}_${operation}_requests`]?.values;
      return sum + (count?.count ?? 0);
    }, 0));
    const dropped = runs.map(run => run.metrics.dropped_iterations?.values?.count ?? 0);
    capacities.push(`- **${phase}**: ${range(routeCounts.map(count => count / phaseSeconds))} peticiones/s de media (un request por iteración); ` +
      `\`dropped_iterations\`: ${dropped.join(', ')} en las tres repeticiones.`);
  }

  const commits = [...new Set(runs.map(run => run.commit))].join(', ');
  const limits = runs[0].limits;
  const scenario = JSON.stringify(runs[0].scenarioConfig);
  allConfigurations.push(`## ${configuration}\n\n` +
    `Configuración: \`${scenario}\`. Commit: \`${commits}\`. Cada celda muestra media (mínimo–máximo) de tres repeticiones. ` +
    `Latencias en ms, throughput en peticiones/s y errores en porcentaje. Límites: backend ${limits.backend.cpus} CPU / ${limits.backend.memory}; ` +
    `db ${limits.db.cpus} CPU / ${limits.db.memory}.\n\n` + capacities.join('\n') + '\n\n' +
    '| Fase | Operación | p50 (ms) | p95 (ms) | p99 (ms) | peticiones/s | errores |\n' +
    '| --- | --- | ---: | ---: | ---: | ---: | ---: |\n' + rows.join('\n'));
  runDetails.push(`- \`${configuration}\`: ${runs.length} repeticiones; ` +
    `mezcla de tráfico propuesta (no observada en producción): ${JSON.stringify(runs[0].proposedOperationMix)}.`);
}

const output = `# Experimento 2: escalabilidad y saturación\n\n` +
  `Dataset: 1M incidencias. Máquina designada: completar CPU, RAM, sistema operativo y versiones de Docker/k6 tras ejecutar. ` +
  `La mezcla es una propuesta del equipo, no una medición de tráfico real: mapa 60 %, lista filtrada 15 %, detalle 10 %, "mis incidencias" 5 %, ` +
  `trabajos asignados 5 % y creación 5 %. Cada iteración emite una petición.\n\n` +
  `Todas las configuraciones se ejecutan sin pausa entre iteraciones y con tres repeticiones; Prometheus recibe las métricas de k6 y del backend. ` +
  `Los resultados guardan el commit y límites de 2 CPU / 2 GB para backend y PostgreSQL.\n\n` +
  `## Ejecuciones\n\n${runDetails.join('\n')}\n\n` +
  `## Resultados\n\n${allConfigurations.join('\n\n')}\n\n` +
  `## Lectura y diagnóstico\n\n` +
  `- Degradación: analizar el incremento de p95/p99 y errores al subir la concurrencia/tasa, usando las tablas anteriores.\n` +
  `- Capacidad: mayor tasa de la variante 2b que mantiene \`/map\` p95 < 5 s, error rate < 1 % y \`dropped_iterations == 0\` en las tres repeticiones.\n` +
  `- \`dropped_iterations\` cuenta iteraciones que un ejecutor por tasa no pudo iniciar dentro de su calendario; revisar cada tasa y repetición.\n` +
  `- Saturación: incorporar las capturas del dashboard Grafana y correlacionar el primer incumplimiento con CPU de backend/db, ` +
  `CPU throttling, conexiones activas/pendientes de Hikari, consultas PostgreSQL y memoria/GC.\n` +
  `- Variabilidad: las celdas muestran media y mínimo–máximo de las tres ejecuciones, no un único resultado.\n\n` +
  `## Limitaciones\n\n` +
  `Completar las capturas de Grafana y el recurso que se satura primero después de integrar los exporters/dashboards de #145 y #144. ` +
  `No atribuir una causa a CPU o PostgreSQL a partir de k6 únicamente.\n`;

writeFileSync(resolve(root, 'README.md'), output);
console.log(`Wrote ${resolve(root, 'README.md')}`);

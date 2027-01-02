import { existsSync, readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';

// Usage: node scripts/bench/report-exp2.mjs [results directory], for example docs/benchmarks/results/final
const root = resolve(process.argv[2] ?? 'docs/benchmarks/results', 'exp2/1m');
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
    .filter(run => existsSync(resolve(directory, `run-${run}`, 'summary.json')))
    .sort((left, right) => right - left)
    .slice(0, 3)
    .sort((left, right) => left - right);
  if (runs.length !== 3) throw new Error(`${configuration} needs exactly three completed repetitions`);
  return {
    numbers: runs,
    summaries: runs.map(run => {
      const file = resolve(directory, `run-${run}`, 'summary.json');
      return JSON.parse(readFileSync(file, 'utf8'));
    }),
  };
}

function durationSeconds(duration) {
  if (typeof duration !== 'string') throw new Error(`Invalid scenario duration: ${duration}`);

  const units = { ns: 1e-9, us: 1e-6, 'µs': 1e-6, ms: 1e-3, s: 1, m: 60, h: 3600 };
  const parts = [...duration.matchAll(/(\d+(?:\.\d+)?)(ns|us|µs|ms|s|m|h)/g)];
  if (parts.length === 0 || parts.map(part => part[0]).join('') !== duration) {
    throw new Error(`Invalid scenario duration: ${duration}`);
  }

  const seconds = parts.reduce((total, [, value, unit]) => total + Number(value) * units[unit], 0);
  if (!Number.isFinite(seconds) || seconds <= 0) throw new Error(`Invalid scenario duration: ${duration}`);
  return seconds;
}

function phaseNames(config, runs) {
  if (config === '2a') return [
    ['10-vus', runs.map(() => 120)],
    ['25-vus', runs.map(() => 120)],
    ['50-vus', runs.map(() => 120)],
    ['100-vus', runs.map(() => 120)],
  ];
  if (config.startsWith('2b-rate-')) {
    return [[`rate-${config.slice('2b-rate-'.length)}-iter-s`, runs.map(run => durationSeconds(run.scenarioConfig?.duration))]];
  }
  return [
    ['rate-10-to-50', runs.map(() => 60)],
    ['rate-50-to-150', runs.map(() => 60)],
    ['rate-150-to-300', runs.map(() => 60)],
  ];
}

const format = value => Number.isFinite(value) ? value.toFixed(2) : 'n/a';
const range = values => `${format(values.reduce((sum, value) => sum + value, 0) / values.length)} (${format(Math.min(...values))}–${format(Math.max(...values))})`;
const allConfigurations = [];
const runDetails = [];

for (const configuration of configurations) {
  const { numbers: runNumbers, summaries: runs } = readRuns(configuration);
  const phases = phaseNames(configuration, runs);
  const operations = ['map', 'list', 'detail', 'mine', 'assigned', 'create'];
  const rows = [];
  const capacities = [];

  for (const [phase, phaseSecondsByRun] of phases) {
    for (const operation of operations) {
      const measures = runs.map((run, runIndex) => {
        const prefix = `exp2_${phase.replaceAll('-', '_')}_${operation}`;
        const latency = run.metrics[`${prefix}_duration`]?.values;
        const errors = run.metrics[`${prefix}_errors`]?.values;
        const count = run.metrics[`${prefix}_requests`]?.values;
        if (!latency || !errors || !count) throw new Error(`Missing ${phase}/${operation} metrics in ${configuration}`);
        return {
          p50: latency.med,
          p95: latency['p(95)'],
          p99: latency['p(99)'],
          requestsPerSecond: count.count / phaseSecondsByRun[runIndex],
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
    capacities.push(`- **${phase}**: ${range(routeCounts.map((count, runIndex) => count / phaseSecondsByRun[runIndex]))} peticiones/s de media (un request por iteración).`);
  }

  const dropped = runs.map(run => run.metrics.dropped_iterations?.values?.count ?? 0);
  capacities.push(`- **dropped_iterations (total de la ejecución)**: ${dropped.join(', ')} en las tres repeticiones.`);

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
    `se usan run-${runNumbers.join(', run-')}; ` +
    `mezcla de tráfico propuesta (no observada en producción): ${JSON.stringify(runs[0].proposedOperationMix)}.`);
}

const output = `# Experimento 2: escalabilidad y saturación\n\n` +
  `Dataset sintético: 1.000.000 incidencias. Entorno y diagnóstico detallados en «Interpretación de estos resultados». ` +
  `La mezcla es una propuesta del equipo, no una medición de tráfico real: mapa 60 %, lista filtrada 15 %, detalle 10 %, "mis incidencias" 5 %, ` +
  `trabajos asignados 5 % y creación 5 %. Cada iteración emite una petición.\n\n` +
  `Todas las configuraciones tienen tres repeticiones. Los resultados incluyen commit y límites de 2 CPU / 2 GB para backend y PostgreSQL.\n\n` +
  `## Ejecuciones\n\n${runDetails.join('\n')}\n\n` +
  `## Resultados\n\n${allConfigurations.join('\n\n')}\n\n`;

const outputFile = resolve(root, '..', 'README.md');
const analysisFile = resolve(root, '..', 'analysis.md');
const analysis = existsSync(analysisFile) ? readFileSync(analysisFile, 'utf8') : '';
writeFileSync(outputFile, output + analysis);
console.log(`Wrote ${outputFile}`);

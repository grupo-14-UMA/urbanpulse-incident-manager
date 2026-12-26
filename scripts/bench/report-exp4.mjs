import { existsSync, readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';

// Builds docs/benchmarks/results/exp4/README.md and its charts from the k6 summaries.
// Usage: node scripts/bench/report-exp4.mjs
const root = resolve('docs/benchmarks/results/exp4');
const sizes = ['1k', '10k', '100k', '1m'];
const sizeValues = { '1k': 1e3, '10k': 1e4, '100k': 1e5, '1m': 1e6 };
const operations = [
  ['map', 'GET /api/incidents/map'],
  ['list', 'GET /api/incidents (filtrada, primera página)'],
  ['cursor', 'GET /api/incidents (siguiendo nextCursor)'],
];
const createOperation = ['create', 'POST /api/incidents'];
const depths = ['01', '02-05', '06-10', '11-20', '21+'];

const repetitionsOf = directory => !existsSync(directory) ? [] : readdirSync(directory, { withFileTypes: true })
  .filter(x => x.isDirectory() && /^\d+$/.test(x.name)).map(x => Number(x.name)).sort((a, b) => a - b);
const load = (label, operation) => {
  const directory = resolve(root, label);
  const runs = repetitionsOf(directory).slice(0, 3);
  if (runs.length === 0) return null;
  if (runs.length !== 3) throw new Error(`${label}: three completed repetitions are required, found ${runs.length}`);
  return runs.map(run => {
    const summary = JSON.parse(readFileSync(resolve(directory, String(run), `${operation}.json`), 'utf8'));
    // A run that lasts far longer than configured was interrupted (the machine was suspended).
    if (summary.state.testRunDurationMs > summary.measurementDurationMs * 1.5) {
      throw new Error(`${label}/${run}/${operation}: lasted ${Math.round(summary.state.testRunDurationMs / 1000)} s; delete the repetition and run it again`);
    }
    // Runs whose summary lacks the latency by depth keep it in cursor-depth.json, read from Prometheus.
    const depthPath = resolve(directory, String(run), 'cursor-depth.json');
    if (operation === 'cursor' && existsSync(depthPath)) Object.assign(summary.metrics, JSON.parse(readFileSync(depthPath, 'utf8')).metrics);
    return summary;
  });
};
const stats = (summaries, extract) => {
  const values = summaries.map(extract);
  return { mean: values.reduce((a, b) => a + b, 0) / values.length, min: Math.min(...values), max: Math.max(...values) };
};
const trend = (summaries, name, stat) => stats(summaries, s => (s.metrics[name]?.values ?? (() => { throw new Error(`Missing ${name}`); })())[stat]);
const rate = summaries => stats(summaries, s => s.metrics.bench_requests.values.count / (s.measurementDurationMs / 1000));
const errors = summaries => stats(summaries, s => s.metrics.bench_errors.values.rate * 100);
const cell = (x, unit = '') => `${x.mean.toFixed(2)}${unit} (${x.min.toFixed(2)}–${x.max.toFixed(2)}${unit})`;

const measured = {};
for (const label of [...sizes, '1m-index', '1m-full-gist', '1m-open-gist']) {
  const measuredOperations = label.endsWith('-gist') ? [operations[0], createOperation] : operations;
  for (const [operation] of measuredOperations) {
    const summaries = load(label, operation);
    if (summaries) (measured[label] ??= {})[operation] = summaries;
  }
}
const present = sizes.filter(size => measured[size]);
if (present.length === 0) throw new Error(`No results under ${root}`);
const commits = [...new Set(Object.values(measured).flatMap(byOperation => Object.values(byOperation).flat().map(s => s.commit)))];
const limits = Object.values(measured[present[0]])[0][0].limits;

const header = '| Tamaño | p50 | p95 | p99 | peticiones/s | errores |\n| --- | ---: | ---: | ---: | ---: | ---: |';
const row = (label, summaries) => `| ${label} | ${cell(trend(summaries, 'bench_duration', 'med'))} | ${cell(trend(summaries, 'bench_duration', 'p(95)'))} | `
  + `${cell(trend(summaries, 'bench_duration', 'p(99)'))} | ${cell(rate(summaries))} | ${cell(errors(summaries), '%')} |`;

// Self-contained SVG line charts, log scale on the data size, one line per operation.
const chart = (title, unit, valueOf) => {
  const width = 640, height = 360, left = 70, right = 150, top = 40, bottom = 50;
  const colours = ['#1f77b4', '#d62728', '#2ca02c'];
  const series = operations.map(([operation], i) => ({ name: operation, colour: colours[i],
    points: present.filter(size => measured[size][operation]).map(size => [Math.log10(sizeValues[size]), valueOf(measured[size][operation])]) }));
  const maxValue = Math.max(...series.flatMap(s => s.points.map(p => p[1]))) * 1.1 || 1;
  const x = value => left + (value - 3) / 3 * (width - left - right);
  const y = value => height - bottom - value / maxValue * (height - top - bottom);
  const parts = [`<svg xmlns="http://www.w3.org/2000/svg" width="${width}" height="${height}" font-family="sans-serif" font-size="12">`,
    `<rect width="${width}" height="${height}" fill="white"/><text x="${left}" y="22" font-size="15" font-weight="bold">${title}</text>`,
    `<line x1="${left}" y1="${height - bottom}" x2="${width - right}" y2="${height - bottom}" stroke="#333"/><line x1="${left}" y1="${top}" x2="${left}" y2="${height - bottom}" stroke="#333"/>`];
  for (let i = 0; i <= 4; i++) {
    const value = maxValue * i / 4;
    parts.push(`<line x1="${left}" y1="${y(value)}" x2="${width - right}" y2="${y(value)}" stroke="#ddd"/><text x="${left - 6}" y="${y(value) + 4}" text-anchor="end">${value.toFixed(value < 10 ? 1 : 0)}</text>`);
  }
  for (const size of sizes) parts.push(`<text x="${x(Math.log10(sizeValues[size]))}" y="${height - bottom + 18}" text-anchor="middle">${size}</text>`);
  parts.push(`<text x="${(left + width - right) / 2}" y="${height - 8}" text-anchor="middle">incidencias</text><text x="14" y="${top - 8}">${unit}</text>`);
  series.forEach((s, i) => {
    parts.push(`<polyline fill="none" stroke="${s.colour}" stroke-width="2" points="${s.points.map(p => `${x(p[0])},${y(p[1])}`).join(' ')}"/>`);
    for (const p of s.points) parts.push(`<circle cx="${x(p[0])}" cy="${y(p[1])}" r="3.5" fill="${s.colour}"/>`);
    parts.push(`<rect x="${width - right + 12}" y="${top + i * 36}" width="12" height="12" fill="${s.colour}"/><text x="${width - right + 30}" y="${top + 11 + i * 36}">${s.name}</text>`);
  });
  return parts.join('\n') + '\n</svg>\n';
};
for (const [name, stat] of [['p50', 'med'], ['p95', 'p(95)'], ['p99', 'p(99)']]) {
  writeFileSync(resolve(root, `${name}-vs-size.svg`), chart(`${name} frente al tamaño de datos`, 'ms', summaries => trend(summaries, 'bench_duration', stat).mean));
}
writeFileSync(resolve(root, 'throughput-vs-size.svg'), chart('Peticiones/s frente al tamaño de datos', 'peticiones/s', summaries => rate(summaries).mean));

let markdown = `# Experimento 4: influencia del volumen de datos\n\n`
  + `Las mismas consultas sobre 1k, 10k, 100k y 1M incidencias, con 10 VUs, 2 minutos por operación y una pausa de 1 s por iteración, como en el experimento 1. `
  + `Tres repeticiones por tamaño y variante con \`scripts/bench/run.sh exp4\`. Commit: ${commits.map(c => `\`${c}\``).join(', ')}. `
  + `Límites por contenedor: backend ${limits.backend.cpus} CPU y ${limits.backend.memory}; db ${limits.db.cpus} CPU y ${limits.db.memory}. `
  + `Cada celda muestra la media y el intervalo mínimo–máximo de las tres repeticiones. Latencias en ms; peticiones/s divide las peticiones medidas por la duración del escenario y excluye setup.\n\n`
  + `- \`map\`: centros sintéticos aleatorios con tres niveles de zoom (medio lado de 0,003, 0,008 y 0,015 grados).\n`
  + `- \`list\`: \`status=VALIDATED\`, una **Categoría**, creada entre hace 180 y 7 días, ordenada por fecha, primera página de 20.\n`
  + `- \`cursor\`: \`status=VALIDATED\` ordenada por fecha siguiendo \`nextCursor\` durante 25 páginas de 20 y vuelta a empezar.\n\n`
  + `![p50 frente al tamaño](p50-vs-size.svg)\n\n![p95 frente al tamaño](p95-vs-size.svg)\n\n![p99 frente al tamaño](p99-vs-size.svg)\n\n![peticiones/s frente al tamaño](throughput-vs-size.svg)\n\n`
  + `## Resultados por tamaño\n\n`;
for (const [operation, name] of operations) {
  markdown += `### ${name}\n\n${header}\n${present.filter(size => measured[size][operation]).map(size => row(size, measured[size][operation])).join('\n')}\n\n`;
}

markdown += `## Paginación por cursor según la profundidad\n\nLatencia (ms) de cada página de la cadena de \`nextCursor\`, para comprobar que se mantiene plana. Cada celda es p50 / p95, media de las tres repeticiones; \`n/d\` indica que ese tamaño no tiene tantas páginas.\n\n`
  + `| Tamaño | ${depths.map(d => `página ${d}`).join(' | ')} |\n| --- | ${depths.map(() => '---:').join(' | ')} |\n`;
for (const size of present.filter(s => measured[s].cursor)) {
  const cells = depths.map(depth => {
    const name = `bench_cursor_depth_duration{depth:${depth}}`;
    const summaries = measured[size].cursor.filter(s => s.metrics[name]?.values.max > 0);
    return summaries.length === 0 ? 'n/d' : ['med', 'p(95)'].map(stat => stats(summaries, s => s.metrics[name].values[stat]).mean.toFixed(2)).join(' / ');
  });
  markdown += `| ${size} | ${cells.join(' | ')} |\n`;
}

markdown += `\n## Índice parcial sin cambiar la consulta, con 1M\n\n`;
if (measured['1m'] && measured['1m-index']) {
  markdown += `Mismo dump de 1M con el índice GiST completo, y añadiendo \`CREATE INDEX … USING gist (location) WHERE status_id IN (1, 2, 4, 5)\` mientras la consulta del mapa recibía los estados como parámetros. Medido antes de #132.\n\n`;
  for (const [operation, name] of operations.filter(([o]) => measured['1m-index'][o])) {
    markdown += `### ${name}\n\n| Variante | p50 | p95 | p99 | peticiones/s | errores |\n| --- | ---: | ---: | ---: | ---: | ---: |\n`
      + `${row('índice completo', measured['1m'][operation]).replace(/^\|/, '|')}\n${row('con ambos índices', measured['1m-index'][operation])}\n\n`;
  }
  markdown += `Planes (\`EXPLAIN (ANALYZE, BUFFERS)\`) y uso de índices:\n\n`;
  for (const label of ['1m', '1m-index']) {
    markdown += `- ${label === '1m' ? 'Índice completo' : 'Con ambos índices'}: [\`${label}/explain/\`](${label}/explain/) y \`${label}/<repetición>/<operación>.index-usage.txt\`\n`;
  }
}

markdown += `\n## Índice parcial con los estados como literales (#132), con 1M\n\n`;
if (measured['1m-full-gist'] && measured['1m-open-gist']) {
  const variants = [['1m-full-gist', 'antes'], ['1m-open-gist', 'después']];
  markdown += `Mismo dump y misma sesión, alternando dos versiones del backend: **antes**, índice GiST completo y estados como parámetros; **después**, solo el índice parcial y estados como literales.\n\n`;
  for (const [operation, name] of [operations[0], createOperation]) {
    markdown += `### ${name}\n\n| Versión | p50 | p95 | p99 | peticiones/s | errores |\n| --- | ---: | ---: | ---: | ---: | ---: |\n`
      + variants.map(([label, title]) => row(title, measured[label][operation])).join('\n') + '\n\n';
  }
  markdown += `Planes y uso de índices: ${variants.map(([label, title]) => `[${title}](${label}/)`).join(' y ')}.\n`;
}

markdown += `\n## Estadísticas e índices de cada ejecución\n\nCada ejecución guarda junto a su JSON \`<operación>.index-usage.txt\` (\`pg_stat_user_indexes\` de \`Incident\`) y \`<operación>.pg-stat-statements.txt\` (\`pg_stat_statements\`, cuando la extensión de #145 está instalada). Los planes de cada tamaño y variante están en \`<tamaño>/explain/\`.\n\n`;

const answerPath = resolve(root, 'answer.md');
markdown += `## Respuesta a la pregunta de la práctica\n\n`
  + (existsSync(answerPath) ? readFileSync(answerPath, 'utf8').trim() + '\n'
    : `Pendiente de redactar en \`answer.md\` a partir de las tablas anteriores: ¿mejorar el esquema de PostgreSQL da más capacidad sin más instancias de Spring Boot?\n`);
markdown += `\n## Estadísticas agregadas\n\nNo se miden estadísticas agregadas porque el endpoint todavía no existe. Se medirán con el dashboard de indicadores de DD-001 (RQ02) en la Entrega 4.\n`;

writeFileSync(resolve(root, 'README.md'), markdown);
console.log(`Wrote ${resolve(root, 'README.md')}`);

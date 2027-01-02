# Prueba de resiliencia con fallos inyectados

Comprueba qué pasa cuando falta cada dependencia del sistema, una a una y con carga: RQ05, RQ08 y la sección 7.4 del [DD-001](../design-docs/DD-001-segunda-fase.md#74-fallos-concurrencia-y-resiliencia). En los seis casos no falló ningún reporte ni validación, y no se perdió ningún evento.

| Fecha | Commit | Caída | Carga | Entorno |
| --- | --- | ---: | --- | --- |
| 2027-01-02 | `64b6705` | 60 s | 2 reportes/s, cada uno con su validación, y una foto cada 5 reportes | Linux, Intel Core Ultra 7 255H, 14 GB de memoria, Docker Compose |

## Resultados

| Caso | Qué se esperaba | Qué pasó durante la caída | Qué pasó al final | Recuperación |
| --- | --- | --- | --- | ---: |
| Servicio de auditoría | Las operaciones no lo notan, `/api/audit/` responde 503 y los eventos esperan en la cola | 123 reportes, 123 validaciones y 25 fotos sin fallos. Se acumularon 273 eventos sin auditar | 371 eventos, todos auditados una vez | 9 s |
| Servicio de contexto | Las operaciones no lo notan, `/api/context/` responde 503 y los eventos esperan en la cola | 122 reportes, 122 validaciones y 24 fotos sin fallos. Se acumularon 125 incidencias sin contexto | 174 contextos, todos `COMPLETE` | 13 s |
| RabbitMQ | Las operaciones no lo notan y los eventos esperan en el outbox | 122 reportes, 122 validaciones y 24 fotos sin fallos. Se acumularon 268 eventos sin auditar y 123 incidencias sin contexto | Todos los eventos auditados una vez y 170 contextos, todos `COMPLETE` | 11 s |
| Redis | Las operaciones no lo notan, los indicadores se calculan y el tiempo se pide sin caché | 126 reportes, 126 validaciones y 25 fotos sin fallos. Los contextos se siguieron completando | 187 contextos, todos `COMPLETE` | 17 s |
| OpenWeatherMap | El registro no lo nota y el contexto queda `PENDING` hasta terminar con el tiempo o sin él | 123 reportes, 123 validaciones y 25 fotos sin fallos. Ninguna incidencia perdió su contexto | 88 contextos `COMPLETE` y 74 `PARTIAL`, sin el tiempo | 6 s |
| Cloudinary | Registrar y validar no lo notan, y subir una foto responde 503 | 122 reportes y 122 validaciones sin fallos. Las 24 fotos respondieron 503, en 10 s como máximo | Las fotos se suben de nuevo | 14 s |

El tiempo de recuperación va desde que se ordena arrancar el componente, con su propio arranque incluido, hasta que:

- **Auditoría, contexto y RabbitMQ**: está procesado todo lo ocurrido hasta ese momento.
- **Redis**: los servicios vuelven a guardar datos en la caché.
- **OpenWeatherMap**: un reporte nuevo obtiene su contexto con el tiempo.
- **Cloudinary**: se sube una foto. Depende del *circuit breaker*, que tarda hasta 30 s en volver a probar.

Un contexto `PARTIAL` no se completa después: OpenWeatherMap solo da el tiempo actual, y los 5 intentos duran como máximo cerca de un minuto. Con una caída más larga habría más.

## Cómo se ve cada fallo

El script exige que cada caída deje la línea de log y suba la métrica de esta tabla. Las líneas se buscan en el dashboard **UrbanPulse Logs**, y las métricas sin panel, en **Explore** ([observabilidad](../observability.md)).

| Caso | Log | Métrica en Prometheus | Panel de Grafana |
| --- | --- | --- | --- |
| Servicio de auditoría | `panel`: 503 en `/api/audit/` sin `requestId` | `probe_success` a 0 | **UrbanPulse API**, *Actuator health status* |
| Servicio de contexto | `panel`: 503 en `/api/context/` sin `requestId` | `probe_success` a 0 | **UrbanPulse API**, *Actuator health status* |
| RabbitMQ | `backend`: `Event publishing failed`, una sola línea por caída | `outbox_pending` | **UrbanPulse API**, *Pending events* |
| Redis | `context`: `Weather cache failed` | `context_weather_cache_total{result="error"}` | Explore |
| OpenWeatherMap | `context`: `Weather request failed` | `context_weather_calls_total`, con `result` distinto de `success` | Explore |
| Cloudinary | `backend`: `Request rejected` con estado 503 | `photos_upload_total`, con `result` distinto de `stored` | Explore |

## Qué comprueba

`scripts/resilience.mjs` hace lo mismo en cada caso, con la carga siempre en marcha y a través de Nginx:

1. Con todo funcionando, una validación aparece en `GET /api/audit/entries` y un reporte nuevo obtiene su contexto en menos de 10 s.
2. Para el componente. Cada 5 s, las rutas del servicio parado responden 503 y las de los demás, 200.
3. Lo arranca, espera a que se recupere y repite el paso 1.
4. Para la carga y compara el outbox con la auditoría: cada evento tiene una sola entrada, con su instante original. Ninguna incidencia se queda sin contexto terminado y las colas de fallidos están vacías.

Ninguna petición puede fallar, salvo la subida de fotos sin Cloudinary, que tiene que responder 503.

## Repetir la prueba

```bash
node scripts/resilience.mjs                 # todos los casos, unos 12 minutos
node scripts/resilience.mjs audit rabbitmq  # solo algunos
```

Los casos son `audit`, `context`, `rabbitmq`, `redis`, `openweathermap` y `cloudinary`. Imprime el detalle de cada caso y una tabla, y termina con error si algo no se cumple. Estas variables de entorno son opcionales:

| Variable | Por defecto | Efecto |
| --- | ---: | --- |
| `OUTAGE_SECONDS` | 60 | Duración de cada caída |
| `REPORTS_PER_SECOND` | 2 | Carga |
| `RECOVERY_SECONDS` | 180 | Espera máxima de la recuperación |
| `KEEP` | — | Con `1`, deja los contenedores y sus datos al terminar, y la siguiente ejecución con `KEEP=1` los reutiliza |

Arranca un proyecto de Compose aislado, `urbanpulse-resilience`, y lo borra con sus datos al terminar.

## Límites

- OpenWeatherMap y Cloudinary son contenedores simulados (`docker-compose.resilience.yml`). Al pararlos, la conexión falla; no se prueba un proveedor que acepta la conexión y no responde.
- La base de datos empieza vacía y la carga es baja: mide la resiliencia, no el rendimiento.
- No se prueba la caída de la base de datos de incidencias, un riesgo aceptado en el diseño.

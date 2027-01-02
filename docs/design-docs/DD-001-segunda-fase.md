# DD-001 — Segunda fase: servicios de contexto y auditoría, incidencia normalizada, fotos externas y dashboard operativo

> Los umbrales de las secciones 4 y 10 son **objetivos provisionales propuestos por el equipo**, no mediciones: los sustituirá el informe final (#149). El sistema anterior a esta fase, que es la línea base, es la versión v0.3.0. El profesor validó este documento el 2026-12-01; los ajustes posteriores están en la sección 12.

| Metadato | Valor |
|---|---|
| Estado | Aceptado |
| Autoría | Alfonso, Andrea, Daniel y María (grupo 14) |
| Fecha / última revisión | 2026-12-26 |
| Iteración | Entrega 3: diseño de la segunda fase. Se implementa en la Entrega 4. |
| Revisores | Todo el equipo (PR) y el profesor (cliente) |
| Aprobación | Validado por el profesor (cliente) el 2026-12-01 |
| Enlaces | Issue #170 · Epic #168 · Informe de rendimiento #149 · [Requisitos](../requirements.md#funcionalidades-de-la-segunda-fase) · [Arquitectura](../architecture.md) · ADR [0006](../adr/0006-arquitectura-monolitica-inicial.md), [0008](../adr/0008-datos-abiertos-del-ayuntamiento-de-malaga.md), [0009](../adr/0009-openweathermap-para-meteorologia.md), [0014](../adr/0014-aplicacion-movil-y-panel-de-gestion-web.md), [0016](../adr/0016-autenticacion-con-jwt-propio.md), [0018](../adr/0018-almacenamiento-de-fotos-en-volumen-detras-de-interfaz.md), [0019](../adr/0019-ciclo-de-vida-de-la-incidencia.md), [0020](../adr/0020-paginacion-filtros-e-indices-de-incidencias.md) |

## 1. Resumen ejecutivo

El profesor añadió cinco funcionalidades (RF27-RF31) y varios requisitos adicionales ([requirements.md](../requirements.md#funcionalidades-de-la-segunda-fase)) que el monolito actual no cubre. Dos de ellos exigen microservicios con base de datos propia: el de contexto y el de auditoría. Se propone conservar el backend actual como **servicio de incidencias** y añadir los **servicios de contexto y de auditoría**, que se comunican por **eventos con RabbitMQ y un outbox transaccional**. Las incidencias se identifican con **UUIDv7**. Se separan el **Reporte** de cada ciudadano y la **Incidencia** normalizada que los agrupa. Las fotos pasan a **Cloudinary** y el panel y el móvil ganan un **dashboard de indicadores**. La razón principal es cumplir los requisitos con la arquitectura más sencilla posible: tres servicios y no más, de modo que la caída de un servicio secundario nunca impida registrar ni gestionar incidencias. El principal riesgo es la complejidad operativa nueva (broker, tres bases de datos, consistencia eventual) para un equipo de cuatro personas y con un plazo de dos semanas.

## 2. Contexto y problema

- **Situación actual verificable:** monolito modular Spring Boot 4 con una base de datos PostgreSQL + PostGIS ([architecture.md](../architecture.md), [ADR-0006](../adr/0006-arquitectura-monolitica-inicial.md)).
  - `Incident` usa un identificador `Integer` y tiene estado, prioridad, técnico asignado y bloqueo optimista.
  - `StatusChange` guarda el historial de estados que ve el ciudadano.
  - Las fotos se guardan en un volumen Docker detrás de `PhotoStorage` ([ADR-0018](../adr/0018-almacenamiento-de-fotos-en-volumen-detras-de-interfaz.md)).
  - Los listados se paginan por cursor o por página y tienen índices ([ADR-0020](../adr/0020-paginacion-filtros-e-indices-de-incidencias.md)).
  - El JWT HS256 es propio ([ADR-0016](../adr/0016-autenticacion-con-jwt-propio.md)).
  - Existen los roles `CITIZEN`, `OPERATOR` y `TECHNICIAN`; no hay integraciones de contexto, broker de mensajes ni dashboard de indicadores.
- **Problema:**
  - Varios ciudadanos que avisan del mismo bache generan incidencias independientes, y el operador las gestiona por separado.
  - No hay un registro de auditoría con quién hizo cada cambio, más allá del historial de estados.
  - El operador no ve el contexto urbano de la incidencia.
  - Las fotos viven en un disco local que no sirve para un despliegue en la nube.
  - El operador no tiene indicadores del estado del servicio.
- **Motivación:** son los requisitos de finalización del profesor ([requirements.md → Funcionalidades de la segunda fase](../requirements.md#funcionalidades-de-la-segunda-fase)), que exige plasmarlos en un documento de diseño validado antes de implementarlos (RA05). RF30 y RF31 chocan con el ADR-0006, que hay que sustituir.

## 3. Objetivos, no objetivos y alcance

**Objetivos**

- O1. Los avisos de varios ciudadanos sobre el mismo problema acaban en **una sola incidencia**, y cada aviso sigue siendo trazable hasta ella (RF29).
- O2. **Ningún cambio de una incidencia queda sin auditar**, aunque el servicio de auditoría esté caído cuando ocurre (RF31, RA03).
- O3. La caída de un servicio secundario (contexto, auditoría) o de un proveedor externo (OpenWeatherMap, Cloudinary, portal de datos abiertos) **no impide registrar ni gestionar incidencias** (RA03, RF26).
- O4. El operador entiende el estado del servicio **de un vistazo** y el técnico el de sus trabajos, con respuestas que no se degradan al crecer el número de incidencias (RF27).
- O5. El operador ve el **contexto urbano y meteorológico** de cada incidencia en el momento en que se registró (RF30).
- O6. Una incidencia se puede **seguir entre servicios** por un identificador único (RA02).
- O7. Las fotos se guardan fuera de los servidores propios y la API **no transporta los bytes al leerlas** (RF28).
- O8. **Todo listado nuevo está paginado o acotado** y respaldado por un índice (RA01).

**No objetivos**

- N1. **Barrio y distrito automáticos** (RF21) y dirección normalizada (RF04). La incidencia conserva su coordenada. RF21 sigue en la lista de requisitos pendientes y se diseñará cuando se aborde.
- N2. **Gestión de usuarios y de categorías por el Administrador** (HU16, HU17). Las cuentas de Administrador y Auditor se siembran como las de operadores y técnicos.
- N3. **Auditar acciones administrativas** (RF18), porque todavía no existen. Cuando existan, se auditarán con el mismo mecanismo (ver 7.2).
- N4. **Fusión automática** de reportes por proximidad. Siempre decide una persona: el ciudadano o el operador.
- N5. **Cambiar la firma de los tokens** o revocarlos. Se mantiene el ADR-0016.
- N6. **Alta disponibilidad.** El diseño se ejecuta con Docker Compose y una instancia por servicio, también en la demostración en AWS según [ADR-0029](../adr/0029-despliegue-de-demostracion-en-aws.md) (7.6).
- N7. **Notificaciones** (RF14). El catálogo de eventos las facilita, pero no se diseñan aquí.
- N8. **Separar más servicios** (identidad, fotos, dashboard) mientras ninguna medición lo justifique.

**Dentro del alcance:** servicio de incidencias (modelo Reporte/Incidencia, UUIDv7, fusión y separación, outbox, indicadores, Cloudinary, roles nuevos), servicio de contexto, servicio de auditoría, RabbitMQ, reglas nuevas de Nginx, panel de gestión (dashboard, contexto y auditoría) y aplicación móvil (sumarse a una incidencia, «Mi resumen» del técnico).

**Fuera del alcance:** los no objetivos anteriores. No hay migración de datos porque no hay producción: las bases de datos locales se pueden recrear.

### Escenarios de uso

- **E1. Registrar un aviso nuevo (RF29).**
  1. Ana abre la app en calle Larios y escribe «Bache enorme».
  2. Antes de enviar, la app le muestra las incidencias abiertas a 200 m como máximo. Ninguna es la suya.
  3. Envía. Se crean su reporte y una incidencia nueva, en estado Registrada.
  4. Adjunta una foto al reporte.
  5. Unos segundos después, el servicio de contexto ha guardado el tiempo que hacía y los elementos urbanos cercanos.
  6. El servicio de auditoría ha registrado la creación.
- **E2. Sumarse a una incidencia (RF29, HU04).**
  1. Una hora después, Luis ve en la lista de incidencias cercanas «Bache — Registrada — 1 reporte».
  2. Pulsa «Es el mismo problema», escribe «Casi me caigo con la moto» y añade una foto.
  3. Su reporte queda enlazado a la incidencia de Ana, que pasa a tener 2 reportes.
  4. Luis sigue en «Mis incidencias» el estado de esa incidencia, pero no ve ni el texto ni la foto de Ana.
- **E3. Fusionar y separar (RF29).**
  1. El operador ve en el mapa dos incidencias abiertas a 20 m: «Bache» y «Agujero en la calzada».
  2. Abre la segunda y la fusiona en la primera. Sus reportes pasan a la primera, la segunda queda **Fusionada** y apunta a la primera, y quien la seguía ve «Se ha unido a otra incidencia».
  3. Más tarde descubre que uno de los reportes hablaba de otra acera y lo separa, con lo que se crea una incidencia nueva, en estado Registrada.
- **E4. Dashboard del operador (RF27).**
  1. El operador abre el panel y ve los indicadores: abiertas, registradas hoy, resueltas en el periodo, tiempo medio de resolución, reparto por estado y reparto por categoría.
  2. Debajo está el mapa.
  3. Filtra «Alumbrado, últimos 30 días» y cambian a la vez los números y el mapa.
  4. Pincha un marcador y abre el detalle.
- **E5. «Mi resumen» del técnico (RF27).** En la app, el técnico ve sus asignadas, las que tiene en curso, las resueltas este mes y su tiempo medio, junto con el mapa de sus trabajos y filtros por estado y prioridad.
- **E6. Contexto en el detalle (RF30).**
  1. El operador abre una incidencia de alcantarillado y ve que llovía (8 mm/h) cuando se registró.
  2. También ve que hay un contenedor a 15 m y un corte de tráfico activo a 200 m.
  3. Si el servicio de contexto está caído, el detalle muestra «Contexto no disponible» y todo lo demás funciona.
- **E7. Auditoría (RF31).** La auditora filtra «cambios de prioridad del último mes hechos por el operador X», abre la línea de tiempo de una incidencia y consulta el tiempo medio de Registrada a Validada.
- **E8. Auditoría caída (RA03).**
  1. El servicio de auditoría se cae de 10:00 a 10:15.
  2. A las 10:05 un operador valida una incidencia sin notar nada.
  3. El evento espera en la cola. A las 10:15 se registra con su instante original, 10:05.

## 4. Requisitos y drivers arquitectónicos

### 4.1. Funcionales y restricciones

| ID | Tipo | Necesidad / escenario | Criterio de aceptación y evidencia | Prioridad |
|---|---|---|---|---|
| RF27 | Funcional | Dashboard con mapa, indicadores y filtros para operadores y técnicos (E4, E5). | El panel muestra los seis indicadores y el mapa con los mismos filtros. El móvil del técnico muestra «Mi resumen» con sus trabajos. Pruebas de integración del endpoint de indicadores por rol. | Alta |
| RF28 | Funcional | Fotos en un servicio externo (E1). | Las fotos se guardan en Cloudinary. La descarga responde 302 a una URL firmada que caduca. No queda ningún binario en el volumen local. | Alta |
| RF29 | Funcional | Reportes unificados en una incidencia normalizada con trazabilidad (E1-E3). | Sumarse, fusionar y separar funcionan. Cada reporte conserva autor, texto, fotos y fecha y enlaza con su incidencia. Pruebas de dominio e integración. | Alta |
| RF30 | Funcional | Microservicio de contexto con base de datos propia y actualización periódica (E6). | Servicio desplegado con su base de datos. Datos abiertos recargados según su calendario. Contexto disponible por UUID de incidencia. | Alta |
| RF31 | Funcional | Microservicio de auditoría con base de datos propia, dashboard y rol Auditor (E7, E8). | Cada evento del catálogo (7.2) produce una entrada. Dashboard con registro filtrable, línea de tiempo e indicadores, accesible para Auditor y Administrador. | Alta |
| RA01 | Funcional | Paginación de todas las lecturas masivas. | Cada endpoint nuevo de la sección 7.2 tiene límite o cursor y un índice que lo respalda. | Alta |
| RA02 | Funcional | UUID de incidencia entre servicios. | La incidencia se identifica por el mismo UUIDv7 en la API, los eventos y las bases de datos de contexto y auditoría. | Alta |
| RA03 | Funcional | Estrategias ante la indisponibilidad de un componente. | Cada dependencia de 7.4 se verifica con un fallo inyectado (sección 10). | Alta |
| RC01 | Restricción | El JWT no cambia (fuera del alcance de #170). | Los tres servicios validan el mismo token HS256. | — |
| RC02 | Restricción | Ejecución local con Docker Compose en los portátiles del equipo. | `docker compose up` levanta todo el sistema. | — |
| RC03 | Restricción | Planes gratuitos de Cloudinary y OpenWeatherMap. | Llamadas acotadas por caché (7.4). Métricas de uso. | — |
| RC04 | Restricción | Licencia de los datos abiertos de Málaga: CC BY-SA 4.0. | El panel atribuye la fuente al mostrar el contexto. | — |
| RC05 | Restricción | Plazo: implementación en la Entrega 4. | Plan por pasos entregables (sección 9). | — |

### 4.2. Calidad (SLOs provisionales)

> **Origen de todos los umbrales:** propuesta del equipo, pendiente de medición en #149. No están medidos. Se confirmarán o corregirán con la línea base y los experimentos de la práctica ([practica-k6-observabilidad.md](../course/practica-k6-observabilidad.md)). Todos suponen un millón de incidencias sintéticas.

| ID | Escenario y condiciones | SLI | Umbral provisional | Método de validación |
|---|---|---|---|---|
| RQ01 | Ciudadanos registran reportes con carga sostenida y luego con un pico (experimento 3). | Latencia p95 de `POST /api/reports`; tasa de errores. | p95 ≤ 500 ms; errores < 1 % | k6 `ramping-arrival-rate`, `http_req_duration`, `http_req_failed` |
| RQ02 | Operadores abren el dashboard mientras se registran reportes. | Latencia p95 de `GET /api/dashboard/indicators`. | p95 ≤ 500 ms | k6 con dos escenarios simultáneos |
| RQ03 | Mapa del operador, con un millón de incidencias (EC01). | Latencia p95 de `GET /api/incidents/map`. | p95 ≤ 1 s (EC01 exige < 5 s) | k6 y experimento 4 |
| RQ04 | Un cambio de estado llega a auditoría. | Retraso entre `occurredAt` y `recordedAt`. | p95 ≤ 10 s | Métrica del consumidor (Micrometer) |
| RQ05 | Auditoría caída y después recuperada (E8). | Eventos del catálogo sin entrada de auditoría. | 0 | Fallo inyectado y comparación del outbox con la auditoría |
| RQ06 | Contexto de una incidencia nueva. | Tiempo hasta que el contexto está `COMPLETE`, con los proveedores disponibles. | p95 ≤ 60 s | Métrica del servicio de contexto |
| RQ07 | Disponibilidad del registro de reportes. | Peticiones correctas de `POST /api/reports` sobre el total. | 99,5 % mensual | Prometheus |
| RQ08 | OpenWeatherMap, Cloudinary o un servicio secundario caídos. | Registros de reporte fallidos por esa causa. | 0 | Fallo inyectado (sección 10) |
| RQ09 | Un pico de registros no agota el cupo meteorológico. | Llamadas a OpenWeatherMap por hora. | Por debajo del límite del plan gratuito | Métrica `context.weather.calls` |

## 5. Arquitectura actual y dependencias

- **C4 Contexto/Contenedores:** [architecture.md → Niveles 1 y 2](../architecture.md#nivel-2-contenedores) y [workspace.dsl](../workspace.dsl).
- **Flujo actual:**
  - La app móvil y el panel llaman por HTTP/JSON al backend. El panel pasa por un Nginx que reenvía `/api/`.
  - El backend guarda todo en una sola base de datos PostgreSQL + PostGIS y las fotos en el volumen `incident_photos`.
  - No hay comunicación asíncrona.
- **Dependencias y restricciones:**
  - Teselas de OpenStreetMap, en los clientes.
  - Sin integraciones externas en el backend. OpenWeatherMap ([ADR-0009](../adr/0009-openweathermap-para-meteorologia.md)) y los datos abiertos de Málaga ([ADR-0008](../adr/0008-datos-abiertos-del-ayuntamiento-de-malaga.md)) están decididos, pero no implementados.

## 6. Alternativas consideradas

**Criterios de comparación (por orden):** cumplir los requisitos; no bloquear el registro ni la gestión ante fallos (RA03); rendimiento con millones de incidencias; simplicidad para un equipo de cuatro con plazo de una entrega; coherencia con lo que se enseña en la asignatura.

### 6.1. División en servicios

| Alternativa | Descripción | Ventajas | Inconvenientes / riesgos | Evidencia |
|---|---|---|---|---|
| **A (elegida)** | El monolito pasa a ser el servicio de incidencias. Se añaden los servicios de contexto y de auditoría. | Mínimo que cumple RF30 y RF31; conserva las transacciones locales del ciclo de vida; tres despliegues. | El servicio de incidencias escala como un bloque. | RF30 y RF31 solo exigen esos dos servicios. |
| B | Además se separan identidad y/o fotos. | Escalado y despliegue más separados. | Más dependencias por petición; la autenticación se convierte en un punto único de fallo; ninguna medición lo justifica. | La pauta de [requirements.md](../requirements.md#pautas-de-diseño) exige justificar cada separación con una medición. |
| C | Microservicios por agregado (reportes, incidencias, usuarios, dashboard). | Separación máxima. | Fusionar reportes exigiría transacciones distribuidas; operación inasumible para el equipo. | — |

### 6.2. Comunicación entre servicios

Hay tres flujos: cambios → auditoría, incidencia nueva → contexto, y lecturas del panel. Las lecturas van por REST en todos los casos.

| Alternativa | Descripción | Ventajas | Inconvenientes / riesgos | Evidencia |
|---|---|---|---|---|
| A | REST síncrono: el servicio de incidencias llama a auditoría y a contexto. | Simple; sin infraestructura nueva. | Si auditoría cae, o se bloquea la operación o se pierde el registro (incumple RF31 o RA03). Un reintento en memoria se pierde si el servicio reinicia. | Escenario E8. |
| **B (elegida)** | Eventos con broker y outbox transaccional. | La caída de un consumidor no afecta a nadie; no se pierden eventos; es fácil añadir consumidores (notificaciones). | Un broker más que operar; consistencia eventual; entrega «al menos una vez», que exige consumidores idempotentes. | Patrón estándar de mensajería entre microservicios. |
| C | Outbox sin broker: los consumidores consultan cada pocos segundos un *feed* `GET /internal/events?after=`. | Igual de fiable que B y sin infraestructura nueva. | Consultas periódicas; cada consumidor nuevo repite el sondeo; menos estándar. | — |

### 6.3. Broker de mensajes

| Alternativa | Ventajas | Inconvenientes |
|---|---|---|
| **RabbitMQ (elegida)** | Sencillo; `spring-boot-starter-amqp`; cola de fallidos (*dead-letter*) de serie; interfaz web; métricas para Prometheus; ligero. | Los mensajes no se pueden releer tras consumirlos. No hace falta: el histórico lo guarda auditoría. |
| Apache Kafka | Log que se puede releer; orden por clave; volúmenes enormes. | Mucho más complejo (particiones, *offsets*); pesado en memoria; sobredimensionado para nuestro volumen. |
| Redis Streams | Ligero; se puede releer; Redis ya está para la caché meteorológica (6.11). | Soporte en Spring menos directo; mezcla en el mismo servidor la caché, que se puede perder, con eventos que no se pueden perder. |

### 6.4. Punto de entrada

| Alternativa | Ventajas | Inconvenientes |
|---|---|---|
| **A (elegida): Nginx como proxy inverso**, con reglas nuevas `/api/audit/` y `/api/context/` | Ya existe en el panel; una sola URL para los clientes; CORS centralizado. El dashboard de auditoría no depende del servicio de incidencias. | Auditoría y contexto quedan expuestos a los clientes, protegidos por JWT. |
| B: el servicio de incidencias como fachada | Los microservicios quedan internos. | Duplica los endpoints de auditoría y contexto; si incidencias cae, cae el dashboard de auditoría. |
| C: sin punto de entrada | Ningún componente intermedio. | Los clientes conocen la topología; cambiarla obliga a publicar una versión nueva del móvil. |

### 6.5. Autenticación entre servicios

| Alternativa | Ventajas | Inconvenientes |
|---|---|---|
| **A (elegida): cada servicio valida el JWT** con el `JWT_SECRET` compartido; solo incidencias emite tokens | Defensa en profundidad; reutiliza la configuración de Spring Security; no cambia el ADR-0016. | El secreto se comparte entre tres servicios (riesgo ya aceptado en el ADR-0016). |
| B: solo valida el gateway y pasa la identidad en cabeceras | El secreto está en un solo sitio. | Nginx necesitaría un módulo JWT; un servicio expuesto por error permitiría suplantar a cualquiera. |

### 6.6. Reporte e incidencia (RF29)

| Alternativa | Descripción | Ventajas | Inconvenientes |
|---|---|---|---|
| **A (elegida)** | Dos entidades: el **Reporte**, aportación de un ciudadano, y la **Incidencia**, el problema, que agrupa reportes. | Semántica de RF29; el operador gestiona problemas; los indicadores cuentan problemas; el ciudadano sigue su reporte directamente. | Tabla nueva; cambia el flujo de registro. |
| B | Todo son incidencias; los duplicados nacen o quedan `MERGED` y apuntan a la principal. | Sin entidad nueva. | Todas las consultas deben excluir las fusionadas; el ciudadano tiene que seguir el puntero para ver el estado real; la tabla crece con cada «yo también». |

**Quién decide que dos avisos son el mismo problema:**

| Alternativa | Ventajas | Inconvenientes |
|---|---|---|
| Fusión automática por distancia y tiempo | Sin trabajo para el operador. | Un falso positivo esconde un problema real; umbrales inventados. |
| Solo el operador fusiona | Siempre decide una persona. | Trabajo extra en los picos. |
| **El ciudadano se suma y además el operador fusiona y separa (elegida)** | Deduplica en origen sin coste; el operador corrige. | El ciudadano puede equivocarse; se mitiga porque el operador puede separar. |

### 6.7. Identificadores (RA02)

| Alternativa | Ventajas | Inconvenientes |
|---|---|---|
| UUID solo en Incidencia, Reporte y Fotografía | Índices más pequeños en el resto. | Dos tipos de identificador y una regla que recordar. |
| **UUIDv7 en todas las entidades; entero en los catálogos fijos (`Role`, `Status`, `Category`) (elegida)** | Regla simple («lo que crean los usuarios lleva UUID; lo que siembra Flyway, entero»); nada que crece se puede enumerar; idempotencia de reintentos desde el cliente; UUIDv7 inserta en orden y no fragmenta el índice. | 16 bytes frente a 4 en claves e índices (hipótesis H-2). |
| Entero como clave primaria y columna `uuid` pública | Pensada para migrar datos existentes. | Sin datos que migrar, solo añade un segundo identificador. |
| UUID también en los catálogos | Una sola regla. | Semillas y migraciones más incómodas sin beneficio. |

### 6.8. Fotos (RF28)

Proveedor: **Cloudinary**, el ejemplo del profesor. Amazon S3 se descarta por ahora porque el equipo no tiene experiencia con él y las fotos no deben depender del intento de despliegue en AWS.

| Alternativa | Ventajas | Inconvenientes |
|---|---|---|
| A: subida y descarga a través del backend | Solo cambia la implementación de `PhotoStorage`. | El backend transporta todos los bytes de las lecturas, que son mucho más frecuentes que las subidas; desaprovecha la CDN. |
| **B (elegida): subida por el backend; descarga con `302` a una URL firmada de corta duración** | Se conserva la validación (tamaño, tipo, *magic bytes*, límite de 3) y el control de acceso; el backend no transporta las lecturas. | Una URL firmada normal de Cloudinary no caduca; la que sí lo hace es la de descarga de su API (`privateDownload` con `expires_at`), que no pasa por la CDN, consume el doble de ancho de banda y no admite miniaturas desde el SDK. Quien tenga la URL puede ver la foto mientras no caduque. |
| C: subida y descarga directas desde el cliente, firmadas por el backend | El backend nunca toca bytes. | Perdemos nuestra validación de *magic bytes*; hay que reescribir la subida en los dos clientes. |

### 6.9. Base de datos por servicio

| Alternativa | Ventajas | Inconvenientes |
|---|---|---|
| Un servidor PostgreSQL con tres bases de datos y usuarios separados | Un contenedor; menos RAM. | Comparten CPU, disco y conexiones: un pico de auditoría afecta a incidencias; un único punto de fallo. |
| **Un contenedor PostgreSQL por servicio (elegida)** | Aislamiento real de recursos y de fallos, demostrable para RA03. | Más RAM en los portátiles (riesgo R-2); tres bases de datos que vigilar. |

### 6.10. Contexto: cuándo se calcula

| Alternativa | Ventajas | Inconvenientes |
|---|---|---|
| **Instantánea al registrarse, por evento (elegida)** | El tiempo es el del momento del aviso, útil para correlacionar (RF25); leerlo es una consulta por clave. | Llega unos segundos después de crear la incidencia. |
| Calculado al leer | Nada que guardar. | Daría el tiempo de *ahora*; cada apertura del detalle consume cupo de la API. |

### 6.11. Meteorología: bajo demanda o periódica

RF30 dice que «la extracción se actualiza periódicamente». El profesor confirmó en la revisión cómo se cumple: los datos que cambian en el momento, como el tiempo, se piden cuando hacen falta y se cachean con una validez corta (alternativa A); los que cambian poco, como los elementos urbanos, se guardan en la base de datos del servicio y se recargan periódicamente (6.12).

| Alternativa | Descripción | Ventajas | Inconvenientes |
|---|---|---|---|
| **A (elegida): bajo demanda con caché** | Al consumir `ReportSubmitted`, el servicio redondea la coordenada a una celda de unos 1 km, la busca en una caché en **Redis** (clave por celda con caducidad de 30 min) y solo si no está llama a OpenWeatherMap. Si falla, reintenta con espera creciente. | Solo se piden las zonas con incidencias; las llamadas quedan acotadas por celdas y tiempo, no por número de incidencias, así que escala en los picos; usa la coordenada exacta, que es por lo que se aceptó OpenWeatherMap; patrón *cache-aside* de la asignatura; Redis es conocido por el equipo y la caché se comparte entre instancias si el servicio escala. | Añade un contenedor (Redis). Si la API está caída justo al llegar la incidencia, no hay dato hasta que un reintento funcione. Se acepta porque el proceso es asíncrono y la incidencia no se ve afectada. |
| B: muestreo periódico | Cada hora se pide el tiempo de una rejilla fija de puntos que cubre el término municipal (unos 12-20), y la incidencia toma la observación del punto más cercano. | Cumple «periódicamente» al pie de la letra; siempre hay un dato de respaldo; número de llamadas fijo. | Pide continuamente el tiempo de zonas sin incidencias; la precisión es la de la rejilla y la hora; añade una tarea programada. |
| C: A con B como respaldo | Precisión de A y respaldo de B. | La suma del código de las dos. |

En las tres alternativas, la **recarga de los datos abiertos es periódica** (6.12), porque esos datos cambian sin que haya incidencias.

### 6.12. Datos abiertos

Se cargan los conjuntos del [portal de datos abiertos de Málaga](https://datosabiertos.malaga.eu/) que tengan geometría (GeoJSON o CSV con coordenadas), y se recargan de forma asíncrona con una tarea programada de Spring (`@Scheduled`). Cada conjunto tiene su propia frecuencia de recarga, según lo que tarde en cambiar: los que apenas cambian, como semáforos o arbolado, cada dos semanas; los que cambian a diario, como los cortes de tráfico, cada noche. La lista concreta de conjuntos se decide al implementar el paso 4 del plan. Ejemplos verificados en el portal: contenedores (envases, industriales, ropa, aceite, pilas), «Zona verde» y «Cortes de tráfico». El diseño admite cualquier conjunto con geometría sin cambiar el código: cada conjunto es una fila de configuración.

| Alternativa | Ventajas | Inconvenientes |
|---|---|---|
| **Copia local con recarga periódica (elegida)** | Consultas espaciales locales y rápidas con PostGIS; si el portal cae, se sigue usando la copia anterior. | Los datos pueden ir hasta un ciclo de recarga por detrás. |
| Consulta al portal en cada incidencia | Datos al día. | Dependencia síncrona de un portal sin disponibilidad garantizada ([ADR-0008](../adr/0008-datos-abiertos-del-ayuntamiento-de-malaga.md)); consultas espaciales en el portal no garantizadas. |

### 6.13. Indicadores del dashboard

| Alternativa | Ventajas | Inconvenientes |
|---|---|---|
| Conteo en directo | Siempre exacto; nada que mantener. | Recorre millones de filas en cada apertura y compite con los registros en los picos (pregunta del experimento 3). |
| **Caché en Redis de 60 s por combinación de filtros (elegida)** | El profesor pide una caché para el dashboard; Redis ya está en el diseño (6.11); solo se calcula lo que alguien consulta. | Hasta 1 minuto de retraso; un fallo de caché recorre las incidencias del periodo (hipótesis H-1). |
| Vista materializada agregada, refrescada cada minuto | Respuesta constante sea cual sea el volumen; nativa de PostgreSQL. | El refresco recalcula toda la agregación aunque nadie mire el dashboard; una estructura más que mantener. Queda como alternativa si H-1 no se cumple. |
| Contadores que se actualizan en cada cambio | Al día. | En un pico, todas las transacciones compiten por la misma fila; es fácil que los contadores se desincronicen. |

Para el técnico se usa la misma caché, con su identificador en la clave. Si Redis falla, los indicadores se calculan en directo.

**Dónde vive el dashboard del técnico:** en una pantalla «Mi resumen» de la app móvil. Se descartan abrir el panel a los técnicos (contradice el [ADR-0014](../adr/0014-aplicacion-movil-y-panel-de-gestion-web.md)) y dejar al técnico sin dashboard (incumple RF27 tal como está escrito).

### 6.14. Alcance y crecimiento de la auditoría

| Decisión | Alternativas | Elección y motivo |
|---|---|---|
| Qué se audita | Solo estados · Todas las modificaciones de incidencias y reportes · Además, las acciones administrativas | **Todas las modificaciones**. RF31 pide «los cambios realizados». Las acciones administrativas se añadirán al catálogo cuando existan (N3). `StatusChange` se mantiene en el servicio de incidencias porque alimenta el historial del ciudadano y no debe depender de auditoría. |
| Crecimiento | Particionado mensual sin borrado · Tabla única con retención · Tabla única sin límite | **Particionado mensual**, nativo en PostgreSQL (`PARTITION BY RANGE`). Las consultas por fecha solo tocan sus meses y los meses antiguos se pueden archivar. Borrar choca con «registro inalterable». La retención legal es una pregunta abierta (Q-3). |

## 7. Diseño propuesto

### 7.1. Visión y diagramas C4

- **Contexto (L1):** sin cambios de actores salvo **Administrador** y **Auditor**, que usan el panel. Sistemas externos nuevos: **Cloudinary** y **RabbitMQ** (interno). OpenWeatherMap y el portal de datos abiertos pasan de «previstos» a «integrados».
- **Contenedores (L2):** hay que actualizar [workspace.dsl](../workspace.dsl) y [architecture.md](../architecture.md) al implementar.

```mermaid
flowchart LR
    citizen[Ciudadano]
    technician[Técnico]
    staff[Operador · Administrador · Auditor]

    subgraph system[UrbanPulse]
        mobile[Aplicación móvil<br/>React Native · Expo]
        web[Panel de gestión<br/>React · Vite]
        gw[Nginx<br/>proxy inverso]
        inc[Servicio de incidencias<br/>Spring Boot]
        ctx[Servicio de contexto<br/>Spring Boot]
        aud[Servicio de auditoría<br/>Spring Boot]
        mq[[RabbitMQ]]
        cache[(Redis<br/>caché)]
        dbi[(BD incidencias<br/>PostgreSQL · PostGIS)]
        dbc[(BD contexto<br/>PostgreSQL · PostGIS)]
        dba[(BD auditoría<br/>PostgreSQL)]
    end

    cld[Cloudinary]
    owm[OpenWeatherMap]
    oda[Datos abiertos<br/>Málaga]

    citizen --> mobile
    technician --> mobile
    staff --> web
    mobile -->|HTTPS / JSON| gw
    web -->|HTTPS / JSON| gw
    gw -->|/api/**| inc
    gw -->|/api/context/**| ctx
    gw -->|/api/audit/**| aud
    inc --> dbi
    ctx --> dbc
    ctx -->|cache-aside| cache
    inc -->|cache-aside| cache
    aud --> dba
    inc -->|outbox → eventos| mq
    mq -->|ReportSubmitted · ReportSplit| ctx
    mq -->|todos los eventos| aud
    inc -->|subida · URL firmada| cld
    mobile -.->|descarga por URL firmada| cld
    web -.->|descarga por URL firmada| cld
    ctx -->|bajo demanda + caché| owm
    ctx -->|recarga periódica| oda
```

La app móvil pasa a apuntar al Nginx (`EXPO_PUBLIC_API_URL`) en lugar de al backend directamente.

- **Componentes (L3):** el servicio de incidencias añade los módulos `report` (reportes, sumarse, fusionar, separar), `outbox` (tabla y publicador), `dashboard` (indicadores) y una implementación `CloudinaryPhotoStorage`. Contexto y auditoría siguen la misma estructura por capas que el backend actual.
- **Secuencia: registrar un reporte (E1) y propagar el evento.**

```mermaid
sequenceDiagram
    participant App as App móvil
    participant Inc as Servicio de incidencias
    participant DBI as BD incidencias
    participant Pub as Publicador del outbox
    participant MQ as RabbitMQ
    participant Ctx as Servicio de contexto
    participant Aud as Servicio de auditoría

    App->>Inc: POST /api/reports {id, título, …, incidentId?}
    Inc->>DBI: BEGIN · INSERT report (+ incident si es nueva) · INSERT outbox(ReportSubmitted) · COMMIT
    Inc-->>App: 201 {report, incident}
    loop cada segundo, sin esperar entre lotes llenos
        Pub->>DBI: SELECT outbox pendientes (lote ≤ 100)
        Pub->>MQ: publish (confirmación del broker)
        Pub->>DBI: UPDATE outbox SET published_at
    end
    MQ->>Aud: ReportSubmitted
    Aud->>Aud: INSERT audit_entry (único por eventId)
    MQ->>Ctx: ReportSubmitted (solo si la incidencia es nueva)
    Ctx->>Ctx: caché por celda → OpenWeatherMap si no está · elementos cercanos (PostGIS)
    Ctx->>Ctx: INSERT incident_context (único por incidentId)
```

- **Secuencia: fusionar (E3).**
  1. `POST /api/incidents/{destino}/merge {sourceIncidentId}`.
  2. En una transacción: bloquea las dos incidencias en orden de identificador (`SELECT … FOR UPDATE`, sin interbloqueos) y comprueba que son distintas, que el destino está abierto y que el origen está en `REPORTED` o `VALIDATED`, sin técnico.
  3. Mueve los reportes y las fotos del origen al destino, pone el origen en `MERGED` con `merged_into_id`, actualiza `report_count`, escribe `StatusChange` y guarda en el outbox `IncidentsMerged` y el `IncidentStatusChanged` del origen.

### 7.2. Interfaces y contratos

Todas las rutas pasan por Nginx. Los identificadores de entidades son UUIDv7 en formato texto. Errores con `ApiErrorResponse` y mensaje en español, como ahora. OpenAPI con springdoc en cada servicio.

**Servicio de incidencias: cambios y rutas nuevas**

| Método | Ruta | Acceso | Descripción | Límite (RA01) |
|---|---|---|---|---|
| `POST` | `/api/reports` | Ciudadano | Registra un reporte `{ id?, title, description, latitude, longitude, categoryId?, incidentId? }`. Sin `incidentId` crea una incidencia nueva en `REPORTED`; con él, se suma a una incidencia abierta (409 si ya no está abierta o el ciudadano ya tiene un reporte en ella; 400 si está a más de 200 m). Un `id` generado por el cliente hace el reintento idempotente: si existe y es del mismo autor, devuelve el reporte existente. Sustituye a `POST /api/incidents`. | — |
| `GET` | `/api/incidents/nearby?latitude=&longitude=` | Ciudadano | Incidencias **abiertas** en un radio de 200 m: solo título, categoría, estado, localización redondeada, número de reportes y si el ciudadano ya tiene uno en ella. | Máx. 10, índice GiST |
| `GET` | `/api/reports/mine?page=&size=` | Ciudadano | Sus reportes con el estado de la incidencia a la que pertenecen y `mergedFromIncidentId`: la incidencia de la que vino el reporte por una fusión, o nulo. Sustituye a `/api/incidents/mine`. | Máx. 50 por página, índice `(reporter_id, created_at DESC, id DESC)` |
| `GET` | `/api/reports/{id}` | Ciudadano autor · Operador · Técnico asignado | Detalle del reporte. | — |
| `GET` | `/api/incidents/{id}/reports?cursor=&size=` | Operador · Técnico asignado | Reportes de una incidencia, con texto y fotos. | Máx. 50, cursor, índice `(incident_id, created_at, id)` |
| `POST` | `/api/incidents/{id}/merge` | Operador | `{ sourceIncidentId }`. Fusiona el origen en `{id}` (E3). 409 si alguna no está abierta, si el origen tiene técnico o si son la misma. | — |
| `POST` | `/api/reports/{id}/split` | Operador | Saca el reporte de su incidencia y crea una nueva en `REPORTED`. 409 si es el único reporte de la incidencia o si esta no está abierta. | — |
| `POST` | `/api/reports/{id}/photos` | Ciudadano autor | De 1 a 3 fotos por reporte; misma validación que el [ADR-0018](../adr/0018-almacenamiento-de-fotos-en-volumen-detras-de-interfaz.md). | 3 por reporte |
| `POST` | `/api/incidents/{id}/photos` | Técnico asignado | Fotos de la resolución, sin reporte. | 3 por incidencia |
| `GET` | `/api/incidents/{id}/photos/{photoId}` | Según permisos | `302` a una URL firmada de Cloudinary que caduca en 5 min (provisional). El ciudadano solo accede a las fotos de su reporte y a las del técnico. | — |
| `GET` | `/api/dashboard/indicators?createdAfter=&createdBefore=&categoryId=&priority=` | Operador · Técnico | `{ open, reportedToday, resolvedInPeriod, avgResolutionHours, byStatus[], byCategory[], refreshedAt }`. El operador ve todas las incidencias; el técnico, solo las suyas. Los filtros de fecha se aplican al registro, salvo `resolvedInPeriod` y `avgResolutionHours`, que usan la fecha de resolución (sin fechas, los últimos 30 días). Caché de 60 s en Redis. | Respuesta de tamaño fijo |
| Todas | `/api/incidents/{id}/…` existentes | Sin cambios de permisos | `{id}` pasa a ser UUID. El listado, el mapa y los indicadores excluyen `MERGED`. `GET /api/incidents/{id}` añade `reportCount` y, si está fusionada, `mergedIntoId`. | Igual que ahora |

**Servicio de contexto**

| Método | Ruta | Acceso | Descripción | Límite |
|---|---|---|---|---|
| `GET` | `/api/context/incidents/{incidentId}` | Operador · Técnico · Administrador | `{ status: PENDING\|COMPLETE\|PARTIAL, weather: { temperature, precipitation, condition, observedAt, source }, nearby: [{ dataset, type, name, distanceMeters }], attribution, computedAt }`. 404 si todavía no se ha procesado. | `nearby` con un máximo de 5 por conjunto |
| `GET` | `/api/context/datasets` | Operador · Administrador | Conjuntos cargados, con su número de elementos, la última recarga y si falló. | Lista acotada por configuración |

**Servicio de auditoría**

| Método | Ruta | Acceso | Descripción | Límite |
|---|---|---|---|---|
| `GET` | `/api/audit/entries?incidentId=&actorId=&role=&type=&from=&to=&cursor=&size=` | Auditor · Administrador | Registro filtrable, del más reciente al más antiguo. | Máx. 100, cursor `(occurred_at, id)` |
| `GET` | `/api/audit/incidents/{incidentId}/timeline?cursor=&size=` | Auditor · Administrador | Línea de tiempo de una incidencia, de la más antigua a la más reciente. | Máx. 100, cursor |
| `GET` | `/api/audit/indicators?from=&to=` | Auditor · Administrador | Cambios por día, por rol y por tipo; tiempo medio entre estados; fusiones. | Rango máximo de 90 días |

**Eventos (RabbitMQ)**

- Un *topic exchange* `urbanpulse.events`, con el tipo de evento como clave de enrutado.
- La cola `audit.events` se enlaza a `#` (todos los eventos); la cola `context.reports` se enlaza a `ReportSubmitted` y a `ReportSplit`, los dos que crean incidencias. Cada cola tiene su cola de fallidos (`*.dlq`). La de contexto tiene además una cola de reintento, `context.reports.retry`, donde un evento que falla espera antes de volver.
- Sobre común, JSON:

```json
{
  "eventId": "0193…",
  "type": "IncidentStatusChanged",
  "version": 1,
  "occurredAt": "2026-11-30T10:05:00.123Z",
  "incidentId": "0193…",
  "requestId": "5f0c…",
  "actor": { "userId": "0193…", "role": "OPERATOR" },
  "payload": { "from": "REPORTED", "to": "VALIDATED", "note": null }
}
```

| Tipo | Cuándo | `payload` |
|---|---|---|
| `ReportSubmitted` | Un ciudadano registra un reporte o se suma | `reportId`, `newIncident`, `latitude`, `longitude`, `categoryId` |
| `IncidentStatusChanged` | Validar, rechazar, asignar, empezar, resolver; el origen de una fusión (`to`: `MERGED`); la incidencia creada al separar (`from` nulo, `to`: `REPORTED`) | `from`, `to`, `note` |
| `IncidentPriorityChanged` | Cambia la prioridad o su justificación | `from`, `to`, `justification` |
| `IncidentAssigned` | Se asigna un técnico | `technicianId` |
| `PhotoAttached` | Se adjunta una foto | `photoId`, `reportId` (nulo si es del técnico) |
| `IncidentsMerged` | Fusión | `sourceIncidentId`, `targetIncidentId`, `movedReportIds` |
| `ReportSplit` | Separación | `reportId`, `fromIncidentId`, `newIncidentId`, `latitude`, `longitude` |

- **A qué incidencia pertenece un evento:** `incidentId` es la incidencia que cambia. Fusionar y separar cambian dos, así que cada operación genera dos eventos y la línea de tiempo de ambas queda completa sin que auditoría tenga que interpretar el `payload`:
  - Fusionar: `IncidentsMerged` con el destino e `IncidentStatusChanged` con el origen.
  - Separar: `ReportSplit` con la incidencia original e `IncidentStatusChanged` con la nueva. Este último marca su inicio, que necesitan los tiempos medios entre estados. Contexto usa `newIncidentId` del `payload` de `ReportSplit`.
- **Sin datos personales:** los eventos llevan `userId` y rol, nunca nombre ni email, y tampoco el texto del reporte.
- **Versionado:** un cambio incompatible crea `version: 2` y los consumidores aceptan las dos durante la transición. Añadir campos no cambia la versión.
- **Idempotencia:** entrega al menos una vez. Auditoría descarta los duplicados por la restricción única de `event_id`; contexto, por la clave primaria `incident_id`.
- **Correlación:** `requestId` es el identificador (`X-Request-Id`) de la petición que originó el evento; se guarda con él en el outbox. Es nulo si el evento no viene de una petición. Solo sirve para seguirla en los logs: no detecta duplicados, porque una petición puede generar varios eventos y un reintento puede llegar con otro identificador.
- **Orden:** una única cola por consumidor con un solo consumidor activo conserva el orden de publicación, salvo en los eventos que contexto reintenta, donde el orden no importa. Auditoría ordena siempre por `occurredAt`, no por orden de llegada.
- **Acciones administrativas (N3):** cuando existan, se añaden al catálogo con `incidentId` nulo.

### 7.3. Modelo y gestión de datos

Cada servicio es el **único dueño** de su base de datos. Ningún servicio lee ni escribe en la de otro: la información viaja por eventos o por la API.

**BD de incidencias** (dueño: servicio de incidencias)

| Tabla | Cambios / columnas | Índices | Crecimiento |
|---|---|---|---|
| `incident` | `id uuid`; `merged_into_id uuid` (nulo); `report_count`; `resolved_at`; el título, la descripción, la localización y la categoría se copian del primer reporte y no cambian al fusionar o separar; `merged_into_id` apunta al destino directo; `reporter_id` pasa a `report`. Nuevo estado `MERGED` en `Status`. | Los de ADR-0020, sobre `uuid`. Ninguno sobre `merged_into_id`: no se consulta por él. | Uno por problema, menos que reportes |
| `report` | `id uuid`, `incident_id`, `reporter_id`, `title`, `description`, `location`, `category_id`, `created_at`, `merged_from_incident_id` (nulo salvo que llegara por una fusión; separar lo vacía) | `(incident_id, created_at, id)`, `(reporter_id, created_at DESC, id DESC)`, `(reporter_id, incident_id)` | Uno por aviso. Es la tabla que más crece del servicio; acceso siempre por índice. |
| `attachment` | `id uuid`, `incident_id`, `report_id` (nulo para fotos del técnico), `storage_key` (`public_id` de Cloudinary) | `(incident_id, id)`, `(report_id, id)` | Máx. 3 por reporte y 3 del técnico por incidencia |
| `user`, `status_change` | Pasan a `uuid`. Roles nuevos `ADMINISTRATOR` y `AUDITOR`, con cuentas en `db/dev-seed`. | Sin cambios | Sin cambios |
| `outbox_event` | `id uuid`, `type`, `version`, `occurred_at`, `incident_id`, `request_id`, `actor_id`, `actor_role`, `payload jsonb`, `published_at` (nulo hasta publicarse) | Parcial `(occurred_at, id) WHERE published_at IS NULL`; parcial `(published_at)` cuando no es nulo, para la purga | Acotada: los publicados se borran a los 7 días (provisional) |

**BD de contexto** (dueño: servicio de contexto)

| Tabla | Contenido | Índices | Crecimiento |
|---|---|---|---|
| `incident_context` | `incident_id uuid` (PK), `status`, `latitude`, `longitude`, el tiempo (temperatura, precipitación, estado, `observed_at`, fuente), `nearby jsonb` (copia de nombre, tipo y distancia, para que la instantánea no cambie al recargar los datos abiertos), `computed_at` | PK | Uno por incidencia; acceso por clave |
| `dataset` | Configuración de cada conjunto: nombre, URL, formato, licencia, frecuencia, `refreshed_at`, `feature_count`, último error | — | Unas pocas filas |
| `dataset_feature` | `dataset_id`, `type`, `name`, `geom geometry(Geometry, 4326)`, `attributes jsonb` | GiST `(geom)`, `(dataset_id)` | Acotada por el tamaño de los conjuntos. La recarga sustituye el conjunto entero en una transacción. |
| `processed_event` | `event_id`, `processed_at` | PK, `(processed_at)` | Purga a los 7 días |

Los indicadores del dashboard se guardan en **Redis** durante 60 s, con el rol, el técnico y los filtros en la clave.

La caché meteorológica vive en **Redis**, usado solo como caché: sin persistencia (ni RDB ni AOF), cada clave caduca a los 30 min y `maxmemory` con la política `allkeys-lru` acota la memoria. Su tamaño lo acotan el número de celdas y la caducidad, no el número de incidencias.

**BD de auditoría** (dueño: servicio de auditoría)

| Tabla | Contenido | Índices | Crecimiento |
|---|---|---|---|
| `audit_entry` | `id uuid`, `event_id`, `type`, `incident_id`, `actor_id`, `actor_role`, `occurred_at`, `recorded_at`, `before jsonb`, `after jsonb`. **Particionada por mes** sobre `occurred_at`; PK `(id, occurred_at)`; único `(event_id, occurred_at)`. | `(incident_id, occurred_at)`, `(actor_id, occurred_at)`, `(type, occurred_at)` | Crece sin límite por definición. El particionado mensual acota lo que toca cada consulta, y una tarea programada mantiene creadas las de los 3 meses siguientes. Una partición por defecto recoge lo que no encaje en ninguna. |

- **Inalterable:** el usuario de base de datos del servicio solo tiene `INSERT` y `SELECT` sobre `audit_entry`; las migraciones usan otro usuario. Para crear particiones, el servicio llama a una función SQL de ese otro usuario (`SECURITY DEFINER`, con `search_path` fijo), que solo sabe crear la partición de un mes: el servicio no puede crear, modificar ni borrar tablas.
- **Consistencia:** dentro de cada servicio es transaccional. Entre servicios es eventual: la auditoría y el contexto van segundos por detrás (RQ04, RQ06).
- **Migraciones:** como no hay datos en producción, las migraciones nuevas cambian los tipos sin conservar datos, y las bases de datos locales se recrean con `docker compose down -v`.
- **Privacidad:** la auditoría guarda `actor_id` y rol, y solo la consultan Auditor y Administrador. El ciudadano sigue viendo solo el rol en el historial. Un ciudadano nunca ve los reportes ni las fotos de otros ciudadanos.
- **Recuperación:** se hace una copia de seguridad de cada base de datos por separado. Los fallos del outbox o de la auditoría se recuperan reprocesando la cola de fallidos.

### 7.4. Fallos, concurrencia y resiliencia

Las llamadas HTTP a proveedores externos usan **Resilience4j** (timeout, reintentos con espera exponencial y *jitter*, y *circuit breaker*). Todos los valores son provisionales y se ajustarán midiendo.

| Si falla… | Efecto | Estrategia |
|---|---|---|
| OpenWeatherMap | El contexto no tiene tiempo. | Timeout de 3 s. El mensaje se reintenta con espera exponencial y *jitter* (5 intentos) y el contexto queda `PENDING`, o `PARTIAL` si el resto se calculó. El registro no se ve afectado. |
| Portal de datos abiertos | La recarga falla. | Se conserva la copia anterior y se reintenta en el siguiente ciclo. La métrica de antigüedad de los datos lo muestra. |
| Cloudinary (subida) | No se adjunta la foto. | Hasta 2 reintentos con espera exponencial y *jitter*, solo ante fallos temporales (red, timeout, 429, 5xx), dentro de un máximo de 10 s en total, y *circuit breaker*. Sin credenciales el backend arranca y la subida responde igual. El reporte ya está guardado porque la foto es una operación aparte. Responde 503 con un mensaje claro y la app ofrece reintentar. |
| Cloudinary (descarga) | La foto no se ve. | La URL firmada se calcula localmente, sin llamar a Cloudinary. Solo falla la carga de la imagen y los clientes ya tienen «reintentar». |
| RabbitMQ | No se publican eventos. | Esperan en el outbox, que los publica al volver. Ninguna operación falla. |
| Servicio de auditoría | No se registran cambios mientras está caído. | Los eventos esperan en la cola. Su dashboard devuelve 503 desde Nginx. Las operaciones no se ven afectadas (E8). |
| Redis | No hay caché meteorológica. | Timeout corto (500 ms). Se trata como un fallo de caché: se llama directamente a OpenWeatherMap y se sigue calculando el contexto. La métrica `context.weather.cache{error}` y un log `WARN` lo muestran; el riesgo es gastar más cupo mientras dure (RQ09). |
| Servicio de contexto | No se enriquece. | Los eventos esperan en la cola. El panel muestra «Contexto no disponible». |
| Evento que siempre falla | Bloquearía la cola. | Contexto espera 30 s entre intentos en una cola de reintento, sin parar los demás eventos. Tras 5 intentos pasa a la cola de fallidos, con una métrica y un log `ERROR`. Se reprocesa a mano. |
| Duplicados | El broker entrega dos veces. | Restricciones únicas en los consumidores (7.2). |
| BD de incidencias | Cae el servicio principal. | No se mitiga en esta fase porque hay una sola instancia (R-5). |

**Concurrencia:**

- Al sumarse, la incidencia se bloquea (`FOR UPDATE`) y se comprueba que sigue abierta; si no, 409 y la app ofrece crear una incidencia nueva.
- Al fusionar, se bloquean las dos incidencias en orden de identificador; al separar, la original. Después se cambian los reportes y, al final, las fotos.
- El límite de fotos se protege bloqueando el reporte (como en el ADR-0018).
- Los cambios de estado conservan el bloqueo optimista con `version`.

**Publicador del outbox:**

- Lee cada segundo lotes de hasta 100 eventos pendientes, en orden de `(occurred_at, id)`, y no espera entre lotes llenos mientras el broker responda a todos sus eventos.
- Marca `published_at` solo después de que el broker confirme la recepción (*publisher confirms*).
- Un evento que el broker rechaza se reintenta en el ciclo siguiente y no detiene a los demás, aunque los rechazados llenen un lote.
- Un evento que no recibe ninguna cola se marca como publicado y se muestra con una métrica y un `WARN`; se puede reenviar mientras se conserva.
- Si el proceso se cae entre publicar y marcar, el evento se reenvía, y los consumidores lo descartan por ser duplicado.

### 7.5. Seguridad

- **Identidad:** los tres servicios validan el mismo JWT (HS256, `JWT_SECRET`, [ADR-0016](../adr/0016-autenticacion-con-jwt-propio.md)). Solo el servicio de incidencias emite tokens. Los eventos no llevan token: el actor va dentro del evento, que solo publica el servicio de incidencias.
- **Autorización:**

| Recurso | Ciudadano | Operador | Técnico | Administrador | Auditor |
|---|---|---|---|---|---|
| Reportes propios, sumarse, incidencias cercanas | ✔ | — | — | — | — |
| Fusionar y separar | — | ✔ | — | — | — |
| Indicadores del dashboard | — | ✔ (todas) | ✔ (las suyas) | — | — |
| Contexto de una incidencia | — | ✔ | ✔ | ✔ | — |
| Dashboard de auditoría | — | — | — | ✔ | ✔ |

- **Secretos:** `JWT_SECRET`, `CLOUDINARY_URL`, la clave de OpenWeatherMap, las credenciales de RabbitMQ y de Redis y las credenciales de cada base de datos van en variables de entorno, con valores solo para desarrollo en `.env.example`. Cada servicio solo recibe los suyos.
- **Superficie de ataque:** solo Nginx publica puertos hacia los clientes. Los servicios, las bases de datos, Redis y RabbitMQ (incluida su interfaz web) solo son accesibles en la red interna de Compose o, para desarrollar, desde el propio equipo (`127.0.0.1`).
- **Amenazas:**
  - Enumerar recursos: se mitiga con UUID.
  - Usar «incidencias cercanas» para ver qué denuncian otros: se mitiga porque solo devuelve datos de la incidencia y la localización redondeada, como máximo 10.
  - Compartir una URL firmada: se mitiga con su caducidad corta.
  - Reescribir la auditoría: se mitiga con un usuario de base de datos que solo puede insertar.
- **Fotos:** se suben a Cloudinary como recursos de entrega autenticada, nunca públicos.
- **Legal:** los datos abiertos de Málaga tienen licencia CC BY-SA 4.0 y el panel cita la fuente. Hay que comprobar las condiciones de los planes gratuitos de Cloudinary y OpenWeatherMap (R-4).

### 7.6. Operación y despliegue

- **Topología (Docker Compose):** `panel` (Nginx, que es el punto de entrada y sirve el panel), `backend` (servicio de incidencias), `context`, `audit`, `db` (base de datos de incidencias), `db-context`, `db-audit`, `rabbitmq` y `redis`. Una instancia por servicio. Los contenedores que ya existen conservan su nombre, porque de él dependen las pruebas de carga y los dashboards.
- **AWS:** la demostración acotada usa una instancia EC2 con Docker Compose y TLS, según la decisión de [ADR-0029](../adr/0029-despliegue-de-demostracion-en-aws.md). No representa un despliegue de producción ni ofrece alta disponibilidad.
- **12 factor:** la configuración va en variables de entorno, los servicios no guardan estado en el contenedor, los logs salen por la salida estándar y cada servicio de apoyo es un recurso conectable. La revisión completa es #213.
- **Observabilidad** (amplía la de la Entrega 3: #87, #143, #145, #147): cada servicio expone `/actuator/health` y `/actuator/prometheus`, y escribe logs estructurados JSON con `requestId`, `incidentId` y `eventId` como campos de correlación. Los consumidores escriben en sus logs el `requestId` del evento, así que buscarlo en Grafana muestra la petición completa: Nginx, el servicio de incidencias, auditoría y contexto. Métricas nuevas:

| Operación | Métricas (Micrometer) | Logs |
|---|---|---|
| Registro, sumarse, fusionar, separar | `reports.submitted{newIncident}`, `incidents.merged`, `reports.split` | `INFO` con los identificadores |
| Outbox | `outbox.pending` (gauge), `outbox.published`, `outbox.publish.failures`, `outbox.unroutable` | `WARN` al empezar a fallar la publicación e `INFO` al recuperarse; `WARN` si un evento no tiene cola |
| Consumidores | `events.consumed{type,service}`, `events.duplicates`, `events.failed`, `events.lag.seconds` (de `occurredAt` a procesado), mensajes en `*.dlq` | `ERROR` al pasar a la cola de fallidos |
| Meteorología | `context.weather.calls{result}`, `context.weather.cache{hit\|miss\|error}` | `WARN` cuando falla el proveedor |
| Datos abiertos | `context.dataset.age.seconds{dataset}`, `context.dataset.features{dataset}`, `context.dataset.refresh{result}` | `INFO` al recargar, `WARN` cuando falla |
| Fotos | `photos.upload{result}`, `photos.upload.duration` | `WARN` cuando falla Cloudinary |
| Indicadores | `dashboard.indicators.duration`, `dashboard.indicators.cache{hit\|miss\|error}` | — |
| Auditoría | `audit.entries.recorded{type}`, `audit.partitions.created` | `ERROR` si falta la partición del mes |

  **Nunca** aparecen en los logs: contraseñas, tokens, las URLs firmadas de Cloudinary, los textos de los reportes, ni nombres o emails sin enmascarar.
- **Escalado:** fuera de alcance (N6). El diseño no lo impide: los servicios no guardan estado de sesión y las cachés están en Redis, así que las comparten todas las instancias.
- **Reversión:** cada paso del plan (sección 9) se puede revertir por separado. Como no hay datos en producción, se recrean las bases de datos.
- **Costes:** planes gratuitos de Cloudinary y OpenWeatherMap; el resto es software libre en contenedores.

## 8. Decisiones y trade-offs

Todas son decisiones del equipo, validadas por el profesor. Cada ADR enlaza a este DD.

| Decisión | Beneficio | Coste / consecuencia | ¿Requiere ADR? |
|---|---|---|---|
| Servicios de incidencias, contexto y auditoría; una base de datos por servicio; Nginx como punto de entrada; JWT validado en cada servicio | Cumple RF30 y RF31 con lo mínimo; aislamiento de fallos | Tres servicios, tres bases de datos | Sí: [**ADR-0022**](../adr/0022-servicios-de-incidencias-contexto-y-auditoria.md), sustituye al [ADR-0006](../adr/0006-arquitectura-monolitica-inicial.md) |
| Eventos con RabbitMQ y outbox transaccional | No se pierden eventos; los servicios no se bloquean entre sí | Broker nuevo; consistencia eventual; idempotencia | Sí: [**ADR-0023**](../adr/0023-eventos-con-rabbitmq-y-outbox-transaccional.md) |
| UUIDv7 en todas las entidades, entero en los catálogos | Identificador global (RA02), no enumerable, idempotencia | Índices más grandes | Sí: [**ADR-0024**](../adr/0024-uuidv7-como-identificador-de-entidades.md) |
| Reporte e incidencia normalizada; sumarse, fusionar, separar; estado `MERGED` | RF29 con trazabilidad y sin falsos positivos automáticos | Tabla y flujo nuevos | Sí: [**ADR-0025**](../adr/0025-reporte-e-incidencia-normalizada.md), modifica el [ADR-0019](../adr/0019-ciclo-de-vida-de-la-incidencia.md) |
| Fotos en Cloudinary; descarga con 302 a una URL firmada | Sin binarios en el servidor; el backend no transporta las lecturas | Dependencia externa; URL válida unos minutos | Sí: [**ADR-0026**](../adr/0026-fotos-en-cloudinary-con-urls-firmadas.md), sustituye al [ADR-0018](../adr/0018-almacenamiento-de-fotos-en-volumen-detras-de-interfaz.md) |
| Contexto como instantánea por incidencia; meteorología bajo demanda con caché en Redis; datos abiertos con recarga periódica según la frecuencia de cada conjunto | Contexto del momento del aviso; llamadas acotadas | Llega segundos después | Sí: [**ADR-0027**](../adr/0027-contexto-como-instantanea-por-incidencia.md), concreta los ADR [0008](../adr/0008-datos-abiertos-del-ayuntamiento-de-malaga.md) y [0009](../adr/0009-openweathermap-para-meteorologia.md) |
| Indicadores con caché de 60 s en Redis | Cumple la caché que pide el profesor sin componentes nuevos | Hasta 1 minuto de retraso; el primer cálculo recorre los datos | No: se cambia en horas |
| Auditoría particionada por mes y de solo inserción | Consultas acotadas; registro inalterable | Tarea que crea particiones | No: interno del servicio |
| Administrador y Auditor con cuentas sembradas | Cumple RF31 sin gestión de usuarios | Las cuentas se crean por migración | No |

## 9. Plan de implementación y migración

Los issues, su reparto y sus dependencias están en el epic de la Entrega 4 (#190). Cada paso deja algo que se puede demostrar.

1. **Dominio base en el servicio de incidencias:** UUIDv7, `report`, sumarse, incidencias cercanas, fusionar, separar, estado `MERGED`, roles Administrador y Auditor sembrados. Se adaptan la app móvil (registrar, sumarse, «Mis incidencias») y el panel (reportes de la incidencia, fusionar, separar). *Demo: E1-E3.*
2. **Mensajería:** outbox, publicador, RabbitMQ en Compose y catálogo de eventos, todavía sin consumidores. *Demo: los eventos aparecen en la interfaz de RabbitMQ.*
3. **Servicio de auditoría:** consumidor, base de datos particionada, registro filtrable y línea de tiempo en el panel; después, los indicadores de auditoría. *Demo: E7, E8.*
4. **Servicio de contexto:** carga y recarga de datos abiertos, meteorología con caché y vista de contexto en el panel. *Demo: E6.*
5. **Fotos en Cloudinary** (independiente; en paralelo desde el paso 1): `CloudinaryPhotoStorage` y descarga con 302. *Demo: foto subida y descargada sin volumen local.*
6. **Dashboard operativo** (independiente; en paralelo desde el paso 1): endpoint de indicadores con caché, dashboard del panel y «Mi resumen» del técnico. *Demo: E4, E5.*
7. **Transversal:** reglas de Nginx, Resilience4j, métricas y logs de 7.6, fallos inyectados de la sección 10, demostración en AWS, revisión de los 12 factores y actualización de C4, `architecture.md`, `GLOSSARY.md` y ADRs.

**Dependencias:** los servicios de auditoría y de contexto se desarrollan en paralelo con los pasos 1 y 2 contra el contrato de eventos de 7.2, publicando eventos de ejemplo en las pruebas; reciben datos reales cuando termina el catálogo de eventos (#208). El paso 7 cierra los anteriores.

**Rendimiento:** el dataset sintético y las pruebas de k6 se adaptan a los UUID y a los reportes (#174), y v0.3.0 y la versión final se miden en la misma sesión y en el mismo equipo (#186). **Impacto en versiones anteriores:** cambian rutas (`/api/reports`, `/api/reports/mine`, identificadores UUID), así que la app móvil y el panel se adaptan. Las rutas antiguas de registro siguen funcionando hasta que la app móvil deja de usarlas (#209), y después se eliminan.

## 10. Estrategia de verificación y evaluación

| Requisito | Prueba/experimento | Entorno y datos | Métrica / umbral | Evidencia esperada |
|---|---|---|---|---|
| RQ01, RQ07 | k6 `ramping-arrival-rate` sobre `POST /api/reports`, con pico (experimento 3) | Compose local, un millón de incidencias sintéticas, 3 repeticiones | p95 ≤ 500 ms, errores < 1 %, `dropped_iterations` analizado | Informe k6 y paneles de Grafana |
| RQ02 | Dos escenarios k6 simultáneos: dashboard y registro | Ídem | p95 ≤ 500 ms; conexiones del pool sin espera | Informe k6, `hikaricp_connections_pending` |
| RQ03 | Experimento 4 sobre el mapa con 1.000 a 1.000.000 de incidencias | Ídem | p95 ≤ 1 s | Informe y `EXPLAIN (ANALYZE, BUFFERS)` |
| RQ04, RQ06 | Carga sostenida midiendo el retraso de los consumidores | Ídem | p95 ≤ 10 s (auditoría), ≤ 60 s (contexto) | Métrica `events.lag.seconds` |
| RQ05, RQ08 | Fallo inyectado: `docker compose stop audit` (y `context`, `rabbitmq`) durante 1-2 min con carga; bloquear OpenWeatherMap y Cloudinary con una URL inválida | Compose local | 0 registros fallidos; 0 eventos sin auditar tras la recuperación (comparación del outbox con `audit_entry`) | Script de fallos inyectados e informe (#212) |
| RQ09 | Pico de 1.000 reportes en un radio de 2 km | Compose local | Llamadas a OpenWeatherMap ≪ número de reportes | Métricas `context.weather.calls` y `cache` |
| RF29 | Pruebas de dominio e integración: sumarse a una incidencia cerrada (409), fusiones concurrentes, separar el único reporte (409) | CI | Todas pasan | Tests en CI |
| RA01 | Revisión de cada endpoint nuevo frente a la tabla de 7.2 | — | Todos con límite e índice | Revisión del PR |
| H-1, H-2 | Tiempo de los indicadores con y sin caché, y comparación de v0.3.0 con la versión final (#186), con un millón de incidencias | Compose local | RQ02; diferencia de latencia en las consultas de ADR-0020 | Informe (#149) |

**Local frente a cloud:** todo lo anterior se valida en local con Docker Compose. Las latencias reales de Cloudinary y OpenWeatherMap y la disponibilidad mensual (RQ07) solo se pueden medir con un despliegue real y sostenido, que queda fuera del alcance. En local se mide nuestro sistema con los proveedores reales o simulados.

## 11. Riesgos, hipótesis y cuestiones abiertas

| ID | Tipo | Descripción | Impacto | Acción y responsable |
|---|---|---|---|---|
| H-1 | Hipótesis | Calcular los indicadores sin caché con un millón de incidencias cumple RQ02. | Si no, la primera consulta de cada minuto es lenta y carga la base de datos. | Medirlo al implementar los indicadores (#195). Alternativa: vista materializada (6.13). Equipo (Entrega 4). |
| H-2 | Hipótesis | Los índices con UUIDv7 no degradan de forma apreciable las consultas de ADR-0020. | Índices más grandes y menos memoria caché. | Comparación de v0.3.0 con la versión final (#186, #149). |
| H-3 | Hipótesis | La caché por celda mantiene las llamadas a OpenWeatherMap dentro del plan gratuito incluso en un pico. | Contexto sin tiempo durante el pico. | Prueba RQ09. |
| H-4 | Hipótesis | Los SLOs provisionales de 4.2 son alcanzables. | Habrá que renegociarlos. | #149 y los experimentos de la Entrega 4. |
| R-1 | Riesgo | RabbitMQ, el outbox y la idempotencia son nuevos para el equipo. | Retrasos en los pasos 2-4. | El paso 2 aislado, sin consumidores, sirve de aprendizaje. |
| R-2 | Riesgo | Tres PostgreSQL, RabbitMQ, Redis y tres JVM no caben en la RAM de algún portátil. | No se puede ejecutar todo en local. | Límites de memoria en Compose. Alternativa documentada (6.9): un servidor con tres bases de datos. |
| R-3 | Riesgo | Consistencia eventual visible: el auditor no ve un cambio de hace 2 s y el operador ve «contexto pendiente». | Confusión del usuario. | La interfaz muestra «actualizado a las …» y «pendiente». |
| R-4 | Riesgo | Las condiciones o los límites del plan gratuito de Cloudinary u OpenWeatherMap no bastan para las pruebas de carga. | Pruebas incompletas o con coste. | Simular los proveedores en las pruebas de carga y medir con los reales a baja escala. |
| R-5 | Riesgo | La BD de incidencias es un punto único de fallo. | Si cae, no se puede registrar. | Aceptado en esta fase (N6). |
| Q-3 | Pregunta | ¿Hay un plazo de conservación legal para el registro de auditoría? | Archivado de particiones antiguas. | Preguntar al profesor. PO. |
| Q-4 | Resuelta | Radio de «incidencias cercanas»: 200 m, tanto para buscarlas como para sumarse. | Calidad de la deduplicación. | El equipo amplió los 100 m provisionales, que se quedaban cortos en problemas extensos, como los de una avenida. |

## 12. Revisión y resultado

- **Comentarios de revisión:** el profesor validó el documento. Sobre RF30 aclaró que la actualización periódica se refiere a los datos que cambian poco (elementos urbanos), que se guardan y se recargan con una tarea programada, y que los que cambian en el momento (el tiempo) se piden bajo demanda y se cachean (6.11, 6.12).
- **Resolución:** aceptado. El profesor validó el documento el 2026-12-01.
- **Ajustes posteriores a la validación (2026-12-26),** para cubrir la lista final del profesor y corregir errores; el profesor no los ha revisado:
  - La caché del dashboard está en Redis, en lugar de la vista materializada (6.13). Los indicadores de auditoría tampoco usan una.
  - El servicio de contexto también consume `ReportSplit`; sin él, una incidencia separada se quedaba sin contexto (7.2).
  - Se fija qué `incidentId` lleva cada evento al fusionar y separar, y cómo sabe el ciudadano que su reporte se unió a otra incidencia (7.2, 7.3).
  - La subida a Cloudinary se reintenta con espera exponencial y *jitter* (7.4).
  - Las particiones de auditoría se crean con una función que se ejecuta con los permisos de su dueño, porque el usuario del servicio solo puede insertar y leer (7.3).
  - Los fallos inyectados duran 1-2 minutos y se comprueban con un script fuera de CI (10).
  - Las fotos se descargan con la URL de la API de Cloudinary, la única que caduca sin un plan de pago (6.8).
  - Se añaden el intento de despliegue en AWS, los 12 factores y la adaptación de las pruebas de carga (7.6 y 9).
  - La topología incluye Redis y conserva los nombres de los contenedores que ya existen (7.6).
- **Ajustes al implementar el servicio de contexto (#194):**
  - Los eventos que fallan esperan en una cola de reintento de RabbitMQ (7.2, 7.4, ADR-0023).
  - Los conjuntos iniciales son ropa usada, aceite usado y cortes de tráfico; de los cortes se muestran todos, sin filtrar por vigencia (6.12, ADR-0027).
- **Decisiones registradas:** [ADR-0022](../adr/0022-servicios-de-incidencias-contexto-y-auditoria.md) a [ADR-0027](../adr/0027-contexto-como-instantanea-por-incidencia.md) (sección 8).
- **Diferencias observadas tras implementar:**
  - La subida de fotos añade la tabla `UnconfirmedPhoto` y una tarea periódica que borra de Cloudinary las fotos que no llegan a guardarse ([ADR-0026](../adr/0026-fotos-en-cloudinary-con-urls-firmadas.md)).
  - Las incidencias cercanas se buscan a 200 m, en lugar de los 100 m provisionales; sumarse a una más lejana devuelve 400 (7.2).
  - Las incidencias cercanas indican si el ciudadano ya tiene un reporte en ellas, y sumarse otra vez devuelve 409 (7.2).
  - La incidencia copia también la descripción del primer reporte, que solo ve el personal, y `reporter_id` pasa a `report` (7.3).
  - Un reporte y los reportes de una incidencia los lee solo el técnico asignado, y no cualquier técnico (7.2).
  - El origen de una fusión no puede tener técnico, porque no hay reasignación; el destino puede estar en cualquier estado abierto (7.1, 7.2, [ADR-0025](../adr/0025-reporte-e-incidencia-normalizada.md)).
  - La incidencia conserva sus datos al fusionar o separar, aunque salga el reporte con el que se creó, y `merged_into_id` apunta al destino directo, sin índice (7.3).
  - La tabla del outbox guarda en columnas los campos comunes del sobre, y los eventos que no recibe ninguna cola se detectan y se pueden reenviar (7.3, 7.4, [ADR-0023](../adr/0023-eventos-con-rabbitmq-y-outbox-transaccional.md)).

## Glosario de este diseño

Términos nuevos o que cambian. `GLOSSARY.md` se actualizará al implementarlos.

- **Reporte** (`Report`): aviso que envía un ciudadano sobre un problema, con su texto, su localización, su categoría propuesta, sus fotos y su fecha. Pertenece a una sola incidencia.
- **Incidencia** (`Incident`): el problema único en la vía o el espacio público. Agrupa uno o más reportes y es lo que el operador valida, prioriza y asigna. Se le llama «normalizada» porque agrupa los reportes del mismo problema.
- **Sumarse**: un ciudadano registra su reporte en una incidencia abierta ya existente.
- **Fusionar / Fusionada** (`MERGED`): el operador une una incidencia a otra. La absorbida pasa al estado final Fusionada y apunta a la que la absorbe.
- **Separar**: el operador saca un reporte de su incidencia y crea con él una incidencia nueva.
- **Contexto** (`IncidentContext`): datos urbanos y meteorológicos asociados a una incidencia en el momento en que se registró.
- **Registro de auditoría** (`AuditEntry`): entrada inalterable con cada cambio de una incidencia: qué cambió, quién (identificador y rol) y cuándo.
- **Administrador** (`Administrator`) y **Auditor** (`Auditor`): personal que consulta el registro de auditoría. El Administrador tendrá más funciones cuando exista la gestión administrativa.

## Checklist de aprobación

- [x] Problema y alcance delimitados.
- [x] Drivers y restricciones documentados, sin atribuir al enunciado requisitos inexistentes.
- [x] Al menos dos alternativas comparadas o justificación de por qué no hay alternativas viables.
- [x] Diagramas, datos y contratos coherentes.
- [x] Fallos, seguridad, operación y costes considerados en proporción al cambio.
- [ ] Criterios de aceptación verificables y plan de pruebas reproducible. *Los umbrales son provisionales hasta el informe final (#149).*
- [x] Riesgos y cuestiones abiertas explícitos.
- [x] Revisión técnica realizada; ADR enlazados cuando corresponde.

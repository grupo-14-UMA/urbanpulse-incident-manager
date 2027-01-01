---
status: accepted
---

# ADR-0027: Contexto como instantánea por incidencia

Concreta el [ADR-0008](0008-datos-abiertos-del-ayuntamiento-de-malaga.md) y el [ADR-0009](0009-openweathermap-para-meteorologia.md). Sale del [DD-001](../design-docs/DD-001-segunda-fase.md) (secciones 6.10, 6.11, 6.12 y 7.4).

## Contexto

RF30 pide un microservicio que extraiga información de contexto de servicios externos, la guarde en su propia base de datos y la actualice periódicamente. El operador necesita el tiempo y los elementos urbanos cercanos en el momento en que se registró la incidencia, y el plan gratuito de OpenWeatherMap limita las llamadas. El profesor aclaró que la actualización periódica se refiere a los datos que cambian poco (elementos urbanos) y que los que cambian en el momento (el tiempo) se piden bajo demanda y se cachean.

## Opciones consideradas

Cuándo se calcula el contexto:

1. Instantánea al registrarse la incidencia, por evento.
2. Calculado al leer el detalle.

Cómo se obtiene el tiempo:

1. Bajo demanda con caché.
2. Muestreo periódico de una rejilla fija de puntos.
3. Bajo demanda con el muestreo como respaldo.

Datos abiertos:

1. Copia local con recarga periódica.
2. Consulta al portal en cada incidencia.

Vigencia de los cortes de tráfico, que el portal publica con fecha de inicio y de fin:

1. Mostrar todos los publicados.
2. Copiar solo los que están en vigor al registrarse la incidencia.

## Decisión

- **Instantánea por incidencia.** Al consumir `ReportSubmitted` o `ReportSplit` de una incidencia nueva ([ADR-0023](0023-eventos-con-rabbitmq-y-outbox-transaccional.md)), el servicio de contexto guarda en `incident_context`, con clave `incident_id`, el tiempo y una copia de los elementos urbanos cercanos (hasta 5 por conjunto). La copia no cambia aunque se recarguen los datos abiertos.
- **Tiempo bajo demanda con caché en Redis.** La coordenada se redondea a una celda de unos 1 km, que se busca en Redis (caducidad de 30 min); solo si no está se llama a OpenWeatherMap. Redis se usa solo como caché: sin persistencia y con `maxmemory` y `allkeys-lru`. Si Redis falla se llama directamente a la API.
- **Datos abiertos con recarga periódica.** Los conjuntos del portal de Málaga con geometría se copian en `dataset_feature` (PostGIS, índice GiST) y se recargan con una tarea programada, cada conjunto con su propia frecuencia según lo que tarde en cambiar. Cada conjunto es una fila de configuración, así que añadir uno no cambia el código. La recarga sustituye el conjunto entero en una transacción; si falla, se conserva la copia anterior.
- **Conjuntos iniciales:** contenedores de ropa usada y de aceite usado (cada 14 días) y cortes de tráfico (cada noche). La fila de cada conjunto indica qué propiedad del GeoJSON lleva el nombre y, si existe, cuál lleva el tipo.
- **Se muestran todos los cortes publicados,** sin filtrar por vigencia. Las fechas se guardan en `attributes`. Filtrar exigiría interpretar fechas propias de ese conjunto, y el portal ya retira los terminados: el 2026-12-28, de 90 cortes, 83 estaban en vigor, 3 no habían empezado y 4 tenían las fechas incompletas.
- **El consumidor empieza después de la primera carga,** porque un contexto guardado no se recalcula. Si el portal falla en ese momento, empieza igualmente y esos contextos quedan sin elementos cercanos.
- Los fallos de OpenWeatherMap se reintentan con espera exponencial y *jitter*; el contexto queda `PENDING` o `PARTIAL` y la incidencia no se ve afectada. El panel atribuye la fuente de los datos abiertos (CC BY-SA 4.0).

## Consecuencias

- \+ El contexto es el del momento del aviso, útil para correlacionar, y leerlo es una consulta por clave.
- \+ Las llamadas a OpenWeatherMap quedan acotadas por celdas y tiempo, no por número de incidencias.
- \+ Las consultas espaciales son locales y siguen funcionando si el portal cae.
- − El contexto llega unos segundos después de crear la incidencia.
- − Un contenedor más (Redis), y los datos abiertos pueden ir hasta un ciclo de recarga por detrás.
- − El contexto puede incluir algún corte que aún no ha empezado.

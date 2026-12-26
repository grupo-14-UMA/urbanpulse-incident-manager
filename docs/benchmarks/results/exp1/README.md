# Experimento 1: caracterización de la API

Tres repeticiones por operación sobre 1M incidencias, 10 VUs, 2 minutos y una pausa de 1 s por iteración. Commit: `7e579fb09008c9726aa2f6115406f796e9b28ddf`. Límites por contenedor: backend 2 CPU y 2g; db 2 CPU y 2g. Cada celda muestra la media y el intervalo mínimo–máximo de las tres repeticiones. Latencias en ms. peticiones/s divide las peticiones medidas por la duración configurada del escenario y excluye setup.

| Operación | p50 | p95 | p99 | peticiones/s | errores |
| --- | ---: | ---: | ---: | ---: | ---: |
| GET /api/incidents/map | 50.49 (45.12–56.74) | 120.80 (116.68–127.20) | 416.20 (250.69–587.19) | 9.25 (9.12–9.33) | 0.00% (0.00–0.00%) |
| GET /api/incidents | 11.55 (11.46–11.70) | 33.55 (31.10–38.40) | 208.90 (194.78–218.34) | 9.67 (9.67–9.67) | 0.00% (0.00–0.00%) |
| GET /api/incidents/assigned | 10.83 (10.21–11.59) | 30.13 (27.77–32.80) | 144.38 (106.17–186.53) | 9.72 (9.67–9.75) | 0.00% (0.00–0.00%) |
| GET /api/incidents/mine | 10.13 (9.62–10.59) | 24.36 (22.73–26.94) | 135.29 (103.25–199.22) | 9.78 (9.75–9.83) | 0.00% (0.00–0.00%) |
| GET /api/incidents/{id} | 10.17 (9.97–10.55) | 24.14 (22.36–27.69) | 81.74 (44.43–102.98) | 9.92 (9.92–9.92) | 0.00% (0.00–0.00%) |
| POST /api/incidents | 16.83 (16.30–17.19) | 82.44 (57.70–99.98) | 153.59 (106.68–192.53) | 9.64 (9.58–9.67) | 0.00% (0.00–0.00%) |
| POST /api/incidents/{id}/validate | 17.23 (16.31–18.19) | 70.71 (51.10–94.42) | 120.74 (108.37–144.34) | 9.75 (9.75–9.75) | 0.00% (0.00–0.00%) |
| POST /api/incidents/{id}/photos | 21.76 (18.73–26.09) | 91.84 (78.35–100.74) | 162.30 (124.59–183.30) | 9.63 (9.58–9.67) | 0.00% (0.00–0.00%) |
| POST /api/auth/login | 127.70 (125.46–130.52) | 200.89 (182.14–225.74) | 550.71 (471.91–649.14) | 8.82 (8.77–8.85) | 0.00% (0.00–0.00%) |

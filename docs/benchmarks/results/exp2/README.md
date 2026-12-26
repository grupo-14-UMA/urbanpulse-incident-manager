# Experimento 2: escalabilidad y saturación

Dataset sintético: 1.000.000 incidencias. Entorno y diagnóstico detallados en «Interpretación de estos resultados». La mezcla es una propuesta del equipo, no una medición de tráfico real: mapa 60 %, lista filtrada 15 %, detalle 10 %, "mis incidencias" 5 %, trabajos asignados 5 % y creación 5 %. Cada iteración emite una petición.

Todas las configuraciones tienen tres repeticiones. Los resultados incluyen commit y límites de 2 CPU / 2 GB para backend y PostgreSQL.

## Ejecuciones

- `2a`: 3 repeticiones; se usan run-1, run-2, run-3; mezcla de tráfico propuesta (no observada en producción): {"map":60,"list":15,"detail":10,"mine":5,"assigned":5,"create":5}.
- `2b-rate-20`: 3 repeticiones; se usan run-1, run-2, run-3; mezcla de tráfico propuesta (no observada en producción): {"map":60,"list":15,"detail":10,"mine":5,"assigned":5,"create":5}.
- `2b-rate-23`: 3 repeticiones; se usan run-1, run-2, run-3; mezcla de tráfico propuesta (no observada en producción): {"map":60,"list":15,"detail":10,"mine":5,"assigned":5,"create":5}.
- `2b-rate-24`: 3 repeticiones; se usan run-1, run-2, run-3; mezcla de tráfico propuesta (no observada en producción): {"map":60,"list":15,"detail":10,"mine":5,"assigned":5,"create":5}.
- `2b-rate-25`: 3 repeticiones; se usan run-1, run-2, run-3; mezcla de tráfico propuesta (no observada en producción): {"map":60,"list":15,"detail":10,"mine":5,"assigned":5,"create":5}.
- `2b-rate-50`: 3 repeticiones; se usan run-1, run-2, run-3; mezcla de tráfico propuesta (no observada en producción): {"map":60,"list":15,"detail":10,"mine":5,"assigned":5,"create":5}.
- `2b-rate-100`: 3 repeticiones; se usan run-1, run-2, run-3; mezcla de tráfico propuesta (no observada en producción): {"map":60,"list":15,"detail":10,"mine":5,"assigned":5,"create":5}.
- `2b-rate-200`: 3 repeticiones; se usan run-1, run-2, run-3; mezcla de tráfico propuesta (no observada en producción): {"map":60,"list":15,"detail":10,"mine":5,"assigned":5,"create":5}.
- `2c`: 3 repeticiones; se usan run-1, run-2, run-3; mezcla de tráfico propuesta (no observada en producción): {"map":60,"list":15,"detail":10,"mine":5,"assigned":5,"create":5}.

## Resultados

## 2a

Configuración: `{"executor":"ramping-vus","holds":[{"vus":10,"duration":"2m"},{"vus":25,"duration":"2m"},{"vus":50,"duration":"2m"},{"vus":100,"duration":"2m"}],"rampBetweenStages":"30s"}`. Commit: `d42e8f3561e952c11b2969616542ee961dcd0b63`. Cada celda muestra media (mínimo–máximo) de tres repeticiones. Latencias en ms, throughput en peticiones/s y errores en porcentaje. Límites: backend 2 CPU / 2g; db 2 CPU / 2g.

- **10-vus**: 66.14 (35.63–83.15) peticiones/s de media (un request por iteración).
- **25-vus**: 81.06 (66.78–90.96) peticiones/s de media (un request por iteración).
- **50-vus**: 86.81 (84.88–89.63) peticiones/s de media (un request por iteración).
- **100-vus**: 87.24 (84.53–91.27) peticiones/s de media (un request por iteración).
- **dropped_iterations (total de la ejecución)**: 0, 0, 0 en las tres repeticiones.

| Fase | Operación | p50 (ms) | p95 (ms) | p99 (ms) | peticiones/s | errores |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| 10-vus | map | 211.48 (150.81–319.70) | 483.49 (351.29–728.85) | 656.81 (472.53–1005.19) | 39.64 (21.38–49.83) | 0.00 (0.00–0.00)% |
| 10-vus | list | 56.31 (34.31–90.44) | 136.02 (95.26–212.73) | 184.08 (119.76–284.85) | 9.94 (5.16–12.56) | 0.00 (0.00–0.00)% |
| 10-vus | detail | 35.99 (18.08–70.17) | 115.47 (81.20–183.19) | 148.18 (100.78–230.56) | 6.53 (3.63–8.28) | 0.00 (0.00–0.00)% |
| 10-vus | mine | 37.99 (19.66–72.83) | 116.04 (79.18–186.63) | 161.01 (98.02–280.02) | 3.38 (1.88–4.18) | 0.00 (0.00–0.00)% |
| 10-vus | assigned | 40.04 (23.08–71.85) | 116.05 (81.02–182.72) | 141.83 (93.37–223.76) | 3.44 (1.76–4.42) | 0.00 (0.00–0.00)% |
| 10-vus | create | 93.75 (62.34–156.45) | 184.84 (114.66–310.66) | 3643.42 (152.07–10600.79) | 3.22 (1.82–3.96) | 0.00 (0.00–0.00)% |
| 25-vus | map | 355.19 (313.02–418.53) | 666.46 (583.91–810.67) | 832.47 (706.59–1043.31) | 48.35 (39.59–53.92) | 0.00 (0.00–0.00)% |
| 25-vus | list | 214.21 (189.77–253.80) | 407.36 (344.51–499.99) | 564.04 (490.65–708.31) | 12.09 (10.00–13.53) | 0.00 (0.00–0.00)% |
| 25-vus | detail | 202.03 (179.79–236.55) | 404.83 (350.68–496.14) | 529.63 (468.20–635.99) | 8.33 (6.68–9.57) | 0.00 (0.00–0.00)% |
| 25-vus | mine | 198.43 (178.46–225.57) | 418.73 (368.34–502.67) | 563.49 (483.21–721.95) | 4.12 (3.55–4.69) | 0.00 (0.00–0.00)% |
| 25-vus | assigned | 196.03 (180.05–219.00) | 385.68 (320.01–496.79) | 509.05 (405.85–689.65) | 4.11 (3.54–4.61) | 0.00 (0.00–0.00)% |
| 25-vus | create | 227.76 (198.69–280.17) | 435.39 (384.79–524.10) | 582.45 (484.99–758.10) | 4.07 (3.42–4.64) | 0.00 (0.00–0.00)% |
| 50-vus | map | 618.39 (600.46–629.00) | 1118.79 (1090.78–1144.31) | 1420.80 (1353.61–1468.83) | 51.90 (50.42–53.74) | 0.00 (0.00–0.00)% |
| 50-vus | list | 483.02 (473.47–491.81) | 929.21 (884.16–966.13) | 1183.68 (1167.68–1207.83) | 13.20 (12.86–13.77) | 0.00 (0.00–0.00)% |
| 50-vus | detail | 471.55 (463.70–477.41) | 914.08 (886.72–956.54) | 1162.57 (1123.12–1232.90) | 8.69 (8.47–8.92) | 0.00 (0.00–0.00)% |
| 50-vus | mine | 470.50 (447.01–485.02) | 926.26 (894.82–986.60) | 1208.84 (1122.68–1336.37) | 4.41 (4.28–4.58) | 0.00 (0.00–0.00)% |
| 50-vus | assigned | 469.09 (450.60–480.00) | 935.91 (896.55–998.71) | 1154.80 (1121.07–1199.37) | 4.34 (4.20–4.52) | 0.00 (0.00–0.00)% |
| 50-vus | create | 495.02 (486.80–502.50) | 926.94 (897.61–976.75) | 1216.88 (1201.86–1235.66) | 4.27 (4.17–4.41) | 0.00 (0.00–0.00)% |
| 100-vus | map | 1192.38 (1142.43–1228.20) | 2248.69 (2154.77–2299.83) | 2754.61 (2731.45–2771.46) | 52.27 (51.13–54.06) | 0.00 (0.00–0.00)% |
| 100-vus | list | 1056.11 (1003.19–1091.98) | 2131.94 (2030.98–2245.45) | 2551.86 (2264.30–2917.34) | 13.05 (12.72–13.65) | 0.00 (0.00–0.00)% |
| 100-vus | detail | 1031.35 (989.70–1061.83) | 2065.91 (1997.58–2101.61) | 2507.19 (2413.72–2569.67) | 8.81 (8.46–9.20) | 0.00 (0.00–0.00)% |
| 100-vus | mine | 1035.72 (991.11–1077.14) | 2048.35 (1982.00–2174.84) | 2560.01 (2471.84–2633.15) | 4.35 (4.10–4.84) | 0.00 (0.00–0.00)% |
| 100-vus | assigned | 1055.97 (1010.34–1099.39) | 2104.50 (1999.28–2191.63) | 2457.73 (2275.99–2611.47) | 4.42 (3.95–4.79) | 0.00 (0.00–0.00)% |
| 100-vus | create | 1061.70 (1006.42–1104.51) | 2086.85 (1986.15–2184.11) | 2532.67 (2298.87–2798.77) | 4.34 (4.08–4.72) | 0.00 (0.00–0.00)% |

## 2b-rate-20

Configuración: `{"rateIterationsPerSecond":20,"timeUnit":"1s","duration":"2m","preAllocatedVUs":20,"maxVUs":40}`. Commit: `d42e8f3561e952c11b2969616542ee961dcd0b63`. Cada celda muestra media (mínimo–máximo) de tres repeticiones. Latencias en ms, throughput en peticiones/s y errores en porcentaje. Límites: backend 2 CPU / 2g; db 2 CPU / 2g.

- **rate-20-iter-s**: 20.01 (20.00–20.01) peticiones/s de media (un request por iteración).
- **dropped_iterations (total de la ejecución)**: 0, 0, 0 en las tres repeticiones.

| Fase | Operación | p50 (ms) | p95 (ms) | p99 (ms) | peticiones/s | errores |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| rate-20-iter-s | map | 38.14 (34.23–43.35) | 150.27 (93.51–256.61) | 686.07 (603.48–837.26) | 12.10 (11.98–12.22) | 0.00 (0.00–0.00)% |
| rate-20-iter-s | list | 12.50 (11.19–14.74) | 42.84 (25.05–65.85) | 332.15 (254.50–422.40) | 2.97 (2.91–3.01) | 0.00 (0.00–0.00)% |
| rate-20-iter-s | detail | 8.65 (7.65–10.39) | 47.49 (20.53–99.28) | 260.86 (211.35–352.54) | 2.01 (1.77–2.22) | 0.00 (0.00–0.00)% |
| rate-20-iter-s | mine | 9.12 (8.13–10.90) | 29.35 (22.68–39.76) | 301.11 (147.74–556.62) | 0.98 (0.85–1.09) | 0.00 (0.00–0.00)% |
| rate-20-iter-s | assigned | 9.93 (8.61–12.30) | 48.62 (22.72–98.75) | 320.38 (296.57–332.35) | 1.03 (1.00–1.07) | 0.00 (0.00–0.00)% |
| rate-20-iter-s | create | 17.35 (13.91–23.02) | 181.73 (30.53–462.81) | 686.00 (387.13–1038.29) | 0.93 (0.88–1.02) | 0.00 (0.00–0.00)% |

## 2b-rate-23

Configuración: `{"rateIterationsPerSecond":23,"timeUnit":"1s","duration":"2m","preAllocatedVUs":23,"maxVUs":46}`. Commit: `d42e8f3561e952c11b2969616542ee961dcd0b63`. Cada celda muestra media (mínimo–máximo) de tres repeticiones. Latencias en ms, throughput en peticiones/s y errores en porcentaje. Límites: backend 2 CPU / 2g; db 2 CPU / 2g.

- **rate-23-iter-s**: 22.99 (22.98–23.00) peticiones/s de media (un request por iteración).
- **dropped_iterations (total de la ejecución)**: 2, 1, 3 en las tres repeticiones.

| Fase | Operación | p50 (ms) | p95 (ms) | p99 (ms) | peticiones/s | errores |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| rate-23-iter-s | map | 42.88 (29.61–49.59) | 261.20 (90.29–512.11) | 1133.91 (1017.92–1273.61) | 13.68 (13.47–13.82) | 0.00 (0.00–0.00)% |
| rate-23-iter-s | list | 12.60 (9.08–14.89) | 76.41 (26.80–152.06) | 558.21 (517.69–624.43) | 3.40 (3.27–3.47) | 0.00 (0.00–0.00)% |
| rate-23-iter-s | detail | 8.59 (6.54–10.07) | 63.10 (17.11–87.11) | 428.21 (349.93–501.41) | 2.36 (2.32–2.42) | 0.00 (0.00–0.00)% |
| rate-23-iter-s | mine | 8.95 (6.63–10.38) | 260.43 (65.71–431.66) | 551.66 (248.37–866.81) | 1.12 (1.10–1.13) | 0.00 (0.00–0.00)% |
| rate-23-iter-s | assigned | 9.51 (6.95–11.44) | 92.76 (67.26–108.61) | 560.60 (329.49–718.58) | 1.16 (1.01–1.28) | 0.00 (0.00–0.00)% |
| rate-23-iter-s | create | 15.97 (11.33–19.68) | 223.29 (47.17–555.83) | 1089.88 (827.41–1508.08) | 1.27 (1.22–1.33) | 0.00 (0.00–0.00)% |

## 2b-rate-24

Configuración: `{"rateIterationsPerSecond":24,"timeUnit":"1s","duration":"2m","preAllocatedVUs":24,"maxVUs":48}`. Commit: `d42e8f3561e952c11b2969616542ee961dcd0b63`. Cada celda muestra media (mínimo–máximo) de tres repeticiones. Latencias en ms, throughput en peticiones/s y errores en porcentaje. Límites: backend 2 CPU / 2g; db 2 CPU / 2g.

- **rate-24-iter-s**: 24.00 (23.98–24.01) peticiones/s de media (un request por iteración).
- **dropped_iterations (total de la ejecución)**: 3, 0, 0 en las tres repeticiones.

| Fase | Operación | p50 (ms) | p95 (ms) | p99 (ms) | peticiones/s | errores |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| rate-24-iter-s | map | 31.56 (31.15–31.92) | 103.37 (80.58–147.91) | 911.86 (741.48–1140.12) | 14.46 (14.23–14.81) | 0.00 (0.00–0.00)% |
| rate-24-iter-s | list | 9.88 (9.22–10.28) | 29.56 (26.61–31.13) | 353.74 (256.46–464.75) | 3.47 (3.38–3.52) | 0.00 (0.00–0.00)% |
| rate-24-iter-s | detail | 6.74 (6.62–6.93) | 70.03 (15.78–178.07) | 406.86 (165.70–672.07) | 2.39 (2.28–2.58) | 0.00 (0.00–0.00)% |
| rate-24-iter-s | mine | 7.35 (7.07–7.51) | 39.13 (28.61–55.23) | 372.40 (332.51–413.12) | 1.23 (1.13–1.30) | 0.00 (0.00–0.00)% |
| rate-24-iter-s | assigned | 7.63 (7.49–7.73) | 148.95 (20.88–359.06) | 538.95 (274.92–676.96) | 1.15 (1.06–1.29) | 0.00 (0.00–0.00)% |
| rate-24-iter-s | create | 12.36 (11.61–13.17) | 38.65 (26.68–49.52) | 748.54 (434.72–1313.48) | 1.31 (1.16–1.46) | 0.00 (0.00–0.00)% |

## 2b-rate-25

Configuración: `{"rateIterationsPerSecond":25,"timeUnit":"1s","duration":"2m","preAllocatedVUs":25,"maxVUs":50}`. Commit: `d42e8f3561e952c11b2969616542ee961dcd0b63`. Cada celda muestra media (mínimo–máximo) de tres repeticiones. Latencias en ms, throughput en peticiones/s y errores en porcentaje. Límites: backend 2 CPU / 2g; db 2 CPU / 2g.

- **rate-25-iter-s**: 24.95 (24.93–24.98) peticiones/s de media (un request por iteración).
- **dropped_iterations (total de la ejecución)**: 8, 8, 3 en las tres repeticiones.

| Fase | Operación | p50 (ms) | p95 (ms) | p99 (ms) | peticiones/s | errores |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| rate-25-iter-s | map | 35.94 (34.58–38.09) | 180.99 (141.78–211.60) | 1394.47 (1160.77–1512.91) | 14.95 (14.64–15.22) | 0.00 (0.00–0.00)% |
| rate-25-iter-s | list | 11.08 (10.60–11.88) | 84.84 (38.87–118.64) | 785.14 (599.46–978.01) | 3.83 (3.74–3.95) | 0.00 (0.00–0.00)% |
| rate-25-iter-s | detail | 7.57 (7.12–8.20) | 67.37 (32.23–133.24) | 861.04 (210.88–1383.65) | 2.43 (2.31–2.60) | 0.00 (0.00–0.00)% |
| rate-25-iter-s | mine | 8.15 (8.00–8.35) | 46.14 (26.86–60.92) | 645.97 (573.23–779.10) | 1.25 (1.18–1.33) | 0.00 (0.00–0.00)% |
| rate-25-iter-s | assigned | 8.10 (7.52–8.85) | 129.43 (33.09–288.11) | 542.52 (99.12–875.28) | 1.18 (1.13–1.27) | 0.00 (0.00–0.00)% |
| rate-25-iter-s | create | 14.00 (13.22–15.06) | 240.42 (93.38–490.74) | 1309.31 (1078.96–1652.56) | 1.32 (1.22–1.41) | 0.00 (0.00–0.00)% |

## 2b-rate-50

Configuración: `{"rateIterationsPerSecond":50,"timeUnit":"1s","duration":"2m","preAllocatedVUs":50,"maxVUs":100}`. Commit: `d42e8f3561e952c11b2969616542ee961dcd0b63`. Cada celda muestra media (mínimo–máximo) de tres repeticiones. Latencias en ms, throughput en peticiones/s y errores en porcentaje. Límites: backend 2 CPU / 2g; db 2 CPU / 2g.

- **rate-50-iter-s**: 48.93 (48.85–49.04) peticiones/s de media (un request por iteración).
- **dropped_iterations (total de la ejecución)**: 139, 134, 115 en las tres repeticiones.

| Fase | Operación | p50 (ms) | p95 (ms) | p99 (ms) | peticiones/s | errores |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| rate-50-iter-s | map | 49.46 (47.02–52.72) | 2303.71 (2288.69–2312.05) | 4156.25 (3973.84–4329.95) | 28.94 (28.78–29.20) | 0.00 (0.00–0.00)% |
| rate-50-iter-s | list | 11.31 (10.69–11.64) | 1859.77 (1558.33–2020.09) | 3247.70 (3027.88–3628.12) | 7.44 (7.21–7.64) | 0.00 (0.00–0.00)% |
| rate-50-iter-s | detail | 7.52 (7.13–8.01) | 2035.95 (2000.01–2093.07) | 3723.98 (3437.98–4195.85) | 5.03 (4.97–5.13) | 0.00 (0.00–0.00)% |
| rate-50-iter-s | mine | 8.04 (7.63–8.29) | 1977.58 (1863.94–2061.62) | 3753.62 (3174.34–4499.52) | 2.46 (2.29–2.58) | 0.00 (0.00–0.00)% |
| rate-50-iter-s | assigned | 8.33 (8.14–8.58) | 1913.50 (1711.26–2192.69) | 3405.81 (2912.61–3879.71) | 2.54 (2.51–2.58) | 0.00 (0.00–0.00)% |
| rate-50-iter-s | create | 15.02 (14.18–16.60) | 2506.35 (2272.21–2722.72) | 3997.41 (3533.46–4579.32) | 2.53 (2.39–2.67) | 0.00 (0.00–0.00)% |

## 2b-rate-100

Configuración: `{"rateIterationsPerSecond":100,"timeUnit":"1s","duration":"2m","preAllocatedVUs":100,"maxVUs":200}`. Commit: `d42e8f3561e952c11b2969616542ee961dcd0b63`. Cada celda muestra media (mínimo–máximo) de tres repeticiones. Latencias en ms, throughput en peticiones/s y errores en porcentaje. Límites: backend 2 CPU / 2g; db 2 CPU / 2g.

- **rate-100-iter-s**: 71.36 (69.32–75.28) peticiones/s de media (un request por iteración).
- **dropped_iterations (total de la ejecución)**: 3663, 2967, 3683 en las tres repeticiones.

| Fase | Operación | p50 (ms) | p95 (ms) | p99 (ms) | peticiones/s | errores |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| rate-100-iter-s | map | 2682.61 (2540.66–2771.63) | 5710.29 (5370.20–5960.46) | 8353.23 (7771.85–9001.56) | 43.22 (42.31–44.88) | 0.00 (0.00–0.00)% |
| rate-100-iter-s | list | 2525.70 (2402.28–2612.04) | 5479.23 (5199.22–5642.39) | 8741.84 (7860.60–10499.23) | 10.61 (10.04–11.47) | 0.00 (0.00–0.00)% |
| rate-100-iter-s | detail | 2492.26 (2357.42–2567.90) | 5530.99 (5211.96–5756.18) | 8325.48 (7496.85–8808.49) | 6.98 (6.64–7.39) | 0.00 (0.00–0.00)% |
| rate-100-iter-s | mine | 2485.19 (2336.10–2571.12) | 5266.31 (5174.89–5315.84) | 7487.04 (6617.39–8304.15) | 3.49 (3.32–3.78) | 0.00 (0.00–0.00)% |
| rate-100-iter-s | assigned | 2511.57 (2346.06–2596.12) | 5472.77 (5362.15–5632.13) | 8470.97 (8130.56–8857.82) | 3.51 (3.20–3.83) | 0.00 (0.00–0.00)% |
| rate-100-iter-s | create | 2548.22 (2450.28–2617.41) | 5516.60 (5207.68–5758.81) | 8142.25 (7121.64–8768.03) | 3.56 (3.31–3.92) | 0.00 (0.00–0.00)% |

## 2b-rate-200

Configuración: `{"rateIterationsPerSecond":200,"timeUnit":"1s","duration":"2m","preAllocatedVUs":200,"maxVUs":200}`. Commit: `d42e8f3561e952c11b2969616542ee961dcd0b63`. Cada celda muestra media (mínimo–máximo) de tres repeticiones. Latencias en ms, throughput en peticiones/s y errores en porcentaje. Límites: backend 2 CPU / 2g; db 2 CPU / 2g.

- **rate-200-iter-s**: 72.62 (71.73–74.08) peticiones/s de media (un request por iteración).
- **dropped_iterations (total de la ejecución)**: 15393, 15354, 15112 en las tres repeticiones.

| Fase | Operación | p50 (ms) | p95 (ms) | p99 (ms) | peticiones/s | errores |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| rate-200-iter-s | map | 2670.53 (2600.52–2713.80) | 5699.72 (5670.47–5754.06) | 8480.63 (8232.15–8683.80) | 43.73 (43.10–44.56) | 0.00 (0.00–0.00)% |
| rate-200-iter-s | list | 2556.04 (2497.68–2597.15) | 5623.37 (5475.09–5811.31) | 8083.56 (7435.31–8709.24) | 10.68 (10.49–10.98) | 0.00 (0.00–0.00)% |
| rate-200-iter-s | detail | 2492.60 (2427.21–2571.69) | 5450.53 (5374.69–5518.79) | 7896.14 (7302.34–8801.46) | 7.30 (7.14–7.58) | 0.00 (0.00–0.00)% |
| rate-200-iter-s | mine | 2511.93 (2446.47–2546.22) | 5484.54 (5285.37–5670.42) | 7999.98 (7239.04–8809.36) | 3.54 (3.37–3.83) | 0.00 (0.00–0.00)% |
| rate-200-iter-s | assigned | 2547.42 (2485.00–2611.01) | 5642.90 (5405.23–5932.00) | 7874.03 (7393.72–8547.74) | 3.68 (3.42–3.98) | 0.00 (0.00–0.00)% |
| rate-200-iter-s | create | 2521.27 (2493.43–2566.88) | 5439.77 (5246.48–5600.27) | 9194.87 (7556.50–10158.37) | 3.70 (3.42–4.00) | 0.00 (0.00–0.00)% |

## 2c

Configuración: `{"startRate":10,"stages":[{"duration":"1m","target":50},{"duration":"1m","target":150},{"duration":"1m","target":300}],"preAllocatedVUs":100,"maxVUs":200}`. Commit: `d42e8f3561e952c11b2969616542ee961dcd0b63`. Cada celda muestra media (mínimo–máximo) de tres repeticiones. Latencias en ms, throughput en peticiones/s y errores en porcentaje. Límites: backend 2 CPU / 2g; db 2 CPU / 2g.

- **rate-10-to-50**: 29.99 (29.98–30.00) peticiones/s de media (un request por iteración).
- **rate-50-to-150**: 76.03 (73.40–78.42) peticiones/s de media (un request por iteración).
- **rate-150-to-300**: 82.38 (81.12–83.35) peticiones/s de media (un request por iteración).
- **dropped_iterations (total de la ejecución)**: 10135, 9922, 9927 en las tres repeticiones.

| Fase | Operación | p50 (ms) | p95 (ms) | p99 (ms) | peticiones/s | errores |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| rate-10-to-50 | map | 40.48 (38.18–44.08) | 121.61 (105.86–141.62) | 230.18 (174.45–273.40) | 17.74 (17.65–17.82) | 0.00 (0.00–0.00)% |
| rate-10-to-50 | list | 12.63 (11.96–13.65) | 47.87 (34.79–71.44) | 112.42 (60.63–207.68) | 4.66 (4.45–4.95) | 0.00 (0.00–0.00)% |
| rate-10-to-50 | detail | 8.96 (8.61–9.63) | 31.99 (25.34–39.92) | 71.57 (35.06–94.60) | 3.01 (2.72–3.42) | 0.00 (0.00–0.00)% |
| rate-10-to-50 | mine | 9.16 (8.92–9.31) | 27.47 (21.62–37.19) | 56.10 (28.04–70.67) | 1.51 (1.35–1.67) | 0.00 (0.00–0.00)% |
| rate-10-to-50 | assigned | 10.21 (9.59–11.14) | 45.71 (25.22–81.48) | 89.00 (56.59–138.52) | 1.59 (1.53–1.67) | 0.00 (0.00–0.00)% |
| rate-10-to-50 | create | 15.74 (15.13–16.62) | 99.45 (67.18–155.44) | 245.36 (170.22–340.77) | 1.48 (1.42–1.53) | 0.00 (0.00–0.00)% |
| rate-50-to-150 | map | 1177.81 (809.95–1465.09) | 4385.45 (3698.89–5023.72) | 5888.62 (5497.49–6299.22) | 45.99 (44.02–48.07) | 0.00 (0.00–0.00)% |
| rate-50-to-150 | list | 1190.56 (845.56–1620.31) | 4705.45 (4632.04–4828.87) | 5687.02 (5676.21–5692.51) | 11.14 (10.98–11.38) | 0.00 (0.00–0.00)% |
| rate-50-to-150 | detail | 1116.86 (635.66–1613.05) | 4655.75 (4085.58–5157.63) | 5791.49 (5401.49–6181.06) | 7.62 (7.33–7.92) | 0.00 (0.00–0.00)% |
| rate-50-to-150 | mine | 1118.74 (818.52–1689.38) | 4536.50 (4357.91–4644.59) | 5578.24 (5389.56–5684.66) | 3.85 (3.73–4.05) | 0.00 (0.00–0.00)% |
| rate-50-to-150 | assigned | 1266.40 (1072.79–1645.32) | 4210.50 (3682.76–4925.02) | 5575.71 (5390.23–5692.50) | 3.76 (3.48–3.97) | 0.00 (0.00–0.00)% |
| rate-50-to-150 | create | 1188.40 (655.76–1615.06) | 3853.34 (3339.57–4584.23) | 5500.30 (5272.13–5794.40) | 3.67 (3.53–3.77) | 0.00 (0.00–0.00)% |
| rate-150-to-300 | map | 2454.65 (2438.49–2481.59) | 4725.65 (4663.92–4817.43) | 5300.68 (5175.90–5467.24) | 49.73 (48.87–50.22) | 0.00 (0.00–0.00)% |
| rate-150-to-300 | list | 2293.73 (2276.26–2302.99) | 4508.75 (4386.70–4596.15) | 5081.83 (4970.77–5142.29) | 12.07 (11.78–12.65) | 0.00 (0.00–0.00)% |
| rate-150-to-300 | detail | 2305.65 (2278.77–2323.05) | 4639.35 (4383.53–4911.69) | 5673.94 (4963.18–7048.15) | 8.21 (7.82–8.70) | 0.00 (0.00–0.00)% |
| rate-150-to-300 | mine | 2266.09 (2237.92–2289.22) | 4418.73 (4272.19–4562.75) | 4937.80 (4769.92–5141.92) | 4.19 (3.87–4.52) | 0.00 (0.00–0.00)% |
| rate-150-to-300 | assigned | 2295.17 (2289.57–2299.83) | 4566.63 (4470.27–4642.98) | 5464.49 (5014.68–6239.41) | 3.98 (3.83–4.05) | 0.00 (0.00–0.00)% |
| rate-150-to-300 | create | 2306.40 (2287.23–2321.01) | 4614.42 (4465.03–4722.52) | 5677.51 (5091.10–6834.52) | 4.21 (3.85–4.42) | 0.00 (0.00–0.00)% |

## Interpretación de estos resultados

### Entorno medido

- Equipo: Intel Core i5-1155G7, 4 núcleos / 8 procesadores lógicos, 16 GB de RAM; Windows 10 Pro, build 26300.
- Docker Engine 28.4.0; k6 1.4.0 (`grafana/k6:1.4.0`); PostgreSQL 17 / PostGIS 3.5 (`postgis/postgis:17-3.5`).
- Límites de Docker: backend 2 CPU / 2 GB y PostgreSQL 2 CPU / 2 GB. Commit medido: `d42e8f3561e952c11b2969616542ee961dcd0b63`. Dataset sintético de 1.000.000 incidencias.
- k6, Prometheus, backend y PostgreSQL se ejecutaron en el mismo portátil de 4 núcleos. El generador comparte CPU con el sistema bajo prueba, lo que puede influir en los `dropped_iterations` bajos y añade variabilidad.
- Estas ejecuciones se midieron sin `ANALYZE` tras restaurar el dump, así que el planificador pudo trabajar sin estadísticas. `run.sh` lo ejecuta ahora en cada restauración; el efecto sobre estos resultados no se ha medido, y una repetición nueva no es directamente comparable con ellos.

### Degradación y capacidad

- En 2a, `/map` sube de p95 483 ms con 10 VUs a 2.249 ms con 100 VUs; no aparecen errores ni iteraciones descartadas. El incremento se acelera entre 25 y 50 VUs.
- En 2b, el p95 de `/map` aumenta de 181 ms a 25 iteraciones/s a 2.304 ms a 50 iteraciones/s. A 100 iteraciones/s supera 5 s (media 5.710 ms) y a 200 se mantiene alrededor de 5.700 ms; ambas tasas incumplen p95 y descartan miles de iteraciones.
- **20 iteraciones/s (20 peticiones/s) es la mayor tasa probada que cumple estrictamente los tres criterios en las tres repeticiones**: `/map` p95 media 150 ms (93–257), errores 0 % y `dropped_iterations` 0, 0, 0. A 23, 24 y 25 hubo solo 1–8 iteraciones descartadas de unas 3.000; el p95 de `/map` en esas ejecuciones abarcó 81–512 ms. Son fallos del criterio estricto, pero no evidencia por sí solos de saturación; podrían deberse a jitter del generador, aunque esta causa no se ha aislado. Las tasas 21 y 22 no se probaron. En 2a, el modelo de VUs cerrados llegó a unos 87 req/s a 100 VUs sin errores ni descartes, por lo que 20 req/s no debe presentarse como la capacidad general del servicio ni como su máximo.
- La degradación más clara en 2b aparece a 50 iteraciones/s: `/map` p95 ronda 2,3 s y hay 115–139 iteraciones descartadas. A 100 y 200 iteraciones/s, `/map` p95 supera 5 s; en 2c el throughput crece poco de la segunda a la tercera etapa. Esto es evidencia de degradación bajo esas cargas, distinta del pequeño número de descartes en 23–25.
- En 2c, el throughput total medio crece de 30 peticiones/s en la primera etapa a 76 y 82 en las siguientes, mientras el p95 de `/map` llega a 4.385 ms y 4.726 ms. Esto sitúa la rodilla entre las etapas de 30 y 100 iteraciones/s; el tercer tramo no aumenta el throughput en proporción a la carga.

### Iteraciones descartadas

En los ejecutores `constant-arrival-rate` y `ramping-arrival-rate`, `dropped_iterations` cuenta inicios programados que k6 no pudo lanzar a tiempo por falta de VUs disponibles. No equivale simplemente a las iteraciones que faltan al restar el total completado del objetivo. Para 2c, el contador es el total de la ejecución de tres etapas, no un contador por etapa. Un valor distinto de cero incumple el criterio estricto de capacidad aunque los errores HTTP sean cero y el p95 de `/map` siga bajo 5 s.

### Recurso que primero muestra saturación

En consultas exploratorias al Prometheus local durante los runs 2b a 100 y 200 iteraciones/s se observó Hikari con las 10 conexiones activas y hasta 183–191 conexiones pendientes a 100/s, y 154–190 pendientes a 200/s. También se observó `process_cpu_usage` del backend de aproximadamente 0,99–1,00. Estas series no se exportaron como artefactos en esta PR, así que las cifras son observaciones no verificables aquí y no bastan para afirmar qué recurso se satura primero.

Los runs iniciales no arrancaron los exporters de #145: en esos intervalos faltan métricas históricas de CPU por contenedor y de consultas PostgreSQL. En los runs adicionales a 20, 23 y 24 iteraciones/s los targets de cAdvisor y PostgreSQL estuvieron disponibles, pero el Prometheus de esta máquina solo expone la serie cAdvisor para `id="/"` y PostgreSQL `pg_up`; no hay series por contenedor ni `pg_stat_*`. Por eso no se atribuye la cola Hikari a CPU o consultas de base de datos.

La captura del dashboard de saturación queda pendiente: estas mediciones se hicieron sin el servicio Grafana. En el tercer run de 2a k6 avisó de timeout al enviar algunas muestras a Prometheus; los artefactos locales JSON y HTML sí se guardaron.

El p99 de `create` en 2a a 10 VUs es muy variable: media de 3.643 ms y rango de 152–10.601 ms, frente a p95 medio de 185 ms. No hubo errores HTTP. Los resúmenes no incluyen trazas que permitan atribuir estos valores de cola a una causa específica; se reportan como outliers de latencia, no como una tendencia estable.

Los JSON registran `d42e8f3` como `commit`, que era `HEAD` al ejecutar. En las tasas adicionales 20, 23 y 24, el árbol de trabajo también incluía los cambios locales que ampliaban la validación de tasas de `run.sh` y `exp2-saturation.js` a 10–200; esos cambios no alteraban el executor ni la carga por iteración y quedaron versionados después en `a13a52f`. Por tanto, el campo `commit` por sí solo no identifica todo el estado del código usado en esas ejecuciones.

### Propuesta para el roadmap y el diseño 3.0

**Propuesta para revisión del equipo, no decisión arquitectónica:** conservar la dirección actual del roadmap por ahora. Este resultado fija un umbral medido para el monolito con un millón de incidencias y límites concretos; la cola Hikari justifica investigar el uso de conexiones y las consultas antes de elegir una separación de servicios. Revaluar el diseño de 3.0 con la línea base de #149 y los experimentos #174 y #175. No hay un documento de diseño 3.0 en `docs/design-docs/` en esta rama para actualizar.

Para #174, la mezcla propuesta a 20 peticiones/s corresponde aproximadamente a 12 peticiones/s de mapa y 1 de creación; las tasas objetivo derivadas serían 10 peticiones/s de lectores y 2 peticiones/s de creación, sujetas a la definición final del equipo.

### Seguimiento propuesto (no creado)

**Título:** `perf: diagnose Hikari pool saturation under mixed load`

**Cuerpo propuesto:**

> En el experimento 2 con 1M de incidencias y límites de 2 CPU / 2 GB, Hikari llega a 10/10 conexiones activas y hasta 183–191 pendientes a 100 iteraciones/s. `/map` supera p95 5 s a esa tasa y el throughput total se aplana alrededor de 72–83 peticiones/s en los tramos de carga alta. Identificar con métricas por contenedor y `pg_stat_statements` qué mantiene ocupadas las conexiones; optimizar consultas o su ciclo de uso según la evidencia, y repetir el experimento para demostrar menos espera y mayor capacidad sin incumplir p95 < 5 s, errores < 1 % y cero iteraciones descartadas.

Este informe incluye los resultados y el diagnóstico disponible; las capturas Grafana y el detalle de CPU/consultas de PostgreSQL quedan pendientes de #144 y de métricas exportadas por contenedor.

import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import L from 'leaflet';
import MarkerClusterGroup from 'react-leaflet-cluster';
import { MapContainer, Marker, Popup, TileLayer, useMap } from 'react-leaflet';

import { getCategories, getDashboardIndicators, getIncidentsWithinBounds } from '../api.js';

import 'leaflet/dist/leaflet.css';
import 'react-leaflet-cluster/dist/assets/MarkerCluster.css';
import 'react-leaflet-cluster/dist/assets/MarkerCluster.Default.css';

const MALAGA = [36.7213, -4.4214];

const STATUS_LABELS = {
  REPORTED: 'Registrada',
  VALIDATED: 'Validada',
  ASSIGNED: 'Asignada',
  IN_PROGRESS: 'En curso',
  RESOLVED: 'Resuelta',
  REJECTED: 'Rechazada',
};

const MAP_STATUSES = ['REPORTED', 'VALIDATED', 'ASSIGNED', 'IN_PROGRESS'];

const PRIORITY_LABELS = {
  LOW: 'Baja',
  MEDIUM: 'Media',
  HIGH: 'Alta',
  URGENT: 'Urgente',
};

const CATEGORY_LABELS = {
  alumbrado: 'Alumbrado',
  limpieza: 'Limpieza',
  'mobiliario urbano': 'Mobiliario urbano',
  'tráfico y semáforos': 'Tráfico y semáforos',
  arbolado: 'Arbolado',
  otros: 'Otros',
};

const STATUS_COLORS = {
  REPORTED: '#e09a2d',
  VALIDATED: '#397bd1',
  ASSIGNED: '#7958c8',
  IN_PROGRESS: '#e26d42',
  RESOLVED: '#29a47b',
  REJECTED: '#cf5962',
};

const EMPTY_FILTERS = { categoryId: '', uncategorized: false, priority: '', dateFrom: '', dateTo: '', status: '' };

const DATE_FORMAT = new Intl.DateTimeFormat('es-ES', {
  day: 'numeric',
  month: 'short',
  year: 'numeric',
});

const UPDATED_FORMAT = new Intl.DateTimeFormat('es-ES', {
  dateStyle: 'short',
  timeStyle: 'short',
});

const NUMBER_FORMAT = new Intl.NumberFormat('es-ES');
const MADRID_DATE_TIME = new Intl.DateTimeFormat('en-GB', {
  day: '2-digit',
  hour: '2-digit',
  hourCycle: 'h23',
  minute: '2-digit',
  month: '2-digit',
  second: '2-digit',
  timeZone: 'Europe/Madrid',
  year: 'numeric',
});

function markerIcon(status = 'REPORTED') {
  const normalizedStatus = STATUS_LABELS[status] ? status : 'REPORTED';

  return L.divIcon({
    className: `incident-marker incident-marker-${normalizedStatus.toLowerCase()}`,
    html: '<span></span>',
    iconSize: [22, 22],
    iconAnchor: [11, 11],
  });
}

function ViewportIncidentLoader({ onBoundsChange }) {
  const map = useMap();

  useEffect(() => {
    let timeout;

    const scheduleLoad = () => {
      clearTimeout(timeout);
      timeout = setTimeout(() => {
        const bounds = map.getBounds();
        onBoundsChange({
          west: bounds.getWest(),
          south: bounds.getSouth(),
          east: bounds.getEast(),
          north: bounds.getNorth(),
        });
      }, 200);
    };

    scheduleLoad();
    map.on('moveend', scheduleLoad);
    map.on('zoomend', scheduleLoad);

    return () => {
      clearTimeout(timeout);
      map.off('moveend', scheduleLoad);
      map.off('zoomend', scheduleLoad);
    };
  }, [map, onBoundsChange]);

  return null;
}

function formatDate(date) {
  return DATE_FORMAT.format(new Date(date));
}

function startOfMadridDate(date) {
  if (!date) return '';
  const [year, month, day] = date.split('-').map(Number);
  const targetUtc = Date.UTC(year, month - 1, day);
  let instant = targetUtc;

  for (let attempt = 0; attempt < 3; attempt += 1) {
    const parts = Object.fromEntries(MADRID_DATE_TIME.formatToParts(new Date(instant))
      .filter((part) => part.type !== 'literal')
      .map(({ type, value }) => [type, Number(value)]));
    const displayedAsUtc = Date.UTC(parts.year, parts.month - 1, parts.day, parts.hour, parts.minute, parts.second);
    instant += targetUtc - displayedAsUtc;
  }

  return new Date(instant).toISOString();
}

function nextCalendarDate(date) {
  if (!date) return '';
  const nextDay = new Date(`${date}T00:00:00Z`);
  nextDay.setUTCDate(nextDay.getUTCDate() + 1);
  return nextDay.toISOString().slice(0, 10);
}

function endOfMadridDateExclusive(date) {
  return date ? startOfMadridDate(nextCalendarDate(date)) : '';
}

function categoryLabel(name) {
  if (!name) return 'Sin categoría';
  return CATEGORY_LABELS[name.toLowerCase()] || name;
}

function DistributionList({ entries, getKey, getLabel, title }) {
  if (entries.length === 0) {
    return <p className="dashboard-chart-empty" role="status">Sin incidencias en este periodo.</p>;
  }

  const maxCount = Math.max(...entries.map((entry) => entry.count), 1);
  return (
    <ul aria-label={title} className="dashboard-distribution-list">
      {entries.map((entry) => (
        <li key={getKey(entry)}>
          <div className="dashboard-distribution-label">
            <span>{getLabel(entry)}</span>
            <strong>{NUMBER_FORMAT.format(entry.count)}</strong>
          </div>
          <span aria-hidden="true" className="dashboard-bar-track">
            <span className="dashboard-bar-fill" style={{ width: `${(entry.count / maxCount) * 100}%` }} />
          </span>
        </li>
      ))}
    </ul>
  );
}

function DashboardIndicators({ data, loading, error, onRetry }) {
  if (!data) {
    if (loading) {
      return (
        <div aria-busy="true" className="dashboard-state" role="status">
          <span aria-hidden="true" className="auth-spinner" />
          <span>Cargando indicadores…</span>
        </div>
      );
    }
    return (
      <div className="dashboard-error" role="alert">
        <p>{error}</p>
        <button className="dashboard-retry" onClick={onRetry} type="button">Reintentar indicadores</button>
      </div>
    );
  }

  const average = data.avgResolutionHours === null
    ? 'Sin datos'
    : `${new Intl.NumberFormat('es-ES', { maximumFractionDigits: 2 }).format(data.avgResolutionHours)} h`;

  return (
    <section aria-label="Indicadores de operaciones" aria-busy={loading} className="dashboard-indicators">
      {error && (
        <div className="dashboard-error" role="alert">
          <p>{error}</p>
          <button className="dashboard-retry" onClick={onRetry} type="button">Reintentar indicadores</button>
        </div>
      )}
      {loading && <p className="dashboard-refreshing" role="status">Actualizando indicadores…</p>}
      <div className="dashboard-kpis">
        <article className="dashboard-kpi dashboard-kpi-open">
          <span>Incidencias abiertas</span>
          <strong>{NUMBER_FORMAT.format(data.open)}</strong>
          <small>Registradas, validadas, asignadas o en curso</small>
        </article>
        <article className="dashboard-kpi">
          <span>Registradas hoy</span>
          <strong>{NUMBER_FORMAT.format(data.reportedToday)}</strong>
          <small>Desde la medianoche de Madrid</small>
        </article>
        <article className="dashboard-kpi">
          <span>Resueltas en el periodo</span>
          <strong>{NUMBER_FORMAT.format(data.resolvedInPeriod)}</strong>
          <small>Periodo elegido o últimos 30 días</small>
        </article>
        <article className="dashboard-kpi">
          <span>Tiempo medio de resolución</span>
          <strong>{average}</strong>
          <small>Entre el registro y la resolución</small>
        </article>
      </div>

      <div className="dashboard-charts">
        <section aria-labelledby="dashboard-status-heading" className="dashboard-chart-card">
          <h3 id="dashboard-status-heading">Incidencias por estado</h3>
          <DistributionList
            entries={data.byStatus}
            getKey={(entry) => entry.status}
            getLabel={(entry) => STATUS_LABELS[entry.status] || entry.status}
            title="Recuento de incidencias por estado"
          />
        </section>
        <section aria-labelledby="dashboard-category-heading" className="dashboard-chart-card">
          <h3 id="dashboard-category-heading">Incidencias por categoría</h3>
          <DistributionList
            entries={data.byCategory}
            getKey={(entry) => entry.categoryId ?? 'uncategorized'}
            getLabel={(entry) => categoryLabel(entry.categoryName)}
            title="Recuento de incidencias por categoría"
          />
        </section>
      </div>
      <p className="dashboard-updated" aria-live="polite">
        Actualizado a las {UPDATED_FORMAT.format(new Date(data.refreshedAt))}
      </p>
    </section>
  );
}

export default function MapPage() {
  const [filters, setFilters] = useState(EMPTY_FILTERS);
  const [categories, setCategories] = useState([]);
  const [categoryLoading, setCategoryLoading] = useState(true);
  const [categoryError, setCategoryError] = useState('');
  const [categoryRetry, setCategoryRetry] = useState(0);
  const [indicatorState, setIndicatorState] = useState({ data: null, filterKey: '', loading: true, error: '' });
  const [mapState, setMapState] = useState({ incidents: [], truncated: false, loading: true, error: '' });
  const indicatorControllerRef = useRef(null);
  const mapControllerRef = useRef(null);
  const latestBoundsRef = useRef(null);

  const indicatorFilters = useMemo(() => ({
    ...(filters.categoryId ? { categoryId: filters.categoryId } : {}),
    ...(filters.priority ? { priority: filters.priority } : {}),
    ...(filters.dateFrom ? { createdAfter: startOfMadridDate(filters.dateFrom) } : {}),
    ...(filters.dateTo ? { createdBefore: endOfMadridDateExclusive(filters.dateTo) } : {}),
  }), [filters.categoryId, filters.dateFrom, filters.dateTo, filters.priority]);
  const indicatorFilterKey = JSON.stringify(indicatorFilters);
  const visibleIndicators = indicatorState.filterKey === indicatorFilterKey ? indicatorState.data : null;

  const mapFilters = useMemo(() => ({
    ...indicatorFilters,
    ...(filters.uncategorized ? { uncategorized: true } : {}),
    ...(filters.status ? { status: filters.status } : {}),
  }), [filters.status, filters.uncategorized, indicatorFilters]);

  useEffect(() => {
    const controller = new AbortController();
    setCategoryLoading(true);
    setCategoryError('');

    getCategories({ signal: controller.signal })
      .then(setCategories)
      .catch((error) => {
        if (!controller.signal.aborted) {
          setCategoryError(error?.message || 'No se pudieron cargar las categorías.');
        }
      })
      .finally(() => {
        if (!controller.signal.aborted) setCategoryLoading(false);
      });

    return () => controller.abort();
  }, [categoryRetry]);

  const loadIndicators = useCallback(async () => {
    indicatorControllerRef.current?.abort();
    const controller = new AbortController();
    indicatorControllerRef.current = controller;
    setIndicatorState((current) => ({ ...current, loading: true, error: '' }));

    try {
      const data = await getDashboardIndicators(indicatorFilters, { signal: controller.signal });
      if (!controller.signal.aborted) {
        setIndicatorState({ data, filterKey: indicatorFilterKey, loading: false, error: '' });
      }
    } catch (error) {
      if (!controller.signal.aborted) {
        setIndicatorState((current) => ({
          ...current,
          loading: false,
          error: error?.message || 'No se pudieron cargar los indicadores.',
        }));
      }
    }
  }, [indicatorFilterKey, indicatorFilters]);

  useEffect(() => {
    const refreshIfVisible = () => {
      if (typeof document === 'undefined' || document.visibilityState === 'visible') loadIndicators();
    };

    refreshIfVisible();
    const interval = setInterval(refreshIfVisible, 60_000);
    document.addEventListener('visibilitychange', refreshIfVisible);

    return () => {
      clearInterval(interval);
      document.removeEventListener('visibilitychange', refreshIfVisible);
      indicatorControllerRef.current?.abort();
    };
  }, [loadIndicators]);

  const loadVisibleIncidents = useCallback(async (bounds) => {
    latestBoundsRef.current = bounds;
    mapControllerRef.current?.abort();
    const controller = new AbortController();
    mapControllerRef.current = controller;
    setMapState((current) => ({ ...current, loading: true, error: '' }));

    try {
      const result = await getIncidentsWithinBounds(bounds, {
        signal: controller.signal,
        filters: mapFilters,
      });
      if (!controller.signal.aborted) {
        setMapState({ incidents: result.incidents, truncated: result.truncated, loading: false, error: '' });
      }
    } catch (error) {
      if (!controller.signal.aborted) {
        setMapState((current) => ({
          ...current,
          loading: false,
          error: error?.message || 'No se pudieron cargar las incidencias.',
        }));
      }
    }
  }, [mapFilters]);

  useEffect(() => () => {
    indicatorControllerRef.current?.abort();
    mapControllerRef.current?.abort();
  }, []);

  const sortedCategories = useMemo(
    () => [...categories].sort((left, right) => left.name.localeCompare(right.name, 'es')),
    [categories],
  );

  function updateFilter(event) {
    const { name, value } = event.target;
    const checked = event.target.checked;
    setFilters((current) => ({
      ...current,
      [name]: name === 'uncategorized' ? checked : value,
      ...(name === 'categoryId' && value ? { uncategorized: false } : {}),
      ...(name === 'uncategorized' && checked ? { categoryId: '' } : {}),
    }));
  }

  function clearFilters() {
    setFilters(EMPTY_FILTERS);
  }

  function retryMap() {
    if (latestBoundsRef.current) loadVisibleIncidents(latestBoundsRef.current);
  }

  return (
    <section aria-labelledby="operations-heading" className="operations-dashboard">
      <div className="dashboard-heading">
        <div>
          <p className="section-kicker">VISTA GENERAL</p>
          <h2 id="operations-heading">Panel de operaciones</h2>
          <p>Indicadores y mapa de incidencias de Málaga.</p>
        </div>
      </div>

      <div aria-label="Filtros de indicadores y mapa" className="dashboard-filters" role="group">
        <label>
          Categoría
          <select aria-label="Filtrar por categoría" disabled={categoryLoading} name="categoryId" onChange={updateFilter} value={filters.categoryId}>
            <option value="">Todas</option>
            {sortedCategories.map((category) => (
              <option key={category.id} value={category.id}>
                {categoryLabel(category.name)}
              </option>
            ))}
          </select>
        </label>
        <label>
          Prioridad
          <select aria-label="Filtrar por prioridad" name="priority" onChange={updateFilter} value={filters.priority}>
            <option value="">Todas</option>
            {Object.entries(PRIORITY_LABELS).map(([priority, label]) => (
              <option key={priority} value={priority}>{label}</option>
            ))}
          </select>
        </label>
        <label>
          Desde
          <input aria-label="Filtrar desde la fecha" max={filters.dateTo || undefined} name="dateFrom" onChange={updateFilter} type="date" value={filters.dateFrom} />
        </label>
        <label>
          Hasta
          <input aria-label="Filtrar hasta la fecha" min={filters.dateFrom || undefined} name="dateTo" onChange={updateFilter} type="date" value={filters.dateTo} />
        </label>
        <label>
          Estado del mapa
          <select aria-label="Filtrar el mapa por estado" name="status" onChange={updateFilter} value={filters.status}>
            <option value="">Todos los estados</option>
            {MAP_STATUSES.map((status) => (
              <option key={status} value={status}>{STATUS_LABELS[status]}</option>
            ))}
          </select>
        </label>
        <label className="dashboard-map-only-filter">
          <input checked={filters.uncategorized} name="uncategorized" onChange={updateFilter} type="checkbox" />
          Sin categoría (solo mapa)
        </label>
        <button
          className="dashboard-clear-filters"
          disabled={Object.values(filters).every((value) => !value)}
          onClick={clearFilters}
          type="button"
        >
          Limpiar filtros
        </button>
      </div>
      <p className="dashboard-filter-note">Categoría, prioridad y fechas filtran los indicadores y el mapa. El estado y «Sin categoría» solo filtran el mapa.</p>
      {categoryError && (
        <div className="dashboard-category-error" role="alert">
          <span>{categoryError}</span>
          <button className="dashboard-retry" onClick={() => setCategoryRetry((current) => current + 1)} type="button">Reintentar categorías</button>
        </div>
      )}

      <DashboardIndicators
        data={visibleIndicators}
        error={indicatorState.error}
        loading={indicatorState.loading}
        onRetry={loadIndicators}
      />

      <section aria-labelledby="operations-map-heading" className="dashboard-map-section">
        <div className="map-toolbar">
          <div>
            <span className="section-kicker">MAPA</span>
            <h2 id="operations-map-heading">Incidencias en la ciudad</h2>
          </div>
          <div className="map-badges">
            <span aria-live="polite" className="map-count">
              {mapState.loading
                ? 'Actualizando mapa…'
                : `${mapState.incidents.length}${mapState.truncated ? '+' : ''} ${
                    mapState.incidents.length === 1 ? 'incidencia' : 'incidencias'
                  } en el área visible`}
            </span>
            <span className="map-city"><span aria-hidden="true">⌖</span> Málaga, España</span>
          </div>
        </div>

        <div aria-busy={mapState.loading} className="map-frame">
          <MapContainer center={MALAGA} className="city-map" scrollWheelZoom zoom={13}>
            <TileLayer
              attribution='&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap contributors</a>'
              url="https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png"
            />
            <ViewportIncidentLoader onBoundsChange={loadVisibleIncidents} />
            <MarkerClusterGroup chunkedLoading showCoverageOnHover={false}>
              {mapState.incidents.map((incident) => {
                const status = STATUS_LABELS[incident.status] ? incident.status : 'REPORTED';

                return (
                  <Marker
                    icon={markerIcon(status)}
                    key={incident.id}
                    position={[incident.latitude, incident.longitude]}
                    title={incident.title}
                  >
                    <Popup>
                      <article className="incident-popup">
                        <span className="popup-category">{categoryLabel(incident.categoryName)}</span>
                        <h3>{incident.title}</h3>
                        <p>{incident.description}</p>
                        <div className="popup-meta">
                          <span>{STATUS_LABELS[status]}</span>
                          <span>
                            Prioridad{' '}
                            {PRIORITY_LABELS[incident.priority] || incident.priority || 'Sin asignar'}
                          </span>
                        </div>
                        <time dateTime={incident.createdAt}>{formatDate(incident.createdAt)}</time>
                        <Link className="popup-detail-link" to={`/incidents/${incident.id}`}>
                          Ver detalle
                        </Link>
                      </article>
                    </Popup>
                  </Marker>
                );
              })}
            </MarkerClusterGroup>
          </MapContainer>

          {mapState.error && (
            <div className="map-load-error" role="alert">
              <p>{mapState.error}</p>
              <button className="dashboard-retry" onClick={retryMap} type="button">Reintentar mapa</button>
            </div>
          )}
          {!mapState.error && mapState.truncated && (
            <div className="map-limit-notice" role="status">Acerca el mapa para ver más incidencias de esta zona.</div>
          )}
        </div>

        {!mapState.loading && !mapState.error && mapState.incidents.length === 0 && (
          <p className="map-message" role="status">No hay incidencias en el área visible.</p>
        )}
        <div aria-label="Leyenda de estados" className="map-legend">
          {Object.entries(STATUS_LABELS).map(([key, label]) => (
            <span key={key}><i style={{ '--status-color': STATUS_COLORS[key] }} />{label}</span>
          ))}
        </div>
      </section>
    </section>
  );
}

import { Redirect, useFocusEffect, useRouter } from 'expo-router';
import { useCallback, useRef, useState } from 'react';
import { ActivityIndicator, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import MapView, { Marker } from 'react-native-maps';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { getDashboardIndicators, getIncidentsWithinBounds } from '../src/api';
import { IncidentCard } from '../src/IncidentCard';
import { useAuth } from '../src/AuthContext';
import { MALAGA_REGION, OSM_MAP_PROPS, OsmAttribution, OsmTiles } from '../src/map';
import { COLORS } from '../src/theme';

const STATUSES = [
  ['ALL', 'Todos'],
  ['ASSIGNED', 'Asignadas'],
  ['IN_PROGRESS', 'En curso'],
];
const PRIORITIES = [
  ['', 'Todas'],
  ['LOW', 'Baja'],
  ['MEDIUM', 'Media'],
  ['HIGH', 'Alta'],
  ['URGENT', 'Urgente'],
];
export default function TechnicianSummaryScreen() {
  const { status: authStatus, session } = useAuth();
  const isTechnician = authStatus === 'signedIn' && session?.user?.role === 'TECHNICIAN';
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const [priority, setPriority] = useState('');
  const [status, setStatus] = useState('ALL');
  const [figures, setFigures] = useState(null);
  const [figureState, setFigureState] = useState('loading');
  const [figureError, setFigureError] = useState(null);
  const [incidents, setIncidents] = useState([]);
  const [mapState, setMapState] = useState('loading');
  const [mapError, setMapError] = useState(null);
  const [selectedId, setSelectedId] = useState(null);
  const mapRef = useRef(null);
  const mapReadyRef = useRef(false);
  const focusedRef = useRef(false);
  const metricRequestId = useRef(0);
  const mapRequestId = useRef(0);
  const mapController = useRef(null);

  const loadFigures = useCallback(async () => {
    if (!isTechnician) return;
    const requestId = ++metricRequestId.current;
    setFigureState('loading');
    setFigureError(null);
    const now = new Date();
    const monthStart = new Date(now.getFullYear(), now.getMonth(), 1).toISOString();
    const nextMonthStart = new Date(now.getFullYear(), now.getMonth() + 1, 1).toISOString();
    try {
      const [allTime, thisMonth] = await Promise.all([
        getDashboardIndicators(priority ? { priority } : {}),
        getDashboardIndicators({
          ...(priority ? { priority } : {}),
          createdAfter: monthStart,
          createdBefore: nextMonthStart,
        }),
      ]);
      if (requestId !== metricRequestId.current) return;
      setFigures({ allTime, thisMonth });
      setFigureState('loaded');
    } catch (error) {
      if (requestId !== metricRequestId.current) return;
      setFigureError(error?.message || 'No se pudo cargar tu resumen.');
      setFigureState('error');
    }
  }, [isTechnician, priority]);

  const loadVisibleIncidents = useCallback(async () => {
    if (!isTechnician) return;
    const map = mapRef.current;
    if (!map || !mapReadyRef.current || !focusedRef.current) return;
    mapController.current?.abort();
    const controller = new AbortController();
    mapController.current = controller;
    const requestId = ++mapRequestId.current;
    setMapState('loading');
    setMapError(null);
    try {
      const { northEast, southWest } = await map.getMapBoundaries();
      const result = await getIncidentsWithinBounds({
        west: southWest.longitude,
        south: southWest.latitude,
        east: northEast.longitude,
        north: northEast.latitude,
      }, {
        signal: controller.signal,
        status: status === 'ALL' ? undefined : status,
        priority: priority || undefined,
      });
      if (requestId === mapRequestId.current && !controller.signal.aborted) {
        setIncidents(result.incidents);
        setMapError(null);
        setMapState('loaded');
      }
    } catch (error) {
      if (requestId === mapRequestId.current && !controller.signal.aborted) {
        setMapError(error?.message || 'No se pudieron cargar tus trabajos en el mapa.');
        setMapState('error');
      }
    }
  }, [isTechnician, priority, status]);

  useFocusEffect(useCallback(() => {
    void loadFigures();
    return () => { metricRequestId.current++; };
  }, [loadFigures]));

  useFocusEffect(useCallback(() => {
    focusedRef.current = true;
    if (mapReadyRef.current) void loadVisibleIncidents();
    return () => {
      focusedRef.current = false;
      mapRequestId.current++;
      mapController.current?.abort();
    };
  }, [loadVisibleIncidents]));

  const onMapReady = useCallback(() => {
    mapReadyRef.current = true;
    if (focusedRef.current) void loadVisibleIncidents();
  }, [loadVisibleIncidents]);
  const selectedIncident = incidents.find((incident) => incident.id === selectedId) ?? null;
  const byStatus = figures?.allTime.byStatus ?? [];
  const countFor = (key) => byStatus.find((item) => item.status === key)?.count ?? 0;

  if (!isTechnician) {
    return <Redirect href="/" />;
  }

  return (
    <View style={styles.container}>
      <MapView
        ref={mapRef}
        style={StyleSheet.absoluteFill}
        initialRegion={MALAGA_REGION}
        onMapReady={onMapReady}
        onRegionChangeComplete={() => { void loadVisibleIncidents(); }}
        onPress={() => setSelectedId(null)}
        {...OSM_MAP_PROPS}
      >
        <OsmTiles />
        {incidents.map((incident) => (
          <Marker
            key={incident.id}
            coordinate={{ latitude: incident.latitude, longitude: incident.longitude }}
            onPress={() => setSelectedId(incident.id)}
            stopPropagation
          />
        ))}
      </MapView>
      <OsmAttribution style={{ bottom: insets.bottom }} />
      <ScrollView style={[styles.summary, { top: insets.top + 8 }]} contentContainerStyle={styles.summaryContent}>
        <View style={styles.heading}>
          <Text style={styles.title}>Mi resumen</Text>
        </View>
        {figureState === 'loading' && <ActivityIndicator color={COLORS.primary} />}
        {figureState === 'error' && (
          <View accessibilityLiveRegion="polite">
            <Text style={styles.error}>{figureError}</Text>
            <Pressable onPress={() => { void loadFigures(); }} accessibilityRole="button">
              <Text style={styles.retry}>Reintentar</Text>
            </Pressable>
          </View>
        )}
        {figureState === 'loaded' && (
          <>
            <Text style={styles.subheading}>Tus incidencias</Text>
            {countFor('ASSIGNED') + countFor('IN_PROGRESS') === 0 && (
              <Text style={styles.empty}>Todavía no tienes trabajos abiertos asignados.</Text>
            )}
            <View style={styles.figures}>
              <Figure label="Asignadas" value={countFor('ASSIGNED')} />
              <Figure label="En curso" value={countFor('IN_PROGRESS')} />
              <Figure label="Resueltas este mes" value={figures.thisMonth.resolvedInPeriod} />
              <Figure label="Media de resolución" value={formatHours(figures.thisMonth.avgResolutionHours)} />
            </View>
          </>
        )}
        <Text style={styles.subheading}>Filtrar el mapa</Text>
        <Text style={styles.filterLabel}>Estado (solo cambia el mapa)</Text>
        <View style={styles.options}>
          {STATUSES.map(([value, label]) => (
            <FilterButton key={value} label={label} selected={status === value} onPress={() => setStatus(value)} />
          ))}
        </View>
        <Text style={styles.filterLabel}>Prioridad (también actualiza las cifras)</Text>
        <View style={styles.options}>
          {PRIORITIES.map(([value, label]) => (
            <FilterButton key={value || 'all'} label={label} selected={priority === value} onPress={() => setPriority(value)} />
          ))}
        </View>
        {mapState === 'loading' && <ActivityIndicator color={COLORS.primary} />}
        {mapState === 'loaded' && incidents.length === 0 && (
          <Text style={styles.empty}>No hay trabajos en esta zona con esos filtros.</Text>
        )}
        {mapError && (
          <View accessibilityLiveRegion="polite">
            <Text style={styles.error}>{mapError}</Text>
            <Pressable onPress={() => { void loadVisibleIncidents(); }} accessibilityRole="button">
              <Text style={styles.retry}>Reintentar</Text>
            </Pressable>
          </View>
        )}
      </ScrollView>
      {selectedIncident && (
        <IncidentCard
          incident={selectedIncident}
          onOpen={() => router.push(`/incidents/${selectedIncident.id}`)}
          onClose={() => setSelectedId(null)}
          style={[styles.card, { bottom: insets.bottom + 24 }]}
        />
      )}
    </View>
  );
}

function Figure({ label, value }) {
  return <View style={styles.figure}><Text style={styles.figureValue}>{value}</Text><Text style={styles.figureLabel}>{label}</Text></View>;
}

function FilterButton({ label, selected, onPress }) {
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityState={{ selected }}
      onPress={onPress}
      style={[styles.filterButton, selected && styles.filterSelected]}
    >
      <Text style={[styles.filterText, selected && styles.filterTextSelected]}>{label}</Text>
    </Pressable>
  );
}

function formatHours(hours) {
  return hours === null ? '—' : `${Number(hours).toLocaleString('es-ES')} h`;
}

const styles = StyleSheet.create({
  container: { flex: 1, backgroundColor: COLORS.surface },
  summary: { position: 'absolute', left: 12, right: 12, maxHeight: '60%' },
  summaryContent: { gap: 8, padding: 14, borderRadius: 12, backgroundColor: COLORS.surface, elevation: 5 },
  heading: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between' },
  title: { color: COLORS.text, fontSize: 22, fontWeight: '700' },
  subheading: { color: COLORS.text, fontSize: 16, fontWeight: '700', marginTop: 4 },
  figures: { flexDirection: 'row', flexWrap: 'wrap', gap: 8 },
  figure: { flexGrow: 1, flexBasis: '45%', borderRadius: 8, padding: 8, backgroundColor: COLORS.surfaceMuted },
  figureValue: { color: COLORS.primary, fontSize: 18, fontWeight: '700' },
  figureLabel: { color: COLORS.text, fontSize: 12 },
  empty: { color: COLORS.text, fontSize: 13 },
  filterLabel: { color: COLORS.text, fontSize: 12, fontWeight: '600' },
  options: { flexDirection: 'row', flexWrap: 'wrap', gap: 6 },
  filterButton: { borderWidth: 1, borderColor: COLORS.border, borderRadius: 16, paddingHorizontal: 10, paddingVertical: 6 },
  filterSelected: { borderColor: COLORS.primary, backgroundColor: COLORS.primary },
  filterText: { color: COLORS.text, fontSize: 12 },
  filterTextSelected: { color: COLORS.onPrimary },
  error: { color: COLORS.error, textAlign: 'center' },
  retry: { color: COLORS.primary, fontWeight: '600', textAlign: 'center', padding: 4 },
  card: { position: 'absolute', left: 16, right: 16 },
});

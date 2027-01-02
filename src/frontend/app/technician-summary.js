import { Redirect, useFocusEffect, useRouter } from 'expo-router';
import { useCallback, useRef, useState } from 'react';
import { ActivityIndicator, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import MapView, { Marker } from 'react-native-maps';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { canRetryRead, getDashboardIndicators } from '../src/api';
import { IncidentCard } from '../src/IncidentCard';
import { useAuth } from '../src/AuthContext';
import { MALAGA_REGION, OSM_MAP_PROPS, OsmAttribution, OsmTiles } from '../src/map';
import { COLORS } from '../src/theme';
import { useTransparentHeaderHeight } from '../src/useTransparentHeaderHeight';
import { TRUNCATED_NOTICE, useVisibleIncidents } from '../src/useVisibleIncidents';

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
  if (authStatus !== 'signedIn' || session?.user?.role !== 'TECHNICIAN') {
    return <Redirect href="/" />;
  }
  return <TechnicianSummary />;
}

function TechnicianSummary() {
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const headerHeight = useTransparentHeaderHeight();
  const [priority, setPriority] = useState('');
  const [status, setStatus] = useState('ALL');
  const [loadedFigures, setLoadedFigures] = useState(null);
  const [figureState, setFigureState] = useState('loading');
  const [figureError, setFigureError] = useState(null);
  const [selectedId, setSelectedId] = useState(null);
  const metricRequestId = useRef(0);
  const {
    mapRef,
    onMapReady,
    onRegionChangeComplete,
    incidents,
    truncated,
    state: mapState,
    error: mapError,
    reload: reloadMap,
  } = useVisibleIncidents({
    status: status === 'ALL' ? undefined : status,
    priority: priority || undefined,
  });

  const loadFigures = useCallback(async () => {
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
      setLoadedFigures({ priority, allTime, thisMonth });
      setFigureState('loaded');
    } catch (error) {
      if (requestId !== metricRequestId.current) return;
      setFigureError(error);
      setFigureState('error');
    }
  }, [priority]);

  useFocusEffect(useCallback(() => {
    void loadFigures();
    return () => { metricRequestId.current++; };
  }, [loadFigures]));

  // A failed reload keeps the previous figures, but never those of another priority.
  const figures = loadedFigures?.priority === priority ? loadedFigures : null;
  const selectedIncident = incidents.find((incident) => incident.id === selectedId) ?? null;
  const byStatus = figures?.allTime.byStatus ?? [];
  const countFor = (key) => byStatus.find((item) => item.status === key)?.count ?? 0;

  return (
    <View style={styles.container}>
      <MapView
        ref={mapRef}
        style={StyleSheet.absoluteFill}
        initialRegion={MALAGA_REGION}
        onMapReady={onMapReady}
        onRegionChangeComplete={onRegionChangeComplete}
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
      <ScrollView style={[styles.summary, { top: headerHeight + 8 }]} contentContainerStyle={styles.summaryContent}>
        {figureState === 'loading' && <ActivityIndicator color={COLORS.primary} />}
        {figureState === 'error' && (
          <LoadError error={figureError} fallback="No se pudo cargar tu resumen." onRetry={loadFigures} />
        )}
        {figures && (
          <>
            <Text style={styles.subheading}>Tus incidencias</Text>
            {countFor('ASSIGNED') + countFor('IN_PROGRESS') === 0 && (
              <Text style={styles.empty}>
                {priority
                  ? 'No tienes trabajos abiertos con esa prioridad.'
                  : 'Todavía no tienes trabajos abiertos asignados.'}
              </Text>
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
        {mapState === 'error' && (
          <LoadError
            error={mapError}
            fallback="No se pudieron cargar tus trabajos en el mapa."
            onRetry={reloadMap}
          />
        )}
        {mapState !== 'error' && truncated && (
          <Text style={styles.empty} accessibilityLiveRegion="polite">{TRUNCATED_NOTICE}</Text>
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

function LoadError({ error, fallback, onRetry }) {
  return (
    <View accessibilityLiveRegion="polite">
      <Text style={styles.error}>{error?.message || fallback}</Text>
      {canRetryRead(error) && (
        <Pressable onPress={() => { void onRetry(); }} accessibilityRole="button">
          <Text style={styles.retry}>Reintentar</Text>
        </Pressable>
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

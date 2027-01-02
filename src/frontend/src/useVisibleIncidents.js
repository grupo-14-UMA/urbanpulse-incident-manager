import { useFocusEffect } from 'expo-router';
import { useCallback, useRef, useState } from 'react';

import { getIncidentsWithinBounds } from './api';

export const TRUNCATED_NOTICE = 'Acerca el mapa para ver más incidencias de esta zona.';

const REGION_CHANGE_DELAY_MS = 250;
const NO_INCIDENTS = [];

// Loads the incidents of the visible map area. A failed reload keeps the previous
// incidents, but those of another filter are never returned as if they matched.
export function useVisibleIncidents({ status, priority } = {}) {
  const [result, setResult] = useState(null);
  const [state, setState] = useState('loading');
  const [error, setError] = useState(null);
  const mapRef = useRef(null);
  const mapReadyRef = useRef(false);
  const focusedRef = useRef(false);
  const regionTimeoutRef = useRef(null);
  const requestControllerRef = useRef(null);
  // Bumped when the viewport changes and on blur, so stale responses are ignored.
  const loadIdRef = useRef(0);

  const reload = useCallback(async () => {
    const map = mapRef.current;
    if (!map || !mapReadyRef.current || !focusedRef.current) {
      return;
    }

    clearTimeout(regionTimeoutRef.current);
    requestControllerRef.current?.abort();
    const controller = new AbortController();
    requestControllerRef.current = controller;
    const loadId = ++loadIdRef.current;
    const isCurrent = () => loadId === loadIdRef.current && !controller.signal.aborted;
    setState('loading');

    try {
      const { northEast, southWest } = await map.getMapBoundaries();
      if (!isCurrent()) {
        return;
      }

      const { incidents, truncated } = await getIncidentsWithinBounds(
        {
          west: southWest.longitude,
          south: southWest.latitude,
          east: northEast.longitude,
          north: northEast.latitude,
        },
        { signal: controller.signal, status, priority },
      );
      if (isCurrent()) {
        setResult({ incidents, truncated, status, priority });
        setError(null);
        setState('loaded');
      }
    } catch (loadError) {
      if (isCurrent()) {
        setError(loadError);
        setState('error');
      }
    }
  }, [status, priority]);

  const scheduleReload = useCallback(() => {
    if (!focusedRef.current || !mapReadyRef.current) {
      return;
    }
    clearTimeout(regionTimeoutRef.current);
    requestControllerRef.current?.abort();
    loadIdRef.current++;
    regionTimeoutRef.current = setTimeout(reload, REGION_CHANGE_DELAY_MS);
  }, [reload]);

  const onMapReady = useCallback(() => {
    mapReadyRef.current = true;
    scheduleReload();
  }, [scheduleReload]);

  // Going back from a pushed screen does not remount the map, so load on every
  // focus. A filter change also runs this again.
  useFocusEffect(
    useCallback(() => {
      focusedRef.current = true;
      void reload();
      return () => {
        focusedRef.current = false;
        loadIdRef.current++;
        requestControllerRef.current?.abort();
        clearTimeout(regionTimeoutRef.current);
      };
    }, [reload]),
  );

  const matchesFilters = result?.status === status && result?.priority === priority;
  const current = matchesFilters ? result : null;

  return {
    mapRef,
    onMapReady,
    onRegionChangeComplete: scheduleReload,
    incidents: current?.incidents ?? NO_INCIDENTS,
    truncated: current?.truncated ?? false,
    state: state === 'loaded' && !current ? 'loading' : state,
    error,
    reload,
  };
}
